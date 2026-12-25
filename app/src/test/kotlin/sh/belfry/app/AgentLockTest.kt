package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.AgentsRun

/** MSG-110: which lock stands by the name when an agent is among the people. */
class AgentLockTest : DemoShots() {
    private fun locks(run: AgentsRun?): Pair<Int, Int> {
        val conv = "n:" + Demo.pip.pubkey
        Enc3Fixture.install(session, mapOf(conv to DemoShots.NOW - 86_400))
        session.community = session.community.copy(agentsRun = run)
        kotlinx.coroutines.runBlocking { session.settle() }
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(conv) } } }
        compose.waitForIdle()
        fun n(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size
        if (run?.keys?.isEmpty() != true) assertEquals("never the promise", 0, compose.onAllNodesWithText("Only you two can read them.").fetchSemanticsNodes().size)
        return n("enc3-lock") to n("belfry-lock")
    }

    @Test fun runByTheBelfryTheSingleLock() = assertEquals(0 to 1, locks(AgentsRun(setOf(Demo.pip.pubkey))))
    @Test fun aMembersOwnAgentTheDoubleOne() = assertEquals(1 to 0, locks(AgentsRun(emptySet())))
    @Test fun notKnownYetNone() = assertEquals(0 to 0, locks(null))
}
