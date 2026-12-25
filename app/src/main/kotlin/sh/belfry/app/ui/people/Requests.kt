@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.SendMarkButton
import sh.belfry.app.ui.chat.SendMarkGlyph
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.LinkText
import sh.belfry.app.ui.kit.SwipeAct
import sh.belfry.app.ui.kit.SwipeRow
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.AcceptedHere
import sh.belfry.core.model.AcceptedMark
import sh.belfry.core.model.RefusedDecision
import sh.belfry.core.model.Req
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.Requests
import sh.belfry.core.model.World
import sh.belfry.core.model.groupReq
import sh.belfry.core.model.waitingReqs
import sh.belfry.core.outbox.SendMark

// Requests to join as rows (UI-78, ONB-84; Home canvas row "Accept / Decline are instant", note n-home-instant; the web's
// src/ui/Requests.tsx at open-belfry/chat effd96a / bca4d9e). Every rule and word is core `model/Requests.kt`.

private val ACCEPT_GREEN = Color(0xFF2E9E4F)
private val DECLINE_RED = Color(0xFFE5352B)
private val MINE_BLUE = Color(0xFF2F7BE6)
private val FAILED_RED = Color(0xFFB3261E)
private val FAILED_RED_DARK = Color(0xFFFF6961)

/** Everything waiting for me, newest first, without the decisions held for Undo (Members' line and Pending requests). */
@Composable
private fun rememberWaiting(): List<Req> {
    val world = LocalWorld.current
    val session = LocalSession.current
    val people by session.members.requests.collectAsState()
    val agents by session.members.agentRequests.collectAsState()
    val membership by session.members.membership.collectAsState()
    val held by session.members.held.collectAsState()
    val hidden = held.map { it.key }.toSet()
    return remember(world, people, agents, membership, hidden) { world.waitingReqs(people, agents, membership, session.community.name, hidden) }
}

/**
 * Members' one line "N pending requests" (ONB-89, Xavier 2026-12-09; board home/members-pending-line): opens Pending requests;
 * nothing when nothing waits.
 */
@Composable
fun PendingRequestsLine() {
    val c = Belfry.colors
    val nav = LocalNav.current
    val list = rememberWaiting()
    if (list.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = RequestText.pendingLabel(list.size)) { nav.go(Routes.PENDING_REQUESTS) }
                .padding(horizontal = 16.dp, vertical = 14.dp).testTag("requests-pending"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(BelfryIcons.PersonAdd, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(RequestText.pending(list.size), fontSize = 16.sp, color = c.text)
                sh.belfry.app.ui.panes.RowCommunity()
            }
            CountBadge(list.size)
            Spacer(Modifier.width(6.dp))
            Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        }
        Hairline()
    }
}

/** The info bubble on Pending requests: once its × is tapped it never comes back on this device. */
object PendingInfo {
    private const val PREFS = "requests"
    private const val K_DISMISSED = "info-dismissed"
    fun dismissed(c: android.content.Context): Boolean = c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(K_DISMISSED, false)
    fun dismiss(c: android.content.Context) { c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean(K_DISMISSED, true).apply() }
}

/**
 * Pending requests (ONB-89; board home/members-request-post): the info bubble until dismissed, then every request waiting for
 * me as a row (reactions, replies; a tap opens it; whoever decides swipes, Undo for 8 s).
 */
@Composable
fun PendingRequestsScreen() {
    val c = Belfry.colors
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val list = rememberWaiting()
    val world = LocalWorld.current
    val refused = remember(world, list) { session.members.refused() }
    var infoGone by remember { mutableStateOf(PendingInfo.dismissed(context)) }
    LaunchedEffect(Unit) {
        try { session.members.refreshRequests() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
    }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("requests-list")) {
        TopBar(RequestText.PENDING_TITLE, subtitle = session.community.name, navigation = { BackButton { nav.back() } })
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (!infoGone) item(key = "<info>") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2)
                        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp).testTag("requests-info"),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(BelfryIcons.Shield, contentDescription = null, tint = MINE_BLUE, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(RequestText.PENDING_INFO, fontSize = 14.sp, lineHeight = 19.sp, color = c.text, modifier = Modifier.weight(1f))
                    IconAction(BelfryIcons.Close, RequestText.PENDING_DISMISS, { PendingInfo.dismiss(context); infoGone = true }, modifier = Modifier.testTag("requests-info-dismiss"))
                }
            }
            if (list.isEmpty()) item(key = "<none>") {
                Text(RequestText.NOTHING_WAITS, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("requests-none"))
            }
            for (r in list) item(key = r.key) { RequestRow(r, refused[r.key]) }
        }
        UndoBar(Modifier.navigationBarsPadding())
    }
}

