package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Test
import sh.belfry.app.EventCodesTest.Companion.STAY
import sh.belfry.app.ui.cards.OrderSheet
import sh.belfry.core.model.EventCodes

/** Pictures of "Your order" (EV-73; boards events/code-checkout, -applied, -refusals). By hand: shots='*EventCodesShots*'. */
class EventCodesShotsTest : DemoShots() {
    private fun sheet(name: String, act: (() -> Unit)? = null) {
        val e = session.world.value.calendar.first()
        demoScreenShot(name, act) { OrderSheet(e, STAY, 12, codes = true, onDismiss = {}) }
    }

    private fun apply(code: String, until: () -> Boolean) {
        compose.onNodeWithTag("order-more").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("order-code"))).performTextReplacement(code)
        compose.onNodeWithTag("order-apply").performClick()
        compose.waitUntil(5_000, until)
    }

    @Test fun checkout() = sheet("code-checkout")

    @Test fun applied() = sheet("code-applied") {
        apply("NEIGHBOUR10") { compose.onAllNodesWithTag("order-applied").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun refused() = sheet("code-refused") {
        apply("AUTUMN5") { compose.onAllNodesWithText(EventCodes.ENDED).fetchSemanticsNodes().isNotEmpty() }
    }
}
