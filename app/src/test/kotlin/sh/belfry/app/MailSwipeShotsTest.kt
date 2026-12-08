package sh.belfry.app

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.core.engine.Demo

/** Pictures of the iPhone's swipes on e-mail thread rows (Xavier 2026-12-08), the finger still down. By hand only. */
class MailSwipeShotsTest : DemoShots() {
    private val hello = Demo.HELLO
    private val order = "Your order is on its way"

    @Test fun me() = demoShot("mail-swipe-me", act = { hold(110f) }) { EmailsScreen(hello) }
    @Test fun someoneElse() = demoShot("mail-swipe-else", act = { hold(220f) }) { EmailsScreen(hello) }
    @Test fun close() = demoShot("mail-swipe-close", act = { hold(-110f) }) { EmailsScreen(hello) }
    @Test fun delete() = demoShot("mail-swipe-delete", act = { hold(-220f) }) { EmailsScreen(hello) }
    @Test fun notYet() = demoShot("mail-swipe-not-yet", act = { hold(-50f) }) { EmailsScreen(hello) }

    @Test fun menu() = demoScreenShot("mail-swipe-menu", act = {
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText(order)), useUnmergedTree = true).performTouchInput { longClick() }
    }) { EmailsScreen(hello) }

    // CH-98: closed from Open, it stays at its place with "Closed"; the tab says Open 3
    @Test fun closedInPlace() = demoShot("mail-swipe-closed", act = {
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText(order)), useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithTag("emails-swipe-close").performClick()
        compose.waitForIdle()
    }) { EmailsScreen(hello) }

    @Test fun feed() = demoShot("mail-swipe-feed", act = {
        compose.onAllNodes(hasTestTag("mail-swipe"), useUnmergedTree = true).onLast().performTouchInput {
            down(centerRight.copy(x = right - 20f))
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-130f * density / 10f, 0f)) }
        }
        compose.waitForIdle()
    }) { ChannelScreen(hello, onMenu = {}) }

    /** DP > 0 toward the end, < 0 toward the start; the finger stays down. */
    private fun hold(dp: Float) {
        compose.onNode(hasTestTag("emails-swipe") and hasAnyDescendant(hasText(order)), useUnmergedTree = true).performTouchInput {
            val start = if (dp > 0) centerLeft.copy(x = left + 20f) else centerRight.copy(x = right - 20f)
            down(start)
            val step = (dp + if (dp > 0) 12f else -12f) * density / 10f
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(step, 0f)) }
        }
        compose.waitForIdle()
    }
}
