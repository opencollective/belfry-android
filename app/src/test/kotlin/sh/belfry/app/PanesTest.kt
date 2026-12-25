package sh.belfry.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PanesText
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.app.ui.theme.BelfryTheme

/** The five places over all my communities (Xavier, 2026-12-25): everything first, one by the title or a held tab, each place its own choice. */
class PanesTest : TwoCommunities() {
    private val choices = PlaceChoices(null)
    private fun show(place: Place = Place.MESSAGES, both: Boolean = true) {
        val shell = ShellState().also { it.place = place }
        compose.setContent { BelfryTheme { if (both) InBoth { PanesScreen(shell, choices) } else InDemo { PanesScreen(shell, choices) } } }
        compose.waitForIdle()
    }
    private fun rows() = compose.onAllNodesWithTag("row-community", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun pick(id: String) { compose.onNodeWithTag("community-$id").performClick(); compose.waitForIdle() }

    @Test
    fun everythingFirstThenTheOneChosenFromTheTitle() {
        show()
        compose.onNodeWithText(PanesText.ALL).assertExists()
        assertTrue("rows say their community", rows() > 0)
        compose.onNodeWithText(PanesText.ALL).performClick()
        compose.onNodeWithTag("community-all").assertIsSelected()
        pick(other.accountId)
        compose.onNodeWithText(HILLTOP).assertExists()
        assertEquals("one community: no row says it", 0, rows())
        assertEquals(other.accountId, choices[Place.MESSAGES])
        // another place keeps its own
        compose.onNodeWithTag("place-calendar").performClick()
        compose.onNodeWithText(PanesText.ALL).assertExists()
    }

    @Test
    fun aHeldTabChoosesToo() {
        show(Place.HOME)
        compose.onNodeWithTag("place-messages").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("community-menu").assertExists()
        compose.onNodeWithTag("today").assertExists() // holding doesn't open the place by itself
        pick(session.accountId)
        compose.onNodeWithTag("messages-place").assertExists()
        assertEquals(session.accountId, choices[Place.MESSAGES])
        assertEquals(null, choices[Place.HOME])
    }

    @Test
    fun aRowOpensInItsOwnCommunity() {
        show()
        val conv = other.dms.value.threads.first { it.conv != "n:" + other.me }.conv
        val key = "t:${other.accountId}:$conv"
        compose.onNodeWithTag("messages-list").performScrollToNode(androidx.compose.ui.test.hasAnyDescendant(hasText(HILLTOP)) and hasTestTag("conv-row"))
        compose.onAllNodesWithTag("conv-row").fetchSemanticsNodes().also { assertTrue(key, it.isNotEmpty()) }
        compose.onAllNodes(hasTestTag("conv-row") and hasText(HILLTOP)).onFirst().performClick()
        assertEquals(other.accountId, went.last().first)
    }

    @Test
    fun somethingNewAsksWhichCommunityFirst() {
        show()
        compose.onNodeWithTag("messages-new").performClick()
        compose.onNodeWithText("New message in which community?").assertExists()
        compose.onNodeWithTag("in-community-" + other.accountId).performClick()
        compose.waitForIdle()
        assertEquals(other.accountId to Routes.NEW_CONVERSATION, went.last())
        assertEquals("offered first next time", other.accountId, choices.last)
    }

    @Test
    fun oneChosenIsNotAskedAgain() {
        choices[Place.MESSAGES] = other.accountId
        show()
        compose.onNodeWithTag("messages-new").performClick()
        compose.onAllNodesWithTag("which-community").assertCountEquals(0)
        assertEquals(other.accountId to Routes.NEW_CONVERSATION, went.last())
    }

    @Test
    fun withOneCommunityNoneOfItShows() {
        show(both = false)
        compose.onAllNodesWithTag("place-header").assertCountEquals(0)
        assertEquals(0, rows())
        compose.onNodeWithTag("place-messages").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodesWithTag("community-menu").assertCountEquals(0)
    }

    @Test
    fun aChoiceWhoseAccountIsGoneShowsEverything() {
        choices[Place.MESSAGES] = "gone@nowhere.example"
        show()
        compose.onNodeWithText(PanesText.ALL).assertExists()
    }

    @Test
    fun everyPlaceShowsBoth() {
        show(Place.HOME)
        for (p in listOf("home", "calendar", "contacts", "messages", "town")) {
            compose.onNodeWithTag("place-$p").performClick()
            compose.waitForIdle()
            compose.onNodeWithText(PanesText.ALL).assertExists()
        }
        // Town: a part per community; a channel opens in its own
        compose.onNodeWithTag("town-list").performScrollToNode(hasTestTag("town-of-" + session.accountId))
        compose.onNodeWithTag("town-of-" + session.accountId).assertExists()
    }
}
