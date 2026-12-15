package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.AppReaction
import sh.belfry.core.model.AppState
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventApplicationRecord
import sh.belfry.core.model.EventApps
import sh.belfry.core.model.eventByKey

// Applications to an event (open-belfry/server docs/event-applications.md; EV-73…EV-78): the hosts' list, one
// application's thread between the applicant and the hosts, and deciding by its id. No board yet: built to the contract
// with the app's own pieces (rows with no buttons that open a screen, as requests to join; UI-78).

/** The event at COORD: from the relay, else as the belfry told it to me. */
@Composable
private fun rememberEventAt(coord: String): CalEvent? {
    val world = LocalWorld.current
    val session = LocalSession.current
    val remote by session.events.remote.collectAsState()
    return world.eventByKey(coord) ?: remote.values.firstOrNull { it.api?.coord == coord }?.api?.toCalEvent(world.ctx.zone, world.me)
}

private val WHEN = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.ENGLISH)

@Composable
private fun whenText(at: Long): String {
    val zone = LocalWorld.current.ctx.zone
    return if (at <= 0) "" else WHEN.format(java.time.Instant.ofEpochSecond(at).atZone(zone))
}

/** The hosts' list: those waiting first, then the rest; a row opens its thread. */
@Composable
fun EventApplicationsScreen(coord: String) {
    val c = Belfry.colors
    val nav = LocalNav.current
    val session = LocalSession.current
    val e = rememberEventAt(coord)
    val lists by session.events.applications.forEvent.collectAsState()
    val online = LocalStatus.current.online
    var error by remember(coord) { mutableStateOf<String?>(null) }
    LaunchedEffect(coord, e != null, online) {
        if (e != null) try { session.events.applications.refreshFor(e); error = null } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { error = shownError(x) }
    }
    val list = e?.let { lists[it.d] }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("applications-screen")) {
        TopBar(EventApps.TITLE, subtitle = e?.title, navigation = { BackButton { nav.back() } })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            when {
                list == null && error != null -> Text(error ?: "", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("applications-error"))
                list == null -> Text(RemoteEventOpening, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp))
                list.isEmpty() -> Text(EventApps.NONE, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("applications-empty"))
                else -> {
                    val waiting = list.filter { it.state == AppState.PENDING }
                    val rest = list.filter { it.state != AppState.PENDING }
                    Text(EventApps.HOSTS_NOTE, fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    SectionTitle(EventApps.countLine(waiting.size), Modifier.padding(horizontal = 16.dp))
                    if (waiting.isEmpty()) Text(EventApps.NONE_PENDING, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    for (a in waiting) ApplicationRow(a) { nav.go(Routes.eventApplication(coord, a.id)) }
                    if (rest.isNotEmpty()) {
                        SectionTitle("Answered", Modifier.padding(horizontal = 16.dp).padding(top = 12.dp))
                        for (a in rest) ApplicationRow(a) { nav.go(Routes.eventApplication(coord, a.id)) }
                    }
                }
            }
        }
    }
}

private const val RemoteEventOpening = "Opening the applications…"

