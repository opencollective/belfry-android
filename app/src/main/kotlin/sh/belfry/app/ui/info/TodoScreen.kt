package sh.belfry.app.ui.info

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import sh.belfry.app.ui.kit.IconRow
import sh.belfry.app.ui.kit.RowItem
import sh.belfry.core.model.TodoLine
import sh.belfry.core.model.TodoShape
import sh.belfry.core.model.World
import sh.belfry.core.model.attachmentCounts
import sh.belfry.core.model.setTaskDue
import sh.belfry.core.model.taskEvent
import sh.belfry.core.model.todoDescription
import sh.belfry.core.model.todoLines
import sh.belfry.core.model.todoNeedsMe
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

/** How much of the to-do shows above its conversation (one shape: tiny, mid, full). */
enum class TodoLevel { Tiny, Mid, Full }

/**
 * One to-do in one shape (canvas one-shape/todo-*): the header (the tick + the title, then the
 * icon row: who is on it, comments, files, photos), the to-do itself above the conversation
 * (mid: its due date and two lines of its description; full: everything, with its rows), then the
 * conversation (comments and quiet lines) and a comment field. It opens mid while it needs me
 * (open and on me or on nobody), tiny after. Tap the title or drag the header to change levels.
 */
@Composable
fun TodoScreen(groupId: String, taskId: String, startLevel: TodoLevel? = null, startDueSheet: Boolean = false) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val t = world.tasks(groupId).firstOrNull { it.id == taskId }?.forMe(world.me)
    var dueSheet by remember { mutableStateOf(startDueSheet) }
    // the + sheet of the comment box; "Add a picture or a file" on the to-do opens it too (CH-111)
    var plusOpen by remember(taskId) { mutableStateOf(false) }
    // a done to-do opens whole (CH-87: the Done card, what we need, its timeline)
    var level by rememberSaveable(taskId) { mutableStateOf(startLevel ?: if (t != null && t.done) TodoLevel.Full else if (t != null && world.todoNeedsMe(t)) TodoLevel.Mid else TodoLevel.Tiny) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("todo-screen")) {
        if (t == null) {
            TopBar("To-do", subtitle = world.group(groupId)?.name, navigation = { BackButton { nav.back() } })
            EmptyState("This to-do is gone", text = "It was deleted, or it hasn't arrived on this device yet.", icon = BelfryIcons.Check)
            return@Column
        }
        // CH-116: "To-do: <title>" and who · how far, every action in ⋯
        TodoHeader(groupId, t, level, onLevel = { level = it }, onDue = { dueSheet = true })
        // done: the feed says who marked it done and when (CH-113 drops the Done card of CH-87)
        if (level != TodoLevel.Tiny) TodoItself(groupId, t, level, onLevel = { level = it }, onDue = { dueSheet = true }, onAdd = { plusOpen = true })
        Hairline()
        TodoConversation(groupId, t, Modifier.weight(1f))
        TodoComposer(groupId, t, plusOpen, onPlus = { plusOpen = it })
    }
    if (dueSheet && t != null) DueSheet(groupId, t, onDone = { dueSheet = false })
}

/**
 * The top bar (CH-113, todo-column/todo-who): ‹ · who is on it (face, name, "Working on it · Garden crew") · ⋯; under it the
 * tick and the title with its icon row. Tap the title or drag the header to show more or less; tap who to choose.
 */
@Composable
private fun TodoHeader(groupId: String, t: Task, level: TodoLevel, onLevel: (TodoLevel) -> Unit, onDue: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    var drag by remember { mutableStateOf(0f) }
    val dragState = rememberDraggableState { drag += it }
    val more = level != TodoLevel.Full
    Column(
        Modifier.fillMaxWidth().background(c.bg)
            .draggable(dragState, Orientation.Vertical, onDragStarted = { drag = 0f }, onDragStopped = {
                if (drag > 40f) onLevel(if (level == TodoLevel.Tiny) TodoLevel.Mid else TodoLevel.Full)
                else if (drag < -40f) onLevel(if (level == TodoLevel.Full) TodoLevel.Mid else TodoLevel.Tiny)
            }),
    ) {
        TodoBar(groupId, t)
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TodoTick(groupId, t)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = if (more) "Show the to-do" else "Show less") {
                        onLevel(if (more) TodoLevel.Full else TodoLevel.Tiny)
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("todo-header"),
            ) {
                Text(
                    t.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    modifier = Modifier.testTag("todo-title"),
                )
                Spacer(Modifier.height(6.dp))
                TodoWhoUnder(groupId, t, now, onDue)
                val row = todoRow(world, t, now)
                if (row.isNotEmpty()) { Spacer(Modifier.height(3.dp)); IconRow(row, Modifier.testTag("todo-who")) }
            }
        }
        // the pull handle: decorative for the eye, a real control for touch and screen readers
        Box(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (more) "Show more" else "Show less") {
                onLevel(when (level) { TodoLevel.Tiny -> TodoLevel.Mid; TodoLevel.Mid -> TodoLevel.Full; TodoLevel.Full -> TodoLevel.Tiny })
            }.padding(top = 2.dp, bottom = 6.dp).testTag("todo-handle"),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.line)) }
    }
}

