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
import sh.belfry.core.model.todoTimelineLines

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
    val t = world.tasks(groupId).firstOrNull { it.id == taskId }
    var picking by remember { mutableStateOf(false) }
    var dueSheet by remember { mutableStateOf(startDueSheet) }
    // a done to-do opens whole (CH-87: the Done card, what we need, its timeline)
    var level by rememberSaveable(taskId) { mutableStateOf(startLevel ?: if (t != null && t.done) TodoLevel.Full else if (t != null && world.todoNeedsMe(t)) TodoLevel.Mid else TodoLevel.Tiny) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("todo-screen")) {
        if (t == null) {
            TopBar("To-do", subtitle = world.group(groupId)?.name, navigation = { BackButton { nav.back() } })
            EmptyState("This to-do is gone", text = "It was deleted, or it hasn't arrived on this device yet.", icon = BelfryIcons.Check)
            return@Column
        }
        // CH-113 (todo-column/todo-who): who is on it is the top bar; a tap opens the choices
        TodoHeader(groupId, t, level, onLevel = { level = it }, onWho = { picking = true })
        // done: the Done card, nothing to reassign (CH-87); the rest of the to-do folds away
        if (t.done) DoneCard(t)
        if (level != TodoLevel.Tiny) TodoItself(groupId, t, level, onLevel = { level = it }, onDue = { dueSheet = true })
        Hairline()
        TodoConversation(groupId, t, Modifier.weight(1f))
        TodoComposer(groupId, t)
    }
    if (picking && t != null && !t.done) TodoWhoSheet(groupId, t, onDone = { picking = false })
    if (dueSheet && t != null) DueSheet(groupId, t, onDone = { dueSheet = false })
}

/**
 * The top bar (CH-113, todo-column/todo-who): ‹ · who is on it (face, name, "Working on it · Garden crew") · ⋯; under it the
 * tick and the title with its icon row. Tap the title or drag the header to show more or less; tap who to choose.
 */
@Composable
private fun TodoHeader(groupId: String, t: Task, level: TodoLevel, onLevel: (TodoLevel) -> Unit, onWho: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    var drag by remember { mutableStateOf(0f) }
    val dragState = rememberDraggableState { drag += it }
    val more = level != TodoLevel.Full
    Column(
        Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars)
            .draggable(dragState, Orientation.Vertical, onDragStarted = { drag = 0f }, onDragStopped = {
                if (drag > 40f) onLevel(if (level == TodoLevel.Tiny) TodoLevel.Mid else TodoLevel.Full)
                else if (drag < -40f) onLevel(if (level == TodoLevel.Full) TodoLevel.Mid else TodoLevel.Tiny)
            }),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 12.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton { nav.back() }
            WhoBar(groupId, t, Modifier.weight(1f), onWho)
            TodoOverflow(groupId, t)
        }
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
                Spacer(Modifier.height(3.dp))
                IconRow(todoRow(world, t, now), Modifier.testTag("todo-who"))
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

/** The header's icon row: ✓ Done <day> (when done) · 👤 who is on it, or Unassigned · 💬 · 📁 · 🖼 (each left out at 0). */
private fun todoRow(world: World, t: Task, now: Long): List<RowItem> {
    val out = ArrayList<RowItem>()
    if (t.done) {
        val day = t.doneAt?.let { TodoShape.dayLabel(it, world.ctx.zone, now) }
        out.add(RowItem("lead", BelfryIcons.Check, if (day != null) "Done $day" else "Done", if (day != null) "Done on $day" else "Done", strong = true))
    }
    val who = t.assignee
    out.add(
        if (who == null) RowItem("people", BelfryIcons.User, "Unassigned", "Nobody is on it")
        else RowItem("people", BelfryIcons.User, if (who == world.me) "You" else world.displayName(who), "Assigned to " + (if (who == world.me) "you" else world.displayName(who)), strong = !t.done),
    )
    val n = t.comments.size
    if (n > 0) out.add(RowItem("comments", BelfryIcons.Thread, "$n", if (n == 1) "1 comment" else "$n comments"))
    val (photos, files) = t.attachmentCounts()
    if (files > 0) out.add(RowItem("files", BelfryIcons.Upload, "$files", if (files == 1) "1 file" else "$files files"))
    if (photos > 0) out.add(RowItem("photos", BelfryIcons.Image, "$photos", if (photos == 1) "1 photo" else "$photos photos"))
    return out
}

