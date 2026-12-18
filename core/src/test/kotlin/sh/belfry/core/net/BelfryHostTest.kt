package sh.belfry.core.net

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/**
 * SRV-129 (2026-12-18): belfry.<domain> answers /.well-known/belfry.json and nostr.json as the root does. The root is
 * asked first and wins whenever it answers; belfry.<domain> only when the root gives no usable answer (offline, a
 * non-2xx, not JSON, belfry.json without `relays`); the host that answered is kept per domain until the next cold start.
 */
class BelfryHostTest {
    private val key = "ab".repeat(32)
    private val good = """{"name":"Valley","relays":{"community":"wss://relay.members.valley.example"}}"""

    /** What each host answers: (code, body), or null = offline. */
    private val answers = HashMap<String, Pair<Int, String>?>()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        val host = req.url.host
        asked += "$host${req.url.encodedPath}"
        val nostr = req.url.encodedPath == "/.well-known/nostr.json"
        val (code, body) = answers[if (nostr) "$host nostr" else host] ?: throw IOException("offline")
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()

    @BeforeTest fun setUp() { Discovery.forgetHosts() }
    @AfterTest fun tearDown() { Discovery.forgetHosts() }

    private fun fetch(d: String = "valley.example") = runBlocking { Discovery.fetch(d, http) }

    @Test fun theRootWinsWhenItAnswers() {
        answers["valley.example"] = 200 to good
        answers["belfry.valley.example"] = 200 to """{"name":"Other","relays":{}}"""
        assertEquals("Valley", fetch().name)
        assertEquals(listOf("valley.example/.well-known/belfry.json"), asked.toList(), "belfry.<domain> is never asked")
        assertEquals("valley.example", Discovery.hostFor("valley.example"))
    }

    @Test fun belfryDotDomainWhenTheRootGivesNoUsableAnswer() {
        val cases = listOf(
            "offline" to null,
            "a 403 HTML page" to (403 to "<html>Forbidden</html>"),
            "a 200 that is not JSON" to (200 to "<html>old site</html>"),
            "belfry.json without relays" to (200 to """{"name":"Old"}"""),
        )
        for ((why, root) in cases) {
            Discovery.forgetHosts(); asked.clear()
            answers["valley.example"] = root
            answers["belfry.valley.example"] = 200 to good
            val c = fetch()
            assertEquals("Valley", c.name, why)
            assertEquals("valley.example", c.domain, "$why: the community stays on the domain, not the host")
            assertEquals("wss://relay.members.valley.example", c.mainRelay, "$why: own-names checks still on the domain")
            assertEquals(listOf("valley.example/.well-known/belfry.json", "belfry.valley.example/.well-known/belfry.json"), asked.toList(), why)
            assertEquals("belfry.valley.example", Discovery.hostFor("valley.example"), why)
        }
    }

    @Test fun theHostThatWorkedIsKeptUntilAColdStart() {
        answers["valley.example"] = 403 to "<html>Forbidden</html>"
        answers["belfry.valley.example"] = 200 to good
        fetch(); asked.clear()
        fetch()
        assertEquals(listOf("belfry.valley.example/.well-known/belfry.json"), asked.toList(), "straight to the host that worked")
        // the root now points to the belfry, but within this run belfry.<domain> still answers: kept
        answers["valley.example"] = 200 to good
        asked.clear(); fetch()
        assertEquals(listOf("belfry.valley.example/.well-known/belfry.json"), asked.toList())
        // a cold start forgets the choice: the root first again, and it wins
        Discovery.forgetHosts(); asked.clear(); fetch()
        assertEquals(listOf("valley.example/.well-known/belfry.json"), asked.toList())
        assertEquals("valley.example", Discovery.hostFor("valley.example"))
    }

    @Test fun whenTheKeptHostStopsAnsweringTheRootIsAskedAgain() {
        answers["valley.example"] = null
        answers["belfry.valley.example"] = 200 to good
        fetch()
        answers["belfry.valley.example"] = null
        answers["valley.example"] = 200 to good
        asked.clear(); fetch()
        assertEquals(listOf("belfry.valley.example/.well-known/belfry.json", "valley.example/.well-known/belfry.json"), asked.toList())
        assertEquals("valley.example", Discovery.hostFor("valley.example"))
    }

    @Test fun neitherAnswers() {
        answers["valley.example"] = 403 to "<html>Forbidden</html>"
        answers["belfry.valley.example"] = 502 to "bad gateway"
        assertFailsWith<IOException> { fetch() }
        assertEquals("valley.example", Discovery.hostFor("valley.example"))
    }

    @Test fun aBelfryDotNameIsNotAskedTwiceOver() {
        answers["belfry.sh"] = null
        assertFailsWith<IOException> { fetch("belfry.sh") }
        assertEquals(listOf("belfry.sh/.well-known/belfry.json"), asked.toList(), "no belfry.belfry.sh")
    }

    @Test fun namesInBothOrders() = runBlocking<Unit> {
        // root first: it answers "nobody", which is an answer; belfry.<domain> is not asked
        answers["valley.example nostr"] = 200 to """{"names":{}}"""
        answers["belfry.valley.example nostr"] = 200 to """{"names":{"ana":"$key"}}"""
        assertEquals(Discovery.Nip05Answer.None, Discovery.nip05Answer("ana", "valley.example", http))
        assertEquals(listOf("valley.example/.well-known/nostr.json"), asked.toList())
        // the root gives no usable answer: belfry.<domain>
        Discovery.forgetHosts(); asked.clear()
        answers["valley.example nostr"] = 403 to "<html>Forbidden</html>"
        assertEquals(Discovery.Nip05Answer.Key(key), Discovery.nip05Answer("ana", "valley.example", http))
        assertEquals(listOf("valley.example/.well-known/nostr.json", "belfry.valley.example/.well-known/nostr.json"), asked.toList())
        // kept: the next name goes straight there
        asked.clear()
        assertEquals(key, Discovery.nip05("ana", "valley.example", http))
        assertEquals(listOf("belfry.valley.example/.well-known/nostr.json"), asked.toList())
        // neither: no answer
        Discovery.forgetHosts(); asked.clear()
        answers["belfry.valley.example nostr"] = null
        assertIs<Discovery.Nip05Answer.Failed>(Discovery.nip05Answer("ana", "valley.example", http))
    }
}
