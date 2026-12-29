package sh.belfry.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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
        val to = AccountRoutes.of(route, account)
        if (!shell.beside) { controller.navigate(to) { launchSingleTop = true }; return }
        // beside the list the next one lies over the one that is open, and ‹ shows that again (docs/panes.md rule 3)
        if (controller.currentBackStackEntry?.savedStateHandle?.get<String>(HERE) == to) return
        controller.navigate(to)
        controller.currentBackStackEntry?.savedStateHandle?.set(HERE, to)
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
private const val HERE = "belfry:route"
/** From this width the lists stand at the left and what they open beside them (PLAN: two panes; no third one, a known limit). */
const val BESIDE_DP = 840
private const val LISTS_DP = 440

/** The navigation graph: one registration function per owner (see Routes.kt). */
@Composable
fun AppNav(controller: NavHostController, shell: ShellState) {
    androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.shell.LocalShell provides shell) { AppNavBody(controller, shell) }
}

@Composable
private fun AppNavBody(controller: NavHostController, shell: ShellState) {
    // the places' menu is the home's own (a bar, or a rail beside a wide window)
    // Xavier, 2026-12-26: a screen comes in from the right and goes back there (the library's own default is a fade)
    val beside = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= BESIDE_DP
    // known before the home is drawn below: else the places stood there twice for a frame
    if (shell.beside != beside) shell.beside = beside
    val move = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(SLIDE_MS)
    androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(Belfry.colors.bg)) {
    if (beside) {
        androidx.compose.foundation.layout.Box(Modifier.width(LISTS_DP.dp).fillMaxHeight().testTag("lists")) { sh.belfry.app.ui.panes.PanesScreen(shell) }
        androidx.compose.foundation.layout.Box(Modifier.width(1.dp).fillMaxHeight().background(Belfry.colors.line))
    }
    NavHost(
        controller, startDestination = Routes.HOME, modifier = Modifier.weight(1f).fillMaxHeight().background(Belfry.colors.bg),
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
}
