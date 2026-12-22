package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.DmReader
import sh.belfry.core.dm.LargeMail
import sh.belfry.core.dm.Report
import sh.belfry.core.engine.Session
import sh.belfry.core.mail.Mime
import sh.belfry.core.mail.ParsedMail
import sh.belfry.core.model.Actions
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.MailInbox
import sh.belfry.core.model.OneShape
import sh.belfry.core.model.MailOriginal
import sh.belfry.core.model.Message
import sh.belfry.core.model.Special

/** An answer to a shared-inbox e-mail, waiting out its 8 seconds of "Undo send". */
internal class PendingReply(
    val channel: String,
    val to: String,
    /** The sender's first name (or address), for the lines we show. */
    val first: String,
    val subject: String,
    val text: String,
    val inReplyTo: String?,
    val cardId: String,
    /** The thread's Message-IDs (SPEC 19.33: References = the last 10 then In-Reply-To). */
    val references: List<String> = emptyList(),
    /** Reply all (docs/one-shape.md 4): everyone else, as Cc; one `rcpt-to` each. */
    val cc: List<String> = emptyList(),
    /** The internal draft this sends (`["draft", id]`). */
    val draftId: String? = null,
    /** The thread's first card: what gets `answered` once delivered. */
    val threadId: String = cardId,
    /** Who it goes to, as shown ("Lou and 2 more"). */
    val names: List<String> = listOf(first),
) {
    val toLine: String get() = MailInbox.names(names, 1)
}

/**
 * The one answer on its way out. It lives outside the feed because the card that started it may
 * scroll away during the countdown; the bar that counts down and sends is [UndoSendHost], under
 * the channel's top bar. Leaving the channel during the countdown sends at once (as on the web:
 * nobody should believe it went when it did not).
 */
internal object ReplyQueue {
    const val UNDO_SECONDS = 8

    var pending by mutableStateOf<PendingReply?>(null)
    /** The email-id of the last answer sent (its delivery report is shown until dismissed). */
    var sent by mutableStateOf<Pair<String, String>?>(null) // email-id to first name
    /** A send that failed: shown with Retry. */
    var failed by mutableStateOf<Pair<PendingReply, String>?>(null)
    /** Texts kept per card: an undone or unsent answer comes back in its sheet. */
    val drafts = mutableStateMapOf<String, String>()
    /** A card whose reply sheet should open again (after Undo). */
    var reopen by mutableStateOf<String?>(null)
    /** How many [UndoSendHost]s are on screen. Without one, answers go at once. */
    var hosts by mutableIntStateOf(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun queue(session: Session, p: PendingReply) {
        failed = null
        sent = null
        drafts[p.cardId] = p.text
        if (hosts > 0) pending = p else fire(session, p)
    }

    fun undo() {
        val p = pending ?: return
        pending = null
        reopen = p.cardId
    }

    fun fire(session: Session, p: PendingReply) {
        if (pending === p) pending = null
        scope.launch {
            // the send off the main thread; the queue's state (Compose state) written on it: a write
            // from a background thread after its screen had gone kept the next test's Compose from
            // ever going idle (CardsShotsTest after undoSendBar, CI 2026-11-18 / 19)
            val result: Pair<String?, String?> = try {
                session.sendAsChannel(p.channel, p.to, p.subject, p.text, p.inReplyTo, p.cardId, p.references, p.cc, p.draftId, p.threadId) to null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // ActionException carries a fixed, displayable message; anything else gets ours
                null to ((e as? sh.belfry.core.engine.ActionException)?.message ?: "The e-mail could not be sent. Try again.")
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val id = result.first
                if (id != null) { drafts.remove(p.cardId); sent = id to p.toLine } else failed = p to (result.second ?: "The e-mail could not be sent. Try again.")
            }
        }
    }

    /** Tests start clean. */
    fun reset() {
        // in a snapshot of its own, applied at once: written straight into the global snapshot
        // before anything was composed in a fresh JVM, the change stayed pending for ever and Compose
        // never went idle (the AppNotIdleException of CardsShotsTest, CI 2026-11-18 / 19)
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            pending = null; sent = null; failed = null; reopen = null; hosts = 0; drafts.clear()
        }
    }
}

