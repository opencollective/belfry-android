package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.app.ui.chat.UnverifiedScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** CH-99: every e-mail row shows its sender (a face, never an envelope); an unverified sender the grey generic avatar. */
class SenderFacesTest : DemoShots() {
    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    @Test fun everyRowHasItsSender() {
        show { EmailsScreen(Demo.HELLO) }
        val rows = compose.onAllNodesWithTag("emails-row", useUnmergedTree = true).fetchSemanticsNodes().size
        val faces = compose.onAllNodesWithTag("mail-face", useUnmergedTree = true).fetchSemanticsNodes().size +
            compose.onAllNodesWithTag("sender-face-member", useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue(rows > 0)
        assertEquals(rows, faces)
        assertTrue(compose.onAllNodesWithTag("mail-face-envelope", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun unverifiedIsGrey() {
        show { UnverifiedScreen(Demo.HELLO) }
        val rows = compose.onAllNodesWithTag("unverified-row", useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue(rows > 0)
        assertEquals(rows, compose.onAllNodesWithTag("sender-face-unverified", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
