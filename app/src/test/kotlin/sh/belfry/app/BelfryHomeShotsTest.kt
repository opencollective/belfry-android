package sh.belfry.app

import org.junit.Test
import sh.belfry.app.ui.belfry.BelfryHomeScreen

/** Pictures of the belfry's homepage (UI-88; board branding/belfry-home-phone). By hand. */
class BelfryHomeShotsTest : DemoShots() {
    private fun loaded() { compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("home-updates"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }

    @Test
    fun steward() = demoShot("belfry-home-steward", act = { loaded() }) { BelfryHomeScreen() }

    @Test
    fun member() {
        kotlinx.coroutines.runBlocking { session.setAdmin(session.me, false) }
        settle()
        demoShot("belfry-home-member", act = { loaded() }) { BelfryHomeScreen() }
    }
}
