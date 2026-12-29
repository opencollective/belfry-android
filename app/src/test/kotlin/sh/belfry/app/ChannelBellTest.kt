package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelMenu
import sh.belfry.app.ui.chat.bellIcon
import sh.belfry.app.ui.kit.BelfryIcons
import org.junit.Assert.assertEquals
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.push.NotificationSettings
import sh.belfry.core.push.PushLevel

/** The menu's Notifications row draws the stored level (Xavier, 2026-12-07 and 22) and opens the sheet. */
class ChannelBellTest : DemoShots() {
    @Test fun theRowFollowsTheLevel() {
        runBlocking { session.setNotifications(NotificationSettings.setLevel(Demo.GARDEN, PushLevel.DEFAULT)) }
        compose.setContent { BelfryTheme { InDemo { ChannelMenu(Demo.GARDEN, NOW) } } }
        compose.onNodeWithTag("pd-notifications").performScrollTo().performClick()
        compose.onNodeWithTag("notify-sheet").assertExists()
        for ((tag, words) in listOf("notify-all" to "Everything", "notify-off" to "Nothing", "notify-default" to "For me")) {
            compose.onNodeWithTag(tag).performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("pd-notifications") and hasText(words)).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun eachLevelHasItsGlyph() {
        assertEquals(BelfryIcons.BellFilled, bellIcon(PushLevel.ALL))
        assertEquals(BelfryIcons.BellOff, bellIcon(PushLevel.OFF))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.DEFAULT))
        assertEquals(BelfryIcons.Bell, bellIcon(PushLevel.MENTIONS))
        assertEquals(BelfryIcons.Bell, bellIcon(null))
    }
}
