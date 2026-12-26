package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.push.AndroidPush
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ChannelGlyph
import sh.belfry.app.ui.kit.ChannelIcon
import sh.belfry.app.ui.kit.Chip
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.plainLine
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.DmThread
import sh.belfry.core.markdown.Markdown
import sh.belfry.core.model.World
import sh.belfry.core.model.isAgent

/**
 * The face of a conversation (canvas home/messages, SPEC 19.59): the other person; for an e-mail
 * thread the correspondent's picture from the belfry, else their initials, with a small envelope
 * on the corner. Never an envelope as the face.
 */
@Composable
internal fun ConvFace(conv: String, dms: DmSnapshot, world: World, size: Dp = 44.dp) {
    if (dms.isMail(conv)) {
        MailFaceView(dms.mailAddress(conv), dms.convName(conv, world), size = size)
    } else if (dms.isOutside(conv)) {
        OutsideFace(sh.belfry.core.dm.Outside.key(conv), size)
    } else {
        val peer = dms.peers(conv).firstOrNull() ?: world.me
        Avatar(world.face(peer), size = size)
    }
}

/**
 * Direct messages and e-mail in one place: members by NIP-17, anyone else by e-mail through the
 * belfry. Your address here is name@domain; mail to it lands here too.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MessagesScreen(
    /** Navigation v2: the bar's Messages place (a root: ☰ or nothing, never ‹). */
    place: Boolean = false,
    onMenu: (() -> Unit)? = null,
    menuBadge: Int = 0,
) {
    // while this is on screen, a "dm" push is not shown (the person is reading their messages)
    val account = LocalSession.current.accountId
    DisposableEffect(account) {
        AndroidPush.dmShown(account, true)
        onDispose { AndroidPush.dmShown(account, false) }
    }
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val address = world.myAddress
    // Notes to myself first, always (also when empty), then every other conversation (SPEC 19.66)
    val rows = dms.messagesRows
    val now = session.now()
    val seal by session.encryption.state.collectAsState()
    val enc3 by session.enc3State.collectAsState()
    // format 3, part 5 (SPEC 19.85): on a format-3 belfry the version-1 Allow / waiting / Start fresh screens never show
    val dev by rememberEnc3Device()
    // the one switch for version-1 lock screens (Session.format3Here): never on a format-3 belfry, runtime up or not
    val f3here by session.format3Here.collectAsState()
    val v1Off = dev.on || f3here
    // All · Agents (boards messages/filter-*, Messages v32; Xavier, 2026-12-07); a chip per hashtag may join later
    var filter by rememberSaveable { mutableStateOf(MessagesFilter.ALL) }
    val agentsOnly = filter == MessagesFilter.AGENTS
    // a conversation with agents only (a community's agents too), never e-mail nor Notes to myself
    val withAgents = remember(rows, world) { rows.filter { !it.notes && agentsOnlyConv(it.conv, dms, world) }.map { it.conv }.toSet() }
    // my agents I have not written with yet: a row each, so the filter shows every one of mine
    val myAgents = remember(world) { world.ctx.agents.filterValues { it == world.me }.keys.sortedBy { world.realName(it).lowercase() } }
    val quiet = remember(agentsOnly, myAgents, rows) { if (agentsOnly) myAgents.filter { a -> rows.none { it.conv == "n:$a" } } else emptyList() }
    val shown = remember(agentsOnly, rows, withAgents) { if (agentsOnly) rows.filter { it.conv in withAgents } else rows }
    val typing by session.typing.collectAsState()
    // who may add an agent: as on Me → Agents (not a guest, not an agent)
    val mayAdd = !world.amGuest && !world.isAgent(world.me)
    var addingAgent by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        // the address small under the title; a tap copies it (home/messages, Home canvas v4)
        val context = androidx.compose.ui.platform.LocalContext.current
        var copied by remember { mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2_000); copied = false } }
        TopBar(
            "Messages", subtitle = if (copied) "Copied" else address,
            onTitleClick = address?.let { a -> { sh.belfry.app.ui.kit.copyText(context, a, "Address"); copied = true } },
            navigation = when {
                !place -> ({ BackButton { nav.back() } })
                onMenu != null -> ({ IconAction(BelfryIcons.Menu, "Menu", onMenu, badge = menuBadge) })
                else -> null
            },
            actions = { IconAction(BelfryIcons.Plus, "New message", { nav.go(Routes.NEW_CONVERSATION) }) },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in MessagesFilter.entries) {
                FilterChip(
                    selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 15.sp, fontWeight = if (filter == f) FontWeight.SemiBold else FontWeight.Normal) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accent, selectedLabelColor = c.onAccent, labelColor = c.text),
                    modifier = Modifier.testTag("messages-filter-" + f.name.lowercase()),
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(vertical = 6.dp)) {
            item(key = "notices") { MessagesNotices(requests = !agentsOnly) }
            items(shown, key = { it.conv }, contentType = { if (it.notes) "notes" else "thread" }) { r ->
                val t = r.thread
                // encrypted/list: no lock in the list on a format-3 belfry (SPEC 19.84 / 19.86), the version-1 locked look neither
                val f3 = session.enc3View?.format3 == true || v1Off
                if (r.notes) NotesRow(r, dms, world, now, sealed = seal.seal(r.conv) != null && !f3, locked = !f3 && r.conv in seal.locked) { nav.go(Routes.conversation(r.conv)) }
                else if (t != null) ThreadRow(t, dms, world, now, typing = typing, locked = !f3 && t.conv in seal.locked) { nav.go(Routes.conversation(t.conv)) }
            }
            if (agentsOnly) {
                items(quiet, key = { "quiet:$it" }) { a -> QuietAgentRow(a, world) { nav.go(Routes.conversation("n:$a")) } }
                if (shown.isEmpty() && quiet.isEmpty()) {
                    item(key = "no-agents") {
                        EmptyState(
                            "No agents yet",
                            text = "An agent is an AI assistant, like Claude or ChatGPT, that joins ${world.ctx.communityName.ifEmpty { session.community.name }} as yours. " +
                                "It reads the channels you choose, answers you here, and can take notes or keep to-dos. Everyone sees it is your agent.",
                            icon = Icons.Outlined.AutoAwesome,
                            action = if (mayAdd) ({
                                BusyButton("Add an agent", onClick = { addingAgent = true }, icon = BelfryIcons.Plus, small = true, modifier = Modifier.testTag("messages-add-agent"))
                            }) else null,
                            modifier = Modifier.testTag("messages-no-agents"),
                        )
                    }
                } else if (mayAdd && (myAgents.isEmpty() || world.isCommunityAdmin)) {
                    // with agents: Add an agent at the end of the list (one agent each; stewards have no limit)
                    item(key = "add-agent") {
                        sh.belfry.app.ui.kit.ActionRow("Add an agent", onClick = { addingAgent = true }, icon = BelfryIcons.Plus, modifier = Modifier.padding(horizontal = 4.dp).testTag("messages-add-agent"))
                    }
                }
            }
            // part 5 (encrypted/new-list, new-asked, transition, lost-all): where the oldest conversations are
            if (dev.on && !agentsOnly) item(key = "enc3-earlier") { Enc3EarlierLine(EarlierWhere.LIST) }
            if (!agentsOnly && rows.none { !it.notes }) {
                item(key = "empty") {
                    EmptyState(
                        "No messages yet",
                        text = "Members can write to you here, and anyone can e-mail you at ${address ?: "you@${session.community.shownDomain}"}.",
                        icon = BelfryIcons.Mail,
                    )
                }
            }
            if (!agentsOnly) item(key = "new") {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    BusyButton(
                        "New message", onClick = { nav.go(Routes.NEW_CONVERSATION) }, kind = ButtonKind.Ghost, icon = BelfryIcons.Plus,
                        modifier = Modifier.fillMaxWidth().testTag("messages-new"),
                    )
                }
            }
        }
    }
    if (addingAgent) AddAgentDialog(onDismiss = { addingAgent = false })
}

