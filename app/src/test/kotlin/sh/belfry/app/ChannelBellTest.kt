package sh.belfry.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelBell
import sh.belfry.app.ui.chat.bellIcon
import sh.belfry.app.ui.kit.BelfryIcons
import org.junit.Assert.assertEquals
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.push.NotificationSettings
import sh.belfry.core.push.PushLevel

/**
 * CH-61 (board channels/bell-android): the bell opens the "Notify me about #x" sheet. It always draws the stored level
 * (Xavier, 2026-12-07): filled = Everything, outline = when it's for me, struck through = Nothing.
 */
class ChannelBellTest : DemoShots() {
    private fun show(level: PushLevel) {
        runBlocking { session.setNotifications(NotificationSettings.setLevel(Demo.GARDEN, level)) }
        compose.setContent { BelfryTheme { InDemo { ChannelBell(Demo.GARDEN, "garden") } } }
        compose.waitForIdle()
    }

    private fun state(s: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, s)

    @Test fun theBellOpensTheSheetAndNeverTogglesByItself() {
        show(PushLevel.DEFAULT)
        compose.onNodeWithTag("channel-bell").assert(state("When it's for me"))
        compose.onNodeWithTag("channel-bell").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("notify-sheet").assertExists()
        // opening the sheet changed nothing
        compose.onNodeWithTag("channel-bell").assert(state("When it's for me"))
    }

    @Test fun filledForEverything() {
        show(PushLevel.ALL)
        compose.onNodeWithTag("channel-bell").assert(state("Everything"))
    }

    @Test fun struckThroughForNothing() {
        show(PushLevel.OFF)
        compose.onNodeWithTag("channel-bell").assert(state("Nothing"))
    }

    /** Xavier, 2026-12-22: a level picked in the sheet shows on the bell at once, with the sheet still open. */
    @Test fun aNewLevelShowsAtOnce() {
        show(PushLevel.DEFAULT)
        compose.onNodeWithTag("channel-bell").performClick()
        compose.waitForIdle()
        for ((tag, words) in listOf("notify-all" to "Everything", "notify-off" to "Nothing", "notify-default" to "When it's for me")) {
            compose.onNodeWithTag(tag).performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("channel-bell") and state(words)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("notify-sheet").assertExists()
        }
    }

    /** The same when the level is changed somewhere else (the pull-down's own sheet, Notifications). */
    @Test fun aLevelChangedElsewhereShowsAtOnce() {
        show(PushLevel.DEFAULT)
        runBlocking { session.setNotifications(NotificationSettings.setLevel(Demo.GARDEN, PushLevel.OFF)) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("channel-bell") and state("Nothing")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun eachLevelHasItsGlyph() {
        assertEquals(BelfryIcons.BellFilled, bellIcon(PushLevel.ALL))
        assertEquals(BelfryIcons.BellOff, bellIcon(PushLevel.OFF))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.DEFAULT))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.MENTIONS))
        assertEquals(BelfryIcons.Bell, bellIcon(null))
    }
}
