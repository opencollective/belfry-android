package sh.belfry.app

import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.people.AgentPromptScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.core.engine.Demo

/**
 * Pictures of my agent's prompt (boards home/agent-prompt, -empty, -edit, -long; docs/belfry-agents.md §12). Taken by hand:
 * `gh workflow run ci.yml --ref <branch> -f shots='*AgentPromptShots*'`.
 */
class AgentPromptShotsTest : DemoShots() {
    private val pip get() = Demo.pip.pubkey
    private val PROMPT = "Keep the garden rota. Every Sunday evening, post who waters on which day in #garden, and remind " +
        "each person the evening before their shift. When someone swaps, update the rota and thank them.\n\n" +
        "Be short and warm. Never promise anything for the belfry's stewards."

    private fun mine(prompt: String?) {
        runBlocking {
            session.setMyAgent(pip, true)
            if (prompt != null) session.agentPrompt.save(pip, prompt)
        }
        settle()
    }

    @Test fun profileEmpty() { mine(null); demoShot("agent-prompt-profile-empty") { ProfileScreen(pip) } }

    @Test fun profile() { mine(PROMPT); demoShot("agent-prompt-profile") { ProfileScreen(pip) } }

    @Test fun screenEmpty() { mine(null); demoShot("agent-prompt-screen-empty") { AgentPromptScreen(pip) } }

    @Test fun screen() { mine(PROMPT); demoShot("agent-prompt-screen") { AgentPromptScreen(pip) } }
}
