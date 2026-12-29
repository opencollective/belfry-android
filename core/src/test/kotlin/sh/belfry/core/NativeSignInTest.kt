package sh.belfry.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import sh.belfry.core.crypto.B64
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.engine.MemoryVault
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.OnboardingException
import sh.belfry.core.engine.SavedSession
import sh.belfry.core.engine.cards
import sh.belfry.core.engine.Session
import sh.belfry.core.net.Community
import sh.belfry.core.net.MemberAddress
import sh.belfry.core.net.NativeSignIn
import sh.belfry.core.net.SessionException
import sh.belfry.core.net.SessionFailure
import sh.belfry.core.net.encodeURIComponent
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.isValid
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Signing in without a browser (SPEC 19.20): name@domain → a code by e-mail → a NIP-46 session. */
class NativeSignInTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient()
    private val server = MockWebServer()
    private val relays = ArrayList<FakeRelay>()
    private val sessions = ArrayList<Session>()

    @AfterTest
    fun tearDown() {
        sessions.forEach { try { it.stop() } catch (e: Exception) { } }
        scope.cancel()
        try { server.shutdown() } catch (e: Exception) { }
        relays.forEach { try { it.server.shutdown() } catch (e: Exception) { } }
    }

    /** A belfry that says where the apps sign in (belfry.json `sign_in.sessions.api`). */
    private fun community(): Community = server.url("/api/v1").toString().trimEnd('/').let { api ->
        Community.defaults("example.org").copy(apiBase = api, sessionApi = "$api/session")
    }
    private fun json(status: Int, body: String) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun auth(req: RecordedRequest, body: String): Event {
        val header = req.getHeader("Authorization")!!
        assertTrue(header.startsWith("Nostr "))
        val ev = Event.fromJsonString(String(B64.decode(header.removePrefix("Nostr ")), Charsets.UTF_8))!!
        assertTrue(ev.isValid())
        assertEquals(27235, ev.kind)
        assertEquals("POST", ev.tag("method"))
        assertEquals(req.requestUrl.toString(), ev.tag("u"))
        assertEquals(sha256Hex(body), ev.tag("payload"))
        return ev
    }

    /** ONB-103: a username alone where the belfry is known; name@domain where it isn't. */
    @Test fun aUsernameAloneWhereTheBelfryIsKnown() {
        fun c(t: String, d: String? = "belfry.sh") = MemberAddress.complete(t, d)
        assertEquals("xavier@belfry.sh", c(" Xavier "))
        assertEquals("xavier@belfry.sh", c("@xavier"))
        assertEquals("alex.morgan@belfry.sh", c("alex.morgan"), "a name with a dot is not a domain here")
        assertEquals("xavier@example.org", c("xavier@example.org"), "an address stays as typed")
        assertEquals("https://chat.belfry.sh/join/x", c("https://chat.belfry.sh/join/x"))
        assertEquals("", c(""))
        assertEquals("xavier", c("xavier", null), "the general first screen can't know the belfry")
    }

    @Test
    fun addresses() {
        assertEquals(MemberAddress("xavier", "belfry.sh"), MemberAddress.parse("  Xavier@Belfry.SH "))
        assertEquals("maya.o-k_1@chat.example.org", MemberAddress.parse("maya.o-k_1@chat.example.org").toString())
        for (bad in listOf("", "xavier", "belfry.sh", "@belfry.sh", "xavier@", "xavier@belfry", "x y@belfry.sh", "a@b@belfry.sh",
            "xavier@belfry.sh/path", "xavier@https://belfry.sh", "-x@belfry.sh", "x@bel fry.sh", "<b>@belfry.sh", "x@belfry.sh?x=1", "x".repeat(65) + "@belfry.sh")) {
            assertNull(MemberAddress.parse(bad), bad)
        }
    }

    @Test
    fun maskedAddressesAndCodes() {
        assertTrue(NativeSignIn.isMaskedAddress("x•••@example.org"))
        assertTrue(NativeSignIn.isMaskedAddress("M•••@mail.example.co.uk"))
        for (bad in listOf("", "your address", "xavier@example.org", "x•••@", "x•••@localhost", "x••@example.org", "xy•••@example.org",
            "•••@example.org", "x•••@example.org and more", "x•••@<b>.org", "x•••@example.org\n", " •••@example.org", "x•••@" + "a".repeat(300) + ".org")) {
            assertFalse(NativeSignIn.isMaskedAddress(bad), bad)
        }
        assertEquals("123456", NativeSignIn.digits("123456"))
        assertEquals("123456", NativeSignIn.digits("123 456"))
        assertEquals("123456", NativeSignIn.digits("Your code: 123456789"))
        assertEquals("12", NativeSignIn.digits("a1b2"))
        // pasting into the boxes (#issues 2026-11-13): fills all six, replaces a full row
        assertEquals("123456", NativeSignIn.next("", "Code: 123 456"))
        assertEquals("654321", NativeSignIn.next("12345", "12345654321"))
        assertEquals("654321", NativeSignIn.next("123456", "123456654321"))
        assertEquals("123456", NativeSignIn.next("123456", "1234567"))
        assertEquals("12345", NativeSignIn.next("123456", "12345"))
        assertTrue(NativeSignIn.isCode("000000"))
        assertFalse(NativeSignIn.isCode("12345"))
        assertFalse(NativeSignIn.isCode("12345a"))
        assertFalse(NativeSignIn.isCode("١٢٣٤٥٦"))
        // signed events are accepted once: two in the same second never carry the same second
        val a = NativeSignIn.stamp(1000)
        val b = NativeSignIn.stamp(1000)
        assertTrue(b > a)
    }

    @Test
    fun errorKeysBecomeFixedMessages() {
        fun f(status: Int, body: String?, verifying: Boolean = false) =
            NativeSignIn.failureOf(status, body?.let { parseJsonOrNull(it) as? JsonObject }, verifying)
        assertEquals(SessionFailure.UNKNOWN_MEMBER, f(404, """{"error":"unknown","message":"No member is called <b>x</b> here."}"""))
        assertEquals(SessionFailure.NO_EMAIL, f(409, """{"error":"no_email"}"""))
        assertEquals(SessionFailure.INVALID, f(422, """{"error":"invalid"}"""))
        assertEquals(SessionFailure.TOO_MANY, f(429, """{"error":"too_many"}"""))
        assertEquals(SessionFailure.UNAUTHORIZED, f(401, """{"error":"unauthorized"}"""))
        assertEquals(SessionFailure.WRONG_CODE, f(422, """{"error":"wrong_code","tries_left":3}""", true))
        assertEquals(SessionFailure.EXPIRED, f(410, """{"error":"expired"}""", true))
        assertEquals(SessionFailure.OWN_KEY, f(409, """{"error":"own_key"}""", true))
        assertEquals(SessionFailure.SIGNER_DOWN, f(503, """{"error":"signer","message":"The signer isn't answering: try again in a moment."}""", true))
        assertEquals("The belfry’s signer isn’t answering. Try again in a moment.", SessionFailure.SIGNER_DOWN.message)
        assertEquals(SessionFailure.OTHER, f(503, null, true))
        assertEquals(SessionFailure.MISMATCH, f(409, """{"error":"mismatch"}""", true))
        assertEquals(SessionFailure.KEY_TAKEN, f(409, """{"error":"key_taken"}""", true))
        assertEquals(SessionFailure.NOT_APPROVED, f(403, """{"error":"app_not_approved"}""", true))
        // an older belfry: the route does not exist (FastAPI's own 404, a proxy's page, nothing)
        assertEquals(SessionFailure.UNSUPPORTED, f(404, """{"detail":"Not Found"}"""))
        assertEquals(SessionFailure.UNSUPPORTED, f(404, null))
        assertEquals(SessionFailure.UNSUPPORTED, f(405, """{"detail":"Method Not Allowed"}"""))
        assertEquals(SessionFailure.TOO_MANY, f(429, null))
        assertEquals(SessionFailure.OTHER, f(500, null))
        assertEquals(SessionFailure.OTHER, f(400, """{"error":"<script>"}"""))
        // no message ever carries the server's text
        assertEquals("That code is not right. 3 tries left.", SessionException(SessionFailure.WRONG_CODE, 3).display)
        assertEquals("That code is not right. 1 try left.", SessionException(SessionFailure.WRONG_CODE, 1).display)
        assertEquals("That code is not right. Ask for a new one.", SessionException(SessionFailure.WRONG_CODE, 0).display)
        assertEquals("That code is not right.", SessionException(SessionFailure.WRONG_CODE).display)
    }

    /** §29 (ENC-17): the phone's model on the session it makes, and naming my own session after the fact. */
    @Test
    fun theModelGoesOnTheSessionAndNamesItAfter() = runBlocking<Unit> {
        val before = sh.belfry.core.net.DeviceModel.name
        try {
            sh.belfry.core.net.DeviceModel.name = "Pixel 8"
            val flow = NativeSignIn(community(), http) { 1_800_000_000 }
            val key = LocalSigner.random()
            server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org","nip05":"maya@example.org"}"""))
            flow.request(MemberAddress.parse("maya@example.org")!!, key.secretHex)
            assertEquals("""{"nip05":"maya@example.org","app":"sh.belfry.app://connect","client":"belfry-android","device":"Pixel 8"}""", server.takeRequest().body.readUtf8())
            server.enqueue(json(200, """{"state":"open","bunker_url":"bunker://${"cd".repeat(32)}?relay=wss://bunker.example.org&secret=xyz","pubkey":"${"ab".repeat(32)}"}"""))
            flow.verify("123456", key.secretHex)
            assertEquals("""{"code":"123456","device":"Pixel 8"}""", server.takeRequest().body.readUtf8())
            // after the fact: signed by the session's own key, always with the account's key
            val api = sh.belfry.core.net.BelfryApi(community(), http)
            val account = "ab".repeat(32)
            server.enqueue(json(200, """{"application_name":"Belfry","device":"Pixel 8"}"""))
            assertEquals(200, api.nameSession(key, "Pixel 8", account).first)
            val r = server.takeRequest()
            assertEquals("/api/v1/sessions/device", r.path)
            val b = r.body.readUtf8()
            assertEquals("""{"device":"Pixel 8","pubkey":"$account"}""", b)
            assertEquals(key.pubkey, auth(r, b).pubkey)
            server.enqueue(json(409, """{"error":"unsupported"}"""))
            val unsupported = api.nameSession(key, "Pixel 8", account)
            assertEquals(409 to "unsupported", unsupported)
            // settled for good: named, a name never taken, a belfry that can't (Odoo's register), not a chat session
            assertTrue(api.nameSettled(200 to ""))
            assertTrue(api.nameSettled(unsupported))
            assertTrue(api.nameSettled(409 to "not_chat"))
            assertTrue(api.nameSettled(422 to "invalid"))
            // asked again at the next start
            for (a in listOf(404 to "no_session", 429 to "slow_down", 503 to "signer", 0 to "network", 409 to "other")) assertFalse(api.nameSettled(a), a.toString())
        } finally { sh.belfry.core.net.DeviceModel.name = before }
    }

    @Test
    fun theTwoCalls() = runBlocking<Unit> {
        val flow = NativeSignIn(community(), http) { 1_800_000_000 }
        val key = LocalSigner.random()
        val address = MemberAddress.parse("maya@example.org")!!

        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org","nip05":"maya@example.org"}"""))
        val sent = flow.request(address, key.secretHex)
        assertEquals("m•••@mail.example.org", sent.to)
        assertEquals("maya@example.org", sent.nip05)
        val r1 = server.takeRequest()
        assertEquals("/api/v1/session", r1.path)
        val b1 = r1.body.readUtf8()
        assertEquals("""{"nip05":"maya@example.org","app":"sh.belfry.app://connect","client":"belfry-android"}""", b1)
        val e1 = auth(r1, b1)
        assertEquals(key.pubkey, e1.pubkey)

        // ONB-103 (live 2026-12-23): `to` is what was typed, the same for a name nobody has: never shown as a mailbox
        server.enqueue(json(200, """{"state":"code_sent","to":"maya@example.org","nip05":"maya@example.org"}"""))
        assertNull(flow.request(address, key.secretHex).to)
        server.takeRequest()
        // anything but a well-formed mask is not shown
        server.enqueue(json(200, """{"state":"code_sent","to":"<b>maya</b>@example.org","nip05":"maya@example.org"}"""))
        assertNull(flow.request(address, key.secretHex).to)
        val e1b = auth(server.takeRequest(), b1)
        assertTrue(e1b.createdAt > e1.createdAt, "a resend in the same second is another event")
        assertTrue(e1b.id != e1.id)

        val bunker = "bunker://${"ab".repeat(32)}?relay=wss://bunker.example.org&secret=xyz"
        server.enqueue(json(200, """{"state":"open","bunker_url":"$bunker","pubkey":"${"cd".repeat(32)}","npub":"npub1x","nip05":"maya@example.org"}"""))
        val opened = flow.verify("123456", key.secretHex)
        assertEquals(bunker, opened.bunkerUrl)
        assertEquals("cd".repeat(32), opened.pubkey)
        val r2 = server.takeRequest()
        assertEquals("/api/v1/session/verify", r2.path)
        val b2 = r2.body.readUtf8()
        assertEquals("""{"code":"123456"}""", b2)
        assertEquals(key.pubkey, auth(r2, b2).pubkey)

        server.enqueue(json(422, """{"error":"wrong_code","message":"That code is not right (4 tries left).","tries_left":4}"""))
        val wrong = assertFailsWith<SessionException> { flow.verify("000000", key.secretHex) }
        assertEquals(SessionFailure.WRONG_CODE, wrong.failure)
        assertEquals(4, wrong.triesLeft)
        server.takeRequest()

        // not six digits: nothing is sent
        assertEquals(SessionFailure.WRONG_CODE, assertFailsWith<SessionException> { flow.verify("12345", key.secretHex) }.failure)
        assertEquals(0, server.requestCount - 5)

        // a 200 that is not a session is not a sign-in
        for (body in listOf("""{"state":"open","bunker_url":"https://evil.example","pubkey":"${"cd".repeat(32)}"}""", """{"state":"open","bunker_url":"$bunker"}""", """{"bunker_url":"$bunker","pubkey":"${"cd".repeat(32)}"}""", "<html>")) {
            server.enqueue(json(200, body))
            assertEquals(SessionFailure.OTHER, assertFailsWith<SessionException> { flow.verify("123456", key.secretHex) }.failure, body)
            server.takeRequest()
        }
        server.enqueue(json(200, """{"state":"open"}"""))
        assertEquals(SessionFailure.OTHER, assertFailsWith<SessionException> { flow.request(address, key.secretHex) }.failure)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Not Found"}"""))
        assertEquals(SessionFailure.UNSUPPORTED, assertFailsWith<SessionException> { flow.request(address, key.secretHex) }.failure)
        server.takeRequest()
        server.shutdown()
        assertEquals(SessionFailure.NETWORK, assertFailsWith<SessionException> { flow.request(address, key.secretHex) }.failure)
    }

    /** What the signers were asked: whose session, the method. */
    private val signerAsked = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()

    /** The belfry's signer for one session: answers connect / get_public_key as MEMBER. */
    private fun signer(member: LocalSigner): String {
        val relay = FakeRelay().also { it.expect(4); relays.add(it) }
        val remote = LocalSigner.random()
        relay.onPublished = { ws: WebSocket, ev: Event ->
            if (ev.kind == 24133 && ev.tag("p") == remote.pubkey) {
                val req = parseJsonOrNull(remote.nip44DecryptNow(ev.pubkey, ev.content)) as JsonObject
                signerAsked += remote.pubkey to req.s("method")!!
                val result = when (req.s("method")) {
                    "connect" -> "ack"
                    "get_public_key" -> member.pubkey
                    else -> null
                }
                val body = buildJsonObject {
                    put("id", JsonPrimitive(req.s("id")!!))
                    if (result != null) put("result", JsonPrimitive(result)) else put("error", JsonPrimitive("no"))
                }.toString()
                relay.send(ws, "EVENT", "nip46", remote.signNow(EventTemplate(24133, remote.nip44EncryptNow(ev.pubkey, body), listOf(listOf("p", ev.pubkey)))))
            }
        }
        return "bunker://${remote.pubkey}?relay=${encodeURIComponent(relay.url)}&secret=s3cret"
    }

    private fun signedBy(req: RecordedRequest): String =
        Event.fromJsonString(String(B64.decode(req.getHeader("Authorization")!!.removePrefix("Nostr "))))!!.pubkey

    @Test
    fun theWholeFlow() = runBlocking<Unit> {
        val now = 1_800_000_000L
        val vault = MemoryVault()
        val asked = ArrayList<String>()
        fun onboarding() = Onboarding(vault, MemoryStore(), http, scope, { now }, ZoneOffset.UTC) { domain ->
            asked.add(domain)
            if (domain == "example.org") community() else throw IOException("no belfry.json")
        }
        val on = onboarding()
        assertNull(on.pendingCode)

        assertEquals("not_an_address", assertFailsWith<OnboardingException> { on.requestCode("example.org") }.code)
        val none = assertFailsWith<OnboardingException> { on.requestCode("maya@nowhere.example") }
        assertEquals("no_belfry", none.code)
        assertEquals("There is no belfry at nowhere.example. Check the address and your connection.", none.message)
        assertEquals(listOf("nowhere.example"), asked)

        server.enqueue(json(404, """{"error":"unknown","message":"No member is called nobody here."}"""))
        val unknown = assertFailsWith<OnboardingException> { on.requestCode("nobody@example.org") }
        assertEquals("unknown_member", unknown.code)
        assertFalse(unknown.message!!.contains("nobody"))
        server.takeRequest()
        assertNull(on.pendingCode)

        // an older belfry: the screen offers the browser
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Not Found"}"""))
        assertEquals("browser", assertFailsWith<OnboardingException> { on.requestCode("maya@example.org") }.code)
        val firstKey = signedBy(server.takeRequest())

        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org","nip05":"maya@example.org"}"""))
        val pending = on.requestCode(" Maya@Example.org ")
        assertEquals("maya@example.org", pending.address)
        assertEquals("m•••@mail.example.org", pending.to)
        assertEquals(firstKey, signedBy(server.takeRequest()), "the same address keeps this device's session key")

        // the app was killed while the person read the e-mail: screen 2 comes back
        val again = onboarding()
        assertEquals(pending, again.pendingCode)

        // "Send a new code": the same key
        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org","nip05":"maya@example.org"}"""))
        again.resendCode()
        assertEquals(firstKey, signedBy(server.takeRequest()))

        server.enqueue(json(422, """{"error":"wrong_code","tries_left":4}"""))
        val wrong = assertFailsWith<OnboardingException> { again.verifyCode("111111") }
        assertEquals("wrong_code", wrong.code)
        assertEquals("That code is not right. 4 tries left.", wrong.message)
        assertEquals(firstKey, signedBy(server.takeRequest()))
        assertNotNull(again.pendingCode)

        // the belfry names one key, its signer answers with another: no session
        val member = LocalSigner.random()
        server.enqueue(json(200, buildJsonObject {
            put("state", JsonPrimitive("open")); put("bunker_url", JsonPrimitive(signer(LocalSigner.random()))); put("pubkey", JsonPrimitive(member.pubkey))
        }.toString()))
        assertEquals("mismatch", assertFailsWith<OnboardingException> { again.verifyCode("222222") }.code)
        server.takeRequest()
        assertNull(again.pendingCode)
        assertFalse(again.hasSession)

        // start again: the right code, the signer is the member's
        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org"}"""))
        again.requestCode("maya@example.org")
        val newKey = signedBy(server.takeRequest())
        assertTrue(newKey != firstKey)
        server.enqueue(json(200, buildJsonObject {
            put("state", JsonPrimitive("open")); put("bunker_url", JsonPrimitive(signer(member))); put("pubkey", JsonPrimitive(member.pubkey))
        }.toString()))
        val session = again.verifyCode("333333").also { sessions.add(it) }
        assertEquals(newKey, signedBy(server.takeRequest()))
        assertEquals(member.pubkey, session.me)
        assertTrue(again.hasSession)
        assertNull(again.pendingCode)
        assertNull(vault.get(Onboarding.V_NATIVE))
        val saved = SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!
        assertEquals(member.pubkey, saved.pubkey)
        // the NIP-46 client key is the key that signed the two calls
        assertEquals(newKey, LocalSigner(saved.clientSecret).pubkey)
    }

    /** Signed in again to the account that is open and connected: that session goes on, nothing of it is touched, and the app says who it is. */
    @Test
    fun signedInAgainToTheOpenAccount() = runBlocking<Unit> {
        val vault = MemoryVault(); val store = MemoryStore(); val member = LocalSigner.random()
        val on = Onboarding(vault, store, http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { community() }
        val firstLink = signer(member)
        suspend fun signIn(link: String): Session {
            server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org","nip05":"maya@example.org"}"""))
            on.requestCode("maya@example.org")
            server.enqueue(json(200, buildJsonObject {
                put("state", JsonPrimitive("open")); put("bunker_url", JsonPrimitive(link)); put("pubkey", JsonPrimitive(member.pubkey))
            }.toString()))
            return on.verifyCode("333333")
        }
        val first = signIn(firstLink).also { sessions.add(it) }
        on.takeAlreadySignedIn()
        val saved = vault.get(Onboarding.V_SESSION)
        on.running = { id -> first.takeIf { it.accountId == id } }
        fun ends() = signerAsked.count { it.second == "sign_event" } // (the call that ends a session is signed first)
        // the belfry gives the very session that is open again: never ended
        assertTrue(signIn(firstLink) === first)
        kotlinx.coroutines.delay(1_000)
        assertEquals(0, ends(), "nothing is ended")
        assertTrue(signIn(signer(member)) === first, "the open one goes on")
        kotlinx.coroutines.withTimeout(10_000) { while (ends() == 0) kotlinx.coroutines.delay(20) } // the other one is
        assertEquals(saved, vault.get(Onboarding.V_SESSION), "with its own key")
        assertFalse(first.isStopped)
        assertNotNull(on.takeAlreadySignedIn())
        assertNull(on.pendingCode)
        // not connected: the new sign-in takes over, as before
        on.running = { null }
        val next = signIn(signer(member)).also { sessions.add(it) }
        assertTrue(next !== first && saved != vault.get(Onboarding.V_SESSION))
    }

    @Test
    fun requestsThatEnd() = runBlocking<Unit> {
        var now = 1_800_000_000L
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { now }, ZoneOffset.UTC) { community() }
        assertEquals("expired", assertFailsWith<OnboardingException> { on.verifyCode("123456") }.code)
        assertEquals(0, server.requestCount)

        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org"}"""))
        on.requestCode("maya@example.org")
        val key = signedBy(server.takeRequest())
        // 15 minutes later the belfry has forgotten the request: screen 1 again
        now += 901
        assertNull(on.pendingCode)
        now -= 901

        server.enqueue(json(410, """{"error":"expired"}"""))
        assertEquals("expired", assertFailsWith<OnboardingException> { on.verifyCode("123456") }.code)
        server.takeRequest()
        assertNull(on.pendingCode)

        // this device's key is another account's in the signer: the next try makes a new one
        server.enqueue(json(200, """{"state":"code_sent"}"""))
        assertNull(on.requestCode("maya@example.org").to)
        val second = signedBy(server.takeRequest())
        server.enqueue(json(409, """{"error":"key_taken"}"""))
        assertEquals("key_taken", assertFailsWith<OnboardingException> { on.verifyCode("123456") }.code)
        server.takeRequest()
        server.enqueue(json(200, """{"state":"code_sent"}"""))
        on.requestCode("maya@example.org")
        assertTrue(signedBy(server.takeRequest()) != second)
        assertTrue(second != key)

        on.cancelCode()
        assertNull(on.pendingCode)
        assertNull(vault.get(Onboarding.V_NATIVE))
    }

    @Test
    fun theSignerIsDown() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { community() }
        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org"}"""))
        on.requestCode("maya@example.org")
        val key = signedBy(server.takeRequest())
        // the right code, but the belfry's signer does not answer: the code is spent
        server.enqueue(json(503, """{"error":"signer","message":"The signer isn't answering: try again in a moment."}"""))
        val down = assertFailsWith<OnboardingException> { on.verifyCode("123456") }
        assertEquals("signer_down", down.code)
        assertEquals("The belfry’s signer isn’t answering. Try again in a moment.", down.message)
        server.takeRequest()
        // still on screen 2, and "Send a new code" asks with the same key
        assertNotNull(on.pendingCode)
        server.enqueue(json(200, """{"state":"code_sent","to":"m•••@mail.example.org"}"""))
        on.resendCode()
        assertEquals(key, signedBy(server.takeRequest()))
    }

    @Test
    fun belfryJsonSaysWhereToSignIn() = runBlocking<Unit> {
        val doc = """{"name":"Example","sign_in":{"sessions":{"api":"https://belfry.example.org/api/v1/session","relays":["wss://bunker.example.org"]}}}"""
        val c = Community.parse("example.org", doc)
        assertEquals("https://belfry.example.org/api/v1/session", c.sessionApi)
        assertEquals(c, Community.fromJsonString(c.toJsonString()))
        assertNull(Community.parse("example.org", """{"name":"Old","sign_in":{"sessions":{"api":"javascript:alert(1)"}}}""").sessionApi)
        assertNull(Community.defaults("example.org").sessionApi)

        // a belfry that does not say so: the browser, and nothing is asked of it
        val old = Community.defaults("example.org").copy(apiBase = server.url("/api/v1").toString().trimEnd('/'))
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { old }
        assertEquals("browser", assertFailsWith<OnboardingException> { on.requestCode("maya@example.org") }.code)
        assertEquals(0, server.requestCount)
        assertNull(vault.get(Onboarding.V_NATIVE))

        // the address it gives is the one called, whatever the API's base
        val moved = old.copy(sessionApi = server.url("/elsewhere/session").toString())
        server.enqueue(json(200, """{"state":"code_sent"}"""))
        NativeSignIn(moved, http) { 1_800_000_000 }.request(MemberAddress.parse("maya@example.org")!!, LocalSigner.random().secretHex)
        assertEquals("/elsewhere/session", server.takeRequest().path)
    }

    // ---- printed cards: a visitor's claim (SPEC 19.73; docs/cards.md §2.3) ---------------------------

    private val cardForm = sh.belfry.core.model.CardForm(title = "Sourdough starters", about = "Swap starters.", name = "Lou", email = "lou@example.org")
    private fun applicantKey(vault: MemoryVault): String? = vault.get(Onboarding.V_APPLICANT + ":example.org")
    private fun claimed(bunker: String, pubkey: String) = json(200, buildJsonObject {
        put("signed_in", JsonPrimitive(true)); put("bunker_url", JsonPrimitive(bunker)); put("pubkey", JsonPrimitive(pubkey)); put("group", JsonPrimitive("pod-sourdough-ab12"))
    }.toString())

    @Test
    fun aCardsClaimSignsThisPhoneInWithTheKeyThatAsked() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { community() }
        val c = community()

        server.enqueue(json(200, """{"kind":"group","state":"unclaimed"}"""))
        assertEquals(sh.belfry.core.model.CardInfo.Unclaimed(sh.belfry.core.model.CardKind.GROUP), on.cardInfo(c, "K7Q2MX"))
        val asked = server.takeRequest()
        assertEquals("/api/v1/cards/K7Q2MX", asked.path)
        assertNull(asked.getHeader("Authorization"), "what a card is needs no key")
        assertNull(applicantKey(vault), "no key is made before a code is asked")

        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm.copy(email = " lou@example.org "))
        val r1 = server.takeRequest()
        assertEquals("/api/v1/cards/K7Q2MX/claim-start", r1.path)
        val b1 = r1.body.readUtf8()
        // the whole form (SPEC 19.89): the belfry keeps it for the e-mail's Confirm button
        assertEquals("""{"email":"lou@example.org","name":"Lou","client":"belfry-android","title":"Sourdough starters","about":"Swap starters."}""", b1)
        val key = auth(r1, b1).pubkey
        assertEquals(key, LocalSigner(applicantKey(vault)!!).pubkey, "the applicant key of this belfry signs, kept in the vault")

        // a wrong code: the key stays, nothing is kept of the answer
        server.enqueue(json(400, """{"error":"wrong_code","tries_left":4,"message":"no"}"""))
        val wrong = assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "111111") }
        assertEquals(sh.belfry.core.model.CardError.WRONG_CODE, wrong.code)
        assertEquals(4, wrong.triesLeft)
        assertEquals(key, signedBy(server.takeRequest()))
        assertEquals(key, LocalSigner(applicantKey(vault)!!).pubkey)
        assertFalse(on.cardClaimWaiting)

        // the right code: the session is on the account the belfry named, its client key the key that signed
        val account = LocalSigner.random()
        server.enqueue(claimed(signer(account), account.pubkey))
        val (session, group) = on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "123456")
        sessions.add(session)
        val r2 = server.takeRequest()
        assertEquals("/api/v1/cards/K7Q2MX/claim-verify", r2.path)
        val b2 = r2.body.readUtf8()
        assertEquals("""{"email":"lou@example.org","code":"123456","name":"Lou","client":"belfry-android","title":"Sourdough starters","about":"Swap starters."}""", b2)
        assertEquals(key, auth(r2, b2).pubkey)
        assertEquals("pod-sourdough-ab12", group)
        assertEquals(account.pubkey, session.me)
        val saved = SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!
        assertEquals(key, LocalSigner(saved.clientSecret).pubkey)
        assertNull(saved.guest, "opened as the e-mail log-in opens an account: no guest record")
        // nothing of the flow is left: the applicant key is the session's now
        assertNull(applicantKey(vault))
        assertNull(vault.get(Onboarding.V_CARD_CLAIM))
        assertFalse(on.cardClaimWaiting)
        assertNull(on.pendingCard)
    }

    @Test
    fun aCardsClaimWhoseKeyIsTakenAsksTheNextCodeWithANewKey() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { community() }
        val c = community()
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm)
        val first = signedBy(server.takeRequest())
        server.enqueue(json(409, """{"error":"key_taken"}"""))
        assertEquals(sh.belfry.core.model.CardError.KEY_TAKEN, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "123456") }.code)
        server.takeRequest()
        assertNull(applicantKey(vault))
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm)
        assertTrue(signedBy(server.takeRequest()) != first)

        // claimed after the code (a race), expired, a busy belfry: the key stays, nobody is signed in
        val key = LocalSigner(applicantKey(vault)!!).pubkey
        for (answer in listOf(409 to """{"error":"claimed","group":"pod-x-1","invite":"AbCdEfGhIjKlMnOpQrStUvWx_-12"}""", 410 to """{"error":"expired"}""", 503 to """{"error":"signer"}""", 409 to """{"error":"hashtag_taken"}""")) {
            server.enqueue(json(answer.first, answer.second))
            assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "123456") }
            server.takeRequest()
            assertEquals(key, LocalSigner(applicantKey(vault)!!).pubkey)
            assertFalse(on.hasSession)
            assertFalse(on.cardClaimWaiting)
        }
        // a 200 that is not a session is not a sign-in
        val pk = "cd".repeat(32)
        for (body in listOf("""{"signed_in":true,"bunker_url":"https://evil.example","pubkey":"$pk","group":"pod-x-1"}""", """{"signed_in":true,"bunker_url":"bunker://$pk?relay=wss%3A%2F%2Fr.example.org","group":"pod-x-1"}""", """{"bunker_url":"bunker://$pk?relay=wss%3A%2F%2Fr.example.org","pubkey":"$pk","group":"pod-x-1"}""", """{"signed_in":true,"bunker_url":"bunker://$pk?relay=wss%3A%2F%2Fr.example.org","pubkey":"$pk","group":"a b"}""", "<html>")) {
            server.enqueue(json(200, body))
            assertEquals(sh.belfry.core.model.CardError.FAILED, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "123456") }.code)
            server.takeRequest()
            assertFalse(on.cardClaimWaiting)
        }
    }

    @Test
    fun aCardsClaimWhoseSignerIsAnotherKeyOpensNothing() = runBlocking<Unit> {
        var now = 1_800_000_000L
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { now }, ZoneOffset.UTC) { community() }
        val c = community()
        // the belfry names one key, its signer answers with another: no session, nothing kept
        server.enqueue(claimed(signer(LocalSigner.random()), LocalSigner.random().pubkey))
        assertEquals("mismatch", assertFailsWith<OnboardingException> { on.cardClaimVerify(c, "K7Q2MX", sh.belfry.core.model.CardKind.GROUP, cardForm, "123456") }.code)
        assertFalse(on.hasSession)
        assertFalse(on.cardClaimWaiting)
        assertNull(on.resumeCardClaim())

        // the app stopped after the right code, before its session was open: it opens on the next start, with no new code
        val account = LocalSigner.random()
        val secret = on.applicantSecret("example.org")
        val kept = buildJsonObject {
            put("community", c.toJson()); put("id", JsonPrimitive("K7Q2MX")); put("bunkerUrl", JsonPrimitive(signer(account))); put("pubkey", JsonPrimitive(account.pubkey))
            put("group", JsonPrimitive("pod-sourdough-ab12")); put("at", JsonPrimitive(now))
        }.toString()
        vault.set(Onboarding.V_CARD_CLAIM, kept)
        val before = server.requestCount
        val again = Onboarding(vault, MemoryStore(), http, scope, { now }, ZoneOffset.UTC) { community() }
        assertTrue(again.cardClaimWaiting)
        val (session, group) = again.resumeCardClaim()!!
        sessions.add(session)
        assertEquals(before, server.requestCount, "no call to the belfry: the code was spent")
        assertEquals(account.pubkey, session.me)
        assertEquals("pod-sourdough-ab12", group)
        assertEquals(LocalSigner(secret).pubkey, LocalSigner(SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!.clientSecret).pubkey)
        assertNull(vault.get(Onboarding.V_CARD_CLAIM))

        // another account is open when it resumes: the claimed one joins the list, the open one stays the current one
        val open = again.demo()
        sessions.add(open)
        assertEquals(open.accountId, again.accounts.current)
        vault.set(Onboarding.V_APPLICANT + ":example.org", secret) // the key the claim was asked with
        vault.set(Onboarding.V_CARD_CLAIM, kept)
        val (other, _) = again.resumeCardClaim(keepCurrent = open.accountId)!!
        sessions.add(other)
        assertEquals(open.accountId, again.accounts.current, "never a silent switch")
        assertTrue(again.accounts.accounts.any { it.id == other.accountId })

        // one kept for more than an hour is forgotten
        vault.set(Onboarding.V_CARD_CLAIM, kept)
        now += Onboarding.CARD_CLAIM_SECONDS + 1
        assertFalse(again.cardClaimWaiting)
        assertNull(again.resumeCardClaim())
        assertNull(vault.get(Onboarding.V_CARD_CLAIM))
    }

    @Test
    fun whatWasTypedForACardIsKeptForThatCardOnly() {
        val vault = MemoryVault()
        val on = Onboarding(vault, MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { community() }
        val link = sh.belfry.core.model.CardLink("example.org", "K7Q2MX")
        assertNull(on.cardForm(link))
        on.keepCardForm(link, cardForm)
        assertEquals(cardForm, Onboarding(vault, MemoryStore(), http, scope) { community() }.cardForm(link))
        assertNull(on.cardForm(sh.belfry.core.model.CardLink("example.org", "T9PC4H")))
        assertNull(on.cardForm(sh.belfry.core.model.CardLink("other.example", "K7Q2MX")))
        on.dropCardForm()
        assertNull(on.cardForm(link))
        on.pendingCard = link
        assertEquals(link, Onboarding(vault, MemoryStore(), http, scope) { community() }.pendingCard)
        on.pendingCard = sh.belfry.core.model.CardLink("example.org", "")
        assertEquals(sh.belfry.core.model.CardLink("example.org", ""), on.pendingCard)
        on.pendingCard = null
        assertNull(on.pendingCard)
    }

    @Test
    fun theDemosCardNeedsNoBelfry() = runBlocking<Unit> {
        val on = Onboarding(MemoryVault(), MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { throw IOException("no network in the demo") }
        val c = on.cardCommunity(sh.belfry.core.engine.Demo.DOMAIN)
        assertEquals(sh.belfry.core.engine.Demo.NAME, c.name)
        assertEquals(sh.belfry.core.model.CardInfo.Unclaimed(sh.belfry.core.model.CardKind.TOPIC), on.cardInfo(c, "T9PC4H"))
        assertEquals(sh.belfry.core.model.HashtagState.TAKEN, on.cardHashtag(c, "general"))
        on.cardClaimStart(c, "T9PC4H", sh.belfry.core.model.CardKind.TOPIC, sh.belfry.core.model.CardForm(hashtag = "tool-library", name = "Dev Patel", email = "dev@example.org"))
        val f = sh.belfry.core.model.CardForm(title = "Tool library", about = "Borrow drills.", hashtag = "tool-library", name = "Dev Patel", email = "dev@example.org")
        assertEquals(2, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimVerify(c, "T9PC4H", sh.belfry.core.model.CardKind.TOPIC, f, "000000") }.triesLeft)
        val (session, group) = on.cardClaimVerify(c, "T9PC4H", sh.belfry.core.model.CardKind.TOPIC, f, "123456")
        sessions.add(session)
        assertEquals("tool-library", group)
        assertTrue(session.localOnly)
        session.flush(); session.settle()
        val g = session.world.value.group("tool-library")!!
        assertEquals("Borrow drills.", g.about) // as the belfry makes a topic now: the description alone
        assertFalse(g.isPod)
        // that card is claimed in this demo from then on; a claimed card can't be started
        assertEquals("tool-library", (session.cards.info("T9PC4H") as sh.belfry.core.model.CardInfo.Claimed).group)
        assertEquals(sh.belfry.core.model.CardError.CLAIMED, assertFailsWith<sh.belfry.core.model.CardFailed> { session.cards.claim("T9PC4H", sh.belfry.core.model.CardKind.TOPIC, f) }.code)
        assertEquals(sh.belfry.core.model.CardError.CLAIMED, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimStart(c, "CXAWMS", sh.belfry.core.model.CardKind.TOPIC, f) }.code)
        // a group card, signed in to the demo
        val pod = session.cards.claim("K7Q2MX", sh.belfry.core.model.CardKind.GROUP, sh.belfry.core.model.CardForm(title = "Sourdough starters", about = "Swap starters."))
        session.flush(); session.settle()
        assertTrue(pod.startsWith("pod-sourdough-starters"))
        assertTrue(session.world.value.group(pod)!!.isPod)
        assertEquals(sh.belfry.core.model.HashtagState.TAKEN, session.cards.hashtag("tool-library"))
        // guest mode writes nothing
        session.demoGuestMode("general")
        assertEquals(sh.belfry.core.model.CardError.GUEST_NOT_SAVED, assertFailsWith<sh.belfry.core.model.CardFailed> { session.cards.claim("K7Q2MX", sh.belfry.core.model.CardKind.GROUP, f) }.code)
    }

    // ---- printed cards: the e-mail's Confirm button and the waiting screen (SPEC 19.89; docs/cards.md §2.3) --------

    private val K = sh.belfry.core.model.CardKind.GROUP
    private fun cardOnboarding(vault: MemoryVault, now: () -> Long = { 1_800_000_000L }) = Onboarding(vault, MemoryStore(), http, scope, now, ZoneOffset.UTC) { community() }
    private val token = "Tk_" + "a".repeat(40)

    /** claim-poll: 202 waits, every refusal is said, 200 opens the session through the kept answer and open(expect). */
    @Test
    fun theWaitingScreensPollReceivesTheSessionOnce() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        // no code asked from this phone: nothing to ask with, and no key is made for it
        assertEquals(sh.belfry.core.model.CardError.UNKNOWN, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimPoll(c, "K7Q2MX") }.code)
        assertNull(applicantKey(vault))
        assertEquals(0, server.requestCount)

        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        val key = signedBy(server.takeRequest())

        // 202 pending: still waiting; signed by the claim-start key, body {}
        server.enqueue(json(202, """{"pending":true}"""))
        assertEquals(Onboarding.CardPoll.Waiting, on.cardClaimPoll(c, "K7Q2MX"))
        val p1 = server.takeRequest()
        assertEquals("/api/v1/cards/K7Q2MX/claim-poll", p1.path)
        val pb = p1.body.readUtf8()
        assertEquals("{}", pb)
        assertEquals(key, auth(p1, pb).pubkey)

        // each refusal, in the app's code; none touches the key or keeps anything
        for ((answer, code) in listOf(
            json(410, """{"error":"expired"}""") to sh.belfry.core.model.CardError.EXPIRED,
            json(404, """{"error":"not_found"}""") to sh.belfry.core.model.CardError.UNKNOWN,
            json(429, """{"error":"too_many"}""") to sh.belfry.core.model.CardError.TOO_MANY,
            json(503, """{"error":"relay"}""") to sh.belfry.core.model.CardError.SIGNER,
            json(200, """{"signed_in":true,"bunker_url":"https://evil.example","pubkey":"${"cd".repeat(32)}","group":"pod-x-1"}""") to sh.belfry.core.model.CardError.FAILED,
        )) {
            server.enqueue(answer)
            assertEquals(code, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimPoll(c, "K7Q2MX") }.code)
            server.takeRequest()
            assertEquals(key, LocalSigner(applicantKey(vault)!!).pubkey)
            assertFalse(on.cardClaimWaiting)
            assertFalse(on.hasSession)
        }

        // 200: Confirm was tapped on another device; the session is bound to the claim-start key and opened as the code's
        val account = LocalSigner.random()
        server.enqueue(claimed(signer(account), account.pubkey))
        val got = kotlin.test.assertIs<Onboarding.CardPoll.In>(on.cardClaimPoll(c, "K7Q2MX"))
        sessions.add(got.session)
        server.takeRequest()
        assertEquals(account.pubkey, got.session.me)
        assertEquals("pod-sourdough-ab12", got.group)
        assertEquals(key, LocalSigner(SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!.clientSecret).pubkey)
        assertNull(vault.get(Onboarding.V_CARD_CLAIM))
        assertNull(applicantKey(vault))
        // after it: nothing more is asked, nothing is said
        val before = server.requestCount
        assertEquals(Onboarding.CardPoll.Taken, on.cardClaimPoll(c, "K7Q2MX"))
        assertEquals(before, server.requestCount)
    }

    /** A poll's session whose signer is another key opens nothing; one whose signer does not answer is kept and opened later, once. */
    @Test
    fun aPolledSessionGoesThroughTheKeptAnswer() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        server.takeRequest()
        server.enqueue(claimed(signer(LocalSigner.random()), LocalSigner.random().pubkey))
        assertEquals("mismatch", assertFailsWith<OnboardingException> { on.cardClaimPoll(c, "K7Q2MX") }.code)
        server.takeRequest()
        assertFalse(on.hasSession)
        assertFalse(on.cardClaimWaiting)
    }

    /** claim-confirm: the token, signed by this phone's applicant key; same_device → the kept answer and open(expect). */
    @Test
    fun theConfirmLinkOnTheSameDeviceOpensTheSession() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        val key = signedBy(server.takeRequest())

        val account = LocalSigner.random()
        server.enqueue(json(200, buildJsonObject {
            put("confirmed", JsonPrimitive(true)); put("group", JsonPrimitive("pod-sourdough-ab12")); put("same_device", JsonPrimitive(true))
            put("signed_in", JsonPrimitive(true)); put("bunker_url", JsonPrimitive(signer(account))); put("pubkey", JsonPrimitive(account.pubkey)); put("npub", JsonPrimitive("npub1x"))
        }.toString()))
        val got = kotlin.test.assertIs<Onboarding.CardConfirm.In>(on.cardClaimConfirm(c, "K7Q2MX", token))
        sessions.add(got.session)
        val r = server.takeRequest()
        assertEquals("/api/v1/cards/K7Q2MX/claim-confirm", r.path)
        val b = r.body.readUtf8()
        assertEquals("""{"token":"$token"}""", b)
        assertEquals(key, auth(r, b).pubkey, "signed by the key that started the claim")
        assertEquals(account.pubkey, got.session.me)
        assertEquals("pod-sourdough-ab12", got.group)
        assertEquals(key, LocalSigner(SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!.clientSecret).pubkey)
        assertNull(vault.get(Onboarding.V_CARD_CLAIM))

        // the lead's rule: the waiting screen's next poll answers 410: never "expired", it stops silently
        server.enqueue(json(410, """{"error":"expired"}"""))
        assertEquals(Onboarding.CardPoll.Taken, on.cardClaimPoll(c, "K7Q2MX"))
    }

    /** The lead's rule, the race: the poll's 410 arrives while the same-device confirm is being opened (its answer kept, the signer slow). */
    @Test
    fun aPollsExpiredAfterTheSameDevicesConfirmSaysNothing() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        server.takeRequest()
        // claim-confirm answered same_device: its answer is kept, the session not open yet (the signer has not answered)
        val account = LocalSigner.random()
        vault.set(Onboarding.V_CARD_CLAIM, buildJsonObject {
            put("community", c.toJson()); put("id", JsonPrimitive("K7Q2MX")); put("bunkerUrl", JsonPrimitive(signer(account))); put("pubkey", JsonPrimitive(account.pubkey))
            put("group", JsonPrimitive("pod-sourdough-ab12")); put("at", JsonPrimitive(1_800_000_000L))
        }.toString())
        // the poll asks nothing then: it opens that kept answer, the same open(expect) path
        val before = server.requestCount
        val got = kotlin.test.assertIs<Onboarding.CardPoll.In>(on.cardClaimPoll(c, "K7Q2MX"))
        sessions.add(got.session)
        assertEquals(before, server.requestCount)
        assertEquals(account.pubkey, got.session.me)
        // and a 410 from then on is no expiry
        server.enqueue(json(410, """{"error":"expired"}"""))
        assertEquals(Onboarding.CardPoll.Taken, on.cardClaimPoll(c, "K7Q2MX"))
    }

    /** Confirmed for a claim this phone did not start: "Confirmed", no session; a phone with no key signs with one it never keeps. */
    @Test
    fun theConfirmLinkOnAnotherDevice() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        server.enqueue(json(200, """{"confirmed":true,"group":"pod-sourdough-ab12","same_device":false}"""))
        assertEquals(Onboarding.CardConfirm.Elsewhere("pod-sourdough-ab12"), on.cardClaimConfirm(c, "K7Q2MX", token))
        val r = server.takeRequest()
        assertNotNull(r.getHeader("Authorization"))
        assertNull(applicantKey(vault), "no key is kept for a link opened here")
        assertFalse(on.hasSession)
        // same_device claimed without this phone's key: the belfry's mistake, nothing opens
        server.enqueue(json(200, """{"confirmed":true,"group":"pod-x-1","same_device":true,"signed_in":true,"bunker_url":"bunker://${"cd".repeat(32)}?relay=wss%3A%2F%2Fr.example.org","pubkey":"${"cd".repeat(32)}"}"""))
        assertEquals(sh.belfry.core.model.CardError.FAILED, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimConfirm(c, "K7Q2MX", token) }.code)
        server.takeRequest()
        assertFalse(on.hasSession)
        // every refusal, in the app's code; nothing is kept
        for ((answer, code) in listOf(
            json(410, """{"error":"expired"}""") to sh.belfry.core.model.CardError.EXPIRED,
            json(404, """{"error":"not_found"}""") to sh.belfry.core.model.CardError.UNKNOWN,
            json(409, """{"error":"claimed","group":"pod-x-1","invite":"AbCdEfGhIjKlMnOpQrStUvWx_-12"}""") to sh.belfry.core.model.CardError.CLAIMED,
            json(409, """{"error":"hashtag_taken"}""") to sh.belfry.core.model.CardError.HASHTAG_TAKEN,
            json(409, """{"error":"retired"}""") to sh.belfry.core.model.CardError.RETIRED,
            json(409, """{"error":"own_key"}""") to sh.belfry.core.model.CardError.OWN_KEY,
            json(409, """{"error":"agent"}""") to sh.belfry.core.model.CardError.AGENT,
            json(409, """{"error":"key_taken"}""") to sh.belfry.core.model.CardError.KEY_TAKEN,
            json(429, """{"error":"too_many"}""") to sh.belfry.core.model.CardError.TOO_MANY,
            json(503, """{"error":"signer"}""") to sh.belfry.core.model.CardError.SIGNER,
            json(200, """{"confirmed":false,"group":"pod-x-1"}""") to sh.belfry.core.model.CardError.FAILED,
            json(200, """{"confirmed":true,"group":"a b"}""") to sh.belfry.core.model.CardError.FAILED,
        )) {
            server.enqueue(answer)
            assertEquals(code, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimConfirm(c, "K7Q2MX", token) }.code)
            server.takeRequest()
            assertFalse(on.hasSession)
            assertFalse(on.cardClaimWaiting)
        }
    }

    /** A claim answered by the Confirm link while another account is open: it never switches by itself when resumed later. */
    @Test
    fun aConfirmedClaimResumedWithAnotherAccountOpenNeverSwitches() = runBlocking<Unit> {
        val vault = MemoryVault()
        val on = cardOnboarding(vault)
        val c = community()
        server.enqueue(json(202, """{"sent":true}"""))
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        server.takeRequest()
        val secret = applicantKey(vault)!!
        // the signer did not answer when the confirm's session came: kept (the app was killed there)
        val account = LocalSigner.random()
        val kept = buildJsonObject {
            put("community", c.toJson()); put("id", JsonPrimitive("K7Q2MX")); put("bunkerUrl", JsonPrimitive(signer(account))); put("pubkey", JsonPrimitive(account.pubkey))
            put("group", JsonPrimitive("pod-sourdough-ab12")); put("at", JsonPrimitive(1_800_000_000L))
        }.toString()
        val again = cardOnboarding(vault)
        val open = again.demo()
        sessions.add(open)
        vault.set(Onboarding.V_APPLICANT + ":example.org", secret)
        vault.set(Onboarding.V_CARD_CLAIM, kept)
        val (other, group) = again.resumeCardClaim(keepCurrent = open.accountId)!!
        sessions.add(other)
        assertEquals("pod-sourdough-ab12", group)
        assertEquals(account.pubkey, other.me)
        assertEquals(open.accountId, again.accounts.current, "never a silent switch")
    }

    /** The demo mails nothing: its poll waits for ever, its Confirm link has expired; nothing leaves the device. */
    @Test
    fun theDemosWaitingScreen() = runBlocking<Unit> {
        val on = Onboarding(MemoryVault(), MemoryStore(), http, scope, { 1_800_000_000L }, ZoneOffset.UTC) { throw IOException("no network in the demo") }
        val c = on.cardCommunity(sh.belfry.core.engine.Demo.DOMAIN)
        on.cardClaimStart(c, "K7Q2MX", K, cardForm)
        assertEquals(Onboarding.CardPoll.Waiting, on.cardClaimPoll(c, "K7Q2MX"))
        assertEquals(sh.belfry.core.model.CardError.EXPIRED, assertFailsWith<sh.belfry.core.model.CardFailed> { on.cardClaimConfirm(c, "K7Q2MX", token) }.code)
        assertEquals(0, server.requestCount)
    }
}
