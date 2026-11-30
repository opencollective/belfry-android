package sh.belfry.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.BuildConfig
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.SendLine
import sh.belfry.core.outbox.SendWhy

/** What Copy details names as the app. */
internal val SEND_APP: String get() = "belfry-android " + BuildConfig.VERSION_NAME

/**
 * The line under a send of mine that is not out (UI-66; canvas messages/send-not-sent): its words
 * (a tap opens Why), and when it says "Not sent", " · Try again · Discard". Words first, colour
 * second (e-ink): "Not sent" is bold as well as red. Both actions lock together while one runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SendStatusLine(
    text: String,
    failed: Boolean,
    onWhy: () -> Unit,
    onTryAgain: (suspend () -> Unit)?,
    onDiscard: (suspend () -> Unit)?,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.sp,
    tag: String = "send-line",
) {
    val c = Belfry.colors
    val busy = rememberBusy()
    val color = if (failed) c.danger else c.faint
    FlowRow(modifier.testTag(tag)) {
        Text(
            text, fontSize = fontSize, color = color, fontWeight = if (failed) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Why") { onWhy() }.testTag("$tag-why"),
        )
        if (onTryAgain != null) {
            Text(" · ", fontSize = fontSize, color = c.muted)
            Text(
                if (busy.busy) "…" else "Try again", fontSize = fontSize, fontWeight = FontWeight.SemiBold, color = c.text,
                modifier = Modifier.clickable(enabled = !busy.busy, role = Role.Button) { busy.run { onTryAgain() } }.testTag("$tag-try"),
            )
        }
        if (onDiscard != null) {
            Text(" · ", fontSize = fontSize, color = c.muted)
            Text(
                "Discard", fontSize = fontSize, fontWeight = FontWeight.SemiBold, color = c.text,
                modifier = Modifier.clickable(enabled = !busy.busy, role = Role.Button) { busy.run { onDiscard() } }.testTag("$tag-discard"),
            )
        }
    }
}

/**
 * Why (UI-66), the Android way (canvas messages/send-why-android): a bottom sheet with the title,
 * one sentence, the labelled facts, then Copy details · Discard · Try again as rows. MAKE is asked
 * again every second while it still waits (the seconds of this try), and the sheet closes itself
 * once the send is gone (out, or discarded elsewhere).
 */
@Composable
fun SendWhySheet(
    make: () -> SendWhy?,
    onTryAgain: (suspend () -> Unit)?,
    onDiscard: (suspend () -> Unit)?,
    onDismiss: () -> Unit,
) {
    var tick by remember { mutableIntStateOf(0) }
    val why = remember(tick) { make() }
    LaunchedEffect(why == null) { if (why == null) onDismiss() }
    if (why == null) return
    val waiting = !why.canRetry && why.title != "Not delivered"
    LaunchedEffect(tick, waiting) {
        // only while it waits (a try's seconds), never for ever
        if (waiting && tick < 180) { delay(1000); tick++ }
    }
    BelfrySheet(onDismiss = onDismiss) { SendWhyContent(why, onTryAgain, onDiscard, onDismiss) }
}

/** The body of [SendWhySheet] (tests render it on its own). */
@Composable
fun SendWhyContent(why: SendWhy, onTryAgain: (suspend () -> Unit)?, onDiscard: (suspend () -> Unit)?, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("send-why")) {
        Text(why.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(6.dp))
        Text(why.summary, fontSize = 15.sp, lineHeight = 21.sp, color = c.text)
        Spacer(Modifier.height(14.dp))
        for ((label, value) in why.rows) {
            Text(label.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = c.muted)
            Text(value, fontSize = 16.sp, lineHeight = 22.sp, color = c.text, modifier = Modifier.padding(bottom = 10.dp))
        }
        Spacer(Modifier.height(6.dp))
        ActionGroup {
            ActionRow(if (copied) "Copied" else "Copy details", onClick = { copied = copyText(context, why.details, "Belfry: send details") }, icon = BelfryIcons.Copy,
                modifier = Modifier.testTag("send-why-copy"))
            if (onDiscard != null) BusyRow("Discard", onClick = { onDiscard(); onDismiss() }, icon = BelfryIcons.Trash, danger = true, sub = why.warning,
                modifier = Modifier.testTag("send-why-discard"))
            if (why.canRetry && onTryAgain != null) BusyRow("Try again", onClick = { onTryAgain(); onDismiss() }, icon = BelfryIcons.Retry,
                modifier = Modifier.testTag("send-why-try"))
        }
        Spacer(Modifier.height(10.dp))
        Text(SendWhy.FOOTNOTE, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted)
    }
}

/**
 * The send line of a channel message (or reply) still in the outbox: Sending… / Sending… · try 2 /
 * Not sent · Try again · Discard; a tap on the words opens Why. Try again publishes the same event.
 */
@Composable
fun PendingSendLine(pending: OutboxItem) {
    val session = LocalSession.current
    val failed = pending.status == OutboxStatus.FAILED
    val line = if (failed) SendLine("Not sent", retry = true) else rememberSendLine(pending.localId, pending.tries)
    var why by remember { mutableStateOf(false) }
    val tryAgain: suspend () -> Unit = { session.tryAgain(pending.localId) }
    val discard: suspend () -> Unit = { session.discard(pending.localId) }
    SendStatusLine(
        line.text, line.retry, onWhy = { why = true },
        onTryAgain = if (line.retry) tryAgain else null, onDiscard = if (line.retry) discard else null,
        modifier = Modifier.padding(top = 2.dp),
    )
    if (why) SendWhySheet({ session.sendWhy(pending.localId, SEND_APP) }, tryAgain, discard) { why = false }
}

/** Discard on an e-mail that may have gone out (UI-69) asks first, with the warning. */
@Composable
fun MailDiscardConfirm(to: String, onDiscard: suspend () -> Unit, onDismiss: () -> Unit) {
    ConfirmSheet(
        title = "Discard this e-mail?", confirmLabel = "Discard",
        message = "It may already have gone out to $to. Discard only removes it here.",
        onConfirm = { onDiscard(); onDismiss() }, onDismiss = onDismiss, confirmTag = "mail-discard-confirm",
    )
}
