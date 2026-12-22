package sh.belfry.app

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ImageViewerContent
import sh.belfry.app.ui.chat.ViewerImage
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.places.MyTodosScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.editTask
import sh.belfry.core.model.myTodos
import sh.belfry.core.model.taskEvent

/** Xavier, 2026-12-22: an edited to-do and the version it opens, Everybody's under On you, Save picture in the viewer. */
class TodoEditShotsTest : DemoShots() {
    private val compost get() = world.tasks(Demo.GARDEN).first { it.title.startsWith("Empty") }
    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }
    private fun edited(): String {
        started()
        val id = compost.id
        val made = world.taskEvent(Demo.GARDEN, id)!!
        runBlocking { session.send(Actions.editTask(made, made, "Empty both compost bins", null, "Start with the left one, it is full.")) }
        until { world.tasks(Demo.GARDEN).first { it.id == id }.title == "Empty both compost bins" }
        return id
    }

    @Test fun editLines() { val id = edited(); demoShot("todo-edit-lines") { TodoScreen(Demo.GARDEN, id) } }

    @Test fun version() {
        val id = edited()
        demoScreenShot("todo-edit-version", act = {
            compose.onNodeWithTag("todo-line-created").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("todo-version").fetchSemanticsNodes().isNotEmpty() }
        }) { TodoScreen(Demo.GARDEN, id) }
    }

    @Test fun editSheet() {
        val id = edited()
        demoScreenShot("todo-edit-sheet", act = {
            compose.onNodeWithTag("todo-overflow").performClick()
            compose.onNodeWithTag("todo-edit").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("todo-edit-sheet").fetchSemanticsNodes().isNotEmpty() }
        }) { TodoScreen(Demo.GARDEN, id) }
    }

    @Test fun everybodyOnYou() {
        started()
        val id = compost.id
        runBlocking { session.send(Actions.assignEverybody(Demo.GARDEN, id)) }
        until { world.myTodos().first.any { it.task.id == id } }
        demoShot("todo-everybody-on-you") { MyTodosScreen() }
    }

    /** Everybody's, two people did it: the top bar counts, the feed says who and when. */
    @Test fun everybody() {
        started()
        val id = compost.id
        runBlocking { session.send(Actions.assignEverybody(Demo.GARDEN, id)); session.send(Actions.taskAction(Demo.GARDEN, id, "done")) }
        until { session.me in world.tasks(Demo.GARDEN).first { it.id == id }.doneBy }
        demoShot("todo-everybody") { TodoScreen(Demo.GARDEN, id) }
    }

    private fun long(): String {
        started()
        val id = compost.id
        val made = world.taskEvent(Demo.GARDEN, id)!!
        val text = (1..8).joinToString("\n\n") { "Step $it: turn the heap, take out what has not rotted, and put it back in the bin on the right." }
        runBlocking { session.send(Actions.editTask(made, made, made.content, NOW + 3 * 86_400, text)) }
        until { world.tasks(Demo.GARDEN).first { it.id == id }.description != null }
        return id
    }
    @Test fun longFolded() { val id = long(); demoShot("todo-long-folded") { TodoScreen(Demo.GARDEN, id) } }
    @Test fun longOpen() { val id = long(); demoShot("todo-long-open") { TodoScreen(Demo.GARDEN, id, startOpen = true) } }

    @Test fun savePicture() {
        val b = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(90, 140, 110)) }
        demoShot("todo-viewer-save") { ImageViewerContent(ViewerImage(null, b.asImageBitmap(), "Garden")) { } }
    }
}
