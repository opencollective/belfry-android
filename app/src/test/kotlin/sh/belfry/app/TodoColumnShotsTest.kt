package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.core.engine.Demo

/**
 * Pictures of the one To-dos component (CH-105; by hand, `-f shots='*TodoColumnShots*'`), against the To-dos column canvas
 * todo-column/many.
 */
class TodoColumnShotsTest : DemoShots() {
    private val tomas get() = Demo.tomas.pubkey

    @Test fun addPerson() = demoShot("todo-column-add-person", act = { compose.onNodeWithTag("conv-todos-face-" + tomas.take(8)).performClick() }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    @Test fun channel() = demoShot("todo-column-channel") { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    private fun door() = world.tasks(Demo.GARDEN).first { !it.done && it.assignee == tomas }
    private fun mine() = world.tasks(Demo.GARDEN).first { it.title == "Water the seedlings" }

    /** CH-112, swipe-people-android: pulled past the half, the recent faces and Other…. */
    @Test fun swipePeople() = demoShot("todo-column-swipe-people", act = {
        compose.onNodeWithTag("conv-todos-face-nobody").performClick()
        compose.onNodeWithTag("todo-swipe-" + door().id).performTouchInput { swipe(centerLeft, center.copy(x = width * 0.8f), 400) }
    }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    /** Everybody among the recent choices, and on another row (Xavier 2026-12-22). */
    @Test fun swipeEverybody() {
        val other = world.tasks(Demo.GARDEN).first { !it.done && it.id != door().id }
        kotlinx.coroutines.runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, other.id)) }
        settle()
        demoShot("todo-column-swipe-everybody", act = {
            compose.onNodeWithTag("conv-todos-face-nobody").performClick()
            compose.onNodeWithTag("todo-swipe-" + door().id).performTouchInput { swipe(centerLeft, center.copy(x = width * 0.8f), 400) }
        }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }
    }

    /** My To-dos (Home's tile): the same swipe; by name first, then everybody's (CH-126). */
    @Test fun swipeMyTodos() {
        val other = world.tasks(Demo.GARDEN).first { !it.done && it.id != mine().id }
        kotlinx.coroutines.runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, other.id)) }
        settle()
        demoShot("todo-column-swipe-my-todos", act = {
            compose.onNodeWithTag("todo-swipe-" + mine().id).performTouchInput { swipe(centerLeft, center.copy(x = width * 0.8f), 400) }
        }) { sh.belfry.app.ui.places.MyTodosScreen() }
    }

    /** CH-126: my face picked: mine by name first, then everybody's, both under Up next. */
    @Test fun byNameFirst() {
        for (t in world.tasks(Demo.GARDEN).filter { !it.done && it.id != mine().id }) kotlinx.coroutines.runBlocking { session.send(sh.belfry.core.model.Actions.assignEverybody(Demo.GARDEN, t.id)) }
        settle()
        demoShot("todo-column-by-name-first", act = { compose.onNodeWithTag("conv-todos-face-" + world.me.take(8)).performClick() }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }
    }

    /** CH-112, swipe-other-android: Give to. */
    @Test fun giveTo() = demoShot("todo-column-give-to") { sh.belfry.app.ui.people.TodoGiveScreen(Demo.GARDEN, door().id) }

    /** CH-113, todo-who: the top bar's choices on someone else's to-do. */
    @Test fun who() = demoScreenShot("todo-column-who", act = { compose.onNodeWithTag("todo-overflow").performClick() }) {
        sh.belfry.app.ui.info.TodoScreen(Demo.GARDEN, door().id)
    }

    /** CH-113, todo-who-mine: on me. */
    @Test fun whoMine() = demoScreenShot("todo-column-who-mine", act = { compose.onNodeWithTag("todo-overflow").performClick() }) {
        sh.belfry.app.ui.info.TodoScreen(Demo.GARDEN, mine().id)
    }

    /** CH-113, phone-todo: the channel's to-do open whole, "Add a picture or a file", then one feed. */
    @Test fun feed() = demoScreenShot("todo-column-feed") {
        sh.belfry.app.ui.info.TodoScreen(Demo.GARDEN, door().id, startOpen = true)
    }

    /** CH-113, phone-todo: a conversation's to-do, its steps and comments by time; no big buttons. */
    @Test fun convFeed() {
        val conv = "n:" + Demo.lena.pubkey
        val id = kotlinx.coroutines.runBlocking { session.addConvTodo(conv, "Book the hall") }
        settle()
        kotlinx.coroutines.runBlocking { session.assignConvTodo(conv, id, session.me) }
        settle()
        kotlinx.coroutines.runBlocking { session.commentConvTodo(conv, id, "Booked for Saturday at 10.", emptyList()) }
        settle()
        demoScreenShot("todo-column-conv-feed") { sh.belfry.app.ui.people.ConvTodoScreen(conv, id) }
    }
}