/**
 * One request (boards home/members-request-post, groups/request-post): who, what they ask and when, a ›, what they wrote,
 * the 👍 chip ("Needs N to join" beside it), the red line of a refused answer. No buttons: a tap opens the request; for
 * whoever decides, swipe right = Accept (green), left = Decline (red), let go and it is done, Undo for 8 s; a long press
 * gives both as a menu (and to TalkBack). INSET: 0 inside a sheet, which has its own margins; ONOPEN: before the request opens.
 */
@Composable
fun RequestRow(r: Req, refused: RefusedDecision?, inset: androidx.compose.ui.unit.Dp = 16.dp, onOpen: () -> Unit = {}) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    var error by remember { mutableStateOf<String?>(null) }
    val onError: (Throwable) -> Unit = { error = it.message ?: "That did not work. Try again." }
    val leading = if (r.canDecide) listOf(SwipeAct("accept", RequestText.acceptWord(r), BelfryIcons.Check, ACCEPT_GREEN, leaves = true, label = RequestText.acceptLabel(r)) { session.members.decide(r, true) }) else emptyList()
    val trailing = if (r.canDecide) listOf(SwipeAct("decline", RequestText.DECLINE, BelfryIcons.Close, DECLINE_RED, leaves = true, label = RequestText.declineLabel(r)) { session.members.decide(r, false) }) else emptyList()
    Column(Modifier.fillMaxWidth()) {
        SwipeRow(
            leading, trailing, onOpen = { onOpen(); nav.go(Routes.request(r.key)) }, openLabel = RequestText.openLabel(r),
            tag = "request-${r.key}", onError = onError,
        ) { _ ->
            Column(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 10.dp).testTag("request-row")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReqFace(world, r, 36)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (r.isAgent) { Spacer(Modifier.width(6.dp)); ReqAgentChip() }
                        }
                        val time = if (r.at > 0) " · " + reqWhen(world, r, session.now()) else ""
                        Text(r.asks + time, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                if (r.say.isNotEmpty()) LinkText(r.say, fontSize = 15.sp, color = c.text, modifier = Modifier.padding(top = 6.dp))
                if (r.vouch != null || r.thread != null) VouchLine(r, Modifier.padding(top = 8.dp))
                r.thread?.let { t -> RepliesChip(t.replies.size) { onOpen(); nav.go(Routes.request(r.key)) } }
                RefusedLine(r, refused)
                error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        Hairline(Modifier.padding(start = 16.dp))
    }
}

/** When it was asked: the day alone when the belfry gave no time, else the time today / the day and the time. */
private fun reqWhen(world: World, r: Req, now: Long): String = if (r.dayOnly) ChatFormat.day(world, r.at, now) else ChatFormat.short(world, r.at, now)

@Composable
private fun ReqAgentChip() { // MessagesScreen has its own AgentChip (the Agent chip after a name)
    val c = Belfry.colors
    Text("agent", fontSize = 12.sp, color = c.muted, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.surface2).padding(horizontal = 6.dp, vertical = 1.dp))
}

@Composable
private fun ReqFace(world: World, r: Req, size: Int) {
    val pk = r.pubkey
    if (pk != null) { Avatar(world.face(pk), size = size.dp); return }
    val c = Belfry.colors
    Box(Modifier.size(size.dp).clip(CircleShape).background(c.surface2), contentAlignment = Alignment.Center) {
        Text((r.name.trim().firstOrNull() ?: '?').uppercaseChar().toString(), fontSize = (size * 0.42f).sp, fontWeight = FontWeight.SemiBold, color = c.text)
    }
}

