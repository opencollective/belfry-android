package sh.belfry.app.ui.panes

import androidx.compose.foundation.layout.Box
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
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.places.BelfryMarkView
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
 * The top of a place (the demo's header): "Messages / All communities", or "<community> / Messages" once one is chosen; a tap on
 * it opens the list of my communities. With a single community there is nothing to choose: the name and [alone] under it.
 */
@Composable
fun PlaceHeader(name: String, chosen: Chosen, onChoose: (String?) -> Unit, news: Map<String, Int>, alone: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    if (!chosen.several) { TopBar(name, subtitle = alone, actions = actions); return }
    var open by remember { mutableStateOf(false) }
    val one = chosen.one
    Box(Modifier.fillMaxWidth()) {
        TopBar(
            one?.community ?: name, subtitle = if (one != null) name else PanesText.ALL, onTitleClick = { open = true }, actions = actions,
            modifier = Modifier.testTag("place-header"),
            titleMark = { Icon(BelfryIcons.ChevronDown, contentDescription = PanesText.CHOOSE, tint = Belfry.colors.muted, modifier = Modifier.padding(start = 4.dp).size(16.dp)) },
        )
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
                    else BelfryMarkView(a.session.branding.logo, 20.dp)
                },
                trailingIcon = {
                    if (on) Icon(Icons.Outlined.Check, contentDescription = null, tint = c.text, modifier = Modifier.size(20.dp))
                    else if (n > 0) CountBadge(n)
                },
                onClick = { onDismiss(); onChoose(a?.id) },
                modifier = Modifier.testTag("community-" + (a?.id ?: "all")).semantics { selected = on; if (n > 0) stateDescription = "$n new" },
            )
        }
    }
}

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
class Doing(val what: String, val act: (OpenAccount) -> Unit)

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
                for (a in from.sortedBy { if (it.id == last) 0 else 1 }) ActionRow(
                    a.community, onClick = { asking = null; onUsed(a.id); d.act(a) }, sub = if (twins(a, from)) a.world.myAddress else null,
                    leading = { BelfryMarkView(a.session.branding.logo, 22.dp) }, modifier = Modifier.testTag("in-community-" + a.id),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    return { d -> if (from.size == 1) { onUsed(from[0].id); d.act(from[0]) } else if (from.isNotEmpty()) asking = d }
}
