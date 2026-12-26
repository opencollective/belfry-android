package sh.belfry.app.ui.places

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.PodIcon
import sh.belfry.app.ui.kit.TimeAndCount
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.shell.AccountsSheet
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Group
import sh.belfry.core.model.World
import sh.belfry.core.model.allPods
import sh.belfry.core.model.groupRequestsFor
import sh.belfry.core.read.Unread


/**
 * Groups (SPEC 19.31; board home/groups-chips): every listed group, mine first (not mine: "open to join" or "by application"),
 * under the chips All · Applications · #tags (CH-123). A tap pushes the group's page; an application's group opens its chat.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun GroupsPlace(onMenu: (() -> Unit)? = null, menuBadge: Int = 0) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val read by session.readState.collectAsState()
    var accounts by rememberSaveable { mutableStateOf(false) }
    val now = session.now()
    // home/groups-chips (Xavier, 2026-12-21; CH-123): every group listed, mine first; one chip at a time:
    // All · Applications (only when there are any) · the tags in use. No "My groups".
    val base = remember(world) { world.allPods().sortedBy { if (world.me in it.members || world.me in it.admins) 0 else 1 } }
    val chips = sh.belfry.core.model.GroupTags.chips(base)
    var chip by rememberSaveable { mutableStateOf(sh.belfry.core.model.GroupTags.ALL) }
    val chosen = chip.takeIf { it in chips } ?: sh.belfry.core.model.GroupTags.ALL
    val list = sh.belfry.core.model.GroupTags.filter(base, chosen)
    Column(Modifier.fillMaxSize().background(c.bg).testTag("groups")) {
        TopBar(
            "Groups",
            subtitle = world.ctx.communityName.ifEmpty { session.community.name },
            onTitleClick = { accounts = true },
            navigation = if (onMenu != null) ({ IconAction(BelfryIcons.Menu, "Menu", onMenu, badge = menuBadge) }) else null,
            actions = { IconAction(BelfryIcons.Plus, "New group", { nav.go(Routes.createPod("general")) }) },
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in chips) {
                FilterChip(
                    selected = chosen == t, onClick = { chip = t }, label = { Text(t, fontSize = 15.sp) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accent, selectedLabelColor = c.onAccent, labelColor = c.text),
                    modifier = Modifier.testTag(if (t == sh.belfry.core.model.GroupTags.ALL) "groups-all" else "groups-tag-" + t.removePrefix("#").lowercase()),
                )
            }
        }
        if (list.isEmpty()) {
            EmptyState(
                "No groups yet",
                text = "A group is a smaller circle inside the town: start one with ＋.",
                icon = BelfryIcons.Pod,
            )
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item(key = "<list>") {
                    Spacer(Modifier.height(4.dp))
                    PlaceCard {
                        list.forEachIndexed { i, g ->
                            if (i > 0) RowDivider()
                            GroupRow(world, g, Unread.channel(world, read, g.id, now), now) { if (sh.belfry.core.model.AppGroups.isAppGroup(g.id)) nav.openChannel(g.id) else nav.go(Routes.pod(g.id)) }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    if (accounts) AccountsSheet(onDismiss = { accounts = false }, go = nav::go)
}

@Composable
internal fun GroupRow(world: World, g: Group, unread: Int, now: Long, onClick: () -> Unit) {
    val c = Belfry.colors
    val mine = world.me in g.members || world.me in g.admins
    val n = g.members.size
    val state = when {
        mine && world.groupRequestsFor(g).isNotEmpty() -> "${world.groupRequestsFor(g).size} asking to join"
        mine && g.isPrivate -> "private"
        // EV-97: an application's or hosts' group is in its event
        mine && sh.belfry.core.model.AppGroups.isAppGroup(g.id) -> sh.belfry.core.model.AppGroupWords.place(world.ctx.appGroups[g.id])
        mine -> world.group(g.knownParent ?: "")?.let { "in ${it.name}" }
        g.closed -> "by application"
        else -> "open to join"
    }
    // home/groups-chips-apps: the last message and when, for a group I read
    val last = if (mine) remember(world, g.id) { world.messages(g.id).lastOrNull() } else null
    val said = last?.let { m ->
        val words = world.activitySnippet(m)
        if (words.isEmpty()) null else (if (m.pubkey == world.me) "You" else sh.belfry.core.typing.Typing.firstName(world.displayName(m.pubkey))) + ": " + words
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag("group-row-" + g.id), verticalAlignment = Alignment.CenterVertically) {
        PodIcon(n, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            if (sh.belfry.app.ui.kit.rememberNameLoading(g.named)) sh.belfry.app.ui.kit.NameSkeleton(Modifier.padding(vertical = 3.dp))
            else Text(sh.belfry.app.ui.kit.shownLine(g.name), fontSize = 16.sp, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (said != null) Text(said, fontSize = 14.sp, color = if (unread > 0) c.text else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull("$n ${if (n == 1) "member" else "members"}", state).joinToString(" · "), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sh.belfry.app.ui.panes.RowCommunity()
        }
        TimeAndCount(last?.let { sh.belfry.app.ui.chat.ChatFormat.short(world, it.at, now) }, unread, Modifier.align(Alignment.Top), color = c.surface2, onColor = c.text)
    }
}
