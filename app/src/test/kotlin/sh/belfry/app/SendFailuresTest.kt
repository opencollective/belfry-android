package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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

/** UI-66 on the demo: "Not sent · Try again · Discard" under a message that did not go, and its Why sheet. */
class SendFailuresTest : DemoShots() {
    private fun show() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GENERAL, onMenu = {}) } } }
        compose.waitForIdle()
    }

    private fun waitForTag(tag: String) =
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForText(text: String) =
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun notSentOpensWhyWithItsWordsAndNoMessageInTheDetails() {
        SendFailuresFixture.notSent(session)
        show()
        waitForTag("send-line-try")
        compose.onNodeWithTag("send-line-try", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("send-line-discard", useUnmergedTree = true).assertExists()
        // Messages v16: Why? as a word, and a red "!" that says it in words too
        compose.onNodeWithTag("send-line-whyword", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Not sent. Show why").assertExists()
        // the demo's waiting message has a line too: ours is the one that says Not sent
        compose.onNode(hasTestTag("send-line-why") and hasText("Not sent"), useUnmergedTree = true).performClick()
        waitForText("The relay refused your message, twice. Nothing went out.")
        waitForText("rate-limited: slow down")
        waitForText("2, each given 30 seconds")
        compose.onNodeWithTag("send-why-copy", useUnmergedTree = true).assertExists()
        val why = session.sendWhy(SendFailuresFixture.ID, SEND_APP)!!
        assertFalse(why.details.contains(SendFailuresFixture.TEXT))
        assertTrue(why.details.contains("rate-limited: slow down"))
    }

    @Test fun tryAgainPutsItBackInTheQueueAsItWas() {
        SendFailuresFixture.notSent(session)
        val before = session.store.outbox().single { it.localId == SendFailuresFixture.ID }
        show()
        waitForTag("send-line-try")
        compose.onNodeWithTag("send-line-try", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.store.outbox().single { it.localId == SendFailuresFixture.ID }.status == OutboxStatus.QUEUED }
        val after = session.store.outbox().single { it.localId == SendFailuresFixture.ID }
        assertEquals(before.copy(status = OutboxStatus.QUEUED, error = null), after)
    }

    @Test fun discardTakesItAway() {
        SendFailuresFixture.notSent(session)
        show()
        waitForTag("send-line-discard")
        compose.onNodeWithTag("send-line-discard", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.store.outbox().none { it.localId == SendFailuresFixture.ID } }
    }
}
