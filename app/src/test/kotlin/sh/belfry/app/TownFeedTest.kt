package sh.belfry.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.panes.AllChannelsScreen
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.townFeed
import sh.belfry.core.model.townFeedChannels
import sh.belfry.core.nostr.EventTemplate

/** Town as one conversation (docs/panes.md): what it mixes, where the field writes, and what it marks as read. */
class TownFeedTest : TwoCommunities() {
    private val choices = PlaceChoices(null)
    private fun show(one: Boolean) {
        if (one) choices[Place.TOWN] = session.accountId
        val shell = ShellState().also { it.place = Place.TOWN }
        compose.setContent { BelfryTheme { InBoth { PanesScreen(shell, choices) } } }
        compose.waitForIdle()
    }
    private fun said(text: String, channel: String, at: Long, vararg tags: List<String>) = Demo.maya.signNow(EventTemplate(9, text, listOf(listOf("h", channel)) + tags, at))
    private fun mark(channel: String) = session.readState.value.c[channel] ?: 0L

    @Test
    fun theTownsChannelsAreOneConversationNewestLast() {
        val feed = world.townFeed(world.townFeedChannels(), 200)
        assertTrue("several channels", feed.map { it.channel.id }.toSet().size > 1)
        assertEquals(feed.map { it.m.at }.sorted(), feed.map { it.m.at })
        assertEquals("the newest ones", feed.takeLast(3).map { it.m.id }, world.townFeed(world.townFeedChannels(), 3).map { it.m.id })
        assertTrue("never a group's, an event's or the charter's", feed.all { s -> world.townFeedChannels().any { it.id == s.channel.id } })
    }

    @Test
    fun severalTownsSayTheirCommunityAndWritingAsksWhich() {
        show(one = false)
        compose.onAllNodesWithTag("row-community", useUnmergedTree = true).onFirst().assertExists()
        compose.onAllNodesWithTag("composer-box").assertCountEquals(0)
        compose.onNodeWithTag("town-write").performClick()
        compose.onNodeWithTag("in-community-" + other.accountId).performClick()
        compose.waitForIdle()
        assertEquals(other.accountId to "<channel:general>", went.last())
    }

    @Test
    fun oneTownWritesInItsTownSquareOrInTheChannelChosen() {
        show(one = true)
        compose.onNodeWithText("Message Town square").assertExists()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("composer-box"))).performTextInput("From the feed")
        compose.onNodeWithTag("composer-send").performClick()
        compose.waitUntil(10_000) { settle(); world.messages(Demo.GENERAL).any { it.text == "From the feed" } }
        assertEquals("only this community", 0, other.world.value.messages(Demo.GENERAL).count { it.text == "From the feed" })
        val garden = world.townFeedChannels().first { it.id != "general" }
        compose.onNodeWithTag("town-chip-" + garden.id).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Message #${garden.name}").assertExists()
        // the picked one tapped again goes back to All
        compose.onNodeWithTag("town-chip-" + garden.id).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("town-feed").assertExists()
    }

    @Test
    fun openingTownReadsOnlyWhatStoodOnShow() {
        val now = session.now()
        val ch = world.townFeedChannels().first { it.id != "general" }.id
        // one that names me, long ago in the feed; then many; the newest ones are what the screen shows
        session.demoAddEvents(listOf(said("Alex, can you?", ch, now - 3000, listOf("p", session.me))) + (1..40).map { said("line $it\\nand its second line", ch, now - 2900 + it) })
        val before = mark(ch)
        show(one = true)
        compose.mainClock.advanceTimeBy(600)
        assertEquals("not at once", before, mark(ch))
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals("up to just before the one that names me: it wasn't on show", now - 3001, mark(ch))
        assertTrue("the other channels stay as they were read", world.townFeedChannels().filter { it.id != ch }.all { mark(it.id) <= world.messages(it.id).maxOf { m -> m.ev.createdAt } })
    }

    @Test
    fun allChannelsHasBothCommunities() {
        compose.setContent { BelfryTheme { InBoth { AllChannelsScreen() } } }
        compose.waitForIdle()
        compose.onNodeWithTag("town-of-" + other.accountId).assertExists()
        compose.onAllNodesWithTag("drawer-row-general").onFirst().performClick()
        assertEquals("<channel:general>", went.last().second)
    }
}
