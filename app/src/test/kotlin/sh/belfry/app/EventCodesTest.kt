package sh.belfry.app

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.OrderContent
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventCodes
import sh.belfry.core.model.Prices
import sh.belfry.core.model.Ticket

/** "Your order" with a discount code (EV-73; boards events/code-checkout, -checking, -applied, -refusals), in the demo. */
class EventCodesTest : DemoShots() {
    companion object {
        val STAY = Ticket(
            "2026-mill:stay", "stay", "Stay", cost = Prices.of(listOf(listOf("price", "40", "EUR"), listOf("vat", "21", "included")), 0),
            apiLeft = 12, checkoutUrl = "https://belfry.example/tickets?event=mill&ticket=stay",
        )
    }

    private fun event(): CalEvent = session.world.value.calendar.first()

    private fun open(codes: Boolean = true) {
        val e = event()
        compose.setContent { BelfryTheme { InDemo { OrderContent(e, STAY, 12, codes) } } }
    }

    private fun type(code: String) =
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("order-code"))).performTextReplacement(code)

    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aCodeThatWorksShowsThePriceBeforeAndAfter() {
        open()
        compose.onNodeWithTag("order-more").performClick()
        assertTrue("two Stays", shows("Stay × 2"))
        compose.onNodeWithTag("order-apply").assertIsNotEnabled()
        type("neighbour10")
        compose.onNodeWithTag("order-apply").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("order-applied").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("what it does", shows("10% off each ticket"))
        assertTrue("the discount row", shows("NEIGHBOUR10 · 10% off"))
        assertTrue("taken off", shows("−€8.00"))
        assertTrue("Pay the new total", shows(EventCodes.pay("€72.00")))
        // ✕ takes it away: the full price again
        compose.onNodeWithTag("order-code-remove").performClick()
        assertTrue(shows(EventCodes.pay("€80.00")))
        compose.onNodeWithTag("order-discount").assertDoesNotExist()
    }

    @Test
    fun aRefusalSaysWhyAndTheTotalStays() {
        open()
        type("EARLYMILL")
        compose.onNodeWithTag("order-apply").performClick()
        compose.waitUntil(5_000) { shows(EventCodes.PAUSED) }
        assertTrue(shows(EventCodes.pay("€40.00")))
        type("NEIGHBOR10")
        compose.onNodeWithTag("order-apply").performClick()
        compose.waitUntil(5_000) { shows(EventCodes.UNKNOWN) }
    }

    @Test
    fun anOrderForATicketThatCannotBeBoughtSaysSo() {
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.OrderScreen(event().coord, "no-such-ticket") } } }
        assertTrue(shows(sh.belfry.core.engine.RemoteEvent.MISSING))
    }

    @Test
    fun theOrderIsAPushedScreen() {
        val e = event()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.OrderPage(e, STAY, 12, true) } } }
        compose.onNodeWithTag("order-screen").assertExists()
        assertTrue(shows(EventCodes.TITLE))
        assertTrue(sh.belfry.app.ui.nav.Routes.order(e.coord, STAY.d).startsWith("order/"))
    }

    @Test
    fun noCodeFieldWhenTheEventHasNone() {
        open(codes = false)
        compose.onNodeWithTag("order-code").assertDoesNotExist()
        assertTrue(shows(EventCodes.pay("€40.00")))
    }
}
