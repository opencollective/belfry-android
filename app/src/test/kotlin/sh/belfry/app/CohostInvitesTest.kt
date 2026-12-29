package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.CohostIgnored
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CohostInvite
import sh.belfry.core.model.eventByLink

/**
 * Calendar's Invited (Events canvas v24 on Xavier's comment, 2026-12-15: events/cohost-cal-many, -list, -list-swipe, -list-undo,
 * -list-open), in demo mode: the demo's belfry lists `demoCohostInvites`.
 */
class CohostInvitesTest : DemoShots() {
    private val swap get() = world.eventByLink(Demo.SWAP_D)!!
    private val repair get() = world.eventByLink(Demo.REPAIR_D)!!
    private val plan get() = world.eventByLink(Demo.PLAN_D)!!
    private fun none(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    private fun invite(vararg ds: String) {
        ds.forEachIndexed { i, d -> session.events.demoCohostInvites[d] = CohostInvite("ci_$i", "Sam Rivera", session.now() - 3600) }
        runBlocking { session.events.refreshCohostInvites() }
    }

    private fun calendar() {
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.panes.PanesScreen(sh.belfry.app.ui.shell.ShellState().also { it.place = sh.belfry.app.ui.shell.ShellState.Place.CALENDAR }, sh.belfry.app.ui.panes.PlaceChoices(null)) } } }
        compose.waitForIdle()
    }

    private fun openInvited() {
        compose.onNodeWithTag("calendar-tab-1").performClick()
        compose.waitUntil(10_000) { !none("invited-list") }
    }

    @Test fun invitedShowsTheNumberUntilOpened() {
        invite(swap.d, repair.d)
        calendar()
        // no line on top of Calendar any more: the number is on Invited
        compose.waitUntil(10_000) { !none("calendar-invited-new") }
        assertTrue(none("cohost-row-${swap.d}"))
        openInvited()
        compose.waitUntil(10_000) { none("calendar-invited-new") }
        assertTrue(session.events.invitedSeen.value.contains("c:ci_0"))
    }

    @Test fun toCohostComesFirstAndARowOpensTheEvent() {
        invite(swap.d, repair.d, plan.d)
        calendar()
        openInvited()
        compose.onNodeWithText("To co-host · 3", useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("cohost-row-${swap.d}"), useUnmergedTree = true).performClick()
        assertEquals(Routes.event(swap.link), nav.went.last())
    }

    @Test fun ignoredHereLeavesInvited() {
        invite(swap.d, repair.d)
        calendar()
        openInvited()
        compose.waitUntil(10_000) { !none("cohost-row-${swap.d}") }
        CohostIgnored.add(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "ci_0")
        compose.waitUntil(10_000) { none("cohost-row-${swap.d}") }
        assertTrue(!none("cohost-row-${repair.d}"))
        // nothing was answered: still the belfry's
        assertTrue(session.events.cohostInvites.value.any { it.d == swap.d })
    }

    @Test fun aSwipeRightAcceptsWithUndo() {
        invite(swap.d, repair.d, plan.d)
        calendar()
        openInvited()
        compose.waitUntil(10_000) { !none("cohost-row-${swap.d}") }
        compose.onNode(hasTestTag("cohost-row-${swap.d}"), useUnmergedTree = true).performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitUntil(5_000) { session.events.cohostHeld.value.any { it.d == swap.d } }
        // at once: the row is gone, the section reads one less, the Undo bar says what was chosen; nothing was sent
        compose.waitUntil(5_000) { none("cohost-row-${swap.d}") }
        compose.onNodeWithText("To co-host · 2", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("cohost-undo-bar").assertExists()
        compose.onNodeWithText("Co-host of ${swap.title}", useUnmergedTree = true).assertExists()
        assertTrue(session.me !in world.group(swap.groupId)!!.admins)
        // Undo: back, nothing sent
        compose.onNodeWithTag("cohost-undo", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.events.cohostHeld.value.isEmpty() && !none("cohost-row-${swap.d}") }
        assertTrue(session.events.answeredCohost.value[swap.d] == null)
        // again, and leaving the app sends it: I'm a co-host
        compose.onNode(hasTestTag("cohost-row-${swap.d}"), useUnmergedTree = true).performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitUntil(5_000) { session.events.cohostHeld.value.any { it.d == swap.d } }
        session.events.flushCohostHeld()
        compose.waitUntil(10_000) { session.events.answeredCohost.value[swap.d] == "accepted" }
        compose.waitUntil(10_000) { session.me in world.group(swap.groupId)!!.admins }
        assertTrue(session.events.cohostInvites.value.none { it.d == swap.d })
    }
}
