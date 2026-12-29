package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.SendMarkGlyph
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Conflict
import sh.belfry.core.model.ConflictText
import sh.belfry.core.model.conflictOf
import sh.belfry.core.model.conflicts
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.nostr.str

/** The red ! of a change that waits for my choice, of channel [h] (null: my profile, the channels' order); a tap opens both versions. Closed without an answer, it stays. */
@Composable
fun ConflictMark(h: String? = null, modifier: Modifier = Modifier) {
    val world = LocalWorld.current
    val first = remember(world, h) { world.conflicts(h).firstOrNull() }
    var open by remember(h) { mutableStateOf(false) }
    if (first == null) return
    Box(modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { open = true }.semantics { contentDescription = ConflictText.MARK }.testTag("conflict-mark"), contentAlignment = Alignment.Center) {
        SendMarkGlyph(SendMark.FAILED, Belfry.colors.muted, big = true)
    }
    if (open) ConflictSheet(first.localId) { open = false }
}

/** The same mark on my picture where the picture itself is what one taps (Me opens, and says in which community). */
@Composable
fun BoxScope.ConflictDot() = SendMarkGlyph(SendMark.FAILED, Belfry.colors.muted, modifier = Modifier.align(Alignment.TopEnd).testTag("conflict-dot"))

/** Their version and mine, one above the other, and I keep one. Answered, or nothing clashes any more: it closes by itself. */
@Composable
fun ConflictSheet(id: String, onClose: () -> Unit) {
    val world = LocalWorld.current
    val session = LocalSession.current
    // (still refused: an answer just given takes it out of these)
    val item = remember(world, id) { world.outboxItems.firstOrNull { it.localId == id }?.takeIf { o -> world.conflicts(o.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)).any { it.localId == id } } }
    val c = remember(world, item) { item?.let { world.conflictOf(it) } }
    // nothing clashes any more (the other one went back, or says the same): it goes by itself, read again at the relay
    LaunchedEffect(c == null) { if (c == null) { if (item != null) session.retry(id); onClose() } }
    if (c == null) return
    BelfrySheet(onDismiss = onClose, title = ConflictText.title(c, world), modifier = Modifier.testTag("conflict-sheet")) {
        ConflictBody(c, onTheirs = { session.discard(id); onClose() }, onMine = { session.saveAnyway(id); onClose() })
    }
}

@Composable
private fun ConflictBody(c: Conflict, onTheirs: suspend () -> Unit, onMine: suspend () -> Unit) {
    val col = Belfry.colors
    val world = LocalWorld.current
    val many = c.keys.size > 1
    val at = ChatFormat.short(world, c.at, LocalSession.current.now()) + ", saved"
    val by = c.by?.takeIf { !c.belfry }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        Text(ConflictText.where(c, world, communityName()) + " · " + if (many) at else ConflictText.PICK, fontSize = 14.sp, color = col.muted)
    }
    for (k in c.keys) {
        if (many) {
            Text(ConflictText.label(c, k, world).replaceFirstChar { it.uppercase() }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = col.muted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(col.surface).padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { Head(ConflictText.theirs(c, world), null); Version(c, k, mine = false) }
                Column(Modifier.weight(1f)) { Head(ConflictText.YOURS, null); Version(c, k, mine = true) }
            }
        } else {
            One { Head(ConflictText.who(c, world) ?: ConflictText.ANOTHER_DEVICE, at, by?.let { world.face(it) }); Version(c, k, mine = false) }
            One { Head(ConflictText.YOURS, ConflictText.NOT_SAVED); Version(c, k, mine = true) }
        }
    }
    if (many) Text(ConflictText.several(c, world), fontSize = 14.sp, lineHeight = 19.sp, color = col.muted, modifier = Modifier.padding(bottom = 4.dp))
    Spacer(Modifier.height(8.dp))
    val busy = sh.belfry.app.ui.kit.rememberBusy() // one answer: both lock together
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BusyButton(ConflictText.keepTheirs(c, world), onClick = onTheirs, kind = ButtonKind.Ghost, busy = busy, modifier = Modifier.weight(1f).testTag("conflict-theirs"))
        BusyButton(ConflictText.KEEP_MINE, onClick = onMine, busy = busy, modifier = Modifier.weight(1f).testTag("conflict-mine"))
    }
}

@Composable
private fun One(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(Belfry.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) { content() }

@Composable
private fun Head(who: String, more: String?, face: Face? = null) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = Belfry.colors
    if (face != null) Avatar(face, size = 20.dp)
    Text(buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(who) }
        if (more != null) append(" · $more")
    }, fontSize = 13.sp, color = c.muted)
}

/** One value; in a long text the words that differ stand on a tint and are underlined (e-ink). */
@Composable
private fun Version(c: Conflict, k: String, mine: Boolean) {
    val col = Belfry.colors
    val world = LocalWorld.current
    val v = (if (mine) c.mine else c.theirs)[k]; val o = (if (mine) c.theirs else c.mine)[k]
    if (k == "picture" && !v.str().isNullOrEmpty()) { Avatar(world.face(world.me).copy(picture = v.str()), modifier = Modifier.padding(top = 6.dp), size = 64.dp); return }
    val text = if (k == "picture") "None" else ConflictText.value(k, v, o, world)
    val other = if (k == "picture") "" else ConflictText.value(k, o, v, world)
    val mark = SpanStyle(background = (if (mine) androidx.compose.ui.graphics.Color(0xFF2F9E5B) else col.danger).copy(alpha = 0.24f), textDecoration = TextDecoration.Underline)
    Text(buildAnnotatedString { for ((t, only) in ConflictText.marked(text, other)) if (only) withStyle(mark) { append(t) } else append(t) }, fontSize = 16.sp, lineHeight = 22.sp, color = col.text, modifier = Modifier.padding(top = 4.dp))
}
