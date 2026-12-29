package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.isPublicChannel

/** A public channel's bar has a small globe, and nothing else says it there; members only: none (MOD-7, CH-100). */
class PublicHeaderTest : DemoShots() {
    private fun globes() = compose.onAllNodesWithTag("row-item-public", useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun aGlobeWhenItIsPublic() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.HELLO, onBack = {}) } } }
        compose.waitForIdle()
        assertEquals(0, globes())
        runBlocking { session.send(Actions.setWebPage(Demo.HELLO, true, "hello", "public")) }
        compose.waitUntil(10_000) { world.isPublicChannel(world.group(Demo.HELLO)) }
        compose.waitUntil(5_000) { globes() == 1 }
        assertEquals("no address", 0, compose.onAllNodesWithText("${Demo.DOMAIN}/hello", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
