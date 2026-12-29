package sh.belfry.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import sh.belfry.core.crypto.B64
import sh.belfry.core.crypto.Nip04
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.net.Access
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.Backoff
import sh.belfry.core.net.BelfryApi
import sh.belfry.core.net.BunkerSigner
import sh.belfry.core.net.Connections
import sh.belfry.core.net.BunkerUrl
import sh.belfry.core.net.Community
import sh.belfry.core.net.Discovery
import sh.belfry.core.net.Filters
import sh.belfry.core.net.InviteLink
import sh.belfry.core.net.Relay
import sh.belfry.core.net.RelayException
import sh.belfry.core.net.RelayState
import sh.belfry.core.net.SignIn
import sh.belfry.core.net.SignInException
import sh.belfry.core.net.SignInFailure
import sh.belfry.core.net.encodeURIComponent
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.SignerTimeout
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.isValid
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** A tiny relay on MockWebServer: stores events, answers REQ / EVENT / AUTH; can play the remote signer. */
class FakeRelay(
    private val requireAuth: Boolean = false,
    /** Before AUTH, a REQ is answered with only these events (a relay that shows anyone its public part); null: CLOSED auth-required. */
    private val publicBeforeAuth: ((Event) -> Boolean)? = null,
    /** The AUTH challenge comes only after the first REQ was answered (the web's 458704e case). */
    private val lateAuth: Boolean = false,
    /**
     * Like a real relay: REQs match authors, #p / #d / #e / #h and until too, and a stored event is sent live
     * to each authenticated socket whose open subscription matches it (the lead's fourth review).
     */
    private val strict: Boolean = false,
    /** The AUTH challenge comes this long after the socket opens (rnostr: about 1.5 s; the web's /authreq/on). */
    private val authDelayMs: Long = 0,
) : WebSocketListener() {
    /** AUTH per socket (a second client's reconnect doesn't sign out the first). */
    private val authBy = java.util.concurrent.ConcurrentHashMap<WebSocket, String>()
    /** Open subscriptions per socket (strict mode's live sending). */
    private val subsBy = java.util.concurrent.ConcurrentHashMap<WebSocket, java.util.concurrent.ConcurrentHashMap<String, List<JsonObject>>>()
    /** False: this relay never asks for AUTH (it stays public-only). */
    @Volatile var sendAuth = true
    val server = MockWebServer()
    val challenge = "challenge-1234"
    val reqs = CopyOnWriteArrayList<String>()
    val stored = CopyOnWriteArrayList<Event>()
    val published = CopyOnWriteArrayList<Event>()
    val sockets = CopyOnWriteArrayList<WebSocket>()
    /** Every sign-in as it came, right or wrong. */
    val signIns = CopyOnWriteArrayList<Event>()
    /** The last key that signed in, on any socket. */
    @Volatile var authedAs: String? = null
    @Volatile var opens = 0
    /** content → refusal reason */
    val refuse = HashMap<String, String>()
    /** Handles an event itself (the remote signer); true = handled, no OK sent by the relay. */
    @Volatile var onPublished: ((WebSocket, Event) -> Unit)? = null
    /** Every REQ as sent (to check what a client asks for). */
    val reqTexts = CopyOnWriteArrayList<String>()
    /** CLOSE every REQ even after AUTH (a relay that refuses the query): a CLOSED is no answer. */
    @Volatile var closeReqs = false
    /** The same for these subscriptions only (their ids on the wire). */
    @Volatile var closeSubs: ((String) -> Boolean)? = null
    /** What [closeReqs] says. */
    @Volatile var closeReason = "error: not now"
    /** At most this many events per filter, the newest (rnostr's max_limit). */
    @Volatile var cut = Int.MAX_VALUE
    /** After each answered REQ. */
    @Volatile var onAnswered: ((List<JsonObject>) -> Unit)? = null
    /** Every answer comes this late. */
    @Volatile var slowMs = 0L
    /** How many sign-ins get no answer at all (their sockets go on answering everything else). */
    @Volatile var silentAuths = 0
    val auths = java.util.concurrent.atomic.AtomicInteger()
    /** Refuses an event by what it is (a reason), before [refuse]; null: not refused. */
    @Volatile var refuseEvent: ((Event) -> String?)? = null

    val url: String get() = server.url("/").toString().replace("http://", "ws://")

    fun expect(connections: Int = 1) = repeat(connections) { server.enqueue(MockResponse().withWebSocketUpgrade(this)) }

    fun dropAll() = sockets.forEach { it.close(1001, "bye") }

    /** Sockets that stay open and answer nothing any more (a phone that slept: the socket looks up, it is dead). */
    val deaf: MutableSet<WebSocket> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    fun deafen() {
        // the server sees a socket a moment after the client does: wait for it, or it would stay deaf to nothing
        val end = System.currentTimeMillis() + 5000
        while (sockets.size < opens || sockets.isEmpty()) { if (System.currentTimeMillis() > end) error("no socket to deafen"); Thread.sleep(10) }
        deaf.addAll(sockets)
    }

    fun send(ws: WebSocket, vararg parts: Any) {
        ws.send(buildJsonArray {
            for (p in parts) when (p) {
                is String -> add(JsonPrimitive(p))
                is Boolean -> add(JsonPrimitive(p))
                is Event -> add(p.toJson())
                else -> error("unsupported")
            }
        }.toString())
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opens++
        sockets.add(webSocket)
        if (requireAuth && !lateAuth && sendAuth) {
            if (authDelayMs <= 0) send(webSocket, "AUTH", challenge)
            else Thread { Thread.sleep(authDelayMs); try { send(webSocket, "AUTH", challenge) } catch (e: Exception) { /* closed */ } }.start()
        }
    }

    private fun matches(e: Event, f: JsonObject): Boolean {
        val kinds = f["kinds"].arr()?.mapNotNull { it.int() }
        val since = (f["since"] as? JsonPrimitive)?.content?.toLongOrNull()
        if (!((kinds == null || e.kind in kinds) && (since == null || e.createdAt >= since))) return false
        if (!strict) return true // by kinds and since only (enough for the engine's catch-up)
        val until = (f["until"] as? JsonPrimitive)?.content?.toLongOrNull()
        if (until != null && e.createdAt > until) return false
        f["authors"].arr()?.mapNotNull { it.str() }?.let { if (e.pubkey !in it) return false }
        f["ids"].arr()?.mapNotNull { it.str() }?.let { if (e.id !in it) return false }
        for ((k, v) in f) if (k.startsWith("#") && k.length == 2) {
            val want = v.arr()?.mapNotNull { it.str() } ?: continue
            if (e.tags.none { it.size >= 2 && it[0] == k.substring(1) && it[1] in want }) return false
        }
        return true
    }

    private fun answer(ws: WebSocket, sub: String, filters: List<JsonObject>, pick: (Event) -> Boolean) {
        val give = {
            val out = if (cut == Int.MAX_VALUE) stored.filter { e -> pick(e) && filters.any { matches(e, it) } }
                else filters.flatMap { f -> stored.filter { pick(it) && matches(it, f) }.sortedByDescending { it.createdAt }.take(cut) }.distinctBy { it.id }
            for (e in out) send(ws, "EVENT", sub, e)
            send(ws, "EOSE", sub)
            onAnswered?.invoke(filters)
        }
        if (slowMs <= 0) give() else Thread { Thread.sleep(slowMs); try { give() } catch (e: Exception) { /* closed */ } }.start()
    }

    private fun authed(ws: WebSocket) = !requireAuth || authBy[ws] != null

    /** Stores E as if published and sends it live to the matching subscriptions (strict mode). */
    fun inject(e: Event) { stored.add(e); broadcast(e) }

    /** The relay ends the open subscriptions NAME (as the client calls them); the sockets stay. */
    fun end(name: String, reason: String = "error: not now") {
        for ((ws, subs) in subsBy) for (sub in subs.keys.toList()) if (sub.substringBeforeLast('~') == name) { subs.remove(sub); send(ws, "CLOSED", sub, reason) }
    }

    private fun broadcast(e: Event) {
        if (!strict) return
        for ((ws, subs) in subsBy) if (authed(ws)) for ((sub, fs) in subs) if (fs.any { matches(e, it) }) send(ws, "EVENT", sub, e)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (webSocket in deaf) return
        val arr = parseJsonOrNull(text) as? JsonArray ?: return
        when (arr[0].str()) {
            "REQ" -> {
                val sub = arr[1].str()!!
                reqs.add(sub.substringBeforeLast('~')) // (asked again: a new id on the wire)
                reqTexts.add(text)
                if (closeReqs || closeSubs?.invoke(sub) == true) { send(webSocket, "CLOSED", sub, closeReason); return }
                val filters = arr.drop(2).mapNotNull { it as? JsonObject }
                subsBy.getOrPut(webSocket) { java.util.concurrent.ConcurrentHashMap() }[sub] = filters
                if (requireAuth && authBy[webSocket] == null) {
                    val pub = publicBeforeAuth
                    if (pub == null) { send(webSocket, "CLOSED", sub, "auth-required: sign in first"); return }
                    answer(webSocket, sub, filters, pub)
                    if (lateAuth && sendAuth) send(webSocket, "AUTH", challenge)
                    return
                }
                answer(webSocket, sub, filters) { true }
            }
            "EVENT" -> {
                val ev = Event.fromJson(arr[1])!!
                if (requireAuth && authBy[webSocket] == null) {
                    send(webSocket, "OK", ev.id, false, "auth-required: sign in first")
                    return
                }
                val why = refuseEvent?.invoke(ev) ?: refuse[ev.content]
                if (why != null) {
                    send(webSocket, "OK", ev.id, false, why)
                    return
                }
                published.add(ev)
                if (ev.kind != 24133) stored.add(ev)
                send(webSocket, "OK", ev.id, true, "")
                onPublished?.invoke(webSocket, ev)
                if (ev in stored) broadcast(ev) // live, unless the test took it away
            }
            "AUTH" -> {
                val ev = Event.fromJson(arr[1])!!
                signIns.add(ev)
                if (auths.incrementAndGet() <= silentAuths) return
                val ok = ev.kind == 22242 && ev.isValid() && ev.tag("challenge") == challenge && ev.tag("relay") == url
                if (ok) { authedAs = ev.pubkey; authBy[webSocket] = ev.pubkey }
                send(webSocket, "OK", ev.id, ok, if (ok) "" else "restricted: not you")
            }
            "CLOSE" -> { arr[1].str()?.let { subsBy[webSocket]?.remove(it) } }
            else -> Unit
        }
    }

    @Volatile var closes = 0
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closes++; authBy.remove(webSocket); subsBy.remove(webSocket) }
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { authBy.remove(webSocket); subsBy.remove(webSocket) }
}

class RelayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient()
    private val fakes = ArrayList<FakeRelay>()

    private fun fake(auth: Boolean = false, connections: Int = 1): FakeRelay =
        FakeRelay(auth).also { it.expect(connections); fakes.add(it) }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        fakes.forEach { try { it.server.shutdown() } catch (e: Exception) { /* sockets still open */ } }
        client.dispatcher.executorService.shutdown()
    }

    private suspend fun until(what: String, ms: Long = 5000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!check()) {
            if (System.currentTimeMillis() > end) fail("timed out waiting for: $what")
            delay(20)
        }
    }

    /**
     * Relay.queryKnown (sealed.md §5.1, the lead's re-review): a CLOSED is no answer, an answer to a
     * REQ sent before AUTH is no knowledge, an EOSE after AUTH on the same socket is.
     */
    @Test
    fun queryKnownOnlyAfterAuth() = runBlocking<Unit> {
        val f = fake(auth = true, connections = 3)
        val member = LocalSigner.random()
        f.stored.add(member.signNow(EventTemplate(8560, "", emptyList(), 1_800_000_000)))
        // no AUTH signer: the relay answers CLOSED (auth-required)
        val shy = Relay(f.url, client, scope)
        shy.connect()
        val closed = shy.queryKnown(listOf(Filters.of(kinds = listOf(8560))))
        assertTrue(closed == null || !closed.second, "a CLOSED is not an answer")
        shy.close()
        // with AUTH: once authenticated, a complete answer
        val relay = Relay(f.url, client, scope)
        relay.authSigner = member
        val authenticated = CompletableDeferred<Unit>()
        relay.onAuthenticated = { authenticated.complete(Unit) }
        relay.connect()
        withTimeout(5000) { authenticated.await() }
        val known = relay.queryKnown(listOf(Filters.of(kinds = listOf(8560))))!!
        assertTrue(known.second, "EOSE after AUTH on the same socket")
        assertEquals(1, known.first.size)
        // authenticated, and the relay CLOSEs the query: still no answer (the old code counted it complete)
        f.closeReqs = true
        val refused = relay.queryKnown(listOf(Filters.of(kinds = listOf(8560))))!!
        assertTrue(!refused.second, "a CLOSED after AUTH is no answer either")
        f.closeReqs = false
        relay.close()
        // a relay that answers a REQ before AUTH (its public part) and asks for AUTH only after: that answer is
        // no knowledge; the same query once signed in is
        val late = FakeRelay(requireAuth = true, publicBeforeAuth = { true }, lateAuth = true).also { it.expect(1); fakes.add(it) }
        late.stored.add(member.signNow(EventTemplate(8560, "", emptyList(), 1_800_000_000)))
        val r2 = Relay(late.url, client, scope)
        r2.authSigner = member
        val authed2 = CompletableDeferred<Unit>()
        r2.onAuthenticated = { authed2.complete(Unit) }
        r2.connect()
        val before = r2.queryKnown(listOf(Filters.of(kinds = listOf(8560))))!!
        assertEquals(1, before.first.size, "the public answer came")
        assertTrue(!before.second, "an answer to a REQ sent before AUTH is no knowledge")
        withTimeout(5000) { authed2.await() }
        val after = r2.queryKnown(listOf(Filters.of(kinds = listOf(8560))))!!
        assertTrue(after.second, "the same query after AUTH is")
        r2.close()
    }

    /**
     * SPEC 19.99: a relay that never answers our sign-in goes on answering checks ("sign in first"), so nothing dropped its
     * socket and the phone stayed signed out for as long as it lived. Now: dropped after the wait, and a new one signs in.
     */
    @Test
    fun aSignInWithoutAnAnswerIsTriedOnANewSocket() = runBlocking<Unit> {
        val f = fake(auth = true, connections = 6)
        f.silentAuths = 2
        val relay = Relay(f.url, client, scope)
        relay.authSigner = LocalSigner.random()
        relay.signInAnswerMs = 300
        val refusals = CopyOnWriteArrayList<String>()
        relay.onAuthRefused = { refusals.add(it) }
        relay.keepConnected()
        until("the first sign-in is out") { f.auths.get() == 1 }
        assertTrue(relay.probe(2_000), "the socket passes the usual check")
        until("a second try") { f.auths.get() >= 2 }
        until("both came to nothing") { relay.signInFailing }
        relay.wake()
        delay(200)
        assertEquals(2, f.opens, "the watchdog keeps the pause")
        assertEquals(Relay.NO_ANSWER, relay.signIn?.why)
        assertTrue(refusals.isNotEmpty() && refusals.none { Access.aboutMembership(it) }, "never read as \"not a member\"")
        relay.startOver() // the app comes to the front: at once
        until("signed in at last", 1_500) { relay.isAuthenticated }
        assertFalse(relay.signInFailing)
        assertEquals(3, f.opens)
        relay.stop()
    }

    /** The signature is the belfry's signer's and may be slow: the relay's wait starts only once it was sent; no signature has its own end. */
    @Test
    fun aSlowSignatureIsNotASilentRelay() = runBlocking<Unit> {
        val f = fake(auth = true, connections = 4)
        val member = LocalSigner.random()
        var slow = 1_200L
        val relay = Relay(f.url, client, scope)
        relay.authSigner = object : sh.belfry.core.nostr.Signer by member {
            override suspend fun sign(template: EventTemplate): Event { delay(slow); return member.sign(template) }
        }
        relay.signInAnswerMs = 300
        relay.keepConnected()
        until("signed in") { relay.isAuthenticated }
        assertEquals(1, f.opens, "one socket: a slow signature drops nothing")
        relay.stop()
        // no signature at all: its own end, and its own word
        slow = 60_000
        relay.signerMs = 200
        relay.keepConnected()
        until("the signer said nothing") { relay.signIn?.why == Relay.NO_SIGNATURE }
        relay.stop()
    }

    /** MSG-115: a relay that wants a sign-in and is slow to ask: its public answer is never "nothing there". */
    @Test
    fun anUnsignedAnswerIsNeverWholeWhereASignInIsWanted() = runBlocking<Unit> {
        val f = FakeRelay(requireAuth = true, publicBeforeAuth = { false }, authDelayMs = 2_500).also { it.expect(2); fakes.add(it) }
        val r = Relay(f.url, client, scope)
        r.authSigner = LocalSigner.random()
        r.authWaitMs = 200
        r.connect()
        val ask = listOf(Filters.of(kinds = listOf(39000)))
        assertNotNull(r.queryAuthed(ask, 1_000, tries = 1), "not known to ask: read as it is")
        r.signInExpected = true
        assertNull(r.queryAuthed(ask, 1_000, tries = 1), "the belfry's own: not known until signed in")
        until("it asks and signs in") { r.isAuthenticated }
        assertNotNull(r.queryAuthed(ask, 1_000, tries = 1))
        // the connection breaks: it isn't forgotten
        r.signInExpected = false
        assertTrue(r.wantsSignIn)
        r.close()
    }

    /** "Sign in first", and no challenge to sign: the same end. */
    @Test
    fun aRelayThatWantsASignInAndNeverAsks() = runBlocking<Unit> {
        val f = fake(auth = true, connections = 4)
        f.sendAuth = false
        val relay = Relay(f.url, client, scope)
        relay.authSigner = LocalSigner.random()
        relay.signInAnswerMs = 300
        relay.subscribe("live", listOf(Filters.of(kinds = listOf(9))))
        relay.keepConnected()
        until("a new socket") { f.opens >= 2 }
        f.sendAuth = true
        until("signed in", 15_000) { relay.isAuthenticated }
        relay.stop()
    }

    /**
     * SPEC 19.91 (web b5c78fa / 9640d99): a REQ sent before NIP-42 AUTH is CLOSED "auth-required" on the belfries'
     * relays. That is no answer, never "nothing there": `query` gives nothing, `queryUntilEose` null; `queryAuthed`
     * waits for the challenge (here 800 ms after the socket opens) and reads once signed in.
     */
    @Test
    fun oneShotReadsOnlyAfterAuth() = runBlocking<Unit> {
        val f = FakeRelay(requireAuth = true, authDelayMs = 800).also { it.expect(3); fakes.add(it) }
        val member = LocalSigner.random()
        val version = member.signNow(EventTemplate(31923, "", listOf(listOf("d", "2027-abc123")), 1_800_000_000))
        f.stored.add(version)
        val byD = listOf(Filters.of(kinds = listOf(31922, 31923), limit = 1000, tags = mapOf("d" to listOf("2027-abc123"))))
        // the old way: a REQ at once, before the challenge: CLOSED, which is no answer
        val early = Relay(f.url, client, scope)
        early.authSigner = member
        early.connect()
        assertNull(early.queryUntilEose(byD, 2_000), "a CLOSED is no answer")
        early.close()
        // queryAuthed: waits for AUTH, then the whole answer
        val relay = Relay(f.url, client, scope)
        relay.authSigner = member
        relay.connect()
        val got = relay.queryAuthed(byD, 5_000)
        assertNotNull(got, "a whole answer once signed in")
        assertEquals(listOf(version.id), got.map { it.id })
        assertTrue(relay.isAuthenticated)
        assertEquals(true, relay.signIn?.ok)
        // a relay that CLOSEs even once signed in: still nothing known (null), never an empty answer
        f.closeReqs = true
        assertNull(relay.queryAuthed(byD, 2_000, tries = 2, retryMs = 50))
        f.closeReqs = false
        relay.close()
        // a refused sign-in: nothing known, and Diagnostics has the refusal's word only
        val stranger = Relay(f.url, client, scope)
        stranger.authSigner = object : sh.belfry.core.nostr.Signer by member {
            override suspend fun sign(template: EventTemplate): Event = member.sign(template.copy(tags = template.tags.map { if (it.firstOrNull() == "challenge") listOf("challenge", "wrong") else it }))
        }
        stranger.connect()
        assertNull(stranger.queryAuthed(byD, 3_000, tries = 1))
        until("the refusal noted") { stranger.signIn != null }
        assertEquals(false, stranger.signIn?.ok)
        assertEquals("restricted", stranger.signIn?.why)
        stranger.close()
    }

    /** A relay that never asks for AUTH (no challenge within the wait): read as it is, and never waited on again. */
    @Test
    fun oneShotReadOnARelayThatNeverAsks() = runBlocking<Unit> {
        val f = FakeRelay(requireAuth = false).also { it.expect(1); fakes.add(it) }
        val someone = LocalSigner.random()
        f.stored.add(someone.signNow(EventTemplate(1, "hi", emptyList(), 1_800_000_000)))
        val relay = Relay(f.url, client, scope)
        relay.authSigner = someone
        relay.authWaitMs = 300
        relay.connect()
        assertEquals(1, relay.queryAuthed(listOf(Filters.of(kinds = listOf(1))), 3_000)?.size)
        val t0 = System.currentTimeMillis()
        assertEquals(1, relay.queryAuthed(listOf(Filters.of(kinds = listOf(1))), 3_000)?.size)
        assertTrue(System.currentTimeMillis() - t0 < 300, "no second wait on the same socket")
        relay.close()
    }

    @Test
    fun authThenSubscriptionsAreSentAgain() = runBlocking {
        val f = fake(auth = true)
        val author = LocalSigner.random()
        val member = LocalSigner.random()
        val stored = author.signNow(EventTemplate(9, "hello", listOf(listOf("h", "general")), 1_800_000_000))
        f.stored.add(stored)
        // a forged event: the relay hands it over, the client must drop it
        f.stored.add(stored.copy(content = "forged"))

        val relay = Relay(f.url, client, scope)
        relay.authSigner = member
        val got = CopyOnWriteArrayList<Event>()
        val eose = CompletableDeferred<String>()
        val authenticated = CompletableDeferred<Unit>()
        relay.onEvent = { _, e -> got.add(e) }
        relay.onEose = { sub -> eose.complete(sub) }
        relay.onAuthenticated = { authenticated.complete(Unit) }
        relay.subscribe("feed", listOf(Filters.of(kinds = listOf(9), since = 5, limit = 10)))
        relay.connect()
        withTimeout(5000) { authenticated.await() }
        assertEquals("feed", withTimeout(5000) { eose.await() })
        assertEquals(member.pubkey, f.authedAs)
        assertEquals(listOf(stored), got.toList())
        assertTrue(f.reqs.count { it == "feed" } >= 2, "REQ sent on connect and again after AUTH")
        assertEquals(RelayState.UP, relay.state.value)

        // publish: accepted, then refused with the relay's reason
        val mine = member.signNow(EventTemplate(9, "hi", listOf(listOf("h", "general"))))
        relay.publish(mine)
        assertEquals(listOf(mine), f.published.toList())
        f.refuse["nope"] = "restricted: you are not a member"
        try {
            relay.publish(member.signNow(EventTemplate(9, "nope", emptyList())))
            fail("the relay refused: publish must throw")
        } catch (e: RelayException) {
            assertTrue(e.reason.startsWith("restricted:"))
            assertTrue(Access.isRefusal(e.reason))
        }

        // one-off query (forged one dropped here too)
        assertEquals(listOf(stored.id, mine.id), relay.query(listOf(Filters.of(kinds = listOf(9)))).map { it.id })
        relay.close()
        assertEquals(RelayState.DOWN, relay.state.value)
    }

    @Test
    fun publishRightAfterConnectWaitsForAuth() = runBlocking {
        val f = fake(auth = true)
        val member = LocalSigner.random()
        val relay = Relay(f.url, client, scope)
        relay.authSigner = member
        val ev = member.signNow(EventTemplate(9, "first", emptyList()))
        relay.publish(ev) // connects, may be told auth-required, signs in, publishes again
        assertEquals(listOf(ev.id), f.published.map { it.id })
        relay.close()
    }

    @Test
    fun noConnection() = runBlocking {
        val relay = Relay("ws://127.0.0.1:9/", client, scope)
        try {
            relay.publish(LocalSigner.random().signNow(EventTemplate(9, "x", emptyList())), timeoutMs = 2000)
            fail("nothing listens there")
        } catch (e: RelayException) {
            assertTrue(e.reason.startsWith("timeout:") || e.reason == "connection closed", e.reason)
        }
        assertTrue(relay.query(listOf(Filters.of(kinds = listOf(1))), 500).isEmpty())
    }

    @Test
    fun reconnectsAndSubscribesAgain() = runBlocking {
        val f = fake(connections = 2)
        val relay = Relay(f.url, client, scope)
        var drops = 0
        relay.onDisconnect = { drops++ }
        relay.subscribe("feed", listOf(Filters.of(kinds = listOf(9))))
        relay.keepConnected()
        until("first connection") { f.reqs.size == 1 && relay.isUp }
        f.dropAll()
        until("the drop is noticed") { drops == 1 }
        until("reconnected with the subscription", 8000) { f.opens == 2 && f.reqs.size == 2 && relay.isUp }
        relay.stop()
    }

    @Test
    fun backoffAndRefusals() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (1..7).map { Backoff.delayMs(it) })
        assertEquals(1_000L, Backoff.delayMs(0))
        assertEquals(30_000L, Backoff.delayMs(40))
        assertTrue(Access.isRefusal("restricted: no pass"))
        assertTrue(Access.isRefusal("blocked: gone"))
        assertTrue(Access.isRefusal("error: only members may read"))
        assertFalse(Access.isRefusal("rate-limited: slow down"))
        val filter = Filters.of(kinds = listOf(1059), tags = mapOf("p" to listOf("ab")), since = 3, limit = 7)
        assertEquals("{\"kinds\":[1059],\"#p\":[\"ab\"],\"since\":3,\"limit\":7}", filter.toString())
    }

    // ---- dead sockets (SPEC 19.50) ------------------------------------------------------------------

    @Test
    fun aPublishTimeoutDropsTheSocket() = runBlocking {
        val f = fake(connections = 2)
        val relay = Relay(f.url, client, scope)
        var drops = 0
        relay.onDisconnect = { drops++ }
        relay.keepConnected()
        until("connected") { relay.isUp }
        f.deafen()
        val ev = LocalSigner.random().signNow(EventTemplate(1, "into the void", emptyList()))
        try {
            relay.publish(ev, 400)
            fail("a deaf relay answered")
        } catch (e: RelayException) {
            assertEquals("timeout: the relay did not answer", e.reason)
        }
        assertEquals(1, drops, "dropped at once, not kept for the next try")
        until("reconnected after a second", 4000) { f.opens == 2 && relay.isUp }
        relay.publish(ev, 2000)
        assertTrue(f.published.any { it.id == ev.id })
        relay.stop()
    }

    @Test
    fun aQuietSocketIsAskedBeforeASend() = runBlocking {
        val f = fake(connections = 2)
        val relay = Relay(f.url, client, scope)
        relay.sendQuietMs = 200
        relay.probeMs = 300
        relay.connect()
        f.deafen()
        delay(300)
        val steps = CopyOnWriteArrayList<String>()
        val ev = LocalSigner.random().signNow(EventTemplate(1, "after a sleep", emptyList()))
        val t0 = System.currentTimeMillis()
        relay.publish(ev, 5000) { steps.add(it) }
        assertTrue(System.currentTimeMillis() - t0 < 3000, "no publish timeout waited")
        assertEquals(2, f.opens)
        assertEquals(listOf(Relay.STEP_CHECK, Relay.STEP_CONNECT, Relay.STEP_WAIT), steps.toList())
        assertTrue(f.published.any { it.id == ev.id })
        relay.stop()
    }

    /**
     * SPEC 19.99: a refused sign-in keeps its socket (what is public still comes) and is tried again on a new connection after a
     * pause that grows, at once when the app comes to the front. Only for a relay whose owner wants it (never the signer's).
     */
    @Test
    fun aRefusedSignInIsTriedAgainLater() = runBlocking<Unit> {
        val f = fake(auth = true, connections = 8)
        val member = LocalSigner.random()
        val refuse = java.util.concurrent.atomic.AtomicBoolean(true)
        val signer = object : sh.belfry.core.nostr.Signer by member {
            override suspend fun sign(template: EventTemplate): Event = member.sign(
                if (!refuse.get()) template
                else template.copy(tags = template.tags.map { if (it.firstOrNull() == "challenge") listOf("challenge", "wrong") else it }))
        }
        // a relay that did not ask for it (the signer's): refused, and kept as it is
        val bunker = Relay(f.url, client, scope).apply { authSigner = signer; probeMs = 1000; refusedWaitsMs = longArrayOf(100) }
        val bunkerRefusals = java.util.concurrent.atomic.AtomicInteger()
        bunker.onAuthRefused = { bunkerRefusals.incrementAndGet() }
        bunker.keepConnected()
        until("the signer's relay refused") { bunkerRefusals.get() == 1 }
        assertTrue(bunker.probe()); bunker.startOver(); delay(400)
        assertEquals(1, f.opens, "not asked to redial: kept")
        bunker.stop()
        // the session's: again after the first pause, then after the longer one
        val r = Relay(f.url, client, scope).apply { authSigner = signer; redialWhenRefused = true; probeMs = 1000; refusedWaitsMs = longArrayOf(400, 60_000) }
        val refusals = java.util.concurrent.atomic.AtomicInteger()
        r.onAuthRefused = { refusals.incrementAndGet() }
        r.keepConnected()
        until("refused") { refusals.get() == 1 && r.isUp }
        assertEquals("restricted", r.signIn?.why)
        assertTrue(r.probe(), "a check doesn't redial")
        assertEquals(2, f.opens, "its socket stays")
        until("again after the first pause, refused again") { refusals.get() == 2 && r.isUp }
        delay(700)
        assertEquals(3, f.opens, "the next pause is the long one")
        r.wake()
        delay(200)
        assertEquals(3, f.opens, "the watchdog changes nothing")
        // the app comes to the front, and the relay knows the member by now
        refuse.set(false)
        r.startOver()
        until("signed in at once") { r.isAuthenticated }
        assertEquals(4, f.opens)
        r.stop()
    }

    @Test fun onlyTheWordsBeforeTheColonOfARefusal() {
        val w = sh.belfry.core.net.SignInNote
        assertEquals("restricted", w.word("restricted: sam@example.org is not a member"))
        assertEquals("rate limited", w.word("Rate limited: slow down"))
        assertEquals("refused", w.word("sam@example.org is not a member"))
        assertEquals(40, w.word("a".repeat(90) + ": x").length)
    }

    @Test
    fun checkAllDropsTheDeadAndKeepsTheLiving() = runBlocking {
        val dead = fake(connections = 2)
        val alive = fake()
        val c = Connections(scope)
        val a = c.add("groups", Relay(dead.url, client, scope).apply { probeMs = 300 })
        val b = c.add("main", Relay(alive.url, client, scope).apply { probeMs = 300 })
        a.keepConnected(); b.keepConnected()
        until("both up") { a.isUp && b.isUp }
        dead.deafen()
        val t0 = System.currentTimeMillis()
        c.checkAll()
        assertTrue(System.currentTimeMillis() - t0 < 2000, "asked at once, not one after the other")
        until("the dead one opened again", 3000) { dead.opens == 2 && a.isUp }
        assertEquals(1, alive.opens)
        c.stop()
    }

    // ---- NIP-46 -----------------------------------------------------------------------------------

    private class FakeSigner(val relay: FakeRelay, val secret: String = "s3cret") {
        val remote = LocalSigner.random() // the bunker's own key
        val member = LocalSigner.random() // the key it signs with
        @Volatile var silent = false
        @Volatile var nip04Answers = false
        val methods = CopyOnWriteArrayList<String>()

        init {
            relay.onPublished = { ws, ev -> if (ev.kind == 24133 && ev.tag("p") == remote.pubkey) answer(ws, ev) }
        }

        val bunkerUrl: String get() = "bunker://${remote.pubkey}?relay=${encodeURIComponent(relay.url)}&secret=$secret"

        private fun answer(ws: WebSocket, ev: Event) {
            val req = parseJsonOrNull(remote.nip44DecryptNow(ev.pubkey, ev.content)) as JsonObject
            val id = req.s("id")!!
            val params = req["params"].arr()!!.map { it.str()!! }
            val method = req.s("method")!!
            methods.add(method)
            if (silent) return
            var error: String? = null
            val result: String? = when (method) {
                "connect" -> if (params[0] == remote.pubkey && params[1] == secret) "ack" else { error = "bad secret"; null }
                "get_public_key" -> member.pubkey
                "sign_event" -> {
                    val t = parseJsonOrNull(params[0]) as JsonObject
                    val tags = t["tags"].arr()!!.map { tag -> tag.arr()!!.map { it.str()!! } }
                    member.signNow(EventTemplate(t["kind"].int()!!, t.s("content")!!, tags, t["created_at"].long()!!)).toJsonString()
                }
                "nip44_encrypt" -> member.nip44EncryptNow(params[0], params[1])
                "nip44_decrypt" -> member.nip44DecryptNow(params[0], params[1])
                else -> { error = "unknown method"; null }
            }
            val body = buildJsonObject {
                put("id", JsonPrimitive(id))
                if (result != null) put("result", JsonPrimitive(result))
                if (error != null) put("error", JsonPrimitive(error))
            }.toString()
            val content = if (nip04Answers) Nip04.encrypt(remote.secretHex, ev.pubkey, body) else remote.nip44EncryptNow(ev.pubkey, body)
            relay.send(ws, "EVENT", "nip46", remote.signNow(EventTemplate(24133, content, listOf(listOf("p", ev.pubkey)))))
        }
    }

    @Test
    fun bunkerSignerRoundTrip() = runBlocking {
        val f = fake()
        val fs = FakeSigner(f)
        val parsed = BunkerUrl.parse(fs.bunkerUrl)
        assertNotNull(parsed)
        assertEquals(fs.remote.pubkey, parsed.remotePubkey)
        assertEquals(listOf(f.url), parsed.relays)
        assertEquals("s3cret", parsed.secret)

        val signer = BunkerSigner(parsed, LocalSigner.random().secretHex, null, client, scope, timeoutMs = 5000)
        assertEquals("", signer.pubkey)
        assertEquals(fs.member.pubkey, signer.ensurePubkey())
        assertEquals(fs.member.pubkey, signer.pubkey)
        assertEquals(listOf("connect", "get_public_key"), fs.methods.toList())

        val ev = signer.sign(EventTemplate(9, "signed far away \"é\"", listOf(listOf("h", "general")), 1_800_000_000))
        assertTrue(ev.isValid())
        assertEquals(fs.member.pubkey, ev.pubkey)
        assertEquals(1_800_000_000L, ev.createdAt)

        val peer = LocalSigner.random()
        val payload = signer.nip44Encrypt(peer.pubkey, "for your eyes")
        assertEquals("for your eyes", peer.nip44DecryptNow(fs.member.pubkey, payload))
        assertEquals("and back", signer.nip44Decrypt(peer.pubkey, peer.nip44EncryptNow(fs.member.pubkey, "and back")))

        // a signer that answers in NIP-04 is understood too
        fs.nip04Answers = true
        assertTrue(signer.sign(EventTemplate(9, "again", emptyList())).isValid())
        assertEquals(1, fs.methods.count { it == "connect" })
        signer.disconnect()
    }

    @Test
    fun bunkerSignerTimesOutAndStartsFresh() = runBlocking {
        val f = fake(connections = 3)
        val fs = FakeSigner(f)
        val signer = BunkerSigner(BunkerUrl.parse(fs.bunkerUrl)!!, LocalSigner.random().secretHex, fs.member.pubkey, client, scope, timeoutMs = 700)
        fs.silent = true
        try {
            signer.sign(EventTemplate(9, "lost", emptyList()))
            fail("the signer was silent")
        } catch (e: SignerTimeout) {
            // expected
        }
        fs.silent = false
        signer.timeoutMs = 5000
        assertTrue(signer.sign(EventTemplate(9, "found", emptyList())).isValid())
        // the silent request was asked once more on a fresh connection before giving up
        assertEquals(3, f.opens)
        signer.disconnect()
    }

    /** SPEC 19.79 (web 3fc34bd): a request the signer's relay refuses for rate is asked again after a back-off, on the same socket. */
    @Test
    fun bunkerSignerAsksAgainWhenTheRelayLimitsTheRate() = runBlocking {
        assertEquals(listOf(500L, 1_000L, 2_000L, 4_000L), (0..3).map { BunkerSigner.rateWaitMs(it) })
        val f = fake(connections = 2)
        val fs = FakeSigner(f)
        val signer = BunkerSigner(BunkerUrl.parse(fs.bunkerUrl)!!, LocalSigner.random().secretHex, fs.member.pubkey, client, scope, timeoutMs = 5000)
        signer.rateBaseMs = 20
        assertTrue(signer.sign(EventTemplate(9, "warm", emptyList())).isValid())
        val left = java.util.concurrent.atomic.AtomicInteger(2)
        f.refuseEvent = { if (it.kind == 24133 && left.getAndDecrement() > 0) "restricted: connection rate limit exceeded" else null }
        val start = System.currentTimeMillis()
        assertTrue(signer.sign(EventTemplate(9, "after the limit", emptyList())).isValid())
        assertTrue(System.currentTimeMillis() - start < 4000, "it did not wait its whole timeout")
        assertEquals(1, f.opens, "the socket was kept")
        // refused every time: after its tries it counts as a signer that did not answer (the outbox tries again later)
        f.refuseEvent = { if (it.kind == 24133) "rate-limited: slow down" else null }
        try {
            signer.sign(EventTemplate(9, "never", emptyList()))
            fail("the relay refused every try")
        } catch (e: SignerTimeout) {
            assertTrue(sh.belfry.core.outbox.Outbox.signerDown(e.message ?: ""))
        }
        assertEquals(1, f.opens)
        // any other refusal is not a rate limit: the request waits for its answer as before (no retry storm)
        f.refuseEvent = null
        assertTrue(signer.sign(EventTemplate(9, "fine again", emptyList())).isValid())
        signer.disconnect()
    }

    @Test
    fun bunkerSignerAsksAQuietSocketFirst() = runBlocking {
        val f = fake(connections = 2)
        val fs = FakeSigner(f)
        val signer = BunkerSigner(BunkerUrl.parse(fs.bunkerUrl)!!, LocalSigner.random().secretHex, fs.member.pubkey, client, scope, timeoutMs = 5000)
        signer.relay.sendQuietMs = 200
        signer.relay.probeMs = 300
        val calls = CopyOnWriteArrayList<String>()
        signer.onRequest = { m, _ -> calls.add(m) }
        assertTrue(signer.sign(EventTemplate(9, "before the sleep", emptyList())).isValid())
        f.deafen()
        delay(300)
        val t0 = System.currentTimeMillis()
        assertTrue(signer.sign(EventTemplate(9, "after the sleep", emptyList())).isValid())
        assertTrue(System.currentTimeMillis() - t0 < 3000, "not the request's whole timeout")
        assertEquals(2, f.opens)
        assertEquals(listOf("sign_event", "sign_event"), calls.toList())
        signer.disconnect()
    }

    @Test
    fun bunkerUrls() {
        val key = "ab".repeat(32)
        assertNull(BunkerUrl.parse("https://example.org"))
        assertNull(BunkerUrl.parse("bunker://nothex?relay=wss://r.example"))
        assertNull(BunkerUrl.parse("bunker://$key?secret=x"))
        assertNull(BunkerUrl.parse("bunker://$key?relay=https://not-a-relay.example"))
        val b = BunkerUrl.parse("bunker://$key?relay=wss%3A%2F%2Fbunker.belfry.sh&relay=wss://two.example&secret=abc")!!
        assertEquals(listOf("wss://bunker.belfry.sh", "wss://two.example"), b.relays)
        assertEquals("abc", b.secret)
        assertNull(BunkerUrl.parse("bunker://$key?relay=wss://r.example")!!.secret)
    }
}