/** Under the channel's top bar: the Undo countdown, then how the e-mail fared. [second] waits one second (tests pass their own). */
@Composable
internal fun UndoSendHost(groupId: String, second: suspend () -> Unit = { delay(1000) }) {
    val session = LocalSession.current
    val dms = LocalDms.current

    DisposableEffect(groupId) {
        ReplyQueue.hosts++
        onDispose {
            ReplyQueue.hosts = (ReplyQueue.hosts - 1).coerceAtLeast(0)
            val p = ReplyQueue.pending
            if (p != null && p.channel == groupId) ReplyQueue.fire(session, p)
        }
    }

    val p = ReplyQueue.pending?.takeIf { it.channel == groupId }
    if (p != null) {
        var left by remember(p) { mutableIntStateOf(ReplyQueue.UNDO_SECONDS) }
        LaunchedEffect(p) {
            while (left > 0) {
                second()
                left--
            }
            if (ReplyQueue.pending === p) ReplyQueue.fire(session, p)
        }
        NoticeBar("Sending to ${p.toLine}…", "Undo · $left", "undo-send") { ReplyQueue.undo() }
        return
    }

    val failed = ReplyQueue.failed?.takeIf { it.first.channel == groupId }
    if (failed != null) {
        NoticeBar("Not sent: ${failed.second}", "Retry", "undo-retry", danger = true) { ReplyQueue.queue(session, failed.first) }
        return
    }

    val sent = ReplyQueue.sent
    if (sent != null) SentMailBar(sent.first, sent.second)
}

/**
 * After an e-mail reply went (MSG-80; receipts.md §4): "E-mail to Lou" and its mark, no words about its state (the
 * mark says it: the clock, one tick (also while the belfry has not confirmed), two ticks once its report says
 * delivered, the red ! when it failed). The mark opens the send details. OK takes the bar away; a delivered e-mail's
 * bar goes by itself after 4 s.
 */
@Composable
private fun SentMailBar(emailId: String, to: String) {
    val c = Belfry.colors
    val dms = LocalDms.current
    val r = dms.report(emailId)
    if (r?.status == Report.DELIVERED) {
        LaunchedEffect(emailId) {
            delay(4000)
            if (ReplyQueue.sent?.first == emailId) ReplyQueue.sent = null
        }
    }
    val bar = listOf((dms.mailOut[emailId]?.to ?: "") to to)
    val facts = sh.belfry.core.dm.MailMarks.facts(emailId, bar, dms)
    val mark = facts?.let { sh.belfry.core.outbox.SendMarks.of(it) }
    Column {
        Row(
            Modifier.fillMaxWidth().background(c.accent).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 40.dp).testTag("mail-sent-bar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("E-mail to $to", Modifier.weight(1f, fill = false).padding(vertical = 6.dp), fontSize = 14.sp, lineHeight = 19.sp, color = c.onAccent)
            MailSendMark(emailId, to, bar, c.onAccent, "send-mark-mail") { ReplyQueue.sent = null }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            if (mark != sh.belfry.core.outbox.SendMark.CLOCK) Text(
                "OK",
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { ReplyQueue.sent = null }.testTag("undo-ok").padding(horizontal = 12.dp, vertical = 8.dp),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.onAccent,
            )
        }
        Hairline()
    }
}

/**
 * The mark of an e-mail reply sent as the shared inbox (EMAIL_ID, to TO; RECIPIENTS: every name or address it went to),
 * and the details it opens: nothing at all where this account has no report or send for it ([sh.belfry.core.dm.MailMarks]).
 * Try again = the same events again (UI-69, [Session.retryMail]); Discard warns that it may have gone out. ON_DISCARDED
 * runs after a Discard.
 */