/** Who is on it, under the whole title (board todo-column/phone-todo), then where: "in #garden". */
@Composable
private fun TodoWhoUnder(groupId: String, t: Task, now: Long, onDue: () -> Unit) {
    val world = LocalWorld.current
    val g = world.group(groupId)
    val place = g?.let { if (it.isPod) it.name else "#" + it.name }
    // "Due <day> · in <place>" (board phone-todo, the lead 2026-12-21); done: no due date (CH-87)
    val due = t.due?.takeIf { !t.done }?.let { TodoShape.dueLabel(it, world.ctx.zone, now) }
    val pending = sh.belfry.core.model.TodoColumn.of(t, world.me, pending = world::isPending).whoPending
    val words = if (t.everybody) sh.belfry.core.model.TodoEverybody.line(t.doneBy.keys, world.me, sh.belfry.core.model.TodoEverybody.total(g))
        else TodoWho.whoLine(t.assignee, world.me, t.isWorking(now), t.done) { world.displayName(it) }
    sh.belfry.app.ui.people.TodoWhoLine(
        t.assignee, words, pending, "todo-bar", TodoWho.dueAndPlace(due, place), everybody = t.everybody,
        onUnder = if (due != null && t.author == world.me) onDue else null, underTag = if (due != null) "todo-due" else "todo-bar-place",
    )
}

/** The title's icon row: ✓ Done <day> (when done) · 💬 · 📁 · 🖼 (each left out at 0); who is on it is the top bar. */
private fun todoRow(world: World, t: Task, now: Long): List<RowItem> {
    val out = ArrayList<RowItem>()
    if (t.done) {
        val day = t.doneAt?.let { TodoShape.dayLabel(it, world.ctx.zone, now) }
        out.add(RowItem("lead", BelfryIcons.Check, if (day != null) "Done $day" else "Done", if (day != null) "Done on $day" else "Done", strong = true))
    }
    // who is on it: the top bar says it (CH-113), not this row
    val n = t.comments.size
    if (n > 0) out.add(RowItem("comments", BelfryIcons.Thread, "$n", if (n == 1) "1 comment" else "$n comments"))
    val (photos, files) = t.attachmentCounts()
    if (files > 0) out.add(RowItem("files", BelfryIcons.Upload, "$files", if (files == 1) "1 file" else "$files files"))
    if (photos > 0) out.add(RowItem("photos", BelfryIcons.Image, "$photos", if (photos == 1) "1 photo" else "$photos photos"))
    return out
}

/** The to-do itself, above its conversation: due date, description (mid: two lines + More), the message it came from, its rows. */
@Composable
private fun TodoItself(groupId: String, t: Task, level: TodoLevel, onLevel: (TodoLevel) -> Unit, onDue: () -> Unit, onAdd: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    val full = level == TodoLevel.Full
    val mineToEdit = t.author == world.me
    val description = remember(world, t.id) { world.todoDescription(groupId, t) }
    val body = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(max = if (full) 520.dp else 220.dp).verticalScroll(rememberScrollState())
            .padding(bottom = 10.dp).testTag(if (full) "todo-full" else "todo-mid"),
    ) {
        if (full && !(t.done && description == null)) Text(if (t.done) TodoTimeline.WHAT_WE_NEED else "The to-do", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = body.padding(bottom = 6.dp))
        val due = t.due
        // done: the due date is no longer shown (CH-87)
        // a due date is on the line under who is on it (board phone-todo); here only "Add a due date" for its author
        if (!t.done && due == null && full && mineToEdit) {
            val label = "Add a due date"
            Row(
                body.then(if (mineToEdit) Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClickLabel = if (due != null) "Change the due date" else "Set a due date", onClick = onDue) else Modifier)
                    .padding(vertical = 4.dp).testTag("todo-due"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(BelfryIcons.Calendar, null, tint = c.muted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, fontSize = 14.sp, color = c.muted)
            }
        }
        if (description != null) {
            // the to-do's text as Markdown (the messages' renderer); mid: about its first two lines
            MarkdownText(
                description,
                modifier = body.padding(top = 4.dp).then(if (full) Modifier else Modifier.heightIn(max = 46.dp).clipToBounds()).testTag("todo-description"),
                fontSize = 15.sp, maxLines = if (full) Int.MAX_VALUE else 2,
            )
        }
        // CH-111: the to-do's own pictures and files (its 2100's imeta), as a message's; "Add" first (a comment with files)
        // its pictures, "Add" at the end of their row (canvas 2026-12-17), then its other files
        if (t.media.isNotEmpty()) Column(body.testTag("todo-media")) {
            val chat = sh.belfry.app.ui.chat.rememberChatState("todo-media:" + t.id)
            sh.belfry.app.ui.people.MediaWithAdd(t.media, chat, tag = "todo-add-files", onAdd = onAdd)
            chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
        } else if (full) Box(body) { sh.belfry.app.ui.people.AddToTodoRow(false, tag = "todo-add-files", onAdd = onAdd) }
        if (!full) {
            Text(
                "More", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(start = 12.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = "Show the whole to-do") { onLevel(TodoLevel.Full) }
                    .padding(horizontal = 4.dp, vertical = 6.dp).testTag("todo-more"),
            )
            return@Column
        }
        val source = t.source
        if (source != null) {
            val from = world.todoSourceAuthor(groupId, t)
            Text(
                (if (from != null) "From ${if (from == world.me) "your" else world.displayName(from) + "'s"} message" else "From a message") + " ›",
                fontSize = 13.sp, color = c.muted,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp).clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = "Open the message it came from") { nav.go(Routes.thread(groupId, source)) }
                    .padding(horizontal = 4.dp, vertical = 6.dp).testTag("todo-source"),
            )
        }
        // who is on it is the panel above; Unassign and Delete are in ⋯
        if (mineToEdit && !t.done) {
            Spacer(Modifier.height(10.dp))
            ActionGroup(body) {
                ActionRow(if (t.due == null) "Set a due date" else "Change the due date", onClick = onDue, icon = BelfryIcons.Calendar, chevron = true, modifier = Modifier.testTag("todo-due-row"))
            }
        }
    }
}

