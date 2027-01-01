package sh.belfry.app

import sh.belfry.core.engine.setExpenses
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.Test
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PanesText
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place

/** The new home, two communities. By hand: -f shots='*PanesShotsTest*'. */
class PanesShotsTest : TwoCommunities() {
    private fun place(name: String, p: Place, one: Boolean = false, act: (() -> Unit)? = null) {
        val c = PlaceChoices(null).also { if (one) it[p] = other.accountId }
        val shell = ShellState().also { it.place = p }
        if (act == null) shot(name) { InBoth { PanesScreen(shell, c) } } else screenShot(name, act) { InBoth { PanesScreen(shell, c) } }
    }

    @Test fun today() = place("panes-today", Place.HOME)
    private fun tapOn(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    @Test fun plusExpense() {
        kotlinx.coroutines.runBlocking { session.setExpenses(sh.belfry.core.engine.Demo.POD_OPEN, "everyone", "eur") }
        repeat(20) { settle(); Thread.sleep(25) }
        place("panes-plus-expense", Place.HOME) { tapOn("plus"); tapOn("plus-kind"); tapOn("plus-kind-expense"); compose.onNodeWithTag("quick-amount").performTextInput("42"); compose.waitForIdle() }
    }
    @Test fun plusEvent() = place("panes-plus-event", Place.CALENDAR) { tapOn("plus"); tapOn("plus-by-hand") }
    @Test fun todayLatest() = place("panes-today-latest", Place.HOME) {
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            try { compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-latest")); true } catch (e: AssertionError) { false }
        }
        compose.onNodeWithTag("today-list").performTouchInput { swipeUp() }
    }
    @Test fun todos() = place("panes-todos", Place.HOME) {
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-more"))
        compose.onNodeWithTag("today-more").performClick()
    }
    @Test fun todosOpen() = place("panes-todos-open", Place.HOME) {
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-more"))
        compose.onNodeWithTag("today-more").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("chip-open").performClick()
    }
    @Test fun privacy() = shot("panes-privacy") { InDemo { sh.belfry.app.ui.people.PrivacyScreen() } }
    @Test fun calendar() = place("panes-calendar", Place.CALENDAR)
    @Test fun calendarEmptyDay() = place("panes-calendar-day", Place.CALENDAR) {
        val today = session.world.value.dayOf(session.now())
        compose.onNodeWithTag("day-${today.plusDays(6)}").performClick()
    }
    @Test fun calendarOne() = place("panes-calendar-one", Place.CALENDAR, one = true)
    private fun going() = world.calendar.let { l -> l.firstOrNull { it.groupId.isNotEmpty() && !it.remote && it.rsvps[world.me] == sh.belfry.core.model.Rsvp.ACCEPTED } ?: l.first { it.groupId.isNotEmpty() } }
    @Test fun eventMenu() = shot("panes-event-menu", { compose.onNodeWithTag("event-more").performClick() }) { InDemo { sh.belfry.app.ui.cards.EventScreen(going().coord) } }
    @Test fun event() = shot("panes-event") { InDemo { sh.belfry.app.ui.cards.EventScreen(going().coord) } }
    @Test fun writing() = shot("panes-writing", { compose.onNodeWithTag("composer-field").performTextInput("Who brings the long ladder on Saturday?") }) { InDemo { sh.belfry.app.ui.chat.ChannelScreen(sh.belfry.core.engine.Demo.GARDEN, onBack = {}) } }
    @Test fun members() = shot("panes-members") { InDemo { sh.belfry.app.ui.people.MembersScreen() } }
    @Test fun messages() = place("panes-messages", Place.MESSAGES)
    @Test fun messagesOne() = place("panes-messages-one", Place.MESSAGES, one = true)
    @Test fun messagesSearch() = place("panes-messages-search", Place.MESSAGES) {
        compose.onNodeWithTag("messages-list").performScrollToNode(hasTestTag("messages-search"))
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("messages-search"))).performTextInput("gate")
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithTag("conv-row").fetchSemanticsNodes().size == 2 }
    }
    @Test fun messagesChoose() = place("panes-messages-choose", Place.MESSAGES) { compose.onNodeWithText(PanesText.ALL).performClick() }
    @Test fun messagesNew() = shot("panes-messages-new") { InBoth { sh.belfry.app.ui.panes.NewMessageScreen() } }
    @Test fun group() = shot("panes-group") { InDemo { sh.belfry.app.ui.chat.ChannelScreen(sh.belfry.core.engine.Demo.POD_CLOSED, onBack = {}) } }
    @Test fun groupPlus() = shot("panes-group-plus") { InDemo { sh.belfry.app.ui.kit.SheetContent { sh.belfry.app.ui.chat.PlusSheetContent(sh.belfry.core.engine.Demo.POD_CLOSED, admin = true, composer = sh.belfry.app.ui.chat.rememberComposerState(sh.belfry.core.engine.Demo.POD_CLOSED), onClose = {}, go = {}, onTodo = {}, onRecord = {}) } } }
    @Test fun groupMembers() = shot("panes-group-members") { InDemo { sh.belfry.app.ui.info.ChannelPlaceScreen(sh.belfry.core.engine.Demo.GENERAL, sh.belfry.app.ui.nav.ChannelPlaceKey.MEMBERS) } }
    @Test fun me() = shot("panes-me") { InBoth { sh.belfry.app.ui.panes.MePlace() } }
    @Test fun meOne() = shot("panes-me-one") { InBoth { sh.belfry.app.ui.panes.MePlace(other.accountId) } }
    @Test fun meLogOut() = screenShot("panes-me-logout", { compose.onNodeWithTag("me-signout").performScrollTo().performClick() }) { InBoth { sh.belfry.app.ui.panes.MePlace() } }
    @Test fun meEdit() = shot("panes-me-edit") { InBoth { sh.belfry.app.ui.people.EditProfileScreen(onClose = {}) } }
    @Test fun mySettings() = shot("panes-my-settings") { InBoth { sh.belfry.app.ui.people.MySettingsScreen() } }
    @Test fun appSettings() = shot("panes-app-settings") { InBoth { sh.belfry.app.ui.panes.AppSettingsScreen() } }
    @Test fun town() = place("panes-town", Place.TOWN)
    @Test fun townName() = place("panes-town-name", Place.TOWN) { compose.onNodeWithTag("town-chip-#garden").performScrollTo().performClick() }
    /** An open event I made: its card in the square (EV-125). */
    @Test fun townCard() {
        val at = session.now() + 3 * 86_400
        kotlinx.coroutines.runBlocking {
            session.events.create(sh.belfry.core.model.EventForm(title = "Seed swap", start = at, startDate = world.dayOf(at).toString(), tz = "UTC", visibility = sh.belfry.core.model.Visibility.MEMBERS), town = true)
            session.settle()
        }
        place("panes-town-card", Place.TOWN) { compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithText("Seed swap", substring = true).fetchSemanticsNodes().isNotEmpty() } }
    }
    @Test fun townOne() = place("panes-town-one", Place.TOWN, one = true)
}