/** The to-do itself, above its conversation: due date, description (mid: two lines + More), the message it came from, its rows. */
@Composable
private fun TodoItself(groupId: String, t: Task, level: TodoLevel, onLevel: (TodoLevel) -> Unit, onDue: () -> Unit) {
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
        if (!t.done && (due != null || (full && mineToEdit))) {
            val label = if (due != null) "Due " + TodoShape.dueLabel(due, world.ctx.zone, now) else "Add a due date"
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
        // CH-111: the to-do's own pictures and files (its 2100's imeta), as a message's
        if (t.media.isNotEmpty()) Column(body.testTag("todo-media")) {
            val chat = sh.belfry.app.ui.chat.rememberChatState("todo-media:" + t.id)
            sh.belfry.app.ui.chat.MediaList(t.media, chat)
            chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
        }
        if (!full) {
            Text(
                "More", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(start = 12.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = "Show the whole to-do") { onLevel(TodoLevel.Full) }
                    .padding(horizontal = 4.dp, vertical = 6.dp).testTag("todo-more"),
            )
            return@Column
        }
        if (t.done) TodoTimelineList(groupId, t)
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
    // done: the timeline above says what happened; the discussion is its comments (CH-87)
    val lines = remember(world, t.id, t.done, now / 3600) { world.todoLines(groupId, t.id, now).filter { !t.done || it.comment != null } }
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
        if (t.done) item(key = "discussion") {
            Text(TodoTimeline.DISCUSSION, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(top = 4.dp).testTag("todo-discussion"))
        }
        for ((i, r) in rows.withIndex()) {
            if (r is TodoLine) item(key = r.id + r.what) { if (r.comment != null) TodoComment(r) else TodoQuietLine(r) }
            else item(key = "day-$i") {
                Text(r.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
        }
        if (lines.size <= (if (t.done) 0 else 1)) item(key = "empty") {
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
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("todo-comment-row"), verticalAlignment = Alignment.Top) {
        Avatar(l.who, world.displayName(l.who), picture = world.profiles[l.who]?.picture, size = 32.dp)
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
private fun TodoComposer(groupId: String, t: Task) {
    val c = Belfry.colors
    val session = LocalSession.current
    val world = LocalWorld.current
    val composer = sh.belfry.app.ui.chat.rememberComposerState(t.id)
    var plusOpen by remember(t.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding().imePadding()) {
        Hairline()
        sh.belfry.app.ui.chat.Composer(
            composer,
            placeholder = "Comment",
            onSend = { text, files, picked, _ -> session.commentTask(groupId, t.id, text, files, picked, preview = composer.previewTags(world.ctx.domain, session.community.blossom)) },
            linkPreview = session.previewModeForGroup(groupId),
            modifier = Modifier.testTag("todo-comment"),
            onPlus = { plusOpen = true },
            groupId = groupId,
            draftKey = sh.belfry.core.model.ComposerDraft.todo(t.id),
            limit = sh.belfry.core.model.TextLimit.COMMENT,
        )
    }
    if (plusOpen) sh.belfry.app.ui.chat.FilesPlusSheet(composer, onClose = { plusOpen = false }) { text, file, picked ->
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
 * "Who is on it" (canvas todos/todo-screen-iphone, -assigned), right under the header at every level: their face
 * and name and since when / by whom, or "Nobody on it yet"; then the buttons (`TodoAssign.buttons`).
 */
/** Who is on it, in the top bar: their face (a dashed one for nobody), their name, how far and where. A tap opens the choices. */
@Composable
private fun WhoBar(groupId: String, t: Task, modifier: Modifier, onWho: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now by rememberNow()
    val who = t.assignee
    val group = world.group(groupId)
    val place = group?.let { if (it.isPod) it.name else "#" + it.name }
    val choices = TodoWho.choices(who, world.me, t.isWorking(now), t.done)
    Row(
        modifier.clip(RoundedCornerShape(8.dp))
            .clickable(enabled = choices.isNotEmpty(), role = Role.Button, onClickLabel = TodoWho.CHOOSE, onClick = onWho)
            .padding(horizontal = 4.dp, vertical = 4.dp).testTag(if (t.done) "todo-onit-done" else "todo-onit"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (who != null) Avatar(world.face(who), size = 34.dp)
        else Box(
            Modifier.size(34.dp).drawBehind {
                drawCircle(c.muted, radius = size.minDimension / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                ))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(BelfryIcons.User, null, tint = c.muted, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                TodoWho.title(who, world.me) { world.displayName(it) },
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("todo-onit-name"),
            )
            Text(
                TodoWho.sub(who, t.isWorking(now), t.done, place), fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("todo-onit-sub"),
            )
        }
        if (choices.isNotEmpty()) Icon(BelfryIcons.ChevronDown, null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * The choices of the top bar (todo-column/todo-who, -todo-who-mine): Assign to me · Give to someone…; on me: Start (or Stop)
 * working on it · Mark as done · Give to someone… · Put it back to Nobody. A tap locks the list until it is queued.
 */
@Composable
internal fun TodoWhoSheet(groupId: String, t: Task, onDone: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val now by rememberNow()
    val busy = rememberBusy()
    var error by remember { mutableStateOf<String?>(null) }
    val choices = TodoWho.choices(t.assignee, world.me, t.isWorking(now), t.done)
    BelfrySheet(onDismiss = { if (!busy.busy) onDone() }, title = TodoWho.title(t.assignee, world.me) { world.displayName(it) }, modifier = Modifier.testTag("todo-who-sheet")) {
        Column {
            ActionGroup {
                for (ch in choices) ActionRow(
                    ch.label,
                    onClick = {
                        error = null
                        if (ch == TodoWho.Choice.GIVE) { onDone(); nav.go(Routes.todoGive(groupId, t.id)) }
                        else busy.run({ error = TodoAssign.FAILED }) {
                            session.send(
                                when (ch) {
                                    TodoWho.Choice.TO_ME -> Actions.assignTask(groupId, t.id, world.me, world.me)
                                    TodoWho.Choice.START -> Actions.taskAction(groupId, t.id, "working")
                                    TodoWho.Choice.STOP -> Actions.taskAction(groupId, t.id, "idle")
                                    TodoWho.Choice.MARK_DONE -> Actions.taskAction(groupId, t.id, "done")
                                    else -> Actions.unassignTask(groupId, t.id, world.me, world.me)
                                },
                            )
                            onDone()
                        }
                    },
                    icon = when (ch) {
                        TodoWho.Choice.MARK_DONE -> BelfryIcons.Check
                        TodoWho.Choice.GIVE -> BelfryIcons.Users
                        else -> BelfryIcons.User
                    },
                    enabled = !busy.busy,
                    modifier = Modifier.testTag("todo-who-" + ch.tag),
                )
            }
            error?.let { Text(it, color = c.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}

/** ⋯ at the header's end: Reopen (when done), Unassign <who> (when someone is on it and it is open) and Delete the to-do (its author). */
@Composable
private fun TodoOverflow(groupId: String, t: Task) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // done: nobody to unassign, Reopen instead (CH-87)
    val who = t.assignee?.takeIf { !t.done }
    val canDelete = t.author == world.me
    if (who == null && !canDelete && !t.done) return
    var open by remember { mutableStateOf(false) }
    val busy = rememberBusy()
    val failed: (Throwable) -> Unit = { android.widget.Toast.makeText(context, TodoAssign.FAILED, android.widget.Toast.LENGTH_SHORT).show() }
    Box {
        IconButton(onClick = { open = true }, enabled = !busy.busy, modifier = Modifier.testTag("todo-overflow")) {
            if (busy.busy) Spinner(size = 18.dp) else Icon(BelfryIcons.More, contentDescription = TodoAssign.MORE, tint = c.text)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.bg) {
            if (t.done) DropdownMenuItem(
                text = { Text(TodoTimeline.REOPEN) },
                onClick = { open = false; busy.run(failed) { session.send(Actions.taskAction(groupId, t.id, "undone")) } },
                leadingIcon = { Icon(BelfryIcons.Retry, null) },
                modifier = Modifier.testTag("todo-reopen"),
            )
            if (who != null) DropdownMenuItem(
                text = { Text(TodoAssign.unassign(who == world.me, world.displayName(who))) },
                onClick = { open = false; busy.run(failed) { session.send(Actions.unassignTask(groupId, t.id, who, world.me)) } },
                leadingIcon = { Icon(BelfryIcons.Close, null) },
                modifier = Modifier.testTag("todo-unassign"),
            )
            if (canDelete) DropdownMenuItem(
                text = { Text(TodoAssign.DELETE, color = c.danger) },
                onClick = { open = false; busy.run(failed) { session.send(Actions.taskAction(groupId, t.id, "delete")); nav.back() } },
                leadingIcon = { Icon(BelfryIcons.Trash, null, tint = c.danger) },
                modifier = Modifier.testTag("todo-delete"),
            )
        }
    }
}

/**
 * Where "Who is on it" stands once the to-do is done (CH-87; canvas todos/done-android): "Done", the
 * face and name of who did it, "Did it on Friday, Nov 27". No assign buttons: the tick or ⋯ Reopen
 * opens it again. The mark is a check in a frame, not a colour alone (e-ink).
 */
@Composable
private fun DoneCard(t: Task) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now by rememberNow()
    val by = world.todoDoneBy(t)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp))
            .border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(12.dp).testTag("todo-done-card"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).clip(CircleShape).background(DONE_GREEN), contentAlignment = Alignment.Center) {
                Icon(BelfryIcons.Check, null, tint = Color.White, modifier = Modifier.size(12.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(TodoTimeline.DONE, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        }
        if (by != null) {
            val (who, at) = by
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(world.face(who), size = 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (who == world.me) TodoTimeline.YOU else world.displayName(who),
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("todo-done-by"),
                    )
                    Text(TodoTimeline.didIt(at, world.ctx.zone, now), fontSize = 13.sp, color = c.muted, modifier = Modifier.testTag("todo-done-day"))
                }
            }
        }
    }
}

/** The timeline of a done to-do, newest first (core `todoTimelineLines`): the words, then the day and time. */
@Composable
private fun TodoTimelineList(groupId: String, t: Task) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now by rememberNow()
    val lines = remember(world, t.id, now / 3600) { world.todoTimelineLines(groupId, t.id, now) }
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp).testTag("todo-timeline")) {
        Text(TodoTimeline.TITLE, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(bottom = 4.dp))
        for (l in lines) {
            val icon = when (l.what) {
                sh.belfry.core.model.TodoTimelineStep.What.DONE -> BelfryIcons.Check
                sh.belfry.core.model.TodoTimelineStep.What.REOPENED -> BelfryIcons.Retry
                sh.belfry.core.model.TodoTimelineStep.What.EDITED -> BelfryIcons.Edit
                sh.belfry.core.model.TodoTimelineStep.What.MADE -> BelfryIcons.Plus
                else -> BelfryIcons.User
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}.testTag("todo-step-" + l.what.name.lowercase()),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(icon, null, tint = c.muted, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.words, fontSize = 14.sp, lineHeight = 19.sp, color = c.text)
                    Text(l.time, fontSize = 12.sp, color = c.muted)
                }
            }
        }
    }
}