@Composable
private fun ApplicationRow(a: EventApplicationRecord, onOpen: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open the application", onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("application-row-${a.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(a.id, a.person.name, picture = a.person.picture, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.person.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Text(whenText(a.lastActivity), fontSize = 13.sp, color = c.muted, maxLines = 1)
            }
            val sub = listOfNotNull(a.ticketTitle.ifEmpty { null }, if (a.waitlist) "Waitlist" else null, EventApps.hostStateWord(a.state, a.priced)).joinToString(" · ")
            Text(sub, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (a.answer.isNotEmpty()) Text("“" + a.answer + "”", fontSize = 15.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            if (a.commentCount > 0) Text(EventApps.comments(a.commentCount), fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(8.dp))
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * One application's thread. ID = an application of the event (a host's view: Approve / Decline); null = my own
 * application ("My application"). Comments and reactions are seen only by the applicant and the event's hosts.
 */
@Composable
fun EventApplicationScreen(coord: String, id: String?) {
    val c = Belfry.colors
    val nav = LocalNav.current
    val session = LocalSession.current
    val e = rememberEventAt(coord)
    val apps = session.events.applications
    val threads by apps.threads.collectAsState()
    val online = LocalStatus.current.online
    var error by remember(coord, id) { mutableStateOf<String?>(null) }
    var gone by remember(coord, id) { mutableStateOf(false) }
    LaunchedEffect(coord, id, e != null, online) {
        if (e != null) try { gone = apps.open(e, id) == null; error = null } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { error = shownError(x) }
    }
    val a = e?.let { threads[apps.threadKey(it, id)] }
    val host = id != null
    Column(Modifier.fillMaxSize().background(c.bg).imePadding().testTag("application-screen")) {
        TopBar(if (host) a?.person?.name ?: EventApps.TITLE else EventApps.MINE, subtitle = e?.title, navigation = { BackButton { nav.back() } })
        if (e == null || a == null) {
            val words = when {
                gone -> if (host) EventApps.ERRORS.getValue("unknown") else EventApps.ERRORS.getValue("none")
                error != null -> error ?: ""
                else -> RemoteEventOpening
            }
            Text(words, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("application-missing"))
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            ApplicationHead(a, host)
            Spacer(Modifier.size(10.dp))
            Reactions(a.reactions, "application-reaction") { emoji -> apps.react(e, id, emoji, null) }
            if (host && a.state == AppState.PENDING) Decide(e, a)
            if (!host && a.state == AppState.APPROVED && a.canPay && a.checkoutUrl != null) {
                val context = LocalContext.current
                BusyButton(EventApps.PAY, onClick = { sh.belfry.app.ui.signin.openInBrowser(context, a.checkoutUrl!!) },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("application-pay"))
            }
            Text(if (host) EventApps.HOSTS_NOTE else EventApps.PRIVATE_NOTE, fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 14.dp))
            SectionTitle(if (a.comments.isEmpty()) "No comments yet" else EventApps.comments(a.comments.size), Modifier.padding(top = 12.dp))
            for (m in a.comments) {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("application-comment")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(m.id, m.author.name, picture = m.author.picture, size = 24.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (m.mine) "You" else m.author.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (m.byHost) { Spacer(Modifier.width(6.dp)); Text("Host", fontSize = 12.sp, color = c.muted) }
                        Spacer(Modifier.width(6.dp))
                        Text(whenText(m.at), fontSize = 12.sp, color = c.muted, maxLines = 1)
                    }
                    sh.belfry.app.ui.kit.LinkText(m.text, fontSize = 15.sp, color = c.text, modifier = Modifier.padding(top = 2.dp, start = 32.dp))
                    Reactions(m.reactions, "comment-reaction", Modifier.padding(top = 4.dp, start = 32.dp)) { emoji -> apps.react(e, id, emoji, m.id) }
                }
            }
            error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp)) }
        }
        ReplyBox(e, id, if (host) EventApps.replyHintHost(a.person.name.substringBefore(' ')) else EventApps.REPLY_HINT)
    }
}

@Composable
private fun ApplicationHead(a: EventApplicationRecord, host: Boolean) {
    val c = Belfry.colors
    Row(verticalAlignment = Alignment.Top) {
        Avatar(a.id, a.person.name, picture = a.person.picture, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (host) a.person.name else "You", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            val sub = listOfNotNull(a.ticketTitle.ifEmpty { null }, if (a.waitlist) "Waitlist" else null, whenText(a.created).ifEmpty { null }).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = c.muted)
            Text(
                if (host) EventApps.hostStateWord(a.state, a.priced) else EventApps.stateWord(a.state, a.priced),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(top = 6.dp).testTag("application-state"),
            )
            if (a.answer.isNotEmpty()) sh.belfry.app.ui.kit.LinkText(a.answer, fontSize = 16.sp, color = c.text, modifier = Modifier.padding(top = 6.dp).testTag("application-answer"))
        }
    }
}