@Composable
internal fun MailSendMark(emailId: String, to: String, recipients: List<Pair<String, String>>, grey: androidx.compose.ui.graphics.Color, tag: String = "send-mark-mail", onDiscarded: () -> Unit = {}) {
    val session = LocalSession.current
    val dms = LocalDms.current
    val world = LocalWorld.current
    val online = sh.belfry.app.ui.nav.LocalStatus.current.online
    val receiptsOn by session.readReceipts.collectAsState()
    val facts = sh.belfry.core.dm.MailMarks.facts(emailId, recipients, dms, receiptsOn) ?: return
    val mark = sh.belfry.core.outbox.SendMarks.of(facts)
    var open by remember(emailId) { mutableStateOf(false) }
    var confirm by remember(emailId) { mutableStateOf(false) }
    val connection = sh.belfry.app.ui.chat.connectionWords()
    sh.belfry.app.ui.chat.SendMarkButton(mark, sh.belfry.core.outbox.SendMarks.label(mark, facts), grey, onClick = { open = true }, tag = tag)
    if (open) {
        val retry: suspend () -> Unit = { session.retryMail(emailId) }
        val askDiscard: suspend () -> Unit = { confirm = true }
        sh.belfry.app.ui.chat.SendDetailsSheet(
            make = { sentMailDetails(session, world, emailId, to, recipients, online, connection) },
            onTryAgain = retry, onDiscard = askDiscard,
            details = {
                val o = session.dms.value.mailOut[emailId]
                val rr = session.dms.value.report(emailId)
                val failedWords = rr?.takeIf { it.status == Report.FAILED }?.details
                if (o == null && failedWords == null) null
                else sh.belfry.core.outbox.SendWhy.email(o?.sentAt, o?.tries ?: 1, to, o?.confirmed ?: true, failedWords, session.now(), java.time.ZoneId.systemDefault(), sh.belfry.app.ui.chat.SEND_APP).details
            },
            onDismiss = { open = false },
        )
    }
    if (confirm) sh.belfry.app.ui.chat.MailDiscardConfirm(to, { session.discardMail(emailId); onDiscarded() }) { confirm = false }
}

private fun sentMailDetails(session: Session, world: sh.belfry.core.model.World, emailId: String, to: String, recipients: List<Pair<String, String>>, online: Boolean, connection: String): sh.belfry.core.outbox.SendDetails? {
    val dms = session.dms.value
    val facts = sh.belfry.core.dm.MailMarks.facts(emailId, recipients, dms, session.readReceipts.value) ?: return null
    val r = dms.report(emailId)
    val out = dms.mailOut[emailId]
    val unconfirmed = dms.mailState(emailId, session.now()) == sh.belfry.core.outbox.MailConfirm.State.UNCONFIRMED && online
    val now = session.now()
    val address = out?.to?.takeIf { it.isNotEmpty() && it != to }
    val f = sh.belfry.core.outbox.DetailsFacts(
        mark = facts, what = sh.belfry.core.outbox.SendDetailsText.what(sh.belfry.core.outbox.SendPlace.EMAIL, if (address != null) "$to ($address)" else to),
        day = sh.belfry.app.ui.chat.ChatFormat.day(world, out?.sentAt ?: r?.at ?: now, now), writtenAt = out?.sentAt ?: r?.at ?: now,
        arrivedAt = out?.sentAt ?: r?.at, tries = out?.tries ?: 1, byYou = ((out?.tries ?: 1) - 1).coerceAtLeast(0),
        online = online, offlineSince = session.offlineSince, connection = connection,
        mailStatus = r?.status, mailWords = r?.takeIf { it.status != Report.QUEUED }?.details, mailAt = r?.at,
        unconfirmed = unconfirmed, retryable = r?.status != Report.FAILED && out?.wraps?.isNotEmpty() == true,
    )
    return sh.belfry.core.outbox.SendDetailsBuilder.of(f, { sh.belfry.app.ui.chat.ChatFormat.time(world, it) }, { sh.belfry.core.outbox.SendWhy.clock(it, world.ctx.zone, seconds = true) })
}

