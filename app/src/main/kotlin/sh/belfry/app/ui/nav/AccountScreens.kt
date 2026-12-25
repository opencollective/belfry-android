package sh.belfry.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Session

/**
 * All accounts are open together, so every screen that was opened belongs to ONE of them: its route says which ([ACCOUNT]),
 * and it is drawn in that account's [SessionScope]. A screen itself reads [LocalSession] and [LocalWorld] as always and opens
 * the next one with [LocalNav], which stays in the same account. Nothing here knows "the open account".
 */
object AccountRoutes {
    const val ACCOUNT = "acc"

    private fun join(route: String) = if ('?' in route) "&" else "?"
    /** The pattern a screen is registered under, with the account it takes. */
    fun pattern(route: String): String = route + join(route) + "$ACCOUNT={$ACCOUNT}"
    /** ROUTE in account ID (an account id is hex, @ and a domain: nothing to encode but the @). */
    fun of(route: String, id: String): String = route + join(route) + "$ACCOUNT=" + id.replace("@", "%40")
}

/** The open accounts (AppState.sessions): a session that was opened again takes the place of the old one here. */
val LocalSessions = compositionLocalOf<List<Session>> { emptyList() }

/** The community an opened screen belongs to, for its header; null where there is only one. */
val LocalScreenCommunity = compositionLocalOf<String?> { null }

/** Signs one account out, whichever is in front; set by AppRoot. */
val LocalSignOutOf = staticCompositionLocalOf<suspend (Session) -> String?> { { null } }

/** Registers a screen that belongs to an account: use this, never `composable`, for everything but the places themselves. */
fun NavGraphBuilder.screen(route: String, arguments: List<NamedNavArgument> = emptyList(), content: @Composable (NavBackStackEntry) -> Unit) {
    composable(AccountRoutes.pattern(route), arguments + Routes.optional(AccountRoutes.ACCOUNT)) { entry ->
        AccountScope(entry.optArg(AccountRoutes.ACCOUNT)) {
            // several communities are open: every header says which one this is, before anything is written there (UI-117)
            val here = LocalSession.current
            val several = LocalSessions.current.count { it.localOnly == here.localOnly } > 1
            CompositionLocalProvider(LocalScreenCommunity provides if (several) LocalWorld.current.ctx.communityName.ifEmpty { here.community.name } else null) { content(entry) }
        }
    }
}

/** How long an opened screen waits for its account (after the system ended the app, the others open one after the other). */
private const val WAIT_MS = 10_000L

/** CONTENT in account ID; null or the one around it: as it is. An account that is gone (signed out): the screen goes too. */
@Composable
fun AccountScope(id: String?, content: @Composable () -> Unit) {
    if (id == null || id == LocalSession.current.accountId) { content(); return }
    val nav = LocalNav.current
    val session = LocalSessions.current.firstOrNull { it.accountId == id }
    if (session == null) {
        Box(Modifier.fillMaxSize().background(Belfry.colors.bg))
        LaunchedEffect(id) { kotlinx.coroutines.delay(WAIT_MS); nav.back() }
        return
    }
    val there = remember(nav, id) { nav.inAccount(id) }
    val signOutOf = LocalSignOutOf.current
    CompositionLocalProvider(LocalSignOut provides suspend { signOutOf(session) }) {
        SessionScope(session, there, content)
    }
}