/** Approve (and, on a priced ticket, Approve, paid elsewhere) · Decline: one lock for all, one tap decides once. */
@Composable
private fun Decide(e: CalEvent, a: EventApplicationRecord) {
    val c = Belfry.colors
    val session = LocalSession.current
    val busy = rememberBusy()
    var error by remember(a.id) { mutableStateOf<String?>(null) }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BusyButton(EventApps.APPROVE, onClick = { session.events.applications.decide(e, a, true) }, small = true, busy = busy,
            onError = { error = shownError(it) }, modifier = Modifier.testTag("application-approve"))
        if (a.priced) BusyButton(EventApps.APPROVE_PAID, onClick = { session.events.applications.decide(e, a, true, paid = true) }, small = true, busy = busy,
            kind = ButtonKind.Ghost, onError = { error = shownError(it) }, modifier = Modifier.testTag("application-approve-paid"))
        BusyButton(EventApps.DECLINE, onClick = { session.events.applications.decide(e, a, false) }, small = true, busy = busy,
            kind = ButtonKind.Ghost, onError = { error = shownError(it) }, modifier = Modifier.testTag("application-decline"))
    }
    error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp).testTag("application-decide-error")) }
}

/** The emoji on the application or a comment: a tap adds mine or takes it back; 👍 when there is none yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reactions(list: List<AppReaction>, tag: String, modifier: Modifier = Modifier, onToggle: suspend (String) -> Unit) {
    val c = Belfry.colors
    var error by remember { mutableStateOf<String?>(null) }
    val shown = if (list.none { it.emoji == THUMB }) list + AppReaction(THUMB, 0, false) else list
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (r in shown) {
            val busy = rememberBusy()
            val shape = RoundedCornerShape(99.dp)
            Row(
                Modifier.clip(shape).background(if (r.mine) c.surface2 else c.surface).border(1.dp, if (r.mine) c.text else c.line, shape)
                    .clickable(enabled = !busy.busy, role = Role.Button, onClickLabel = if (r.mine) "Take back ${r.emoji}" else "React with ${r.emoji}") {
                        busy.launch { try { error = null; onToggle(r.emoji) } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { error = shownError(x) } }
                    }
                    .testTag(tag).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(r.emoji, fontSize = 14.sp)
                if (r.count > 0) { Spacer(Modifier.width(5.dp)); Text(r.count.toString(), fontSize = 13.sp, fontWeight = if (r.mine) FontWeight.SemiBold else FontWeight.Normal, color = c.text) }
            }
        }
    }
    error?.let { Text(it, fontSize = 13.sp, color = c.danger, modifier = Modifier.padding(top = 4.dp)) }
}

private const val THUMB = "👍"

/** The reply field: one client_id per comment, kept across its retries, a new one once sent. */
@Composable
private fun ReplyBox(e: CalEvent, id: String?, hint: String) {
    val c = Belfry.colors
    val session = LocalSession.current
    var text by remember(e.d, id) { mutableStateOf("") }
    var clientId by remember(e.d, id) { mutableStateOf(session.events.applications.newClientId()) }
    var error by remember(e.d, id) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().background(c.bg).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BelfryTextField(text, { if (it.length <= EventApps.MAX_COMMENT) text = it }, Modifier.weight(1f).testTag("application-reply-field"), placeholder = hint, singleLine = false, maxLines = 5)
            Spacer(Modifier.width(8.dp))
            BusyButton(EventApps.SEND, onClick = {
                val v = text.trim()
                if (v.isNotEmpty()) {
                    error = null
                    try {
                        session.events.applications.comment(e, id, v, clientId)
                        text = ""; clientId = session.events.applications.newClientId()
                    } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { error = shownError(x) }
                }
            }, enabled = text.isNotBlank(), small = true, modifier = Modifier.testTag("application-reply-send"))
        }
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 4.dp).testTag("application-reply-error")) }
    }
}
