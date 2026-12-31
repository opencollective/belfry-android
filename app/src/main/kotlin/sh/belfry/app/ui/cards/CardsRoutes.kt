package sh.belfry.app.ui.cards

import androidx.navigation.NavGraphBuilder
import sh.belfry.app.ui.nav.screen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.optArg

/** Pods, events, proposals and the create screens. The route strings live in Routes.kt. */
fun NavGraphBuilder.cardsRoutes() {
    screen(Routes.EVENTS, arguments = listOf(Routes.optional("channel"))) { entry -> EventsScreen(entry.optArg("channel")) }
    screen(Routes.EVENT, listOf(Routes.optional("t"))) { entry -> EventScreen(entry.arg("coord"), entry.optArg("t")) }
    screen(Routes.ORDER) { entry -> OrderScreen(entry.arg("coord"), entry.arg("ticket")) }
    screen(Routes.CODES) { entry -> EventCodesScreen(entry.arg("coord")) }
    screen(Routes.NEW_CODE) { entry -> NewCodeScreen(entry.arg("coord")) }
    screen(Routes.CODE) { entry -> EventCodeScreen(entry.arg("coord"), entry.arg("code")) }
    screen(Routes.CHECK_IN) { entry -> CheckInScreen(entry.arg("coord")) }
    screen(Routes.POD) { entry -> PodScreen(entry.arg("id")) }
    // round 6: a proposal opens as its chat with the proposal on top, at full; the old page while its text syncs
    screen(Routes.PROPOSAL) { entry ->
        val id = entry.arg("id")
        val nav = sh.belfry.app.ui.nav.LocalNav.current
        if (sh.belfry.app.ui.nav.LocalWorld.current.proposalFor(id) != null && sh.belfry.app.ui.nav.LocalWorld.current.group(id) != null) {
            sh.belfry.app.ui.chat.ChannelScreen(id, onBack = { nav.back() }, proposalStart = EventLevel.FULL)
        } else ProposalScreen(id)
    }
    screen(Routes.CREATE_CHANNEL, listOf(Routes.optional("category"))) { e -> CreateChannelScreen(e.optArg("category")) }
    screen(Routes.CREATE_POD) { entry -> CreatePodScreen(entry.arg("parent")) }
    screen(Routes.CREATE_EVENT) { entry -> CreateEventScreen(entry.arg("channel")) }
    screen(Routes.CREATE_EVENT_ON) { entry -> CreateEventScreen(Routes.NO_CHANNEL, day = try { java.time.LocalDate.parse(entry.arg("day")) } catch (e: Exception) { null }) }
    screen(Routes.CREATE_MEETING) { entry -> CreateMeetingScreen(entry.arg("channel")) }
    screen(Routes.EDIT_EVENT) { entry -> CreateEventScreen(Routes.NO_CHANNEL, edit = entry.arg("coord")) }
    screen(Routes.CREATE_PROPOSAL, arguments = listOf(Routes.optional("from"), Routes.optional("in"))) { entry ->
        CreateProposalScreen(entry.arg("parent"), entry.optArg("from"), entry.optArg("in"))
    }
}
