package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** CH-128: "Reachable by e-mail" is one switch; the address and the other options show only while it is on; Save sends it. */
class ReachableByMailTest : DemoShots() {
    private fun shown(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun offHidesTheRestAndIsSaved() {
        started()
        compose.setContent { BelfryTheme { InDemo { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.SETTINGS) } } }
        compose.waitUntil(5_000) { settle(); shown("settings-reachable") }
        assertTrue(shown("settings-address") && shown("settings-forward"))
        compose.onNodeWithTag("settings-reachable").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue("nothing else about e-mail", !shown("settings-address") && !shown("settings-forward"))
        compose.onNodeWithTag("settings-save").performScrollTo().performClick()
        compose.waitUntil(10_000) { settle(); session.mailAlias.infos.value[Demo.GARDEN]?.on == false }
        compose.waitUntil(5_000) { settle(); !world.mailReachable(Demo.GARDEN) }
        assertEquals("what is under it is kept", true, session.mailAlias.infos.value[Demo.GARDEN]?.address?.contains("@"))
    }
}
