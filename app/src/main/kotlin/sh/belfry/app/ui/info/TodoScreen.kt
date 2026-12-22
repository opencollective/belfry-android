package sh.belfry.app.ui.info

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.core.model.TodoLine
import sh.belfry.core.model.TodoShape
import sh.belfry.core.model.editTask
import sh.belfry.core.model.taskCurrent
import sh.belfry.core.model.todoVersions
import sh.belfry.core.model.taskEvent
import sh.belfry.core.model.todoDescription
import sh.belfry.core.model.todoLines
import sh.belfry.core.model.todoSourceAuthor
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyIconButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.LinkText
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.WorkRing
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.TodoAssign
import sh.belfry.core.model.todoOnItLine
import sh.belfry.core.model.todoPeople
import sh.belfry.core.model.todoPersonLine
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.MarkdownText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import sh.belfry.core.model.todoWho
import sh.belfry.core.model.TodoTimeline
import sh.belfry.core.model.todoDoneBy
import sh.belfry.core.model.TodoWho
import androidx.compose.ui.draw.drawBehind

// To-dos (tasklist.sh kinds 2100-2103, SPEC 19.40): every row in a list is the tick box (its own
// tap target), the title and who is on it, and a chevron; the row opens the to-do's own screen,
// where it is given to someone ("Who is on it" at the top), discussed, and (⋯) unassigned or
// deleted. A row swiped to the right gives it to me, or, further, opens the people list (IOS-31;
// To-dos canvas v6, todos/list-swipe-iphone*, todo-screen-iphone*). Words: core TodoAssign.

/** The tick of a done to-do (canvas one-shape/todo-done): the same green on both themes. */
private val DONE_GREEN = Color(0xFF2E9E5B)

