package sh.belfry.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.AppRoot
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.LocalAccounts
import sh.belfry.app.ui.places.HomePlace
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.TodayHeader

/**
 * Today's header and its accounts menu (SPEC 19.90; Home canvas home/today-belfry-tap,
 * switch-1-drawer … switch-3-today): what the menu lists, what its rows do, where a switch lands,
 * and that the news mark comes only from what this phone already knows.
 */
class TodayHeaderTest : DemoShots() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var app: TwoAccountsApp? = null

    @After fun tearDown() { app?.stop(); scope.cancel() }

    private fun today(ui: sh.belfry.app.ui.nav.AccountsUi) {
        compose.setContent {
            BelfryTheme { InDemo { CompositionLocalProvider(LocalAccounts provides ui) { HomePlace(onMenu = {}) } } }
        }
        compose.waitForIdle()
    }

    @Test fun theHeaderNamesTheBelfryAndMyAddress() {
        today(TodayFixture.ui())
        compose.onNodeWithTag("today-header-name", useUnmergedTree = true).assertTextEquals(Demo.NAME)
        compose.onNodeWithTag("today-header-address", useUnmergedTree = true).assertTextEquals(world.myAddress!!)
        // the date is the content's first line, in the board's words
        compose.onNodeWithTag("home-date", useUnmergedTree = true).assertTextEquals(TodayHeader.date(DemoShots.NOW, world.ctx.zone))
        assertEquals("Tuesday, November 10", TodayHeader.date(DemoShots.NOW, world.ctx.zone))
    }

    @Test fun theMenuListsEveryAccountWithTheOpenOneChecked() {
        today(TodayFixture.ui())
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-accounts-menu", useUnmergedTree = true).assertIsDisplayed()
        // the open one: first, checked, "address · role"
        compose.onNode(hasTestTag("today-account-check") and hasAnyAncestor(hasTestTag("today-account-current")), useUnmergedTree = true).assertExists()
        assertEquals(2, compose.onAllNodesWithTag("today-account-other", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithTag("today-account-check", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("today-account-add", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("today-accounts", useUnmergedTree = true).assertExists()
        assertEquals("sam@hillsidemakers.example · Member", TodayFixture.hillside.menuLine)
        assertEquals("repaircafe@${Demo.DOMAIN} · Guest", TodayFixture.guest.menuLine)
    }

    @Test fun aRowSwitchesOnceAndLocksTheOthers() {
        val asked = ArrayList<String>()
        val gate = CompletableDeferred<Unit>()
        var added = 0
        today(TodayFixture.ui(switchTo = { asked.add(it); gate.await() }, add = { added++ }))
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("today-account-other", useUnmergedTree = true)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-account-spinner", useUnmergedTree = true).assertExists()
        // every row is locked meanwhile
        compose.onAllNodesWithTag("today-account-other", useUnmergedTree = true)[1].performClick()
        compose.onNodeWithTag("today-account-add", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(listOf(TodayFixture.hillside.id), asked)
        assertEquals(0, added)
        gate.complete(Unit)
    }

    @Test fun addAnAccountOpensTheSignIn() {
        var added = 0
        today(TodayFixture.ui(add = { added++ }))
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-account-add", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, added)
        // the menu closed
        assertEquals(0, compose.onAllNodesWithTag("today-accounts-menu", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun accountsOpensTheAccountsList() {
        today(TodayFixture.ui())
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-accounts", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("account-add", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("account-me", useUnmergedTree = true).assertExists()
    }

    @Test fun theNewsMarkFollowsOnlyWhatThePhoneKnows() {
        today(TodayFixture.ui(unread = emptySet()))
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithTag("today-account-news", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theNewsMarkIsOnTheAccountThePhoneKnowsHasNews() {
        today(TodayFixture.ui(unread = setOf(TodayFixture.hillside.id)))
        compose.onNodeWithTag("today-header", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithTag("today-account-news", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("today-account-news") and hasAnyAncestor(hasTestTag("today-account-other")), useUnmergedTree = true).assertExists()
    }

    // ---- the whole app: two demo accounts and one in another belfry --------------------------------

    private fun wholeApp(): TwoAccountsApp {
        val a = TwoAccountsApp(scope).also { app = it }
        a.start()
        compose.setContent { BelfryTheme { CompositionLocalProvider(LocalNetworkImages provides false) { AppRoot(a.state) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("today", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        return a
    }

    /** All accounts are open together (2026-12-25): another one coming to the front (a link, a sign-in) never moves what is on screen. */
    @Test fun anotherAccountInFrontLeavesTheScreenAlone() {
        val a = wholeApp()
        a.state.wake() // the fixture added accounts behind the app's back; coming to the front opens what is not open yet
        a.until("both demo accounts are open") { a.state.sessionOf(a.second.accountId) != null && a.state.sessions.value.count { it.localOnly } == 2 }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("place-header", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("place-calendar", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        kotlinx.coroutines.runBlocking { assertTrue(a.state.switchTo(a.second.accountId)) }
        compose.waitForIdle()
        assertEquals(a.second.accountId, a.state.session.value!!.accountId)
        compose.onNodeWithTag("calendar", useUnmergedTree = true).assertExists()
    }
}
