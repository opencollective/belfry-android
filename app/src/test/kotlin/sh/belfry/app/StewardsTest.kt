package sh.belfry.app

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import org.junit.Assert.assertTrue

/**
 * Who runs a closed group (docs/checkin.md, MOD-9…11; Home canvas groups/steward-outside, -outside-hold, -outside-delete): in the
 * demo I am a belfry steward, not in the closed Tool library (Tomás made it). As on a real belfry, the relay's 39001 lists me too.
 */
class StewardsTest : DemoShots() {
    private fun none(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    private fun pullDown() {
        val chat = ChatState(Demo.TOOLS).apply { lineOpen = true }
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.TOOLS, onMenu = {}, chat = chat) } } }
        compose.waitForIdle()
    }

    @Test
    fun outsideThePullDownHasOnlyTheSafetyRows() {
        listInRelayAdmins(Demo.TOOLS, session.me)
        pullDown()
        assertTrue(none("pd-settings"))
        compose.waitUntil(10_000) { !none("steward-section") }
        compose.onNodeWithText("As a steward of ${session.community.name}").assertExists()
        compose.onNodeWithTag("steward-remove").assertExists()
        compose.onNodeWithTag("steward-archive").assertExists()
        // people wrote in it: Delete is greyed, with why
        compose.onNodeWithTag("steward-delete").assertIsNotEnabled()
        val tomas = world.displayName(world.group(Demo.TOOLS)!!.creator!!)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(tomas, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("steward-foot").assertExists()
        assertTrue("Tomás is still there: nobody to appoint", none("steward-none"))
        // a belfry steward outside applies like anyone (Xavier 2026-12-09): the Ask to join bar, no composer, no preview bar
        assertTrue("the join bar", !none("join-bar"))
        assertTrue("no composer", none("composer-field"))
    }

    @Test
    fun aStewardOfItHasSettingsAndNoSection() {
        listInRelayAdmins(Demo.TOOLS, session.me)
        makeMeStewardOf(Demo.TOOLS)
        pullDown()
        compose.onNodeWithTag("pd-settings").assertExists()
        assertTrue(none("steward-section"))
    }

    @Test
    fun holdingAMessageGivesMessageCopyAndDeleteThatAsksFirst() {
        started()
        listInRelayAdmins(Demo.TOOLS, session.me)
        val m = world.messages(Demo.TOOLS).first { it.text.startsWith("Borrowing the drill") }
        val chat = ChatState(Demo.TOOLS).apply { menu(m) }
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.TOOLS, chat = chat) } } }
        compose.waitForIdle()
        assertTrue(none("menu-reply"))
        assertTrue(none("menu-pin"))
        compose.onNodeWithText("Message ${world.displayName(m.pubkey)}").assertExists()
        compose.onNodeWithText("Copy link").assertExists()
        compose.onNodeWithTag("menu-delete-others").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Delete ${world.displayName(m.pubkey)}'s message for everyone?").assertExists()
        compose.onNodeWithTag("delete-others-confirm").performClick()
        compose.waitUntil(10_000) { session.deletingMessage(m.id) || m.id in world.deleted }
    }
}
