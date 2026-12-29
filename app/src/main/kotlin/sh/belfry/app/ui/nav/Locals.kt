package sh.belfry.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.engine.Session
import sh.belfry.core.engine.Status
import sh.belfry.core.model.World
import sh.belfry.app.ui.theme.branded
import sh.belfry.app.ui.theme.LocalBelfryColors

/** How screens move around. A back arrow calls [back]; nothing else pops. */
interface Nav {
    /** Push a screen: `nav.go(Routes.profile(pubkey))`. */
    fun go(route: String)
    fun back()
    /** Show a channel in the home screen (pops everything above it); optionally scroll to a message. */
    fun openChannel(id: String, messageId: String? = null)
    /** Back to the places (pops everything above them), e.g. after picking another place in a wide window's drawer. */
    fun openChannelRoot() {}
    /** The same, for a screen of account ID: what it opens belongs to that account too. */
    fun inAccount(id: String): Nav = this
}

/** For previews and tests: goes nowhere, remembers what was asked. */
class RecordingNav : Nav {
    val went = ArrayList<String>()
    override fun go(route: String) { went.add(route) }
    override fun back() { went.add("<back>") }
    override fun openChannel(id: String, messageId: String?) { went.add("<channel:$id>") }
}

/** The signed-in session: actions (`session.postMessage(…)`), `session.me`, `session.community`. */
val LocalSession = staticCompositionLocalOf<Session> { error("No session: wrap the screen in SessionScope") }

/** The current snapshot of everything derived from the log. Recomposes readers when it changes. */
val LocalWorld = compositionLocalOf<World> { error("No world: wrap the screen in SessionScope") }

/** Direct messages and e-mail. */
val LocalDms = compositionLocalOf<DmSnapshot> { error("No session: wrap the screen in SessionScope") }

/** Connection, access and outbox counts. */
val LocalStatus = compositionLocalOf<Status> { error("No session: wrap the screen in SessionScope") }

val LocalNav = staticCompositionLocalOf<Nav> { RecordingNav() }

/** Signs out (wipes the device) and returns the belfry's logout address to optionally open; set by AppRoot. */
val LocalSignOut = staticCompositionLocalOf<suspend () -> String?> { { null } }

/**
 * The accounts on this device, for the switcher at the drawer's bottom (SPEC 19.24). [others] are
 * the accounts that are not open (the open one is read from its session); [switchTo] opens one,
 * [add] opens the sign-in screen over the app. Empty outside the app (tests, previews).
 */
class AccountsUi(
    val others: List<sh.belfry.core.engine.AccountRecord> = emptyList(),
    /** Accounts with something new since they were last open. */
    val unread: Set<String> = emptySet(),
    val switchTo: suspend (id: String) -> Unit = {},
    val add: () -> Unit = {},
    /** A belfry from its domain, its public charter and applying to it with no account (About → the belfry of Belfry). */
    val discover: suspend (domain: String) -> sh.belfry.core.net.Community = { throw IllegalStateException("no app") },
    val charterOf: suspend (sh.belfry.core.net.Community) -> List<sh.belfry.core.net.PublicAgreement> = { emptyList() },
    val applyTo: suspend (sh.belfry.core.net.Community, email: String, why: String, agreed: List<String>) -> Unit = { _, _, _, _ -> },
    /** A guest told an event is for members (SPEC 19.71): this belfry's e-mail log-in, or its application; EVENT opens once in. */
    val wayIn: (event: String?, apply: Boolean) -> Unit = { _, _ -> },
    /** The belfry where a request of mine waits, with its answer once known, and its screen. */
    val pendingAt: sh.belfry.app.PendingRequest? = null,
    val openPending: () -> Unit = {},
    /** The community joined first (an account id). */
    val home: String? = null,
    val signOutAll: suspend () -> Unit = {},
)

val LocalAccounts = staticCompositionLocalOf { AccountsUi() }

/** The world when there is a session, else null (kit components that work signed out too). */
val LocalWorldOrNull = compositionLocalOf<World?> { null }

/** Everything a signed-in screen reads, provided once around the navigation graph (and by tests). */
@Composable
fun SessionScope(session: Session, nav: Nav, content: @Composable () -> Unit) {
    val world by session.world.collectAsState()
    val dms by session.dms.collectAsState()
    val status by session.status.collectAsState()
    CompositionLocalProvider(
        LocalSession provides session,
        LocalWorld provides world,
        LocalWorldOrNull provides world,
        LocalDms provides dms,
        LocalStatus provides status,
        LocalNav provides nav,
    ) {
        BrandScope(session.community, content)
    }
}

/**
 * The belfry's branding: its accent for the system's current mode (`branding.colors`, else its raw
 * primary) as the app's accent AND the Material colour scheme's primary (text buttons, icons,
 * links, switches, selection), its secondary on count badges. Follows the mode live.
 */
@Composable
fun BrandScope(community: sh.belfry.core.net.Community, content: @Composable () -> Unit) {
    val c = LocalBelfryColors.current.branded(community.brandPrimary, community.brandSecondary, community.brandColors)
    androidx.compose.runtime.CompositionLocalProvider(LocalBelfryColors provides c) {
        androidx.compose.material3.MaterialTheme(
            colorScheme = androidx.compose.material3.MaterialTheme.colorScheme.copy(primary = c.accent, onPrimary = c.onAccent),
            typography = androidx.compose.material3.MaterialTheme.typography,
            shapes = androidx.compose.material3.MaterialTheme.shapes,
            content = content,
        )
    }
}
