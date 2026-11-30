package sh.belfry.app.ui.cards

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyState
import sh.belfry.app.ui.kit.PeoplePickerSheet
import sh.belfry.app.ui.kit.PickPerson
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.MailAssign
import sh.belfry.core.model.MailAssignText
import sh.belfry.core.model.World
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.readOnlyClosed
import sh.belfry.core.model.mailAssignees
import sh.belfry.core.model.mailHolder
import sh.belfry.core.model.mailsOn

// CH-92: e-mails assigned like to-dos (canvas one-shape/mail-assign-*). The wire is the existing
// `assigned` label (`Actions.assignCard`: e = the thread's root, p = who has it, none = nobody).

/**
 * Who may assign a thread here (the lead's ruling, 2026-11-30, all three platforms: "reuse the same assignment
 * mechanism"): like a to-do, anyone who can write in the channel, to anyone in it. Not while it is locked, not in a
 * closed channel I only read, not in a private group I'm not in (or as a guest there). Answering by e-mail keeps its
 * own rule (the inbox's team).
 */
fun World.mayAssignMail(groupId: String): Boolean {
    if (isLocked(groupId)) return false
    val g = group(groupId) ?: return false
    if (readOnlyClosed(g)) return false
    if (g.isPrivate && (amGuest || (me !in g.members && me !in g.admins))) return false
    return true
}

/**
 * "Assign to": me first, then the channel's people and agents; each with how many e-mails here
 * they have (or "Agent"); whoever has it now is shown but not offered. A tap locks the list with
 * "Assigning…" and gives it.
 */
@Composable
fun MailAssignSheet(groupId: String, t: InboxThread, onDone: () -> Unit) = MailAssignSheet(groupId, t.id, t.subject, t.state.assignee, onDone)

/** The same for one e-mail card ([card] = the id the `assigned` label names). */
@Composable
fun MailAssignSheet(groupId: String, card: String, subject: String, assignee: String?, onDone: () -> Unit) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val people = remember(world, groupId, card) {
        world.mailAssignees(groupId).map { pk ->
            val now = pk == assignee
            val n = world.mailsOn(groupId, pk)
            PickPerson(
                pk,
                if (pk == world.me) MailAssignText.ME else world.displayName(pk),
                world.face(pk),
                sub = when {
                    now -> MailAssignText.HAS_IT_NOW
                    pk == world.me -> world.realName(pk).ifEmpty { null }
                    world.isAgent(pk) -> MailAssignText.AGENT
                    else -> MailAssignText.countLine(n)
                },
                enabled = !now,
            )
        }
    }
    PeoplePickerSheet(
        title = MailAssignText.PICKER_TITLE,
        subtitle = subject.ifEmpty { "(no subject)" },
        searchHint = MailAssignText.searchHint(world.group(groupId)?.name),
        people = people,
        search = { list, q ->
            val keep = MailAssign.search(list.map { it.key }, q, world.me) { pk -> list.first { it.key == pk }.let { p -> p.name + " " + world.realName(pk) } }.toSet()
            list.filter { it.key in keep }
        },
        onPick = { pk -> session.send(Actions.assignCard(groupId, card, pk)) },
        onDismiss = onDone,
        busyWord = MailAssignText.ASSIGNING,
        tag = "mail-picker",
        failedWord = MailAssignText.FAILED,
    )
}

/**
 * "Who has it" under the thread's header (mail-assign-thread, -thread-taken): the face and name
 * (or "Nobody has it yet · Take it, or ask someone"), since when and by whom, then the two actions
 * as for a to-do: Assign to me + Assign to… when nobody has it, Take it over + Reassign… when
 * someone else has it, Reassign… when it is mine. Unassign lives in the header's ⋯.
 */
@Composable
fun WhoHasIt(groupId: String, t: InboxThread, mayAssign: Boolean, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val h = world.mailHolder(t)
    val who = h.who
    val shape = RoundedCornerShape(12.dp)
    val busy = rememberBusy()
    var failed by remember { mutableStateOf(false) }
    Column(
        modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 640.dp).fillMaxWidth().clip(shape).border(1.dp, c.line, shape).padding(12.dp).testTag("mail-who"),
    ) {
        Text(MailAssignText.WHO_HAS_IT, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted)
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (who != null) Avatar(world.face(who), size = 36.dp)
            else Box(Modifier.size(36.dp).clip(CircleShape).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) {
                Icon(BelfryIcons.User, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when (who) { null -> MailAssignText.NOBODY; world.me -> MailAssignText.YOU_HAVE_IT; else -> world.realName(who).ifEmpty { world.displayName(who) } },
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("mail-who-name"),
                )
                val line = if (who == null) MailAssignText.NOBODY_HINT
                else MailAssignText.sinceLine(h, world.me, { ChatFormat.time(world, it) }, { world.displayName(it) })
                line?.let { Text(it, fontSize = 13.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (!mayAssign) return@Column
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (who != world.me) {
                AssignChip(
                    if (who == null) MailAssignText.ASSIGN_ME else MailAssignText.TAKE_OVER, BelfryIcons.User, busy, Modifier.weight(1f).testTag("mail-assign-me"),
                ) { failed = false; busy.run({ failed = true }) { session.send(Actions.assignCard(groupId, t.id, world.me)) } }
            }
            AssignChip(
                if (who == null) MailAssignText.ASSIGN_TO else MailAssignText.REASSIGN, BelfryIcons.Users, null, Modifier.weight(1f).testTag("mail-assign-to"),
                enabled = !busy.busy, onClick = onPick,
            )
        }
        if (failed) Text(MailAssignText.FAILED, fontSize = 13.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp))
    }
}

/** One of the two actions: an outlined row button with its icon (a spinner while [busy] runs). */
@Composable
private fun AssignChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, busy: BusyState?, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(Belfry.buttonRadius)
    val running = busy?.busy == true
    val on = enabled && !running
    Row(
        modifier.clip(shape).border(1.dp, c.line, shape).clickable(enabled = on, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (running) Spinner(size = 16.dp) else Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (running) MailAssignText.ASSIGNING else label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on || running) c.text else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
