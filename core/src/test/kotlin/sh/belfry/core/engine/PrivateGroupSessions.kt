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

/** A vault that can refuse, as a phone's Keystore does now and then. */
class FlakyVault(private val mem: MemoryVault = MemoryVault()) : Vault by mem {
    @Volatile var refusesWrites = false
    @Volatile var refusesReads = false
    /** The records written so far can never be read again (the Keystore lost its key); new ones can. */
    private val lost = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun loses(name: String) { lost[name] = mem.get(name)!! }
    @Volatile var saysLost = false
    override fun lost(name: String): Boolean = saysLost && lost[name] != null && lost[name] == mem.get(name)
    /** What lies under NAME, readable or not. */
    fun raw(name: String): String? = mem.get(name)
    override fun get(name: String): String? = if (refusesReads) null else mem.get(name)?.takeIf { it != lost[name] }
    override fun has(name: String): Boolean = mem.get(name) != null
    override fun set(name: String, value: String) { if (!refusesWrites) mem.set(name, value) }
    /** Every write, in order. */
    val writes = CopyOnWriteArrayList<String>()
    override fun setChecked(name: String, value: String): Boolean = if (refusesWrites) false else { writes.add(name); mem.setChecked(name, value) }
}

/** A store that can refuse events, as a phone whose storage is full. */
class FlakyStore(private val mem: MemoryStore = MemoryStore()) : sh.belfry.core.store.Store by mem {
    @Volatile var full = false
    /** The outbox and the settings can't be written either. */
    @Volatile var fullBox = false
    private fun box() { if (fullBox) throw IOException("the storage is full") }
    override fun putOutbox(item: sh.belfry.core.outbox.OutboxItem) { box(); mem.putOutbox(item) }
    override fun dropOutbox(localId: String) { box(); mem.dropOutbox(localId) }
    /** Every setting ever written (what must never be kept is looked for here). */
    val written = CopyOnWriteArrayList<String>()
    override fun set(key: String, value: String) { box(); written.add("$key=$value"); mem.set(key, value) }
    override fun setAll(entries: Map<String, String>) { for ((k, v) in entries) set(k, v) }
    /** What it refused while [full]. */
    val refused = CopyOnWriteArrayList<Event>()
    /** Before events are kept (a slow phone). */
    @Volatile var onAdd: ((List<Event>) -> Unit)? = null
    override fun addEvents(events: List<Event>): List<Event> {
        onAdd?.invoke(events)
        if (full && events.isNotEmpty()) { refused.addAll(events); throw IOException("the storage is full") }
        return mem.addEvents(events)
    }
}

