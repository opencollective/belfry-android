package sh.belfry.app.ui.info

import androidx.navigation.NavGraphBuilder
import sh.belfry.app.ui.nav.screen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.optArg

/**
 * Channel information and tools: search, channel info (about, members, todos, files, log, settings),
 * invite, topics, files and drop box links, follow. The route strings live in Routes.kt.
 */
fun NavGraphBuilder.infoRoutes() {
    screen(Routes.SEARCH, arguments = listOf(Routes.optional("channel"))) { entry ->
        SearchScreen(entry.optArg("channel"))
    }
    // the tabbed channel info is gone (iOS / web 2026-11-17): an old link opens the matching screen
    screen(Routes.CHANNEL_INFO, arguments = listOf(Routes.optional("tab"))) { entry ->
        val key = when (InfoTab.of(entry.optArg("tab"))) {
            InfoTab.TODOS -> sh.belfry.app.ui.nav.ChannelPlaceKey.TODOS
            InfoTab.FILES -> sh.belfry.app.ui.nav.ChannelPlaceKey.PHOTOS
            InfoTab.LOG -> sh.belfry.app.ui.nav.ChannelPlaceKey.LOG
            else -> sh.belfry.app.ui.nav.ChannelPlaceKey.MEMBERS
        }
        ChannelPlaceScreen(entry.arg("id"), key)
    }
    screen(Routes.CHANNEL_PLACE) { entry -> ChannelPlaceScreen(entry.arg("id"), entry.arg("key")) }
    screen(Routes.EXPENSES) { entry -> sh.belfry.app.ui.expenses.ExpensesScreen(entry.arg("id")) }
    screen(Routes.EXPENSE) { entry -> sh.belfry.app.ui.expenses.ExpenseScreen(entry.arg("id"), entry.arg("expense")) }
    screen(Routes.TODO) { entry -> TodoScreen(entry.arg("id"), entry.arg("task")) }
    screen(Routes.TODO_MOVE) { entry -> sh.belfry.app.ui.people.TodoMoveScreen(entry.arg("id"), entry.arg("task")) }
    screen(Routes.TODO_GIVE) { entry -> sh.belfry.app.ui.people.TodoGiveScreen(entry.arg("id"), entry.arg("task")) }
    screen(Routes.INVITE) { entry -> InviteScreen(entry.arg("id")) }
    screen(Routes.TOPICS) { entry -> TopicsScreen(entry.arg("id")) }
    screen(Routes.FILES) { entry -> FilesScreen(entry.arg("id")) }
    screen(Routes.DROP) { entry -> DropScreen(entry.arg("id")) }
    screen(Routes.FOLLOW) { entry -> FollowScreen(entry.arg("id")) }
}
