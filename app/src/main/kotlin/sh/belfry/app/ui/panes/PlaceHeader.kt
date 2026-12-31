package sh.belfry.app.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.theme.Belfry

/** Every word of the community filter. */
object PanesText {
    const val ALL = "All communities"
    const val CHOOSE = "Choose a community"
    fun which(what: String) = "$what in which community?"
}

/** What a place shows: everything, or the one community chosen in it. A choice whose account is gone counts as everything. */
class Chosen(val all: List<OpenAccount>, id: String?) {
    val one: OpenAccount? = all.firstOrNull { it.id == id } ?: all.singleOrNull()
    val shown: List<OpenAccount> = one?.let { listOf(it) } ?: all
    /** Rows say their community. */
    val mixed: Boolean get() = shown.size > 1
    /** There is something to choose. */
    val several: Boolean get() = all.size > 1
}

/**
 * The top of a place (Xavier, 2026-12-26): its name stays on top whatever is chosen; the line under it is what it shows, "All
 * communities ⌄" or the chosen one's name with the same caret, and opens the list of my communities. With a single community
 * there is nothing to choose: [alone] under the name, no caret.
 */
@Composable
fun PlaceHeader(name: String, chosen: Chosen, onChoose: (String?) -> Unit, news: Map<String, Int>, alone: String? = null, note: String? = null, navigation: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    if (!chosen.several && closedHere().isEmpty()) { TopBar(name, subtitle = alone, navigation = navigation, actions = actions); return }
    var open by remember { mutableStateOf(false) }
    val c = Belfry.colors
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (navigation == null) 12.dp else 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                navigation?.invoke()
                // the whole of the two lines takes the tap: the second line alone is too small for a finger
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = PanesText.CHOOSE) { open = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp).testTag("place-header"),
                ) {
                    Text(name, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // the caret's middle at half a capital's height above the line the letters stand on: in the middle whatever the
                    // phone's font and text size (Xavier, 2026-12-27)
                    val half = with(androidx.compose.ui.platform.LocalDensity.current) { (14.sp.toPx() * 0.355f).toInt() }
                    Row {
                        Text(listOfNotNull(chosen.one?.community ?: PanesText.ALL, note).joinToString(" · "), fontSize = 14.sp, lineHeight = 18.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline().testTag("place-shows"))
                        Icon(BelfryIcons.ChevronDown, contentDescription = null, tint = c.muted, modifier = Modifier.alignBy { it.measuredHeight / 2 + half }.padding(start = 4.dp).size(16.dp).testTag("place-caret"))
                    }
                }
                actions()
            }
            sh.belfry.app.ui.kit.Hairline()
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp)) {
            CommunityMenu(open, { open = false }, chosen, news, onChoose)
        }
    }
}

/** My communities, "All communities" first, the chosen one ticked, each with how much is new there. The same from the header and from a held tab. */
@Composable
fun CommunityMenu(open: Boolean, onDismiss: () -> Unit, chosen: Chosen, news: Map<String, Int>, onChoose: (String?) -> Unit) {
    val c = Belfry.colors
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, containerColor = c.bg, border = androidx.compose.foundation.BorderStroke(1.dp, c.text), modifier = Modifier.testTag("community-menu")) {
        for (a in listOf<OpenAccount?>(null) + chosen.all) {
            val on = chosen.one?.id == a?.id
            val n = if (a == null) news.values.sum() else news[a.id] ?: 0
            DropdownMenuItem(
                text = { CommunityWords(a, chosen.all, on) },
                leadingIcon = {
                    if (a == null) Icon(Icons.Outlined.Groups, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
                    else CommunityMark(a, 22.dp)
                },
                trailingIcon = {
                    if (on) Icon(Icons.Outlined.Check, contentDescription = null, tint = c.text, modifier = Modifier.size(20.dp))
                    else if (n > 0) CountBadge(n)
                },
                onClick = { onDismiss(); onChoose(a?.id) },
                modifier = Modifier.testTag("community-" + (a?.id ?: "all")).semantics { selected = on; if (n > 0) stateDescription = "$n new" },
            )
        }
        // the belfry signed this phone out of these (SPEC 19.85): the rest goes on, and their row says it
        val accounts = sh.belfry.app.ui.nav.LocalAccounts.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        for (a in closedHere()) DropdownMenuItem(
            text = {
                Column {
                    Text(a.community.ifEmpty { a.domain }, fontSize = 16.sp, color = c.text)
                    Text(a.line, fontSize = 13.sp, color = c.muted)
                }
            },
            leadingIcon = { sh.belfry.app.ui.places.BelfryMarkView(a.logo, 22.dp) },
            onClick = { onDismiss(); scope.launch { accounts.switchTo(a.id) } },
            modifier = Modifier.testTag("community-closed-" + a.id),
        )
    }
}