/** The 👍 chip and "Needs N to join" (ONB-84), then the message's other emoji and + (a group without vouches: only those). */
@Composable
private fun VouchLine(r: Req, modifier: Modifier = Modifier) {
    val v = r.vouch
    if (v == null && r.thread == null) return
    val c = Belfry.colors
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (v != null) VouchChip(r)
        if (r.thread != null) OtherChips(r)
        v?.needs?.let { Text(RequestText.needs(it), fontSize = 13.sp, color = c.muted, modifier = Modifier.align(Alignment.CenterVertically)) }
    }
}

/** Stage 2 (docs/join-requests.md §3): any emoji besides 👍 (a reaction only, never a vouch), and + to add one. */
@Composable
private fun OtherChips(r: Req) {
    val t = r.thread ?: return
    val c = Belfry.colors
    val session = LocalSession.current
    val busy = sh.belfry.app.ui.kit.rememberBusy()
    var adding by remember { mutableStateOf(false) }
    for (x in t.others) {
        Box(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (x.mine) MINE_BLUE.copy(alpha = 0.14f) else c.surface2)
                .then(if (x.mine) Modifier.border(1.5.dp, MINE_BLUE, RoundedCornerShape(16.dp)) else Modifier)
                .clickable(enabled = !busy.busy, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = if (x.mine) "Take back your ${x.emoji}" else "React with ${x.emoji}") { busy.run { session.members.react(r, x.emoji) } }
                .padding(horizontal = 12.dp).testTag("request-reaction"),
            contentAlignment = Alignment.Center,
        ) { Text("${x.emoji} ${x.who.size}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (x.mine) MINE_BLUE else c.text) }
    }
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.surface2)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = RequestText.ADD_REACTION) { adding = true }
            .padding(horizontal = 12.dp).testTag("request-react-add"),
        contentAlignment = Alignment.Center,
    ) { Text("+", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.muted) }
    if (adding) {
        val world = LocalWorld.current
        BelfrySheet(onDismiss = { adding = false }) {
            Text(RequestText.ADD_REACTION, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(16.dp))
            val on = t.others.filter { it.mine }.map { it.emoji }.toSet() + if (t.mineThumb) setOf(RequestText.THUMB) else emptySet()
            val pick = sh.belfry.app.ui.kit.rememberBusy()
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("request-react-sheet"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (e in sh.belfry.app.ui.chat.myTopEmojis(world, 8)) sh.belfry.app.ui.chat.EmojiButton(e, e in on, pick) { session.members.react(r, e); adding = false }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** "N replies", or "💬 Reply" while nobody replied (board groups/request-empty): opens the request (its thread). */
@Composable
private fun RepliesChip(n: Int, onOpen: () -> Unit) {
    val c = Belfry.colors
    Box(
        Modifier.padding(top = 8.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(MINE_BLUE.copy(alpha = 0.10f))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = if (n == 0) RequestText.REPLY_LABEL else RequestText.repliesLabel(n), onClick = onOpen)
            .padding(horizontal = 12.dp).testTag("request-replies"),
        contentAlignment = Alignment.Center,
    ) { Text(if (n == 0) RequestText.REPLY_CHIP else RequestText.replies(n), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (c.isDark) Color(0xFF6EA8FF) else MINE_BLUE) }
}

/** Stage 2 (board home/members-request-open): the replies under the request, then "Reply to ‹name›" (a 1111 in `joining`). */
@Composable
private fun RequestReplies(r: Req) {
    val t = r.thread ?: return
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    val n = t.replies.size
    // inside the opened request's column (already padded): replies line up with the request's face
    Column(Modifier.fillMaxWidth().testTag("request-thread")) {
        if (n > 0) Text(RequestText.replies(n), fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(start = 52.dp, top = 4.dp, bottom = 8.dp))
        for (m in t.replies) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("request-reply")) {
                Box(Modifier.width(40.dp), contentAlignment = Alignment.TopCenter) { Avatar(world.face(m.pubkey), size = 28.dp, modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open the profile") { nav.go(sh.belfry.app.ui.nav.Routes.profile(m.pubkey)) }) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (m.pubkey == t.author) r.name else world.displayName(m.pubkey), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                        Spacer(Modifier.width(6.dp))
                        Text(ChatFormat.time(world, m.at), fontSize = 12.sp, color = c.muted)
                    }
                    // UI-84: a reply reads like a thread reply (@ names, its files)
                    if (m.text.isNotEmpty()) sh.belfry.app.ui.kit.MarkdownText(m.text, fontSize = 15.sp)
                    sh.belfry.app.ui.chat.MessageLinkPreview(m)
                    if (m.media.isNotEmpty()) {
                        val chat = sh.belfry.app.ui.chat.rememberChatState("request-reply:" + m.id)
                        androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.chat.LocalPosted provides sh.belfry.app.ui.chat.Posted(m.pubkey, m.at)) { sh.belfry.app.ui.chat.MediaList(m.media, chat) }
                        chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
                    }
                }
            }
        }
    }
}

