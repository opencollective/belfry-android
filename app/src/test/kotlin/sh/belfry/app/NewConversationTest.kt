package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.NewConversationScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.NewConversation

/** New message as the iPhone's (iOS f3b3207, Xavier 2026-12-08): Recent (at most 5), then every member; typing filters. */
class NewConversationTest : DemoShots() {
    private fun show() {
        compose.setContent { BelfryTheme { InDemo { NewConversationScreen() } } }
        compose.waitForIdle()
    }

    @Test fun recentThenEveryMember() {
        show()
        val lists = NewConversation.lists(world, session.dms.value.threads, emptyList())
        assertTrue("the demo has one-to-one conversations", lists.recent.isNotEmpty())
        assertTrue(lists.recent.size <= NewConversation.RECENT)
        assertTrue("no one twice in Recent", lists.recent.map { it.pubkey }.toSet().size == lists.recent.size)
        assertTrue("never me", (lists.agents + lists.recent + lists.members).none { it.pubkey == world.me })
        compose.onNodeWithText("Recent").assertExists()
        compose.onNodeWithText("Members").assertExists()
        compose.onNodeWithText("Next").assertExists()
        // typing a name: Recent goes, the members that match stay
        val one = lists.members.first()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and (hasTestTag("new-to") or hasAnyAncestor(hasTestTag("new-to")))).performTextInput(one.name.take(3))
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Recent").fetchSemanticsNodes().isEmpty())
        compose.onNode(androidx.compose.ui.test.hasText(one.name) and hasAnyAncestor(hasTestTag("new-members")), useUnmergedTree = true).assertExists()
    }
}
