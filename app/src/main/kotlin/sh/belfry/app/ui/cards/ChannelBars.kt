package sh.belfry.app.ui.cards

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Group

/**
 * Bars under a channel's top bar: the answer by e-mail that is counting down (Undo), and, for a
 * pod I am not in, the join / apply bar. (The channel's events, pods and proposals show in the
 * summary line of the channel header, not here.)
 */
@Composable
fun ChannelBars(groupId: String) {
    val world = LocalWorld.current
    val g = world.group(groupId)
    Column {
        UndoSendHost(groupId)
        // the first open after a printed card (SPEC 19.72): its welcome, once
        sh.belfry.app.ui.printed.CardWelcomeBar(groupId)
        // the join / ask bar is at the bottom, where the composer would be (ChannelScreen; the lead 2026-12-09, groups/steward-outside)
        if (g != null && g.isEvent) EventChatBar(groupId)
    }
}

/**
 * Not in this group: join it (open); a closed group or channel: ask to join / to follow, answering its question. Drawn at the
 * bottom of the channel, where the composer would be: one wide button (the lead 2026-12-09; Home canvas groups/steward-outside),
 * or once asked the line that says so.
 */
@Composable
fun JoinBar(g: Group) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val applied = g.applications.any { it.pubkey == world.me }
    val kind = if (g.isPod) "group" else "channel"
    var asking by remember(g.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag("join-bar")) {
        when {
            !g.closed -> BusyButton("Join", onClick = { session.send(Actions.join(g.id)) }, modifier = Modifier.fillMaxWidth())
            applied -> Text("Pending · The $kind’s stewards will answer.", Modifier.fillMaxWidth(), fontSize = 15.sp, lineHeight = 20.sp,
                color = Belfry.colors.text, textAlign = TextAlign.Center)
            else -> BusyButton(sh.belfry.core.model.Followers.askButton(g), onClick = { asking = true },
                modifier = Modifier.fillMaxWidth().testTag("ask-to-join"))
        }
    }
    if (asking) ApplySheet(g) { asking = false }
}

/** A closed group or channel asks its question; the answer goes with the request to join (a 9021). */
@Composable
internal fun ApplySheet(g: Group, onDismiss: () -> Unit) {
    val session = LocalSession.current
    var answer by remember(g.id) { mutableStateOf("") }
    BelfrySheet(onDismiss = onDismiss, title = sh.belfry.core.model.Followers.askTitle(g)) {
        ApplyBody(g, answer, { answer = it }) {
            session.send(Actions.join(g.id, answer.trim()))
            onDismiss()
        }
    }
}

/** The ask sheet's body (tests render it on its own). */
@Composable
internal fun ApplyBody(g: Group, answer: String, onAnswer: (String) -> Unit, onSend: suspend () -> Unit) {
    Column(Modifier.padding(bottom = 16.dp)) {
        Text(g.prompt?.takeIf { it.isNotBlank() } ?: Actions.DEFAULT_PROMPT, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = Belfry.colors.text)
        Gap(10)
        BelfryTextField(answer, onAnswer, Modifier.fillMaxWidth().testTag("apply-answer"), placeholder = "Your answer", singleLine = false, minLines = 4, maxLines = 8, autoFocus = true)
        Gap(12)
        BusyButton("Send my request", onClick = onSend, modifier = Modifier.fillMaxWidth().testTag("apply-send"), enabled = answer.isNotBlank())
        Gap(10)
        Muted("The ${if (g.isPod) "group" else "channel"}’s stewards see your answer and let you in, or not.")
    }
}