@Composable
private fun closedHere(): List<sh.belfry.core.engine.AccountRecord> = sh.belfry.app.ui.nav.LocalAccounts.current.others.filter { it.isClosed }

/** A community's name; two accounts in one community: my address under it, or nobody could tell them apart. */
@Composable
private fun CommunityWords(a: OpenAccount?, all: List<OpenAccount>, on: Boolean) {
    val c = Belfry.colors
    androidx.compose.foundation.layout.Column {
        Text(a?.community ?: PanesText.ALL, fontSize = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = c.text)
        if (a != null && twins(a, all)) Text(a.world.myAddress ?: a.world.displayName(a.world.me), fontSize = 13.sp, color = c.muted)
    }
}

private fun twins(a: OpenAccount, all: List<OpenAccount>) = all.count { it.community == a.community } > 1

/** Something to do that belongs to one community ("New message"). */
class Doing(val what: String, /** Only these communities (account ids); null: any. */ val only: Set<String>? = null, val act: (OpenAccount) -> Unit)

/**
 * Something new always belongs to one community, and the app says which before anything is written (UI-117). One chosen, or only
 * one there: at once. Else this list, the one last used first ([last], an account id).
 */
@Composable
fun rememberDoing(from: List<OpenAccount>, last: String?, onUsed: (String) -> Unit): (Doing) -> Unit {
    var asking by remember { mutableStateOf<Doing?>(null) }
    asking?.let { d ->
        BelfrySheet(onDismiss = { asking = null }, title = PanesText.which(d.what), modifier = Modifier.testTag("which-community")) {
            ActionGroup {
                for (a in from.filter { d.only == null || it.id in d.only }.sortedBy { if (it.id == last) 0 else 1 }) ActionRow(
                    a.community, onClick = { asking = null; onUsed(a.id); d.act(a) }, sub = if (twins(a, from)) a.world.myAddress else null,
                    leading = { CommunityMark(a, 24.dp) }, modifier = Modifier.testTag("in-community-" + a.id),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    return { d -> if (from.size == 1) { onUsed(from[0].id); d.act(from[0]) } else if (from.isNotEmpty()) asking = d }
}

/**
 * "offline" beside the title while this phone, or a community of this place, has had no connection for some seconds; a tap says which
 * (Xavier: you see what was here before). A word, not a colour: also on e-ink.
 */
@Composable
internal fun OfflineWord(chosen: Chosen) {
    val away = chosen.shown.filter { !it.session.localOnly && !it.status.online }
    var late by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(away.isEmpty()) { late = false; if (away.isNotEmpty()) { kotlinx.coroutines.delay(8_000); late = true } }
    if (late && away.isNotEmpty()) OfflineMark(away, all = away.size == chosen.all.size)
}

@Composable
internal fun OfflineMark(away: List<OpenAccount>, all: Boolean) {
    val c = Belfry.colors
    var why by remember { mutableStateOf(false) }
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Why") { why = true }.padding(horizontal = 6.dp).testTag("offline"), contentAlignment = Alignment.Center) {
        Text("offline", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(c.surface2).padding(horizontal = 8.dp, vertical = 3.dp))
    }
    if (why) BelfrySheet(onDismiss = { why = false }, title = "Offline", modifier = Modifier.testTag("offline-why")) {
        if (all && away.size > 1) Text("This device has no connection.", fontSize = 16.sp, color = c.text)
        else ActionGroup { for (a in away) ActionRow(a.community, onClick = null, sub = "Doesn’t answer just now", leading = { CommunityMark(a, 24.dp) }) }
        Text("You see what was here before.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
    }
}
