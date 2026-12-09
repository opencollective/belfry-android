package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.core.engine.Demo

/** Pictures of the two-part stewards boards (Home canvas groups/steward-outside, -outside-hold, -outside-delete), by hand. */
class StewardsShotsTest : DemoShots() {
    private fun waitTag(tag: String) = compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun outside() {
        listInRelayAdmins(Demo.TOOLS, session.me)
        val chat = ChatState(Demo.TOOLS).apply { lineOpen = true }
        demoShot("steward-outside", act = { waitTag("steward-foot") }) { ChannelScreen(Demo.TOOLS, onMenu = {}, chat = chat) }
    }

    @Test fun outsideHold() {
        listInRelayAdmins(Demo.TOOLS, session.me)
        val m = world.messages(Demo.TOOLS).first { it.text.startsWith("Borrowing the drill") }
        val chat = ChatState(Demo.TOOLS).apply { menu(m) }
        demoScreenShot("steward-outside-hold", act = { waitTag("menu-delete-others") }) { ChannelScreen(Demo.TOOLS, chat = chat) }
    }

    @Test fun outsideDelete() {
        listInRelayAdmins(Demo.TOOLS, session.me)
        val m = world.messages(Demo.TOOLS).first { it.text.startsWith("Borrowing the drill") }
        val chat = ChatState(Demo.TOOLS).apply { menu(m) }
        demoScreenShot("steward-outside-delete", act = {
            waitTag("menu-delete-others")
            compose.onNodeWithTag("menu-delete-others").performClick()
            waitTag("delete-others-confirm")
        }) { ChannelScreen(Demo.TOOLS, chat = chat) }
    }
}