class DiscoveryTest {
    private fun doc(name: String): String = javaClass.getResource("/discovery/$name.json")!!.readText(Charsets.UTF_8)

    @Test
    fun defaultsFollowTheSpecTable() {
        val c = Community.parse(" Example.ORG ", null as JsonObject?)
        assertEquals("example.org", c.domain)
        assertEquals("example.org", c.name)
        assertEquals("wss://groups-relay.example.org", c.groupsRelay)
        assertEquals("wss://relay.members.example.org", c.mainRelay)
        assertEquals(listOf("wss://bunker.example.org"), c.signerRelays)
        assertEquals("https://blossom.example.org", c.blossom)
        assertEquals("https://belfry.example.org/api/v1", c.apiBase)
        assertEquals("https://belfry.example.org/api/v1/channel-invites", c.channelInvites)
        assertEquals("https://belfry.example.org/connect/authorize", c.authorize)
        assertEquals("https://belfry.example.org/connect/token", c.token)
        assertEquals("https://belfry.example.org/connect/logout", c.logout)
        assertEquals(emptyList(), c.admins)
        assertEquals("https://example.org/chat/", c.chatUrl)
        assertEquals("https://example.org/chat/#/c/caf%C3%A9%20club", c.channelLink("café club"))
        val id = "ab".repeat(32)
        assertEquals("https://example.org/chat/#/c/garden/m/$id", c.messageLink("garden", id))
        assertEquals("https://example.org/chat/#/events/repair-cafe/m/$id", c.messageLink("ev-2026-repair", id, "repair-cafe"))
    }

