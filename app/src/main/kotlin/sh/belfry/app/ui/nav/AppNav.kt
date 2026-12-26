package sh.belfry.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import sh.belfry.app.ui.cards.cardsRoutes
import sh.belfry.app.ui.info.infoRoutes
import sh.belfry.app.ui.people.peopleRoutes
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.shellRoutes
import sh.belfry.app.ui.theme.Belfry

/**
 * The real [Nav]: navigation-compose behind it. Back only ever pops. [account] is the one of the screen
 * that asks: every route it opens says so ([AccountRoutes]).
 */
class AppNavigator(
    private val controller: NavHostController, private val shell: ShellState,
    private val account: String,
) : Nav {
    override fun go(route: String) {
        controller.navigate(AccountRoutes.of(route, account)) { launchSingleTop = true }
    }

    override fun inAccount(id: String): Nav = if (id == account) this else AppNavigator(controller, shell, id)

    override fun back() {
        if (controller.previousBackStackEntry != null) controller.popBackStack()
    }

    // the home shows places, never one channel: a channel of any community opens over what is there
    override fun openChannel(id: String, messageId: String?) = go(Routes.chat(id, messageId))

    override fun openChannelRoot() {
        controller.popBackStack(Routes.HOME, inclusive = false)
    }
}

private const val SLIDE_MS = 250

/** The navigation graph: one registration function per owner (see Routes.kt). */
@Composable
fun AppNav(controller: NavHostController, shell: ShellState) {
    androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.shell.LocalShell provides shell) { AppNavBody(controller, shell) }
}

@Composable
private fun AppNavBody(controller: NavHostController, shell: ShellState) {
    // the places' menu is the home's own (a bar, or a rail beside a wide window)
    // Xavier, 2026-12-26: a screen comes in from the right and goes back there (the library's own default is a fade)
    val move = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(SLIDE_MS)
    NavHost(
        controller, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize().background(Belfry.colors.bg),
        enterTransition = { androidx.compose.animation.slideInHorizontally(move) { it } },
        exitTransition = { androidx.compose.animation.slideOutHorizontally(move) { -it / 4 } },
        popEnterTransition = { androidx.compose.animation.slideInHorizontally(move) { -it / 4 } },
        popExitTransition = { androidx.compose.animation.slideOutHorizontally(move) { it } },
    ) {
        shellRoutes(shell)
        infoRoutes()
        peopleRoutes()
        cardsRoutes()
    }
}