/** A whole session on fake relays, for private groups: me, Bob and Carol, one phone each. */
abstract class PrivateGroupSessions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1" && host != "::1" && host != "[::1]") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    protected val g = FakeRelay(requireAuth = true, strict = true).also { it.expect(8) }
    protected val m = FakeRelay(requireAuth = true, strict = true).also { it.expect(8) }
    protected val uploads = CopyOnWriteArrayList<ByteArray>()
    @Volatile protected var onUpload: (() -> Unit)? = null
    /** What the belfry's register says (`/whois`); null: it doesn't answer. */
    @Volatile protected var roles: Map<String, String>? = null
    /** What the belfry answers at a path, null: nothing of its own. */
    @Volatile protected var answers: ((String) -> String?)? = null
    @Volatile protected var onWhois: (() -> Unit)? = null
    /** The belfry can't be asked just now. */
    @Volatile protected var whoisDown = false
    protected val whoisAsked = java.util.concurrent.atomic.AtomicInteger()
    private val api = MockWebServer().also { srv ->
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (whoisDown && request.path == "/api/whois") return MockResponse().setResponseCode(503).setBody("{}")
                roles?.takeIf { request.path == "/api/whois" }?.let { said ->
                    whoisAsked.addAndGet(1)
                    onWhois?.invoke() // (this answer is what the register said before it)
                    return MockResponse().setBody(said.entries.joinToString(",", """{"people":{""", "}}") { (k, v) -> "\"$k\":\"$v\"" }).setHeader("Content-Type", "application/json")
                }
                answers?.invoke(request.path.orEmpty())?.let { return MockResponse().setBody(it).setHeader("Content-Type", "application/json") }
                if (request.path != "/upload") return MockResponse().setResponseCode(404).setBody("{}")
                uploads.add(request.body.readByteArray())
                val n = uploads.size
                onUpload?.invoke()
                return MockResponse().setBody("""{"url":"https://files.example.org/$n"}""").setHeader("Content-Type", "application/json")
            }
        }
        srv.start()
    }

    protected val belfrySecret = Keys.generateSecret()
    protected val relayKey = LocalSigner.random()
    protected val account = LocalSigner.random()
    protected val bob = LocalSigner.random()
    protected val carol = LocalSigner.random()
    protected val phone = LocalSigner.random()
    protected val bobPhone = LocalSigner.random()
    protected val carolPhone = LocalSigner.random()
    protected open val gid = "pod-garden-00"
    /** What a private group's metadata says of it. */
    protected open val privateSays = listOf(listOf("private"), listOf("closed"))
    protected val t0 = System.currentTimeMillis() / 1000 - 600
    protected val store = FlakyStore()
    protected val sessions = ArrayList<Session>()

    /** What happens while the signer is asked (null: nothing). */
    @Volatile protected var onSign: (suspend (EventTemplate) -> Unit)? = null
    /** The signer doesn't answer when something is to be opened. */
    @Volatile protected var signerSilent = false
    protected val asked = CopyOnWriteArrayList<Int>()
    /** The last answer to "how does a write go now" (for a failure's words). */
    @Volatile protected var decided: EncWrite? = null
    private val signer = object : Signer by account {
        override suspend fun nip44Decrypt(peer: String, payload: String): String { if (signerSilent) throw sh.belfry.core.nostr.SignerTimeout(); return account.nip44Decrypt(peer, payload) }
        override suspend fun sign(template: EventTemplate): Event { asked.add(template.kind); onSign?.invoke(template); return account.sign(template) }
    }

    /** Where the phone keeps its secrets. */
    protected val vault = FlakyVault()

    @AfterTest fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        for (s in listOf(g.server, m.server, api)) try { s.shutdown() } catch (e: Exception) { /* sockets still open */ }
    }

    protected suspend fun until(what: String, ms: Long = 20_000, cond: suspend () -> Boolean) {
        if (withTimeoutOrNull(ms) { while (!cond()) delay(20); true } != true)
            fail("timed out waiting for: $what; outbox ${store.outbox().map { "${it.kind} ${it.error}" }}; groups relay got ${g.published.map { it.kind }}; community relay got ${m.published.map { it.kind }}; private messages ${sessions.lastOrNull()?.dms?.value?.items?.map { "${it.kind} held ${it.heldSince != null} ${it.heldWhy} failed ${it.failed}" }}; decided $decided; ${sessions.lastOrNull()?.enc3?.storeWords()}; here ${sessions.map { it.enc3?.here() }}; main asked ${m.reqTexts.filter { "857" in it }.takeLast(3)}")
    }

    protected fun meta(private: Boolean, at: Long): Event = relayKey.signNow(EventTemplate(39000, "",
        listOf(listOf("d", gid), listOf("name", "Garden")) + if (private) privateSays else listOf(listOf("public"), listOf("open")), at))

    protected fun members(at: Long, vararg who: LocalSigner): Event =
        relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", gid)) + who.map { listOf("p", it.pubkey) }, at))

    private fun list(who: LocalSigner, device: LocalSigner): Event =
        Enc.signWith(belfrySecret, Enc.LIST, t0, listOf(listOf("p", who.pubkey), listOf("n", "1"), listOf("device", device.pubkey)), "")

    protected fun session(private: Boolean, guest: GuestInfo? = null, format: String = EncFormatState.DOC_3): Session {
        val state = listOf(meta(private, t0), members(t0, account, bob, carol))
        store.addEvents(state)
        g.stored.addAll(state)
        m.stored.addAll(listOf(list(account, phone), list(bob, bobPhone), list(carol, carolPhone)))
        return phoneStarts(guest = guest, format = format)
    }

    /** The app on this phone, opened on what is kept there (not connected yet). DEAD: no relay can be reached. */
    protected fun phoneStarts(dead: Boolean = false, guest: GuestInfo? = null, formatKnown: Boolean = true, format: String = EncFormatState.DOC_3): Session {
        val c = Community.defaults("example.org").copy(groupsRelay = if (dead) "ws://localhost:9" else g.url, mainRelay = if (dead) "ws://localhost:9" else m.url, belfryPubkey = Enc.pub(belfrySecret),
            apiBase = api.url("/api").toString().trimEnd('/'), blossom = api.url("/").toString().trimEnd('/'))
        val s = Session(c, store, signer, http, scope, false, { System.currentTimeMillis() / 1000 }, guest, ZoneOffset.UTC, testDevice = phone, vault = vault).also { if (formatKnown) it.formatKnownForTests(format) }
        s.relayInfoRead = { RelayInfo.Read.Key(relayKey.pubkey) }
        sessions.add(s)
        return s
    }

    /** Another device of mine, with KEPT as its storage (not connected yet). */
    protected fun otherDevice(kept: sh.belfry.core.store.Store): Session {
        val c = Community.defaults("example.org").copy(groupsRelay = g.url, mainRelay = m.url, belfryPubkey = Enc.pub(belfrySecret),
            apiBase = api.url("/api").toString().trimEnd('/'), blossom = api.url("/").toString().trimEnd('/'))
        val s = Session(c, kept, signer, http, scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC, testDevice = LocalSigner.random(), vault = MemoryVault()).also { it.formatKnownForTests(EncFormatState.DOC_3) }
        s.relayInfoRead = { RelayInfo.Read.Key(relayKey.pubkey) }
        sessions.add(s)
        return s
    }

    protected suspend fun started(private: Boolean, guest: GuestInfo? = null): Session = session(private, guest).also { s ->
        s.start()
        until("the group as the relay's key says it") { s.world.value.groupMetaTrusted && s.world.value.group(gid)?.isPrivate == private }
        until("both relays") { s.status.value.online && m.authedAs != null && g.authedAs != null }
        until("a write can be decided") { s.encWriteGroup(gid, 9).also { decided = it }.let { if (private) it is EncWrite.V3 else it is EncWrite.Clear } }
    }

    /** E reaches this phone, as from another member's; back once it is in the log, before the screens are drawn again. */
    protected suspend fun arrives(e: Event) {
        g.inject(e)
        until("the change is here") { store.allEvents().any { it.id == e.id } }
    }

    protected fun now() = System.currentTimeMillis() / 1000

    protected fun inClear() = g.published.filter { it.kind == 9 || it.kind == 1985 || it.kind == Typing.KIND }
}
