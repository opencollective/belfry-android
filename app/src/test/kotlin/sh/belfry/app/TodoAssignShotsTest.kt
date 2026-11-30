package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Test
import sh.belfry.app.ui.info.TasksTab
import sh.belfry.app.ui.info.TodoScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Task

/** Pictures of to-do assigning (IOS-31; To-dos canvas v6, todos/todo-screen-iphone*, list-swipe-iphone*). By hand: -f shots='*TodoAssignShots*'. */
class TodoAssignShotsTest : DemoShots() {
    private fun task(title: String): Task = world.tasks(Demo.GARDEN).first { it.title == title }

    /** todo-screen-iphone: nobody on it, Assign to me · Assign to…. */
    @Test fun nobody() = demoShot("todo-assign-nobody") { TodoScreen(Demo.GARDEN, task("Empty the left compost bin").id) }

    /** todo-screen-iphone-assigned: someone else, Take it over · Reassign…. */
    @Test fun someoneElse() = demoShot("todo-assign-someone") { TodoScreen(Demo.GARDEN, task("Mend the greenhouse door").id) }

    /** The same with ⋯ open: Unassign <name>. */
    @Test fun overflow() = demoScreenShot("todo-assign-overflow", act = { compose.onNodeWithTag("todo-overflow").performClick() }) {
        TodoScreen(Demo.GARDEN, task("Mend the greenhouse door").id)
    }

    /** Mine: Reassign… alone, "assigned by Aroha". */
    @Test fun mine() = demoShot("todo-assign-mine") { TodoScreen(Demo.GARDEN, task("Water the seedlings").id) }

    /** list-swipe-iphone-picker: the people list, Me first. */
    @Test fun picker() = demoScreenShot("todo-assign-picker", act = { compose.onNodeWithTag("todo-btn-to_someone").performClick() }) {
        TodoScreen(Demo.GARDEN, task("Empty the left compost bin").id)
    }

    /** list-swipe-iphone: at rest. */
    @Test fun list() = demoShot("todo-assign-list") { Column(Modifier.padding(16.dp)) { TasksTab(Demo.GARDEN) } }

    /** list-swipe-iphone-me: held a little to the right. */
    @Test fun swipeMe() = demoShot("todo-assign-swipe-me", act = { hold(0.4f) }) { Column(Modifier.padding(16.dp)) { TasksTab(Demo.GARDEN) } }

    /** list-swipe-iphone-else: held further. */
    @Test fun swipeElse() = demoShot("todo-assign-swipe-else", act = { hold(0.75f) }) { Column(Modifier.padding(16.dp)) { TasksTab(Demo.GARDEN) } }

    private fun hold(share: Float) {
        val id = task("Empty the left compost bin").id
        compose.onNodeWithTag("todo-row-$id").performTouchInput {
            down(Offset(left + 10f, centerY))
            moveBy(Offset(width * share / 2, 0f))
            moveBy(Offset(width * share / 2, 0f))
        }
    }
}
