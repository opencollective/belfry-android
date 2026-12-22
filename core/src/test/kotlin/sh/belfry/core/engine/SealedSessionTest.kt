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
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.sealed.Anchor
import sh.belfry.core.sealed.KeyChain
import sh.belfry.core.sealed.Roster
import sh.belfry.core.sealed.Sealing
import sh.belfry.core.sealed.SealedEngine
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The sealed side wired into a Session (the lead's re-review N2–N4), on the WebSocket fake relay
 * (AUTH required) and a fake /me/sessions: two devices of one account, a correspondent.
 */
class SealedSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1" && host != "::1" && host != "[::1]") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val g = FakeRelay().also { it.expect(8) }
    private val m = FakeRelay(requireAuth = true, strict = true).also { it.expect(8) }
    private val live = CopyOnWriteArrayList<String>() // client keys with a live chat session
    private val api = MockWebServer().also { srv ->
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                // sessions "opened" after every request (§5.2 step 2: a request before its session − 120 s asks): these tests
                // count requests and hand-overs, so a new device keeps waiting for Allow instead of being added at once
                if (path.endsWith("/me/sessions")) {
                    val rows = live.joinToString(",") { k ->
                        """{"application_name":"Belfry for Android","device":"Phone","bunker_pubkey":"${"cc".repeat(32)}","created_at":"2099-01-01T00:00:00Z","last_activity":"2026-11-21T00:00:00Z","client_pubkey":"$k","chat":true}"""
                    }
                    return MockResponse().setBody("""{"sessions":[$rows]}""").setHeader("Content-Type", "application/json")
                }
                return MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        srv.start()
    }
    private val sessions = ArrayList<Session>()
    /** Moves the sessions' clock forward (a device asks at most once a minute). */
    @Volatile private var skew = 0L

    private val community: Community get() = Community.defaults("example.org").copy(
        groupsRelay = g.url, mainRelay = m.url, apiBase = api.url("/api").toString().trimEnd('/'),
    )

    /** FORMAT: the `encrypted` of a belfry.json this device read before; null = never read here (missing or failing). */
    private fun session(account: LocalSigner, device: LocalSigner, format: String? = sh.belfry.core.enc.EncFormatState.DOC_NONE, thisRun: Boolean = true): Session {
        live.add(device.pubkey)
        val s = Session(community, MemoryStore(), account, http, scope, false, { System.currentTimeMillis() / 1000 + skew }, null, ZoneOffset.UTC).let { if (format != null) it.formatKnownForTests(format, thisRun) else it }
        s.keyVault = MemoryVault()
        s.deviceKeyOverride = device
        s.sealedPollMs = 300
        sessions.add(s)
        s.start()
        return s
    }

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        try { g.server.shutdown() } catch (e: Exception) { }
        try { m.server.shutdown() } catch (e: Exception) { }
        try { api.shutdown() } catch (e: Exception) { }
    }

    private suspend fun until(what: String, ms: Long = 15_000, seen: () -> String = { "" }, cond: suspend () -> Boolean) {
        if (withTimeoutOrNull(ms) { while (!cond()) delay(50); true } != true) fail("timed out waiting for: $what ${seen()}")
    }

    private val alice = LocalSigner.random()
    private val phone = LocalSigner.random()
    private val laptop = LocalSigner.random()

    private fun requestsBy(device: LocalSigner) = m.published.count { it.kind == Sealing.REQUEST && it.pubkey == device.pubkey }

    /** N2: a waiting device publishes one request per start, not one at start and another at AUTH. */
    @Test fun oneRequestPerStart() = runBlocking<Unit> {
        val a = session(alice, phone)
        until("the phone makes the first roster") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        val b = session(alice, laptop)
        until("the laptop waits") { b.sealed?.mine == SealedEngine.Mine.WAITING }
        delay(2_000) // several polls and the post-AUTH steps
        assertEquals(1, requestsBy(laptop), "one 8562, not two (asks ${b.sealed?.askTrace?.toList()})")
        // a reconnect, past the once-a-minute limit: exactly one more, then none
        skew += 120
        val opens = m.opens
        m.dropAll()
        until("both devices reconnected (opens $opens → ?)", 30_000) { m.opens >= opens + 2 }
        until("the laptop's engine heard of the drop", 10_000, seen = { "(asks ${b.sealed?.askTrace?.toList()}, closes ${m.closes}, laptop relay: ${b.mainRelayStats}, phone relay: ${a.mainRelayStats}, server sockets ${m.sockets.size})" }) {
            b.sealed?.askTrace?.contains("connection lost") == true
        }
        until("asked again after the reconnect", 20_000, seen = {
            "(requests ${requestsBy(laptop)}, mine ${b.sealed?.mine}, opens ${m.opens}, reqs ${m.reqs.size}, authed ${m.authedAs?.take(8)}, laptop main state ${b.status.value.main}, asks ${b.sealed?.askTrace?.toList()})"
        }) { requestsBy(laptop) >= 2 }
        delay(2_000)
        assertEquals(2, requestsBy(laptop), "one per connection")
    }

    /** N4: an IN_HEAD device that misses a rotation's hand-over asks for the keys. */
    @Test fun inHeadWithoutTheKeyAsks() = runBlocking<Unit> {
        val a = session(alice, phone)
        until("the phone makes the first roster") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        val b = session(alice, laptop)
        until("the laptop waits") { b.sealed?.mine == SealedEngine.Mine.WAITING }
        a.sealed!!.allow(laptop.pubkey)
        for (w in m.published.filter { it.kind == 1059 && it.tag("p") == laptop.pubkey }) b.sealed!!.onDeviceWrap(w)
        until("the laptop is in the head") { b.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        val before = requestsBy(laptop)
        // a third device comes and goes: a new letterbox, whose hand-over the laptop never gets
        val tab = LocalSigner.random(); live.add(tab.pubkey)
        a.sealed!!.allow(tab.pubkey)
        // the rotation's hand-over to the laptop is lost: dropped the moment it is published, never served
        m.onPublished = { _, ev -> if (ev.kind == 1059 && ev.tag("p") == laptop.pubkey) m.stored.remove(ev) }
        a.sealed!!.remove(tab.pubkey, revoke = false)
        skew += 120 // past the once-a-minute limit
        until("the laptop asks again", 20_000) { requestsBy(laptop) > before }
        assertTrue(b.sealed!!.inHeadWithoutKey)
    }

    /**
     * N3: a correspondent becomes part of a sealed conversation through a real sealed message;
     * the live subscription is sent again and names them; their new roster arriving live moves the engine.
     */
    @Test fun liveRosterRefreshesThePerson() = runBlocking<Unit> {
        val a = session(alice, phone)
        until("the phone makes the first roster") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        until("Alice's chain is ready") { a.sealed?.chainOf(alice.pubkey)?.ready == true }
        // Bob's ready chain on the relay (his device, his account key)
        val bob = LocalSigner.random(); val bobPhone = LocalSigner.random(); val bobTab = LocalSigner.random()
        val (lb, _) = KeyChain.newLetterbox()
        val t = System.currentTimeMillis() / 1000 + skew
        val r1 = bobPhone.signNow(Roster.template(bob.pubkey, 1, null, lb, listOf(bobPhone.pubkey), true, t))
        val a1 = bob.signNow(Anchor.template(r1.id, r1.id, t))
        m.stored.add(r1); m.stored.add(a1)
        // Bob writes to Alice, sealed to her head: received live, the conversation becomes sealed
        val aliceLb = a.sealed!!.chainOf(alice.pubkey)!!.head.lb
        val rumor = sh.belfry.core.dm.GiftWrap.rumor(14, bob.pubkey, listOf(listOf("p", alice.pubkey)), "hello", t)
        val wrap = Sealing.seal(rumor, bobPhone, alice.pubkey, aliceLb, t)
        m.inject(wrap) // sent live only to subscriptions whose filters match it (#p Alice)
        until("the conversation is sealed") { a.sealed!!.sealedSince.containsKey("n:" + bob.pubkey) }
        until("the subscription names Bob", 10_000) { m.reqTexts.any { it.contains("\"#p\"") && it.contains(bob.pubkey) && it.contains("8560") } }
        val r2 = bobPhone.signNow(Roster.template(bob.pubkey, 2, r1.id, lb, listOf(bobPhone.pubkey, bobTab.pubkey), true, t + 1))
        val a2 = bob.signNow(Anchor.template(r1.id, r2.id, t + 1))
        m.inject(r2); m.inject(a2) // live only through the subscription that names Bob
        until("Alice's phone follows Bob's new head") { a.sealed?.chainOf(bob.pubkey)?.head?.id == r2.id }
    }

    private val v1Kinds = setOf(Roster.KIND, Sealing.KEYS, Sealing.REQUEST, Sealing.CONFIRM, Sealing.SHARE)
    /** Version 1's key events by DEVICE or Alice: 8560 … 8564, and 30078 only as the sealed anchor (`d` belfry:sealed). */
    private fun v1By(device: LocalSigner) = m.published.filter {
        (it.pubkey == device.pubkey || it.pubkey == alice.pubkey) &&
            (it.kind in v1Kinds || (it.kind == Anchor.KIND && it.tags.any { t -> t.size >= 2 && t[0] == "d" && t[1] == Anchor.D }))
    }

    /**
     * The lead, 2026-12-22 (encrypted.md §12, §17.13): version 1's key events leave only on a belfry KNOWN as 1. belfry.json
     * missing or failing (never read here): nothing; then read as 3: still nothing, ever; then a later 1 changes nothing.
     */
    @Test fun neverReadOrThreeWritesNoVersionOne() = runBlocking<Unit> {
        val a = session(alice, phone, format = null)
        until("connected") { m.authedAs != null }
        delay(3_000) // the start, its AUTH steps and several polls
        assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, "belfry.json never read: no version-1 event")
        assertEquals(SealedEngine.Mine.UNKNOWN, a.sealed?.mine)
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_3)
        delay(3_000)
        assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, "format 3: no version-1 event")
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_1)
        delay(2_000)
        assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, "a 3 stays a 3")
    }

    /** Never read, then read as 1 (or with no `encrypted` object): what waited goes, the first roster is made. */
    @Test fun aFirstReadOfOneStartsVersionOne() = runBlocking<Unit> {
        val a = session(alice, phone, format = null)
        until("connected") { m.authedAs != null }
        delay(2_000)
        assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, "nothing before the read")
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_NONE)
        until("the phone makes the first roster after the read") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        assertTrue(v1By(phone).any { it.kind == Roster.KIND }, "its roster left")
    }

    /** A 1 kept from an earlier run is not enough (the belfry may have switched since): version 1 waits for this run's read. */
    @Test fun aKeptOneNeedsAReadThisRun() = runBlocking<Unit> {
        val a = session(alice, phone, format = sh.belfry.core.enc.EncFormatState.DOC_1, thisRun = false)
        until("connected") { m.authedAs != null }
        delay(3_000)
        assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, "a kept 1, not read this run: no version-1 event")
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_1)
        until("this run's read said 1: the first roster") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
    }

    /** The format turns out 3: waiting KEY events go, a person's message never (sent as queued, or held for format 3). */
    @Test fun aMessageQueuedTheOldWaySurvivesFormatThree() = runBlocking<Unit> {
        val a = session(alice, phone)
        until("the phone makes the first roster") { a.sealed?.mine == SealedEngine.Mine.IN_HEAD }
        val bob = LocalSigner.random()
        val conv = "n:${bob.pubkey}"
        a.sendDm(conv, "Still here") // returns the conversation, not the message
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_3)
        until("the message left or waits, never dropped", 15_000, seen = { a.dms.value.items.filter { it.conv == conv }.toString() }) {
            val item = a.dms.value.items.firstOrNull { it.conv == conv && it.text == "Still here" }
            item != null && item.failed == null && (m.published.any { it.kind == 1059 } || item.heldSince != null)
        }
        val before = v1By(phone).size
        delay(2_000)
        assertEquals(before, v1By(phone).size, "no version-1 key event after the 3")
    }

    /**
     * A kept 1 not confirmed by this run's read: a message waits, shown at once with its Why? while belfry.json keeps failing
     * (here it can't be reached at all), never sent as version 1 before the read; right after the read it goes.
     */
    @Test fun aMessageWaitsForThisRunsRead() = runBlocking<Unit> {
        val a = session(alice, phone, format = sh.belfry.core.enc.EncFormatState.DOC_1, thisRun = false)
        until("connected") { m.authedAs != null }
        val bob = LocalSigner.random()
        val conv = "n:${bob.pubkey}"
        a.sendDm(conv, "After the read")
        fun item() = a.dms.value.items.firstOrNull { it.conv == conv && it.text == "After the read" }
        until("shown at once, waiting with its why", 10_000, seen = { item().toString() }) { item()?.heldSince != null && item()?.heldWhy != null }
        delay(3_000) // belfry.json fails meanwhile (no network in tests)
        assertTrue(m.published.none { it.kind == 1059 && it.tags.any { t -> t.size >= 2 && t[0] == "p" && t[1] == bob.pubkey } }, "nothing sent before the read")
        assertTrue(item()?.failed == null, "still there, not failed")
        a.formatReadForTests(sh.belfry.core.enc.EncFormatState.DOC_1)
        until("sent right after the read", 15_000, seen = { item().toString() }) { item()?.heldSince == null && m.published.any { it.kind == 1059 } }
    }
}
