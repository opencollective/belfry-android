package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.AssignSheet
import sh.belfry.app.ui.info.TasksTab
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.TodoAssign

/**
 * Giving a to-do to someone (IOS-31; To-dos canvas v6: todos/todo-screen-iphone, -assigned,
 * list-swipe-iphone*): Who is on it at the top, its buttons, ⋯ Unassign / Delete, the people list,
 * the list's swipe to the right. The wire format is SPEC 19.39 / 19.40 (core TodoAssignTest).
 */
class TodoAssignTest : DemoShots() {
    private fun task(group: String, title: String): Task = world.tasks(group).first { it.title == title }
    private fun now(group: String, id: String): Task? = world.tasks(group).firstOrNull { it.id == id }
    private val compost get() = task(Demo.GARDEN, "Empty the left compost bin") // nobody on it
    private val door get() = task(Demo.GARDEN, "Mend the greenhouse door") // Tomás took it
    private val water get() = task(Demo.GARDEN, "Water the seedlings") // Aroha gave it to me

    private fun screen(group: String, id: String) =
        compose.setContent { BelfryTheme { InDemo { TodoScreen(group, id) } } }

    private fun waitForTag(tag: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun gone(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()

    /** Shown somewhere (the header's row may say the same name). */
    private fun shows(text: String, substring: Boolean = false) =
        assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty())

    /** Nobody on it: "Who is on it · Nobody on it yet", Assign to me · Assign to…; "Claim" is gone. */
    @Test fun nobodyOnIt() {
        screen(Demo.GARDEN, compost.id)
        compose.onNodeWithText(TodoAssign.WHO).assertExists()
        shows(TodoAssign.NOBODY)
        compose.onNodeWithTag("todo-btn-to_me").assertExists()
        compose.onNodeWithTag("todo-btn-to_someone").assertExists()
        assertTrue(gone("todo-btn-take_over"))
        assertTrue(compose.onAllNodesWithText("Claim").fetchSemanticsNodes().isEmpty())
        // not mine to delete and nobody to unassign: no ⋯ at all
        assertTrue(gone("todo-overflow"))
    }

    /** Assign to me puts it on me (a claim through the outbox). */
    @Test fun assignToMe() {
        started()
        val id = compost.id
        screen(Demo.GARDEN, id)
        compose.onNodeWithTag("todo-btn-to_me").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, id)?.assignee == session.me }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("todo-btn-reassign").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(gone("todo-btn-to_me"))
    }

    /** Someone else on it: their name, Take it over · Reassign…; ⋯ has "Unassign <name>", which takes them off. */
    @Test fun someoneElseOnIt() {
        started()
        val t = door
        val name = world.displayName(t.assignee!!)
        screen(Demo.GARDEN, t.id)
        compose.onNodeWithTag("todo-btn-take_over").assertExists()
        compose.onNodeWithTag("todo-btn-reassign").assertExists()
        shows(name)
        shows("On it since", substring = true)
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithText("Unassign $name").assertExists()
        assertTrue(gone("todo-delete")) // Tomás made it, not me
        compose.onNodeWithTag("todo-unassign").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id)?.assignee == null }
    }

    /** Take it over: it is mine. */
    @Test fun takeItOver() {
        started()
        val id = door.id
        screen(Demo.GARDEN, id)
        compose.onNodeWithTag("todo-btn-take_over").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, id)?.assignee == session.me }
    }

    /** Mine: "You", assigned by Aroha; Reassign… alone; ⋯ Unassign me. */
    @Test fun mine() {
        val t = water
        assertEquals(session.me, t.assignee)
        screen(Demo.GARDEN, t.id)
        shows(TodoAssign.YOU)
        shows("assigned by Aroha", substring = true)
        compose.onNodeWithTag("todo-btn-reassign").assertExists()
        assertTrue(gone("todo-btn-take_over"))
        assertTrue(gone("todo-btn-to_me"))
        compose.onNodeWithTag("todo-overflow").performClick()
        compose.onNodeWithText("Unassign me").assertExists()
    }

    /** Reassign… opens the people list: Me first; it narrows as I type; nobody by that name says so. */
    @Test fun thePeopleList() {
        val t = door
        screen(Demo.GARDEN, t.id)
        compose.onNodeWithTag("todo-btn-reassign").performClick()
        waitForTag("todo-assign-sheet")
        shows(TodoAssign.search(world.group(Demo.GARDEN)?.name))
        compose.onNodeWithTag("todo-assign-" + session.me.take(8)).assertExists()
        // Tomás is on it now: his row says so and cannot be chosen
        compose.onNodeWithTag("todo-assign-" + t.assignee!!.take(8)).assertIsNotEnabled()
        val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("todo-assign-search")))
        field.performTextInput("zzzz")
        waitForTag("todo-assign-none")
        assertTrue(gone("todo-assign-" + session.me.take(8)))
    }

    /** A tap in the list gives it to that person and closes the sheet. */
    @Test fun pickSomeone() {
        started()
        val t = compost
        val aroha = Demo.aroha.pubkey
        compose.setContent { BelfryTheme { InDemo { AssignSheet(Demo.GARDEN, t, onDone = {}) } } }
        compose.onNodeWithTag("todo-assign-" + aroha.take(8)).performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id)?.assignee == aroha }
    }

    /** My own to-do: ⋯ Delete the to-do removes it. */
    @Test fun deleteFromTheMenu() {
        started()
        runBlocking { session.send(Actions.addTask(Demo.GARDEN, "Sweep the shed")) }
        var mine: Task? = null
        repeat(200) {
            settle()
            val w = world
            val t = w.tasks(Demo.GARDEN).firstOrNull { it.title == "Sweep the shed" }
            if (t != null && !w.isPending(t.id)) { mine = t; return@repeat }
            Thread.sleep(25)
        }
        val t = mine ?: error("the to-do never left the demo outbox")
        screen(Demo.GARDEN, t.id)
        compose.onNodeWithTag("todo-overflow").performClick()
        assertTrue(gone("todo-unassign"))
        compose.onNodeWithTag("todo-delete").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id) == null }
    }

    /** The list: a short swipe to the right puts it on me. */
    @Test fun swipeALittleIsMe() {
        started()
        val id = compost.id
        compose.setContent { BelfryTheme { InDemo { Column { TasksTab(Demo.GARDEN) } } } }
        compose.onNodeWithTag("todo-row-$id").performTouchInput {
            swipe(Offset(left + 10f, centerY), Offset(left + width * 0.45f, centerY), durationMillis = 600)
        }
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, id)?.assignee == session.me }
        // the row sprang back: still in the list
        compose.onNodeWithTag("todo-row-$id").assertExists()
    }

    /** Further: "Someone else…", and letting go opens the people list. */
    @Test fun swipeFurtherOpensThePeople() {
        val id = compost.id
        compose.setContent { BelfryTheme { InDemo { Column { TasksTab(Demo.GARDEN) } } } }
        compose.onNodeWithTag("todo-row-$id").performTouchInput {
            swipe(Offset(left + 10f, centerY), Offset(right - 4f, centerY), durationMillis = 600)
        }
        waitForTag("todo-assign-sheet")
        assertNull(now(Demo.GARDEN, id)?.assignee)
    }
}