@Composable
private fun NoticeBar(
    text: String, action: String?, tag: String, danger: Boolean = false,
    /** A tap on the words (Why, UI-66). */
    onText: (() -> Unit)? = null,
    action2: String? = null, tag2: String = "", onAction2: () -> Unit = {},
    /** "Why?" as a word of its own after the actions (Messages v16). */
    whyWord: Boolean = false,
    onAction: () -> Unit,
) {
    val c = Belfry.colors
    Column {
        Row(
            Modifier.fillMaxWidth().background(c.accent).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text, Modifier.weight(1f).then(if (onText != null) Modifier.clickable(role = Role.Button, onClickLabel = "Why", onClick = onText).testTag("$tag-why") else Modifier).padding(vertical = 6.dp),
                fontSize = 14.sp, lineHeight = 19.sp, color = c.onAccent, fontWeight = if (danger) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (action2 != null) {
                Text(
                    action2,
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAction2).testTag(tag2).padding(horizontal = 12.dp, vertical = 8.dp),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onAccent,
                )
            }
            if (action != null) {
                Text(
                    action,
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAction).testTag(tag).padding(horizontal = 12.dp, vertical = 8.dp),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onAccent,
                )
            }
            if (whyWord && onText != null) {
                Text(
                    "Why?",
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onText).testTag("$tag-whyword").padding(horizontal = 12.dp, vertical = 8.dp),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onAccent,
                )
            }
        }
        Hairline()
    }
}

/** Who answers a shared inbox by e-mail: the channel's admins (the bridge checks it again). */
/** CH-128: turned off in Settings: nothing goes out from an address that takes no answer. */
internal const val REPLY_OFF = "This channel is not reachable by e-mail. A steward can turn it on in Settings."
internal const val REPLY_NOT_ALLOWED = "Only this channel's admins can answer by e-mail as the channel."

/** "E-mail to <first>": To, From, Subject, the text, Send (then 8 seconds to undo). */
@Composable
internal fun ReplySheet(groupId: String, m: Message, card: Special.InboxCard, onDismiss: () -> Unit) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val who = if (card.name.isNotEmpty()) "${card.name} <${card.from}>" else card.from
    val first = card.name.split(' ').firstOrNull { it.isNotEmpty() } ?: card.from
    val subject = if (card.subject.startsWith("re:", ignoreCase = true)) card.subject else "Re: " + card.subject.ifEmpty { "(no subject)" }
    val channelName = world.group(groupId)?.name ?: "this channel"
    val myName = world.realName(world.me)
    // UI-84 (the lead's exception for e-mail): the Composer's own input and draft store inside this form; what Undo brings back first
    val composer = sh.belfry.app.ui.chat.rememberComposerState(m.id)
    LaunchedEffect(m.id) { ReplyQueue.drafts[m.id]?.let { if (composer.value.text.isEmpty()) composer.set(it) } }
    sh.belfry.app.ui.chat.KeepComposerDraft(composer, sh.belfry.core.model.ComposerDraft.mail(m.id))
    val text = composer.value.text
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.yield(); runCatching { focus.requestFocus() } }

    BelfrySheet(onDismiss = onDismiss, title = "E-mail to $first") {
        Column(Modifier.padding(bottom = 16.dp)) {
            HeaderLine("To", who)
            HeaderLine("From", world.mailAddress(groupId), "Signed “" + (if (myName.isNotEmpty()) "$myName for $channelName" else channelName) + "”")
            HeaderLine("Subject", subject)
            Gap(10)
            sh.belfry.app.ui.chat.ComposerInput(
                composer, "Write to $first…", Modifier.fillMaxWidth().testTag("reply-text"),
                fieldModifier = Modifier.focusRequester(focus), minLines = 5, maxLines = 10,
            )
            Gap(8)
            Muted("$first will receive exactly this. The thread stays inside the belfry.")
            Gap(12)
            BusyButton(
                "Send e-mail",
                onClick = {
                    ReplyQueue.queue(session, PendingReply(groupId, card.from, first, subject, text.trim(), card.messageId, m.id))
                    composer.clear(); session.saveDraft(sh.belfry.core.model.ComposerDraft.mail(m.id), "") // Undo brings the text back from the queue
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().testTag("reply-send"),
                enabled = text.isNotBlank(),
            )
        }
    }
}

@Composable
private fun HeaderLine(label: String, value: String, sub: String? = null) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, Modifier.width(68.dp), fontSize = 13.sp, color = c.muted)
        Column(Modifier.weight(1f)) {
            Text(value, fontSize = 14.sp, lineHeight = 19.sp, color = c.text)
            if (sub != null) Text(sub, fontSize = 12.sp, lineHeight = 16.sp, color = c.muted)
        }
    }
}

