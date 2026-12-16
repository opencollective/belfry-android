package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.PersonTodosScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.people.shortName
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Profiles
import sh.belfry.core.model.TodoColumn

/** CH-105: the one To-dos component as a channel's To-dos, the profile's "All to-dos" and one person's column. */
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
        shows(Profiles.where(world, Demo.GARDEN) + " · ")
        compose.onNodeWithTag("conv-todo-row-${t.id}").performScrollTo().performClick()
        assertEquals(Routes.todo(Demo.GARDEN, t.id), nav.went.last())
    }

    @Test fun theProfileEndsWithAllToDos() {
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(tomas) } } }
        compose.onNodeWithTag("profile-todos-all").performScrollTo().performClick()
        assertEquals(Routes.personTodos(tomas), nav.went.last())
    }

    @Test fun onePersonsColumnSaysWhereEachLives() {
        val t = door()
        compose.setContent { BelfryTheme { InDemo { PersonTodosScreen(tomas) } } }
        compose.onNodeWithTag("conv-todos-one").assertExists()
        shows(TodoColumn.ONLY_YOU_SEE)
        assertTrue("no faces row for one person", compose.onAllNodesWithTag("conv-todos-faces").fetchSemanticsNodes().isEmpty())
        shows(Profiles.where(world, Demo.GARDEN) + " · on it since")
        shows(TodoColumn.addFor(world.shortName(tomas)))
        compose.onNodeWithTag("conv-todo-row-${t.id}").performScrollTo().performClick()
        assertEquals(Routes.todo(Demo.GARDEN, t.id), nav.went.last())
    }
}
