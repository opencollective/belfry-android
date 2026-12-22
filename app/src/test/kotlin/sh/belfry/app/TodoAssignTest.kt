package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.TasksTab
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.TodoWho

/**
 * Giving a to-do to someone: who is on it at the top, ⋯ with every action, the list's swipe to the right (CH-112). The wire format is SPEC 19.39 / 19.40 (core TodoAssignTest).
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

    /** CH-116: every action is in the top bar's ⋯. */
    private fun choose() { compose.onNodeWithTag("todo-overflow").performClick(); waitForTag("todo-who-give") }

    /** CH-116, nobody on it: the top bar says "To-do: <title>" over "Nobody yet · in <place>"; ⋯ = Assign to me · Give to someone…. */
    @Test fun nobodyOnIt() {
        screen(Demo.GARDEN, compost.id)
        shows(TodoWho.topTitle(compost.title))
        // Xavier, 2026-12-22: who and where are the top bar's second line; the tick is the only disc
        compose.onNodeWithTag("todo-bar-sub", useUnmergedTree = true).assertExists()
        shows(TodoWho.NOBODY_YET)
        shows("in #" + world.group(Demo.GARDEN)!!.name, substring = true)
        choose()
        compose.onNodeWithTag("todo-who-to_me").assertExists()
        assertTrue(gone("todo-who-done"))
        assertTrue(gone("todo-who-nobody"))
        assertTrue(gone("todo-delete")) // not mine
        assertTrue(compose.onAllNodesWithText("Claim").fetchSemanticsNodes().isEmpty())
    }

    /** Assign to me puts it on me (a claim through the outbox); the choices are then mine. */
    @Test fun assignToMe() {
        started()
        val id = compost.id
        screen(Demo.GARDEN, id)
        choose()
        compose.onNodeWithTag("todo-who-to_me").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, id)?.assignee == session.me }
        compose.waitUntil(10_000) { gone("todo-who-to_me") }
        choose()
        compose.onNodeWithTag("todo-who-nobody").assertExists()
        assertTrue(gone("todo-who-to_me"))
    }

    /** Someone else on it: their name in the top bar; ⋯ has "Unassign <name>", which takes them off. */
    @Test fun someoneElseOnIt() {
        started()
        val t = door
        val name = world.displayName(t.assignee!!)
        screen(Demo.GARDEN, t.id)
        shows(name, substring = true)
        choose()
        compose.onNodeWithTag("todo-who-to_me").assertExists()
        compose.onNodeWithTag("todo-who-give").assertExists()
        compose.onNodeWithTag("todo-who-to_me").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id)?.assignee == session.me }
    }

    /** ⋯ Put it back to Nobody takes them off. */
    @Test fun unassignFromTheMenu() {
        started()
        val t = door
        val name = world.displayName(t.assignee!!)
        screen(Demo.GARDEN, t.id)
        shows(name, substring = true)
        choose()
        assertTrue(gone("todo-delete")) // Tomás made it, not me
        compose.onNodeWithTag("todo-who-nobody").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id)?.assignee == null }
    }

    /** Mine (CH-113, todo-who-mine): "You"; Start working on it · Mark as done · Give to someone… · Put it back to Nobody. */
    @Test fun mine() {
        started()
        val t = water
        assertEquals(session.me, t.assignee)
        screen(Demo.GARDEN, t.id)
        shows(TodoWho.YOU, substring = true)
        choose()
        for (tag in listOf("done", "give", "nobody")) compose.onNodeWithTag("todo-who-$tag").assertExists()
        assertTrue(gone("todo-who-to_me"))
        compose.onNodeWithTag("todo-who-nobody").performClick()
        compose.waitUntil(10_000) { settle(); now(Demo.GARDEN, t.id)?.assignee == null }
    }

    /** Give to someone… opens the Give to screen (CH-112's). */
    @Test fun giveOpensGiveTo() {
        val t = door
        screen(Demo.GARDEN, t.id)
        choose()
        compose.onNodeWithTag("todo-who-give").performClick()
        assertEquals(sh.belfry.app.ui.nav.Routes.todoGive(Demo.GARDEN, t.id), nav.went.last())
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

    /** Further, the row stays open on the recent people; Other… is the Give to screen (CH-112; the To-dos column's own swipe). */
    @Test fun swipeFurtherOpensThePeople() {
        val id = compost.id
        compose.setContent { BelfryTheme { InDemo { Column { TasksTab(Demo.GARDEN) } } } }
        compose.onNodeWithTag("todo-row-$id").performTouchInput {
            swipe(Offset(left + 10f, centerY), Offset(right - 4f, centerY), durationMillis = 600)
        }
        waitForTag("todo-swipe-other")
        assertNull(now(Demo.GARDEN, id)?.assignee)
        compose.onNodeWithTag("todo-swipe-other").performClick()
        assertEquals(sh.belfry.app.ui.nav.Routes.todoGive(Demo.GARDEN, id), nav.went.last())
    }

    /** My To-dos (Home's tile) has the same swipe, Everybody among its recent choices (the lead, 2026-12-22). */
    @Test fun myTodosSwipesTheSame() {
        val id = water.id
        runBlocking { session.send(Actions.assignEverybody(Demo.GARDEN, compost.id)) }
        compose.waitUntil(10_000) { world.tasks(Demo.GARDEN).any { it.everybody } }
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.places.MyTodosScreen() } } }
        compose.onNodeWithTag("todo-row-$id").performTouchInput {
            swipe(Offset(left + 10f, centerY), Offset(right - 4f, centerY), durationMillis = 600)
        }
        waitForTag("todo-swipe-give-everybody")
        // the same choices for a screen reader, on the row itself (the node it stops on)
        val actions = compose.onNodeWithTag("todo-row-$id").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Give to everybody", "Give to someone else"), actions)
        compose.onNodeWithTag("todo-swipe-give-everybody").performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); now(Demo.GARDEN, id)?.everybody == true }
    }
}
