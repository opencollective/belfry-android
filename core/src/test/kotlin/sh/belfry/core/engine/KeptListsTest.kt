package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import sh.belfry.core.net.AgentRequest
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.Community
import sh.belfry.core.net.GroupCard
import sh.belfry.core.net.MailForward
import sh.belfry.core.net.MyAgent
import sh.belfry.core.net.MyAgents
import sh.belfry.core.net.RemoteApp
import sh.belfry.core.net.SessionInfo
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.store.Store
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-72 "Local first": the lists the belfry answers are kept in the session's store and drawn from at once. */
class KeptListsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Only local fakes: a test never touches a real belfry. */
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val servers = ArrayList<MockWebServer>()
    private val sessions = ArrayList<Session>()
    private val pk = "c".repeat(64)

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        servers.forEach { try { it.shutdown() } catch (e: Exception) { } }
    }

    private fun session(store: Store, key: LocalSigner, apiBase: String): Session {
        val c = Community.defaults("example.org").copy(
            apiBase = apiBase, admins = listOf(key.pubkey),
            groupsRelay = "ws://localhost:9", mainRelay = "ws://localhost:9", blossom = "http://localhost:9",
        )
        return Session(c, store, key, http, scope, false, { 1_800_000_000 }, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }
    }

    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    // ---- the round trips ----

    @Test
    fun eachListComesBackAsItWasKept() {
        val reqs = listOf(
            BelfryRequest(4, "Lina", "Pottery", "2026-11-19", 1, true, "lina@example.org", username = "lina", verified = true, failed = true),
            BelfryRequest(5, "Omar", "Garden", "2026-11-16", 0, false, null, kind = "guest", channels = listOf("garden"), inviter = "Ana", pubkey = pk, since = "2026-11-10"),
        )
        assertEquals(reqs, Kept.requests(Kept.requestsJson(reqs)))
        val agents = listOf(AgentRequest(21, pk, "Minutes bot", "Writes the minutes.", "2026-11-16", true))
        assertEquals(agents, Kept.agentRequests(Kept.agentRequestsJson(agents)))
        val sess = listOf(
            SessionInfo("Belfry", "Pixel 8", "sh.belfry.app://connect", "d".repeat(64), "2026-11-01T10:00:00Z", "2026-12-01T10:00:00Z", pk, true),
            SessionInfo("Other app", null, "https://other.example", "e".repeat(64), "2026-11-02", null),
        )
        assertEquals(sess, Kept.sessions(Kept.sessionsJson(sess)))
        assertEquals(emptyList(), Kept.sessions(Kept.sessionsJson(emptyList())), "none kept is not nothing kept")
        val mine = MyAgents(listOf(MyAgent(pk, "Minutes bot", "2026-11-16")), 2)
        assertEquals(mine, Kept.myAgents(Kept.myAgentsJson(mine)))
        val apps = listOf(RemoteApp("7", "Git Workshop", "https://gitworkshop.dev", "gitworkshop.dev", null, true, 1_700_000_000, null, 1_800_000_000))
        assertEquals(apps, Kept.remoteApps(Kept.remoteAppsJson(apps)))
        // nothing secret goes in: no token, no code
        val text = Kept.sessionsJson(sess).toString() + Kept.remoteAppsJson(apps)
        assertTrue("token" !in text && "secret" !in text)
    }

    @Test
    fun aForwardOrACardKeptAsNoneIsNotNothingKept() {
        val store = MemoryStore()
        assertNull(Kept.forward(store, "general"))
        Kept.keepForward(store, "general", null)
        assertEquals(KeptAnswer<MailForward>(null), Kept.forward(store, "general"))
        val f = MailForward("ops@outside.org", false, pk, 1_700_000_000, true)
        Kept.keepForward(store, "garden", f)
        assertEquals(f, Kept.forward(store, "garden")?.value)
        assertEquals(KeptAnswer<MailForward>(null), Kept.forward(store, "general"), "one channel's never touches another's")

        assertNull(Kept.card(store, "pod"))
        val card = GroupCard("ABCD23", true, "Sam Carter", pk, 8)
        Kept.keepCard(store, "pod", card)
        assertEquals(card, Kept.card(store, "pod")?.value)
        Kept.keepCard(store, "pod", null)
        assertEquals(KeptAnswer<GroupCard>(null), Kept.card(store, "pod"))
    }

    @Test
    fun publicEventsKeepTheBelfrysObjectsButNeverATicket() {
        val raw = parseJsonOrNull("""{"d":"abc123","coord":"31923:x:abc123","group":"abc123","title":"Repair café","start":"2026-12-10T18:00:00Z","me":{"ticket_code":"SECRET1"}}""").obj()!!
        val kept = Kept.publicEventsJson(listOf(raw))
        assertTrue("SECRET1" !in kept.toString())
        val back = Kept.publicEvents(kept, "example.org")
        assertEquals(listOf("Repair café"), back.map { it.title })
    }

    @Test
    fun badJsonKeepsNothing() {
        val store = MemoryStore()
        for (bad in listOf("{", "[]", "null", "{\"applications\":7}", "")) {
            store.set(Kept.REQUESTS, bad)
            assertEquals(emptyList(), Kept.read(store, Kept.REQUESTS, Kept::requests) ?: emptyList(), bad)
            store.set(Kept.SESSIONS, bad)
            assertNull(Kept.read(store, Kept.SESSIONS, Kept::sessions), bad)
        }
    }

    // ---- the refresh rules ----

    @Test
    fun requestsAreKeptAsShownAndANetworkFailureKeepsThem() = runBlocking<Unit> {
        val server = MockWebServer().also { it.start(); servers.add(it) }
        val base = server.url("/api/v1").toString()
        val store = MemoryStore()
        val key = LocalSigner.random()
        // a decision on request 2 waits in the outbox
        store.putOutbox(OutboxItem("local-a2", Target.API, Outbox.DECIDE_KIND, "", listOf(listOf("d", "application:2")), 300,
            path = Outbox.DECIDE_APPLICATION, body = """{"decide":2,"approve":true}"""))
        val s = session(store, key, base)
        assertTrue(s.members.requests.value.isEmpty())
        server.enqueue(json(200, """{"applications":[{"id":1,"name":"A"},{"id":2,"name":"B"},{"id":3,"name":"C","failed":true}]}"""))
        server.enqueue(json(200, """{"requests":[{"id":21,"pubkey":"$pk","name":"Bot"}]}"""))
        s.members.refreshRequests()
        assertEquals(listOf(1, 3), s.members.requests.value.map { it.id })
        assertEquals(listOf(21), s.members.agentRequests.value.map { it.id })
        // kept as shown: the queued decision's row is not in the store either
        assertEquals(listOf(1, 3), Kept.read(store, Kept.REQUESTS, Kept::requests)?.map { it.id })

        // the next launch, offline: the kept lists at once, and a refresh with no answer keeps them
        val offline = session(store, key, "http://localhost:9/api/v1")
        assertEquals(listOf(1, 3), offline.members.requests.value.map { it.id })
        assertEquals(listOf(21), offline.members.agentRequests.value.map { it.id })
        offline.members.refreshRequests()
        assertEquals(listOf(1, 3), offline.members.requests.value.map { it.id })
        assertEquals(listOf(21), offline.members.agentRequests.value.map { it.id })
        assertEquals(listOf(1, 3), Kept.read(store, Kept.REQUESTS, Kept::requests)?.map { it.id })

        // a decision removes the row from the kept copy too
        offline.members.decide(offline.members.requests.value.first { it.id == 1 }, true)
        offline.members.decideAgent(offline.members.agentRequests.value.first(), false)
        assertEquals(listOf(3), Kept.read(store, Kept.REQUESTS, Kept::requests)?.map { it.id })
        assertEquals(emptyList(), Kept.read(store, Kept.AGENT_REQUESTS, Kept::agentRequests))
    }

    @Test
    fun aRefusalForWhoIAmEmptiesTheKeptLists() = runBlocking<Unit> {
        val server = MockWebServer().also { it.start(); servers.add(it) }
        val store = MemoryStore()
        Kept.put(store, Kept.REQUESTS, Kept.requestsJson(listOf(BelfryRequest(1, "A", "", "", 0, false, null))))
        Kept.put(store, Kept.AGENT_REQUESTS, Kept.agentRequestsJson(listOf(AgentRequest(21, pk, "Bot", "", "", false))))
        val s = session(store, LocalSigner.random(), server.url("/api/v1").toString())
        assertEquals(1, s.members.requests.value.size)
        server.enqueue(json(403, """{"error":"not_admin"}"""))
        server.enqueue(json(403, """{"error":"not_admin"}"""))
        s.members.refreshRequests()
        assertTrue(s.members.requests.value.isEmpty())
        assertTrue(s.members.agentRequests.value.isEmpty())
        assertEquals(emptyList(), Kept.read(store, Kept.REQUESTS, Kept::requests))
        assertEquals(emptyList(), Kept.read(store, Kept.AGENT_REQUESTS, Kept::agentRequests))
    }

    @Test
    fun theOtherReadsAreKeptAfterEachAnswer() = runBlocking<Unit> {
        val server = MockWebServer().also { it.start(); servers.add(it) }
        val store = MemoryStore()
        val key = LocalSigner.random()
        val s = session(store, key, server.url("/api/v1").toString())
        assertNull(s.keptSessions())
        assertNull(s.keptMyAgents())
        assertNull(s.remoteApps.apps.value)
        assertNull(s.members.keptMailForward("general"))

        server.enqueue(json(200, """{"sessions":[{"application_name":"Belfry","device":"Pixel 8","bunker_pubkey":"${"d".repeat(64)}","created_at":"2026-11-01","chat":true}]}"""))
        s.sessions()
        server.enqueue(json(200, """{"agents":[{"pubkey":"$pk","name":"Bot","since":"2026-11-16"}],"limit":1}"""))
        s.myAgents()
        server.enqueue(json(200, """{"apps":[{"id":"7","name":"Git Workshop","host":"gitworkshop.dev","created":1700000000}]}"""))
        s.remoteApps.refresh()
        server.enqueue(json(200, """{"forward":{"address":"ops@outside.org","state":"on","set_by":"$pk","since":1700000000}}"""))
        s.members.mailForward("general")

        // the next launch, before any answer
        val next = session(store, key, "http://localhost:9/api/v1")
        assertEquals(listOf("Pixel 8"), next.keptSessions()?.map { it.device })
        assertEquals(0, next.keptMyAgents()?.room)
        assertEquals(listOf("Git Workshop"), next.remoteApps.apps.value?.map { it.label })
        assertEquals("ops@outside.org", next.members.keptMailForward("general")?.value?.address)
        assertEquals(true, next.members.keptMailForward("general")?.value?.on)
    }
}
