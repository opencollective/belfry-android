package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.RequestScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.Joining
import sh.belfry.core.model.requestThread

/** A request to join is a message (docs/join-requests.md; boards home/members-request-post, -open, groups/request-thread), in demo mode. */
class JoiningTest : DemoShots() {
    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        runBlocking { session.members.refreshRequests() }
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    private fun event() = session.members.requests.value.first { it.id == 13 }.event

    @Test fun theRowShowsTheOtherReactionsAndTheReplies() {
        // ONB-89: the rows live on Pending requests (Members has one line)
        show { sh.belfry.app.ui.people.PendingRequestsScreen() }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("request-replies", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1 reply", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("☕ 1", useUnmergedTree = true).assertExists()
        // Lina's chip (a group's request I now see as a member has its own "💬 Reply" chip, ONB-89)
        compose.onNode(androidx.compose.ui.test.hasTestTag("request-replies") and androidx.compose.ui.test.hasText("1 reply")).performClick()
        assertEquals(Routes.request("p:13"), nav.went.last())
    }

    @Test fun theOpenedRequestHasItsThreadAndAReplyBox() {
        show { RequestScreen("p:13") }
        compose.onNodeWithTag("request-thread").assertExists()
        compose.onNodeWithText("Could you fix the café's kiln too?", useUnmergedTree = true).assertExists()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("request-reply-field"))).performTextInput("Welcome, Lina!")
        compose.onNodeWithTag("request-reply-send").performClick()
        compose.waitUntil(10_000) { world.requestThread(event())?.replies?.any { it.text == "Welcome, Lina!" } == true }
    }

    @Test fun aReactionChipTogglesMine() {
        show { RequestScreen("p:13") }
        compose.onNodeWithText("☕ 1", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { world.requestThread(event())?.others?.firstOrNull { it.emoji == "☕" }?.mine == true }
        assertTrue(world.group(Joining.ID) != null)
    }
}
