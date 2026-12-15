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
import sh.belfry.app.ui.cards.CohostInvitesScreen
import sh.belfry.app.ui.cards.CohostLines
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CohostInvite
import sh.belfry.core.model.eventByLink

/**
 * My pending invitations to co-host where people look (Events canvas v20 events/cohost-cal-two, -cal-many, -list, -list-swipe,
 * -list-undo, -list-open), in demo mode: the demo's belfry lists `demoCohostInvites`.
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

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    @Test fun oneOrTwoAreALineEachThatOpensTheEvent() {
        invite(swap.d, repair.d)
        show { CohostLines() }
        compose.waitUntil(10_000) { !none("cohost-line-${swap.d}") }
        assertTrue(!none("cohost-line-${repair.d}"))
        assertTrue(none("cohost-many"))
        assertTrue(compose.onAllNodesWithText("Sam invited you to co-host", useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        compose.onNodeWithTag("cohost-line-${swap.d}").performClick()
        assertEquals(Routes.event(swap.link), nav.went.last())
    }

    @Test fun threeOrMoreAreOneLineOpeningTheList() {
        invite(swap.d, repair.d, plan.d)
        show { CohostLines() }
        compose.waitUntil(10_000) { !none("cohost-many") }
        compose.onNodeWithText("3 invitations to co-host", useUnmergedTree = true).assertExists()
        assertTrue(none("cohost-line-${swap.d}"))
        compose.onNodeWithTag("cohost-many").performClick()
        assertEquals(Routes.COHOST_INVITES, nav.went.last())
    }

    @Test fun ignoredHereLeavesTheLineAndTheList() {
        invite(swap.d, repair.d)
        show { CohostLines() }
        compose.waitUntil(10_000) { !none("cohost-line-${swap.d}") }
        CohostIgnored.add(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "ci_0")
        compose.waitUntil(10_000) { none("cohost-line-${swap.d}") }
        assertTrue(!none("cohost-line-${repair.d}"))
        // nothing was answered: still the belfry's
        assertTrue(session.events.cohostInvites.value.any { it.d == swap.d })
    }

    @Test fun aSwipeRightAcceptsWithUndo() {
        invite(swap.d, repair.d, plan.d)
        show { CohostInvitesScreen() }
        compose.waitUntil(10_000) { !none("cohost-row-${swap.d}") }
        val row = compose.onNode(hasTestTag("cohost-row-${swap.d}"), useUnmergedTree = true)
        row.performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitUntil(5_000) { session.events.cohostHeld.value.any { it.d == swap.d } }
        // at once: the row is gone, the Undo bar says what was chosen; nothing was sent
        compose.waitUntil(5_000) { none("cohost-row-${swap.d}") }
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

    @Test fun nothingWaitingSaysSo() {
        show { CohostInvitesScreen() }
        compose.waitUntil(10_000) { !none("cohost-none") }
        compose.onNodeWithText("No invitations to co-host").assertExists()
    }
}
