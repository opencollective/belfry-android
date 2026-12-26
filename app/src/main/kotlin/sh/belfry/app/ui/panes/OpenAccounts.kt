package sh.belfry.app.ui.panes

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalSessions
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.LocalWorldOrNull
import sh.belfry.app.ui.nav.Nav
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.engine.Session
import sh.belfry.core.engine.Status
import sh.belfry.core.model.World

/** One of my accounts as the five places draw it: its session, what it knows now, and a [nav] whose screens belong to it. */
class OpenAccount(val session: Session, val world: World, val dms: DmSnapshot, val status: Status, val nav: Nav) {
    val id: String get() = session.accountId
    val community: String = world.ctx.communityName.ifEmpty { session.community.name }
    val guest: Boolean get() = world.amGuest
}

/** The community a row is from, when a place mixes several; null: only one is shown, and no row says it. */
val LocalRowCommunity = compositionLocalOf<OpenAccount?> { null }

/** All accounts that are open, by their community's name (an order that never moves by itself). The demo is never mixed with real ones. */
@Composable
fun rememberOpenAccounts(): List<OpenAccount> {
    val front = LocalSession.current
    val nav = LocalNav.current
    val sessions = LocalSessions.current.filter { it.localOnly == front.localOnly }.ifEmpty { listOf(front) }
    val out = ArrayList<OpenAccount>(sessions.size)
    for (s in sessions) key(s) {
        val world by s.world.collectAsState()
        val dms by s.dms.collectAsState()
        val status by s.status.collectAsState()
        val there = remember(nav, s) { nav.inAccount(s.accountId) }
        out.add(remember(s, world, dms, status, there) { OpenAccount(s, world, dms, status, there) })
    }
    return out.sortedWith(compareBy({ it.community.lowercase() }, { it.id }))
}

/** CONTENT belongs to account A: what it reads, and where its taps go. [mixed]: its rows say the community. */
@Composable
fun InAccount(a: OpenAccount, mixed: Boolean = false, content: @Composable () -> Unit) = key(a.id) {
    // keyed: another account in the same spot starts afresh. Nothing one was asked, typed or shown is ever seen in the other
    CompositionLocalProvider(
        LocalSession provides a.session,
        LocalWorld provides a.world,
        LocalWorldOrNull provides a.world,
        LocalDms provides a.dms,
        LocalStatus provides a.status,
        LocalNav provides a.nav,
        LocalRowCommunity provides if (mixed) a else null,
        content = content,
    )
}

/** The last line of a row in a mixed list: its community, by mark and name. Nothing when only one community is shown. */
@Composable
fun RowCommunity(modifier: Modifier = Modifier) {
    val a = LocalRowCommunity.current ?: return
    Row(modifier.padding(top = 2.dp).testTag("row-community"), verticalAlignment = Alignment.CenterVertically) {
        CommunityMark(a, 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(a.community, fontSize = 13.sp, color = Belfry.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