/**
 * What stands over the conversations until it is dealt with: this device's set-up, the cards of new devices, what can't be read
 * yet, first messages from outside. One account's, in the order they always had; nothing at all when nothing waits. In a list
 * that mixes communities it says whose it is.
 */
@Composable
internal fun MessagesNotices(requests: Boolean = true) {
    val session = LocalSession.current
    val dms = LocalDms.current
    val nav = LocalNav.current
    val seal by session.encryption.state.collectAsState()
    val enc3 by session.enc3State.collectAsState()
    val dev by rememberEnc3Device()
    val f3here by session.format3Here.collectAsState()
    val v1Off = dev.on || f3here
    Column(Modifier.fillMaxWidth()) {
        // format 3 (SPEC 19.82): this device not on its list after 60 s, or the twenty-first (part 4 draws the final screens)
        if (enc3.line != null) Enc3SetupLine(enc3)
        // signed in here again (§16.6): what was written before and goes now; what is older waits for Try again or Discard
        val status = sh.belfry.app.ui.nav.LocalStatus.current
        val going = dms.resendingCount + status.going
        val unsent = dms.unsentCount + status.unsent
        if (going > 0) Enc3CountLine(sh.belfry.core.enc.EncDeviceText.resending(going), "enc3-resending", BelfryIcons.Info)
        if (unsent > 0) Enc3CountLine(sh.belfry.core.enc.EncDeviceText.unsent(unsent), "enc3-unsent", BelfryIcons.Info)
        // §25: what earlier versions had hidden is back, said once; one person: a tap opens their conversation
        MessagesBack()
        // part 5: the warnings, the card of each device added to my list, the lines said once (on top, until answered)
        if (dev.on) Enc3DeviceCards()
        // format 3 (SPEC 19.83, §9): messages whose key isn't here yet, or that have no copy for this device (part 5 adds Ask)
        if (dms.unreadableCount > 0 && !dev.on) Enc3CountLine(sh.belfry.core.enc.EncText.unreadable(dms.unreadableCount), "enc3-unreadable")
        if (dms.openingCount > 0) Enc3CountLine(sh.belfry.core.enc.EncText.opening(dms.openingCount), "enc3-opening")
        // a device of mine added without a prompt here (canvas v183): on top, until answered
        if (!v1Off && (seal.added.isNotEmpty() || seal.removedJoinerAt > 0L)) AddedDeviceCards()
        // a new device (canvas messages/encryption-new-device): earlier messages are locked here; and
        // sealed messages that came but can't be opened here show in no conversation, so the banner
        // says how many wait (Xavier's mail to himself on a phone not yet allowed, 2026-11-22)
        val waitingN = maxOf(dms.lockedCount, seal.demoWaiting)
        if (v1Off) {
            // format 3: version-1 messages this device never had are the same Ask (encrypted/transition), at the bottom
        } else if (seal.waitingFor.isNotEmpty() && !seal.earlierLocked) {
            // an older device, a letterbox behind (canvas Messages v8 messages/encryption-waiting-device, sealed.md
            // §5.7): nothing is locked; the newer messages wait for the device that added itself
            if (waitingN > 0) WaitingForLine(seal, waitingN)
        } else if (seal.earlierLocked || dms.lockedCount > 0) {
            val title = if (dms.lockedCount > 0) sh.belfry.core.model.SealedText.waitingMessages(dms.lockedCount) else sh.belfry.core.model.SealedText.BANNER_TITLE
            // waiting to be added: the device that holds the key, by name, and when this one asked (Messages v5)
            EarlierLockedBanner(title, seal.takeIf { it.earlierLocked }) { nav.go(Routes.UNLOCK_STEPS) }
        } else if (seal.waitingKeys) {
            // added, the key on its way (messages/encryption-locked-added): goes by itself
            AddedHereBanner(seal)
        }
        // messages/outside-requests-row: first messages from outside wait here, not among the conversations (MSG-99)
        if (requests && dms.requests.isNotEmpty()) MessageRequestsRow(dms.requests)
    }
}

