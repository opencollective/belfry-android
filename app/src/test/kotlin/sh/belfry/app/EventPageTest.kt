package sh.belfry.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.Rsvp

/** The event's page (boards events/evp-*): the bar alone, About until I answered, my part in one line, four tabs, ⌄. */
class EventPageTest : DemoShots() {
    private fun ev(d: String): CalEvent = world.calendar.first { it.d == d }
    private val swap get() = ev(Demo.SWAP_D)
    private val repair get() = ev(Demo.REPAIR_D)

    private fun has(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun open(e: CalEvent) { started(); compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }; compose.waitForIdle() }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun coverIn() { compose.waitUntil(30_000) { has("cover-loaded") }; compose.waitForIdle() }

    /** evp-visitor: what it is and the three answers; no tabs, no field to write in. */
    @Test fun beforeIAnswer() {
        demoShot("evp-visitor", act = { coverIn() }) { EventScreen(swap.coord) }
        assertTrue(has("event-fold") && has("event-details") && has("event-hosted-by"))
        assertTrue(has("rsvp-accepted") && has("rsvp-tentative") && has("rsvp-declined"))
        assertFalse(has("event-tabs"))
        assertTrue("no field yet", compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        // folded: the chat, to read; the answers stay in reach, still nothing to write in
        tap("event-fold")
        assertTrue(!has("event-details") && has("rsvp-accepted"))
        assertTrue(compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
    }

    /** One tap on Going: one answer; what it is goes into ⌄, "You're going", the tabs, on Chat. */
    @Test fun answeringOpensTheChat() {
        open(swap)
        tap("rsvp-accepted")
        compose.waitUntil(10_000) { swap.rsvps[session.me] == Rsvp.ACCEPTED && has("event-tabs") }
        assertTrue(!has("event-details") && has("event-mine") && shows("You're going"))
        compose.onNodeWithTag("event-tab-chat").assert(isSelected())
        // ⌄: what it is first; my answer is changed from there
        tap("event-more")
        assertTrue(has("event-menu") && has("event-details") && has("event-menu-leave"))
        compose.onNodeWithTag("event-menu-answer").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("rsvp-tentative") }
        assertFalse(has("event-menu"))
    }

    /** An admin of the community who doesn't host it answers like everybody, and doesn't run it (EV-14; the demo's person is one). */
    @Test fun anAdminAnswersAndDoesntRunIt() {
        open(swap)
        assertTrue(world.isCommunityAdmin && swap.creator != session.me)
        assertTrue(has("rsvp-accepted") && has("event-details"))
        tap("event-more")
        for (t in listOf("event-edit", "event-menu-cancel", "menu-cohost", "event-menu-checkin", "event-delete")) compose.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun going() {
        started()
        runBlocking { session.events.rsvp(swap, Rsvp.ACCEPTED) }
        settle()
        demoShot("evp-going") { EventScreen(swap.coord) }
        assertTrue(has("event-tabs") && !has("event-details"))
    }

    /** evp-menu. A row that isn't there: nothing behind it. */
    @Test fun menu() {
        demoShot("evp-menu", act = { tap("event-more") }) { EventScreen(repair.coord) }
        for (t in listOf("event-menu-who", "event-menu-search", "event-menu-people", "event-menu-share")) compose.onNodeWithTag(t).performScrollTo().assertExists()
        // Attendees of the menu is the tab
        compose.onNodeWithTag("event-menu-people").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(!has("event-menu") && has("event-people"))
        compose.onNodeWithTag("event-tab-people").assert(isSelected())
    }

    @Test fun theTabs() {
        open(repair)
        tap("event-tab-updates")
        assertFalse(has("event-people"))
        tap("event-tab-people")
        assertTrue(has("event-people"))
        tap("event-tab-photos")
        assertFalse(has("event-people"))
        tap("event-tab-chat")
        compose.onNodeWithTag("event-tab-chat").assert(isSelected())
    }

    /** EV-129: the four fit side by side with somebody asking; each label is one line. */
    @Test fun theTabsFit() {
        open(repair)
        assertTrue(has("event-tab-asking"))
        val tabs = compose.onNodeWithTag("event-tabs").fetchSemanticsNode().boundsInRoot
        for (t in listOf("updates", "people", "chat", "photos")) compose.onNodeWithTag("event-tab-$t").fetchSemanticsNode().let { n -> assertTrue(t, n.size.width > 0 && n.boundsInRoot.right <= tabs.right + 1f && n.boundsInRoot.width >= n.size.width - 1f) }
    }

    /** What is half-written in the chat never stands in Updates, where it would go out as an announcement. */
    @Test fun theChatsDraftNeverStandsInUpdates() {
        open(repair)
        val field = { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.EditableText) { androidx.compose.ui.text.AnnotatedString("") }.text } }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("half a thought")
        compose.waitUntil(5_000) { field().any { it.contains("half a thought") } }
        compose.mainClock.advanceTimeBy(2_000)
        tap("event-tab-updates")
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertTrue(field().none { it.contains("half a thought") })
        tap("event-tab-chat")
        compose.waitUntil(5_000) { field().any { it.contains("half a thought") } }
    }

    /** evp-attendees-host: who asks first, with their number on the tab. */
    @Test fun attendeesForAHost() {
        demoShot("evp-attendees-host", act = { tap("event-tab-people") }) { EventScreen(repair.coord) }
        assertTrue(has("event-asking") && has("event-tab-asking") && has("event-guests"))
    }

    /** evp-host-on's line, for someone going: on now, until when. */
    @Test fun onNow() {
        started()
        runBlocking { session.events.rsvp(ev(Demo.CALL_D), Rsvp.ACCEPTED) }
        settle()
        demoShot("evp-on-now") { EventScreen(ev(Demo.CALL_D).coord) }
        assertTrue(has("event-on-now") && shows("On now, until"))
    }

    /** "Tickets" of the menu: a sheet scrolls by itself, a second scroll inside it closed the app (v0.30.0). */
    @Test fun ticketsFromTheMenu() {
        open(repair)
        tap("event-more")
        compose.onNodeWithTag("event-menu-tickets").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("event-tickets") }
    }

    /** Font scale 2: nothing clips; the four tabs stay beside each other. */
    @Test fun fontScale2() {
        @Composable fun Big(content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density, 2f), content = content) }
        demoShot("evp-font2") { Big { EventScreen(repair.coord) } }
        assertEquals(1, compose.onAllNodesWithTag("event-tabs").fetchSemanticsNodes().size)
    }
}
