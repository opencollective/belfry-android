package sh.belfry.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.EventCodeScreen
import sh.belfry.app.ui.cards.EventCodesScreen
import sh.belfry.app.ui.cards.NewCodeScreen
import sh.belfry.app.ui.cards.makesCodes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.HostCodes

/** Discount codes, the hosts' side (EV-73; boards events/codes-list, -new, -detail, -paused, -delete), in the demo. */
class EventCodesHostTest : DemoShots() {
    private val swap: CalEvent get() = session.world.value.calendar.first { it.d == Demo.SWAP_D }
    /** The repair café: I made it, so I host it. */
    private val repair: CalEvent get() = session.world.value.calendar.first { it.d == Demo.REPAIR_D }

    private fun host(): CalEvent {
        assertTrue("its host makes codes", session.world.value.makesCodes(repair))
        return repair
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun type(tag: String, text: String) =
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextReplacement(text)

    @Test
    fun aMemberWhoIsNoHostSeesNone() {
        assertFalse("a member of the swap, not its host", session.world.value.makesCodes(swap))
        val e = swap
        compose.setContent { BelfryTheme { InDemo { EventCodesScreen(e.coord) } } }
        assertTrue(shows(HostCodes.HOST_ERRORS.getValue("not_host")))
    }

    @Test
    fun theListIsActiveThenEnded() {
        val e = host()
        compose.setContent { BelfryTheme { InDemo { EventCodesScreen(e.coord) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("code-NEIGHBOUR10").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("Active, paused ones with them", shows("Active · 2"))
        assertTrue("Ended", shows("Ended · 2"))
        assertTrue(shows("10% off · All tickets"))
        assertTrue("its nearest limit", compose.onAllNodesWithText("7 of 30 tickets", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(shows("Used up"))
        assertTrue(shows("Expired"))
    }

    @Test
    fun aCodePausesResumesAndDeletes() {
        val e = host()
        compose.setContent { BelfryTheme { InDemo { EventCodeScreen(e.coord, "NEIGHBOUR10") } } }
        compose.waitUntil(5_000) { session.events.codeDetails.value[e.d + "/NEIGHBOUR10"] != null }
        assertEquals("the demo's four uses", 4, session.events.codeDetails.value.getValue(e.d + "/NEIGHBOUR10").uses.size)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("code-use", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("Lina", compose.onAllNodesWithText("Lina Moreau", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(shows(HostCodes.usesTitle(4)))
        assertTrue("one held", shows(HostCodes.HELD))
        assertTrue(shows(HostCodes.HELD_FOOT))
        compose.onNodeWithTag("code-pause").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("code-resume").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(shows("Paused"))
        compose.onNodeWithTag("code-resume").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("code-pause").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("code-delete").performScrollTo().performClick()
        compose.waitUntil(5_000) { shows(HostCodes.deleteTitle("NEIGHBOUR10")) }
        assertTrue(shows(HostCodes.deleteLine(4)))
        compose.onNodeWithTag("code-delete-confirm").performClick()
        compose.waitUntil(5_000) { session.events.codes.value[e.d]?.none { it.code == "NEIGHBOUR10" } == true }
    }

    @Test
    fun createIsOffUntilThereIsACodeAndAValue() {
        val e = host()
        compose.setContent { BelfryTheme { InDemo { NewCodeScreen(e.coord) } } }
        compose.onNodeWithTag("code-create").performScrollTo().assertIsNotEnabled()
        type("code-field", "mill friends")
        assertTrue("capitals, no spaces", shows("MILLFRIENDS"))
        compose.onNodeWithTag("code-create").performScrollTo().assertIsNotEnabled()
        type("code-value", "15")
        compose.onNodeWithTag("code-create").performScrollTo().assertIsEnabled()
        type("code-field", "abc")
        assertTrue(shows(HostCodes.HOST_ERRORS.getValue("invalid_code")))
        compose.onNodeWithTag("code-create").performScrollTo().assertIsNotEnabled()
        type("code-field", "MILLFRIENDS")
        compose.onNodeWithTag("code-create").performScrollTo().performClick()
        compose.waitUntil(5_000) { session.events.codes.value[e.d]?.firstOrNull()?.code == "MILLFRIENDS" }
        val made = session.events.codes.value.getValue(e.d).first()
        assertEquals("percent", made.kind)
        assertEquals(15L, made.value)
    }

    @Test
    fun aTakenCodeSaysSoUnderTheField() {
        val e = host()
        compose.setContent { BelfryTheme { InDemo { NewCodeScreen(e.coord) } } }
        type("code-field", "TAKENCODE")
        type("code-value", "10")
        compose.onNodeWithTag("code-create").performScrollTo().performClick()
        compose.waitUntil(5_000) { shows(HostCodes.HOST_ERRORS.getValue("code_taken")) }
    }

    @Test
    fun makeOneGivesTheBelfrysShape() {
        val e = host()
        compose.setContent { BelfryTheme { InDemo { NewCodeScreen(e.coord) } } }
        compose.onNodeWithTag("code-make").performClick()
        compose.waitForIdle()
        val text = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("code-field"))).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        assertTrue("XXXX-XXXX-XXXX: $text", Regex("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$").matches(text))
    }
}
