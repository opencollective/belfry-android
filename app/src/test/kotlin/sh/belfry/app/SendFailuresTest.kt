package sh.belfry.app

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.SEND_APP
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.outbox.OutboxStatus

/**
 * UI-66 / MSG-80 on the demo: a message that did not go shows the red ! after its time (no words under it); the mark
 * opens the send details, where Try again and Discard live.
 */
class SendFailuresTest : DemoShots() {
    private val mark = hasContentDescription("Not sent. Show details") and hasTestTag("send-mark-" + SendFailuresFixture.ID)

    private fun show() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GENERAL, onMenu = {}) } } }
        compose.waitForIdle()
    }

    private fun waitFor(m: SemanticsMatcher) =
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForTag(tag: String) = waitFor(hasTestTag(tag))

    private fun waitForText(text: String) =
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun openDetails() {
        waitFor(mark)
        compose.onNode(mark, useUnmergedTree = true).performClick()
        waitForTag("send-details")
    }

    @Test fun theMarkOpensTheDetailsWithTheReasonUnderItsStep() {
        SendFailuresFixture.notSent(session)
        show()
        // no verbal line any more
        assertTrue(compose.onAllNodesWithText("Why?").fetchSemanticsNodes().isEmpty())
        openDetails()
        waitForText("Refused by the belfry")
        // fixed words by the relay's prefix; its own text only in Copy details (the lead, 2026-12-10)
        waitForText("Too many at once, try again later")
        assertTrue("never the relay's text on screen", compose.onAllNodesWithText("slow down", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("send-details-try", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("send-details-discard", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("send-details-copy", useUnmergedTree = true).assertExists()
        // Messages v45: the belfry's status page after Connection
        compose.onNodeWithTag("send-details-status", useUnmergedTree = true).assertExists()
        val why = session.sendWhy(SendFailuresFixture.ID, SEND_APP)!!
        assertFalse(why.details.contains(SendFailuresFixture.TEXT))
        assertTrue(why.details.contains("rate-limited: slow down"))
    }

    @Test fun tryAgainPutsItBackInTheQueueAsItWas() {
        SendFailuresFixture.notSent(session)
        val before = session.store.outbox().single { it.localId == SendFailuresFixture.ID }
        show()
        openDetails()
        compose.onNodeWithTag("send-details-try", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.store.outbox().single { it.localId == SendFailuresFixture.ID }.status == OutboxStatus.QUEUED }
        val after = session.store.outbox().single { it.localId == SendFailuresFixture.ID }
        assertEquals(before.copy(status = OutboxStatus.QUEUED, error = null), after)
        assertEquals(1, session.triesByYou(SendFailuresFixture.ID))
    }

    @Test fun discardTakesItAway() {
        SendFailuresFixture.notSent(session)
        show()
        openDetails()
        compose.onNodeWithTag("send-details-discard", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.store.outbox().none { it.localId == SendFailuresFixture.ID } }
    }
}
