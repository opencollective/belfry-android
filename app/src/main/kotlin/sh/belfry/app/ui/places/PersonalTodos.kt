package sh.belfry.app.ui.places

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Group
import sh.belfry.core.model.PersonalTodo
import sh.belfry.core.model.PersonalTodos

private val DONE = Color(0xFF2E9E5B)

/** A personal to-do's ring (CH-102): a tap sends done / undone. Done = filled AND a check mark (e-ink). */
@Composable
fun PersonalTodoTick(t: PersonalTodo) {
    val c = Belfry.colors
    val session = LocalSession.current
    val check = rememberBusy()
    Box(
        Modifier.size(44.dp).clickable(enabled = !check.busy, role = Role.Checkbox) { check.run { session.setPersonalTodoDone(t.id, !t.done) } }
            .semantics { contentDescription = if (t.done) "Mark as not done" else "Mark as done" }.testTag("personal-tick-" + t.id),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (t.done) DONE else c.bg).border(1.5.dp, if (t.done) DONE else c.orange, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (check.busy) Spinner(size = 12.dp)
            else if (t.done) Icon(BelfryIcons.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
    }
}

/**
 * A personal to-do in To-dos (board todos/my-todos-justme): ring · title and "Just me" where "#channel" goes · ›.
 * It is mine, so always under "On you"; the row opens Notes to myself.
 */
@Composable
fun PersonalTodoRow(t: PersonalTodo) {
    val c = Belfry.colors
    val nav = LocalNav.current
    val dms = LocalDms.current
    Row(
        Modifier.fillMaxWidth().background(c.bg)
            .clickable(role = Role.Button, onClickLabel = "Open Notes to myself") { nav.go(Routes.conversation(dms.notesConv)) }
            .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp).testTag("personal-row-" + t.id),
        verticalAlignment = Alignment.Top, // UI-119: the circle on the first line
    ) {
        PersonalTodoTick(t)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f).padding(top = 11.dp, bottom = 9.dp)) {
            Text(
                sh.belfry.app.ui.kit.shownLine(t.title), fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
            )
            val at = sh.belfry.app.ui.nav.LocalWorld.current.ctx.zone
            val now = LocalSession.current.now()
            Text(PersonalTodos.JUST_ME + (t.due?.takeIf { !t.done }?.let { " · due " + sh.belfry.core.model.TodoShape.dueLabel(it, at, now) } ?: ""), fontSize = 13.sp, color = c.muted, maxLines = 1)
            sh.belfry.app.ui.panes.RowCommunity()
        }
        Icon(BelfryIcons.Chevron, null, tint = c.faint, modifier = Modifier.align(Alignment.CenterVertically).size(16.dp))
    }
}

/**
 * A personal to-do in Notes to myself (branding/wide-notes-justme): a card at the 2100's time with its ring, its title,
 * "Just me · To-do", and its comments under it. Not a message line: no bubble, no unread.
 */
@Composable
fun PersonalTodoCard(t: PersonalTodo) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
        Column(
            Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, c.line, RoundedCornerShape(16.dp)).background(c.surface)
                .padding(end = 12.dp, bottom = 6.dp).testTag("personal-card-" + t.id),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                PersonalTodoTick(t)
                Column(Modifier.weight(1f, fill = false).padding(top = 11.dp, bottom = 6.dp)) {
                    Text(
                        sh.belfry.app.ui.kit.shownLine(t.title), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                        color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    )
                    Text(PersonalTodos.CARD_LINE, fontSize = 13.sp, color = c.muted)
                }
            }
            for (m in t.comments) Text(sh.belfry.app.ui.kit.shownLine(m.text), fontSize = 14.sp, lineHeight = 19.sp, color = c.text, modifier = Modifier.padding(start = 44.dp, top = 2.dp))
        }
    }
}

/**
 * Where a new to-do goes (Branding v21, branding/wide-today-justme): "Just me" first and chosen by default, then the
 * channels. CHANNEL null = Just me.
 */
@Composable
fun TodoPlacePicker(channel: String?, choices: List<Group>, onPick: (String?) -> Unit) {
    val world = LocalWorld.current
    var open by remember { mutableStateOf(false) }
    val g = channel?.let { world.group(it) }
    ActionGroup {
        Box {
            ActionRow(
                if (channel == null) PersonalTodos.JUST_ME else "In " + (g?.name ?: channel), onClick = { open = true },
                icon = if (channel == null) BelfryIcons.User else g?.glyph(world)?.icon() ?: BelfryIcons.Hash,
                sub = if (channel == null) PersonalTodos.PICK_SUB else "Where it goes", chevron = true, modifier = Modifier.testTag("todo-place-pick"),
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text(PersonalTodos.JUST_ME) }, leadingIcon = { Icon(BelfryIcons.User, contentDescription = null) },
                    onClick = { onPick(null); open = false }, modifier = Modifier.testTag("todo-place-justme"),
                )
                for (x in choices) DropdownMenuItem(
                    text = { Text(x.name) }, leadingIcon = { Icon(x.glyph(world).icon(), contentDescription = null) },
                    onClick = { onPick(x.id); open = false },
                )
            }
        }
    }
}

