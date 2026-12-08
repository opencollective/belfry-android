package sh.belfry.app

import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions

/** Pictures of CH-100: a public channel's header line (short and long address). By hand only. */
class PublicHeaderShotsTest : DemoShots() {
    private fun public(slug: String) {
        runBlocking { session.send(Actions.setWebPage(Demo.HELLO, true, slug, "public")) }
        compose.waitUntil(10_000) { world.isPublicChannel(world.group(Demo.HELLO)) }
        compose.waitForIdle()
    }

    @Test fun short() = demoShot("header-public", act = { public("hello") }) { ChannelScreen(Demo.HELLO, onMenu = {}) }
    @Test fun long() = demoShot("header-public-long", act = { public("riverside-commons-front-desk-and-questions") }) { ChannelScreen(Demo.HELLO, onMenu = {}) }
    @Test fun members() = demoShot("header-members") { ChannelScreen(Demo.HELLO, onMenu = {}) }
}
