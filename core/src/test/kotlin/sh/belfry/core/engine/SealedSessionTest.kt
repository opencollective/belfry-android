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

    private val community: Community get() = Community.defaults("example.org").copy(
        groupsRelay = g.url, mainRelay = m.url, apiBase = api.url("/api").toString().trimEnd('/'),
    )

    /** FORMAT: the `encrypted` of a belfry.json this device read before; null = never read here (missing or failing). */
    private fun session(account: LocalSigner, device: LocalSigner, format: String? = sh.belfry.core.enc.EncFormatState.DOC_NONE, thisRun: Boolean = true, store: MemoryStore = MemoryStore(), vault: MemoryVault = MemoryVault()): Session {
        live.add(device.pubkey)
        val s = Session(community, store, account, http, scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC).let { if (format != null) it.formatKnownForTests(format, thisRun) else it }
        s.keyVault = vault
        s.deviceKeyOverride = device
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


    /**
     * N3: a correspondent becomes part of a sealed conversation through a real sealed message;
     * the live subscription is sent again and names them; their new roster arriving live moves the engine.
     */
    @Test fun liveRosterRefreshesThePerson() = runBlocking<Unit> {
        // Alice's chain, as an older app of hers made it, and its letterbox's secret on this phone
        val (aliceLb, aliceSecret) = KeyChain.newLetterbox()
        val t0 = System.currentTimeMillis() / 1000 - 60
        val r0 = phone.signNow(Roster.template(alice.pubkey, 1, null, aliceLb, listOf(phone.pubkey), true, t0))
        m.stored.add(r0); m.stored.add(alice.signNow(Anchor.template(r0.id, r0.id, t0)))
        val a = session(alice, phone)
        a.sealed!!.takeV1Secrets(mapOf(aliceLb to aliceSecret))
        until("connected") { m.authedAs != null }
        // Bob's ready chain on the relay (his device, his account key)
        val bob = LocalSigner.random(); val bobPhone = LocalSigner.random(); val bobTab = LocalSigner.random()
        val (lb, _) = KeyChain.newLetterbox()
        val t = System.currentTimeMillis() / 1000
        val r1 = bobPhone.signNow(Roster.template(bob.pubkey, 1, null, lb, listOf(bobPhone.pubkey), true, t))
        val a1 = bob.signNow(Anchor.template(r1.id, r1.id, t))
        m.stored.add(r1); m.stored.add(a1)
        // Bob writes to Alice, sealed to her head: received live, the conversation becomes sealed
        val rumor = sh.belfry.core.dm.GiftWrap.rumor(14, bob.pubkey, listOf(listOf("p", alice.pubkey)), "hello", t)
        val wrap = Sealing.seal(rumor, bobPhone, alice.pubkey, aliceLb, t)
        m.inject(wrap) // sent live only to subscriptions whose filters match it (#p Alice)
        until("the conversation is sealed") { a.sealed!!.sealedSince.containsKey("n:" + bob.pubkey) }
        until("the subscription names Bob", 10_000) { m.reqTexts.any { it.contains("\"#p\"") && it.contains(bob.pubkey) && it.contains("8560") } }
        val r2 = bobPhone.signNow(Roster.template(bob.pubkey, 2, r1.id, lb, listOf(bobPhone.pubkey, bobTab.pubkey), true, t + 1))
        val a2 = bob.signNow(Anchor.template(r1.id, r2.id, t + 1))
        m.inject(r2); m.inject(a2) // live only through the subscription that names Bob
        assertEquals("hello", a.dms.value.items.single().text, "an old message opens")
        until("Alice's phone follows Bob's new head") { a.sealed?.chainOf(bob.pubkey)?.head?.id == r2.id }
    }

    private val v1Kinds = setOf(Roster.KIND, Sealing.KEYS, Sealing.REQUEST, Sealing.CONFIRM, Sealing.SHARE)
    /** Version 1's key events by DEVICE or Alice: 8560 … 8564, and 30078 only as the sealed anchor (`d` belfry:sealed). */
    private fun v1By(device: LocalSigner) = m.published.filter {
        (it.pubkey == device.pubkey || it.pubkey == alice.pubkey) &&
            (it.kind in v1Kinds || (it.kind == Anchor.KIND && it.tags.any { t -> t.size >= 2 && t[0] == "d" && t[1] == Anchor.D }))
    }

    /** Whatever the belfry's format is: nothing of version 1 ever leaves (Xavier, 31 Dec 2026). */
    @Test fun nothingOfVersionOneLeaves() = runBlocking<Unit> {
        val a = session(alice, phone, format = null)
        until("connected") { m.authedAs != null }
        for (doc in listOf(sh.belfry.core.enc.EncFormatState.DOC_1, sh.belfry.core.enc.EncFormatState.DOC_3)) {
            a.formatReadForTests(doc)
            delay(2_000)
            assertEquals(emptyList<Int>(), v1By(phone).map { it.kind }, doc)
        }
        assertTrue(m.published.none { it.kind == 1059 })
    }

    /** What this phone kept from before (its letterbox's secret, the messages) still opens after the update, and one sealed the old way that comes later. */
    @Test fun oldMessagesOpenAfterARestart() = runBlocking<Unit> {
        val bob = LocalSigner.random(); val bobPhone = LocalSigner.random()
        val t = System.currentTimeMillis() / 1000 - 600
        val (aliceLb, aliceSecret) = KeyChain.newLetterbox()
        val (bobLb, _) = KeyChain.newLetterbox()
        for ((who, device, lb) in listOf(Triple(alice, phone, aliceLb), Triple(bob, bobPhone, bobLb))) {
            val r = device.signNow(Roster.template(who.pubkey, 1, null, lb, listOf(device.pubkey), true, t))
            m.stored.add(r); m.stored.add(who.signNow(Anchor.template(r.id, r.id, t)))
        }
        fun old(text: String, at: Long) = Sealing.seal(sh.belfry.core.dm.GiftWrap.rumor(14, bob.pubkey, listOf(listOf("p", alice.pubkey)), text, at), bobPhone, alice.pubkey, aliceLb, at)
        val store = MemoryStore(); val vault = MemoryVault()
        val before = session(alice, phone, store = store, vault = vault)
        before.sealed!!.takeV1Secrets(mapOf(aliceLb to aliceSecret))
        m.stored.add(old("from last week", t + 1))
        fun texts(s: Session) = s.dms.value.items.map { it.text }
        before.stop()
        val s1 = session(alice, phone, format = sh.belfry.core.enc.EncFormatState.DOC_3, store = store, vault = vault)
        until("an old one opens with the key kept", seen = { texts(s1).toString() }) { texts(s1) == listOf("from last week") }
        s1.stop()
        val s2 = session(alice, phone, format = sh.belfry.core.enc.EncFormatState.DOC_3, store = store, vault = vault)
        assertEquals(listOf("from last week"), texts(s2), "there at once")
        until("connected") { s2.status.value.online && m.authedAs != null }
        m.inject(old("one more from an old app", t + 2))
        until("a later one too", seen = { texts(s2).toString() }) { texts(s2).toSet() == setOf("from last week", "one more from an old app") }
        assertTrue(v1By(phone).isEmpty() && m.published.none { it.kind == 1059 })
    }
}
