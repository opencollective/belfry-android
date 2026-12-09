package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CohostInvite
import sh.belfry.core.model.eventByLink
import org.junit.Assert.assertTrue

/** The invitee's side of an invitation to co-host (Events canvas events/cohost-banner, -accepted), in demo mode. */
class CohostBannerTest : DemoShots() {
    private val swap get() = world.eventByLink(Demo.SWAP_D)!!
    private fun none(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    private fun show(id: String) {
        session.events.demoCohostInvites[swap.d] = CohostInvite(id, "Sam Rivera", session.now() - 60)
        compose.setContent { BelfryTheme { InDemo { EventScreen(swap.coord) } } }
        compose.waitUntil(10_000) { !none("cohost-banner") }
    }

    @Test fun acceptMakesMeACoHost() {
        show("ci_a")
        compose.onNodeWithText("Sam Rivera invited you to co-host this event").assertExists()
        compose.onNodeWithTag("cohost-accept").performClick()
        compose.waitUntil(10_000) { !none("cohost-accepted") }
        compose.onNodeWithText("You're a co-host").assertExists()
        assertTrue(none("cohost-banner"))
        compose.waitUntil(10_000) { session.me in world.group(swap.groupId)!!.admins }
    }

    @Test fun declineTakesItAway() {
        show("ci_d")
        compose.onNodeWithTag("cohost-decline").performClick()
        compose.waitUntil(10_000) { none("cohost-banner") }
        assertTrue(none("cohost-accepted"))
        assertTrue(session.me !in world.group(swap.groupId)!!.admins)
    }

    @Test fun ignoreHidesItOnThisDeviceOnly() {
        show("ci_i")
        compose.onNodeWithTag("cohost-ignore").performClick()
        compose.waitUntil(10_000) { none("cohost-banner") }
        // nothing was answered: the invitation is still the belfry's
        assertTrue(session.events.cohostInvite(swap) != null)
        assertTrue(session.events.answeredCohost.value[swap.d] == null)
    }
}
