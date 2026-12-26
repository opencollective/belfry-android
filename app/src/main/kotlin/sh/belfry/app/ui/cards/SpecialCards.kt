package sh.belfry.app.ui.cards

import sh.belfry.core.model.peopleIn
import sh.belfry.core.model.runs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.MailAssignText
import sh.belfry.core.model.GroupLock
import sh.belfry.core.model.GroupState
import sh.belfry.core.model.groupState
import sh.belfry.core.model.CardState
import sh.belfry.core.model.CardStatus
import sh.belfry.core.model.MailOriginal
import sh.belfry.core.model.Message
import sh.belfry.core.model.ProposalStatus
import sh.belfry.core.model.Special

/**
 * What a special post shows in the feed, below the author line (the feed already wrote
 * "Created a group / an event / a proposal" above it): an event, pod or proposal card, a member's
 * e-mail, a shared-inbox card, an answer sent as the channel. It renders the message's whole
 * content (the feed draws no text of its own for these), but not its reactions or thread chip.
 */
@Composable
fun SpecialCard(groupId: String, message: Message, modifier: Modifier = Modifier) {
    when (val s = message.special) {
        is Special.None -> Unit
        is Special.EventCard -> EventCard(s.coord, message.text, modifier)
        is Special.PodCard -> if (message.author != message.pubkey) CardGroupCard(s.podId, message, modifier) else PodCard(s.podId, message.text, modifier)
        is Special.TopicCard -> TopicCard(s.channelId, message, modifier)
        is Special.ProposalCard -> ProposalCard(s.groupId, message.text, modifier)
        is Special.MemberMail -> MemberMailPost(message, s, modifier)
        is Special.InboxCard -> InboxCardView(groupId, message, s, modifier)
        is Special.SentAsChannel -> SentCard(groupId, message, s, modifier)
    }
}

/** When the thing a card points at has not synced yet: the post's own readable text. */
@Composable
private fun Fallback(text: String, modifier: Modifier) {
    if (text.isNotEmpty()) MarkdownText(text, modifier)
}

@Composable
private fun CardTitle(text: String) {
    Text(text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun EventCard(coord: String, fallback: String, modifier: Modifier = Modifier) {
    val e = LocalWorld.current.calEvent(coord) ?: return Fallback(fallback, modifier)
    EventCardView(e, null, modifier)
}

@Composable
internal fun PodCard(podId: String, fallback: String, modifier: Modifier = Modifier) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    // SPEC 19.30: a deleted group's card says so and is not a button; an archived one opens read only
    when (world.groupState(podId)) {
        GroupState.DELETED -> return GoneCard(GroupLock.cardName(fallback) ?: "A group", "This group has been deleted", null, modifier)
        GroupState.ARCHIVED -> return GoneCard(world.group(podId)?.name ?: GroupLock.cardName(fallback) ?: "A group", "Archived", { nav.go(Routes.chat(podId)) }, modifier)
        else -> {}
    }
    val g = world.group(podId) ?: return Fallback(fallback, modifier)
    val inIt = world.me in g.members
    val applied = g.applications.any { it.pubkey == world.me }
    CardFrame(modifier.testTag("pod-card"), onClick = { nav.openChannel(podId) }) {
        IconChip(BelfryIcons.Pod)
        GapW(12)
        Column(Modifier.weight(1f)) {
            CardTitle(g.name)
            if (g.about.isNotEmpty()) Muted(g.about, maxLines = 2)
            Muted((if (g.isPrivate) "Private group" else if (g.closed) "Closed group" else "Group") + " · " + sh.belfry.core.model.HeadCount.words(world.peopleIn(g)) + (if (inIt) " · you’re in" else ""), maxLines = 1)
        }
        // a Private group has no Join / Apply (SPEC 19.59)
        if (!inIt && !g.isPrivate) {
            GapW(8)
            when {
                !g.closed -> BusyButton("Join", onClick = { session.send(Actions.join(podId)) }, small = true)
                applied -> Badge("Requested", Tone.Warm)
                else -> Badge("Closed")
            }
        }
    }
}

/** The card of a group that is gone or archived: greyed, its name and state; a button only when it opens. */
@Composable
private fun GoneCard(name: String, state: String, onClick: (() -> Unit)?, modifier: Modifier) {
    val c = Belfry.colors
    val click = if (onClick != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick) else Modifier
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).then(click).padding(12.dp).testTag("group-gone-card"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(BelfryIcons.Pod, contentDescription = null, tint = c.faint, modifier = Modifier.size(22.dp))
        GapW(12)
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state, fontSize = 14.sp, color = c.muted)
        }
        if (onClick != null) Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun ProposalCard(groupId: String, fallback: String, modifier: Modifier = Modifier) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val p = world.proposalFor(groupId) ?: return Fallback(fallback, modifier)
    val t = p.tally
    val mine = world.myVote(p)
    CardFrame(modifier.testTag("proposal-card"), onClick = { nav.go(Routes.proposal(groupId)) }) {
        IconChip(BelfryIcons.Proposal)
        GapW(12)
        Column(Modifier.weight(1f)) {
            CardTitle(p.title)
            if (p.summary.isNotEmpty()) Muted(p.summary, maxLines = 2)
            Gap(4)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(p.status.label, p.status.tone())
                GapW(8)
                Muted(
                    "v${p.version}" + (if (p.poll != null && p.status == ProposalStatus.VOTING) " · ${t["yes"] ?: 0} yes · ${t["no"] ?: 0} no" else ""),
                    Modifier.weight(1f),
                    maxLines = 1,
                )
            }
            if (mine != null && p.votingNow) Muted("You voted " + voteLabel(mine).lowercase(), maxLines = 1)
        }
    }
}

