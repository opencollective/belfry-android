package sh.belfry.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import sh.belfry.app.ui.nav.screen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.kit.KitGallery
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.optArg
import sh.belfry.app.ui.theme.Belfry

/** The shell's own routes: home (drawer + channel), a thread, the debug kit gallery. */
fun NavGraphBuilder.shellRoutes(shell: ShellState) {
    composable(Routes.HOME) { if (shell.beside) sh.belfry.app.ui.panes.NothingOpen() else sh.belfry.app.ui.panes.PanesScreen(shell) }
    // of all my communities, so not one account's screen
    composable(sh.belfry.app.ui.nav.AccountRoutes.pattern(Routes.ALL_CHANNELS), listOf(Routes.optional(sh.belfry.app.ui.nav.AccountRoutes.ACCOUNT))) { sh.belfry.app.ui.panes.AllChannelsScreen() }
    composable(sh.belfry.app.ui.nav.AccountRoutes.pattern(Routes.ME_ALL), listOf(Routes.optional("one"), Routes.optional(sh.belfry.app.ui.nav.AccountRoutes.ACCOUNT))) { entry -> sh.belfry.app.ui.panes.MePlace(entry.optArg("one")) }
    composable(sh.belfry.app.ui.nav.AccountRoutes.pattern(Routes.APP_SETTINGS), listOf(Routes.optional(sh.belfry.app.ui.nav.AccountRoutes.ACCOUNT))) { sh.belfry.app.ui.panes.AppSettingsScreen() }
    composable(sh.belfry.app.ui.nav.AccountRoutes.pattern(Routes.ALL_DEVICES), listOf(Routes.optional(sh.belfry.app.ui.nav.AccountRoutes.ACCOUNT))) { sh.belfry.app.ui.panes.AllDevicesScreen() }
    composable(sh.belfry.app.ui.nav.AccountRoutes.pattern(Routes.NEW_CONVERSATION), listOf(Routes.optional(sh.belfry.app.ui.nav.AccountRoutes.ACCOUNT))) { sh.belfry.app.ui.panes.NewMessageScreen() }
    screen(Routes.MENTIONS) { MentionsScreen() }
    screen(Routes.ADD_CHANNEL) { AddChannelScreen() }
    screen(Routes.LINK_DEVICE) { LinkDeviceScreen() }
    screen(Routes.REMOTE_APP_SCAN) { SignInToAppScreen() }
    screen(Routes.REMOTE_APPS) { ConnectedAppsScreen() }
    screen(Routes.THREAD) { entry -> ThreadScreen(entry.arg("id"), entry.arg("root"), focus = entry.optArg("m")) }
    // a channel pushed over a place (an archived one from its list, a card, a link): a back arrow
    screen(Routes.CHAT, listOf(Routes.optional("m"))) { entry ->
        val nav = sh.belfry.app.ui.nav.LocalNav.current
        sh.belfry.app.ui.chat.ChannelScreen(entry.arg("id"), onBack = { nav.back() }, focusMessage = entry.optArg("m"))
    }
    screen(Routes.MY_TODOS) { sh.belfry.app.ui.places.MyTodosScreen() }
    screen(Routes.ARCHIVED) { sh.belfry.app.ui.places.ArchivedScreen() }
    screen(Routes.CHARTER) { sh.belfry.app.ui.belfry.CharterScreen() }
    screen(Routes.CHARTER_WHO) { entry -> sh.belfry.app.ui.belfry.CharterWhoScreen(entry.arg("id")) }
    screen(Routes.APPLY) { sh.belfry.app.ui.belfry.ApplyScreen() }
    screen(Routes.WELCOME) { sh.belfry.app.ui.belfry.WelcomeScreen() }
    screen(Routes.BELFRY_SETTINGS) { sh.belfry.app.ui.belfry.BelfrySettingsScreen() }
    screen(Routes.SETTINGS_ROLES) { sh.belfry.app.ui.belfry.RolesSettingsScreen() }
    screen(Routes.SETTINGS_MEMBERSHIP) { sh.belfry.app.ui.belfry.MembershipSettingsScreen() }
    screen(Routes.SETTINGS_CHANNELS) { sh.belfry.app.ui.belfry.ChannelsSettingsScreen() }
    screen(Routes.KIT) {
        Column(Modifier.fillMaxSize().background(Belfry.colors.bg)) { KitGallery.Page() }
    }
}
