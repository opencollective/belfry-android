package sh.belfry.app.ui.chat

import sh.belfry.app.ui.kit.ConfirmSheet
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.ButtonMark
import sh.belfry.core.model.Buttons
import sh.belfry.core.model.Message
import sh.belfry.core.model.MessageButton
import sh.belfry.core.model.Waiting
import sh.belfry.core.model.buttonsForMe
import sh.belfry.core.model.deciders

/** The boards' green of an approval (channels/actions-feed, -dark). */
private val DONE_LIGHT = Color(0xFF248A3D)
private val DONE_DARK = Color(0xFF30D158)

/**
 * The buttons under a message (SPEC 19.36): filled for primary, outlined for plain, error
 * colours for danger. A tap locks them all with a spinner on the one pressed until the handler
 * answers (or 20 s pass: "No answer yet."); the answer to my press shows under them; once a
 * trusted answer closes them they are replaced by its line for everyone.
 * MSG-113: in a channel's [feed] only that line shows, or that my own press failed ("Couldn't publish"); the buttons, the
 * reason and another try are on the opened message.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MessageButtons(groupId: String, m: Message, feed: Boolean = false) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val buttons = world.buttons(m)
    if (buttons.isEmpty()) return
    val state = world.buttonState(m)
    val nav = LocalNav.current
    var who by remember(m.id) { mutableStateOf(false) }
    val waitingLine = if (state.closed) null else Waiting.line(buttons)
    if (who && waitingLine != null) DecidersSheet(waitingLine, buttons, opened = !feed, onClose = { who = false }) { who = false; nav.go(Routes.profile(it)) }
    if (waitingLine != null) Row(Modifier.padding(top = if (Waiting.explains(buttons)) 0.dp else 6.dp).testTag("buttons-waiting"), verticalAlignment = Alignment.CenterVertically) {
        Text(waitingLine, fontSize = 14.sp, color = c.muted)
        if (Waiting.explains(buttons)) InfoDot("Who can decide", { who = true }, Modifier.testTag("buttons-who"))
    }
    if (feed && !state.closed) {
        if (state.mine?.ok == false) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp).testTag("buttons-failed")) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = c.danger, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(Buttons.failedLine(buttons.firstOrNull { it.id == state.pressedButton }), fontSize = 14.sp, color = c.danger)
        }
        return
    }
    val waitingNow = state.myPress != null && state.mine == null && !state.closed
    val now by rememberNow(if (waitingNow) 1_000 else 30_000)
    val busy = rememberBusy()
    var tapped by remember(m.id) { mutableStateOf<String?>(null) }
    var sendError by remember(m.id) { mutableStateOf<String?>(null) }
    var asking by remember(m.id) { mutableStateOf<MessageButton?>(null) }

    Column(Modifier.padding(top = 6.dp, bottom = 2.dp).testTag("buttons-" + m.id)) {
        if (state.closed) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("buttons-closed")) {
                // docs/actions.md: green ✓, grey ×, or grey words alone (e-ink: the mark's shape says it, not the colour)
                val color = if (state.mark == ButtonMark.DONE) (if (c.isDark) DONE_DARK else DONE_LIGHT) else c.muted
                if (state.mark != ButtonMark.UNKNOWN) {
                    val done = state.mark == ButtonMark.DONE
                    Icon(if (done) BelfryIcons.Check else BelfryIcons.Close, contentDescription = null, tint = color, modifier = Modifier.size(16.dp).testTag(if (done) "buttons-mark-done" else "buttons-mark-refused"))
                    Spacer(Modifier.width(6.dp))
                }
                val at = state.closedAt
                Text(
                    state.closedLine(world.me, world.realName(world.me)) + if (feed || at == null) "" else " · " + ChatFormat.closedAt(world, at, now),
                    fontSize = 14.sp, color = color,
                )
            }
            return@Column
        }
        val waiting = state.waiting(now)
        val locked = busy.busy || waiting
        val spinning = if (busy.busy) tapped else if (waiting) state.pressedButton else null

        fun press(b: MessageButton) {
            sendError = null
            tapped = b.id
            busy.run(onError = { e -> if (!(e is ActionException && e.code == sh.belfry.core.model.GuestMode.REFUSED)) sendError = (e as? ActionException)?.message ?: Buttons.NOT_SENT }) {
                session.pressButton(groupId, m, b)
            }
        }
        fun tap(b: MessageButton) {
            if (session.reading) { session.askToJoin(); return }
            if (b.belfry || b.danger) asking = b else press(b)
        }

        val mayPress = world.buttonsForMe(buttons, session.stewardsRead)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in mayPress) {
                val enabled = !locked && !b.unknown
                val content: @Composable () -> Unit = {
                    if (spinning == b.id) {
                        Spinner(size = 16.dp, color = if (b.primary) c.onAccent else c.muted)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(b.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                val mod = Modifier.heightIn(min = 40.dp).testTag("button-" + b.id)
                when {
                    b.primary -> Button(
                        onClick = { tap(b) }, enabled = enabled, modifier = mod,
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    ) { content() }
                    b.danger -> OutlinedButton(
                        onClick = { tap(b) }, enabled = enabled, modifier = mod,
                        border = BorderStroke(1.dp, if (enabled) c.danger else c.line),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.danger),
                    ) { content() }
                    else -> OutlinedButton(
                        onClick = { tap(b) }, enabled = enabled, modifier = mod,
                        border = BorderStroke(1.dp, c.line),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
                    ) { content() }
                }
            }
        }
        val mine = state.mine
        val failed = sendError
        val line: Pair<String, Boolean>? = when {
            failed != null -> failed to true
            busy.busy || waiting -> null
            mine != null && !mine.ok -> mine.text to true
            mine != null && mine.text.isNotEmpty() -> mine.text to false
            state.noAnswer(now) -> Buttons.TIMEOUT_TEXT to false
            mayPress.any { it.unknown } -> Buttons.UPDATE_APP to false
            else -> null
        }
        if (line != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp).testTag("buttons-line")) {
                if (line.second) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = c.danger, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(line.first, fontSize = 14.sp, color = if (line.second) c.danger else c.muted)
            }
        }

        asking?.let { b ->
            // the app's own confirmation (a sheet, never a system dialog): the question, then the line under it
            val (question, detail) = Buttons.confirmParts((if (b.belfry) Buttons.confirmText(b.action, world.ctx.domain) else null) ?: "${b.label}?")
            ConfirmSheet(
                title = question,
                confirmLabel = if (b.belfry) Buttons.confirmLabel(b.action) else b.label,
                onConfirm = { asking = null; press(b) },
                onDismiss = { asking = null },
                message = detail,
                danger = b.danger,
                confirmTag = "button-confirm",
            )
        }
    }
}

/** channels/actions-waiting-sheet: who can decide, by name; a tap opens their profile. */
@Composable
private fun DecidersSheet(title: String, buttons: List<MessageButton>, opened: Boolean, onClose: () -> Unit, onProfile: (String) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val people = world.deciders()
    BelfrySheet(onDismiss = onClose, title = title) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("deciders")) {
            Text(Waiting.who(buttons, sh.belfry.app.ui.people.communityName(), people.isNotEmpty()), fontSize = 16.sp, lineHeight = 22.sp, color = c.text)
            for (pk in people) Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onProfile(pk) }.padding(vertical = 10.dp).testTag("decider"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(world.face(pk), size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(world.realName(pk).ifEmpty { world.displayName(pk) } + if (pk == world.me) " (you)" else "", fontSize = 17.sp, color = c.text, modifier = Modifier.weight(1f))
                Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            }
            if (world.me in people) Text(
                Waiting.INCLUDES_YOU + if (opened) "" else " " + Waiting.OPEN_TO_DECIDE, fontSize = 15.sp, lineHeight = 21.sp, color = c.text,
                modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface).padding(12.dp),
            )
        }
    }
}