/** The round box that ticks a to-do off, or opens it again (locks while it is being sent). */
@Composable
fun TodoTick(groupId: String, t: Task, size: androidx.compose.ui.unit.Dp = 24.dp) {
    val c = Belfry.colors
    val session = LocalSession.current
    val check = rememberBusy()
    val now by rememberNow()
    Box(Modifier.size(44.dp).clickable(enabled = !check.busy, role = Role.Checkbox) {
        check.run { session.send(Actions.taskAction(groupId, t.id, if (t.done) "undone" else "done")) }
    }.semantics { contentDescription = if (t.done) "Mark as not done" else "Mark as done" }.testTag("todo-tick-" + t.id), contentAlignment = Alignment.Center) {
        Box(
            // done: filled green AND a check mark (e-ink: the mark carries it, not the colour)
            Modifier.size(size).clip(CircleShape).background(if (t.done) DONE_GREEN else c.bg)
                .border(1.5.dp, if (t.done) DONE_GREEN else if (t.assignee != null) c.orange else c.faint, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (check.busy) Spinner(size = 12.dp)
            else if (t.done) Icon(BelfryIcons.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
            else if (t.isWorking(now)) WorkRing(t.since ?: now, now, size = size)
        }
    }
}

/**
 * A to-do in a list: tick box · title and who · ›. The row (not the box) opens the to-do.
 *
 * Swiped to the right (Material's SwipeToDismissBox, the swipe actions of Gmail's list; the row
 * always springs back): a little = "Me", let go and it is on me; further = "Someone else…", let go
 * and the people list opens (canvas todos/list-swipe-iphone-me, -else). Nothing to the left. The
 * same two are the row's accessibility actions (TalkBack, switch access, keyboards). The label is
 * words in a frame that change, not a colour, for e-ink.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoListRow(groupId: String, t: Task, sub: String? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val now by rememberNow()
    var picking by remember { mutableStateOf(false) }
    var width by remember { mutableStateOf(0f) }
    val busy = rememberBusy()
    val toMe: () -> Unit = {
        if (t.assignee != world.me) busy.run({ android.widget.Toast.makeText(context, TodoAssign.FAILED, android.widget.Toast.LENGTH_SHORT).show() }) {
            session.send(Actions.assignTask(groupId, t.id, world.me, world.me))
        }
    }
    // the swipe state keeps its first lambda: it reads the newest of these
    val onSwipe by androidx.compose.runtime.rememberUpdatedState { s: TodoAssign.Swipe ->
        when (s) {
            TodoAssign.Swipe.ME -> toMe()
            TodoAssign.Swipe.ELSE -> { picking = true }
            TodoAssign.Swipe.NONE -> {}
        }
    }
    val holder = remember { arrayOfNulls<androidx.compose.material3.SwipeToDismissBoxState>(1) }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            if (v == SwipeToDismissBoxValue.StartToEnd) {
                val off = holder[0]?.let { runCatching { it.requireOffset() }.getOrNull() } ?: 0f
                onSwipe(TodoAssign.swipe(off, width))
            }
            v == SwipeToDismissBoxValue.Settled // never dismissed: the row stays in the list
        },
        positionalThreshold = { d -> d * TodoAssign.SWIPE_ME_AT },
    )
    holder[0] = state
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat() },
        enableDismissFromStartToEnd = !t.done,
        enableDismissFromEndToStart = false,
        backgroundContent = {
            val off = runCatching { state.requireOffset() }.getOrDefault(0f)
            val far = TodoAssign.swipe(off, width) == TodoAssign.Swipe.ELSE
            Row(Modifier.fillMaxSize().background(c.surface2).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (off > 0f) Row(
                    Modifier.border(1.5.dp, c.text, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp).testTag("todo-swipe-label"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (busy.busy) Spinner(size = 16.dp)
                    else Icon(if (far) BelfryIcons.Users else BelfryIcons.User, null, tint = c.text, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (far) TodoAssign.SWIPE_ELSE else TodoAssign.SWIPE_ME, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                }
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().background(c.surface).alpha(if (t.pending || busy.busy) 0.6f else 1f)
                .clickable(role = Role.Button, onClickLabel = "Open the to-do") { nav.go(Routes.todo(groupId, t.id)) }
                .semantics {
                    if (!t.done) customActions = listOf(
                        CustomAccessibilityAction(TodoAssign.TO_ME) { toMe(); true },
                        CustomAccessibilityAction(TodoAssign.TO_SOMEONE) { picking = true; true },
                    )
                }
                .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp)
                .testTag("todo-row-" + t.id),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TodoTick(groupId, t)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    t.title, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                )
                val who = if (t.done) "Done" else world.todoWho(t, now) + (t.due?.let { " · Due " + TodoShape.dueLabel(it, world.ctx.zone, now) } ?: "")
                val comments = if (t.comments.isNotEmpty()) " · ${t.comments.size} " + (if (t.comments.size == 1) "comment" else "comments") else ""
                Text((sub?.let { "$it · " } ?: "") + who + comments, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.faint)
        }
    }
    if (picking) AssignSheet(groupId, t, onDone = { picking = false })
}

/**
 * One to-do (Xavier, 2026-12-22): the top bar says its title, who is on it, where, and what is attached; under it ONE list that
 * scrolls whole: the to-do (one disc, its tick, level with the title's first line; its due date; its text, folded behind "Show
 * more"), then its feed (who made it, gave it, did it, changed it, and the comments, by time); the comment box at the foot.
 * No drawer over the conversation. OPEN: everything shown (its rows too).
 */
@Composable
fun TodoScreen(groupId: String, taskId: String, startOpen: Boolean = false, startDueSheet: Boolean = false) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    val t = world.tasks(groupId).firstOrNull { it.id == taskId }?.forMe(world.me)
    var dueSheet by remember { mutableStateOf(startDueSheet) }
    var editSheet by remember { mutableStateOf(false) }
    // the + sheet of the comment box; "Add a picture or a file" on the to-do opens it too (CH-111)
    var plusOpen by remember(taskId) { mutableStateOf(false) }
    var open by rememberSaveable(taskId) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("todo-screen")) {
        if (t == null) {
            TopBar("To-do", subtitle = world.group(groupId)?.name, navigation = { BackButton { nav.back() } })
            EmptyState("This to-do is gone", text = "It was deleted, or it hasn't arrived on this device yet.", icon = BelfryIcons.Check)
            return@Column
        }
        // CH-113 (Xavier 2026-12-20): one feed, done or not: what happened and the comments, by time
        val lines = remember(world, t.id, t.done, now / 3600) { world.todoLines(groupId, t.id, now) }
        TodoBar(groupId, t, lines, now, onEdit = { editSheet = true })
        Hairline()
        TodoFeed(groupId, t, lines, now, Modifier.weight(1f)) {
            TodoItself(groupId, t, now, open, onOpen = { open = it }, onDue = { dueSheet = true }, onEdit = { editSheet = true }, onAdd = { plusOpen = true })
        }
        TodoComposer(groupId, t, plusOpen, onPlus = { plusOpen = it })
    }
    if (dueSheet && t != null) DueSheet(groupId, t, onDone = { dueSheet = false })
    if (editSheet && t != null) TodoEditSheet(groupId, t, onDone = { editSheet = false })
}

