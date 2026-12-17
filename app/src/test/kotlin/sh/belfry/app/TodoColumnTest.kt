package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.app.ui.people.shortName

/** CH-105: the one To-dos component as a channel's To-dos (the profile's "All to-dos" and one person's column wait for Xavier: branch todos-person). */
class TodoColumnTest : DemoShots() {
    private val tomas get() = Demo.tomas.pubkey
    private fun door() = world.tasks(Demo.GARDEN).first { !it.done && it.assignee == tomas }
    private fun shows(text: String) =
        assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())

    @Test fun aChannelsToDosAreTheColumn() {
        val t = door()
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        compose.onNodeWithTag("conv-todos-sheet").assertExists()
        compose.onNodeWithTag("conv-todos-face-" + tomas.take(8)).assertExists()
        // Xavier 2026-12-17: the summary under "To-dos" in the top bar, no ring total
        shows(" open · ")
        shows(" done today")
        assertTrue("no ring total", compose.onAllNodesWithTag("conv-todos-total").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("conv-todo-row-${t.id}").performScrollTo().performClick()
        assertEquals(Routes.todo(Demo.GARDEN, t.id), nav.went.last())
    }

    /** Xavier 2026-12-17 (todo-column/add, -add-typed, -add-person): ＋ top right opens a field under the header that stays open. */
    @Test fun plusOpensAFieldThatStaysOpen() {
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        assertTrue("no add row", compose.onAllNodesWithText("Add a to-do", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue("closed at first", compose.onAllNodesWithTag("todo-add-field").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("todos-new").performClick()
        compose.onNodeWithTag("todo-add-field").assertExists()
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("todo-add-title"))
        compose.onNode(field).performTextInput("Water the beans")
        compose.onNodeWithTag("todo-add-button").performClick()
        compose.waitUntil(10_000) { world.tasks(Demo.GARDEN).any { it.title == "Water the beans" } }
        compose.waitForIdle()
        compose.onNodeWithTag("todo-add-field").assertExists()
        assertTrue("emptied for the next one", compose.onAllNodesWithText("Water the beans").fetchSemanticsNodes().none { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.EditableText) })
        assertEquals(null, world.tasks(Demo.GARDEN).first { it.title == "Water the beans" }.assignee)
        // a face tapped: the field says who, and the new one goes on them
        compose.onNodeWithTag("conv-todos-face-" + tomas.take(8)).performClick()
        shows("New to-do for " + world.shortName(tomas))
        compose.onNode(field).performTextInput("Oil the hinges")
        compose.onNodeWithTag("todo-add-button").performClick()
        compose.waitUntil(10_000) { world.tasks(Demo.GARDEN).any { it.title == "Oil the hinges" && it.assignee == tomas } }
        // ＋ again closes it
        compose.onNodeWithTag("todos-new").performClick()
        assertTrue("closed", compose.onAllNodesWithTag("todo-add-field").fetchSemanticsNodes().isEmpty())
    }
}
