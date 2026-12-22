package sh.belfry.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.myTopEmojis
import sh.belfry.app.ui.nav.Routes
import sh.belfry.core.engine.Demo

/** CH-85 / CH-86 in a channel (Channels canvas v30, channels/activity-*): runs folded from four, reactions on activity lines, the hold menu. */
class ActivityRunsTest : DemoShots() {
    private val F = ActivityRunsFixture
    private val TOMAS = "Tomás marked 4 to-dos done"
    private val MAYA = "Maya made 4 to-dos"
    private val ARoHA = "Aroha made a to-do: Sharpen the big shears"

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun has(text: String, substring: Boolean = false) = compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun channel() {
        F.add(session)
        demoShot("activity-runs-test") { ChannelScreen(F.G, onMenu = {}) }
    }

    @Test fun fourOrMoreFoldAndFewerStayPlain() {
        channel()
        assertTrue(has(TOMAS))
        assertTrue(has(MAYA))
        // two folded runs, each with its caret at the start; no line of theirs shows by itself
        assertEquals(2, count("run-caret-folded"))
        assertEquals(0, count("run-lines"))
        assertFalse(has("Tomás marked Plant the garlic done"))
        // Aroha's one line stays a plain line
        assertTrue(has(ARoHA))
        // folded: Tomás's lines' reactions added up, read-only
        assertTrue(compose.onAllNodes(hasContentDescription("🎉 2, yours among them"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasContentDescription("👏 1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasContentDescription("👍 1, yours among them"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun theLineOpensAndFoldsAndEachLineOpensItsToDo() {
        channel()
        compose.onNodeWithText(TOMAS).performClick()
        compose.waitForIdle()
        assertEquals(1, count("run-caret-open"))
        assertEquals(4, count("run-item"))
        for (t in ActivityRunsFixture.TITLES) assertTrue(t, has(t, substring = true))
        // opened, each line has its own chips (🎉 2 👏 1 on the first, 👍 1 on the third), plus Aroha's plain line's 🎉
        assertEquals(4, count("line-chip"))
        assertEquals(3, compose.onAllNodes(hasTestTag("line-chip") and hasAnyAncestor(hasTestTag("run-lines")), useUnmergedTree = true).fetchSemanticsNodes().size)
        // a line opens its to-do
        compose.onNodeWithText("Weed the herb bed", substring = true).performClick()
        assertTrue(nav.went.toString(), Routes.todo(F.G, F.todos[2].id) in nav.went)
        // the line again folds it
        compose.onNodeWithText(TOMAS).performClick()
        compose.waitForIdle()
        assertEquals(0, count("run-lines"))
        assertEquals(2, count("run-caret-folded"))
    }

    @Test fun anOpenRunFoldsAgainWhenTheChannelIsLeft() {
        F.add(session)
        var here by mutableStateOf(F.G)
        demoShot("activity-runs-leave") { ChannelScreen(here, onMenu = {}) }
        compose.onNodeWithText(TOMAS).performClick()
        compose.waitForIdle()
        assertEquals(1, count("run-caret-open"))
        here = Demo.GENERAL
        compose.waitForIdle()
        here = F.G
        compose.waitForIdle()
        assertEquals(0, count("run-caret-open"))
        assertEquals(2, count("run-caret-folded"))
    }

    @Test fun aTapOnALinesChipTakesMineBack() {
        started()
        channel()
        compose.onNodeWithText(TOMAS).performClick()
        compose.waitForIdle()
        val line = F.done[2].id
        assertTrue(world.reactionsOf(F.G, line).single().mine != null)
        compose.onNode(hasText("👍") and hasAnyAncestor(hasTestTag("line-reactions")), useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { settle(); world.reactionsOf(F.G, line).isEmpty() }
        // taken back with a kind 5 naming my reaction, k 7 (SPEC 8)
        assertTrue(world.all.any { it.kind == 5 && it.pubkey == session.me && it.tags.any { t -> t == listOf("k", "7") } })
    }

    @Test fun holdingALineOpensItsMenuAndAReactionGoesToItsEvent() {
        started()
        channel()
        compose.onNodeWithText(ARoHA).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("line-menu").assertExists()
        for (t in listOf("Open the to-do", "Reply", "Copy link")) assertTrue(t, has(t))
        val e = myTopEmojis(world, 5).first { it != "🎉" }
        compose.onNode(hasText(e) and hasAnyAncestor(hasTestTag("line-menu")), useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { settle(); world.reactionsOf(F.G, F.shears.id).any { it.emoji == e && it.mine != null } }
        // the wire: kind 7, h, e = the line's event, p = its author, k = its kind (a message reaction's shape)
        val r = world.all.last { it.kind == 7 && it.pubkey == session.me && it.content == e }
        assertEquals(listOf(listOf("h", F.G), listOf("e", F.shears.id), listOf("p", Demo.aroha.pubkey), listOf("k", "2100")), r.tags.take(4))
        assertEquals(0, compose.onAllNodesWithTag("line-menu").fetchSemanticsNodes().size)
    }

    @Test fun theMenusRows() {
        channel()
        compose.onNodeWithText(ARoHA).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("line-copy-link").performClick()
        compose.waitForIdle()
        assertTrue(has("Copied"))
        compose.onNodeWithTag("line-open").performClick()
        compose.waitForIdle()
        assertTrue(nav.went.toString(), Routes.todo(F.G, F.shears.id) in nav.went)
        // Reply: the channel's composer, naming the line's author
        compose.onNodeWithText(ARoHA).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("line-reply").performClick()
        compose.waitForIdle()
        assertTrue(has("@Aroha Ngata", substring = true))
    }

    @Test fun holdingALineInsideAnOpenRun() {
        channel()
        compose.onNodeWithText(TOMAS).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Fill the rain barrel", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("line-menu").assertExists()
        assertTrue(has("Fill the rain barrel", substring = true))
    }

    /** Given to everybody or to a person: the line says to whom (vectors/activity.json). Everybody's waits for me: it starts open, over its card. */
    @Test fun whoAToDoWasGivenTo() {
        F.gave(session)
        demoShot("activity-gave-test") { ChannelScreen(F.G, onMenu = {}) }
        assertTrue(has("Maya gave Fix the gate latch to Sam"))
        compose.onNodeWithText("Maya gave a to-do to everybody").performClick()
        compose.waitUntil(5_000) { has("Maya gave Read the new house rules to everybody") }
    }

    /** Four or more joins in a row are one line; opened, each has its own. */
    @Test fun joinsFold() {
        F.joined(session)
        demoShot("activity-joins-test") { ChannelScreen(F.G, onMenu = {}) }
        assertFalse(has("Noor joined as", substring = true))
        compose.onNodeWithText("5 people joined").performClick()
        compose.waitForIdle()
        for (n in F.JOINED) assertTrue(n, has("$n joined as a guest, invited by Maya", substring = true))
        compose.onNodeWithText("5 people joined").performClick()
        compose.waitForIdle()
        assertEquals(0, count("run-lines"))
    }
}