/** The to-do at the top of its list: the tick and the title, its date, its text and files; OPEN also its rows. */
@Composable
private fun TodoItself(groupId: String, t: Task, now: Long, open: Boolean, onOpen: (Boolean) -> Unit, onDue: () -> Unit, onEdit: () -> Unit, onAdd: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val zone = world.ctx.zone
    val description = remember(world, t.id) { world.todoDescription(groupId, t) }
    val body = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp).testTag(if (open) "todo-full" else "todo-folded")) {
        // the tick's 44 dp target puts its disc's middle 22 dp down: the title's first line (22 dp high) starts 11 dp down
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp), verticalAlignment = Alignment.Top) {
            TodoTick(groupId, t)
            Column(Modifier.weight(1f).padding(start = 4.dp, top = 11.dp, bottom = 6.dp)) {
                Text(
                    t.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    modifier = Modifier.testTag("todo-title"),
                )
                val due = t.due
                if (t.done) Text(
                    t.doneAt?.let { "Done " + TodoShape.dayLabel(it, zone, now) } ?: "Done", fontSize = 14.sp, color = c.muted,
                    modifier = Modifier.padding(top = 2.dp).testTag("todo-done-day"),
                ) else if (due != null) Text(
                    "Due " + TodoShape.dueLabel(due, zone, now), fontSize = 14.sp, color = c.muted,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClickLabel = "Change the due date", onClick = onDue)
                        .padding(vertical = 4.dp).testTag("todo-due"),
                )
            }
        }
        if (description != null) {
            // the to-do's text as Markdown (the messages' renderer); folded: about its first four lines
            val fold = !open && TodoShape.isLong(description)
            MarkdownText(
                description, modifier = body.padding(top = 2.dp).then(if (fold) Modifier.heightIn(max = 88.dp).clipToBounds() else Modifier).testTag("todo-description"),
                fontSize = 15.sp, maxLines = if (fold) 4 else Int.MAX_VALUE,
            )
        }
        // CH-111: the to-do's own pictures and files, as a message's; open: "Add" at the end of its pictures
        if (t.media.isNotEmpty()) Column(body.testTag("todo-media")) {
            val chat = sh.belfry.app.ui.chat.rememberChatState("todo-media:" + t.id)
            if (open) sh.belfry.app.ui.people.MediaWithAdd(t.media, chat, tag = "todo-add-files", onAdd = onAdd)
            else sh.belfry.app.ui.chat.MediaList(t.media, chat)
            chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
        }
        if (open) {
            if (t.media.isEmpty()) Box(body) { sh.belfry.app.ui.people.AddToTodoRow(false, tag = "todo-add-files", onAdd = onAdd) }
            val source = t.source
            if (source != null) {
                val from = world.todoSourceAuthor(groupId, t)
                Text(
                    (if (from != null) "From ${if (from == world.me) "your" else world.displayName(from) + "'s"} message" else "From a message") + " ›",
                    fontSize = 14.sp, color = c.muted,
                    modifier = Modifier.padding(start = 12.dp, top = 4.dp).clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClickLabel = "Open the message it came from") { nav.go(Routes.thread(groupId, source)) }
                        .padding(horizontal = 4.dp, vertical = 6.dp).testTag("todo-source"),
                )
            }
            // CH-106: anyone who may do it changes it; every change is a line in the feed
            Spacer(Modifier.height(8.dp))
            ActionGroup(body) {
                ActionRow(TodoAssign.EDIT, onClick = onEdit, icon = BelfryIcons.Edit, chevron = true, modifier = Modifier.testTag("todo-edit-row"))
                if (!t.done) ActionRow(if (t.due == null) "Set a due date" else "Change the due date", onClick = onDue, icon = BelfryIcons.Calendar, chevron = true, modifier = Modifier.testTag("todo-due-row"))
            }
        }
        Text(
            if (open) "Show less" else "Show more", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = TextDecoration.Underline,
            modifier = Modifier.padding(start = 12.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClickLabel = if (open) "Show less of the to-do" else "Show the whole to-do") { onOpen(!open) }
                .padding(horizontal = 4.dp, vertical = 8.dp).testTag("todo-more"),
        )
        Hairline()
    }
}