/** The reply box at the bottom of an opened request (not once it is accepted: they read the thread as a member then). */
@Composable
private fun RequestReplyBox(r: Req) {
    val t = r.thread ?: return
    if (t.outcome == "accepted") return
    val c = Belfry.colors
    val session = LocalSession.current
    val world = LocalWorld.current
    // UI-84: the one Composer, with everything a 1111 carries (pictures, files, @, #, its draft); the group is the request's
    val composer = sh.belfry.app.ui.chat.rememberComposerState(r.key)
    var plusOpen by remember(r.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(c.bg).padding(vertical = 4.dp)) {
        sh.belfry.app.ui.chat.Composer(
            composer,
            placeholder = RequestText.replyTo(r.name),
            onSend = { text, files, picked, _ -> session.members.reply(r, text, files, picked, preview = composer.previewTags(world.ctx.domain, session.community.blossom)) },
            linkPreview = session.previewModeForGroup(t.group),
            modifier = Modifier.testTag("request-reply-field"),
            onPlus = { plusOpen = true },
            groupId = t.group,
            draftKey = sh.belfry.core.model.ComposerDraft.thread(t.id),
        )
    }
    if (plusOpen) sh.belfry.app.ui.chat.FilesPlusSheet(composer, onClose = { plusOpen = false }) { text, file, picked ->
        session.members.reply(r, text, listOf(file), picked)
    }
}

/** "👍 N": a tap vouches (or takes it back); a long press shows who vouched and when (board home/members-vouch-who). */
@Composable
private fun VouchChip(r: Req) {
    val v = r.vouch ?: return
    val c = Belfry.colors
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    var who by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val toggle: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                try { session.members.vouch(r, !v.mine) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "That did not work. Try again." }
                busy = false
            }
        }
    }
    val ink = if (v.mine) MINE_BLUE else c.text
    Text(
        RequestText.chip(v.count), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ink,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (v.mine) MINE_BLUE.copy(alpha = 0.12f) else c.bg)
            .border(1.dp, if (v.mine) MINE_BLUE else c.line, RoundedCornerShape(50))
            .combinedClickable(
                enabled = !busy, role = Role.Button,
                onClickLabel = if (v.can) (if (v.mine) "Take back your vouch" else "Vouch") else "See who vouched",
                onClick = { if (v.can) toggle() else who = true },
                onLongClickLabel = "See who vouched", onLongClick = { who = true },
            )
            .semantics { contentDescription = RequestText.chipLabel(v) }
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("vouch-chip"),
    )
    error?.let { Spacer(Modifier.width(8.dp)); Text(it, fontSize = 13.sp, color = c.danger) }
    if (who) VouchWhoSheet(r, onDismiss = { who = false }, onToggle = { who = false; toggle() })
}

@Composable
private fun VouchWhoSheet(r: Req, onDismiss: () -> Unit, onToggle: () -> Unit) {
    val v = r.vouch ?: return
    val c = Belfry.colors
    val world = LocalWorld.current
    BelfrySheet(onDismiss, title = RequestText.sheetTitle(v.count), modifier = Modifier.testTag("vouch-who")) {
        Text(RequestText.sheetSub(r), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
        if (v.who.isEmpty()) {
            Text(if (v.count > 0) RequestText.WHO_LATER else RequestText.NOBODY, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp))
        } else for (w in v.who) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("vouch-who-row"), verticalAlignment = Alignment.CenterVertically) {
                Avatar(world.face(w.pubkey), size = 32.dp)
                Spacer(Modifier.width(12.dp))
                val name = if (w.pubkey == world.me) RequestText.YOU else world.realName(w.pubkey).ifEmpty { w.name }.ifEmpty { world.displayName(w.pubkey) }
                Text(name, fontSize = 16.sp, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(RequestText.vouchedAt(w.at, world.ctx.zone), fontSize = 14.sp, color = c.muted)
            }
        }
        if (v.can) {
            BusyButton(RequestText.sheetButton(v), onClick = { onToggle() }, modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("vouch-who-toggle"))
        }
    }
}

