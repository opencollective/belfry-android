package sh.belfry.app.ui.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.outbox.SendDetails
import sh.belfry.core.outbox.SendDetailsText
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendStep
import sh.belfry.core.outbox.StepState

/**
 * The send details (Messages canvas messages/ticks-sheet-android): a Material bottom sheet opened by the mark only.
 * MAKE is asked again every second while the message is on the clock (at most 3 minutes), and the sheet closes itself
 * once the message is gone (discarded elsewhere). Try again / Discard / Copy details show only on a failed message or
 * one stuck on the clock after tries ([SendDetails.actions]); DETAILS gives Copy details' text (never the message).
 */
@Composable
fun SendDetailsSheet(
    make: () -> SendDetails?,
    onTryAgain: (suspend () -> Unit)?,
    onDiscard: (suspend () -> Unit)?,
    details: () -> String?,
    onDismiss: () -> Unit,
) {
    var tick by remember { mutableIntStateOf(0) }
    val d = remember(tick) { make() }
    LaunchedEffect(d == null) { if (d == null) onDismiss() }
    if (d == null) return
    val clock = d.mark == SendMark.CLOCK
    LaunchedEffect(tick, clock) { if (clock && tick < 180) { delay(1000); tick++ } }
    BelfrySheet(onDismiss = onDismiss) { SendDetailsContent(d, onTryAgain, onDiscard, details, onDismiss) }
}

/** The body of [SendDetailsSheet] (tests render it on its own). */
@Composable
fun SendDetailsContent(
    d: SendDetails,
    onTryAgain: (suspend () -> Unit)?,
    onDiscard: (suspend () -> Unit)?,
    details: () -> String?,
    onDismiss: () -> Unit,
) {
    val c = Belfry.colors
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("send-details")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SendMarkGlyph(d.mark, c.muted, big = true)
            Spacer(Modifier.width(10.dp))
            Text(d.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.testTag("send-details-title"))
        }
        Spacer(Modifier.height(4.dp))
        Text(d.what, fontSize = 14.sp, lineHeight = 19.sp, color = c.muted)
        Spacer(Modifier.height(12.dp))
        Group { d.steps.forEachIndexed { i, s -> StepRow(s, first = i == 0, divider = i > 0) } }
        if (d.facts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Group {
                d.facts.forEachIndexed { i, (k, v) ->
                    LineRow(k, v, divider = i > 0) { SendMarkGlyph(SendMark.CLOCK, c.muted) }
                }
                // Messages v45: the belfry's own status page, after Connection, whenever something went wrong
                if (d.actions) StatusRow()
            }
        }
        if (d.people.isNotEmpty() && d.peopleTitle != null) {
            Spacer(Modifier.height(14.dp))
            Text(d.peopleTitle!!.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = c.muted,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            Group {
                d.people.forEachIndexed { i, p ->
                    LineRow(p.name, p.state, divider = i > 0) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(c.surface2), contentAlignment = Alignment.Center) {
                            Text(p.name.take(1).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                        }
                    }
                }
            }
        }
        if (d.actions) {
            Spacer(Modifier.height(16.dp))
            val busy = rememberBusy() // Try again and Discard lock together
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.canRetry && onTryAgain != null) BusyButton(
                    "Try again", onClick = { onTryAgain(); onDismiss() }, icon = BelfryIcons.Retry, busy = busy,
                    modifier = Modifier.weight(1f).testTag("send-details-try"),
                )
                if (onDiscard != null) BusyButton(
                    "Discard", onClick = { onDiscard(); onDismiss() }, kind = ButtonKind.Danger, icon = BelfryIcons.Trash, busy = busy,
                    modifier = Modifier.weight(1f).testTag("send-details-discard"),
                )
            }
            val text = remember(d) { details() }
            if (text != null) {
                Spacer(Modifier.height(8.dp))
                ActionGroup {
                    ActionRow(if (copied) "Copied" else "Copy details", onClick = { copied = copyText(context, text, "Belfry: send details") },
                        icon = BelfryIcons.Copy, modifier = Modifier.testTag("send-details-copy"))
                }
            }
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, c.line, shape), content = content)
}

/** A step: its glyph, its words (greyed when not reached), the line that says why under it, its time on the right. */
@Composable
private fun StepRow(s: SendStep, first: Boolean, divider: Boolean) {
    val c = Belfry.colors
    val reached = s.state == StepState.DONE || s.state == StepState.FAILED || s.state == StepState.WAITING
    if (divider) Box(Modifier.fillMaxWidth().padding(start = 48.dp).height(1.dp).background(c.line))
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp).testTag("send-step"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            when {
                s.state == StepState.FAILED -> SendMarkGlyph(SendMark.FAILED, c.muted)
                s.state == StepState.WAITING -> SendMarkGlyph(SendMark.CLOCK, c.muted)
                s.state == StepState.NOT_YET -> Box(Modifier.size(9.dp).clip(CircleShape).border(1.5.dp, c.faint, CircleShape))
                first -> androidx.compose.material3.Icon(BelfryIcons.Edit, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
                s.label.startsWith("Read") || s.label.startsWith("Opened") -> SendMarkGlyph(SendMark.TWO_BLUE, c.muted)
                s.label.startsWith("Delivered") -> SendMarkGlyph(SendMark.TWO, c.muted)
                else -> SendMarkGlyph(SendMark.ONE, c.muted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.label, fontSize = 15.sp, lineHeight = 20.sp, color = if (reached) c.text else c.faint,
                fontWeight = if (s.state == StepState.FAILED) FontWeight.SemiBold else FontWeight.Normal)
            s.sub?.let {
                Text(it, fontSize = 13.sp, lineHeight = 17.sp, color = if (s.state == StepState.FAILED) MarkColors.red else c.muted, modifier = Modifier.testTag("send-step-sub"))
            }
        }
        s.right?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, fontSize = 15.sp, color = c.muted, maxLines = 1)
        }
    }
}

@Composable
private fun LineRow(label: String, value: String, divider: Boolean, lead: @Composable () -> Unit) {
    val c = Belfry.colors
    if (divider) Box(Modifier.fillMaxWidth().padding(start = 48.dp).height(1.dp).background(c.line))
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { lead() }
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp, color = c.text, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = 15.sp, color = c.muted)
    }
}

/** Messages v45 "Belfry status": "<domain>/status" and "Check ›", opening the page in the browser. */
@Composable
private fun StatusRow() {
    val c = Belfry.colors
    val session = LocalSession.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val page = SendDetailsText.statusPage(session.community.shownDomain)
    Box(Modifier.fillMaxWidth().padding(start = 48.dp).height(1.dp).background(c.line))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(onClickLabel = "Open the belfry's status page") { runCatching { uri.openUri("https://$page") } }
            .padding(horizontal = 12.dp, vertical = 10.dp).testTag("send-details-status"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { SendMarkGlyph(SendMark.CLOCK, c.muted) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(SendDetailsText.BELFRY_STATUS, fontSize = 15.sp, color = c.text)
            Text(page, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(SendDetailsText.CHECK, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
    }
}

/** The details' Connection row: "Wi-Fi, good", "None since 10:42". */
@Composable
internal fun connectionWords(): String {
    val status = LocalStatus.current
    val session = LocalSession.current
    val world = LocalWorld.current
    val context = LocalContext.current
    val transport = remember(status.online, status.connected) { transportOf(context) }
    return SendDetailsText.connection(status.online, status.connected, transport, session.offlineSince?.let { ChatFormat.time(world, it) })
}

private fun transportOf(context: Context): String? = try {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
    when {
        caps == null -> null
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> null
    }
} catch (e: Exception) {
    null
}