private val mailHttp: OkHttpClient by lazy { OkHttpClient() }

/** Fetches and opens a whole e-mail kept on the file server. Null when it cannot be opened. */
private suspend fun openOriginal(o: MailOriginal): ParsedMail? = withContext(Dispatchers.IO) {
    try {
        if (!o.url.startsWith("https://")) return@withContext null
        mailHttp.newCall(Request.Builder().url(o.url).build()).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val bytes = res.body?.bytes() ?: return@use null
            Mime.parseMail(DmReader.decryptLarge(bytes, LargeMail(o.url, o.key, o.nonce)))
        }
    } catch (e: Exception) {
        null
    }
}

/** The whole e-mail, headers and quoted history included, as plain text. */
@Composable
internal fun FullMailSheet(subject: String, original: MailOriginal, onDismiss: () -> Unit) {
    val session = LocalSession.current
    val c = Belfry.colors
    var mail by remember(original) { mutableStateOf<ParsedMail?>(null) }
    var failed by remember(original) { mutableStateOf(false) }
    LaunchedEffect(original) {
        val got = if (session.localOnly) null else openOriginal(original)
        if (got == null) failed = true else mail = got
    }
    BelfrySheet(onDismiss = onDismiss, title = subject.ifEmpty { "E-mail" }) {
        Column(Modifier.padding(bottom = 16.dp)) {
            val got = mail
            when {
                failed -> ErrorLine("The e-mail could not be opened.")
                got == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Spinner()
                    GapW(10)
                    Muted("Opening…")
                }
                else -> {
                    HeaderLine("From", got.from)
                    got.headers["to"]?.let { HeaderLine("To", it) }
                    got.headers["date"]?.let { HeaderLine("Date", it) }
                    Gap(8)
                    Text(
                        got.full,
                        Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(8.dp)).background(c.surface).verticalScroll(rememberScrollState()).padding(10.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = c.text,
                    )
                    if (got.attachments.isNotEmpty()) {
                        Gap(8)
                        Muted(if (got.attachments.size == 1) "1 attachment, shown in the message." else "${got.attachments.size} attachments, shown in the message.")
                    }
                }
            }
        }
    }
}

/**
 * Reply all (docs/one-shape.md 4; canvas one-shape/email-compose): a full sheet. From is the
 * channel's address (fixed, a lock); To the sender of the latest e-mail; Cc everyone else it was
 * for (`OneShape.replyAll`: never our own domain, never Bcc, at most 20); Subject "Re: …"; the text;
 * the e-mail it answers folded under it. Save draft = an internal draft the team sees (kind 1111
 * `mail-draft`; its author's edit is a kind 1010); Send = 8 seconds to undo, then the kind 1301.
 */