internal fun voteLabel(option: String): String = sh.belfry.core.model.Proposal.VOTE_OPTIONS.firstOrNull { it.first == option }?.second ?: option

// ---- e-mail ------------------------------------------------------------------------------

@Composable
private fun MailLabel(icon: ImageVector, text: String) {
    val c = Belfry.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 2.dp)) {
        Icon(icon, contentDescription = null, tint = c.orange, modifier = Modifier.size(14.dp))
        GapW(6)
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.orange, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Subject(text: String) {
    if (text.isNotEmpty()) Text(text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text)
}

@Composable
private fun FullMailLink(onClick: () -> Unit) {
    Text(
        "Full e-mail",
        Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        fontSize = 13.sp,
        color = Belfry.colors.text,
        textDecoration = TextDecoration.Underline,
    )
}

/** A member's e-mail to `<channel>@`, posted as their message: "via e-mail", one tap from the whole mail. */
@Composable
private fun MemberMailPost(m: Message, s: Special.MemberMail, modifier: Modifier) {
    var full by remember(m.id) { mutableStateOf<MailOriginal?>(null) }
    Column(modifier) {
        MailLabel(BelfryIcons.Mail, "via e-mail")
        Subject(s.subject)
        if (m.body.isNotEmpty()) MarkdownText(m.body)
        s.original?.let { o -> FullMailLink { full = o } }
    }
    full?.let { FullMailSheet(s.subject, it) { full = null } }
}

@Composable
private fun MailFrame(modifier: Modifier, strong: Boolean, content: @Composable () -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .padding(top = 4.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(if (strong) c.orange.copy(alpha = 0.07f) else c.bg)
            .border(1.dp, c.orange.copy(alpha = if (strong) 0.55f else 0.35f), shape)
            .padding(10.dp),
    ) { content() }
}

internal fun CardStatus.tone(): Tone = when (this) {
    CardStatus.OPEN -> Tone.Warm
    CardStatus.WAITING -> Tone.Good
    CardStatus.CLOSED -> Tone.Neutral
}

/** Shared inbox: an e-mail from outside, as a bronze card with its status and who took it. */
@Composable
internal fun InboxCardView(groupId: String, m: Message, card: Special.InboxCard, modifier: Modifier = Modifier) {
    val world = LocalWorld.current
    val c = Belfry.colors
    val state = world.inboxStates(groupId)[m.id] ?: CardState()
    var menu by remember(m.id) { mutableStateOf(false) }
    var writing by remember(m.id) { mutableStateOf(false) }
    var full by remember(m.id) { mutableStateOf(false) }
    val who = if (card.name.isNotEmpty()) "${card.name} <${card.from}>" else card.from
    val first = card.name.split(' ').firstOrNull { it.isNotEmpty() } ?: card.from

    // Undo brings the answer back in its sheet.
    val reopen = ReplyQueue.reopen
    LaunchedEffect(reopen) {
        if (reopen == m.id) {
            ReplyQueue.reopen = null
            writing = true
        }
    }

    MailFrame(modifier.testTag("inbox-card"), strong = true) {
        // SPEC 19.88 (encrypted/group-email): in a private group the belfry encrypted it on arrival: just "By e-mail"
        val byMail = sh.belfry.app.ui.nav.LocalSession.current.enc3View?.groupPrivate(groupId) == true
        MailLabel(BelfryIcons.Inbox, "E-mail received · " + ChatFormat.time(world, m.at) + if (byMail) " · " + sh.belfry.core.model.GroupEncText.BY_EMAIL else "")
        Text(who, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted)
        // docs/one-shape.md 4: who else it was for, on its own line, only when there is a Cc
        val cc = sh.belfry.core.model.MailInbox.people(m.ev.tags, "cc")
        if (cc.isNotEmpty()) Text("Cc " + cc.joinToString(", ") { it.shown }, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.testTag("inbox-cc"))
        if (!card.verified) Text("unverified sender", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.danger)
        Subject(card.subject)
        MarkdownText(m.body.ifEmpty { "(empty)" })
        if (card.original != null) FullMailLink { full = true }
        Gap(8)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { menu = true }.testTag("inbox-actions").padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Badge(state.status.label, state.status.tone())
            GapW(8)
            Muted(state.assignee?.let { world.displayName(it) } ?: "Nobody yet", Modifier.weight(1f), maxLines = 1)
            Icon(BelfryIcons.More, contentDescription = "Actions for this e-mail", tint = c.muted, modifier = Modifier.size(20.dp))
        }
    }

    if (menu) InboxActionsSheet(groupId, m, card, state, first, onDismiss = { menu = false }, onReply = { menu = false; writing = true }, onFull = { menu = false; full = true })
    if (writing) ReplySheet(groupId, m, card) { writing = false }
    val original = card.original
    if (full && original != null) FullMailSheet(card.subject, original) { full = false }
}

