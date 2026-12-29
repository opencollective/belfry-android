package sh.belfry.app

import org.junit.Test
import org.robolectric.annotation.Config
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState

/** The bar on a narrow phone: no word cut; by hand. */
class NarrowBarShotsTest : DemoShots() {
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun narrow() = demoShot("bar-narrow") { PanesScreen(ShellState(), PlaceChoices(null)) }
}
