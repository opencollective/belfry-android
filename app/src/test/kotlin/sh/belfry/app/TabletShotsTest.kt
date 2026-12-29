package sh.belfry.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.compose.rememberNavController
import org.junit.Test
import org.robolectric.annotation.Config
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.AppNav
import sh.belfry.app.ui.nav.AppNavigator
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.core.engine.Demo

/** Tablets (Xavier, 2026-11-11: "make it work for tablets as well"): the same APK, the layout follows the window. By hand. */
class TabletShotsTest : DemoShots() {
    private fun wide(name: String, place: ShellState.Place, open: ((AppNavigator) -> Unit)? = null) {
        val shell = ShellState().also { it.place = place }
        lateinit var go: AppNavigator
        shot(name, open?.let { o -> { compose.runOnIdle { o(go) }; compose.waitForIdle() } }) {
            val controller = rememberNavController()
            go = AppNavigator(controller, shell, session.accountId)
            CompositionLocalProvider(LocalNetworkImages provides false) { SessionScope(session, go) { AppNav(controller, shell) } }
        }
    }

    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun messages() = wide("tablet-10-messages", ShellState.Place.MESSAGES) { it.go(Routes.conversation("n:" + Demo.maya.pubkey)) }

    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun today() = wide("tablet-10-today", ShellState.Place.HOME)

    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun calendar() = wide("tablet-10-calendar", ShellState.Place.CALENDAR) { it.go(Routes.event(world.calendar.first { e -> e.groupId.isNotEmpty() }.coord)) }

    @Config(qualifiers = "w960dp-h600dp-land-240dpi")
    @Test fun seven() = wide("tablet-7-groups", ShellState.Place.GROUPS) { it.openChannel(Demo.POD_CLOSED) }

    /** A phone on its side. */
    @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    @Test fun phoneLandscape() = wide("phone-landscape", ShellState.Place.TOWN) { it.openChannel(Demo.GARDEN) }

    /** Upright a tablet of 800 dp is a big phone. */
    @Config(qualifiers = "w800dp-h1280dp-port-240dpi")
    @Test fun portrait() = wide("tablet-10-portrait", ShellState.Place.MESSAGES)
}