/** What can be done with an e-mail in a shared inbox: answer, take, close. */
@Composable
internal fun InboxActionsSheet(
    groupId: String,
    m: Message,
    card: Special.InboxCard,
    state: CardState,
    first: String,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onFull: () -> Unit,
) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val reachable = world.mailReachable(groupId)
    val canSend = world.runs(groupId) && reachable
    val mineNow = state.assignee == world.me
    val closed = state.status == CardStatus.CLOSED
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        MailAssignSheet(groupId, m.id, card.subject, state.assignee) { picking = false; onDismiss() }
        return
    }
    BelfrySheet(onDismiss = onDismiss, title = "E-mail from $first") {
        Column(Modifier.padding(bottom = 16.dp)) {
            ActionGroup {
                ActionRow(
                    "Reply by e-mail",
                    onClick = if (canSend) onReply else null,
                    modifier = Modifier.testTag("inbox-reply"),
                    icon = BelfryIcons.Reply,
                    sub = if (canSend) "Goes out as ${world.mailAddress(groupId)}" else if (!reachable) REPLY_OFF else REPLY_NOT_ALLOWED,
                    enabled = canSend,
                )
                // CH-92: assigned like a to-do (Assign to me / Assign to…, Take it over / Reassign…, Unassign)
                val who = state.assignee
                val mayAssign = world.mayAssignMail(groupId)
                if (mayAssign && !mineNow) BusyRow(
                    if (who == null) MailAssignText.ASSIGN_ME else MailAssignText.TAKE_OVER,
                    onClick = {
                        session.send(Actions.assignCard(groupId, m.id, world.me))
                        onDismiss()
                    },
                    modifier = Modifier.testTag("inbox-assign-me"),
                    icon = BelfryIcons.User,
                    sub = MailAssignText.rowLine(who, world.me) { world.displayName(it) },
                )
                if (mayAssign) ActionRow(
                    if (who == null) MailAssignText.ASSIGN_TO else MailAssignText.REASSIGN,
                    onClick = { picking = true },
                    modifier = Modifier.testTag("inbox-assign-to"),
                    icon = BelfryIcons.Users,
                    sub = if (mineNow) MailAssignText.YOU_HAVE_IT else null,
                    chevron = true,
                )
                if (mayAssign && who != null) BusyRow(
                    MailAssignText.UNASSIGN,
                    onClick = {
                        session.send(Actions.assignCard(groupId, m.id, ""))
                        onDismiss()
                    },
                    modifier = Modifier.testTag("inbox-unassign"),
                    icon = BelfryIcons.Close,
                )
                BusyRow(
                    if (closed) "Reopen" else "Close",
                    onClick = {
                        session.send(Actions.setCardStatus(groupId, m.id, !closed))
                        onDismiss()
                    },
                    modifier = Modifier.testTag("inbox-close"),
                    icon = if (closed) BelfryIcons.Retry else BelfryIcons.Check,
                )
            }
            if (card.original != null) {
                Gap(12)
                ActionGroup { ActionRow("Full e-mail", onClick = onFull, icon = BelfryIcons.Mail) }
            }
        }
    }
}

/** An answer that went out by e-mail as the channel. */
@Composable
private fun SentCard(groupId: String, m: Message, s: Special.SentAsChannel, modifier: Modifier) {
    val world = LocalWorld.current
    val by = if (s.by.isNotEmpty()) world.displayName(s.by) else "a member"
    MailFrame(modifier.testTag("sent-card"), strong = false) {
        MailLabel(BelfryIcons.Send, "E-mail sent by $by as $groupId@ · " + ChatFormat.time(world, m.at))
        val people = (sh.belfry.core.model.MailInbox.people(m.ev.tags, "to") + sh.belfry.core.model.MailInbox.people(m.ev.tags, "cc")).map { it.shown }
        if (people.isNotEmpty()) Text("Sent by e-mail to " + sh.belfry.core.model.MailInbox.names(people), fontSize = 13.sp, lineHeight = 18.sp, color = Belfry.colors.muted)
        else if (s.to.isNotEmpty()) Text("To ${s.to}", fontSize = 13.sp, lineHeight = 18.sp, color = Belfry.colors.muted)
        Subject(s.subject)
        if (m.text.isNotEmpty()) MarkdownText(m.text)
    }
}
