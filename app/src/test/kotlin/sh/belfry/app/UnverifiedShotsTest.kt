package sh.belfry.app

import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.chat.UnverifiedScreen
import sh.belfry.core.engine.Demo

/** CH-96 pictures (by hand: `-f shots='*UnverifiedShotsTest*'`): the menu row, the list, an opened e-mail. */
class UnverifiedShotsTest : DemoShots() {
    @Test fun menu() {
        val chat = ChatState(Demo.HELLO).apply { lineOpen = true }
        demoShot("unverified-menu") { ChannelScreen(Demo.HELLO, onMenu = {}, chat = chat) }
    }

    @Test fun list() = demoShot("unverified-list") { UnverifiedScreen(Demo.HELLO) }

    @Test fun thread() {
        val t = world.mailThreads(Demo.HELLO).unverified.first { it.subject.startsWith("Action needed") }
        demoShot("unverified-thread") { ThreadScreen(Demo.HELLO, t.id) }
    }

    @Test fun feed() = demoShot("unverified-feed") { ChannelScreen(Demo.HELLO, onMenu = {}) }
}
