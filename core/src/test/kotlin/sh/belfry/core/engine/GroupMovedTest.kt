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
import sh.belfry.core.crypto.Keys
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncFormatState
import sh.belfry.core.enc.EncWrite
import sh.belfry.core.model.MessageButton
import sh.belfry.core.net.Community
import sh.belfry.core.net.RelayInfo
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A group becomes private, or someone is taken out of it, while a message is on its way out: its files go up, the signer signs, and
 * only then does it leave. Nothing decided before that may still hold (the lead and belfry-ios, 2026-12-23). A whole session on fake
 * relays: me, Bob and Carol, one phone each.
 */
class GroupMovedTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1" && host != "::1" && host != "[::1]") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val g = FakeRelay(requireAuth = true, strict = true).also { it.expect(8) }
    private val m = FakeRelay(requireAuth = true, strict = true).also { it.expect(8) }
    private val uploads = CopyOnWriteArrayList<ByteArray>()
    @Volatile private var onUpload: (() -> Unit)? = null
    private val api = MockWebServer().also { srv ->
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/upload") return MockResponse().setResponseCode(404).setBody("{}")
                uploads.add(request.body.readByteArray())
                val n = uploads.size
                onUpload?.invoke()
                return MockResponse().setBody("""{"url":"https://files.example.org/$n"}""").setHeader("Content-Type", "application/json")
            }
        }
        srv.start()
    }

    private val belfrySecret = Keys.generateSecret()
    private val relayKey = LocalSigner.random()
    private val account = LocalSigner.random()
    private val bob = LocalSigner.random()
    private val carol = LocalSigner.random()
    private val phone = LocalSigner.random()
    private val bobPhone = LocalSigner.random()
    private val carolPhone = LocalSigner.random()
    private val gid = "pod-garden-00"
    private val t0 = System.currentTimeMillis() / 1000 - 600
    private val store = MemoryStore()
    private val sessions = ArrayList<Session>()

    /** What happens while the signer is asked (null: nothing). */
    @Volatile private var onSign: (suspend (EventTemplate) -> Unit)? = null
    private val asked = CopyOnWriteArrayList<Int>()
    /** The last answer to "how does a write go now" (for a failure's words). */
    @Volatile private var decided: EncWrite? = null
    private val signer = object : Signer by account {
        override suspend fun sign(template: EventTemplate): Event { asked.add(template.kind); onSign?.invoke(template); return account.sign(template) }
    }

    @AfterTest fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        for (s in listOf(g.server, m.server, api)) try { s.shutdown() } catch (e: Exception) { /* sockets still open */ }
    }

    private suspend fun until(what: String, ms: Long = 20_000, cond: suspend () -> Boolean) {
        if (withTimeoutOrNull(ms) { while (!cond()) delay(20); true } != true)
            fail("timed out waiting for: $what; outbox ${store.outbox().map { "${it.kind} ${it.error}" }}; groups relay got ${g.published.map { it.kind }}; decided $decided; here ${sessions.map { it.enc3?.here() }}; main asked ${m.reqTexts.filter { "857" in it }.takeLast(3)}")
    }

    private fun meta(private: Boolean, at: Long): Event = relayKey.signNow(EventTemplate(39000, "",
        listOf(listOf("d", gid), listOf("name", "Garden")) + if (private) listOf(listOf("private"), listOf("closed")) else listOf(listOf("public"), listOf("open")), at))

    private fun members(at: Long, vararg who: LocalSigner): Event =
        relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", gid)) + who.map { listOf("p", it.pubkey) }, at))

    private fun list(who: LocalSigner, device: LocalSigner): Event =
        Enc.signWith(belfrySecret, Enc.LIST, t0, listOf(listOf("p", who.pubkey), listOf("n", "1"), listOf("device", device.pubkey)), "")

    private fun session(private: Boolean): Session {
        val state = listOf(meta(private, t0), members(t0, account, bob, carol))
        store.addEvents(state)
        g.stored.addAll(state)
        m.stored.addAll(listOf(list(account, phone), list(bob, bobPhone), list(carol, carolPhone)))
        val c = Community.defaults("example.org").copy(groupsRelay = g.url, mainRelay = m.url, belfryPubkey = Enc.pub(belfrySecret),
            apiBase = api.url("/api").toString().trimEnd('/'), blossom = api.url("/").toString().trimEnd('/'))
        val s = Session(c, store, signer, http, scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC, testDevice = phone).formatKnownForTests(EncFormatState.DOC_3)
        s.keyVault = MemoryVault()
        s.relayInfoRead = { RelayInfo.Read.Key(relayKey.pubkey) }
        sessions.add(s)
        return s
    }

    private suspend fun started(private: Boolean): Session = session(private).also { s ->
        s.start()
        until("the group as the relay's key says it") { s.world.value.groupMetaTrusted && s.world.value.group(gid)?.isPrivate == private }
        until("both relays") { s.status.value.online && m.authedAs != null && g.authedAs != null }
        until("a write can be decided") { s.encWriteGroup(gid, 9).also { decided = it }.let { if (private) it is EncWrite.V3 else it is EncWrite.Clear } }
    }

    /** E reaches this phone, as from another member's; back once it is in the log, before the screens are drawn again. */
    private suspend fun arrives(e: Event) {
        g.inject(e)
        until("the change is here") { store.allEvents().any { it.id == e.id } }
    }

    private fun now() = System.currentTimeMillis() / 1000

    private fun inClear() = g.published.filter { it.kind == 9 || it.kind == 1985 || it.kind == Typing.KIND }

    @Test fun privateWhileTheSignerSigns() = runBlocking<Unit> {
        val s = started(private = false)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == 9 && done.compareAndSet(false, true)) arrives(meta(true, now())) }
        val photo = "the words of a photo, in clear".toByteArray()
        s.postMessage(gid, "For the group only", listOf(NewAttachment("a.jpg", "image/jpeg", photo)))
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertTrue(done.get(), "it had been decided in clear")
        assertEquals(emptyList(), inClear(), "never in clear")
        assertTrue(g.published.indexOfFirst { it.kind == Enc.KEY } in 0 until g.published.indexOfFirst { it.kind == Enc.MSG }, "its key first")
        // the file went up again, encrypted, and the message names that one
        assertEquals(2, uploads.size)
        assertFalse(uploads[1].contentEquals(photo))
        val said = store.allEvents().single { it.kind == 9 && it.content.startsWith("For the group only") }
        assertTrue(said.content.endsWith("/2"), said.content)
        assertTrue(assertNotNull(said.tags.singleOrNull { it[0] == "imeta" }).any { it.startsWith("decryption-key ") })
        s.settle()
        assertEquals(1, s.world.value.messages(gid).size, "shown once")
    }

    @Test fun privateWhileAFileGoesUp() = runBlocking<Unit> {
        val s = started(private = false)
        onUpload = { onUpload = null; runBlocking { arrives(meta(true, now())) } }
        s.postMessage(gid, "Two photos", listOf(NewAttachment("a.jpg", "image/jpeg", "first photo".toByteArray()), NewAttachment("b.jpg", "image/jpeg", "second photo".toByteArray())))
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(emptyList(), inClear())
        assertFalse(9 in asked, "nobody was asked to sign it in clear")
        assertEquals(listOf("first photo"), uploads.map { String(it) }.filter { it.endsWith("photo") }, "the second never went up in clear")
        assertEquals(3, uploads.size)
    }

    /** Someone taken out while the signer signs gets no key to what is sent after. */
    @Test fun takenOutWhileTheSignerSigns() = runBlocking<Unit> {
        val s = started(private = true)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == Enc.MSG && done.compareAndSet(false, true)) arrives(members(now(), account, bob)) }
        s.postMessage(gid, "Without Carol")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertTrue(done.get())
        val msg = g.published.single { it.kind == Enc.MSG }
        val key = Enc.one(msg, "d")!!
        assertEquals(setOf(phone.pubkey, bobPhone.pubkey), s.enc3Groups!!.entriesOf(gid, key).toSet(), "who can open it")
        assertEquals(emptyList(), inClear())
    }

    @Test fun aPressIsNotSentInClear() = runBlocking<Unit> {
        val s = started(private = false)
        arrives(bob.signNow(EventTemplate(9, "Shall we?", listOf(listOf("h", gid)), now())))
        until("Bob's message") { s.world.value.messages(gid).isNotEmpty() }
        onSign = { t -> if (t.kind == 1985) arrives(meta(true, now())) }
        val x = runCatching { s.pressButton(gid, s.world.value.messages(gid).single(), MessageButton("yes", "Yes", "primary", "")) }.exceptionOrNull()
        assertEquals("not_sent", assertIs<ActionException>(x).code)
        assertEquals(emptyList(), inClear())
    }

    @Test fun typingIsNotSentInClear() = runBlocking<Unit> {
        val s = started(private = false)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == Typing.KIND) { arrives(meta(true, now())); done.set(true) } }
        s.typed(TypingPlace(group = gid), "Hel")
        until("the signer was asked") { done.get() }
        delay(500)
        assertEquals(emptyList(), inClear())
    }

    /** A write is decided on the log as it is, not on the world the screens drew last (drawn again some 100 ms later). */
    @Test fun decidedOnTheLog() = runBlocking<Unit> {
        val s = session(private = false)
        s.refreshRelayKey(true)
        assertIs<EncWrite.Clear>(s.encWriteGroup(gid, 9))
        for (i in 1..20) {
            val private = i % 2 == 1
            s.arrivedForTests(listOf(bob.signNow(EventTemplate(0, """{"name":"Bob $i"}""", emptyList(), t0 + i)))) // the world is drawn now, and not again for a while
            s.arrivedForTests(listOf(meta(private, t0 + i)))
            val w = s.encWriteGroup(gid, 9)
            assertEquals(!private, w is EncWrite.Clear, "$i: $w")
        }
    }
}
