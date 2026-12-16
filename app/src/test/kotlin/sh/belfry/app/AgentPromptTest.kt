package sh.belfry.app

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.AgentPromptScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.net.AgentPromptText

/** My agent's prompt (docs/belfry-agents.md §12; boards home/agent-prompt-*), in the demo (which runs my agents). */
class AgentPromptTest : DemoShots() {
    private val pip get() = Demo.pip.pubkey

    private fun mine() { runBlocking { session.setMyAgent(pip, true) }; settle() }

    @Test
    fun myAgentsProfileHasTheOwnerCardAndNoMessage() {
        mine()
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(pip) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("agent-prompt").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("agent-owner-card").assertExists()
        compose.onNodeWithTag("agent-rename").assertExists()
        assertTrue("an empty prompt asks for one", compose.onAllNodesWithText(AgentPromptText.WRITE).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("profile-message").assertDoesNotExist()
        compose.onNodeWithTag("agent-prompt").performScrollTo().performClick()
        assertEquals(Routes.agentPrompt(pip), nav.went.last())
    }

    @Test
    fun someoneElsesAgentHasNoCard() {
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(Demo.wren.pubkey) } } }
        compose.onNodeWithTag("agent-owner-card").assertDoesNotExist()
    }

    @Test
    fun thePromptIsSavedAndCounted() {
        mine()
        compose.setContent { BelfryTheme { InDemo { AgentPromptScreen(pip) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("agent-prompt-text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("agent-prompt-text"))).performTextReplacement("Keep the garden rota.")
        assertTrue(compose.onAllNodesWithText(AgentPromptText.count(21, 4000)).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("agent-prompt-save").performClick()
        compose.waitUntil(5_000) { session.agentPrompt.known(pip)?.prompt == "Keep the garden rota." }
    }

    @Test
    fun tooLongCannotBeSaved() {
        mine()
        compose.setContent { BelfryTheme { InDemo { AgentPromptScreen(pip) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("agent-prompt-text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("agent-prompt-text"))).performTextReplacement("x".repeat(4002))
        assertTrue(compose.onAllNodesWithText("2 characters too many.").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("agent-prompt-save").assertIsNotEnabled()
    }
}
