package sh.belfry.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** docs/belfry-agents.md §12; the web's AgentPrompt.tsx words. */
class AgentPromptTest {
    @Test fun theCountAndTheOverLine() {
        assertEquals("321 / 4,000", AgentPromptText.count(321, 4000))
        assertNull(AgentPromptText.over("x".repeat(4000), 4000), "4,000 fits")
        assertEquals("1 character too many.", AgentPromptText.over("x".repeat(4001), 4000))
        assertEquals("1,200 characters too many.", AgentPromptText.over("x".repeat(5200), 4000))
        assertNull(AgentPromptText.over("  " + "x".repeat(4000) + "  ", 4000), "counted trimmed")
    }

    @Test fun saveOnlyOnceChangedAndFitting() {
        assertFalse(AgentPromptText.canSave("Keep the rota", "Keep the rota", 4000), "nothing changed")
        assertFalse(AgentPromptText.canSave("Keep the rota  ", "Keep the rota", 4000), "spaces only")
        assertTrue(AgentPromptText.canSave("", "Keep the rota", 4000), "emptying it is a change")
        assertFalse(AgentPromptText.canSave("x".repeat(4001), "", 4000), "too long")
    }

    @Test fun refusalsInFixedWords() {
        assertEquals("Only its owner can change its prompt.", AgentPromptText.WORDS["not_owner"])
        assertEquals("Lou follows it from its next answer. Only you see it.", AgentPromptText.follows("Lou"))
    }
}
