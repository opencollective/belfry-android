package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import sh.belfry.core.FakeRelay
import sh.belfry.core.model.GroupRole
import sh.belfry.core.net.Community
import sh.belfry.core.net.EventsApi
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * UI-73 (Local first): a username, a channel's address and someone's role in a group are recorded at once and sent from
 * the outbox; what the belfry answers lands later. Against local fakes only.
 */
class QueuedCallsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Only the local fakes may be reached: a test must never touch a real belfry. */
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1" && host != "::1" && host != "[::1]") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val fakes = ArrayList<FakeRelay>()
    private val servers = ArrayList<MockWebServer>()
    private val sessions = ArrayList<Session>()

    /** What the fake belfry answers per path (status, body); anything else is a 404. */
    private val answers = ConcurrentHashMap<String, Pair<Int, String>>()
    private val calls = CopyOnWriteArrayList<RecordedRequest>()
    /** Answers given once each, before [answers] (in order). */
    private val nextAnswers = ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<Pair<Int, String>>>()
    /** A call to a path here waits for its latch: the send is in flight meanwhile. */
    private val gates = ConcurrentHashMap<String, java.util.concurrent.CountDownLatch>()

    private fun fake(): FakeRelay = FakeRelay(false).also { it.expect(8); fakes.add(it) }

    private fun belfry(): String {
        val server = MockWebServer().also { servers.add(it) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls.add(request)
                val path = request.path?.substringBefore('?')?.removePrefix("/api/v1") ?: ""
                gates[path]?.await(15, java.util.concurrent.TimeUnit.SECONDS) // a send held in flight
                val (status, body) = nextAnswers[path]?.poll() ?: answers[path] ?: (404 to "{}")
                return MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
        return server.url("/api/v1").toString().removeSuffix("/")
    }

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        fakes.forEach { try { it.server.shutdown() } catch (e: Exception) { } }
        servers.forEach { try { it.shutdown() } catch (e: Exception) { } }
    }

    private suspend fun until(what: String, timeoutMs: Long = 15_000, cond: suspend () -> Boolean) {
        val ok = withTimeoutOrNull(timeoutMs) { while (!cond()) delay(20); true }
        if (ok != true) fail("timed out waiting for: $what")
    }

    /** The bodies sent to PATH, without their client_id (checked in [clientIds]). */
    private fun bodyOf(path: String): List<String> = rawBodies(path).map { b ->
        val o = parseJsonOrNull(b).obj() ?: return@map b
        kotlinx.serialization.json.JsonObject(o - "client_id").toString()
    }
    private fun rawBodies(path: String): List<String> = calls.filter { it.path?.removePrefix("/api/v1") == path }.map { it.body.clone().readUtf8() }
    private fun clientIds(path: String): List<String?> = rawBodies(path).map { parseJsonOrNull(it).obj()?.s("client_id") }

    private suspend fun started(): Triple<Session, MemoryStore, Pair<FakeRelay, FakeRelay>> {
        val g = fake(); val m = fake()
        val base = belfry()
        val c = Community.defaults("example.org").copy(groupsRelay = g.url, mainRelay = m.url, blossom = "http://localhost:9", apiBase = base, follows = "$base/me/follows")
        val store = MemoryStore()
        val s = Session(c, store, LocalSigner.random(), http, scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }
        s.start()
        until("in") { s.status.value.access == AccessState.IN && store.outbox().isEmpty() }
        return Triple(s, store, g to m)
    }

    private fun MemoryStore.call(key: String): OutboxItem? = outbox().firstOrNull { it.callKey == key }

    @Test
    fun aUsernameIsClaimedFromTheOutboxAndGoesIntoTheProfileWhenTaken() = runBlocking<Unit> {
        val (s, store, relays) = started()
        val m = relays.second
        // the belfry can't be reached yet: the claim waits, and a newer one replaces it
        answers["/username"] = 503 to """{"error":"signer"}"""
        s.claimUsername("Ana")
        until("tried") { (store.call("username")?.tries ?: 0) > 0 }
        s.claimUsername("bea")
        assertEquals(1, store.outbox().count { it.callKey == "username" })
        assertEquals("bea", s.pendingUsername())
        assertTrue(s.world.value.all.none { it.kind == Outbox.CALL_KIND }, "a call is never an event")
        // a name that can't be one is refused here, nothing queued
        assertFailsWith<ActionException> { s.claimUsername("-x-") }
        assertEquals("bea", s.pendingUsername())

        // taken by the belfry: my address goes into my profile
        answers["/username"] = 200 to """{"username":"bea","nip05":"bea@example.org"}"""
        s.flush()
        until("profile") { m.published.any { it.kind == 0 && parseJsonOrNull(it.content).obj()?.s("nip05") == "bea@example.org" } }
        until("done") { store.call("username") == null }
        assertNull(s.pendingUsername())
        assertEquals("""{"username":"bea"}""", bodyOf("/username").last())
        // docs/retries.md: one client_id per item, the same on every try; none on a call that sets a state
        val ids = clientIds("/username")
        assertTrue(ids.all { it != null && Regex("^[A-Za-z0-9-]{8,64}$").matches(it) }, "$ids")
        val bea = rawBodies("/username").filter { it.contains("\"bea\"") }.map { parseJsonOrNull(it).obj()?.s("client_id") }.toSet()
        assertEquals(1, bea.size, "every try of one item carries the same client_id")
        assertFalse(bea.single() in rawBodies("/username").filter { it.contains("\"ana\"") }.map { parseJsonOrNull(it).obj()?.s("client_id") }, "a new claim is a new client_id")
    }

    @Test
    fun aRefusedUsernameStaysWithItsReason() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/username"] = 409 to """{"error":"taken"}"""
        s.claimUsername("ana")
        until("refused") { store.call("username")?.status == OutboxStatus.FAILED }
        assertEquals("taken", Outbox.refusalCode(store.call("username")?.error))
        assertEquals("ana", s.pendingUsername())
        assertEquals("That username is taken.", sh.belfry.core.net.BelfryApi.usernameWords("taken"))
    }

    @Test
    fun aChannelsAddressIsQueuedAndTheAnswerKept() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/mail-alias"] = 503 to "{}"
        s.mailAlias.queueSet("general", "town")
        until("tried") { (store.call("mail-alias:general")?.tries ?: 0) > 0 }
        assertEquals("town", s.mailAlias.pending("general"))
        // one of the channel's settings: refused, it marks the header
        answers["/mail-alias"] = 409 to """{"error":"taken"}"""
        s.flush()
        until("refused") { store.call("mail-alias:general")?.status == OutboxStatus.FAILED }
        assertEquals(1, s.world.value.failedSettings("general").size)
        // back to automatic, taken: the answer is kept, the refused one is replaced
        answers["/mail-alias"] = 200 to """{"channel":"general","alias":"general","address":"general@example.org","custom":false,"may_set":true}"""
        s.mailAlias.queueSet("general", null)
        until("kept") { s.mailAlias.infos.value["general"]?.address == "general@example.org" }
        until("done") { store.call("mail-alias:general") == null }
        assertTrue(s.world.value.failedSettings("general").isEmpty())
        assertEquals("""{"channel":"general","alias":null}""", bodyOf("/mail-alias").last())
        assertTrue(clientIds("/mail-alias").all { it == null }, "a call that sets a state takes no client_id")
    }

    @Test
    fun aRoleShowsAtOnceAndAnOlderBelfryGetsMyOwnRemoval() = runBlocking<Unit> {
        val (s, store, relays) = started()
        val g = relays.first
        val ben = "b".repeat(64)
        val key = MembersService.groupRoleKey("general", ben)
        answers["/group-roles"] = 503 to "{}"
        assertEquals(GroupRole.ADMIN, s.members.setGroupRole("general", ben, GroupRole.ADMIN))
        until("tried") { (store.call(key)?.tries ?: 0) > 0 }
        assertEquals(GroupRole.ADMIN, s.members.pendingGroupRole("general", ben))
        // refused: no longer shown as given, the reason instead
        answers["/group-roles"] = 403 to """{"error":"not_allowed"}"""
        s.flush()
        until("refused") { store.call(key)?.status == OutboxStatus.FAILED }
        assertNull(s.members.pendingGroupRole("general", ben))
        assertEquals("Only the admins can change this.", s.members.refusedGroupRole("general", ben))
        // removing them on a belfry from before `removed` (404, no code): my own 9001, the call counts as done
        answers["/group-roles"] = 404 to "{}"
        s.members.removeFromGroup("general", ben)
        until("my 9001") { g.published.any { it.kind == 9001 && it.tags.any { t -> t.size >= 2 && t[0] == "p" && t[1] == ben } } }
        until("done") { store.call(key) == null }
        // the same removal sent twice (the answer lost): the belfry's not_in_group counts as done, no 9001 of mine
        val before = g.published.count { it.kind == 9001 }
        answers["/group-roles"] = 409 to """{"error":"not_in_group"}"""
        s.members.removeFromGroup("general", ben)
        until("done again") { store.call(key) == null }
        assertEquals(before, g.published.count { it.kind == 9001 })
    }

    @Test
    fun settingsChangeAtOnceAndGoFromTheOutbox() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/notifications"] = 503 to "{}"
        answers["/me/follows"] = 503 to "{}"
        answers["/membership"] = 503 to "{}"
        answers["/agents"] = 503 to "{}"
        val ana = "a".repeat(64)

        // offline-like: everything shows at once, the calls wait
        val n = s.setNotifications(kotlinx.serialization.json.buildJsonObject { put("dms", kotlinx.serialization.json.JsonPrimitive(false)) })
        assertFalse(n.dms)
        assertEquals(false, s.keptNotificationSettings()?.dms)
        assertEquals("weekly", s.setFollow("general", "weekly"))
        assertEquals("vouches", s.members.setMembership(accept = "vouches").accept)
        s.renameAgent(ana, "Robo")
        assertEquals("Robo", s.community.agentNames[ana])
        until("all queued") { listOf("notifications:dms", "follow:general", "membership:accept", "agent-name:$ana").all { k -> store.call(k) != null } }
        // a newer change of the same switch replaces the queued one
        s.setNotifications(kotlinx.serialization.json.buildJsonObject { put("dms", kotlinx.serialization.json.JsonPrimitive(true)) })
        assertEquals(1, store.outbox().count { it.callKey == "notifications:dms" })
        assertEquals(true, s.keptNotificationSettings()?.dms)

        // the belfry answers: its word is kept
        answers["/notifications"] = 200 to """{"dms":true,"mentions":false}"""
        answers["/me/follows"] = 200 to """{"channel":"general","frequency":"weekly","state":"active"}"""
        answers["/membership"] = 200 to """{"invite":"members","accept":"vouches","vouches":2}"""
        answers["/agents"] = 200 to """{"name":"Robo"}"""
        s.flush()
        until("all out") { store.outbox().none { it.isCall } }
        until("mentions from the answer") { s.keptNotificationSettings()?.mentions == false }
        assertEquals("""{"set":{"dms":true}}""", bodyOf("/notifications").last())
        assertEquals("""{"channel":"general","frequency":"weekly"}""", bodyOf("/me/follows").last())
        assertEquals("""{"accept":"vouches"}""", bodyOf("/membership").last())
        assertEquals("""{"pubkey":"$ana","name":"Robo"}""", bodyOf("/agents").last())
        assertEquals(2, s.members.membership.value.vouches)
    }

    private fun dms(on: Boolean) = kotlinx.serialization.json.buildJsonObject { put("dms", kotlinx.serialization.json.JsonPrimitive(on)) }
    private fun requestsTo(path: String) = calls.count { it.path?.removePrefix("/api/v1") == path }

    /** Holds the next call to PATH in flight; its answer is FIRST. Returns the latch that lets it go. */
    private fun holdNext(path: String, first: Pair<Int, String>): java.util.concurrent.CountDownLatch {
        nextAnswers.getOrPut(path) { java.util.concurrent.ConcurrentLinkedQueue() }.add(first)
        return java.util.concurrent.CountDownLatch(1).also { gates[path] = it }
    }

    /** Every pass started so far has ended: a later call went out (passes never overlap). */
    private suspend fun passesDone(s: Session, store: MemoryStore) {
        answers["/username"] = 200 to """{"username":"marker","nip05":"marker@example.org"}"""
        s.claimUsername("marker")
        until("a later pass") { requestsTo("/username") > 0 && store.call("username") == null }
    }

    // QueuedCallsTest's flake (2026-12-08): a call replaced while its send was in flight, whose try failed, came back
    // from the pass's write-back and was sent again after the new one: the old value won.
    @Test
    fun aCallReplacedWhileItsSendIsInFlightIsNeverSentAgain() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/notifications"] = 200 to """{"dms":true}"""
        val gate = holdNext("/notifications", 503 to "{}")
        s.setNotifications(dms(false))
        until("in flight") { requestsTo("/notifications") == 1 }
        s.setNotifications(dms(true))
        assertEquals(1, store.outbox().count { it.callKey == "notifications:dms" })
        gates.remove("/notifications"); gate.countDown()
        s.flush()
        until("the new one out") { bodyOf("/notifications").contains("""{"set":{"dms":true}}""") && store.call("notifications:dms") == null }
        passesDone(s, store)
        delay(1500) // a written-back item would be tried again by now
        assertNull(store.call("notifications:dms"), "the replaced call is not back in the outbox")
        assertEquals(listOf("""{"set":{"dms":false}}""", """{"set":{"dms":true}}"""), bodyOf("/notifications"))
    }

    /** The channel's bell (Xavier, 2026-12-22): a read of the settings never undoes a change still in the outbox. */
    @Test
    fun aReadKeepsAChangeThatIsStillQueued() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/notifications"] = 503 to "{}"
        s.setNotifications(dms(false))
        assertEquals(false, s.notificationsNow.value?.dms, "live at once")
        until("tried once") { requestsTo("/notifications") >= 1 }
        delay(100)
        assertTrue(store.call("notifications:dms") != null, "still queued")
        answers["/notifications"] = 200 to """{"dms":true,"mentions":false}""" // the belfry doesn't have it yet
        val read = s.notificationSettings()
        assertEquals(false, read.dms, "my change stays")
        assertEquals(false, read.mentions, "the rest is the belfry's")
        assertEquals(false, s.notificationsNow.value?.dms)
    }

    @Test
    fun aCallDiscardedWhileItsSendIsInFlightAndFailsStaysDiscarded() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/notifications"] = 200 to """{"dms":false}"""
        val gate = holdNext("/notifications", 503 to "{}")
        s.setNotifications(dms(false))
        until("in flight") { requestsTo("/notifications") == 1 }
        val id = store.call("notifications:dms")!!.localId
        s.discard(id)
        assertNull(store.call("notifications:dms"))
        gates.remove("/notifications"); gate.countDown()
        passesDone(s, store)
        delay(1500)
        assertTrue(store.outbox().none { it.localId == id }, "not written back")
        assertEquals(1, requestsTo("/notifications"), "never tried again")
        val rec = s.sync.value.first { it.id == id }
        assertEquals(sh.belfry.core.outbox.SyncState.CANCELLED, rec.state)
        assertFalse(rec.open)
    }

    @Test
    fun aCallDiscardedWhileItsSendIsInFlightAndGoesThroughIsLoggedSent() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/notifications"] = 200 to """{"dms":false}"""
        val gate = holdNext("/notifications", 200 to """{"dms":false}""")
        s.setNotifications(dms(false))
        until("in flight") { requestsTo("/notifications") == 1 }
        val id = store.call("notifications:dms")!!.localId
        s.discard(id)
        assertEquals(sh.belfry.core.outbox.SyncState.CANCELLED, s.sync.value.first { it.id == id }.state)
        gates.remove("/notifications"); gate.countDown()
        until("logged as it happened") { s.sync.value.first { it.id == id }.state == sh.belfry.core.outbox.SyncState.CONFIRMED }
        passesDone(s, store)
        assertTrue(store.outbox().none { it.localId == id }, "not pending again")
        assertFalse(s.sync.value.first { it.id == id }.open)
        assertEquals(1, requestsTo("/notifications"))
    }

    @Test
    fun aCardRetiredAndAnAppDisconnectedGoAtOnce() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/cards/c-1/retire"] = 200 to """{"state":"retired"}"""
        answers["/remote-apps/7/disconnect"] = 200 to """{"ok":true}"""
        s.groupCards.retire(sh.belfry.core.net.GroupCard("c-1", false, "Sam", "b".repeat(64), 3))
        s.remoteApps.disconnect("7")
        until("out") { bodyOf("/cards/c-1/retire").isNotEmpty() && bodyOf("/remote-apps/7/disconnect").isNotEmpty() }
        until("done") { store.outbox().none { it.isCall } }
    }

    @Test
    fun aRepeatStillRunningIsAskedAgain() = runBlocking<Unit> {
        val (s, store, _) = started()
        answers["/username"] = 409 to """{"error":"in_progress"}"""
        s.claimUsername("ana")
        until("tried, still queued") { (store.call("username")?.tries ?: 0) > 0 }
        assertEquals(OutboxStatus.QUEUED, store.call("username")?.status)
        answers["/username"] = 200 to """{"username":"ana","nip05":"ana@example.org"}"""
        s.flush()
        until("done") { store.call("username") == null }
        assertEquals(1, clientIds("/username").toSet().size, "every try carries the same client_id")
    }

    @Test
    fun whichCallsTakeAClientId() {
        for (p in listOf("/username", "/group-roles", "/group-meta", "/applications", "/agent-requests", "/group-requests/decide", "/agents", "/cards/AB12CD/retire", "/events/x/checkin", "/roles/r1", "/roles/r1/delete")) assertTrue(Outbox.takesClientId(p), p)
        for (p in listOf("/mail-alias", "/notifications", "/me/follows", "/membership", "/remote-apps/7/disconnect", "/apply/verify", "/session/verify", null)) assertFalse(Outbox.takesClientId(p), "$p")
        assertEquals("local-0123456789abcdef", Outbox.clientId("local-0123456789abcdef"))
        val odd = Outbox.clientId("local demo settings!")
        assertTrue(Regex("^[A-Za-z0-9-]{8,64}$").matches(odd))
        assertEquals(odd, Outbox.clientId("local demo settings!"))
        assertTrue(Outbox.httpOutcome(409, "in_progress", "/username") is sh.belfry.core.outbox.SendOutcome.Error)
        assertEquals(sh.belfry.core.outbox.ErrorClass.RETRY, Outbox.classify((Outbox.httpOutcome(409, "in_progress", "/username") as sh.belfry.core.outbox.SendOutcome.Error).message))
    }

    @Test
    fun refusalsInFixedWords() {
        assertEquals("taken", Outbox.refusalCode("invalid: http 409 taken"))
        assertNull(Outbox.refusalCode("invalid: http 403"))
        assertNull(Outbox.refusalCode("http 503"))
        assertNull(Outbox.refusalCode(null))
        assertTrue(EventsApi.roleUnsupported("invalid: http 405"))
        assertTrue(EventsApi.roleUnsupported("invalid: http 404"))
        assertTrue(EventsApi.roleUnsupported("invalid: http 404 nope"))
        assertFalse(EventsApi.roleUnsupported("invalid: http 404 not_in_group"))
        assertFalse(EventsApi.roleUnsupported("invalid: http 403 not_allowed"))
        assertFalse(EventsApi.roleUnsupported(null))
        assertEquals("""{"channel":"g","pubkey":"p","role":"removed"}""", EventsApi.groupRoleBody("g", "p", "removed").toString())
        val call = OutboxItem("c", Target.API, Outbox.CALL_KIND, "", listOf(listOf("d", "username")), 1, path = "/username", body = "{}")
        assertTrue(call.isCall)
        assertEquals("username", call.callKey)
        assertFalse(call.isDecision)
        val meta = OutboxItem("m", Target.API, 9002, "", listOf(listOf("h", "g")), 1, path = "/group-meta", body = "{}")
        assertFalse(meta.isCall)
        assertNull(meta.callKey)
    }
}