    @Test
    fun liveDocuments() {
        for (domain in listOf("belfry.sh", "enspiral.eu")) {
            val c = Community.parse(domain, doc(domain))
            assertEquals(domain, c.domain)
            assertTrue(c.name.isNotEmpty() && c.name != domain, "the community's own name")
            assertEquals("wss://groups-relay.$domain", c.groupsRelay)
            assertEquals("wss://relay.$domain", c.mainRelay)
            assertEquals(listOf("wss://bunker.$domain"), c.signerRelays)
            assertEquals("https://blossom.$domain", c.blossom)
            assertEquals("https://belfry.$domain/api/v1", c.apiBase)
            assertEquals("https://belfry.$domain/api/v1/channel-invites", c.channelInvites)
            assertEquals("https://belfry.$domain/api/v1/me/follows", c.follows)
            assertEquals("https://belfry.$domain/connect/authorize", c.authorize)
            assertEquals("https://belfry.$domain/connect/token", c.token)
            assertEquals("https://belfry.$domain/connect/revoke", c.revoke) // not in the document: the fallback
            assertEquals("https://chat.$domain/", c.chatUrl)
            assertTrue(c.admins.isNotEmpty() && c.admins.all { it.length == 64 })
            assertNotNull(c.belfryPubkey)
            // the offline cache gives the same thing back
            assertEquals(c, Community.fromJsonString(c.toJsonString()))
        }
    }

