package sh.belfry.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.panes.MePlace
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ConflictText
import sh.belfry.core.model.Draft
import sh.belfry.core.model.World
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.outbox.Target

/** Changes that clash (hand-over, 29 Dec 2026): the red !, both versions, and the person keeps one. (At the relay: NewestFirstTest.) */
class ConflictTest : DemoShots() {
    private val name0 get() = world.profiles[session.me]?.name.orEmpty()

    /** My name, changed here to "Samira" and on another device to "Samuel". */
    private fun clash() = clash(session, "Samira", "Samuel")

    @Test fun keepMine() {
        started(); clash()
        compose.setContent { BelfryTheme { InDemo { MePlace() } } }
        compose.onNodeWithTag("conflict-mark").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Your name was changed meanwhile").assertExists()
        compose.onNodeWithText("Samuel").assertExists()
        compose.onNodeWithTag("conflict-mine").performClick()
        waitOrSay("mine is saved, the ! gone", { "outbox ${world.outboxItems.map { it.status to it.error }}" }) {
            world.outboxItems.none { it.kind == 0 } && compose.onAllNodesWithTag("conflict-mark").fetchSemanticsNodes().isEmpty()
        }
        assertEquals("Samira", name0)
        compose.onAllNodesWithTag("conflict-sheet").assertCountEquals(0)
    }

    @Test fun keepTheOther() {
        started(); clash()
        compose.setContent { BelfryTheme { InDemo { MePlace() } } }
        // the row says where; a tap opens the same
        compose.onNodeWithText(ConflictText.ROW).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("conflict-theirs").performClick()
        waitOrSay("the other one, the ! gone", { name0 }) { name0 == "Samuel" && compose.onAllNodesWithTag("conflict-mark").fetchSemanticsNodes().isEmpty() }
        settle()
        assertEquals("nothing is written: theirs is the newest", listOf(session.now() - 600), world.all.filter { it.kind == 0 && it.pubkey == session.me }.map { it.createdAt })
        assertEquals(0, world.outboxItems.count { it.kind == 0 })
    }

    /** Closed without an answer: it stays, on my picture in every place too. */
    @Test fun itStaysUntilAnswered() {
        clash()
        compose.setContent { BelfryTheme { InDemo { PanesScreen(ShellState(), PlaceChoices(null)) } } }
        compose.onNodeWithTag("conflict-dot", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(1, world.outboxItems.count { it.kind == 0 })
    }

    /** The other one says the same by now: a tap on the ! sends mine again, and the ! goes. */
    @Test fun nothingClashesAnyMore() {
        started(); clash(session, "Samira", "Samira")
        compose.setContent { BelfryTheme { InDemo { MePlace() } } }
        compose.onNodeWithTag("conflict-mark").performClick()
        waitOrSay("the ! gone", { "outbox ${world.outboxItems.map { it.status to it.error }}" }) {
            world.outboxItems.none { it.kind == 0 } && compose.onAllNodesWithTag("conflict-mark").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun aChannelsSettings() {
        channelClash(session)
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GARDEN) } } }
        compose.onAllNodesWithTag("settings-failed").assertCountEquals(0)
        compose.onNodeWithTag("conflict-mark").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Maya Okafor changed Posts meanwhile").assertExists()
        compose.onNodeWithText("Keep Maya’s").assertExists()
    }

    companion object {
        fun clash(s: sh.belfry.core.engine.Session, mine: String, other: String, about: Pair<String, String>? = null) = runBlocking {
            val w = s.world.value; val was = w.myProfileJson; val a = w.aboutOf(s.me)
            val theirs = Actions.saveProfile(was, other, about?.second ?: a)
            s.demoConflict(Actions.saveProfile(was, mine, about?.first ?: a), s.signer.sign(EventTemplate(0, theirs.content, emptyList(), s.now() - 600)))
        }

        fun channelClash(s: sh.belfry.core.engine.Session) {
            val tags = listOf(listOf("d", World.WEB_D + Demo.GARDEN), listOf("h", Demo.GARDEN))
            s.demoConflict(Draft(Target.GROUPS, 30078, """{"on":true,"posts":"event"}""", tags, base = """{"on":true}""", authors = listOf(Demo.maya.pubkey)),
                runBlocking { Demo.maya.sign(EventTemplate(30078, """{"on":true,"posts":"thread"}""", tags, s.now() - 600)) })
        }
    }
}
