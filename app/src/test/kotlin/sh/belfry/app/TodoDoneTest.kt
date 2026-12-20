package sh.belfry.app

import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Task
import sh.belfry.core.model.TodoTimeline
import sh.belfry.core.model.TodoTimelineStep
import sh.belfry.core.model.todoTimeline

/**
 * A done to-do (CH-87; canvas todos/done-android): the Done card instead of Who is on it, no way to
 * reassign, the timeline, the discussion still open; Reopen (⋯) brings the assign rows back.
 * Demo: Aroha made "Buy rice and lentils", Sam took it and marked it done, Aroha thanked him.
 */
class TodoDoneTest : DemoShots() {
    private fun now(id: String): Task? = world.tasks(Demo.KITCHEN).firstOrNull { it.id == id }
    private val rice get() = world.tasks(Demo.KITCHEN).first { it.title == "Buy rice and lentils" }

    private fun screen(id: String) = compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.KITCHEN, id) } } }
    private fun gone(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
    private fun shows(text: String) =
        assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())

    @Test fun theDoneScreen() {
        val t = rice
        assertTrue(t.done)
        screen(t.id)
        // CH-113: no Done card, the feed says it
        assertTrue(gone("todo-done-card"))
        // nothing to reassign: no Who is on it, no buttons, no due date
        assertTrue(gone("todo-onit"))
        for (b in listOf("to_me", "to_someone", "take_over", "reassign")) assertTrue(gone("todo-btn-$b"))
        assertTrue(gone("todo-due"))
        assertTrue(gone("todo-due-row"))
        // CH-113: one feed, what happened and the discussion by time (no separate timeline)
        assertTrue(gone("todo-timeline"))
        assertTrue(gone("todo-discussion"))
        for (tag in listOf("todo-line-created", "todo-line-done"))
            compose.onNodeWithTag("todo-feed").performScrollToNode(androidx.compose.ui.test.hasTestTag(tag))
        compose.onNodeWithTag("todo-feed").performScrollToNode(androidx.compose.ui.test.hasText("Thanks Sam!", substring = true))
        compose.onNodeWithTag("todo-comment").assertExists()
        // ⋯: Reopen, never Unassign
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithTag("todo-reopen").assertExists()
        assertTrue(gone("todo-unassign"))
    }

    @Test fun reopenBringsTheAssignRowsBack() {
        started()
        val id = rice.id
        screen(id)
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithTag("todo-reopen").performClick()
        compose.waitUntil(10_000) { settle(); now(id)?.done == false }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("todo-onit").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(gone("todo-done-card"))
        assertEquals(TodoTimelineStep.What.REOPENED, world.todoTimeline(Demo.KITCHEN, id).first().what)
        assertEquals("Reopened by you", TodoTimeline.words(world.todoTimeline(Demo.KITCHEN, id).first()) { if (it == session.me) "you" else world.displayName(it) })
    }
}
