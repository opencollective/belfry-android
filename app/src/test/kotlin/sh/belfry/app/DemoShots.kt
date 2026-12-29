package sh.belfry.app

import androidx.compose.ui.test.printToString
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.RecordingNav
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.MemoryVault
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Message
import sh.belfry.core.model.World
import sh.belfry.core.store.MemoryStore
import java.time.Instant
import java.time.ZoneOffset

/**
 * Screens in demo mode, for screenshot and interaction tests. Each test gets its own seeded
 * demo [session] (fixed clock, UTC, in memory, no network) and a [nav] that records where
 * screens wanted to go. Wrap the screen in [InDemo] (or use [demoShot]): it provides what `SessionScope` provides in
 * the app, with network pictures off.
 *
 *     class InfoShotsTest : DemoShots() {
 *         @Test fun info() = demoShot("channel-info") { ChannelInfoScreen(Demo.GENERAL) }
 *     }
 */
abstract class DemoShots : Shots() {
    val nav = RecordingNav()
    /** [sh.belfry.core.engine.Session.hostApplications]: on, as in a debug build; false = as a release. */
    protected open val hostApplications: Boolean = BuildConfig.HOST_APPLICATIONS

    private val sessionLazy = lazy {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val onboarding = Onboarding(MemoryVault(), MemoryStore(), OkHttpClient(), scope, clock = { NOW }, zone = ZoneOffset.UTC)
            onboarding.hostApplications = hostApplications
            onboarding.placeNames = true // the app shows the town's on-brand names (SPEC 19.31)
            onboarding.demo().also { it.settle() }
        }
    }
    /** A settled demo session. Not started: nothing changes behind a screenshot. Call [started] for tests that send. */
    val session: Session by sessionLazy

    /**
     * Each test's session is stopped after it: a started one kept its loops (outbox, read sync,
     * watchdog) running into the next tests of the same JVM, and once the main looper never went
     * idle every later test failed with AppNotIdleException (CI 2026-11-18).
     */
    /**
     * The demo session is built before the test sets its screen, never inside the first frame:
     * the first test of a fresh JVM (CardsShotsTest.createEvent, three times) built it there,
     * on the main thread, and the main looper never went idle again (AppNotIdleException in every
     * later test until the job's 45 minutes ran out; CI 2026-11-18 and 2026-11-19).
     */
    @org.junit.Before
    fun buildSession() {
        session
    }

    @org.junit.After
    fun stopSession() {
        if (sessionLazy.isInitialized()) try { session.stop() } catch (e: Exception) { }
    }

    val world: World get() = session.world.value

    /** Starts the session's own loops (the outbox publishes on the device). */
    fun started(): Session = session.also { it.start() }

    /** Publishes what is queued and waits for the world to show it. */
    /**
     * Makes me one of group ID's own stewards: a role 9000 by the groups key (`["p", me, "admin"]`, POST /group-roles). A belfry
     * steward alone does not run a closed group, and the relay's 39001 never counts (MOD-9…11, Xavier 2026-12-09).
     */
    fun makeMeStewardOf(id: String) {
        session.demoAddEvents(listOf(roleEvent(id, session.me)))
        compose.waitForIdle()
    }

    /** Me as a plain member of group ID (a 9000 by the relay, no role): ONB-89, a member sees its requests and chats about them. */
    fun joinAsMember(id: String) {
        session.demoAddEvents(listOf(sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(9000, "",
            listOf(listOf("h", id), listOf("p", session.me)), session.now()))))
        compose.waitForIdle()
    }

    fun roleEvent(id: String, who: String) = sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(9000, "",
        listOf(listOf("h", id), listOf("p", who, "admin")), session.now()))

    /** The relay's 39001 for group ID with WHO added, as zooid lists every belfry admin on a real belfry. */
    fun listInRelayAdmins(id: String, who: String) {
        val admins = (world.group(id)?.relayAdmins ?: emptySet()) + who
        session.demoAddEvents(listOf(sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(39001, "",
            listOf(listOf("d", id)) + admins.map { listOf("p", it, "admin") }, session.now()))))
        compose.waitForIdle()
    }

    /** Waits for [cond]; when it never comes, the failure says [holds] (what the session has) and what is on the screen (the test report keeps it). */
    fun waitOrSay(what: String, holds: () -> String = { "" }, cond: () -> Boolean) {
        try { compose.waitUntil(5_000, cond) } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val roots = compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true)
            val screen = roots.fetchSemanticsNodes().indices.joinToString("\n") { i -> "WINDOW $i\n" + roots[i].printToString(60) }
            throw AssertionError("never came: $what\nHOLDS ${holds()}\n$screen", e)
        }
    }

    fun settle() = runBlocking {
        session.flush()
        session.settle()
    }

    /** Posts a message as me in a channel and returns it once it is out (editable, deletable). */
    fun myMessage(text: String, channel: String = Demo.GENERAL): Message {
        runBlocking { session.postMessage(channel, text) }
        // Its id changes when it leaves the outbox (local id → event id): wait for the published one.
        repeat(200) {
            settle()
            // One snapshot for both questions: with two reads, the message could be taken from a world
            // where it is still queued (local id) and judged against the next one, where it is out.
            val w = world
            val m = w.messages(channel).lastOrNull { it.pubkey == session.me && it.text == text }
            if (m != null && !w.isPending(m.id)) return m
            Thread.sleep(25)
        }
        error("the message never left the demo outbox")
    }

    @Composable
    fun InDemo(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalNetworkImages provides false) {
            SessionScope(session, nav, content)
        }
    }

    /** `<name>.png` and `<name>-dark.png` of a signed-in screen. */
    fun demoShot(name: String, act: (() -> Unit)? = null, content: @Composable () -> Unit) = shot(name, act) { InDemo(content) }

    /** The same, capturing every window: for screens that open a sheet or a dialog. */
    fun demoScreenShot(name: String, act: (() -> Unit)? = null, content: @Composable () -> Unit) = screenShot(name, act) { InDemo(content) }

    companion object {
        /** Tuesday 10 November 2026, 10:30 UTC. */
        val NOW: Long = Instant.parse("2026-11-10T10:30:00Z").epochSecond
    }
}
