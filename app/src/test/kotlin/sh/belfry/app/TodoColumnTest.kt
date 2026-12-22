package sh.belfry.app

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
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
import kotlinx.coroutines.runBlocking
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.app.ui.people.shortName
import sh.belfry.core.model.todoPeople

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
        // CH-110: Nobody first and picked at open; tapped again, everything shows
        assertTrue("Nobody is picked", compose.onNodeWithTag("conv-todos-face-nobody").fetchSemanticsNode().config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false })
        compose.onNodeWithTag("conv-todos-face-nobody").performClick()
        compose.onNodeWithTag("conv-todo-row-${t.id}").performScrollTo().performClick()
        assertEquals(Routes.todo(Demo.GARDEN, t.id), nav.went.last())
    }

    /** Xavier 2026-12-17 (todo-column/add, -add-typed, -add-person): no ＋, the message composer at the foot makes a to-do. */
    @Test fun theComposerAtTheFootMakesAToDo() {
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        assertTrue("no add row", compose.onAllNodesWithText("Add a to-do", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue("no ＋ top right", compose.onAllNodesWithTag("todos-new").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("todo-column-composer").assertExists()
        shows("New to-do in #")
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("todo-column-composer"))
        compose.onNode(field).performTextInput("Water the beans")
        compose.onNodeWithTag("composer-send").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).any { it.title == "Water the beans" } }
        assertEquals(null, world.tasks(Demo.GARDEN).first { it.title == "Water the beans" }.assignee)
        // a face tapped: the placeholder says who, and the new one goes on them
        compose.onNodeWithTag("conv-todos-face-" + tomas.take(8)).performClick()
        shows("New to-do for " + world.shortName(tomas))
        compose.onNode(field).performTextInput("Oil the hinges")
        compose.onNodeWithTag("composer-send").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).any { it.title == "Oil the hinges" && it.assignee == tomas } }
    }

    /** todo-column/add-count, -add-too-long: never cut; the count from 250, past 300 Send is off and the line says by how much. */
    @Test fun theComposerHolds300() {
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("todo-column-composer"))
        compose.onNode(field).performTextInput("x".repeat(260))
        compose.onNodeWithTag("composer-count").assertExists()
        shows("260 of 300")
        compose.onNode(field).performTextInput("y".repeat(44))
        shows("4 characters too long. A to-do holds 300; put the rest in a comment on it.")
        compose.onNodeWithTag("composer-send").assertIsNotEnabled()
        compose.onNode(field).assertTextContains("y".repeat(44), substring = true)
    }

    private fun swipeAction(id: String, label: String) {
        val node = compose.onNodeWithTag("todo-swipe-$id").fetchSemanticsNode()
        val act = node.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnIdle { act.action() }
    }

    /** CH-112 (todo-column/swipe-me-android, -swipe-people-android): the swipe's choices, also as accessibility actions. */
    @Test fun aRowSwipesToMeAndToOther() {
        started()
        val t = door()
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        compose.onNodeWithTag("conv-todos-face-nobody").performClick() // everything
        compose.onNodeWithTag("todo-swipe-${t.id}").performScrollTo()
        swipeAction(t.id, "Assign to me")
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.assignee == world.me }
        swipeAction(t.id, "Give to someone else")
        assertEquals(Routes.todoGive(Demo.GARDEN, t.id), nav.went.last())
    }

    /** CH-112's Other… (todo-column/swipe-other-android): its own screen, everyone in the place; a tap gives it. */
    @Test fun giveToListsEveryoneAndGives() {
        started()
        val t = door()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.TodoGiveScreen(Demo.GARDEN, t.id) } } }
        shows("Give to")
        shows("EVERYONE IN #")
        val other = world.todoPeople(Demo.GARDEN, "").first { it != world.me && it != tomas }
        compose.onNodeWithTag("todo-give-" + other.take(8)).performScrollTo().performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.assignee == other }
    }

    /** CH-117: Unassigned, then Me, then the others, each with "<done> of <assigned> done"; Unassigned puts it back to nobody. */
    @Test fun giveToStartsWithUnassignedAndMe() {
        started()
        val t = door()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.TodoGiveScreen(Demo.GARDEN, t.id) } } }
        val first = compose.onNodeWithTag("todo-give-first").fetchSemanticsNode().boundsInRoot
        val nobody = compose.onNodeWithTag("todo-give-nobody").fetchSemanticsNode().boundsInRoot
        val me = compose.onNodeWithTag("todo-give-" + world.me.take(8)).fetchSemanticsNode().boundsInRoot
        assertTrue("Unassigned first ($nobody), then Me ($me)", nobody.top <= first.top + 1 && me.top > nobody.top)
        val mine = world.tasks(Demo.GARDEN).filter { it.assignee == world.me }
        shows("${mine.count { it.done }} of ${mine.size} done")
        // the current choice, and only it, is ticked
        assertEquals("one tick", 1, compose.onAllNodesWithTag("todo-give-tick", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("todo-give-nobody").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.assignee == null }
    }

    /** CH-118: Give to › Everybody sends the each-assign; the to-do is then everybody's, and my done counts for me only. */
    @Test fun everybodyIsEachPersonsOwn() {
        started()
        val t = door()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.TodoGiveScreen(Demo.GARDEN, t.id) } } }
        val nobody = compose.onNodeWithTag("todo-give-nobody").fetchSemanticsNode().boundsInRoot
        val every = compose.onNodeWithTag("todo-give-everybody").fetchSemanticsNode().boundsInRoot
        val me = compose.onNodeWithTag("todo-give-" + world.me.take(8)).fetchSemanticsNode().boundsInRoot
        assertTrue("Unassigned ($nobody), Everybody ($every), Me ($me)", every.top > nobody.top && me.top > every.top)
        shows(sh.belfry.core.model.TodoEverybody.SUB)
        compose.onNodeWithTag("todo-give-everybody").performClick()
        compose.waitUntil(10_000) { settle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.everybody }
        runBlocking { session.send(sh.belfry.core.model.Actions.taskAction(Demo.GARDEN, t.id, "done")) }
        compose.waitUntil(10_000) { settle(); world.me in world.tasks(Demo.GARDEN).first { it.id == t.id }.doneBy }
        val after = world.tasks(Demo.GARDEN).first { it.id == t.id }
        assertTrue("still everybody's, not done for the place", after.everybody && !after.done)
    }

    /**
     * Xavier 2026-12-22: Everybody is one of the recent choices, from the local record (the session is not started: nothing leaves
     * the outbox), and giving to everybody changes the row's words and the faces' counts at once.
     */
    @Test fun everybodyIsARecentChoiceBeforeTheBelfryAnswers() {
        val t = door()
        val other = world.tasks(Demo.GARDEN).first { !it.done && !it.everybody && it.id != t.id }
        fun mine() = compose.onNodeWithTag("conv-todos-face-" + world.me.take(8)).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
        fun labels(id: String) = compose.onNodeWithTag("todo-swipe-$id").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].map { it.label }
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) } } }
        compose.onNodeWithTag("conv-todos-face-nobody").performClick() // everything
        assertTrue("not before it was used", "Give to everybody" !in labels(other.id))
        val before = mine()
        val id = runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, t.id)) }
        compose.waitUntil(10_000) { compose.waitForIdle(); world.tasks(Demo.GARDEN).first { it.id == t.id }.everybody }
        compose.waitUntil(10_000) { compose.waitForIdle(); "Give to everybody" in labels(other.id) }
        assertTrue("still in the outbox", world.isPending(id))
        assertTrue("not on one that is everybody's already", "Give to everybody" !in labels(t.id))
        shows("Everybody · Open")
        assertTrue("my count changed at once: $before", mine() != before)
        swipeAction(other.id, "Give to everybody")
        compose.waitUntil(10_000) { compose.waitForIdle(); world.tasks(Demo.GARDEN).first { it.id == other.id }.everybody }
    }
}
