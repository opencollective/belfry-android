package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions

/** CH-100 (channels/header-public, -members): a public channel's line starts with the globe and its short address. */
class PublicHeaderTest : DemoShots() {
    private val hello = Demo.HELLO

    private fun show() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(hello, onMenu = {}) } } }
        compose.waitForIdle()
    }

    @Test fun membersOnlyHasNoGlobe() {
        show()
        assertTrue(compose.onAllNodesWithTag("row-item-public", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun publicStartsWithTheAddress() {
        show()
        runBlocking { session.send(Actions.setWebPage(hello, true, "hello", "public")) }
        compose.waitUntil(10_000) { world.isPublicChannel(world.group(hello)) }
        compose.waitForIdle()
        compose.onNode(hasTestTag("row-item-public") and androidx.compose.ui.test.hasAnyDescendant(hasText("${Demo.DOMAIN}/hello")), useUnmergedTree = true).assertExists()
        // the row is never wider than the header: the address is cut, the counts drop, nothing is drawn past the edge
        val row = compose.onAllNodesWithTag("icon-row", useUnmergedTree = true).fetchSemanticsNodes().first()
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(row.boundsInRoot.right <= screen.right + 1f)
    }
}
