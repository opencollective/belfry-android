package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.belfry.BelfryHomeScreen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.PrivacyScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.HomeText

/** The belfry's homepage (UI-88; board branding/belfry-home-phone) and Me › Privacy's switch (§3.2), in the demo. */
class BelfryHomeTest : DemoShots() {
    private fun tagged(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aMemberSeesInviteAndShareAndTheLatest() {
        runBlocking { session.setAdmin(session.me, false) } // the demo's me is a steward
        settle()
        assertFalse(world.isCommunityAdmin)
        compose.setContent { BelfryTheme { InDemo { BelfryHomeScreen() } } }
        compose.waitUntil(5_000) { tagged("home-updates") }
        assertTrue(tagged("home-invite"))
        assertTrue(tagged("home-share"))
        assertFalse("Settings and Console are a steward's", tagged("home-settings"))
        assertTrue(shows(HomeText.LATEST.uppercase()))
        assertTrue("its address and members", shows(" members"))
        assertTrue("kept for next time", session.keptBelfryHome() != null)
    }

    @Test
    fun aStewardSeesSettingsAndConsole() {
        assertTrue("the demo's me", world.isCommunityAdmin)
        compose.setContent { BelfryTheme { InDemo { BelfryHomeScreen() } } }
        compose.waitUntil(5_000) { tagged("home-updates") }
        assertTrue(tagged("home-console"))
        assertFalse(tagged("home-invite"))
        compose.onNodeWithTag("home-settings").performClick()
        assertEquals(Routes.BELFRY_SETTINGS, nav.went.last())
    }

    @Test
    fun channelsOpenFindAChannel() {
        compose.setContent { BelfryTheme { InDemo { BelfryHomeScreen() } } }
        compose.waitUntil(5_000) { tagged("home-updates") }
        compose.onNodeWithTag("home-channels").performScrollTo().performClick()
        assertEquals(Routes.ADD_CHANNEL, nav.went.last())
    }

    @Test
    fun privacyHasTheMostActiveSwitch() {
        compose.setContent { BelfryTheme { InDemo { PrivacyScreen() } } }
        compose.waitForIdle()
        assertTrue(shows(HomeText.PRIVACY_TITLE))
        compose.onNodeWithTag("privacy-most-active").performClick()
        compose.waitUntil(5_000) { !session.keptMostActive() }
        assertEquals(false, runBlocking { session.belfryHome() }.meMostActive)
    }
}
