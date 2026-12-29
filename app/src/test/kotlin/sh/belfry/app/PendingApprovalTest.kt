package sh.belfry.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.signin.WayInFlow
import sh.belfry.app.ui.signin.WayInStart
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.WayIn
import sh.belfry.core.net.Community
import sh.belfry.core.net.WayInApi
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** "Your request is pending" goes on by itself once a steward approves, whatever happened to the asks before. The belfry is answered here. */
class PendingApprovalTest : Shots() {
    private val riverside = Community.defaults("riverside.example").copy(name = "Riverside")
    private val pending = """{"state":"pending","name":"Lina","username":"lina","email":"lina@example.org"}"""
    private val approved = """{"state":"approved","signed_in":true,"bunker_url":"bunker://${"cd".repeat(32)}?relay=wss%3A%2F%2Frelay.riverside.example&secret=abc","pubkey":"${"ab".repeat(32)}","nip05":"lina@riverside.example"}"""

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
    private val asks = AtomicInteger()
    /** What the belfry does with an ask. */
    @Volatile private var answer: (Interceptor.Chain) -> Pair<Int, String> = { 200 to pending }
    private val signed = CopyOnWriteArrayList<WayIn.Signed>()
    private val instead = CopyOnWriteArrayList<String?>()
    @Volatile private var older = 0
    /** What the app was told to keep (true) or forget (false) of the request. */
    private val kept = CopyOnWriteArrayList<Boolean>()
    /** Who signed each ask (NIP-98). */
    private val askedBy = CopyOnWriteArrayList<String>()
    @Volatile private var opening: () -> Unit = {}

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val auth = String(java.util.Base64.getDecoder().decode(chain.request().header("Authorization")!!.removePrefix("Nostr ")))
        askedBy += Regex("\"pubkey\":\"([0-9a-f]{64})\"").find(auth)!!.groupValues[1]
        asks.incrementAndGet()
        val (code, body) = answer(chain)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("test").body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()

    private fun show() {
        val api = WayInApi(riverside, http, "11".repeat(32), timeoutMs = 500)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                BelfryTheme {
                    WayInFlow(riverside, WayInStart.PENDING, api, { emptyList() }, onSigned = { signed += it; opening() }, onOlder = { older++ }, onSignInInstead = { instead += it }, onPending = { kept += it }, onBack = {})
                }
            }
        }
    }

    private fun until(cond: () -> Boolean) = compose.waitUntil(30_000) { cond() }
    private fun asked(more: Int) { val n = asks.get() + more; until { asks.get() >= n } }
    private fun app(s: Lifecycle.State) { compose.runOnUiThread { owner.registry.currentState = s } }
    private fun stillPending() { compose.waitForIdle(); compose.onNodeWithTag("wayin-pending", useUnmergedTree = true).assertExists() }
    private fun goesOn() {
        until { signed.isNotEmpty() }
        assertEquals("ab".repeat(32), signed[0].pubkey)
        assertTrue("never the sign-in screen", instead.isEmpty() && older == 0)
    }

    @Test fun approvedWhileTheScreenIsOpen() {
        show()
        asked(1)
        stillPending()
        answer = { 200 to approved }
        goesOn()
        compose.mainClock.advanceTimeBy(20_000)
        assertEquals("opened once", 1, signed.size)
    }

    /** Over an open account the screen can be left; alone it has no Back. */
    @Test fun itsBackOnlyOverAnOpenAccount() {
        var left = 0
        val api = WayInApi(riverside, http, "11".repeat(32), timeoutMs = 500)
        var over by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                BelfryTheme {
                    WayInFlow(riverside, WayInStart.PENDING, api, { emptyList() }, onSigned = {}, onOlder = {}, onSignInInstead = {}, onPending = {}, onBack = {}, onLeavePending = if (over) ({ left++ }) else null)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.runOnUiThread { over = true }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals(1, left)
    }

    @Test fun approvedInTheBackgroundAndBack() {
        show()
        asked(1)
        app(Lifecycle.State.CREATED)
        compose.waitForIdle()
        answer = { 200 to approved }
        compose.mainClock.advanceTimeBy(20_000)
        assertTrue("nothing asked while away", signed.isEmpty())
        app(Lifecycle.State.RESUMED)
        goesOn()
    }

    /** The app goes away in the middle of the ask that brings the session: it comes once, so it is kept. */
    @Test fun theAnswerThatComesWhileTheAppGoesAwayIsKept() {
        val go = java.util.concurrent.CountDownLatch(1)
        val asking = java.util.concurrent.CountDownLatch(1)
        val given = AtomicInteger()
        answer = {
            asking.countDown(); go.await(300, java.util.concurrent.TimeUnit.MILLISECONDS)
            200 to if (given.incrementAndGet() == 1) approved else """{"state":"approved","signed_in":false,"nip05":"lina@riverside.example"}"""
        }
        show()
        until { asking.count == 0L }
        app(Lifecycle.State.CREATED)
        go.countDown()
        until { given.get() >= 1 }
        app(Lifecycle.State.RESUMED)
        goesOn()
    }

    @Test fun anAskThatHangs() {
        answer = { chain -> while (!chain.call().isCanceled()) Thread.sleep(10); throw IOException("Canceled") }
        show()
        asked(2)
        stillPending()
        answer = { 200 to approved }
        goesOn()
    }

    @Test fun noNetworkAndBack() {
        answer = { throw java.net.UnknownHostException("riverside.example") }
        show()
        asked(3)
        stillPending()
        answer = { 200 to approved }
        goesOn()
    }

    /** A Wi-Fi's log-in page, a proxy's 404 or 502 while the belfry restarts: not the belfry's word. */
    @Test fun somebodyElsesAnswerDecidesNothing() {
        for (a in listOf(200 to "<html>Log in to this Wi-Fi</html>", 404 to "<html>Not found</html>", 502 to "")) {
            answer = { a }
            if (asks.get() == 0) show()
            asked(2)
            stillPending()
        }
        assertTrue("the request is not forgotten", kept.none { !it })
        answer = { 200 to approved }
        goesOn()
        assertEquals("every ask by the key the request was sent with", 1, askedBy.toSet().size)
    }

    /** The answer with the session got lost and the belfry gives it again. */
    @Test fun theAnswerLostOnceAndGivenAgain() {
        val n = AtomicInteger()
        answer = { if (n.incrementAndGet() == 1) throw IOException("connection reset") else 200 to approved }
        show()
        goesOn()
    }

    /** Lost, and the belfry says "handed out already": the log-in with their address, never a dead end. */
    @Test fun theAnswerLostForGoodOpensTheLogIn() {
        answer = { 200 to """{"state":"approved","signed_in":false,"nip05":"lina@riverside.example"}""" }
        show()
        until { instead.isNotEmpty() }
        assertEquals(listOf<String?>("lina@riverside.example"), instead.toList())
    }

    @Test fun aSignerThatDoesNotAnswerIsAskedAgainWithTheSameSession() {
        val n = AtomicInteger()
        opening = { if (n.incrementAndGet() < 3) throw IllegalStateException("the signer did not answer") }
        answer = { 200 to approved }
        show()
        until { signed.size == 3 }
        assertEquals("the session was asked for once", 1, asks.get())
        assertTrue(instead.isEmpty())
        assertTrue(compose.onAllNodesWithTag("wayin-pending", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