/** The conversation about the to-do: its comments, with its activity woven in as quiet lines, by day. */
@Composable
private fun TodoConversation(groupId: String, t: Task, modifier: Modifier) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now by rememberNow()
    // CH-113 (Xavier 2026-12-20): one feed, done or not: what happened and the comments, by time
    val lines = remember(world, t.id, t.done, now / 3600) { world.todoLines(groupId, t.id, now) }
    // the rows: a day label before each new day, then the lines (a day label is a String, a line a TodoLine)
    val rows: List<Any> = remember(lines) {
        val out = ArrayList<Any>()
        var lastDay: java.time.LocalDate? = null
        for (l in lines) {
            val d = world.dayOf(l.at)
            if (d != lastDay) { lastDay = d; out.add(ChatFormat.day(world, l.at, now)) }
            out.add(l)
        }
        out
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (rows.size - 1).coerceAtLeast(0))
    LaunchedEffect(rows.size) { if (rows.isNotEmpty()) state.scrollToItem(rows.size - 1) }
    LazyColumn(modifier.fillMaxWidth().testTag("todo-feed"), state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        for ((i, r) in rows.withIndex()) {
            if (r is TodoLine) item(key = r.id + r.what) { if (r.comment != null) TodoComment(r) else TodoQuietLine(r) }
            else item(key = "day-$i") {
                Text(r.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
        }
        if (lines.size <= 1) item(key = "empty") {
            Text("No comments yet. Say something about it below.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
}

@Composable
private fun TodoQuietLine(l: TodoLine) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val icon = when (l.what) {
        "due" -> BelfryIcons.Calendar
        "done" -> BelfryIcons.Check
        "undone" -> BelfryIcons.Retry
        "created" -> BelfryIcons.Plus
        "claim", "assign", "unassign", "unclaim" -> BelfryIcons.User
        else -> BelfryIcons.Check
    }
    val name = world.displayName(l.who)
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).testTag("todo-line-" + l.what), verticalAlignment = Alignment.CenterVertically) {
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
 * The due date (its author only): a real date and time (Material's pickers), saved as the author's
 * kind 1010 edit of the to-do with every other tag kept; "Remove the due date" sends one without.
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
        BusyButton(
            "Save", {
                val e = ev ?: return@BusyButton
                session.send(Actions.setTaskDue(e, t.title, chosen)); onDone()
            },
            modifier = Modifier.fillMaxWidth().testTag("due-save"), enabled = ev != null && chosen != t.due, busy = busy,
            onError = { error = "That did not work. Try again." },
        )
        if (t.due != null) {
            Spacer(Modifier.height(12.dp))
            ActionGroup {
                BusyRow(
                    "Remove the due date", { val e = ev ?: return@BusyRow; session.send(Actions.setTaskDue(e, t.title, null)); onDone() },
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
 * The top bar (CH-116, iOS and Android): ‹ · "To-do: <title>" over who · how far · where (dimmed while a change of who is on its
 * way, CH-115) · ⋯ with every action (`TodoWho.menu`), then Delete for its author.
 */
@Composable
private fun TodoBar(groupId: String, t: Task) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val now by rememberNow()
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
    } + listOfNotNull(if (t.author != world.me) null else sh.belfry.app.ui.people.TodoMenuItem(
        TodoAssign.DELETE, BelfryIcons.Trash, "todo-delete", danger = true,
        work = { session.send(Actions.taskAction(groupId, t.id, "delete")); nav.back() },
    ))
    sh.belfry.app.ui.people.TodoTopBar(
        t.title, items, onBack = { nav.back() },
        tag = "todo-bar", menuTag = "todo-overflow",
        onFailed = { android.widget.Toast.makeText(context, TodoAssign.FAILED, android.widget.Toast.LENGTH_SHORT).show() },
    )
}

