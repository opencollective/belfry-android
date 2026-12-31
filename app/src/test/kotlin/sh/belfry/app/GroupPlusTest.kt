package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.chat.PlusSheetContent
import sh.belfry.app.ui.chat.rememberComposerState
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** What a group's ＋ offers (Xavier, 2026-12-26): a meeting, an event, a to-do; no announcement and no proposal, also not to its admin. */
class GroupPlusTest : DemoShots() {
    private fun plus(id: String) = compose.setContent { BelfryTheme { InDemo { Column { PlusSheetContent(id, admin = true, composer = rememberComposerState(id), onClose = {}, go = {}, onTodo = {}, onRecord = {}) } } } }

    @Test
    fun inAGroup() {
        plus(Demo.POD_CLOSED)
        for (t in listOf("plus-event", "plus-meeting", "plus-todo")) compose.onNodeWithTag(t).assertIsEnabled()
        assertEquals(0, compose.onAllNodesWithTag("plus-proposal").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Announcement").fetchSemanticsNodes().size)
        assertEquals("a group has no #", 0, compose.onAllNodesWithText("Create in #", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun aChannelHasTheAnnouncement() {
        plus(Demo.GENERAL)
        assertEquals("no proposals for now", 0, compose.onAllNodesWithTag("plus-proposal").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("Announcement").fetchSemanticsNodes().size)
    }
}
