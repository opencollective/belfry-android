package sh.belfry.core.net

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** UI-76: every call has a bounded time, and a call past it says "no connection" in our words. */
class TimeoutsTest {
    private val server = MockWebServer()

    @AfterTest fun tearDown() { try { server.shutdown() } catch (e: Exception) { } }

    private fun req() = Request.Builder().url("https://example.org/x").build()

    @Test fun theValues() {
        assertEquals(10_000L, HttpTimeouts.CONNECT_MS)
        assertEquals(20_000L, HttpTimeouts.CALL_MS)
        // a file: the outbox's upload try (2 minutes at least, 10 s per MB)
        assertEquals(120_000L, HttpTimeouts.transferMs(0))
        assertEquals(120_000L, HttpTimeouts.transferMs(3_000_000))
        assertEquals(500_000L, HttpTimeouts.transferMs(50_000_000))
    }

    @Test fun theSharedClientKeepsSocketsOpenButConnectsWithin10s() {
        val c = Relay.defaultClient()
        assertEquals(0, c.callTimeoutMillis, "a relay's socket must not end with a call timeout")
        assertEquals(0, c.readTimeoutMillis)
        assertEquals(10_000, c.connectTimeoutMillis)
    }

    @Test fun eachCallIsBounded() {
        val c = Relay.defaultClient()
        assertEquals(TimeUnit.MILLISECONDS.toNanos(20_000), c.bounded(req()).timeout().timeoutNanos())
        assertEquals(TimeUnit.MILLISECONDS.toNanos(120_000), c.boundedTo(req(), HttpTimeouts.transferMs(0)).timeout().timeoutNanos())
        // a client asked for a shorter call on purpose (sign-in's revoke: 3 s) keeps it
        val quick = c.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()
        assertEquals(TimeUnit.SECONDS.toNanos(3), quick.bounded(req()).timeout().timeoutNanos())
    }

    @Test fun aBelfryThatNeverAnswersIsNoConnection() = runBlocking<Unit> {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val http = OkHttpClient.Builder().callTimeout(300, TimeUnit.MILLISECONDS).build()
        val api = BelfryApi(Community.defaults("example.org").copy(apiBase = server.url("/api/v1").toString().trimEnd('/')), http)
        val started = System.nanoTime()
        val x = assertFailsWith<ApiException> { api.plainFetch(server.url("/api/v1/events/abc").toString()) }
        assertEquals("network", x.code)
        assertEquals("No connection to the belfry.", x.message, "our words, never OkHttp's \"timeout\"")
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5))
    }
}
