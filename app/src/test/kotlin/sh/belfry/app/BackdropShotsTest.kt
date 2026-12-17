package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.people.BackdropKindScreen
import sh.belfry.app.ui.people.BackdropScreen
import sh.belfry.app.ui.people.BrandingScreen

/** Pictures of the backdrop (UI-87; boards branding/backdrop-phone, -phone-dark, -row, -kind, -picture, -preview, -live). By hand. */
class BackdropShotsTest : DemoShots() {
    @Test
    fun channel() {
        BackdropFixture.both(session)
        val id = kotlinx.coroutines.runBlocking { session.createChannel("garden", "Seeds, rotas and the shed") }
        settle()
        demoShot("backdrop-channel", act = { compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("backdrop-picture"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }) {
            ChannelScreen(id, onMenu = {})
        }
    }

    @Test
    fun row() {
        BackdropFixture.picture(session)
        demoShot("backdrop-row") { BrandingScreen() }
    }

    @Test
    fun kind() {
        BackdropFixture.picture(session)
        demoShot("backdrop-kind") { BackdropScreen() }
    }

    @Test
    fun picture() {
        BackdropFixture.picture(session)
        demoShot("backdrop-picture") { BackdropKindScreen("picture") }
    }

    @Test
    fun preview() {
        BackdropFixture.picture(session)
        demoShot("backdrop-preview", act = { compose.onNodeWithTag("backdrop-preview").performScrollTo().performClick(); compose.waitForIdle() }) { BackdropKindScreen("picture") }
    }

    @Test
    fun live() = demoShot("backdrop-live") { BackdropKindScreen("live") }
}