/** The one list: HEAD (the to-do), then what happened and what was said, by day. */
@Composable
private fun TodoFeed(groupId: String, t: Task, lines: List<TodoLine>, now: Long, modifier: Modifier, head: @Composable () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    var version by remember(t.id) { mutableStateOf<String?>(null) }
    // a version can be opened once there is more than one
    val versions = remember(world, t.id) { world.todoVersions(groupId, t.id) }
    // the rows: a day label before each new day, then the lines (a day label is a String, a line a TodoLine)
    val rows: List<Any> = remember(lines, now / 3600) {
        val out = ArrayList<Any>()
        var lastDay: java.time.LocalDate? = null
        for (l in lines) {
            val d = world.dayOf(l.at)
            if (d != lastDay) { lastDay = d; out.add(ChatFormat.day(world, l.at, now)) }
            out.add(l)
        }
        out
    }
    // it opens at the top; a new line shows itself when it is mine or I was at the end
    val state = rememberLazyListState()
    var had by remember(t.id) { mutableStateOf(rows.size) }
    LaunchedEffect(rows.size) {
        val atEnd = (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= had
        if (rows.size > had && (atEnd || lines.lastOrNull()?.who == world.me)) state.animateScrollToItem(rows.size)
        had = rows.size
    }
    LazyColumn(modifier.fillMaxWidth().testTag("todo-feed"), state = state, contentPadding = PaddingValues(bottom = 8.dp)) {
        item(key = "todo") { head() }
        for ((i, r) in rows.withIndex()) {
            if (r is TodoLine) item(key = r.id + r.what) {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    if (r.comment != null) TodoComment(r)
                    else TodoQuietLine(r, onOpen = if (versions.size > 1 && versions.any { it.id == r.id }) ({ version = r.id }) else null)
                }
            }
            else item(key = "day-$i") {
                Text(r.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
        }
        if (lines.none { it.comment != null }) item(key = "empty") {
            Text("No comments yet. Say something about it below.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
    versions.firstOrNull { it.id == version }?.let { VersionSheet(it, first = it.id == t.id, now) { version = null } }
}

/** One version of a to-do as it stood (CH-106: anyone can see any of them). */
@Composable
private fun VersionSheet(v: sh.belfry.core.model.TodoVersion, first: Boolean, now: Long, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    BelfrySheet(onDismiss = onClose, title = if (first) "As it was made" else "This version", modifier = Modifier.testTag("todo-version")) {
        val who = if (v.who == world.me) "You" else world.displayName(v.who)
        Text(who + " · " + TodoTimeline.dayAndTime(v.at, world.ctx.zone, now), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(bottom = 12.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            Text(v.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.testTag("todo-version-title"))
            Text(v.due?.let { "Due " + TodoShape.dueLabel(it, world.ctx.zone, now) } ?: "No due date", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp))
            v.description?.let { MarkdownText(it, modifier = Modifier.padding(top = 8.dp), fontSize = 15.sp) }
            if (v.media.isNotEmpty()) {
                val chat = sh.belfry.app.ui.chat.rememberChatState("todo-version:" + v.id)
                sh.belfry.app.ui.chat.MediaList(v.media, chat)
                chat.viewer?.let { x -> sh.belfry.app.ui.chat.ImageViewer(x) { chat.viewer = null } }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Edit the to-do (CH-106, CH-108): its title and its description, by anyone who may do it; Save sends a new version (1010). */
@Composable
internal fun TodoEditSheet(groupId: String, t: Task, onDone: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    // what shows as its text may be the message it came from: it becomes the to-do's own only when it is changed
    val shown = remember(t.id) { world.todoDescription(groupId, t).orEmpty() }
    var title by rememberSaveable(t.id) { mutableStateOf(t.title) }
    var text by rememberSaveable(t.id) { mutableStateOf(shown) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    val max = sh.belfry.core.model.OneShape.MAX_DESCRIPTION
    val limit = sh.belfry.core.model.TextLimit.TODO
    val changed = title.trim() != t.title || text.trim() != shown.trim()
    BelfrySheet(onDismiss = { if (!busy.busy) onDone() }, title = TodoAssign.EDIT, modifier = Modifier.testTag("todo-edit-sheet")) {
        BelfryTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("todo-edit-title"), label = "Title", singleLine = false, maxLines = 4, enabled = !busy.busy,
            error = limit.error(title), counter = limit.counter(title),
        )
        Spacer(Modifier.height(12.dp))
        BelfryTextField(
            text, { text = it }, Modifier.fillMaxWidth().testTag("todo-edit-text"), label = "Description", singleLine = false, minLines = 3, maxLines = 8, enabled = !busy.busy,
            hint = TodoAssign.EDIT_NOTE, error = if (text.trim().length > max) "${text.trim().length - max} too long. A description holds $max characters." else null,
        )
        Spacer(Modifier.height(12.dp))
        BusyButton(
            "Save", {
                val w = session.world.value
                val made = w.taskEvent(groupId, t.id) ?: throw IllegalStateException("not here")
                val now = w.taskCurrent(groupId, t.id) ?: made
                // only what I changed: the rest as it stands now
                val description = if (text.trim() != shown.trim()) text else sh.belfry.core.model.OneShape.description(now.tags)
                val name = if (title.trim() != t.title) title else sh.belfry.core.model.TodoFiles.read(now.content, now.tags).first
                session.send(Actions.editTask(made, now, name, sh.belfry.core.model.OneShape.due(now.tags), description)); onDone()
            },
            modifier = Modifier.fillMaxWidth().testTag("todo-edit-save"), busy = busy,
            enabled = changed && title.isNotBlank() && limit.error(title) == null && text.trim().length <= max,
            onError = { error = "That did not work. Try again." },
        )
        error?.let { Text(it, color = c.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TodoQuietLine(l: TodoLine, onOpen: (() -> Unit)? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val icon = when (l.what) {
        "due" -> BelfryIcons.Calendar
        "done" -> BelfryIcons.Check
        "undone" -> BelfryIcons.Retry
        "created" -> BelfryIcons.Plus
        "title", "description" -> BelfryIcons.Edit
        "files" -> BelfryIcons.Image
        "claim", "assign", "unassign", "unclaim" -> BelfryIcons.User
        else -> BelfryIcons.Check
    }
    val name = world.displayName(l.who)
    Row(
        Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClickLabel = "See this version", onClick = onOpen) else Modifier)
            .padding(vertical = 5.dp).testTag("todo-line-" + l.what),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(name) }
                append(" " + (l.words ?: ""))
            },
            fontSize = 14.sp, lineHeight = 19.sp, color = c.muted, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(ChatFormat.time(world, l.at), fontSize = 12.sp, color = c.faint)
        if (onOpen != null) Icon(BelfryIcons.Chevron, null, tint = c.muted, modifier = Modifier.padding(start = 4.dp).size(14.dp))
    }
}

@Composable
private fun TodoComment(l: TodoLine) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("todo-comment-row"), verticalAlignment = Alignment.Top) {
        // CH-121: a tap on a face opens the profile
        Avatar(l.who, world.displayName(l.who), picture = world.profiles[l.who]?.picture, size = 32.dp,
            modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open the profile") { nav.go(sh.belfry.app.ui.nav.Routes.profile(l.who)) }.testTag("comment-face"))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(world.displayName(l.who), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text(ChatFormat.time(world, l.at), fontSize = 12.sp, color = c.faint)
            }
            // a picture link shows as the picture (canvas v180); a comment that is only pictures says so. CH-101: its
            // `imeta` files first, then picture links of an older comment; @ names drawn like a message's
            val (text, linked) = sh.belfry.core.model.todoCommentPictures(l.comment ?: "")
            val pictures = l.media + linked.filter { p -> l.media.none { it.url == p.url } }
            if (text.isNotEmpty()) sh.belfry.app.ui.kit.MarkdownText(text, fontSize = 15.sp)
            else if (pictures.isNotEmpty()) {
                // a comment that is only files (CH-101: an audio or a document too): say what it added
                val all = pictures.all { it.isImage }
                val n = pictures.size
                Text(if (all) (if (n == 1) "added a picture" else "added $n pictures") else (if (n == 1) "added a file" else "added $n files"), fontSize = 14.sp, color = c.muted)
            }
            if (l.preview.isNotEmpty() && text.isNotEmpty()) {
                val session = LocalSession.current
                val p = remember(text, l.preview) { session.linkPreviews.read(text, l.preview) }
                if (p != null) sh.belfry.app.ui.chat.LinkPreviewBox(p)
            }
            if (pictures.isNotEmpty()) {
                val chat = sh.belfry.app.ui.chat.rememberChatState("todo-comment:" + l.id)
                sh.belfry.app.ui.chat.MediaList(pictures, chat)
                chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
            }
        }
    }
}

/**
 * "Comment": the one Composer (UI-84) sending a kind 2103 through the outbox (CH-101): pictures and files as `imeta`,
 * @ people as `nostr:npub` + `p`, # channels in the text, the link preview as a kind 9's (the lead 2026-12-14), the draft
 * kept on this device. No recorder yet (audio comes later on all three, the lead 2026-12-14).
 */
@Composable
private fun TodoComposer(groupId: String, t: Task, plusOpen: Boolean, onPlus: (Boolean) -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val world = LocalWorld.current
    val composer = sh.belfry.app.ui.chat.rememberComposerState(t.id)
    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding().imePadding()) {
        Hairline()
        sh.belfry.app.ui.chat.Composer(
            composer,
            placeholder = "Comment",
            onSend = { text, files, picked, _ -> session.commentTask(groupId, t.id, text, files, picked, preview = composer.previewTags(world.ctx.domain, session.community.blossom)) },
            linkPreview = session.previewModeForGroup(groupId),
            modifier = Modifier.testTag("todo-comment"),
            onPlus = { onPlus(true) },
            groupId = groupId,
            draftKey = sh.belfry.core.model.ComposerDraft.todo(t.id),
            limit = sh.belfry.core.model.TextLimit.COMMENT,
        )
    }
    if (plusOpen) sh.belfry.app.ui.chat.FilesPlusSheet(composer, onClose = { onPlus(false) }) { text, file, picked ->
        sh.belfry.core.model.TextLimit.COMMENT.error(text)?.let { throw sh.belfry.core.engine.ActionException("too_long", it) }
        session.commentTask(groupId, t.id, text, listOf(file), picked)
    }
}

/**
 * The due date (anyone who may do it, CH-106): a real date and time (Material's pickers), saved as a new
 * version of the to-do (kind 1010) with everything else kept; "Remove the due date" sends one without.
 */
@Composable
internal fun DueSheet(groupId: String, t: Task, onDone: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val now by rememberNow()
    val zone = world.ctx.zone
    val start = remember(t.id) {
        t.due?.let { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDateTime() }
            ?: java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate().plusDays(1).atTime(9, 0)
    }
    var date by remember(t.id) { mutableStateOf(start.toLocalDate()) }
    var time by remember(t.id) { mutableStateOf(start.toLocalTime()) }
    var pick by remember { mutableStateOf(0) } // 1 date, 2 time
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    val chosen = date.atTime(time).atZone(zone).toEpochSecond()
    BelfrySheet(onDismiss = { if (!busy.busy) onDone() }, title = if (t.due == null) "Set a due date" else "Change the due date", modifier = Modifier.testTag("todo-due-sheet")) {
        ActionGroup {
            ActionRow("Day", onClick = { pick = 1 }, icon = BelfryIcons.Calendar, value = TodoShape.dayLabel(chosen, zone, now), chevron = true, modifier = Modifier.testTag("due-date"))
            ActionRow("Time", onClick = { pick = 2 }, icon = BelfryIcons.Clock, value = TodoShape.dueLabel(chosen, zone, now).substringAfter(", "), chevron = true, modifier = Modifier.testTag("due-time"))
        }
        Spacer(Modifier.height(10.dp))
        Text("Due " + TodoShape.dueLabel(chosen, zone, now), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(horizontal = 4.dp).testTag("due-preview"))
        Spacer(Modifier.height(12.dp))
        val ev = world.taskEvent(groupId, t.id)
        suspend fun save(due: Long?) {
            val w = session.world.value
            val made = w.taskEvent(groupId, t.id) ?: throw IllegalStateException("not here")
            val now1 = w.taskCurrent(groupId, t.id) ?: made
            session.send(Actions.editTask(made, now1, sh.belfry.core.model.TodoFiles.read(now1.content, now1.tags).first, due, sh.belfry.core.model.OneShape.description(now1.tags)))
            onDone()
        }
        BusyButton(
            "Save", { save(chosen) },
            modifier = Modifier.fillMaxWidth().testTag("due-save"), enabled = ev != null && chosen != t.due, busy = busy,
            onError = { error = "That did not work. Try again." },
        )
        if (t.due != null) {
            Spacer(Modifier.height(12.dp))
            ActionGroup {
                BusyRow(
                    "Remove the due date", { save(null) },
                    icon = BelfryIcons.Close, danger = true, busy = busy, enabled = ev != null, modifier = Modifier.testTag("due-remove"),
                    onError = { error = "That did not work. Try again." },
                )
            }
        }
        if (ev == null) Text("This to-do hasn't arrived on this device yet.", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp))
        error?.let { Text(it, color = c.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(12.dp))
    }
    if (pick == 1) sh.belfry.app.ui.cards.PickDate(date, onDismiss = { pick = 0 }) { date = it }
    if (pick == 2) sh.belfry.app.ui.cards.PickTime(time, onDismiss = { pick = 0 }) { time = it }
}

/**
 * The people list ("Assign to", canvas todos/list-swipe-iphone-picker): Me first, then the channel's
 * people and agents, searchable. A tap locks the whole list and that row says "Assigning…" until
 * the assign is queued (outbox), then the sheet closes.
 */
@Composable
internal fun AssignSheet(groupId: String, t: Task, onDone: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var query by remember { mutableStateOf("") }
    val people = remember(world, groupId, query) { world.todoPeople(groupId, query) }
    val busy = rememberBusy()
    var chosen by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    BelfrySheet(onDismiss = { if (!busy.busy) onDone() }, title = TodoAssign.PICKER_TITLE, modifier = Modifier.testTag("todo-assign-sheet")) {
        Text(t.title, fontSize = 14.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 10.dp))
        BelfryTextField(
            query, { query = it }, Modifier.fillMaxWidth().testTag("todo-assign-search"),
            placeholder = TodoAssign.search(world.group(groupId)?.name), enabled = !busy.busy,
            autoFocus = true,
        )
        Spacer(Modifier.height(10.dp))
        if (people.isEmpty()) {
            Text(TodoAssign.NO_MATCH, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp).testTag("todo-assign-none"))
        } else ActionGroup {
            for (pk in people) {
                val going = busy.busy && chosen == pk
                val sub = when {
                    going -> TodoAssign.ASSIGNING
                    pk == t.assignee -> TodoAssign.ON_IT_NOW
                    else -> world.todoPersonLine(groupId, pk)
                }
                ActionRow(
                    if (pk == world.me) TodoAssign.ME else world.displayName(pk),
                    onClick = {
                        chosen = pk
                        busy.run({ error = TodoAssign.FAILED }) { session.send(Actions.assignTask(groupId, t.id, pk, world.me)); onDone() }
                    },
                    sub = sub,
                    enabled = !busy.busy && pk != t.assignee,
                    leading = {
                        if (going) Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) }
                        else Avatar(world.face(pk), size = 32.dp)
                    },
                    modifier = Modifier.testTag("todo-assign-" + pk.take(8)),
                )
            }
        }
        error?.let { Text(it, color = c.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * The top bar (CH-116, iOS and Android; Xavier 2026-12-22): ‹ · "To-do: <title>" over who · how far · where (dimmed while a change
 * of who is on its way, CH-115) and what is attached · ⋯ with every action (`TodoWho.menu`), Edit, then Delete for its author.
 */
@Composable
private fun TodoBar(groupId: String, t: Task, lines: List<TodoLine>, now: Long, onEdit: () -> Unit) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val who = t.assignee
    val working = t.isWorking(now)
    val doneHere = t.doneFor(world.me)
    val items = sh.belfry.app.ui.people.todoMenuItems(TodoWho.menu(who, world.me, working, doneHere, t.everybody), "todo-who-", give = { nav.go(Routes.todoGive(groupId, t.id)) }) { ch ->
        session.send(
            when (ch) {
                TodoWho.Choice.TO_ME -> Actions.assignTask(groupId, t.id, world.me, world.me)
                TodoWho.Choice.START -> Actions.taskAction(groupId, t.id, "working")
                TodoWho.Choice.STOP -> Actions.taskAction(groupId, t.id, "idle")
                TodoWho.Choice.MARK_DONE -> Actions.taskAction(groupId, t.id, "done")
                TodoWho.Choice.REOPEN -> Actions.taskAction(groupId, t.id, "undone")
                else -> Actions.giveTask(groupId, t, null, world.me) ?: return@todoMenuItems
            },
        )
    } + sh.belfry.app.ui.people.TodoMenuItem(TodoAssign.EDIT, BelfryIcons.Edit, "todo-edit", go = onEdit) + listOfNotNull(if (t.author != world.me) null else sh.belfry.app.ui.people.TodoMenuItem(
        TodoAssign.DELETE, BelfryIcons.Trash, "todo-delete", danger = true,
        work = { session.send(Actions.taskAction(groupId, t.id, "delete")); nav.back() },
    ))
    val g = world.group(groupId)
    val whoLine = if (t.everybody) sh.belfry.core.model.TodoEverybody.line(t.doneBy.keys, world.me, sh.belfry.core.model.TodoEverybody.total(g))
        else TodoWho.whoLine(who, world.me, working, t.done) { world.displayName(it) }
    sh.belfry.app.ui.people.TodoTopBar(
        t.title, TodoWho.barLine(whoLine, g?.let { if (it.isPod) it.name else "#" + it.name }),
        pending = sh.belfry.core.model.TodoColumn.of(t, world.me, pending = world::isPending).whoPending,
        attached = remember(t.media, lines) { sh.belfry.core.model.TodoFiles.counts(sh.belfry.core.model.todoAttachments(t.media, lines)) },
        items, onBack = { nav.back() },
        tag = "todo-bar", menuTag = "todo-overflow",
        onFailed = { android.widget.Toast.makeText(context, TodoAssign.FAILED, android.widget.Toast.LENGTH_SHORT).show() },
    )
}

