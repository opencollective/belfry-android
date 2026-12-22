package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.myDoneToday
import sh.belfry.core.model.myTodos

/** Xavier, 2026-12-22 (CH-106, CH-118): anyone edits a to-do and every version can be seen; everybody's is on everyone's list. */
class TodoEditTest : DemoShots() {
    private val compost get() = world.tasks(Demo.GARDEN).first { it.title == "Empty the left compost bin" }
    private fun shown(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }

    @Test fun someoneElsesToDoIsEditedAndTheFirstVersionStays() {
        started()
        val t = compost
        assertNotEquals("not mine", session.me, t.author)
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, t.id) } } }
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithTag("todo-edit").performClick()
        compose.waitUntil(5_000) { shown("todo-edit-sheet") }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("todo-edit-title"))).performTextReplacement("Empty both compost bins")
        compose.onNodeWithTag("todo-edit-save").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.title == "Empty both compost bins" }
        compose.waitUntil(5_000) { !shown("todo-edit-sheet") }
        compose.onNodeWithTag("todo-feed").performScrollToNode(hasTestTag("todo-line-title"))
        compose.onNodeWithTag("todo-feed").performScrollToNode(hasTestTag("todo-line-created"))
        compose.onNodeWithTag("todo-line-created").performClick()
        compose.waitUntil(5_000) { shown("todo-version") }
        val said = compose.onNodeWithTag("todo-version-title", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text
        assertEquals("Empty the left compost bin", said)
    }

    @Test fun showMoreAndLess() {
        val t = compost
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, t.id) } } }
        assertTrue(shown("todo-folded"))
        compose.onNodeWithTag("todo-more").performClick()
        compose.waitForIdle()
        assertTrue(shown("todo-full") && shown("todo-edit-row") && shown("todo-due-row"))
        compose.onNodeWithTag("todo-more").performClick()
        compose.waitForIdle()
        assertTrue(shown("todo-folded") && !shown("todo-edit-row"))
    }

    @Test fun everybodysIsOnMyListUntilIDidIt() {
        started()
        val id = compost.id
        runBlocking { session.send(Actions.assignEverybody(Demo.GARDEN, id)) }
        until { world.myTodos().first.any { it.task.id == id } }
        assertTrue("not under nobody's", world.myTodos().second.none { it.task.id == id })
        runBlocking { session.send(Actions.taskAction(Demo.GARDEN, id, "done")) }
        until { world.myTodos().first.none { it.task.id == id } }
        assertTrue(world.myTodos().second.none { it.task.id == id })
        assertTrue(world.myDoneToday(session.now()).any { it.task.id == id })
    }
}
