package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.DueSheet
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.editTask
import sh.belfry.core.model.taskEvent

/** The to-do in one shape (canvas one-shape/todo-conversation, -mid, -pulled, -done; SPEC 19.54). */
class TodoShapeShotsTest : DemoShots() {
    private fun task(group: String, title: String): Task = world.tasks(group).first { it.title == title }
    private val cable get() = task(Demo.KITCHEN, "Bring the extension cable")

    /** Folded: who, where and what is attached in the top bar; the to-do, Show more, then its feed. */
    @Test fun folded() {
        demoShot("todo-folded") { TodoScreen(Demo.KITCHEN, cable.id) }
        compose.onNodeWithTag("todo-folded").assertExists()
        // CH-130: when it is due is in the top bar only
        compose.onNodeWithTag("todo-bar-after", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("todo-due", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("todo-line-due").assertExists()
        compose.onNodeWithTag("todo-edit-row").assertDoesNotExist()
    }

    /** Open: the message it came from, Edit, the due date. */
    @Test fun open() {
        demoShot("todo-open") { TodoScreen(Demo.KITCHEN, cable.id, startOpen = true) }
        compose.onNodeWithTag("todo-full").assertExists()
        compose.onNodeWithTag("todo-source").assertExists()
        compose.onNodeWithTag("todo-edit-row").assertExists()
    }

    /** Done (by Sam): the tick filled with a check, the title struck, "Done <day>". */
    @Test fun done() {
        val rice = task(Demo.KITCHEN, "Buy rice and lentils")
        assertTrue(rice.done)
        demoShot("todo-done") { TodoScreen(Demo.KITCHEN, rice.id) }
        compose.onNodeWithTag("todo-line-done").assertExists()
        compose.onNodeWithTag("todo-done-day", useUnmergedTree = true).assertExists()
    }

    /** Edited by two people, files on it: the changes in the feed. */
    @Test fun edited() {
        started()
        val img = listOf("imeta", "url https://files.example.org/9f2c.jpg", "m image/jpeg", "alt gate.jpg")
        val pdf = listOf("imeta", "url https://files.example.org/plan.pdf", "m application/pdf", "alt plan.pdf")
        runBlocking {
            val d = Actions.addTask(Demo.KITCHEN, "Fix the gate")
            session.send(d.copy(content = d.content + "\nhttps://files.example.org/9f2c.jpg\nhttps://files.example.org/plan.pdf", tags = d.tags + listOf(img, pdf)))
        }
        until { world.tasks(Demo.KITCHEN).any { it.title == "Fix the gate" && !it.pending } }
        val t = task(Demo.KITCHEN, "Fix the gate")
        val made = world.taskEvent(Demo.KITCHEN, t.id)!!
        runBlocking { session.send(Actions.editTask(made, made, "Fix the garden gate", null, "The left hinge is loose.")) }
        until { task0(t.id).title == "Fix the garden gate" }
        demoShot("todo-edited") { TodoScreen(Demo.KITCHEN, t.id) }
        compose.onNodeWithTag("todo-media").assertExists()
    }
    /** Before anything is on screen: no Compose clock to wait with. */
    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }
    private fun task0(id: String) = world.tasks(Demo.KITCHEN).first { it.id == id }

    /** The due date sheet: a real day and time (Material pickers), Save, Remove. */
    @Test fun dueSheet() {
        demoScreenShot("todo-due-sheet") { TodoScreen(Demo.KITCHEN, cable.id, startDueSheet = true) }
        compose.onNodeWithTag("due-save").assertExists()
        compose.onNodeWithTag("due-remove").assertExists()
    }

    /** Tapping the tick marks it done quietly: a line in the feed, then a second tap reopens it. */
    @Test fun tickDoneAndReopen() {
        started()
        val id = cable.id
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.KITCHEN, id) } } }
        compose.onNodeWithTag("todo-tick-$id").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.KITCHEN).first { it.id == id }.done }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("todo-line-done").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("todo-tick-$id").performClick()
        compose.waitUntil(10_000) { settle(); !world.tasks(Demo.KITCHEN).first { it.id == id }.done }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("todo-line-undone").fetchSemanticsNodes().isNotEmpty() }
    }

    /** The author sets a due date: a 1010 that keeps the to-do's tags, read back as its due, with a feed line. */
    @Test fun authorSetsDue() {
        started()
        runBlocking { session.send(Actions.addTask(Demo.KITCHEN, "Water the herbs")) }
        var mine: Task? = null
        repeat(200) {
            settle()
            val w = world
            val t = w.tasks(Demo.KITCHEN).firstOrNull { it.title == "Water the herbs" }
            if (t != null && !w.isPending(t.id)) { mine = t; return@repeat }
            Thread.sleep(25)
        }
        val t = mine ?: error("the to-do never left the demo outbox")
        compose.setContent { BelfryTheme { InDemo { DueSheet(Demo.KITCHEN, t, onDone = {}) } } }
        compose.onNodeWithTag("due-save").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.KITCHEN).first { it.id == t.id }.due != null }
        // tomorrow (Wed 11 Nov) at 9 AM, the sheet's default
        assertEquals(java.time.Instant.parse("2026-11-11T09:00:00Z").epochSecond, world.tasks(Demo.KITCHEN).first { it.id == t.id }.due)
    }
}