/** The Messages list's chips (boards messages/filter-*). Tags `messages-filter-all`, `messages-filter-agents`. */
enum class MessagesFilter(val label: String) { ALL("All"), AGENTS("Agents") }

/** A conversation whose other people are all agents (not e-mail, not Notes to myself). */
internal fun agentsOnlyConv(conv: String, dms: DmSnapshot, world: World): Boolean {
    if (dms.isMail(conv)) return false
    val others = dms.peers(conv).filter { it != world.me }
    return others.isNotEmpty() && others.all { world.isAgent(it) }
}

/** The one other person of a conversation when that is an agent: its row carries the Agent chip (board messages/filter-all). */
internal fun agentPeer(conv: String, dms: DmSnapshot, world: World): String? {
    if (dms.isMail(conv)) return null
    return dms.peers(conv).filter { it != world.me }.singleOrNull()?.takeIf { world.isAgent(it) }
}

/** The small "Agent" chip after a name. */
@Composable
internal fun AgentChip() {
    Chip("Agent", icon = Icons.Outlined.AutoAwesome, modifier = Modifier.testTag("agent-chip"))
}

/** One of my agents I have not written with yet (board messages/filter-agents): opens our conversation. */
@Composable
internal fun QuietAgentRow(agent: String, world: World, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("messages-quiet-agent"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(world.face(agent), size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(world.displayName(agent), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                AgentChip()
            }
            Text("No messages yet", fontSize = 14.sp, color = c.muted, maxLines = 1)
            sh.belfry.app.ui.panes.RowCommunity()
        }
    }
}

/**
 * Notes to myself (docs/one-shape.md, canvas messages/notes-list): the first row, pinned for good. The
 * notes icon, the name with a pin, the last note (a small lock before it when sealed) or "Only you can
 * read these". Never a count: it is never unread.
 */
