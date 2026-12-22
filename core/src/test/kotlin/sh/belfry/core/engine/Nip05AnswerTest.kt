package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import sh.belfry.core.dm.DmException
import sh.belfry.core.net.Community
import sh.belfry.core.net.Discovery
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.nostr.parseJsonOrNull
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The lead's fourth review, 1: a NIP-05 lookup tells "nobody by that name" from "no answer", and a
 * failed lookup of an address on this belfry never sends a direct message as e-mail in clear. Through
 * the real Discovery and a real Session; only the HTTP layer is fake.
 */
class Nip05AnswerTest {
    @Volatile private var mode = "key"
    private val key = "ab".repeat(32)
    private val xavier = "cd".repeat(32)
    private val outsider = "ef".repeat(32)
    @Volatile private var whoisDown = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        // the belfry's register: Xavier's key is a member here, the outsider's isn't
        if (req.url.host == "belfry.example.org" && req.url.encodedPath == "/api/v1/whois") {
            if (whoisDown) throw IOException("offline")
            return@Interceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body("""{"people":{"$xavier":"member"}}""".toResponseBody("application/json".toMediaType())).build()
        }
        if (req.url.encodedPath != "/.well-known/nostr.json") throw IOException("no network in tests")
        // other domains (iOS 7060d13's cases): xavierdamman.com knows "_" and "xavier"; nobody.example knows nobody
        if (req.url.host != "example.org") {
            val q = req.url.queryParameter("name")
            val body = when (req.url.host) {
                "xavierdamman.com" -> if (q == "_" || q == "xavier") """{"names":{"$q":"$xavier"}}""" else """{"names":{}}"""
                "nobody.example" -> """{"names":{}}"""
                "outside.example" -> """{"names":{"$q":"$outsider"}}"""
                else -> throw IOException("offline")
            }
            return@Interceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        val (code, body) = when (mode) {
            "key" -> 200 to """{"names":{"lina":"$key"}}"""
            "none" -> 200 to """{"names":{}}"""
            "5xx" -> 503 to "{}"
            "404" -> 404 to "not found"
            "junk" -> 200 to "<html>maintenance</html>"
            "nonames" -> 200 to """{"relays":{}}"""
            else -> throw IOException("offline")
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()

    @AfterTest fun tearDown() { scope.cancel() }

    private val failures = listOf("5xx", "404", "junk", "nonames", "offline")

    @Test fun answers() = runBlocking<Unit> {
        mode = "key"
        assertEquals(Discovery.Nip05Answer.Key(key), Discovery.nip05Answer("lina", "example.org", http))
        assertEquals(key, Discovery.nip05("lina", "example.org", http))
        mode = "none"
        assertEquals(Discovery.Nip05Answer.None, Discovery.nip05Answer("lina", "example.org", http))
        for (m in failures) {
            mode = m
            assertEquals(Discovery.Nip05Answer.Failed, Discovery.nip05Answer("lina", "example.org", http), m)
        }
    }

    @Test fun convForNeverDowngradesOnNoAnswer() = runBlocking<Unit> {
        val s = Session(Community.defaults("example.org"), MemoryStore(), LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        mode = "key"
        assertEquals("n:$key", s.convFor("lina@example.org"))
        mode = "none"
        assertEquals("m:lina@example.org", s.convFor("lina@example.org"), "nobody by that name here: an e-mail address")
        for (m in failures) {
            mode = m
            assertFailsWith<DmException>(m) { s.convFor("lina@example.org") }
        }
        assertEquals("m:ana@other.org", s.convFor("ana@other.org"), "another domain without an answer is e-mail")
    }

    // Xavier 2026-12-08 (iOS 7060d13, 278247b): any name@domain is looked up first; a bare domain is its "_" name
    @Test fun nip05AnywhereThenEmail() = runBlocking<Unit> {
        val s = Session(Community.defaults("example.org"), MemoryStore(), LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        assertEquals("n:$xavier", s.convFor("xavier@xavierdamman.com"))
        assertEquals("n:$xavier", s.convFor("XavierDamman.com"))
        assertEquals(null, s.convFor("nobody.example"))
        assertEquals("m:ana@nobody.example", s.convFor("ana@nobody.example"), "nobody by that name there: an e-mail")
        assertEquals("m:ana@down.example", s.convFor("ana@down.example"), "no answer elsewhere: still an e-mail")
        assertFailsWith<DmException> { s.convFor("down.example") }
        // a key from elsewhere that is no account of this belfry is not a direct message (the lead, 2026-12-08)
        assertEquals("m:bob@outside.example", s.convFor("bob@outside.example"), "an outside key: its address is e-mail")
        assertEquals(sh.belfry.core.dm.DirectMessages.NOT_HERE, assertFailsWith<DmException> { s.convFor("outside.example") }.message)
        // a key typed as such (hex, npub) goes through the same check (MSG-94)
        assertEquals("n:$xavier", s.convFor(xavier))
        assertEquals(sh.belfry.core.dm.DirectMessages.NOT_HERE, assertFailsWith<DmException> { s.convFor(outsider) }.message)
        assertEquals(sh.belfry.core.dm.DirectMessages.NOT_HERE, assertFailsWith<DmException> { s.convFor(sh.belfry.core.crypto.Bech32.npub(outsider)) }.message)
        whoisDown = true
        assertEquals(sh.belfry.core.dm.DirectMessages.CANT_LOOK_UP, assertFailsWith<DmException> { s.convFor("bob@outside.example") }.message)
        whoisDown = false
        // the belfry's other names count as its own: no answer there is never e-mail
        val doc = parseJsonOrNull("""{"domains":{"primary":"example.org","also":["old.example"]}}""") as kotlinx.serialization.json.JsonObject
        val t = Session(Community.parse("example.org", doc), MemoryStore(), LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        val e = assertFailsWith<DmException> { t.convFor("lina@old.example") }
        assertEquals(sh.belfry.core.dm.DirectMessages.CANT_LOOK_UP, e.message)
    }
}
