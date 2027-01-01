package sh.belfry.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Nav
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.taskOrMoved
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ActivityPreview
import sh.belfry.core.model.ActivityRuns
import sh.belfry.core.model.FeedItem
import sh.belfry.core.model.PreviewKind
import sh.belfry.core.model.Previews
import sh.belfry.core.model.Reaction
import sh.belfry.core.model.World

// CH-85 / CH-86 (Channels canvas v30: channels/activity-folded, -expanded, -react, -react-hold, -react-folded): four or
// more similar activity lines in a row by one author fold into one line with a caret at its START (› folded, ⌄ open;
// a tap on the line does the same, no button at the bottom); reactions on activity lines; holding a line opens its
// menu (the reaction row, Open the to-do, Reply, Copy link). The grouping rule is core's `ActivityRuns`.

/**
 * What the channel screen keeps about its activity lines while it shows the channel: which runs are open (folded again
 * when the channel is left: never persisted, unlike a line's own card in [PreviewMemory]) and the line being held.
 */
class ActivityLinesState {
    val open = mutableStateMapOf<String, Boolean>()
    var held by mutableStateOf<ActivityPreview?>(null)

    fun isOpen(run: FeedItem): Boolean = open[run.key] == true
    fun toggle(run: FeedItem) { if (isOpen(run)) open.remove(run.key) else open[run.key] = true }
}

/** One per channel: a new channel (or coming back to this one) starts with every run folded. */
@Composable
fun rememberActivityLines(groupId: String): ActivityLinesState = remember(groupId) { ActivityLinesState() }

internal fun PreviewKind.lineIcon(): ImageVector = when (this) {
    PreviewKind.TODO -> MoreIcons.Todo
    PreviewKind.EVENT -> BelfryIcons.Calendar
    PreviewKind.MEETING -> BelfryIcons.Users
    PreviewKind.PROPOSAL -> BelfryIcons.Proposal
}

/** The item a line is about, on its own screen. */
internal fun openLineItem(nav: Nav, groupId: String, p: ActivityPreview) = when (p.kind) {
    PreviewKind.TODO -> nav.go(Routes.todo(groupId, p.ref))
    PreviewKind.EVENT, PreviewKind.MEETING -> nav.go(Routes.event(p.ref))
    PreviewKind.PROPOSAL -> nav.go(Routes.proposal(p.ref))
}

private fun openWord(k: PreviewKind) = when (k) {
    PreviewKind.TODO -> "Open the to-do"
    PreviewKind.EVENT -> "Open the event"
    PreviewKind.MEETING -> "Open the meeting"
    PreviewKind.PROPOSAL -> "Open the proposal"
}

/** A folded run: › / ⌄, the kind's icon, "<first name> <made 27 to-dos>", the first line's time; folded, the lines' reactions added up. */
@Composable
fun ActivityRunRow(groupId: String, run: FeedItem.Run, lines: ActivityLinesState) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val first = run.lines.first()
    val name = world.firstName(first.who)
    val words = ActivityRuns.phrase(run.lines, mine = first.who == world.me)
    RunFold(
        run, lines, first.kind.lineIcon(),
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(name) }
            append(" ")
            append(words)
        },
        folded = {
            val sums = ActivityRuns.sum(run.lines.map { world.reactionsOf(groupId, it.eventId) })
            if (sums.isNotEmpty()) SummedChips(sums, Modifier.padding(start = 64.dp, end = 16.dp, bottom = 4.dp))
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 52.dp, end = 8.dp, bottom = 4.dp).testTag("run-lines")) {
            for (l in run.lines) RunLine(groupId, l, lines)
        }
    }
}

/** Folded joins, "5 people joined": opened, each as its own line ([row]). */
@Composable
fun JoinsRunRow(run: FeedItem.Joins, lines: ActivityLinesState, row: @Composable (FeedItem) -> Unit) {
    val c = Belfry.colors
    val (count, rest) = ActivityRuns.joined(LocalWorld.current, run)
    RunFold(
        run, lines, BelfryIcons.Users,
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(count) }
            append(rest)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, bottom = 4.dp).testTag("run-lines")) { for (j in run.rows) row(j) }
    }
}

