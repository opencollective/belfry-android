package sh.belfry.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.AppGroup
import sh.belfry.core.model.archive
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate

/**
 * Every kind of conversation opened as a WHOLE screen, with everything it starts by itself ("I was here", read marks, receipts,
 * typing): 0.29.1 crashed on opening an application's group, whose guard refused a write nobody had asked for. A new kind of
 * conversation, or a new guard, belongs here.
 */
class OpeningScreensTest : DemoShots() {
    private val thread = "pod-apply-abcd2345"
    private val hosts = "pod-hosts-abcd2345"

    /** GROUP as the groups relay has it: private, closed, WHO in it, something said by the first of them. */
    private fun privateGroup(group: String, name: String, vararg who: String) {
        fun relay(kind: Int, vararg t: List<String>) = Demo.relay.signNow(EventTemplate(kind, "", listOf(listOf("d", group)) + t, session.now() - 7200))
        session.demoAddEvents(listOf(
            relay(39000, listOf("name", name), listOf("private"), listOf("closed")), relay(39002, *who.map { listOf("p", it) }.toTypedArray()),
            Event((if (group == thread) "7" else "8").repeat(64), who[0], session.now() - 60, 9, listOf(listOf("h", group)), "Hello", ""),
        ))
    }

    private fun openAll(applicant: String) {
        started()
        val lena = Demo.lena.pubkey
        privateGroup(thread, "Application", lena, session.me)
        privateGroup(hosts, "Hosts", lena, session.me)
        val e = world.calendar.first { it.isNew && !it.meeting }
        session.demoAppGroups(mapOf(
            thread to AppGroup(AppGroup.Kind.THREAD, e.d, e.link, e.title, applicant = applicant, person = "Lena"),
            hosts to AppGroup(AppGroup.Kind.HOSTS, e.d, e.link, e.title),
        ))
        runBlocking { session.send(Actions.archive(world.group(Demo.POD_OPEN)!!, true)) }
        settle()
        assertTrue("archived", world.group(Demo.POD_OPEN)!!.archived)
        val screens: List<Pair<String, @Composable () -> Unit>> = listOf(
            "a channel" to { ChannelScreen(Demo.GENERAL, onMenu = {}) },
            "a channel with to-dos" to { ChannelScreen(Demo.GARDEN, onMenu = {}) },
            "a closed group" to { ChannelScreen(Demo.POD_CLOSED, onBack = {}) },
            "an archived group" to { ChannelScreen(Demo.POD_OPEN, onBack = {}) },
            "a private group" to { ChannelScreen(Demo.POD_PRIVATE, onBack = {}) },
            "an application's group" to { ChannelScreen(thread, onBack = {}) },
            "a thread in it" to { ThreadScreen(thread, "7".repeat(64)) },
            "a hosts' group" to { ChannelScreen(hosts, onBack = {}) },
            "an event" to { EventScreen(e.coord) },
            "a person" to { ConversationScreen("n:$lena") },
            "Notes" to { ConversationScreen("n:" + session.me) },
        )
        var at by mutableIntStateOf(0)
        compose.setContent { BelfryTheme { InDemo { key(at) { screens[at].second() } } } }
        for (i in screens.indices) {
            at = i
            try {
                // long enough for what the screen starts by itself: an error in it reaches the test here
                repeat(4) { compose.waitForIdle(); settle(); compose.mainClock.advanceTimeBy(500) }
                compose.waitForIdle()
            } catch (x: Throwable) { throw AssertionError("opening ${screens[i].first}: $x", x) }
        }
        val queued = world.all.filter { x -> x.pubkey == session.me && x.tags.any { it.size > 1 && it[0] == "h" && (it[1] == thread || it[1] == hosts) } }
        assertTrue("nothing is written in an application's or hosts' group", queued.isEmpty())
    }

    @Test fun asAHost() = openAll(applicant = Demo.lena.pubkey)
    @Test fun asTheApplicant() = openAll(applicant = session.me)
}
