package sh.belfry.app

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.ConvTodoMoveScreen
import sh.belfry.app.ui.people.ConvTodoScreen
import sh.belfry.app.ui.people.TodoMoveScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.TodoMove
import sh.belfry.core.model.TodoPlace
import sh.belfry.core.model.moveWhat
import sh.belfry.core.model.todoLines
import sh.belfry.core.model.working

/** CH-109 (Move to…, the old place afterwards, Copy link) and CH-130 (Start, Pause and Done on the screen). */
class TodoMoveTest : DemoShots() {
    private val mine get() = world.tasks(Demo.GARDEN).first { it.assignee == session.me && !it.done }
    private fun shown(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }

    @Test fun myNextStepsAreButtons() {
        started()
        val id = mine.id
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, id) } } }
        if (shown("todo-step-pause")) {
            compose.onNodeWithTag("todo-step-pause").performClick()
            compose.waitUntil(10_000) { settle(); shown("todo-step-start") }
        }
        compose.onNodeWithTag("todo-step-start").performClick()
        compose.waitUntil(10_000) { settle(); shown("todo-step-pause") && shown("todo-step-done") }
        assertTrue("the feed says it", world.todoLines(Demo.GARDEN, id, session.now()).any { it.what == "working" })
        compose.onNodeWithTag("todo-step-done").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == id }.done }
        compose.waitUntil(10_000) { settle(); !shown("todo-steps") }
    }

    /** Everybody's (CH-132): always two buttons, for my own part only: Start, Pause or Resume beside Done; then none, and ⋯ opens it again. */
    @Test fun everybodysHasMyOwnTwoButtons() {
        started()
        val id = mine.id
        runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, id)) }
        until { world.tasks(Demo.GARDEN).first { it.id == id }.everybody }
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, id) } } }
        assertTrue(shows("Everybody") && shown("todo-step-start") && shown("todo-step-done") && !shown("todo-step-pause"))
        fun it() = world.tasks(Demo.GARDEN).first { it.id == id }
        compose.onNodeWithTag("todo-step-start").performClick()
        compose.waitUntil(10_000) { settle(); shown("todo-step-pause") && shown("todo-step-done") }
        assertTrue("still everybody's: never a claim", it().everybody && it().startedBy(session.me))
        compose.onNodeWithTag("todo-step-pause").performClick()
        compose.waitUntil(10_000) { settle(); shown("todo-step-start") && shows("Resume") }
        compose.onNodeWithTag("todo-step-done").performClick()
        compose.waitUntil(10_000) { settle(); session.me in world.tasks(Demo.GARDEN).first { it.id == id }.doneBy }
        compose.waitUntil(10_000) { settle(); !shown("todo-steps") }
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithTag("todo-who-reopen").assertExists()
    }

    @Test fun theMenuMovesItAndCopiesItsLink() {
        val id = mine.id
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, id) } } }
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithTag("todo-copy-link").assertExists()
        compose.onNodeWithTag("todo-move").performClick()
        assertEquals(Routes.todoMove(Demo.GARDEN, id), nav.went.last())
        assertTrue(session.community.todoLink(Demo.GARDEN, id).endsWith("#/c/${Demo.GARDEN}/todo/$id"))
    }

    @Test fun pickedAPlaceItOpensThere() {
        started()
        val t = mine
        compose.setContent { BelfryTheme { InDemo { TodoMoveScreen(Demo.GARDEN, t.id) } } }
        compose.onNodeWithTag("todo-move-" + Demo.GARDEN).assertIsNotEnabled()
        compose.onNodeWithTag("todo-move-" + Demo.KITCHEN).performScrollTo().performClick()
        compose.waitUntil(20_000) { settle(); nav.went.lastOrNull()?.startsWith("todo/") == true }
        val there = world.tasks(Demo.KITCHEN).first { it.title == t.title }
        assertEquals(listOf("<back>", "<back>", Routes.todo(Demo.KITCHEN, there.id)), nav.went.takeLast(3))
        until { world.movedTasks(Demo.GARDEN).any { it.id == t.id } }
    }

    @Test fun theOldPlaceIsReadOnly() {
        started()
        val t = mine
        runBlocking { session.todoMoves.move(TodoPlace.Group(Demo.GARDEN), world.moveWhat(Demo.GARDEN, t), TodoPlace.Group(Demo.KITCHEN)) }
        until { world.movedTasks(Demo.GARDEN).any { it.id == t.id } }
        compose.setContent { BelfryTheme { InDemo { TodoScreen(Demo.GARDEN, t.id) } } }
        assertTrue(shown("todo-moved") && shows("Moved to #") && shown("todo-moved-foot"))
        for (gone in listOf("todo-comment", "todo-steps")) assertTrue(gone, !shown(gone))
        compose.onNodeWithTag("todo-tick-" + t.id).assertIsNotEnabled()
        compose.onNodeWithTag("todo-moved-open").performClick()
        compose.waitForIdle()
        assertEquals(Routes.todo(Demo.KITCHEN, world.movedTasks(Demo.GARDEN).first { it.id == t.id }.moved!!.id), nav.went.last())
        compose.onNodeWithTag("todo-overflow").performClick()
        assertTrue(shown("todo-copy-link") && !shown("todo-move") && !shown("todo-edit"))
    }

    @Test fun leavingAConversationAsksFirst() {
        started()
        val other = world.group(Demo.GARDEN)!!.members.first { it != session.me }
        val conv = "n:$other"
        val id = runBlocking { session.addConvTodo(conv, "Print the poster") }
        until { session.dms.value.convTodos[conv].orEmpty().any { it.id == id } }
        compose.setContent { BelfryTheme { InDemo { ConvTodoMoveScreen(conv, id) } } }
        compose.onNode(hasSetTextAction()).performTextInput(world.group(Demo.KITCHEN)!!.name)
        compose.waitForIdle()
        compose.onNodeWithTag("todo-move-" + Demo.KITCHEN).performScrollTo().performClick()
        compose.waitUntil(5_000) { shown("todo-move-confirm") }
        assertTrue(shows("will leave this encrypted conversation"))
        assertTrue("nothing has moved yet", world.tasks(Demo.KITCHEN).none { it.title == "Print the poster" })
        compose.onNodeWithTag("todo-move-confirm").performClick()
        compose.waitUntil(20_000) { settle(); world.tasks(Demo.KITCHEN).any { it.title == "Print the poster" } }
        until { session.dms.value.movedTodos[conv].orEmpty().any { it.id == id } && session.dms.value.convTodos[conv].orEmpty().none { it.id == id } }
    }
}