/** A run's line, › folded / ⌄ open, with the first one's time; under it [folded] or [opened]. */
@Composable
private fun RunFold(run: FeedItem, lines: ActivityLinesState, icon: ImageVector, words: AnnotatedString, folded: @Composable () -> Unit = {}, opened: @Composable () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val open = lines.isOpen(run)
    Column(Modifier.fillMaxWidth().testTag("run-${run.key}")) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Fold these lines" else "Show the lines") { lines.toggle(run) }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .heightIn(min = 40.dp)
                .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                .testTag("run-line"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // the only control, at the start (e-ink: its shape says the state, not a shade)
            Icon(
                if (open) BelfryIcons.ChevronDown else BelfryIcons.Chevron, contentDescription = null, tint = c.text,
                modifier = Modifier.size(20.dp).testTag(if (open) "run-caret-open" else "run-caret-folded"),
            )
            Spacer(Modifier.width(4.dp))
            Icon(icon, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                words,
                fontSize = 14.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(ChatFormat.time(world, run.at), fontSize = 12.sp, color = c.faint, maxLines = 1)
        }
        if (open) opened() else folded()
    }
}

/** A folded run's chips: read-only (open it to react to one line); mine in a dark frame and bold, as on a message. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummedChips(sums: List<ActivityRuns.Sum>, modifier: Modifier) {
    val c = Belfry.colors
    FlowRow(modifier.testTag("run-reactions"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in sums) {
            val shape = RoundedCornerShape(99.dp)
            Row(
                Modifier.clip(shape).background(if (s.mine) c.surface2 else c.surface).border(1.dp, if (s.mine) c.text else c.line, shape)
                    .semantics { contentDescription = "${s.emoji} ${s.count}" + if (s.mine) ", yours among them" else "" }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.emoji, fontSize = 14.sp)
                Spacer(Modifier.width(5.dp))
                Text(s.count.toString(), fontSize = 13.sp, fontWeight = if (s.mine) FontWeight.SemiBold else FontWeight.Normal, color = c.text)
            }
        }
    }
}

/** One line of an open run: a to-do's tick and title ("for Ana" when someone has it), or the item's title; opens it; held: its menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RunLine(groupId: String, l: ActivityPreview, lines: ActivityLinesState) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val task = if (l.kind == PreviewKind.TODO) world.taskOrMoved(groupId, l.ref)?.forMe(world.me) else null
    Column(Modifier.fillMaxWidth().testTag("run-item")) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    role = Role.Button, onClickLabel = openWord(l.kind), onLongClickLabel = "More",
                    onLongClick = { lines.held = l },
                ) { openLineItem(nav, groupId, l) }
                .heightIn(min = 40.dp)
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (l.kind == PreviewKind.TODO) {
                val done = task?.done == true
                if (done) Box(Modifier.size(20.dp).clip(CircleShape).background(c.text), contentAlignment = Alignment.Center) {
                    Icon(BelfryIcons.Check, contentDescription = "Done", tint = c.bg, modifier = Modifier.size(14.dp))
                } else Box(Modifier.size(20.dp).clip(CircleShape).border(2.dp, c.text, CircleShape).semantics { contentDescription = "Not done" })
            } else {
                Icon(l.kind.lineIcon(), contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            // "for Ana" when someone has it (activity-expanded)
            val who = if (task?.everybody == true) "everybody" else task?.assignee?.let { if (it == world.me) "you" else world.firstName(it) }
            Text(
                buildAnnotatedString {
                    append(l.title + Previews.after(l))
                    if (who != null && l.verb != Previews.COMMENTED) withStyle(SpanStyle(color = c.muted, fontSize = 13.sp)) { append("  for $who") }
                },
                fontSize = 14.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        }
        LineReactions(groupId, l, lines, Modifier.padding(start = 34.dp, bottom = 2.dp))
    }
}

/**
 * A line's own reactions: as a message's chips (a tap adds or takes back mine, ☺+ adds another). The message row's
 * `Reactions` is private to MessageRow.kt (branch react-who changes it); this one is drawn alike and sends the same
 * kind 7 through [sh.belfry.core.engine.Session.toggleReaction] with `k` = the line's kind.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineReactions(groupId: String, l: ActivityPreview, lines: ActivityLinesState, modifier: Modifier = Modifier) {
    if (l.eventId.isEmpty()) return
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val reactions: List<Reaction> = world.reactionsOf(groupId, l.eventId)
    if (reactions.isEmpty()) return
    ReactionChips(
        reactions, chipTag = "line-chip",
        onToggle = { r -> if (session.reading) session.askToJoin() else session.toggleReaction(groupId, l.eventId, l.signer, r.emoji, l.eventKind) },
        onAdd = { if (session.reading) session.askToJoin() else lines.held = l },
        modifier = modifier.padding(top = 2.dp, bottom = 2.dp).testTag("line-reactions"),
    )
}

/** The line as the menu shows it, under the reactions: "Ben marked Fix the gate latch done · 10:05". */
@Composable
private fun HeldLine(world: World, l: ActivityPreview) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(l.kind.lineIcon(), contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(world.firstName(l.who)) }
                val words = Previews.words(l.verb, Previews.receiver(l, world.me, world::firstName))
                append(" " + words.before)
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(l.title) }
                append(words.after + Previews.after(l))
            },
            fontSize = 14.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(ChatFormat.time(world, l.at), fontSize = 12.sp, color = c.faint)
    }
}

