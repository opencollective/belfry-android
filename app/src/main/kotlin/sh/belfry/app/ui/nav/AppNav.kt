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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.shell.ChannelDrawer
import sh.belfry.app.ui.shell.navColumnStays

/**
 * The real [Nav]: navigation-compose behind it. Back only ever pops. [front] is the account the home screen shows, [account]
 * the one of the screen that asks: every route it opens says so ([AccountRoutes]).
 */
class AppNavigator(
    private val controller: NavHostController, private val shell: ShellState,
    private val front: String, private val account: String = front,
) : Nav {
    override fun go(route: String) {
        controller.navigate(AccountRoutes.of(route, account)) { launchSingleTop = true }
    }

    override fun inAccount(id: String): Nav = if (id == account) this else AppNavigator(controller, shell, front, id)

    override fun back() {
        if (controller.previousBackStackEntry != null) controller.popBackStack()
    }

    override fun openChannel(id: String, messageId: String?) {
        // the home screen shows another community: this one's channel opens over what is there
        if (account != front) { go(Routes.chat(id, messageId)); return }
        shell.open(id, messageId)
        controller.popBackStack(Routes.HOME, inclusive = false)
    }

    override fun openChannelRoot() {
        controller.popBackStack(Routes.HOME, inclusive = false)
    }
}

/** The navigation graph: one registration function per owner (see Routes.kt). */
@Composable
fun AppNav(controller: NavHostController, shell: ShellState) {
    androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.shell.LocalShell provides shell) { AppNavBody(controller, shell) }
}

@Composable
private fun AppNavBody(controller: NavHostController, shell: ShellState) {
    val graph: @Composable (Modifier) -> Unit = { m ->
        NavHost(controller, startDestination = Routes.HOME, modifier = m.background(Belfry.colors.bg)) {
            shellRoutes(shell)
            infoRoutes()
            peopleRoutes()
            cardsRoutes()
        }
    }
    // a wide or landscape window keeps the channel list at the left on every screen
    if (navColumnStays()) {
        val nav = LocalNav.current
        val narrow = LocalConfiguration.current.screenWidthDp < 840
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(if (narrow) 280.dp else 320.dp).fillMaxHeight()) {
                ChannelDrawer(
                    shell,
                    sh.belfry.app.ui.shell.DrawerActions(
                        channel = { nav.openChannel(it) },
                        today = { shell.place = ShellState.Place.HOME; nav.openChannelRoot() },
                        place = { p -> shell.place = p; nav.openChannelRoot() },
                        go = nav::go,
                    ),
                    wide = true,
                )
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Belfry.colors.line))
            graph(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        graph(Modifier.fillMaxSize())
    }
}
