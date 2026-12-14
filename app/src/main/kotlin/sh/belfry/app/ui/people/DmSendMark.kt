package sh.belfry.app.ui.people

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.MailDiscardConfirm
import sh.belfry.app.ui.chat.SEND_APP
import sh.belfry.app.ui.chat.SendDetailsSheet
import sh.belfry.app.ui.chat.SendMarkButton
import sh.belfry.app.ui.chat.connectionWords
import sh.belfry.app.ui.chat.rememberSendLine
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.Report
import sh.belfry.core.engine.Session
import sh.belfry.core.model.World
import sh.belfry.core.outbox.DetailsFacts
import sh.belfry.core.outbox.MailConfirm
import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.Recipient
import sh.belfry.core.outbox.SendDetails
import sh.belfry.core.outbox.SendDetailsBuilder
import sh.belfry.core.outbox.SendDetailsText
import sh.belfry.core.outbox.SendMarks
import sh.belfry.core.outbox.SendPlace
import sh.belfry.core.outbox.SendWhy
import java.time.ZoneId

/**
 * What the mark of my direct message or e-mail D is made of (MSG-80…; receipts.md §1, §4), from what this device
 * knows: in the outbox or held = the clock; UI-66's "Not sent" (a refusal, past its time; never offline), a DM refused
 * for good, an e-mail the belfry reported failed = the red !; an e-mail reported delivered = two ticks; else one (also
 * an e-mail the belfry has not confirmed yet: its details offer Try again and Discard). Null for someone else's message.
 */
@Composable
internal fun rememberDmMark(d: Dm, dms: DmSnapshot, world: World): MarkFacts? {
    if (!d.mine) return null
    val session = LocalSession.current
    val online = LocalStatus.current.online
    val line = if (d.pending && d.failed == null) rememberSendLine(d.rid, 0) else null
    // an e-mail between "out" and the belfry's answer: no answer within 2 minutes = not confirmed
    val out = d.emailId?.let { dms.mailOut[it] }
    var nowS by remember(d.rid) { mutableLongStateOf(session.now()) }
    val mail = if (d.isMail) dms.mailState(d.emailId, nowS) else null
    LaunchedEffect(d.rid, out?.sentAt, mail) {
        val sent = out?.sentAt
        if (mail == MailConfirm.State.WAITING && sent != null) {
            delay(((sent + MailConfirm.CONFIRM_S - session.now()).coerceAtLeast(0) * 1000) + 200)
            nowS = session.now()
        }
    }
    val book by session.receiptBook.collectAsState()
    val receiptsOn by session.readReceipts.collectAsState()
    val myDevices = if (d.conv == dms.notesConv) session.myDevicesNow() else null
    return dmMarkFacts(d, dms, world, notSentLine = line?.retry == true, book = book, receiptsOn = receiptsOn, myDevices = myDevices)
}

/** The pure part of [rememberDmMark]. */
internal fun dmMarkFacts(
    d: Dm, dms: DmSnapshot, world: World, notSentLine: Boolean,
    book: Map<String, Map<String, sh.belfry.core.receipts.Seen>> = emptyMap(), receiptsOn: Boolean = true,
    /** Notes: the devices on my current list (MSG-106); null = not filtered. */
    myDevices: List<String>? = null,
): MarkFacts {
    val outside = dms.isOutside(d.conv)
    // an outside answer: the belfry's 7679 by the rumor's id (docs/outside-messages.md §4)
    val report = if (d.isMail) dms.report(d.emailId) else if (outside) dms.report(d.rid) else null
    // an e-mail the belfry has not confirmed yet stays at one tick: the relay took it (the lead, receipts.md 439d45b)
    val failed = d.failed != null || ((d.isMail || outside) && report?.status == Report.FAILED) || notSentLine
    val waiting = d.pending || d.heldSince != null
    val peers = dms.peers(d.conv).filter { it != dms.me }
    val place = when {
        d.isMail -> SendPlace.EMAIL
        outside -> SendPlace.OUTSIDE
        d.conv == dms.notesConv -> SendPlace.NOTE
        peers.size > 1 -> SendPlace.GROUP
        else -> SendPlace.DM
    }
    val people = if (d.isMail) {
        // receipts.md §4: delivered by the 7679, opened by the 8577s (by address)
        val sentAt = d.emailId?.let { id -> dms.mailOut[id] }?.sentAt ?: d.at
        val opened = d.emailId?.let { dms.opened[it] }.orEmpty()
        sh.belfry.core.receipts.ReceiptPeople.email(listOf(dms.mailAddress(d.conv) to dms.convName(d.conv, world)), report?.status, report?.details, report?.at, opened, sentAt)
    } else if (outside) {
        // two ticks when a relay outside took it; never read (no receipts go outside)
        listOf(Recipient(dms.convName(d.conv, world), deliveredAt = if (report?.status == Report.DELIVERED) report.at ?: d.at else null, receiptsOff = true))
    } else if (place == SendPlace.NOTE) sh.belfry.core.receipts.ReceiptPeople.notes(d.conv, d.at, book, writer = d.device, myDevices = myDevices)
    else sh.belfry.core.receipts.ReceiptPeople.conversation(world, d.conv, peers, d.at, book, myOff = !receiptsOn)
    // Notes: my own devices, the Read receipts setting does not apply (receipts.md §3)
    return MarkFacts(place, waiting = waiting, failed = failed, people = people, receiptsOn = receiptsOn || place == SendPlace.NOTE)
}

