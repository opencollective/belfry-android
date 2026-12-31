package sh.belfry.app.ui.panes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.cards.GroupJoinChoices
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.OutsideFace
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.Outside
import sh.belfry.core.model.GroupJoin
import sh.belfry.core.model.NewConversation
import sh.belfry.core.model.NewMessage
import sh.belfry.core.model.NewMessage.Kind
import sh.belfry.core.model.NewMessage.Pick
import sh.belfry.core.model.fold
import sh.belfry.core.model.isGuest

/** What an address turned out to be. */
private sealed interface Found {
    data class Person(val pick: Pick) : Found
    data object Nobody : Found
    /** This community doesn't write to other Nostr addresses. */
    data object Off : Found
    data object Failed : Found
}

/**
 * New message over all my communities (Xavier, 28 Dec 2026; boards multi/new-message): the contacts of each with a search, somebody
 * else by e-mail or Nostr address. One: the conversation. Several of one community: a group there. An address is asked of one
 * community only: the one it names when that is mine, else the one I write from (PRIV-56).
 */
@Composable
fun NewMessageScreen() {
    val c = Belfry.colors
    val nav = LocalNav.current
    val all = rememberOpenAccounts()
    val picks = remember { mutableStateListOf<Pick>() }
    var typed by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var asMail by remember { mutableStateOf("") }
    var fromId by remember { mutableStateOf<String?>(null) }
    var choosingFrom by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(all.map { it.id }) { for (a in all) try { a.session.members.refreshDirectory() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }

    val lists = all.map { a -> a to listsOf(a) }
    fun pick(a: OpenAccount, p: NewConversation.Pick) = Pick(a.id, a.community, Kind.MEMBER, p.pubkey, p.name, a.world.isGuest(p.pubkey))
    val contacts = lists.flatMap { (a, l) -> (l.agents + l.members).map { pick(a, it) } }.sortedWith(compareBy({ fold(it.name) }, { it.community }))
    val recent = lists.flatMap { (a, l) -> l.recent.map { p -> (a.dms.threads.firstOrNull { it.conv == "n:" + p.pubkey }?.last?.at ?: 0L) to pick(a, p) } }.sortedByDescending { it.first }.take(NewConversation.RECENT).map { it.second }
    fun account(id: String) = all.firstOrNull { it.id == id }

    // ---- an address: who it is
    val q = typed.trim().lowercase()
    val mail = NewMessage.isMail(q)
    val address = mail || Outside.looksOutside(q)
    val mine = all.filter { it.world.myAddress != null }
    val from = mine.firstOrNull { it.id == fromId } ?: mine.firstOrNull() ?: all.firstOrNull()
    val home = if (mail) all.firstOrNull { it.session.community.isOwnDomain(q.substringAfterLast('@')) } else null
    val asked = home ?: from
    var got by remember { mutableStateOf<Pair<String, Found>?>(null) }
    LaunchedEffect(q, asked?.id, round) {
        got = null
        val a = asked
        if (!address || a == null) return@LaunchedEffect
        delay(450)
        got = (q + a.id) to lookUp(a, q, own = home != null)
    }
    val found = got?.takeIf { asked != null && it.first == q + asked.id }?.second
    val letter = if (mail && from != null && from in mine) Pick(from.id, from.community, Kind.MAIL, q, q, line = "An e-mail conversation") else null
    // an e-mail only when nobody answers to it, or when I say so: never because an answer didn't come
    val one = if (!address) null else if (asMail == q) letter else (found as? Found.Person)?.pick ?: letter.takeIf { found == Found.Nobody || found == Found.Off }

    val chosen = if (one != null && picks.none { it.key == one.key }) picks + one else picks.toList() // (an address known counts without a tap)
    val stop = NewMessage.stop(chosen, contacts) { id -> account(id)?.guest == false }
    fun toggle(p: Pick) { if (!picks.removeAll { it.key == p.key }) picks += p; typed = ""; asMail = "" }
    fun open(a: OpenAccount, route: (sh.belfry.app.ui.nav.Nav) -> Unit) { nav.back(); route(a.nav) }
    val next = {
        if (chosen.size > 1) { for (p in chosen) if (picks.none { it.key == p.key }) picks += p; typed = ""; naming = true }
        else chosen.singleOrNull()?.let { p -> account(p.account)?.let { a -> open(a) { it.go(Routes.conversation(p.conv)) } } }
        Unit
    }

    if (naming) {
        val a = picks.firstOrNull()?.let { account(it.account) }
        BackHandler { naming = false }
        if (a != null) NewGroupOf(a, picks.toList(), onBack = { naming = false }) { id -> open(a) { it.openChannel(id) } } else naming = false
        return
    }
    Column(Modifier.fillMaxSize().background(c.bg).imePadding().testTag("new-message")) {
        TopBar("New message", navigation = { IconAction(BelfryIcons.Close, "Cancel", { nav.back() }) }, actions = {
            val ready = chosen.isNotEmpty() && stop == null
            TextButton(onClick = next, enabled = ready, modifier = Modifier.testTag("new-next")) { Text("Next", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (ready) c.text else c.faint) }
        })
        if (picks.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in picks.toList()) Row(
                Modifier.clip(CircleShape).background(c.surface2).clickable(role = Role.Button, onClickLabel = "Remove ${p.name}") { toggle(p) }.heightIn(min = 40.dp).padding(start = 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PickFace(p, account(p.account), 26.dp)
                Text(p.first, fontSize = 15.sp, color = c.text, modifier = Modifier.padding(horizontal = 6.dp))
                Icon(BelfryIcons.Close, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp))
            }
        }
        BelfryTextField(
            typed, { typed = it; asMail = "" }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("new-to"), placeholder = "Search, or type an address or an e-mail",
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email), autoFocus = true,
        )
        stop?.let { s ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("new-stop")) {
                Text(s.words, fontSize = 15.sp, lineHeight = 20.sp, color = c.text)
                s.swap?.let { (out, other) -> Quiet("There is also a ${other.name} in ${other.community} · Use") { val i = picks.indexOfFirst { it.key == out.key }; if (i >= 0) picks[i] = other } }
            }
        }
        val hits = if (q.isEmpty()) contacts else fold(typed.trim()).let { words -> contacts.filter { fold(it.name).contains(words) } }
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().testTag("new-list")) {
            if (address) {
                if (one != null) item { PickRow(one, account(one.account), true, tag = if (one.kind == Kind.OUTSIDE) "new-outside" else "new-found") { toggle(one) } }
                else if (found == null) item { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Spinner(size = 16.dp); Hint("Looking for $q…", Modifier.padding(start = 10.dp)) } }
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        when {
                            one != null -> Unit
                            found == Found.Failed -> {
                                Hint("$q couldn’t be checked just now.")
                                Quiet("Try again") { round++ }
                                if (letter != null) Quiet("Send as e-mail") { asMail = q }
                            }
                            mail && (found == Found.Nobody || found == Found.Off) -> Hint("None of your communities gives you an e-mail address to write from.")
                            found == Found.Nobody -> Hint(if (q.startsWith("npub1")) "Nobody found for this address." else "Nobody answers at $q.")
                            found == Found.Off -> Hint("Messages to other Nostr addresses are off in ${asked?.community.orEmpty()}.")
                        }
                        // whose address it goes out from, when it isn't to a member
                        if (one != null && one.kind != Kind.MEMBER && from != null && one.account == from.id) ActionGroup(Modifier.padding(top = 12.dp)) {
                            ActionRow("From", onClick = if (mine.size > 1) ({ choosingFrom = true }) else null, value = from.world.myAddress ?: from.community, chevron = mine.size > 1, modifier = Modifier.testTag("new-from"))
                        }
                    }
                }
            } else {
                if (q.isEmpty() && picks.isEmpty() && recent.isNotEmpty()) {
                    item { SectionTitle("Recent", Modifier.padding(horizontal = 16.dp)) }
                    items(recent, key = { "r" + it.key }) { p -> PickRow(p, account(p.account), false) { toggle(p) } }
                }
                if (hits.isNotEmpty()) {
                    item { SectionTitle("Contacts", Modifier.padding(horizontal = 16.dp).testTag("new-contacts")) }
                    items(hits, key = { it.key }) { p -> PickRow(p, account(p.account), picks.any { it.key == p.key }) { toggle(p) } }
                } else item { Hint(if (q.isNotEmpty()) "Nobody found for “${typed.trim()}”." else "No contacts yet. Type an e-mail address.", Modifier.padding(16.dp)) }
            }
        }
    }
    if (choosingFrom) BelfrySheet(onDismiss = { choosingFrom = false }, title = "From") {
        ActionGroup { for (a in mine) ActionRow(a.world.myAddress.orEmpty(), onClick = { fromId = a.id; choosingFrom = false }, sub = a.community, leading = { CommunityMark(a, 24.dp) }) }
    }
}

