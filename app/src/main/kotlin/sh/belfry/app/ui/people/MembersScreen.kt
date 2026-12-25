package sh.belfry.app.ui.people

import sh.belfry.app.ui.kit.LinkText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.PlaceNames
import sh.belfry.core.model.World
import sh.belfry.core.model.fold
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.groupRequests
import sh.belfry.core.model.mayModerate
import sh.belfry.core.model.memberKeys
import sh.belfry.core.model.vouchesFor
import sh.belfry.core.net.DirMember
import sh.belfry.core.net.Role as BelfryRole

/**
 * Members (web Directory.tsx; iOS MembersDirectory): my card; at the top, only when something
 * waits, the requests (agents asking to join, people asking to join the belfry, requests to my
 * groups, with vouching); then everyone in the belfry with their role and their own agents, by
 * name, with search. Invite for those who may invite members.
 */
@Composable
fun MembersScreen(
    /** As the place Contacts: its own top (the line under the title, then the actions) in place of ‹ and "Members". */
    header: (@Composable (sub: String, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) -> Unit)? = null,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    val dir by session.members.directory.collectAsState()
    val roles by session.members.roles.collectAsState()
    val membership by session.members.membership.collectAsState()
    // read so the list redraws when an answer is held, undone or accepted (the rows ask the service)
    val acceptedNow by session.members.accepted.collectAsState()
    val heldNow by session.members.held.collectAsState()
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        session.recheckPeople(world.guestJoinKeys)
        try { session.members.refreshDirectory() } catch (e: Exception) { failed = true }
        try { session.members.refreshRequests() } catch (e: Exception) { }
        try { session.members.refreshMembership() } catch (e: Exception) { }
        try { session.members.refreshRoles() } catch (e: Exception) { }
    }
    var q by rememberSaveable { mutableStateOf("") }
    // the belfry's list when it answered, else the people this device knows to be members
    val list: List<DirMember> = dir.ifEmpty {
        world.memberKeys().map { pk -> DirMember(pk, world.realName(pk), roles.members[pk] ?: if (world.isBelfryAdmin(pk)) BelfryRole.ADMIN else null, world.ctx.agents.filterValues { it == pk }.keys.map { it to world.realName(it) }) }
    }
    // canvas v93: a member's own agents fold into "+ N agents" on the member's row; counts never count agents
    val shown = sh.belfry.core.model.MembersFold.lines(list, world.ctx.agents, { world.realName(it) }, q) { world.isAgent(it) }
    val people = sh.belfry.core.model.MembersFold.count(shown, { world.isAgent(it) })
    val total = sh.belfry.core.model.MembersFold.count(sh.belfry.core.model.MembersFold.lines(list, world.ctx.agents, { world.realName(it) }, "") { world.isAgent(it) }) { world.isAgent(it) }
    val mayInvite = world.isCommunityAdmin || (membership.invite == "members" && membership.mayInviteMembers)
    var inviting by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("members")) {
        if (header != null) header("$total ${if (total == 1) "person" else "people"}") {
            if (mayInvite) IconAction(BelfryIcons.Plus, "Invite someone", { inviting = true }, modifier = Modifier.testTag("members-invite"))
        } else TopBar(
            PlaceNames.MEMBERS, subtitle = "$total ${if (total == 1) "person" else "people"}",
            navigation = { BackButton { nav.back() } },
            // inviting/sheet-from-members: the ＋ opens the sheet over this list, it never pushes a screen
            actions = { if (mayInvite) IconAction(BelfryIcons.Plus, "Invite someone", { inviting = true }, modifier = Modifier.testTag("members-invite")) },
        )
        if (inviting) sh.belfry.app.ui.info.InviteToCommunitySheet(onDismiss = { inviting = false })
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item(key = "<search>") {
                BelfryTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("members-search"), placeholder = "Search")
            }
            if (q.isEmpty()) {
                item(key = "<me>") {
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.go(Routes.profile(world.me)) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(world.face(world.me), size = 52.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(world.realName(world.me).ifEmpty { "You" }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                            Text("My card", fontSize = 14.sp, color = c.muted)
                        }
                    }
                    Hairline()
                }
                item(key = "<requests>") { PendingRequestsLine() }
            }
            if (dir.isEmpty() && failed && list.isEmpty()) item(key = "<failed>") {
                Text("The list could not be loaded.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp))
            }
            // people accepted here: in the list at once, in their alphabetical place, "Accepted by you" (UI-78)
            val accepted = if (q.isEmpty() && (acceptedNow.isNotEmpty() || heldNow.isNotEmpty())) session.members.acceptedHere(null, list.mapTo(HashSet()) { it.pubkey }, list.mapTo(HashSet()) { name(world, it).lowercase() }) else emptyList()
            val rows: List<Pair<String, Any>> = (shown.map { name(world, it.member) to it } + accepted.map { it.name.ifEmpty { "Someone" } to it })
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
            var letter = ""
            for ((label, row) in rows) {
                if (row is sh.belfry.core.model.AcceptedHere) {
                    val l = label.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#"
                    if (l != letter) {
                        letter = l
                        item(key = "<l:$l>") { Text(l, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)) }
                    }
                    item(key = "<accepted:${row.key}>") { AcceptedRow(row) }
                    continue
                }
                val line = row as sh.belfry.core.model.MembersFold.Line
                val m = line.member
                val l = name(world, m).firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#"
                if (l != letter) {
                    letter = l
                    item(key = "<l:$l>") { Text(l, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)) }
                }
                item(key = m.pubkey) { MemberRow(world, line, roles, q) { nav.go(Routes.profile(it)) } }
            }
            item(key = "<count>") {
                val n = people + accepted.size
                Text("$n ${if (n == 1) "person" else "people"}", fontSize = 13.sp, color = c.muted, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
        }
        UndoBar(Modifier.navigationBarsPadding())
    }
}