/**
 * A refused answer (boards home/members-failed, groups/requests-failed): the red ! and "Could not be accepted" / "…declined".
 * The mark opens why ("Saved on this device" ✓, "Refused by the belfry" with the reason), with Try again and Discard.
 */
@Composable
private fun RefusedLine(r: Req, refused: RefusedDecision?, keep: Boolean = false) {
    val c = Belfry.colors
    if (refused == null) {
        // the opened request keeps the line's space, so nothing moves when it appears (UI-77)
        if (keep) Spacer(Modifier.heightIn(min = 22.dp).padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
        return
    }
    var open by remember { mutableStateOf(false) }
    val red = if (c.isDark) FAILED_RED_DARK else FAILED_RED
    val title = RequestText.refusedTitle(refused.approve)
    Row(Modifier.padding(top = 6.dp).heightIn(min = 22.dp).testTag("request-refused"), verticalAlignment = Alignment.CenterVertically) {
        SendMarkButton(SendMark.FAILED, "Refused. Show details", c.muted, onClick = { open = true }, tag = "request-refused-mark")
        Spacer(Modifier.width(6.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = red)
    }
    if (open) RefusedSheet(r, refused, onDismiss = { open = false })
}

@Composable
private fun RefusedSheet(r: Req, refused: RefusedDecision, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    BelfrySheet(onDismiss, title = RequestText.refusedTitle(refused.approve), modifier = Modifier.testTag("request-refused-sheet")) {
        Text(RequestText.refusedWhat(r), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(BelfryIcons.Check, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(RequestText.SAVED, fontSize = 15.sp, color = c.text)
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
            SendMarkGlyph(SendMark.FAILED, c.muted, big = true, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(RequestText.REFUSED_STEP, fontSize = 15.sp, color = c.text)
                Text(refused.why, fontSize = 14.sp, color = c.muted)
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.canDecide) BusyButton(RequestText.TRY_AGAIN, onClick = { session.members.decide(r, refused.approve, now = true); onDismiss() }, small = true, modifier = Modifier.testTag("request-retry"))
            BusyButton(RequestText.DISCARD, onClick = { session.members.discardRefusal(refused.key); onDismiss() }, kind = ButtonKind.Ghost, small = true, modifier = Modifier.testTag("request-discard"))
        }
    }
}

/** "Lina Moreau accepted · Undo · 8": the newest decision held for Undo, counting down (board home/members-request-undo). */
@Composable
fun UndoBar(modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val held by session.members.held.collectAsState()
    val h = held.lastOrNull() ?: return
    var nowMs by remember(h.key) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(h.key) { while (true) { delay(250); nowMs = System.currentTimeMillis() } }
    val left = ((h.until - nowMs + 999) / 1000).toInt().coerceIn(1, (Requests.UNDO_MS / 1000).toInt())
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1C1E)).padding(start = 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("undo-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(h.line, fontSize = 15.sp, color = Color.White, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            RequestText.undoButton(left), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF7FB2FF),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { session.members.undo(h.key) }
                .semantics { contentDescription = RequestText.undoLabel(left) }.padding(horizontal = 12.dp, vertical = 12.dp).testTag("undo-button"),
        )
    }
}

/**
 * Someone accepted here (boards home/members-accepted, -accepted-offline, home/members-request-undo, groups/requests-accepted):
 * their name, "Accepted by you", and the mark: none while Undo runs, the clock while the answer waits to be sent, one tick at
 * the belfry until they are in for real.
 */
@Composable
fun AcceptedRow(a: AcceptedHere) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var details by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("accepted-row"), verticalAlignment = Alignment.CenterVertically) {
        val pk = a.pubkey
        if (pk != null) Avatar(world.face(pk), size = 40.dp) else Box(Modifier.size(40.dp).clip(CircleShape).background(c.surface2), contentAlignment = Alignment.Center) {
            Text((a.name.trim().firstOrNull() ?: '?').uppercaseChar().toString(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name.ifEmpty { pk?.let { world.displayName(it) } ?: "Someone" }, fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(RequestText.ACCEPTED_BY_YOU, fontSize = 13.sp, color = c.muted)
        }
        when (session.members.acceptedMark(a)) {
            AcceptedMark.NONE -> {}
            AcceptedMark.CLOCK -> SendMarkButton(SendMark.CLOCK, "Not sent yet. Show details", c.muted, onClick = { details = true }, tag = "accepted-mark")
            AcceptedMark.ONE -> SendMarkButton(SendMark.ONE, "At the belfry, being checked. Show details", c.muted, onClick = { details = true }, tag = "accepted-mark")
        }
    }
    if (details) {
        BelfrySheet({ details = false }, title = a.name) {
            Text(
                if (session.members.acceptedMark(a) == AcceptedMark.CLOCK) RequestText.NOT_SENT else RequestText.AT_BELFRY,
                fontSize = 15.sp, color = c.text, modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/**
 * A request on its own (boards home/members-request-open, groups/request-thread; route [Routes.request]): "Request" with "to
 * join …", who and when, the extra lines, the question and answer, the 👍 chip, Accept / Decline for whoever decides with the
 * error line's space kept below them. Once decided (or gone) it goes back.
 */
@Composable
fun RequestScreen(key: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val people by session.members.requests.collectAsState()
    val agents by session.members.agentRequests.collectAsState()
    val membership by session.members.membership.collectAsState()
    val held by session.members.held.collectAsState()
    val hidden = held.map { it.key }.toSet()
    val r = remember(world, people, agents, membership, hidden, key) {
        Requests.groupOf(key)?.let { (gid, pk) ->
            val g = world.group(gid)
            g?.applications?.firstOrNull { it.pubkey == pk }?.let { world.groupReq(g, it) }?.takeIf { it.key !in hidden }
        } ?: world.waitingReqs(people, agents, membership, session.community.name, hidden).firstOrNull { it.key == key }
    }
    val refused = remember(world, r) { session.members.refused() }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(c.bg).imePadding().testTag("request-screen")) {
        TopBar(RequestText.TITLE, subtitle = r?.to, navigation = { BackButton { nav.back() } })
        if (r == null) {
            Text(RequestText.GONE, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("request-gone"))
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                ReqFace(world, r, 40)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (r.isAgent) { Spacer(Modifier.width(6.dp)); ReqAgentChip() }
                        if (r.at > 0) { Spacer(Modifier.width(8.dp)); Text(reqWhen(world, r, session.now()), fontSize = 13.sp, color = c.muted) }
                    }
                    for (x in r.extra) Text(x, fontSize = 13.sp, color = c.muted)
                    r.prompt?.let { Text(it, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 6.dp)) }
                    if (r.say.isNotEmpty()) LinkText(r.say, fontSize = 16.sp, color = c.text, modifier = Modifier.padding(top = 4.dp))
                    else if (r.prompt != null) Text(RequestText.NO_ANSWER, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp))
                    if (r.vouch != null || r.thread != null) VouchLine(r, Modifier.padding(top = 10.dp))
                    r.thread?.outcome?.let { o ->
                        Text(RequestText.outcome(o), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (o == "accepted") ACCEPT_GREEN else c.muted, modifier = Modifier.padding(top = 12.dp).testTag("request-outcome"))
                    }
                    if (r.canDecide && r.thread?.outcome == null) {
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BusyButton(RequestText.acceptButton(r), onClick = { session.members.decide(r, true); nav.back() }, small = true, onError = { error = it.message }, modifier = Modifier.testTag("request-accept"))
                            BusyButton(RequestText.DECLINE, onClick = { session.members.decide(r, false); nav.back() }, kind = ButtonKind.Ghost, small = true, onError = { error = it.message }, modifier = Modifier.testTag("request-decline"))
                        }
                        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp)) }
                        RefusedLine(r, refused[r.key], keep = error == null)
                    } else RefusedLine(r, refused[r.key])
                }
            }
            Spacer(Modifier.height(8.dp))
            RequestReplies(r)
        }
        RequestReplyBox(r)
    }
}