/**
 * Holding an activity line (channels/activity-react-hold): the message menu with only what applies: the reaction row
 * (my most used first; ☺+ for more), then Open the to-do (the event, the proposal), Reply, Copy link. [onReply]: the
 * channel's composer, focused, naming the line's author.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityLineSheet(groupId: String, lines: ActivityLinesState, onReply: (ActivityPreview) -> Unit) {
    val l = lines.held ?: return
    val close = { lines.held = null }
    BelfrySheet(onDismiss = close) { ActivityLineMenu(groupId, l, close, onReply) }
}

/** The menu's body (also drawn by itself in tests). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityLineMenu(groupId: String, l: ActivityPreview, close: () -> Unit, onReply: (ActivityPreview) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val reacting = rememberBusy()
    val top = remember(world) { myTopEmojis(world, 5) }
    var more by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val mine = world.reactionsOf(groupId, l.eventId).filter { it.mine != null }.map { it.emoji }.toSet()
    val react: suspend (String) -> Unit = { e ->
        if (session.reading) session.askToJoin() else session.toggleReaction(groupId, l.eventId, l.signer, e, l.eventKind)
        close()
    }
    Column(Modifier.fillMaxWidth().testTag("line-menu")) {
        if (l.eventId.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                for (e in top) EmojiButton(e, e in mine, reacting) { react(e) }
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(if (more) c.surface2 else c.surface)
                        .clickable(role = Role.Button, onClickLabel = "More emojis") { more = !more },
                    contentAlignment = Alignment.Center,
                ) { Icon(BelfryIcons.SmilePlus, contentDescription = "More emojis", tint = c.muted, modifier = Modifier.size(22.dp)) }
            }
            if (more) {
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (e in Actions.MORE_EMOJIS) EmojiButton(e, e in mine, reacting, small = true) { react(e) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        HeldLine(world, l)
        Spacer(Modifier.height(10.dp))
        ActionGroup {
            ActionRow(openWord(l.kind), onClick = { close(); openLineItem(nav, groupId, l) }, icon = l.kind.lineIcon(), modifier = Modifier.testTag("line-open"))
            if (!session.reading) ActionRow("Reply", onClick = { close(); onReply(l) }, icon = BelfryIcons.Reply, modifier = Modifier.testTag("line-reply"))
            if (l.eventId.isNotEmpty()) ActionRow(
                if (copied) "Copied" else "Copy link",
                onClick = { copyText(context, session.community.messageLink(groupId, l.eventId, world.calendar.firstOrNull { it.groupId == groupId }?.link)); copied = true },
                icon = BelfryIcons.Link, modifier = Modifier.testTag("line-copy-link"),
            )
        }
    }
}
