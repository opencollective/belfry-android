package sh.belfry.app.ui.cards

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.AppGroups
import sh.belfry.core.model.AppRecord
import sh.belfry.core.model.Applications
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.QuestionForm
import sh.belfry.core.model.World
import sh.belfry.core.model.answersIn
import sh.belfry.core.model.eventByLink
import sh.belfry.core.model.hostsApplications
import sh.belfry.core.model.shownAnswers
import sh.belfry.core.model.tickets

/*
 * An event's applications for its hosts (docs/event-applications.md §8, §9; the web's Applications.tsx; the lead 2026-12-23, steps 1
 * and 2): the guest list's Asking rows, each opening that person's thread; there, View application (the answers) and Approve /
 * Decline. Writing in the thread is on the web until the keys are built (AppGroups.WRITES).
 */

/** One application as this phone knows it. */
internal class HostApp(val e: CalEvent, val r: AppRecord, val name: String, val form: QuestionForm?, val got: Applications.Got, val missing: Int, val cantOpen: Boolean, val opening: Boolean) {
    val first: String get() = name.substringBefore(' ')
}

@Composable
internal fun hostApp(world: World, e: CalEvent, r: AppRecord): HostApp {
    val session = LocalSession.current
    val remote by session.events.remote.collectAsState()
    val form = remember(remote, world, e, r) { session.events.asked(e, r.ticket) }
    val a = remember(world, r) { r.pubkey?.let { world.answersIn(r.thread, it, e.d) } }
    val (opening, unreadable) = session.enc3View?.groupWaiting(r.thread)?.takeIf { a == null } ?: (0 to 0)
    val name = r.pubkey?.let { world.realName(it) }?.takeIf { it.isNotEmpty() } ?: r.person ?: r.pubkey?.let { world.displayName(it) } ?: "Someone"
    return HostApp(e, r, name, form, Applications.got(r, form, a, opening + unreadable > 0), if (a == null) 0 else form?.unanswered(a)?.size ?: 0, unreadable > 0, opening > 0)
}

/**
 * The guest list's Asking tab where applications are threads: a row opens the person's thread; no buttons on rows (UI-78). ALSO: who
 * asks the old way (a join request) and still waits, before the ones already answered ("Earlier").
 */
@Composable
internal fun ApplicationRows(e: CalEvent, also: @Composable () -> Unit = {}, onOpen: () -> Unit) {
    val session = LocalSession.current
    val lists by session.events.applications.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(e.d) { session.events.fetch(e.link); error = session.events.loadApplications(e) }
    val l = lists[e.d]
    error?.let { ErrorLine(it, Modifier.padding(top = 8.dp)) }
    val world = LocalWorld.current
    for (r in l?.asking.orEmpty()) ApplicationRow(hostApp(world, e, r), onOpen)
    also()
    if (l == null) return
    val (missing, rest) = l.holders.map { hostApp(world, e, it) }.partition { it.got == Applications.Got.NONE || it.got == Applications.Got.SOME }
    Rows(Applications.HOLDERS_MISSING, missing, onOpen)
    Rows(Applications.HOLDERS, rest, onOpen)
    Rows(Applications.EARLIER, l.earlier.map { hostApp(world, e, it) }, onOpen)
}

@Composable
private fun Rows(title: String, list: List<HostApp>, onOpen: () -> Unit) {
    if (list.isEmpty()) return
    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() })
    for (x in list) ApplicationRow(x, onOpen)
}