    @Test
    fun oddDocuments() {
        val c = Community.parse(
            "example.org",
            """{"name":"  ","admins":["nothex","${"cd".repeat(32)}",7],"access":{"admins":["${"ef".repeat(32)}","${"cd".repeat(32)}"]},
               "relays":{"groups":"https://wrong.example","signer":[]},"api":{"base":"https://api.example.org/v9/"},
               "apps":[{"name":"chat","url":"https://talk.example.org"}],"blossom":"javascript:alert(1)"}""",
        )
        assertEquals("example.org", c.name)
        assertEquals(listOf("cd".repeat(32), "ef".repeat(32)), c.admins)
        assertEquals("wss://groups-relay.example.org", c.groupsRelay)
        assertEquals(listOf("wss://bunker.example.org"), c.signerRelays)
        assertEquals("https://api.example.org/v9", c.apiBase)
        assertEquals("https://api.example.org/v9/channel-invites", c.channelInvites)
        assertEquals("https://talk.example.org/", c.chatUrl)
        assertEquals("https://blossom.example.org", c.blossom)
        assertEquals("example.org", Community.parse("example.org", "<!doctype html>").name)
    }

    @Test
    fun domainsAndInviteLinks() {
        assertTrue(Community.isDomain("belfry.sh"))
        assertTrue(Community.isDomain("my-town.example.org"))
        assertFalse(Community.isDomain("localhost"))
        assertFalse(Community.isDomain("bad domain.org"))
        assertFalse(Community.isDomain("-x.org"))
        val token = "AbCdEfGhIjKlMnOpQrStUv_-12"
        assertEquals(InviteLink("belfry.sh", token), InviteLink.parse("https://chat.belfry.sh/join/$token"))
        assertEquals(InviteLink("enspiral.eu", token), InviteLink.parse("https://chat.enspiral.eu/#/join/$token"))
        assertNull(InviteLink.parse("https://chat.belfry.sh/join/short"))
        assertNull(InviteLink.parse("https://belfry.sh/join/$token"))
        assertNull(InviteLink.parse("http://chat.belfry.sh/join/$token"))
        assertNull(InviteLink.parse("https://chat.belfry.sh/join/$token?name=Mallory"))
    }

