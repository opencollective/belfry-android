package sh.belfry.app

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.MembersScreen
import sh.belfry.app.ui.people.RequestScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.waitingReqs

/**
 * Requests to join as rows (UI-78, ONB-84; Home canvas "Accept / Decline are instant": home/members-request-post, -open,
 * -swipe, -undo, home/members-accepted, home/members-vouch-who, groups/request-post), in demo mode (I'm a steward).
 */
class RequestsTest : DemoShots() {
    private val lina = "Lina Moreau"

    private fun show(wait: Boolean = true, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
        if (wait) compose.waitUntil(10_000) { compose.onAllNodesWithTag("requests-title").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithTag("request-screen").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waiting(): Int = world.waitingReqs(session.members.requests.value, session.members.agentRequests.value, session.members.membership.value, session.community.name, session.members.hiddenKeys()).size

    private fun linaRow() = compose.onNode(hasTestTag("request-p:13") and hasAnyDescendant(hasText(lina)), useUnmergedTree = true)

    @Test fun theListHasNoButtonsAndARowOpensTheRequest() {
        show { MembersScreen() }
        compose.onNodeWithText("Waiting for you · ${waiting()}", useUnmergedTree = true).assertExists()
        assertTrue(compose.onAllNodesWithText("Accept", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Vouch", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Asks to join ${session.community.name}", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        linaRow().performClick()
        assertEquals(Routes.request("p:13"), nav.went.last())
    }

    @Test fun theOpenedRequestHasAcceptAndDecline() {
        runBlocking { session.members.refreshRequests() }
        show { RequestScreen("p:13") }
        compose.onNodeWithText("Request").assertExists()
        compose.onNodeWithText("to join ${session.community.name}").assertExists()
        compose.onNodeWithText("@lina · lina.moreau@example.org", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("request-accept").assertExists()
        compose.onNodeWithTag("request-decline").performClick()
        compose.waitUntil(5_000) { session.members.held.value.any { it.key == "p:13" } }
        assertEquals("$lina declined", session.members.held.value.single().line)
        assertEquals("<back>", nav.went.last())
    }

    @Test fun aSwipeRightAcceptsWithUndo() {
        show { MembersScreen() }
        val n = waiting()
        linaRow().performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitUntil(5_000) { session.members.held.value.any { it.key == "p:13" } }
        // at once: gone from Waiting for you, in the list "Accepted by you" with no mark, the Undo bar
        compose.onNodeWithTag("undo-bar").assertExists()
        compose.onNodeWithText("$lina accepted", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Undo · ", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Waiting for you · ${n - 1}", useUnmergedTree = true).assertExists()
        // (the row is in the list at its alphabetical place, maybe below the fold of the lazy list)
        val a = session.members.acceptedHere(null, emptySet()).single()
        assertEquals(lina, a.name)
        assertEquals(sh.belfry.core.model.AcceptedMark.NONE, session.members.acceptedMark(a))
        // Undo: the request is back, nothing was sent
        compose.onNodeWithTag("undo-button", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { session.members.held.value.isEmpty() }
        compose.onNodeWithText("Waiting for you · $n", useUnmergedTree = true).assertExists()
        assertTrue(session.members.acceptedHere(null, emptySet()).isEmpty())
        assertTrue(session.members.requests.value.any { it.id == 13 })
    }

    @Test fun theLongPressMenuAnswersToo() {
        show { MembersScreen() }
        linaRow().performTouchInput { longClick() }
        compose.onNodeWithTag("request-p:13-decline").assertExists()
        compose.onNodeWithTag("request-p:13-accept").performClick()
        compose.waitUntil(5_000) { session.members.held.value.any { it.key == "p:13" } }
        session.members.flushHeld()
        compose.waitUntil(5_000) { session.members.held.value.isEmpty() && session.members.requests.value.none { it.id == 13 } }
    }

    @Test fun theVouchChipShowsWhoOnALongPress() {
        show { MembersScreen() }
        // Lena Fischer has one vouch: "👍 1"; a long press opens who (the belfry has not said who yet in the demo)
        val chip = compose.onAllNodes(hasTestTag("vouch-chip") and hasText("👍 1"), useUnmergedTree = true).onFirst()
        chip.performTouchInput { longClick() }
        compose.onNodeWithTag("vouch-who").assertExists()
        compose.onNodeWithText("👍 1 vouch", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("👍 Vouch too", useUnmergedTree = true).assertExists()
    }

    @Test fun aGroupsRequestIsTheSameRow() {
        makeMeStewardOf(Demo.TOOLS)
        show(wait = false) { ChannelPlaceScreen(Demo.TOOLS, ChannelPlaceKey.MEMBERS) }
        val tag = "request-g:${Demo.TOOLS}:${Demo.lena.pubkey}"
        compose.onNodeWithTag(tag).assertExists()
        assertTrue(compose.onAllNodesWithTag("request-accept").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(tag).performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitUntil(5_000) { session.members.held.value.isNotEmpty() }
        compose.onNodeWithTag("accepted-row").assertExists()
        session.members.flushHeld()
        compose.waitUntil(10_000) { settle(); world.group(Demo.TOOLS)!!.applications.isEmpty() }
        assertTrue(Demo.lena.pubkey in world.group(Demo.TOOLS)!!.members)
    }
}
