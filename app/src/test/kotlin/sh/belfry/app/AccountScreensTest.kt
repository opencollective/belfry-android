package sh.belfry.app

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.nav.AccountRoutes
import sh.belfry.app.ui.nav.AppNavigator
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalSessions
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.screen
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.core.engine.MemoryVault
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.Session
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset

/** All accounts are open together: a screen belongs to the account it was opened in, and what it opens stays there. */
class AccountScreensTest : DemoShots() {
    private val other: Session by lazy {
        runBlocking {
            val on = Onboarding(MemoryVault(), MemoryStore(), OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = { NOW }, zone = ZoneOffset.UTC)
            on.demo("Somebody Else").also { it.settle() }
        }
    }
    private lateinit var controller: NavHostController
    private lateinit var front: AppNavigator
    private var open by mutableStateOf<List<Session>>(emptyList())

    @After fun stopOther() { other.stop() }

    private fun show() {
        other; open = listOf(session, other)
        compose.setContent {
            controller = rememberNavController()
            front = AppNavigator(controller, ShellState(), session.accountId)
            CompositionLocalProvider(LocalSessions provides open) {
                SessionScope(session, front) {
                    NavHost(controller, startDestination = Routes.HOME) {
                        composable(Routes.HOME) { Text("home of " + LocalSession.current.me) }
                        screen(Routes.CHAT, listOf(Routes.optional("m"))) { e -> Text("chat ${e.arg("id")} of " + LocalSession.current.me) }
                        screen(Routes.ME) {
                            val nav = LocalNav.current
                            Text("me of " + LocalSession.current.me, Modifier.clickable { nav.go(Routes.ARCHIVED) })
                        }
                        screen(Routes.ARCHIVED) {
                            val nav = LocalNav.current
                            Text("next of " + LocalSession.current.me, Modifier.clickable { nav.openChannel("general", "m1") })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun go(f: () -> Unit) { compose.runOnUiThread(f); compose.waitForIdle() }

    @Test
    fun aScreenAndWhatItOpensStayInTheirAccount() {
        show()
        go { front.go(Routes.ME) }
        compose.onNodeWithText("me of " + session.me).assertExists()
        go { front.back() }
        go { front.inAccount(other.accountId).go(Routes.ME) }
        compose.onNodeWithText("me of " + other.me).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("next of " + other.me).performClick()
        compose.waitForIdle()
        // `general` exists in every belfry: it is the other account's that opens
        compose.onNodeWithText("chat general of " + other.me).assertExists()
        go { front.back() }; go { front.back() }; go { front.back() }
        compose.onNodeWithText("home of " + session.me).assertExists()
    }

    @Test
    fun aScreenOfAnAccountThatSignedOutGoes() {
        show()
        go { front.inAccount(other.accountId).go(Routes.ME) }
        go { open = listOf(session) }
        compose.onAllNodesWithText("me of " + other.me).assertCountEquals(0)
        compose.mainClock.advanceTimeBy(11_000)
        compose.waitForIdle()
        compose.onNodeWithText("home of " + session.me).assertExists()
    }

    /** Before anything is written the screen says in which community (UI-117): the two forms and the conversation a message is sent from. */
    @Test
    fun whereAMessageIsWrittenSaysItsCommunity() {
        other.demoCommunityName("Hilltop Makers"); open = listOf(session, other)
        val conv = other.dms.value.threads.first().conv
        compose.setContent {
            controller = rememberNavController()
            front = AppNavigator(controller, ShellState(), session.accountId)
            CompositionLocalProvider(LocalSessions provides open, sh.belfry.app.ui.kit.LocalNetworkImages provides false) {
                SessionScope(session, front) {
                    NavHost(controller, startDestination = Routes.HOME) {
                        composable(Routes.HOME) { Text("home") }
                        screen(Routes.NEW_CONVERSATION) { sh.belfry.app.ui.people.NewConversationScreen() }
                        screen(Routes.CONVERSATION) { e -> sh.belfry.app.ui.people.ConversationScreen(e.arg("conv")) }
                    }
                }
            }
        }
        go { front.inAccount(other.accountId).go(Routes.NEW_CONVERSATION) }
        compose.onNodeWithText("Hilltop Makers", substring = true).assertExists()
        go { front.back() }
        go { front.inAccount(other.accountId).go(Routes.conversation(conv)) }
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Hilltop Makers"), useUnmergedTree = true).assertCountEquals(1)
        // one community only: no header says it
        go { front.back() }
        go { open = listOf(session) }
        go { front.go(Routes.NEW_CONVERSATION) }
        compose.onAllNodesWithText(session.community.name).assertCountEquals(0)
    }

    @Test
    fun theRouteSaysTheAccount() {
        assertEquals("me?acc={acc}", AccountRoutes.pattern("me"))
        assertEquals("chat/{id}?m={m}&acc={acc}", AccountRoutes.pattern(Routes.CHAT))
        assertEquals("chat/general?acc=ab%40x.example", AccountRoutes.of(Routes.chat("general"), "ab@x.example"))
        assertEquals("chat/general?m=1&acc=ab%40x.example", AccountRoutes.of(Routes.chat("general", "1"), "ab@x.example"))
    }
}
