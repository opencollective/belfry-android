package sh.belfry.app

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Test
import sh.belfry.app.ui.cards.MailAssignSheet
import sh.belfry.app.ui.cards.MailThreadScreen
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.InboxThread

/** Pictures of CH-92 (canvas one-shape/mail-assign-list, -thread, -thread-taken, -picker, -swipe-me, -swipe-else). By hand only. */
class MailAssignShotsTest : DemoShots() {
    private val hello = Demo.HELLO
    private fun thread(subject: String): InboxThread = world.mailThreads(hello).list.first { it.subject == subject }

    @Test fun list() = demoShot("mail-assign-list") { EmailsScreen(hello) }

    @Test fun threadNobody() = demoShot("mail-assign-thread") { MailThreadScreen(hello, thread("Your order is on its way")) }

    @Test fun threadTaken() = demoShot("mail-assign-thread-taken") { MailThreadScreen(hello, thread("Park cleaning on Saturday")) }

    @Test fun threadTakenMenu() = demoScreenShot("mail-assign-thread-unassign", act = {
        compose.onNode(hasTestTag("mail-more-menu")).performClick()
    }) { MailThreadScreen(hello, thread("Park cleaning on Saturday")) }

    @Test fun picker() = demoScreenShot("mail-assign-picker") {
        EmailsScreen(hello)
        MailAssignSheet(hello, thread("Your order is on its way")) {}
    }

    /** The finger still down: a little (Me), then further (Someone else…). */
    @Test fun swipeMe() = demoShot("mail-assign-swipe-me", act = { hold(100f) }) { EmailsScreen(hello) }

    @Test fun swipeElse() = demoShot("mail-assign-swipe-else", act = { hold(200f) }) { EmailsScreen(hello) }

    @Test fun longPressMenu() = demoScreenShot("mail-assign-longpress", act = {
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText("Your order is on its way")), useUnmergedTree = true)
            .performTouchInput { longClick() }
        compose.onNodeWithText("Assign to me").assertExists()
    }) { EmailsScreen(hello) }

    private fun hold(dp: Float) {
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText("Your order is on its way")), useUnmergedTree = true).performTouchInput {
            down(centerLeft.copy(x = left + 20f))
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset((dp + 12f) * density / 10f, 0f)) }
        }
        compose.waitForIdle()
    }
}
