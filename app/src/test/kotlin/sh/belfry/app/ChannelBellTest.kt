package sh.belfry.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
    private fun show(settings: NotificationSettings) {
        compose.setContent { BelfryTheme { InDemo { ChannelBell(Demo.GARDEN, "garden", initial = settings) } } }
        compose.waitForIdle()
    }

    private fun state(s: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, s)

    @Test fun theBellOpensTheSheetAndNeverTogglesByItself() {
        show(NotificationSettings())
        compose.onNodeWithTag("channel-bell").assert(state("When it's for me"))
        compose.onNodeWithTag("channel-bell").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("notify-sheet").assertExists()
        // opening the sheet changed nothing
        compose.onNodeWithTag("channel-bell").assert(state("When it's for me"))
    }

    @Test fun filledForEverything() {
        show(NotificationSettings(channels = mapOf(Demo.GARDEN to PushLevel.ALL)))
        compose.onNodeWithTag("channel-bell").assert(state("Everything"))
    }

    @Test fun struckThroughForNothing() {
        show(NotificationSettings(channels = mapOf(Demo.GARDEN to PushLevel.OFF)))
        compose.onNodeWithTag("channel-bell").assert(state("Nothing"))
    }

    @Test fun eachLevelHasItsGlyph() {
        assertEquals(BelfryIcons.BellFilled, bellIcon(PushLevel.ALL))
        assertEquals(BelfryIcons.BellOff, bellIcon(PushLevel.OFF))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.DEFAULT))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.MENTIONS))
        assertEquals(BelfryIcons.Bell, bellIcon(null))
    }
}