@Composable
internal fun MailComposeSheet(groupId: String, t: InboxThread, draft: Message?, onDismiss: () -> Unit) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val c = Belfry.colors
    val last = t.lastIn ?: return
    val r = remember(last.m.id) { OneShape.replyAll(last.address, last.m.ev.tags, world.ctx.domain) }
    val known = remember(last.m.id) { (last.to + last.cc).associate { it.address to it.name } + (last.address to last.name) }
    fun shown(a: String) = known[a]?.takeIf { it.isNotEmpty() } ?: a
    val names = (listOfNotNull(r.to) + r.cc).map(::shown)
    val first = (r.to?.let(::shown) ?: last.address).split(' ').firstOrNull { it.isNotEmpty() } ?: last.address
    var subject by remember(t.id) { mutableStateOf(replySubject(t)) }
    // UI-84 (the lead's exception for e-mail): the Composer's own input; a new answer keeps its draft in the Composer's store
    // (an internal draft being edited is its own message: not kept here)
    val composer = sh.belfry.app.ui.chat.rememberComposerState(t.id + ":" + (draft?.id ?: ""))
    LaunchedEffect(t.id, draft?.id) { (draft?.text ?: ReplyQueue.drafts[last.m.id])?.let { if (composer.value.text.isEmpty()) composer.set(it) } }
    if (draft == null) sh.belfry.app.ui.chat.KeepComposerDraft(composer, sh.belfry.core.model.ComposerDraft.mail(last.m.id))
    val text = composer.value.text
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.yield(); runCatching { focus.requestFocus() } }
    var quoted by remember { mutableStateOf(false) }
    val mine = draft != null && draft.pubkey == world.me

    BelfrySheet(onDismiss = onDismiss, modifier = Modifier.testTag("mail-compose")) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Cancel", Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onDismiss).padding(horizontal = 4.dp, vertical = 8.dp),
                    fontSize = 15.sp, color = c.text,
                )
                Text(if (draft != null) "Internal draft" else "Reply all", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                BusyButton(
                    "Send",
                    onClick = {
                        val to = r.to ?: return@BusyButton
                        ReplyQueue.queue(session, PendingReply(groupId, to, first, subject.trim().ifEmpty { replySubject(t) }, text.trim(), last.messageId, last.m.id, t.refs,
                            cc = r.cc, draftId = draft?.id, threadId = t.id, names = names))
                        composer.clear(); session.saveDraft(sh.belfry.core.model.ComposerDraft.mail(last.m.id), "")
                        onDismiss()
                    },
                    small = true, icon = BelfryIcons.Send, enabled = text.isNotBlank() && r.to != null,
                    modifier = Modifier.testTag("compose-send"),
                )
            }
            Hairline()
            ComposeField("From") {
                Text(world.mailAddress(groupId), Modifier.weight(1f), fontSize = 15.sp, color = c.text)
                androidx.compose.material3.Icon(BelfryIcons.Lock, contentDescription = "Fixed: the channel's address", tint = c.muted, modifier = Modifier.size(16.dp))
            }
            ComposeField("To") { Text(r.to?.let(::shown) ?: "Nobody to answer", Modifier.weight(1f).testTag("compose-to"), fontSize = 15.sp, color = c.text) }
            if (r.cc.isNotEmpty()) ComposeField("Cc") { Text(r.cc.joinToString(", ", transform = ::shown), Modifier.weight(1f).testTag("compose-cc"), fontSize = 15.sp, color = c.text) }
            Gap(8)
            BelfryTextField(subject, { subject = it }, Modifier.fillMaxWidth().testTag("compose-subject"), label = "Subject")
            Gap(8)
            sh.belfry.app.ui.chat.ComposerInput(
                composer, "Write to $first…", Modifier.fillMaxWidth().testTag("compose-text"),
                fieldModifier = Modifier.focusRequester(focus), minLines = 6, maxLines = 14,
            )
            Text(
                if (quoted) "Hide ${first}’s e-mail" else "··· ${first}’s e-mail",
                Modifier.padding(top = 6.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { quoted = !quoted }.padding(vertical = 6.dp).testTag("compose-quote"),
                fontSize = 14.sp, color = c.muted,
            )
            if (quoted) {
                Text(
                    last.m.text.removePrefix("**${last.subject}**").trimStart(),
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c.surface).padding(10.dp),
                    fontSize = 14.sp, lineHeight = 19.sp, color = c.muted,
                )
            }
            Gap(12)
            ActionGroup {
                BusyRow(
                    "Save draft",
                    onClick = {
                        val root = t.root ?: return@BusyRow
                        if (mine) session.editMessage(groupId, draft!!, text.trim()) else session.send(Actions.mailDraft(groupId, root.ev, text.trim()))
                        ReplyQueue.drafts.remove(last.m.id)
                        composer.clear(); session.saveDraft(sh.belfry.core.model.ComposerDraft.mail(last.m.id), "")
                        onDismiss()
                    },
                    icon = BelfryIcons.Edit, sub = "An internal draft: only the team sees it", enabled = text.isNotBlank(),
                    modifier = Modifier.testTag("compose-save"),
                )
                if (mine) BusyRow("Delete draft", onClick = { session.deleteMessage(groupId, draft!!.id); onDismiss() }, icon = BelfryIcons.Trash, danger = true, modifier = Modifier.testTag("compose-delete"))
            }
        }
    }
}

@Composable
private fun ComposeField(label: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val c = Belfry.colors
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(64.dp), fontSize = 14.sp, color = c.muted)
            content()
        }
        Hairline()
    }
}
