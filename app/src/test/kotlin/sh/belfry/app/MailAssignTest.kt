package sh.belfry.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.MailThreadScreen
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.app.ui.kit.AssignPull
import sh.belfry.app.ui.kit.assignPull
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.World

/** CH-92: e-mails assigned like to-dos (canvas one-shape/mail-assign-*), in demo mode. */
class MailAssignTest : DemoShots() {
    private val hello = Demo.HELLO
    private val nobodys = "Your order is on its way"
    private val mayas = "Park cleaning on Saturday"

    private fun thread(subject: String, w: World = world): InboxThread = w.mailThreads(hello).list.first { it.subject == subject }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    /** The thread, read anew from each world (the screen gets a snapshot). */
    @Composable
    private fun LiveThread(subject: String) = MailThreadScreen(hello, thread(subject, LocalWorld.current))

    private fun row(subject: String): SemanticsNodeInteraction =
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText(subject)), useUnmergedTree = true)

    /** The name in "Who has it". */
    private fun whoName(): String =
        compose.onNodeWithTag("mail-who-name", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }

    private fun waitFor(what: () -> Boolean) = compose.waitUntil(10_000) { what() }

    @Test fun thePullThresholds() {
        assertEquals(AssignPull.NONE, assignPull(10f, 72f, 168f))
        assertEquals(AssignPull.ME, assignPull(72f, 72f, 168f))
        assertEquals(AssignPull.ME, assignPull(150f, 72f, 168f))
        assertEquals(AssignPull.ELSE, assignPull(200f, 72f, 168f))
    }

    @Test fun noClaimButtonAnywhere() {
        show { EmailsScreen(hello) }
        assertTrue(compose.onAllNodesWithText("Claim").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("emails-claim").fetchSemanticsNodes().isEmpty())
        // who has it on each row
        assertTrue(compose.onAllNodesWithText("Nobody has it yet").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("Maya Okafor has it").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun threadNobodyAssignToMe() {
        started()
        show { LiveThread(nobodys) }
        compose.onNodeWithTag("mail-who").assertExists()
        assertEquals("Nobody has it yet", whoName())
        compose.onNodeWithText("Take it, or ask someone").assertExists()
        assertTrue(compose.onAllNodesWithText("Claim").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Assign to me").performClick()
        waitFor { thread(nobodys).state.assignee == session.me }
        compose.waitForIdle()
        assertEquals("You have it", whoName())
        // mine: only Reassign…, no Take it over
        assertTrue(compose.onAllNodesWithText("Take it over").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Reassign…").assertExists()
    }

    @Test fun threadTakenTakeOverAndUnassign() {
        started()
        show { LiveThread(mayas) }
        assertEquals("Maya Okafor", whoName())
        compose.onNodeWithText("Take it over").assertExists()
        compose.onNodeWithText("Reassign…").assertExists()
        compose.onNodeWithText("Take it over").performClick()
        waitFor { thread(mayas).state.assignee == session.me }
        // Unassign is in ⋯
        compose.onNodeWithTag("mail-more-menu").performClick()
        compose.onNodeWithTag("mail-unassign").performClick()
        waitFor { thread(mayas).state.assignee == null }
    }

    @Test fun pickerMeFirstSearchAndAssign() {
        started()
        show { LiveThread(nobodys) }
        compose.onNodeWithText("Assign to…").performClick()
        compose.onNodeWithTag("mail-picker").assertExists()
        // Me first
        val me = compose.onAllNodesWithTag("mail-picker-" + session.me.take(8)).fetchSemanticsNodes()
        assertEquals(1, me.size)
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("mail-picker-search"))).performTextInput("lena")
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag("mail-picker-" + session.me.take(8)).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("mail-picker-" + Demo.lena.pubkey.take(8)).performScrollTo().performClick()
        waitFor { thread(nobodys).state.assignee == Demo.lena.pubkey }
        waitFor { compose.onAllNodesWithTag("mail-picker").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun longPressAssignsToMe() {
        started()
        show { EmailsScreen(hello) }
        row(nobodys).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-me").performClick()
        waitFor { thread(nobodys).state.assignee == session.me }
    }

    @Test fun swipeALittleIsMe() {
        started()
        show { EmailsScreen(hello) }
        row(nobodys).performTouchInput { swipeRight(startX = left + 20f, endX = left + 20f + 110.dp2px(this.density)) }
        waitFor { thread(nobodys).state.assignee == session.me }
    }

    @Test fun swipeFurtherOpensThePeople() {
        started()
        show { EmailsScreen(hello) }
        row(nobodys).performTouchInput { swipeRight(startX = left + 20f, endX = left + 20f + 260.dp2px(this.density)) } // past the second stage (190 dp, the iPhone's) with the touch slop taken off
        waitFor { compose.onAllNodesWithTag("mail-picker").fetchSemanticsNodes().isNotEmpty() }
        assertNull(thread(nobodys).state.assignee)
    }

    private fun Int.dp2px(density: Float): Float = this * density
}
