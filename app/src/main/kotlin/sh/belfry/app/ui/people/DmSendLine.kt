package sh.belfry.app.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.chat.MailDiscardConfirm
import sh.belfry.app.ui.chat.SEND_APP
import sh.belfry.app.ui.chat.SendStatusLine
import sh.belfry.app.ui.chat.SendWhySheet
import sh.belfry.app.ui.chat.rememberSendLine
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.Report
import sh.belfry.core.model.World
import sh.belfry.core.outbox.MailConfirm
import sh.belfry.core.outbox.SendWhy
import java.time.ZoneId

/**
 * The line under a direct message or e-mail of mine (UI-66 / UI-69): not out yet "Sending…" →
 * "Not sent · Try again · Discard"; an e-mail out "Sent to the belfry, waiting for its answer" →
 * "The belfry did not confirm · Try again · Discard" (Try again = the same events again; Discard
 * warns that it may have gone out); then the belfry's report as before (Delivered, Not delivered…).
 * The words open Why.
 */
@Composable
internal fun DmStateLine(
    d: Dm, dms: DmSnapshot, world: World, modifier: Modifier = Modifier,
    /** Open Why (the bubble's tap sets it too). */
    whyOpen: MutableState<Boolean> = remember(d.rid) { mutableStateOf(false) },
    /** Set while the line says it did not go: the bubble shows the red "!" beside it. */
    notSent: MutableState<Boolean>? = null,
) {
    if (!d.mine) return
    val c = Belfry.colors
    val session = LocalSession.current
    val online = sh.belfry.app.ui.nav.LocalStatus.current.online
    var why by whyOpen
    var confirm by remember(d.rid) { mutableStateOf(false) }
    val to = if (d.isMail) dms.convName(d.conv, world) else ""
    val discardDm: suspend () -> Unit = { session.discardDm(d.rid) }
    val emailId = d.emailId.orEmpty()
    val retryMail: suspend () -> Unit = { session.retryMail(emailId) }
    val discardMail: suspend () -> Unit = { session.discardMail(emailId) }
    val askDiscard: suspend () -> Unit = { confirm = true }
    val sendNow: suspend () -> Unit = { session.sendNow() }
    val retryDm: suspend () -> Unit = { session.retryDm(d.rid) }
    val dmWhy: () -> SendWhy? = { session.dmSendWhy(d.rid, SEND_APP) }

    // an e-mail between "out" and the belfry's answer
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
    val report = dms.report(d.emailId)
    fun mailWhy(): SendWhy? {
        val o = d.emailId?.let { session.dms.value.mailOut[it] }
        val r = session.dms.value.report(d.emailId)
        val failed = r?.takeIf { it.status == Report.FAILED }?.details
        if (o == null && failed == null) return null
        return SendWhy.email(o?.sentAt, o?.tries ?: 1, to, o?.confirmed ?: true, failed, session.now(), ZoneId.systemDefault(), SEND_APP)
    }

    val notDelivered = d.isMail && report?.status == Report.FAILED
    val failedNow = when {
        d.failed != null -> true
        notDelivered -> true
        mail != null -> mail == MailConfirm.State.UNCONFIRMED && online
        d.pending -> rememberSendLine(d.rid, 0).retry
        else -> false
    }
    SideEffect { if (notSent != null && notSent.value != failedNow) notSent.value = failedNow }
    when {
        d.failed != null -> {
            SendStatusLine("Not sent", true, onWhy = { why = true }, onTryAgain = retryDm, onDiscard = discardDm, modifier = modifier, fontSize = 12.sp, tag = "dm-send")
            if (why) SendWhySheet(dmWhy, retryDm, discardDm) { why = false }
        }
        mail != null && mail == MailConfirm.State.UNCONFIRMED && !online -> {
            // offline is not a failure (Messages v16): no "did not confirm" while the report can't come
            SendStatusLine("Waiting for the connection…", false, onWhy = { why = true }, onTryAgain = null, onDiscard = null, modifier = modifier, fontSize = 12.sp, tag = "mail-send")
            if (why) SendWhySheet({ mailWhy() }, retryMail, discardMail) { why = false }
        }
        mail != null -> {
            val unconfirmed = mail == MailConfirm.State.UNCONFIRMED
            SendStatusLine(
                MailConfirm.words(mail), unconfirmed, onWhy = { why = true },
                onTryAgain = if (unconfirmed) retryMail else null,
                onDiscard = if (unconfirmed) askDiscard else null,
                modifier = modifier, fontSize = 12.sp, tag = "mail-send",
            )
            if (why) SendWhySheet({ mailWhy() }, retryMail, discardMail) { why = false }
            if (confirm) MailDiscardConfirm(to, discardMail) { confirm = false }
        }
        d.pending -> {
            val line = rememberSendLine(d.rid, 0)
            SendStatusLine(
                line.text, line.retry, onWhy = { why = true },
                onTryAgain = if (line.retry) sendNow else null,
                onDiscard = if (!line.retry) null else if (d.isMail) askDiscard else discardDm,
                modifier = modifier, fontSize = 12.sp, tag = "dm-send",
            )
            if (why) SendWhySheet(dmWhy, sendNow, if (d.isMail) discardMail else discardDm) { why = false }
            if (confirm) MailDiscardConfirm(to, discardMail) { confirm = false }
        }
        notDelivered -> {
            // the belfry's final report says it could not send it (Messages v17): no Try again, the same event would change nothing
            SendStatusLine("Not delivered", true, onWhy = { why = true }, onTryAgain = null, onDiscard = discardMail, modifier = modifier, fontSize = 12.sp, tag = "mail-send")
            if (why) SendWhySheet({ mailWhy() }, null, discardMail) { why = false }
        }
        else -> {
            val words = dms.stateLine(d) { world.displayName(it) } ?: if (d.isMail) "Sent" else null
            if (words != null) Text(words, fontSize = 11.sp, color = c.muted, modifier = modifier.testTag("dm-state"))
        }
    }
}
