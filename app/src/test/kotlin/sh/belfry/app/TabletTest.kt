package sh.belfry.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.AppNav
import sh.belfry.app.ui.nav.AppNavigator
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** A wide window: the lists at the left, what they open beside them, one over the other (docs/panes.md, rule 3). */
class TabletTest : DemoShots() {
    private lateinit var controller: NavHostController
    private lateinit var go: AppNavigator
    private val shell = ShellState().also { it.place = ShellState.Place.MESSAGES }

    private fun show() {
        compose.setContent {
            controller = rememberNavController()
            go = AppNavigator(controller, shell, session.accountId)
            BelfryTheme { CompositionLocalProvider(LocalNetworkImages provides false) { SessionScope(session, go) { AppNav(controller, shell) } } }
        }
        compose.waitForIdle()
    }
    private fun act(what: () -> Unit) { compose.runOnIdle(what); compose.waitForIdle() }
    private fun here(tag: String, n: Int) = compose.onAllNodesWithTag(tag).assertCountEquals(n)

    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun theListStaysBesideWhatItOpens() {
        show()
        here("lists", 1); here("nothing-open", 1); here("messages-place", 1)
        act { go.go(Routes.conversation("n:" + Demo.lena.pubkey)) }
        here("messages-place", 1); here("nothing-open", 0)
        val list = compose.onNodeWithTag("messages-place").fetchSemanticsNode().boundsInRoot
        val open = compose.onAllNodes(hasTestTag("one-header")).fetchSemanticsNodes().single().boundsInRoot
        assertEquals("beside it", true, open.left >= list.right)
        // another over it, the same one again adds nothing, and ‹ shows the one before
        act { go.openChannel(Demo.GARDEN) }
        act { go.openChannel(Demo.GARDEN) }
        act { go.back() }
        assertEquals("n:" + Demo.lena.pubkey, controller.currentBackStackEntry?.arguments?.getString("conv"))
        act { go.back() }
        here("nothing-open", 1)
        act { go.back() }
        here("messages-place", 1)
    }

    /** From the very first frame the places stand once, at the left. */
    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun neverTwice() {
        compose.mainClock.autoAdvance = false
        show()
        here("messages-place", 1)
    }

    @Config(qualifiers = "w411dp-h891dp-port-420dpi")
    @Test fun aPhoneHasOneAtATime() {
        show()
        here("lists", 0); here("messages-place", 1)
        act { go.openChannel(Demo.GARDEN) }
        here("messages-place", 0)
    }
}
