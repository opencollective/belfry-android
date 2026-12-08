package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.typing.TypingPlace

/** Messages: All · Agents (boards messages/filter-*), the Agent chip, "writing…" in the list (messages/writing-list); demo mode. */
class MessagesFilterTest : DemoShots() {
    private val wrenConv get() = "n:" + Demo.wren.pubkey

    private fun show() {
        compose.setContent { BelfryTheme { InDemo { MessagesScreen() } } }
        compose.waitForIdle()
    }

    private fun none(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    /** The demo has no conversation with an agent and I have no agent: what an agent is, and Add an agent. */
    @Test fun agentsWithNoneSaysWhatAnAgentIs() {
        show()
        compose.onNodeWithTag("notes-row").assertExists()
        compose.onNodeWithTag("messages-filter-agents").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("No agents yet", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("like Claude or ChatGPT, that joins", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("messages-add-agent").assertExists()
        // Notes to myself and the other conversations step aside
        compose.onNodeWithTag("notes-row").assertDoesNotExist()
        assertTrue(none(world.displayName(Demo.maya.pubkey)))
        compose.onNodeWithTag("messages-filter-all").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("notes-row").assertExists()
        assertTrue(none("No agents yet"))
    }

    /** With a conversation with an agent: only it under Agents, with the Agent chip, and Add an agent at the end. */
    @Test fun agentsShowsOnlyConversationsWithAgents() {
        runBlocking { session.sendDm(wrenConv, "Can you check the pantry list?") }
        val wren = world.displayName(Demo.wren.pubkey)
        val maya = world.displayName(Demo.maya.pubkey)
        show()
        // every filter: the agent's row carries the chip, a person's doesn't
        compose.onNodeWithText(wren, useUnmergedTree = true).assertExists()
        assertEquals("only the conversation with Wren is with an agent", 1, compose.onAllNodesWithTag("agent-chip", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(!none(maya))
        compose.onNodeWithTag("messages-filter-agents").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(wren, useUnmergedTree = true).assertExists()
        assertTrue(none(maya))
        assertTrue(none("No agents yet"))
        compose.onNodeWithTag("messages-add-agent").assertExists()
    }

    /** A one-to-one row says "writing…"; a group's row says who. */
    @Test fun theListSaysWhoWrites() {
        val trio = MailThreads.nostrConv(Demo.tomas.pubkey, listOf(Demo.lena.pubkey, session.me), session.me)
        session.showTyping(TypingPlace.dm(trio), Demo.lena.pubkey)
        show()
        val first = sh.belfry.core.typing.Typing.firstName(world.displayName(Demo.lena.pubkey))
        compose.onNodeWithText("$first is writing…", useUnmergedTree = true).assertExists()
    }
}
