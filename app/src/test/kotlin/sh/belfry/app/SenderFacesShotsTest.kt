package sh.belfry.app

import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.chat.UnverifiedScreen
import sh.belfry.core.engine.Demo

/** CH-99 pictures (by hand: `-f shots='*SenderFaces*'`): the sender's face on every e-mail row, card and thread header. */
class SenderFacesShotsTest : DemoShots() {
    @Test fun emails() = demoShot("sender-faces-emails") { EmailsScreen(Demo.HELLO) }
    @Test fun feed() = demoShot("sender-faces-feed") { ChannelScreen(Demo.HELLO, onMenu = {}) }
    @Test fun thread() {
        val t = world.mailThreads(Demo.HELLO).shown.first()
        demoShot("sender-faces-thread") { ThreadScreen(Demo.HELLO, t.id) }
    }
    @Test fun unverified() = demoShot("sender-faces-unverified") { UnverifiedScreen(Demo.HELLO) }
}