@Composable
internal fun NotesRow(row: sh.belfry.core.dm.MessagesRow, dms: DmSnapshot, world: World, now: Long, sealed: Boolean, locked: Boolean, onClick: () -> Unit) {
    val c = Belfry.colors
    val last = row.thread?.last
    val preview = if (last == null) sh.belfry.core.model.Notes.EMPTY_PREVIEW
    else dms.fileLine(last) ?: world.plainLine(last.text).lineSequence().firstOrNull { it.isNotBlank() } ?: ""
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("notes-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.text), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(BelfryIcons.Note, contentDescription = null, tint = c.bg, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sh.belfry.core.model.Notes.TITLE, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                androidx.compose.material3.Icon(BelfryIcons.Pin, contentDescription = sh.belfry.core.model.Notes.PINNED, tint = c.muted, modifier = Modifier.size(14.dp).testTag("notes-pin"))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = if (locked) Modifier.testTag("seal-locked-row") else Modifier) {
                if (locked || (sealed && last != null)) {
                    androidx.compose.material3.Icon(BelfryIcons.Lock, contentDescription = if (locked) null else sh.belfry.core.model.Notes.LOCK, tint = c.muted, modifier = Modifier.size(14.dp).testTag("notes-row-lock"))
                    Spacer(Modifier.width(5.dp))
                }
                Text(if (locked) sh.belfry.core.model.SealedText.LOCKED_HERE else preview, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            sh.belfry.app.ui.panes.RowCommunity()
        }
        if (last != null) sh.belfry.app.ui.kit.TimeAndCount(ChatFormat.short(world, last.at, now), 0, Modifier.align(Alignment.Top))
    }
}

@Composable
internal fun ThreadRow(t: DmThread, dms: DmSnapshot, world: World, now: Long, typing: sh.belfry.core.typing.TypingState, locked: Boolean = false, onClick: () -> Unit) {
    val c = Belfry.colors
    val mail = dms.isMail(t.conv)
    // every row: a face, the name in bold, one line: the subject for an e-mail thread, else the last message
    val title = remember(t.conv, mail, dms, world) {
        if (mail || dms.isOutside(t.conv)) dms.convName(t.conv, world) else if (dms.peers(t.conv).let { it.isEmpty() || it == listOf(world.me) }) sh.belfry.core.model.Notes.TITLE else dms.convName(t.conv, world)
    }
    val preview = remember(t.conv, t.last.rid, t.last.text, mail, dms, world) {
        if (mail) dms.threadName(t.conv) else {
            val first = dms.fileLine(t.last) ?: world.plainLine(t.last.text).lineSequence().firstOrNull { it.isNotBlank() } ?: if (t.last.attachments.isNotEmpty()) "Attachment" else ""
            (if (t.last.mine) "You: " else "") + first
        }
    }
    val others = if (mail) emptyList<String>() else dms.peers(t.conv).filter { it != world.me }
    val oneToOne = others.size == 1
    // board messages/writing-list: whoever writes here (never e-mail, never Notes to myself)
    val writer = if (others.isEmpty()) null else typing.who(sh.belfry.core.typing.TypingPlace.dm(t.conv)) { pk -> if (t.last.from == pk) t.last.at else 0L }.firstOrNull()
    val agent = agentPeer(t.conv, dms, world)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("conv-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConvFace(t.conv, dms, world)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, fontWeight = if (t.unread > 0) FontWeight.Bold else FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                // a conversation with an agent carries the Agent chip (board messages/filter-all)
                if (agent != null) { Spacer(Modifier.width(6.dp)); AgentChip() }
            }
            if (locked) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("seal-locked-row")) {
                    androidx.compose.material3.Icon(BelfryIcons.Lock, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(sh.belfry.core.model.SealedText.LOCKED_HERE, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else if (writer != null) {
                // board messages/writing-list: "writing…" in blue in place of the last message; a group says who
                // (semi-bold: on e-ink the weight carries it, not the hue)
                val words = if (oneToOne) sh.belfry.core.typing.Typing.LIST_WORD else sh.belfry.core.typing.Typing.firstName(world.displayName(writer)) + " is writing…"
                Text(words, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = sh.belfry.app.ui.kit.leadColor(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("dm-row-typing"))
            } else {
                Text(preview, fontSize = 14.sp, color = if (t.unread > 0) c.text else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            sh.belfry.app.ui.panes.RowCommunity()
        }
        sh.belfry.app.ui.kit.TimeAndCount(ChatFormat.short(world, t.last.at, now), t.unread, Modifier.align(Alignment.Top), color = c.orange, onColor = c.bg)
    }
}

/** "2 private messages that this app had hidden by mistake are back: Lina Moreau." A tap: read; with one conversation it opens. */
@Composable
internal fun MessagesBack() {
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    val back = LocalDms.current.back
    if (back.isEmpty()) return
    val convs = back.map { it.conv }.distinct()
    androidx.compose.foundation.layout.Box(
        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = if (convs.size == 1) "Open the conversation" else "Hide this") {
            session.backSaid(); convs.singleOrNull()?.let { nav.go(Routes.conversation(it)) }
        },
    ) { Enc3CountLine(sh.belfry.core.enc.EncText.back(back.size, back.map { world.displayName(it.from) }), "dm-back", BelfryIcons.Info) }
}