/** Asks community A who ADDRESS is; [own]: it is one of its own (its own names, nothing outside). */
private suspend fun lookUp(a: OpenAccount, address: String, own: Boolean): Found {
    fun person(key: String, kind: Kind, name: String, line: String?) = Found.Person(Pick(a.id, a.community, kind, key, name, a.world.isGuest(key), line))
    return try {
        if (own) {
            val conv = a.session.convFor(address) ?: return Found.Nobody
            val key = conv.removePrefix("n:")
            if (key == conv) Found.Nobody else person(key, Kind.MEMBER, a.world.realName(key).ifEmpty { address }, address)
        } else if (!a.session.outside.here()) Found.Off
        else a.session.outside.lookup(address).let { l ->
            val p = l.profile
            person(p.pubkey, if (l.inside) Kind.MEMBER else Kind.OUTSIDE, p.shown, if (l.inside) p.nip05 else Outside.ON_NOSTR + (p.nip05?.let { " · $it" } ?: ""))
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: sh.belfry.core.engine.ActionException) {
        when (e.code) { "unknown", "invalid" -> Found.Nobody; "off" -> Found.Off; else -> Found.Failed }
    } catch (e: Exception) { Found.Failed }
}

@Composable
internal fun listsOf(a: OpenAccount): NewConversation.Lists {
    val directory by a.session.members.directory.collectAsState()
    return remember(a.world, a.dms, directory) { NewConversation.lists(a.world, a.dms.threads, directory, setOfNotNull(a.world.ctx.groupsKey, a.world.ctx.bridgeKey, a.world.ctx.belfryKey)) }
}

@Composable
internal fun PickFace(p: Pick, a: OpenAccount?, size: Dp) {
    when (p.kind) {
        Kind.MAIL -> Box(Modifier.size(size).clip(CircleShape).background(Belfry.colors.surface2), contentAlignment = Alignment.Center) { Icon(BelfryIcons.Mail, contentDescription = null, tint = Belfry.colors.muted, modifier = Modifier.size(size * 0.55f)) }
        Kind.OUTSIDE -> OutsideFace(p.id, size)
        Kind.MEMBER -> if (a != null) Avatar(a.world.face(p.id), size = size) else Avatar(p.id, p.name, size = size)
    }
}

@Composable
internal fun PickRow(p: Pick, a: OpenAccount?, on: Boolean, tag: String = "new-person", onToggle: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { onToggle() }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PickFace(p, a, 38.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (p.kind != Kind.MAIL && a != null) { CommunityMark(a, 14.dp); Spacer(Modifier.size(5.dp)) }
                Text((p.line ?: p.community) + if (p.guest) " · guest" else "", fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) c.accent else c.bg).border(1.5.dp, if (on) c.accent else c.faint, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Icon(BelfryIcons.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable private fun Hint(t: String, modifier: Modifier = Modifier) = Text(t, modifier, fontSize = 15.sp, lineHeight = 20.sp, color = Belfry.colors.muted)

@Composable
private fun Quiet(t: String, onClick: () -> Unit) = BusyButton(t, onClick = { onClick() }, small = true, kind = ButtonKind.Ghost, modifier = Modifier.padding(top = 8.dp))

/** Several people of one community: a group there (boards multi/new-group). */
@Composable
private fun NewGroupOf(a: OpenAccount, people: List<Pick>, onBack: () -> Unit, onMade: (String) -> Unit) {
    val c = Belfry.colors
    var name by remember { mutableStateOf("") }
    // a guest can't read an encrypted group
    val guests = people.any { it.guest }
    var join by remember { mutableStateOf(if (guests) GroupJoin.OPEN else GroupJoin.PRIVATE) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(c.bg).imePadding().testTag("new-group")) {
        TopBar("New group", subtitle = a.community, navigation = { BackButton(onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (p in people) Column(horizontalAlignment = Alignment.CenterHorizontally) { PickFace(p, a, 52.dp); Text(p.first + if (p.guest) " (guest)" else "", fontSize = 13.sp, color = c.text) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Avatar(a.world.face(a.world.me), size = 52.dp); Text("You", fontSize = 13.sp, color = c.text) }
            }
            BelfryTextField(name, { name = it.take(100) }, Modifier.testTag("new-group-name"), placeholder = "A name for the group", autoFocus = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            SectionTitle("Who can join")
            GroupJoinChoices(join, { join = it }, choices = if (guests) listOf(GroupJoin.OPEN) else listOf(GroupJoin.PRIVATE, GroupJoin.CLOSED, GroupJoin.OPEN))
            Hint(join.reads(a.community), Modifier.padding(top = 8.dp))
            SectionTitle("Lives in")
            ActionGroup { ActionRow(a.community, onClick = null, leading = { CommunityMark(a, 22.dp) }) }
            Hint("Everyone picked is in ${a.community}, so the group lives there.", Modifier.padding(top = 8.dp))
            error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(16.dp))
        }
        BusyButton(
            "Create", { error = null; onMade(a.session.createPod(name.trim(), "", "general", join.access(), people.map { it.id })) },
            modifier = Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding().testTag("new-group-create"), enabled = name.isNotBlank(), onError = { error = (it as? sh.belfry.core.engine.ActionException)?.message ?: "The group couldn’t be made. Try again." },
        )
    }
}