@Composable
internal fun ApplicationRow(x: HostApp, onOpen: () -> Unit) {
    val r = x.r
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(); nav.go(Routes.chat(r.thread)) }.padding(vertical = 8.dp).testTag("application-" + r.thread),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(r.pubkey ?: r.thread, x.name, picture = r.pubkey?.let { world.profiles[it]?.picture }, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(x.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(Applications.line(r, x.got, x.missing), fontSize = 14.sp, color = c.muted)
        }
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

/** The application of thread GROUP_ID when I host its event; null: not mine to see, or not known here yet. */
@Composable
internal fun rememberHostApp(groupId: String): HostApp? {
    if (!AppGroups.isThread(groupId)) return null
    val session = LocalSession.current
    if (!session.hostApplications) return null
    val world = LocalWorld.current
    val rec = world.ctx.appGroups[groupId] ?: return null
    val remote by session.events.remote.collectAsState()
    val e = world.eventByLink(rec.link) ?: world.eventByLink(rec.d) ?: remote[rec.link]?.api?.toCalEvent(world.ctx.zone, world.me) ?: return null
    if (!world.hostsApplications(e) || rec.applicant == world.me) return null
    val lists by session.events.applications.collectAsState()
    LaunchedEffect(e.d) { session.events.fetch(e.link); session.events.loadApplications(e) }
    val r = lists[e.d]?.all?.firstOrNull { it.thread == groupId } ?: return null
    return hostApp(world, e, r)
}

/** The answers: each question and what they wrote, what is still missing, or why this phone can't say. */
@Composable
internal fun ApplicationSheet(x: HostApp, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val pk = x.r.pubkey
    BelfrySheet(onDismiss = onDismiss, title = Applications.title(x.first, x.r.holder), modifier = Modifier.testTag("application-sheet")) {
        Column(Modifier.padding(bottom = 20.dp)) {
            Text(listOf(Applications.state(x.r), x.e.title).joinToString(" · "), fontSize = 14.sp, color = c.muted)
            Spacer(Modifier.height(12.dp))
            if (x.cantOpen) { CantRead(); return@Column }
            if (x.opening) { Text(Applications.OPENING, fontSize = 16.sp, color = c.text, modifier = Modifier.testTag("application-opening")); return@Column }
            val base = x.form ?: QuestionForm("", x.e.creator, x.e.d, 0, emptyList())
            val shown: Pair<QuestionForm, Map<String, String>> = remember(world, x.form) { if (pk == null) base to emptyMap<String, String>() else world.shownAnswers(x.r.thread, pk, x.e.d, base) }
            val (form, values) = shown
            if (values.isEmpty()) {
                Text(if (x.got == Applications.Got.NOT_ASKED) Applications.NO_QUESTIONS else Applications.NOT_RECEIVED, fontSize = 16.sp, color = c.text, modifier = Modifier.padding(bottom = 8.dp).testTag("application-none"))
            } else if (x.missing > 0) {
                Text(Applications.missingLine(x.missing), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(bottom = 8.dp).testTag("application-missing"))
            }
            for (f in form.fields) {
                val w = Applications.words(f, values[f.id])
                Text(f.label, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(top = 10.dp))
                Text(w.ifEmpty { "No answer yet" }, fontSize = 16.sp, lineHeight = 22.sp, color = if (w.isEmpty()) c.muted else c.text, modifier = Modifier.padding(top = 2.dp).testTag("answer-" + f.id))
            }
        }
    }
}

/** The lead's words, only while something sealed here can't be opened. */
@Composable
internal fun CantRead(modifier: Modifier = Modifier) {
    val c = Belfry.colors
    Row(modifier.fillMaxWidth().testTag("application-cant-read"), verticalAlignment = Alignment.Top) {
        Icon(BelfryIcons.Lock, contentDescription = null, tint = c.text, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(Applications.CANT_READ + " " + Applications.CANT_READ_HELP, fontSize = 15.sp, lineHeight = 21.sp, color = c.text)
    }
}

/** Approve · Decline, or Mark paid, above where the message box is. */
@Composable
internal fun ApplicationDecideBar(groupId: String) {
    val x = rememberHostApp(groupId) ?: return
    val world = LocalWorld.current
    val session = LocalSession.current
    if (x.r.holder) return
    val priced = world.tickets(x.e).firstOrNull { it.d == x.r.ticket }?.cost?.priced == true
    val pending = x.r.state == AppRecord.State.PENDING
    if (!pending && !(x.r.state == AppRecord.State.APPROVED && priced)) return
    var error by remember(groupId) { mutableStateOf<String?>(null) }
    var ask by remember(groupId) { mutableStateOf("") }
    val busy = rememberBusy()
    val warn = x.missing > 0 || x.got == Applications.Got.UNKNOWN || x.got == Applications.Got.NONE
    suspend fun decide(approve: Boolean, paid: Boolean = false) { error = null; session.events.decideApplication(x.e, x.r, approve, paid); ask = "" }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("application-decide")) {
        error?.let { ErrorLine(it, Modifier.padding(bottom = 8.dp)) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (pending) {
                BusyButton(Applications.APPROVE, onClick = { if (warn) ask = "warn" else decide(true) }, modifier = Modifier.weight(1f).testTag("application-approve"), busy = busy, onError = { error = shownError(it) })
                BusyButton(Applications.DECLINE, onClick = { ask = "decline" }, modifier = Modifier.weight(1f).testTag("application-decline"), kind = ButtonKind.Ghost, enabled = !busy.busy)
            } else BusyButton(Applications.MARK_PAID, onClick = { decide(true, paid = true) }, modifier = Modifier.weight(1f).testTag("application-paid"), busy = busy, onError = { error = shownError(it) })
        }
    }
    when (ask) {
        "warn" -> sh.belfry.app.ui.kit.ConfirmSheet(
            title = when { x.missing > 0 -> Applications.warnTitle(x.first, x.missing); x.got == Applications.Got.NONE -> "${x.first} hasn’t sent any answers yet"; else -> Applications.CANT_READ },
            confirmLabel = Applications.APPROVE_ANYWAY, onConfirm = { decide(true) }, onDismiss = { ask = "" },
            message = if (x.got == Applications.Got.UNKNOWN) Applications.CANT_READ_HELP else Applications.warnText(x.first), danger = false,
        )
        "decline" -> sh.belfry.app.ui.kit.ConfirmSheet(
            title = Applications.declineTitle(x.first), confirmLabel = Applications.DECLINE, onConfirm = { decide(false) }, onDismiss = { ask = "" }, message = Applications.declineText(x.first),
        )
    }
}
