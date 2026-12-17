package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Test
import sh.belfry.app.ui.cards.EventCodeScreen
import sh.belfry.app.ui.cards.EventCodesScreen
import sh.belfry.app.ui.cards.NewCodeScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.HostCodes

/** Pictures of the hosts' discount codes (EV-73; boards events/codes-list, -new, -detail, -paused, -delete). By hand: shots='*EventCodesHostShots*'. */
class EventCodesHostShotsTest : DemoShots() {
    private val swap get() = session.world.value.calendar.first { it.d == Demo.SWAP_D }
    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun list() {
        makeMeStewardOf(swap.groupId)
        val e = swap
        demoShot("codes-list", { compose.waitUntil(5_000) { compose.onAllNodesWithTag("code-NEIGHBOUR10").fetchSemanticsNodes().isNotEmpty() } }) { EventCodesScreen(e.coord) }
    }

    @Test fun new() {
        makeMeStewardOf(swap.groupId)
        val e = swap
        demoShot("codes-new", {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("code-field"))).performTextReplacement("MILLFRIENDS")
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("code-value"))).performTextReplacement("15")
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("code-max-tickets"))).performTextReplacement("20")
        }) { NewCodeScreen(e.coord) }
    }

    @Test fun detail() {
        makeMeStewardOf(swap.groupId)
        val e = swap
        demoShot("codes-detail", { compose.waitUntil(5_000) { shows("Lina Moreau") } }) { EventCodeScreen(e.coord, "NEIGHBOUR10") }
    }

    @Test fun paused() {
        makeMeStewardOf(swap.groupId)
        val e = swap
        demoShot("codes-paused", { compose.waitUntil(5_000) { shows(HostCodes.RESUME) } }) { EventCodeScreen(e.coord, "EARLYMILL") }
    }

    @Test fun delete() {
        makeMeStewardOf(swap.groupId)
        val e = swap
        demoScreenShot("codes-delete", {
            compose.waitUntil(5_000) { shows("Lina Moreau") }
            compose.onNodeWithTag("code-delete").performScrollTo().performClick()
            compose.waitUntil(5_000) { shows(HostCodes.deleteTitle("NEIGHBOUR10")) }
        }) { EventCodeScreen(e.coord, "NEIGHBOUR10") }
    }
}
