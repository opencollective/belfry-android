package sh.belfry.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.WhoReactedSheet
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.WhoReacted

/**
 * MSG-23 (Channels canvas v30: channels/react-chip, react-sheet, react-sheet-dark, react-dm-single):
 * a tap on a chip adds or takes back mine; holding it opens who reacted, on that emoji's tab.
 */
class WhoReactedTest : DemoShots() {
    private fun inSheet(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("who-reacted")))

    private val welcome get() = world.messages(Demo.GENERAL).first { it.text.startsWith("Welcome to") }

    /** channels/react-sheet: several emojis = tabs with counts, opened on the one held; me as "You". */
    @Test fun sheetWithTabs() {
        val sets = world.reactionsOf(Demo.GENERAL, welcome.id).map { WhoReacted.of(it) }
        demoScreenShot("react-sheet") { WhoReactedSheet(sets, "🎉", onDismiss = {}) }
        inSheet("Reactions").assertExists()
        assertEquals(sets.size, compose.onAllNodesWithTag("who-tab").fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("🎉, 3").assertIsSelected()
        compose.onNodeWithContentDescription("❤️, 1").assertIsNotSelected()
        assertEquals(3, compose.onAllNodesWithTag("who-row").fetchSemanticsNodes().size)
        inSheet("You").assertExists()
        // another tab shows its own people
        compose.onNodeWithContentDescription("❤️, 1").performClick()
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithTag("who-row").fetchSemanticsNodes().size)
    }

    /** Holding a chip in a channel opens the sheet at once (no menu); the hold has a label for TalkBack. */
    @Test fun holdingAChannelChip() {
        val m = myMessage("Who reacted, a test")
        runBlocking { session.toggleReaction(Demo.GENERAL, m.id, m.pubkey, "🌻", m.ev.kind) }
        settle()
        demoScreenShot("react-hold-channel", act = {
            val mine = hasTestTag("reaction-chip") and hasText("🌻")
            compose.waitUntil(5_000) { compose.onAllNodes(mine).fetchSemanticsNodes().isNotEmpty() }
            val chip = compose.onNode(mine)
            assertEquals("See who reacted", chip.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick)?.label)
            chip.performTouchInput { longClick() }
            compose.waitForIdle()
        }) { ChannelScreen(Demo.GENERAL, onMenu = {}) }
        compose.onNodeWithTag("who-reacted").assertExists()
        compose.onNodeWithTag("who-single").assertExists()
        inSheet("🌻 · 1").assertExists()
        inSheet("You").assertExists()
        inSheet("Just now").assertExists()
        compose.onNodeWithContentDescription("More emojis").assertDoesNotExist() // not the message menu
        // the hold reacted nothing
        assertEquals(1, world.reactionsOf(Demo.GENERAL, m.id).single().who.size)
    }

    /** channels/react-dm-single: in a private message, one emoji: no tabs, just "👍 · 1" and the rows. */
    @Test fun holdingADmChip() {
        val conv = "n:" + Demo.maya.pubkey
        demoScreenShot("react-dm-single", act = {
            compose.onNodeWithContentDescription("👍 1, from you").performTouchInput { longClick() }
            compose.waitForIdle()
        }) { ConversationScreen(conv) }
        compose.onNodeWithTag("who-single").assertExists()
        inSheet("👍 · 1").assertExists()
        inSheet("You").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("who-tab").fetchSemanticsNodes().size)
        // still mine: holding did not take it back
        compose.onAllNodesWithTag("dm-chip").onFirst().assertExists()
        compose.onNodeWithContentDescription("👍 1, from you").assertExists()
    }
}
