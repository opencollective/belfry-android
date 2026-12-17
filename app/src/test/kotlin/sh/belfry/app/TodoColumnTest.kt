package sh.belfry.app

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
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import androidx.compose.ui.test.onAllNodesWithTag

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
        compose.onNodeWithTag("conv-todo-row-${t.id}").performScrollTo().performClick()
        assertEquals(Routes.todo(Demo.GARDEN, t.id), nav.went.last())
    }

}