    @Test
    fun nip05Names() {
        val names = parseJsonOrNull("""{"_smtp":"${"AB".repeat(32)}","Xavier":"${"cd".repeat(32)}","bad":"zz"}""") as JsonObject
        assertEquals("ab".repeat(32), Discovery.pick(names, "_smtp"))
        assertEquals("cd".repeat(32), Discovery.pick(names, "xavier"))
        assertNull(Discovery.pick(names, "bad"))
        assertNull(Discovery.pick(names, "nobody"))
    }
}

class SignInAndApiTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun community(): Community {
        val base = server.url("/api/v1").toString()
        return Community.defaults("example.org").copy(
            apiBase = base, channelInvites = "$base/channel-invites", follows = "$base/me/follows",
            token = server.url("/connect/token").toString(), blossom = server.url("/blossom").toString(),
        )
    }

    private fun json(status: Int, body: String) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun authEvent(header: String?): Event {
        assertNotNull(header)
        assertTrue(header.startsWith("Nostr "))
        val ev = Event.fromJson(parseJsonOrNull(String(B64.decode(header.removePrefix("Nostr ")), Charsets.UTF_8))!!)!!
        assertTrue(ev.isValid())
        assertEquals(27235, ev.kind)
        return ev
    }

    @Test
    fun authorizeUrlAndCallback() {
        val flow = SignIn.start(Community.defaults("example.org"))
        val url = flow.authorizeUrl()
        assertTrue(url.startsWith("https://belfry.example.org/connect/authorize?client_id=belfry-android&redirect_uri=sh.belfry.app%3A%2F%2Fconnect&scope=policy%3Abelfry-event&state="), url)
        assertTrue(url.endsWith("&code_challenge_method=S256"), url)
        assertTrue(flow.authorizeUrl(silent = true).endsWith("&prompt=none"))
        // kept across a process death
        val again = SignIn.fromJsonString(flow.toJsonString())!!
        assertEquals(flow.state, again.state)
        assertEquals(flow.verifier, again.verifier)
        assertEquals(flow.authorizeUrl(), again.authorizeUrl())

        assertEquals("abc", flow.code("abc", flow.state, null))
        fun failure(code: String?, state: String?, error: String?): SignInFailure =
            try { flow.code(code, state, error); fail("must throw") } catch (e: SignInException) { e.failure }
        assertEquals(SignInFailure.WRONG_STATE, failure("abc", "someone-else", null))
        assertEquals(SignInFailure.WRONG_STATE, failure("abc", null, null))
        assertEquals(SignInFailure.CANCELLED, failure(null, flow.state, "access_denied"))
        assertEquals(SignInFailure.REFUSED, failure(null, flow.state, "<b>text from the URL</b>"))
        assertEquals(SignInFailure.REFUSED, failure("", flow.state, null))
        assertFalse(SignInFailure.REFUSED.message.contains("<b>"))
    }

    @Test
    fun tokenExchange() = runBlocking {
        val flow = SignIn.start(community())
        val bunker = "bunker://${"ab".repeat(32)}?relay=wss://bunker.example.org&secret=xyz"
        server.enqueue(json(200, """{"bunker_url":"$bunker","token_type":"bunker","pubkey":"${"cd".repeat(32)}","npub":"npub1x"}"""))
        val token = flow.finish("the-code", flow.state, null, http)
        assertEquals(bunker, token.bunkerUrl)
        assertEquals("cd".repeat(32), token.pubkey)
        val sent = parseJsonOrNull(server.takeRequest().body.readUtf8()) as JsonObject
        assertEquals("authorization_code", sent.s("grant_type"))
        assertEquals("the-code", sent.s("code"))
        assertEquals("belfry-android", sent.s("client_id"))
        assertEquals("sh.belfry.app://connect", sent.s("redirect_uri"))
        assertEquals(flow.verifier, sent.s("code_verifier"))

        for ((error, failure) in listOf(
            "app_not_approved" to SignInFailure.NOT_APPROVED, "own_key" to SignInFailure.OWN_KEY,
            "invalid_grant" to SignInFailure.EXPIRED, "<script>" to SignInFailure.UNKNOWN,
        )) {
            server.enqueue(json(400, buildJsonObject { put("error", JsonPrimitive(error)) }.toString()))
            try {
                flow.exchange("c", http)
                fail("must throw")
            } catch (e: SignInException) {
                assertEquals(failure, e.failure)
            }
            server.takeRequest()
        }
        // a 200 without a usable bunker URL is not a sign-in
        server.enqueue(json(200, """{"bunker_url":"https://evil.example"}"""))
        try { flow.exchange("c", http); fail("must throw") } catch (e: SignInException) { assertEquals(SignInFailure.UNKNOWN, e.failure) }
    }

    /** SPEC 19.47: sign in to another app, the belfry as its remote signer. */
    @Test
    fun remoteApps() = runBlocking {
        val api = sh.belfry.core.net.RemoteAppsApi(BelfryApi(community(), http), LocalSigner.random())
        val code = "nostrconnect://" + "ab".repeat(32) + "?relay=wss%3A%2F%2Frelay.example&secret=s3cr3t&name=Git%20Workshop"
        assertEquals(code, sh.belfry.core.net.RemoteAppCode.accept("  $code\n"))
        assertNull(sh.belfry.core.net.RemoteAppCode.accept("bunker://" + "ab".repeat(32)))
        assertNull(sh.belfry.core.net.RemoteAppCode.accept("nostrconnect://"))
        assertNull(sh.belfry.core.net.RemoteAppCode.accept("nostrconnect://ab cd"))

        server.enqueue(json(200, """{"name":"Git Workshop","url":"https://gitworkshop.dev","host":"gitworkshop.dev","image":null,"asks":{"sign":true,"decrypt":true},"known":false}"""))
        val p = api.preview(code)
        assertEquals("Git Workshop", p.name); assertEquals("gitworkshop.dev", p.host); assertNull(p.image)
        assertTrue(p.asksDecrypt); assertFalse(p.known)
        var req = server.takeRequest()
        assertEquals("/api/v1/remote-apps/preview", req.path)
        assertEquals("""{"uri":"${code}"}""", req.body.readUtf8())

        server.enqueue(json(201, """{"app":{"id":"7","name":null,"url":null,"host":"gitworkshop.dev","image":null,"decrypt":false,"created":"2026-11-20T12:00:00Z","used":null,"expires":1795000000}}"""))
        val app = api.connect(code, decrypt = false)!!
        assertEquals("7", app.id); assertEquals("gitworkshop.dev", app.label); assertFalse(app.decrypt)
        assertEquals(java.time.Instant.parse("2026-11-20T12:00:00Z").epochSecond, app.created); assertNull(app.used); assertEquals(1795000000L, app.expires)
        req = server.takeRequest()
        assertEquals("/api/v1/remote-apps", req.path)
        assertEquals("""{"uri":"${code}","decrypt":false}""", req.body.readUtf8())

        server.enqueue(json(200, """{"apps":[{"id":7,"name":"Git Workshop","host":"gitworkshop.dev","decrypt":true},{"name":"no id"}]}"""))
        val list = api.list()
        assertEquals(listOf("7"), list.map { it.id })
        assertEquals("GET", server.takeRequest().method)

        server.enqueue(json(200, """{"ok":true}"""))
        api.disconnect("7")
        assertEquals("/api/v1/remote-apps/7/disconnect", server.takeRequest().path)

        // errors: fixed texts by code (and by reason for invalid_uri), never the server's words
        server.enqueue(json(422, """{"error":"invalid_uri","reason":"no_secret","message":"<b>x</b>"}"""))
        try { api.preview(code); fail("must throw") } catch (e: ApiException) {
            assertEquals("invalid_uri", e.code); assertEquals("Belfry can’t use this code. Show a new one in the app and scan again.", e.message)
        }
        server.takeRequest()
        server.enqueue(json(409, """{"error":"key_taken"}"""))
        try { api.connect(code, true); fail("must throw") } catch (e: ApiException) {
            assertEquals("key_taken", e.code); assertEquals("That app is already connected to another account. Disconnect it there first.", e.message)
        }
        server.takeRequest()
        server.enqueue(json(502, """{"error":"unreachable"}"""))
        try { api.connect(code, true); fail("must throw") } catch (e: ApiException) { assertEquals("The app didn’t answer. Check it’s still open, show a new code there and scan again.", e.message) }
        server.takeRequest()
        server.enqueue(json(503, """{"error":"relays_full"}"""))
        try { api.connect(code, false); fail("must throw") } catch (e: ApiException) { assertEquals("Couldn't connect just now. Try again later.", e.message) }
        server.takeRequest()
        Unit
    }

    /** ENC-112: my sign-ins on the community's website come beside my sessions, dates in seconds; an older belfry has none. */
    @Test
    fun websiteSignIns() = runBlocking {
        val api = BelfryApi(community(), http)
        val me = LocalSigner.random()
        val row = """{"application_name":"Belfry for Android","device":"Pixel 8","redirect_origin":"","bunker_pubkey":"${"b".repeat(64)}","client_pubkey":"${"a".repeat(64)}","created_at":"2026-12-01T00:00:00Z","last_activity":null,"chat":true}"""
        server.enqueue(json(200, """{"sessions":[$row],"website":[{"client_pubkey":"${"C".repeat(64)}","website":"example.org","device":"Chrome on Mac","created_at":1766620800,"last_activity":1766624400},{"client_pubkey":"no key","website":"example.org"}]}"""))
        val got = api.sessions(me)
        assertEquals(2, got.size)
        assertNull(got[0].website)
        assertEquals("c".repeat(64), got[1].clientPubkey)
        assertEquals("example.org" to "Chrome on Mac", got[1].website to got[1].device)
        assertEquals("2025-12-25T00:00:00Z", got[1].createdAt)
        assertFalse(got[1].chat)
        server.takeRequest()
        server.enqueue(json(200, """{"sessions":[$row]}"""))
        assertEquals(1, api.sessions(me).size)
        server.takeRequest()
        // Remove: by its key, there is no session in the signer
        server.enqueue(json(200, """{"state":"revoked"}"""))
        assertTrue(api.revokeDevice(me, null, "c".repeat(64), "a".repeat(64)))
        assertEquals("""{"client_pubkey":"${"c".repeat(64)}","by":"${"a".repeat(64)}"}""", server.takeRequest().body.readUtf8())
        Unit
    }

    @Test
    fun guestLinks() = runBlocking {
        val api = BelfryApi(community(), http)
        val member = LocalSigner.random()
        val token = "AbCdEfGhIjKlMnOpQrStUv_-12"

        // making one
        server.enqueue(json(200, """{"url":"https://chat.example.org/join/$token","agent_url":"https://belfry.example.org/invite/$token.md","days":30,"people":50,"link_days":7,"expires_at":"2026-11-17"}"""))
        val link = api.createGuestLink(member, "general", people = 50, linkDays = 7)
        assertEquals("https://chat.example.org/join/$token", link.url)
        assertEquals(50, link.people)
        assertEquals(7, link.linkDays)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/channel-invites", req.path)
        var body = req.body.readUtf8()
        assertEquals("""{"channel":"general","people":50,"link_days":7}""", body)
        var auth = authEvent(req.getHeader("Authorization"))
        assertEquals(member.pubkey, auth.pubkey)
        assertEquals(listOf(listOf("u", community().channelInvites), listOf("method", "POST"), listOf("payload", sha256Hex(body))), auth.tags)

        server.enqueue(json(403, """{"error":"guest","message":"<i>server text</i>"}"""))
        try {
            api.createGuestLink(member, "general")
            fail("must throw")
        } catch (e: ApiException) {
            assertEquals("guest", e.code)
            assertEquals(403, e.status)
            assertEquals("Guests can’t invite guests.", e.message)
        }
        server.takeRequest()

        // reading one
        server.enqueue(json(200, """{"community":"Example","channel":"garden-1a2b","channel_name":"Garden","about":"Plants","inviter":"Ada","state":"open","days":30}"""))
        val info = api.inviteInfo(token)
        assertEquals("Garden", info.channelName)
        assertEquals("Ada", info.inviter)
        assertTrue(info.isOpen)
        assertNull(info.closedMessage)
        req = server.takeRequest()
        assertEquals("/api/v1/channel-invites/$token", req.path)
        assertNull(req.getHeader("Authorization"))
        server.enqueue(json(404, """{"error":"not_found","message":"No such invite."}"""))
        try { api.inviteInfo(token); fail("must throw") } catch (e: ApiException) { assertEquals("not_found", e.code) }
        server.takeRequest()
        server.enqueue(json(200, """{"community":"Example","channel":"garden-1a2b","state":"expired","days":30}"""))
        assertEquals("This invite has expired. Ask for a new one.", api.inviteInfo(token).closedMessage)
        server.takeRequest()

        // a new guest: signed by this device's own fresh session key
        val session = LocalSigner.random()
        val bunker = "bunker://${"ab".repeat(32)}?relay=wss://bunker.example.org&secret=xyz"
        server.enqueue(json(200, """{"channel":"garden-1a2b","new":true,"bunker_url":"$bunker","pubkey":"${"cd".repeat(32)}"}"""))
        val joined = api.joinAsNew(token, "  Grace  ", session.secretHex)
        assertEquals(bunker, joined.bunkerUrl)
        assertEquals("garden-1a2b", joined.channel)
        req = server.takeRequest()
        assertEquals("/api/v1/channel-invites/$token/join", req.path)
        body = req.body.readUtf8()
        assertEquals("""{"name":"Grace"}""", body)
        auth = authEvent(req.getHeader("Authorization"))
        assertEquals(session.pubkey, auth.pubkey)
        assertEquals(sha256Hex(body), auth.tag("payload"))
        assertEquals(false, joined.reading)

        // guest mode (SPEC 19.26): no name, body {}; the answer says reading and whose key it is
        server.enqueue(json(200, """{"channel":"garden-1a2b","new":true,"guest":true,"reading":true,"bunker_url":"$bunker","pubkey":"${"cd".repeat(32)}"}"""))
        val reading = api.joinAsNew(token, null, session.secretHex)
        assertTrue(reading.reading)
        assertEquals("cd".repeat(32), reading.pubkey)
        req = server.takeRequest()
        body = req.body.readUtf8()
        assertEquals("{}", body)
        assertEquals(sha256Hex(body), authEvent(req.getHeader("Authorization")).tag("payload"))
        for ((status, code, text) in listOf(
            Triple(410, "for_agent", "This link is for an AI agent, not a person."),
            Triple(409, "unsupported", "This belfry does not take guests."),
            Triple(422, "name_needed", "This belfry is being updated. Try again in a few minutes."),
        )) {
            server.enqueue(json(status, """{"error":"$code","message":"<b>server text</b>"}"""))
            try { api.joinAsNew(token, null, session.secretHex); fail("must throw") } catch (e: ApiException) {
                assertEquals(code, e.code)
                assertEquals(text, e.message)
            }
            server.takeRequest()
        }

        server.enqueue(json(409, """{"error":"session_taken","message":"This session belongs to another account."}"""))
        try { api.joinAsNew(token, "Grace", session.secretHex); fail("must throw") } catch (e: ApiException) { assertEquals("session_taken", e.code) }
        server.takeRequest()
        server.enqueue(json(410, """{"error":"closed","message":"whatever"}"""))
        try { api.joinAsNew(token, "Grace", session.secretHex); fail("must throw") } catch (e: ApiException) {
            assertEquals("closed", e.code)
            assertEquals("This invite can’t be used any more. Ask for a new one.", e.message)
        }
        server.takeRequest()

        // an existing account
        server.enqueue(json(200, """{"channel":"garden-1a2b","pubkey":"${member.pubkey}","new":false,"guest":false,"already":true}"""))
        val mine = api.joinWithAccount(member, token)
        assertEquals("garden-1a2b", mine.channel)
        assertTrue(mine.already)
        req = server.takeRequest()
        assertEquals("{}", req.body.readUtf8())
        assertEquals(member.pubkey, authEvent(req.getHeader("Authorization")).pubkey)
    }

    /** Joining from guest mode (SPEC 19.26): name + e-mail, then the code; fixed texts by code. */
    @Test
    fun guestModeJoin() = runBlocking {
        val api = BelfryApi(community(), http)
        val guest = LocalSigner.random()

        server.enqueue(json(202, """{"sent":true}"""))
        api.guestSave(guest, " ana@example.org ", "Ana Lima")
        var req = server.takeRequest()
        assertEquals("/api/v1/guest/save", req.path)
        var body = req.body.readUtf8()
        assertEquals("""{"email":"ana@example.org","name":"Ana Lima"}""", body)
        var auth = authEvent(req.getHeader("Authorization"))
        assertEquals(guest.pubkey, auth.pubkey)
        assertEquals(sha256Hex(body), auth.tag("payload"))

        // a guest who has a name already: the e-mail alone
        server.enqueue(json(202, """{"sent":true}"""))
        api.guestSave(guest, "ana@example.org")
        assertEquals("""{"email":"ana@example.org"}""", server.takeRequest().body.readUtf8())

        server.enqueue(json(200, """{"saved":true,"joined":true}"""))
        assertTrue(api.guestVerify(guest, "ana@example.org", "123456", "Ana Lima").joined)
        req = server.takeRequest()
        assertEquals("/api/v1/guest/save/verify", req.path)
        assertEquals("""{"email":"ana@example.org","code":"123456","name":"Ana Lima"}""", req.body.readUtf8())
        server.enqueue(json(200, """{"saved":true,"joined":false}"""))
        assertFalse(api.guestVerify(guest, "ana@example.org", "123456").joined)
        server.takeRequest()

        for ((status, code, text) in listOf(
            Triple(422, "invalid", "That doesn’t look like an e-mail address."),
            Triple(422, "name_needed", "Your name is needed to join."),
            Triple(429, "too_many", "Too many codes for now. Try again in half an hour."),
            Triple(422, "wrong_code", "That code is not right. Check the e-mail and try again."),
            Triple(410, "expired", "That code has expired. Send a new one."),
            Triple(409, "not_guest", "This guest access has ended. Ask for a new invite."),
        )) {
            server.enqueue(json(status, """{"error":"$code","message":"<i>server text (3 tries left)</i>"}"""))
            try { api.guestVerify(guest, "ana@example.org", "000000", "Ana"); fail("must throw") } catch (e: ApiException) {
                assertEquals(code, e.code)
                assertEquals(text, e.message)
                assertFalse(e.moved)
            }
            server.takeRequest()
        }
        // a wrong code says how many tries are left (collective-belfry d2b4c52)
        server.enqueue(json(422, """{"error":"wrong_code","message":"x","tries_left":2}"""))
        try { api.guestVerify(guest, "ana@example.org", "000000", "Ana"); fail("must throw") } catch (e: ApiException) {
            assertEquals("wrong_code", e.code)
            assertEquals(2, e.triesLeft)
        }
        server.takeRequest()
        // the address has an account here: moved = the belfry gave it the channel; nip05 = which account
        server.enqueue(json(409, """{"error":"taken","message":"x","moved":true,"nip05":"ana@belfry.sh"}"""))
        try { api.guestVerify(guest, "ana@example.org", "123456", "Ana"); fail("must throw") } catch (e: ApiException) {
            assertEquals("taken", e.code)
            assertTrue(e.moved)
            assertEquals("ana@belfry.sh", e.nip05)
            assertEquals("This address already has an account here.", e.message)
        }
        server.takeRequest()
        server.enqueue(json(409, """{"error":"taken","moved":false}"""))
        try { api.guestVerify(guest, "ana@example.org", "123456"); fail("must throw") } catch (e: ApiException) { assertFalse(e.moved); assertEquals(null, e.nip05) }
        server.takeRequest()
        Unit
    }

    @Test
    fun placesAdminsFollows() = runBlocking {
        val api = BelfryApi(community(), http)
        val member = LocalSigner.random()

        assertTrue(api.searchPlaces("b").places.isEmpty()) // too short: no request
        server.enqueue(json(200, """{"places":[{"id":"gn:2800866","name":"Brussels","region":"Brussels Capital","country":"BE","lat":50.85,"lon":4.35}],"attribution":"GeoNames, CC BY 4.0"}"""))
        val found = api.searchPlaces("Brux elles")
        assertEquals("Brussels", found.places[0].name)
        assertEquals(50.85, found.places[0].lat)
        assertEquals("GeoNames, CC BY 4.0", found.attribution)
        assertEquals("/api/v1/places?q=Brux%20elles&limit=8", server.takeRequest().path)

        for ((code, text) in listOf(
            "guest_not_saved" to "This guest has no e-mail yet. Once they save their account, you can make them an admin.",
            "agent" to "An agent cannot be an admin.",
            "not_member" to "Only members can be admins.",
            "last_admin" to "A belfry needs at least one admin.",
        )) {
            server.enqueue(json(400, buildJsonObject { put("error", JsonPrimitive(code)); put("message", JsonPrimitive("server text")) }.toString()))
            try {
                api.setAdmin(member, "ab".repeat(32), true)
                fail("must throw")
            } catch (e: ApiException) {
                assertEquals(code, e.code)
                assertEquals(text, e.message)
            }
            assertEquals("""{"pubkey":"${"ab".repeat(32)}","admin":true}""", server.takeRequest().body.readUtf8())
        }
        server.enqueue(json(200, """{"ok":true}"""))
        api.setAdmin(member, "ab".repeat(32), false)
        server.takeRequest()

        server.enqueue(json(200, """{"email":"ada@example.org","follows":[{"channel":"general","frequency":"monthly","state":"active"},{"channel":"old","frequency":"asap","state":"stopped"}]}"""))
        val follows = api.follows(member)
        assertEquals("ada@example.org", follows.email)
        assertEquals(mapOf("general" to "monthly"), follows.byChannel)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        val auth = authEvent(req.getHeader("Authorization"))
        assertEquals(listOf(listOf("u", community().follows), listOf("method", "GET")), auth.tags)
        server.enqueue(json(200, """{"channel":"general","frequency":"asap","state":"active"}"""))
        assertEquals("asap", api.setFollow(member, "general", "asap"))
        assertEquals("""{"channel":"general","frequency":"asap"}""", server.takeRequest().body.readUtf8())
        server.enqueue(json(200, """{"channel":"general","state":"stopped"}"""))
        assertNull(api.setFollow(member, "general", "stop"))
        server.takeRequest()

        // no connection
        server.shutdown()
        try { api.follows(member); fail("must throw") } catch (e: ApiException) { assertEquals("network", e.code) }
    }

    @Test
    fun upload() = runBlocking {
        val api = BelfryApi(community(), http)
        val member = LocalSigner.random()
        val bytes = byteArrayOf(1, 2, 3, 4)
        server.enqueue(json(200, """{"url":"https://blossom.example.org/${sha256Hex(bytes)}.png","sha256":"${sha256Hex(bytes)}"}"""))
        assertEquals("https://blossom.example.org/${sha256Hex(bytes)}.png", api.upload(member, bytes, "dot.png", "image/png"))
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/blossom/upload", req.path)
        assertEquals("image/png", req.getHeader("Content-Type"))
        val ev = Event.fromJson(parseJsonOrNull(String(B64.decode(req.getHeader("Authorization")!!.removePrefix("Nostr ")), Charsets.UTF_8))!!)!!
        assertTrue(ev.isValid())
        assertEquals(24242, ev.kind)
        assertEquals("Upload dot.png", ev.content)
        assertEquals(sha256Hex(bytes), ev.tag("x"))
        assertEquals("upload", ev.tag("t"))
    }

    @Test
    fun whoisAsksInBatchesAndKeepsOnlyKnownKinds() = runBlocking<Unit> {
        val me = LocalSigner.random()
        val a = "aa".repeat(32); val b = "bb".repeat(32)
        server.enqueue(json(200, """{"people":{"$a":"guest","$b":"member","cc":"member"}}"""))
        val api = BelfryApi(community(), http)
        assertEquals(mapOf(a to "guest", b to "member"), api.whois(me, listOf(a, b, a, "not-a-key")))
        val req = server.takeRequest()
        assertEquals("/api/v1/whois", req.path)
        assertEquals("POST", req.method)
        assertEquals("""{"pubkeys":["$a","$b"]}""", req.body.readUtf8())
        authEvent(req.getHeader("Authorization"))
        // 501 keys: two calls
        val many = (0 until 501).map { it.toString(16).padStart(64, '0') }
        server.enqueue(json(200, """{"people":{}}"""))
        server.enqueue(json(200, """{"people":{}}"""))
        assertEquals(emptyMap(), api.whois(me, many))
        assertEquals(3, server.requestCount)
        // an old belfry: 404
        server.enqueue(json(404, """{"detail":"Not Found"}"""))
        val e = assertFailsWith<ApiException> { api.whois(me, listOf(a)) }
        assertEquals(404, e.status)
        server.enqueue(json(403, """{"error":"not_here","message":"free text"}"""))
        val f = assertFailsWith<ApiException> { api.whois(me, listOf(a)) }
        assertEquals("not_here", f.code)
        assertFalse(f.message!!.contains("free text"))
    }

    @Test
    fun makeItMyAgentSaysWhyItIsRefused() = runBlocking<Unit> {
        val me = LocalSigner.random()
        val api = BelfryApi(community(), http)
        for ((code, text) in listOf(
            "taken" to "member’s agent already", "not_inviter" to "Only the member who invited", "limit" to "remove one first",
            "not_guest_agent" to "joined as a guest", "unknown" to "Nobody here", "refused" to "can’t become yours",
        )) {
            server.enqueue(json(409, """{"error":"$code","message":"server text"}"""))
            val e = assertFailsWith<ApiException> { api.setMyAgent(me, "aa".repeat(32), true) }
            assertEquals(code, e.code)
            assertTrue(e.message!!.contains(text), e.message)
        }
    }
}
