package sh.belfry.app

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.app.ui.chat.MailTab
import sh.belfry.app.ui.chat.mailTab
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CardStatus
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.deletingMail

/** An e-mail thread's row swipes like the iPhone's (Xavier 2026-12-08), in demo mode (#hello: I'm one of its stewards). */
class MailSwipeTest : DemoShots() {
    private val hello = Demo.HELLO
    private val order = "Your order is on its way"

    private fun Int.dp2px(density: Float): Float = this * density
    private fun thread(subject: String): InboxThread? = world.mailThreads(hello).list.firstOrNull { it.subject == subject }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    private fun row(tag: String, subject: String): SemanticsNodeInteraction =
        compose.onNode(hasTestTag(tag) and hasAnyDescendant(hasText(subject)), useUnmergedTree = true)

    @Test fun aLittleTowardTheStartCloses() {
        show { EmailsScreen(hello) }
        row("emails-swipe", order).performTouchInput { swipeLeft(startX = right - 10f, endX = right - 10f - 120.dp2px(this.density)) }
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.CLOSED }
    }

    @Test fun furtherTowardTheStartDeletesWithoutAQuestion() {
        val t = thread(order)!!
        show { EmailsScreen(hello) }
        row("emails-swipe", order).performTouchInput { swipeLeft(startX = right - 10f, endX = left + 10f) }
        // waiting in the outbox (the lists leave it out), or already done by the demo's belfry (its 9005)
        compose.waitUntil(10_000) { world.deletingMail(t.id) || thread(order) == null }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(order, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        assertTrue(compose.onAllNodesWithText("Delete this thread?").fetchSemanticsNodes().isEmpty())
    }

    @Test fun towardTheEndIsMe() {
        show { EmailsScreen(hello) }
        row("emails-swipe", order).performTouchInput { swipeRight(startX = left + 10f, endX = left + 10f + 120.dp2px(this.density)) }
        compose.waitUntil(10_000) { thread(order)?.state?.assignee == session.me }
    }

    @Test fun theLongPressMenuHasEveryAction() {
        show { EmailsScreen(hello) }
        row("emails-swipe", order).performTouchInput { longClick() }
        for (tag in listOf("emails-swipe-me", "emails-swipe-else", "emails-swipe-close", "emails-swipe-delete")) compose.onNodeWithTag(tag).assertExists()
        compose.onNodeWithTag("emails-swipe-close").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.CLOSED }
    }

    @Test fun aClosedThreadReopensAndCantBeAssigned() {
        show { EmailsScreen(hello) }
        row("emails-swipe", order).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-close").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.CLOSED }
        // the Closed tab
        compose.onNode(hasText("Closed") and hasAnyAncestor(hasTestTag("emails-tabs"))).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(order, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        row("emails-swipe", order).performTouchInput { longClick() }
        assertTrue(compose.onAllNodesWithText("Assign to me").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("emails-swipe-reopen").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.OPEN }
    }

    // CH-98 / one-shape/mail-swipe-closed: the list does not move while I stay on the tab
    @Test fun closedInOpenStaysInPlaceUntilTheTabIsLeft() {
        show { EmailsScreen(hello) }
        val openBefore = world.mailTab(hello, MailTab.OPEN).size
        compose.onNode(hasText("Open $openBefore") and hasAnyAncestor(hasTestTag("emails-tabs"))).assertExists()
        row("emails-swipe", order).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-close").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.CLOSED }
        compose.waitForIdle()
        // still here, with its new state; the count already dropped
        row("emails-swipe", order).assertExists()
        compose.onNode(hasTestTag("emails-state") and hasText("Closed"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Open ${openBefore - 1}") and hasAnyAncestor(hasTestTag("emails-tabs"))).assertExists()
        // Reopen before leaving: Open again, no chip
        row("emails-swipe", order).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-reopen").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.OPEN }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasTestTag("emails-state"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        // closed again, then the tab left and opened again: gone from Open
        row("emails-swipe", order).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-close").performClick()
        compose.waitUntil(10_000) { thread(order)?.state?.status == CardStatus.CLOSED }
        compose.onNode(hasText("Mine", substring = true) and hasAnyAncestor(hasTestTag("emails-tabs"))).performClick()
        compose.onNode(hasText("Open", substring = true) and hasAnyAncestor(hasTestTag("emails-tabs"))).performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText(order, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun theChannelFeedRowSwipesToo() {
        fun closed() = world.mailThreads(hello).shown.count { it.state.status == CardStatus.CLOSED }
        val before = closed()
        show { ChannelScreen(hello, onMenu = {}) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("mail-swipe"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        // the last thread row drawn (the feed shows the newest at the bottom)
        compose.onAllNodes(hasTestTag("mail-swipe"), useUnmergedTree = true).onLast()
            .performTouchInput { swipeLeft(startX = right - 10f, endX = right - 10f - 120.dp2px(this.density)) }
        compose.waitUntil(10_000) { closed() != before } // closed, or reopened if it was closed
    }
}