/** "E-mail to Lou (lou@parkfriends.example)", "Message to Lina Moreau", "Note to yourself". */
internal fun dmWhat(d: Dm, dms: DmSnapshot, world: World, place: SendPlace): String {
    if (place != SendPlace.EMAIL) return SendDetailsText.what(place, dms.convName(d.conv, world))
    val name = dms.convName(d.conv, world)
    val address = dms.mailAddress(d.conv)
    return SendDetailsText.what(place, if (address.isNotEmpty() && name != address) "$name ($address)" else name)
}

/** The details of D with FACTS, from what the session knows now (asked again each second while on the clock). */
internal fun dmDetails(session: Session, rid: String, world: World, facts: MarkFacts, online: Boolean, connection: String): SendDetails? {
    val dms = session.dms.value
    val d = dms.items.firstOrNull { it.rid == rid } ?: return null
    val p = session.sendProgress(rid)
    val q = session.dmOutbox(rid)
    val report = if (d.isMail) dms.report(d.emailId) else if (dms.isOutside(d.conv)) dms.report(d.rid) else null
    val out = d.emailId?.let { dms.mailOut[it] }
    val mark = SendMarks.of(facts)
    val relayError = d.failed ?: q.firstOrNull { it.error != null }?.error
    val error = relayError ?: if (mark == sh.belfry.core.outbox.SendMark.FAILED && !d.isMail) p?.lastSaid else null
    val tries = if (d.isMail && out != null) out.tries else maxOf(p?.tries ?: 0, q.maxOfOrNull { it.tries } ?: 0)
    val byYou = if (d.isMail && out != null) (out.tries - 1).coerceAtLeast(0) else session.triesByYou(rid)
    val arrivedAt = if (d.isMail) out?.sentAt ?: (if (!d.pending && d.failed == null) report?.let { d.at } else null) else if (!d.pending && d.failed == null) d.at else null
    val unconfirmed = d.isMail && dms.mailState(d.emailId, session.now()) == MailConfirm.State.UNCONFIRMED && online
    val retryable = when {
        d.isMail && report?.status == Report.FAILED && d.failed == null -> false // the same event again would change nothing (Messages v17)
        d.isMail && unconfirmed -> out?.wraps?.isNotEmpty() == true
        d.isMail -> q.isNotEmpty() || d.failed != null && session.dmCanRetry(rid)
        else -> session.dmCanRetry(rid)
    }
    val f = DetailsFacts(
        mark = facts, what = dmWhat(d, dms, world, facts.place), day = ChatFormat.day(world, d.at, session.now()), writtenAt = d.at,
        arrivedAt = arrivedAt, error = error, step = p?.step, tries = tries, byYou = byYou, lastTryWall = p?.tryWall ?: 0,
        online = online, offlineSince = session.offlineSince, connection = connection,
        mailStatus = report?.status, mailWords = report?.takeIf { it.status != Report.QUEUED }?.details, mailAt = report?.at,
        unconfirmed = unconfirmed, retryable = retryable, text = d.text, now = session.now(),
    )
    return SendDetailsBuilder.of(f, { ChatFormat.time(world, it) }, { SendWhy.clock(it, world.ctx.zone, seconds = true) })
}

/**
 * The mark after the time under my direct message or e-mail D (Messages canvas messages/ticks-dm, ticks-android), and
 * the send details it opens (ticks-sheet-android). It replaces UI-66's "Not sent · Try again · Discard · Why?" line:
 * Try again, Discard and Copy details live in the sheet.
 */
@Composable
internal fun DmSendMark(d: Dm, dms: DmSnapshot, world: World, facts: MarkFacts, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val session = LocalSession.current
    val online = LocalStatus.current.online
    val connection = connectionWords()
    val now by rememberUpdatedState(facts)
    var open by remember(d.rid) { mutableStateOf(false) }
    var confirm by remember(d.rid) { mutableStateOf(false) }
    val mark = SendMarks.of(facts)
    SendMarkButton(mark, SendMarks.label(mark, facts), c.muted, onClick = { open = true }, modifier = modifier, tag = "send-mark-dm")
    val to = if (d.isMail) dms.convName(d.conv, world) else ""
    val emailId = d.emailId.orEmpty()
    if (open) {
        val unconfirmed = d.isMail && dms.mailState(d.emailId, session.now()) == MailConfirm.State.UNCONFIRMED
        val tryAgain: suspend () -> Unit = { if (unconfirmed && d.failed == null) session.retryMail(emailId) else session.tryAgainDm(d.rid) }
        val askDiscard: suspend () -> Unit = { confirm = true }
        val discardDm: suspend () -> Unit = { session.discardDm(d.rid) }
        SendDetailsSheet(
            make = { dmDetails(session, d.rid, world, now, online, connection) },
            onTryAgain = tryAgain,
            onDiscard = if (d.isMail) askDiscard else discardDm,
            details = { if (d.isMail) mailWhy(session, d, to)?.details else session.dmSendWhy(d.rid, SEND_APP)?.details },
            onDismiss = { open = false },
        )
    }
    if (confirm) MailDiscardConfirm(to, { session.discardMail(emailId) }) { confirm = false }
}

/** Copy details of an e-mail of mine (UI-69's words; never an address: TO is only in the warning). */
private fun mailWhy(session: Session, d: Dm, to: String): SendWhy? {
    val dms = session.dms.value
    if (d.failed != null || d.pending) return session.dmSendWhy(d.rid, SEND_APP)
    val o = d.emailId?.let { dms.mailOut[it] }
    val r = dms.report(d.emailId)
    val failed = r?.takeIf { it.status == Report.FAILED }?.details
    if (o == null && failed == null) return null
    return SendWhy.email(o?.sentAt, o?.tries ?: 1, to, o?.confirmed ?: true, failed, session.now(), ZoneId.systemDefault(), SEND_APP)
}
