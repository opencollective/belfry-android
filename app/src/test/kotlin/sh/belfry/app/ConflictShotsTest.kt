package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.panes.MePlace
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.core.engine.Demo

/** Pictures of changes that clash; by hand. */
class ConflictShotsTest : DemoShots() {
    private val tap = { compose.onNodeWithTag("conflict-mark").performClick(); compose.waitForIdle() }
    private val mine = "I keep the bees behind the hall, and the tools for whoever wants to help with them."
    private val other = "I keep the bees on the roof, and the tools for whoever wants to help with them."

    @Test fun name() { ConflictTest.clash(session, "Samira", "Samuel"); demoScreenShot("conflict-name", tap) { MePlace() } }
    @Test fun several() { ConflictTest.clash(session, "Samira", "Samuel", mine to other); demoScreenShot("conflict-several", tap) { MePlace() } }
    @Test fun channel() { ConflictTest.channelClash(session); demoScreenShot("conflict-channel", tap) { ChannelScreen(Demo.GARDEN) } }
    @Test fun me() { ConflictTest.clash(session, "Samira", "Samuel"); demoShot("conflict-me") { MePlace() } }
    @Test fun today() { ConflictTest.clash(session, "Samira", "Samuel"); demoShot("conflict-today") { PanesScreen(ShellState(), PlaceChoices(null)) } }
}