/** The pictures (only with -Pshots): the open to-do (CH-130), Move to, the old and the new place (CH-109). */
class Answers22TodoShotsTest : DemoShots() {
    private val mine get() = world.tasks(Demo.GARDEN).first { it.assignee == session.me && !it.done }
    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }

    @Test fun todoMine() { demoShot("todo-mine") { TodoScreen(Demo.GARDEN, mine.id) } }

    @Test fun todoWorking() {
        started()
        val id = mine.id
        runBlocking { session.send(sh.belfry.core.model.Actions.taskAction(Demo.GARDEN, id, "working")) }
        until { world.tasks(Demo.GARDEN).first { it.id == id }.let { world.working(it, session.now()) } }
        demoShot("todo-working") { TodoScreen(Demo.GARDEN, id) }
    }

    @Test fun todoEverybody() {
        started()
        val id = mine.id
        runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, id)) }
        until { world.tasks(Demo.GARDEN).first { it.id == id }.everybody }
        demoShot("todo-everybody") { TodoScreen(Demo.GARDEN, id) }
    }

    @Test fun moveTo() { demoShot("todo-move") { TodoMoveScreen(Demo.GARDEN, mine.id) } }

    private fun moved(): Pair<String, String> {
        started()
        val t = mine
        val r = runBlocking { session.todoMoves.move(TodoPlace.Group(Demo.GARDEN), world.moveWhat(Demo.GARDEN, t), TodoPlace.Group(Demo.KITCHEN)) }
        until { world.movedTasks(Demo.GARDEN).any { it.id == t.id } }
        return t.id to r.id!!
    }

    @Test fun oldPlace() { val (old, _) = moved(); demoShot("todo-moved-old") { TodoScreen(Demo.GARDEN, old) } }
    @Test fun newPlace() { val (_, new) = moved(); demoShot("todo-moved-new") { TodoScreen(Demo.KITCHEN, new) } }

    @Test fun conversation() {
        started()
        val conv = "n:" + world.group(Demo.GARDEN)!!.members.first { it != session.me }
        val id = runBlocking { session.addConvTodo(conv, "Print the poster for the spring fair and hang one in the shop window", session.me, session.now() + 3 * 86400) }
        until { session.dms.value.convTodos[conv].orEmpty().any { it.id == id && it.assignee != null } }
        demoShot("todo-conv-mine") { ConvTodoScreen(conv, id) }
    }
}