internal fun name(world: World, m: DirMember): String = world.realName(m.pubkey).ifEmpty { m.name }.ifEmpty { World.UNKNOWN }

@Composable
internal fun MemberRow(world: World, line: sh.belfry.core.model.MembersFold.Line, roles: sh.belfry.core.net.RolesInfo, query: String, open: (String) -> Unit) {
    val c = Belfry.colors
    val m = line.member
    val role = m.role?.takeIf { it != BelfryRole.MEMBER }?.let { roles.role(it)?.label ?: if (it == BelfryRole.ADMIN) PlaceNames.STEWARD else null }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open(m.pubkey) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("member-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(world.face(m.pubkey), size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name(world, m), fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val matched = line.matched
            if (matched != null) {
                Text(boldMatch("+ $matched", query, c.text), fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("member-agent-match"))
            } else if (line.agents.isNotEmpty()) {
                Text(sh.belfry.core.model.MembersFold.agentsLine(line.agents.size), fontSize = 13.sp, color = c.muted, modifier = Modifier.testTag("member-agents"))
            }
            sh.belfry.app.ui.panes.RowCommunity()
        }
        if (role != null) {
            Spacer(Modifier.width(10.dp))
            Text(role, fontSize = 13.sp, color = c.muted, maxLines = 1)
        }
    }
}

/** TEXT with the words of QUERY in bold (case and accents ignored). */
private fun boldMatch(text: String, query: String, strong: androidx.compose.ui.graphics.Color): androidx.compose.ui.text.AnnotatedString {
    val folded = fold(text)
    val b = androidx.compose.ui.text.AnnotatedString.Builder(text)
    if (folded.length == text.length) {
        for (w in fold(query).split(' ').filter { it.isNotEmpty() }) {
            var at = folded.indexOf(w)
            while (at >= 0) {
                b.addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold, color = strong), at, at + w.length)
                at = folded.indexOf(w, at + w.length)
            }
        }
    }
    return b.toAnnotatedString()
}
