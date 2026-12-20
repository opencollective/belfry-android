package sh.belfry.app.ui.people

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import androidx.compose.foundation.verticalScroll
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.RowItem
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.ConvComment
import sh.belfry.core.model.ConvTodo
import sh.belfry.core.model.ConvTodoRing
import sh.belfry.core.model.ConvTodoText
import sh.belfry.core.model.World
import sh.belfry.core.model.isAgent
import sh.belfry.core.typing.Typing

/*
 * To-dos in any private conversation (CH-103; Messages canvas messages/dm-todos-*, note n-dm-todos; encrypted.md §30b).
 * Android's way of the boards: the header's line is the one-shape header's row; pulling it (or a tap on it) opens the
 * to-do list as a sheet; the composer's ＋ sheet starts a new one; a row opens that to-do's sheet. Every word is core's
 * ConvTodoText. Not built: due dates (the boards draw only "Due · None"), folding runs of lines, the laptop column.
 */

private val DONE = Color(0xFF2E9E5B)

/** Every other person is an agent (the boards' agent conversation). */
fun World.agentsOnly(people: List<String>): Boolean = people.filter { it != me }.let { o -> o.isNotEmpty() && o.all { isAgent(it) } }

internal fun World.shortName(k: String): String = Typing.firstName(displayName(k))

/** A to-do or comment still in the outbox, its files uploading (UI-72). */
private const val PENDING = "Sending…"

/** The ring (boards): on it = orange arc, up next = dashed grey, open = grey, done = green with a check (never colour alone). */
@Composable
fun ConvTodoRingView(ring: ConvTodoRing, size: Dp = 22.dp) {
    val c = Belfry.colors
    if (ring == ConvTodoRing.DONE) {
        Box(Modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).background(DONE), contentAlignment = Alignment.Center) {
            Icon(BelfryIcons.Check, null, tint = Color.White, modifier = Modifier.size(size * 0.65f))
        }
        return
    }
    val grey = c.muted
    val orange = c.orange
    Canvas(Modifier.size(size)) {
        val w = 2.dp.toPx()
        val inset = w / 2
        val box = Size(this.size.width - w, this.size.height - w)
        when (ring) {
            ConvTodoRing.ON_IT -> {
                drawArc(orange.copy(alpha = 0.25f), 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
                drawArc(orange, -90f, 270f, false, Offset(inset, inset), box, style = Stroke(w * 1.4f))
            }
            ConvTodoRing.UP_NEXT -> drawArc(grey, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
            else -> drawArc(grey, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
        }
    }
}

/**
 * The header's item (Messages canvas, Xavier 2026-12-16): the to-do icon and the open count, blue when one is on me; an
 * agent's: its ring filling with done today of today's and "2/5" (CH-105), orange while it is on one.
 */
@Composable
fun convTodoHeaderItems(shown: List<ConvTodo>, agent: Boolean): List<RowItem> {
    val world = LocalWorld.current
    val c = Belfry.colors
    val h = ConvTodoText.header(shown, world.me, agent) ?: return emptyList()
    return listOf(
        RowItem(
            "conv-todos", sh.belfry.app.ui.kit.MoreIcons.Todo, h.text, h.spoken, lead = h.onMe,
            tint = if (h.agent) (if (h.working) c.orange else c.muted) else null, progress = h.progress,
        ),
    )
}

/** A group conversation's faces before its name (dm-todos-group): each with a small blue badge of their open to-dos, none for 0. */
@Composable
fun ConvTodoFaces(people: List<String>, shown: List<ConvTodo>) {
    val world = LocalWorld.current
    val c = Belfry.colors
    val others = people.filter { it != world.me }.take(3)
    Row(Modifier.testTag("conv-todo-faces"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (k in others) {
            val n = ConvTodoText.openOn(shown, k)
            Box(Modifier.size(34.dp).semantics { contentDescription = world.displayName(k) + if (n > 0) ", $n open to-do" + (if (n == 1) "" else "s") else "" }) {
                Avatar(k, world.displayName(k), size = 30.dp)
                if (n > 0) Box(
                    Modifier.align(Alignment.BottomEnd).size(16.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.bg).padding(1.5.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape).background(c.accent).testTag("conv-todo-badge-" + k.take(8)),
                    contentAlignment = Alignment.Center,
                ) { Text("$n", fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold, color = c.onAccent) }
            }
        }
    }
}

/** One to-do in the list: ring, title, who · state, ›. */
@Composable
private fun ConvTodoRow(t: ConvTodo, agent: Boolean, face: Boolean = false, lineText: String? = null, onOpen: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val line = ConvTodoText.lineWithDue(t, lineText ?: ConvTodoText.line(t, world.me, agent, { world.shortName(it) }) { ChatFormat.time(world, it) }, world.ctx.zone, session.now())
    val accent = ConvTodoText.accent(t, world.me, agent)
    val ring = ConvTodoText.ring(t)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).background(if (ring == ConvTodoRing.ON_IT && agent) c.accent.copy(alpha = 0.08f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("conv-todo-row-" + t.id),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConvTodoRingView(ring)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (t.done) c.muted else c.text, textDecoration = if (t.done) TextDecoration.LineThrough else null,
            )
            Text(buildAnnotatedString {
                val i = if (accent != null) line.indexOf(accent) else -1
                if (i < 0) append(line) else {
                    append(line.substring(0, i))
                    withStyle(SpanStyle(color = c.orange, fontWeight = FontWeight.SemiBold)) { append(accent!!) }
                    append(line.substring(i + accent!!.length))
                }
            }, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // UI-72: still in the outbox (its files uploading): the clock, as a message waiting to go
            if (t.pending) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("conv-todo-pending-" + t.id)) {
                Icon(BelfryIcons.Clock, null, tint = c.muted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(PENDING, fontSize = 13.sp, color = c.muted)
            }
        }
        // CH-111: the first picture on the to-do itself (the web's row); other files say nothing here
        val pic = t.media.firstOrNull { it.mime.startsWith("image/") }
        if (pic != null) {
            Spacer(Modifier.width(8.dp))
            sh.belfry.app.ui.chat.MediaThumb(pic, 36.dp, Modifier.testTag("conv-todo-thumb-" + t.id))
        } else t.media.firstOrNull()?.let { f ->
            // a file, no picture: a tile with its kind (todo-column/phone-all: "PDF")
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(c.surface2).testTag("conv-todo-file-" + t.id),
                contentAlignment = Alignment.Center,
            ) { Text(sh.belfry.core.model.TodoFiles.tile(f), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.muted, maxLines = 1) }
        }
        if (face) {
            Spacer(Modifier.width(8.dp))
            val who = t.assignee
            if (who != null) Avatar(who, world.displayName(who), size = 24.dp)
            else if (!t.done) DashedFace(24.dp) // a done one nobody held: no face (To-dos column canvas)
            else Spacer(Modifier.size(24.dp))
        } else Icon(BelfryIcons.Chevron, null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

/** Nobody's face: an empty dashed circle (To-dos column canvas). */
@Composable
private fun DashedFace(size: Dp) {
    val grey = Belfry.colors.muted
    Canvas(Modifier.size(size)) {
        val w = 1.5.dp.toPx()
        drawArc(grey, 0f, 360f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
    }
}

/**
 * The To-dos column (To-dos column canvas, the one component; CH-105), pulled down in place under the conversation's header
 * (boards messages/dm-todos-pulled, todo-column/phone-group; drawn inside [sh.belfry.app.ui.kit.OnePulled]): "To-dos", whose, and
 * done today of today's with its ring; the faces (me first, the others with to-dos, Nobody dashed and last), each with its
 * ring and done/all, a tap showing only theirs; for an agent its face and "2 of 5 done today" instead; then Working on
 * now · Up next · Open · Done today. No "Add a to-do…" row and no ＋ (Xavier 2026-12-17): a new to-do is sent from the
 * message composer at the foot of the screen; pulled down in a conversation, the conversation's own composer makes one.
 *
 * The same column serves a channel (todo-column/many: SUB = "#garden · 8 people with to-dos") and one person
 * (todo-column/one-person, -agent: ONE = their key: their face and ring on top with "1 of 3 done today · only what you can
 * see", no faces row, each row's LINE says where it lives).
 */
@Composable
fun ConvTodosColumn(
    shown: List<ConvTodo>, people: List<String>, agent: Boolean, onOpen: (ConvTodo) -> Unit,
    modifier: Modifier = Modifier, sub: String? = null, one: String? = null, line: ((ConvTodo) -> String)? = null,
    emptySub: String = ConvTodoText.EMPTY_SUB,
    /** Who is filtered (a face tapped), held by the screen when its composer needs it (todo-column/add-person). */
    onlyState: androidx.compose.runtime.MutableState<String?>? = null,
    /** False on a pushed screen whose top bar already says "To-dos". */
    title: Boolean = true,
    /** CH-112: what a row's swipe to the right offers (null: no swipe; a done row never swipes). */
    swipe: ((ConvTodo) -> TodoRowSwipe?)? = null,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val ownOnly = remember { mutableStateOf<String?>(ConvTodoText.FIRST_PICK) }
    var only by (onlyState ?: ownOnly)
    val list = ConvTodoText.only(shown, only)
    val total = ConvTodoText.progress(shown)
    val green = DONE
    Column(modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 12.dp).testTag("conv-todos-sheet")) {
        // pulled down: "To-dos" and the summary under it, no ring total (Xavier 2026-12-17); a pushed screen's top bar says both
        if (title) Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 8.dp).semantics(mergeDescendants = true) { }.testTag("conv-todos-head")) {
            Text(ConvTodoText.TITLE, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.semantics { heading() })
            Text(ConvTodoText.summary(shown), fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("conv-todos-summary"))
        }
        if (agent || one != null) {
            val bot = one ?: people.firstOrNull { it != world.me }
            if (bot != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("conv-todos-one"), verticalAlignment = Alignment.CenterVertically) {
                FaceRing(bot, total.fraction, if (agent) c.orange else green, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(world.displayName(bot), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(if (one != null) sh.belfry.core.model.TodoColumn.oneLine(total) else ConvTodoText.doneToday(total), fontSize = 13.sp, color = c.muted)
                }
            }
        } else if (shown.isNotEmpty()) {
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth().testTag("conv-todos-faces"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val faces = ConvTodoText.faces(shown, people, world.me)
                items(faces.size) { i ->
                    val f = faces[i]
                    val who = f.who
                    val key = who ?: ConvTodoText.NOBODY_KEY
                    val picked = only == key
                    val faded = only != null && !picked
                    val label = if (who == null) "Nobody" else if (who == world.me) "You" else world.shortName(who)
                    Column(
                        Modifier.width(64.dp).clip(RoundedCornerShape(12.dp))
                            .clickable(role = androidx.compose.ui.semantics.Role.Tab, onClickLabel = if (picked) ConvTodoText.SHOW_ALL else "Show only these") { only = ConvTodoText.tap(only, key) }
                            .then(if (faded) Modifier.alpha(0.45f) else Modifier)
                            .padding(vertical = 6.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = label + ", " + (if (f.who == null) "${f.open} open" else "${f.progress.done} of ${f.progress.all} done today")
                                selected = picked
                            }.testTag("conv-todos-face-" + (f.who?.take(8) ?: "nobody")),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (who == null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { DashedFace(38.dp) }
                        else FaceRing(who, f.progress.fraction, green, 44.dp)
                        Spacer(Modifier.size(4.dp))
                        Text(label, fontSize = 12.sp, fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ConvTodoText.faceCount(f), fontSize = 12.sp, color = c.muted)
                    }
                }
            }
        }
        // CH-110: no "Showing … · Show all" bar; the picked face says it, tapping it again shows everything
        if (shown.isNotEmpty() && list.isEmpty() && only == ConvTodoText.NOBODY_KEY) Text(
            ConvTodoText.NOBODY_EMPTY, fontSize = 13.sp, color = c.muted,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).testTag("conv-todos-nobody-empty"),
        )
        if (shown.isEmpty()) Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(ConvTodoText.EMPTY, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(emptySub, fontSize = 13.sp, color = c.muted)
        }
        // one grouped card per section, its title inside (board todo-column/phone-group)
        for ((sec, rows) in ConvTodoText.sections(list)) {
            Column(Modifier.padding(horizontal = 12.dp).padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)) {
                Text(
                    ConvTodoText.sectionTitle(sec, rows.size).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp).semantics { heading() }
                        .testTag(if (sec == ConvTodoText.Section.DONE) "conv-todos-done-today" else "conv-todos-sec-" + sec.name.lowercase()),
                )
                for (t in rows) TodoSwipeRow(if (t.done || t.pending) null else swipe?.invoke(t), t.id) {
                    ConvTodoRow(t, agent, face = !agent && one == null && only == null, lineText = line?.invoke(t)) { onOpen(t) }
                }
            }
        }
        Spacer(Modifier.size(16.dp))
    }
}

/** A face with a ring around it filling with done today of today's (CH-105). */
@Composable
private fun FaceRing(who: String, fraction: Float, color: Color, size: Dp) {
    val world = LocalWorld.current
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        sh.belfry.app.ui.kit.ProgressRing(fraction, color, size, stroke = 3.dp)
        Avatar(who, world.displayName(who), size = size - 10.dp)
    }
}

/**
 * New to-do (boards dm-todos-add, -group-add): the title, then Who's on it as segments (Me, each person, Nobody) while
 * they fit in four, else a row that opens the Assign to list. Add locks and says "Adding…".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConvTodoSheet(conv: String, people: List<String>, initialWho: String? = null, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var title by remember(conv) { mutableStateOf("") }
    var who by remember(conv, initialWho) { mutableStateOf(initialWho) }
    var error by remember(conv) { mutableStateOf<String?>(null) }
    var picking by remember(conv) { mutableStateOf(false) }
    val files = remember(conv) { PickedFiles() }
    val others = people.filter { it != world.me }
    val choices: List<String?> = listOf(world.me) + others + null
    val busy = rememberBusy()
    BelfrySheet(onDismiss = { if (!busy.busy) onClose() }, title = ConvTodoText.NEW, modifier = Modifier.testTag("conv-todo-new")) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            // todos/new-todo-limit: never cut; the count from 250, past 300 Add is off and the line says by how much
            Row(verticalAlignment = Alignment.CenterVertically) {
                sh.belfry.app.ui.kit.TodoTextField(title, { title = it; error = null }, Modifier.weight(1f).testTag("conv-todo-title"), placeholder = ConvTodoText.TITLE_HINT, maxLines = 4)
                // CH-111: pictures and files on the to-do itself
                AddFilesButton(files, enabled = !busy.busy, tag = "conv-todo-files-add")
            }
            PickedFilesList(files, enabled = !busy.busy)
            error?.let { Text(it, color = c.danger, fontSize = 13.sp) }
            Spacer(Modifier.size(16.dp))
            Text(ConvTodoText.WHO.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted)
            Spacer(Modifier.size(8.dp))
            if (choices.size <= ConvTodoText.MAX_SEGMENTS) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("conv-todo-who")) {
                    choices.forEachIndexed { i, k ->
                        SegmentedButton(
                            selected = who == k, onClick = { who = k }, enabled = !busy.busy,
                            shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                            modifier = Modifier.testTag("conv-todo-who-" + (k?.take(8) ?: "nobody")),
                        ) { Text(if (k == null) ConvTodoText.NOBODY else if (k == world.me) ConvTodoText.ME else world.shortName(k), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            } else ActionGroup {
                ActionRow(ConvTodoText.WHO, onClick = { picking = true }, value = who?.let { if (it == world.me) ConvTodoText.ME else world.shortName(it) } ?: ConvTodoText.NOBODY, chevron = true, enabled = !busy.busy, modifier = Modifier.testTag("conv-todo-who"))
            }
            Spacer(Modifier.size(20.dp))
            BusyButton(
                if (busy.busy) ConvTodoText.ADDING else "Add",
                onClick = {
                    if (title.isBlank() && files.files.isEmpty()) { error = "Give it a title."; return@BusyButton }
                    try {
                        session.addConvTodo(conv, title, who, files = files.files.toList())
                        files.clear()
                        onClose()
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        error = e.message ?: "The to-do could not be saved. Try again."
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("conv-todo-add"), busy = busy, enabled = sh.belfry.core.model.TodoLimit.fits(title) || title.isBlank(),
            )
            Spacer(Modifier.size(16.dp))
        }
    }
    if (picking) PickWho(people, who, onPick = { who = it; picking = false }, onClose = { picking = false })
}

/** The Assign to list for the New to-do sheet (no sending: it only chooses). */
@Composable
private fun PickWho(people: List<String>, current: String?, onPick: (String?) -> Unit, onClose: () -> Unit) {
    val world = LocalWorld.current
    BelfrySheet(onDismiss = onClose, title = ConvTodoText.ASSIGN) {
        ActionGroup {
            for (k in listOf(world.me) + people.filter { it != world.me }) {
                ActionRow(
                    if (k == world.me) ConvTodoText.ME else world.displayName(k), onClick = { onPick(k) },
                    sub = if (k == world.me) world.displayName(k) else null,
                    leading = { Avatar(k, world.displayName(k), size = 32.dp) },
                    trailing = if (current == k) ({ Icon(BelfryIcons.Check, null, tint = Belfry.colors.accent) }) else null,
                )
            }
            ActionRow(ConvTodoText.NOBODY, onClick = { onPick(null) }, sub = ConvTodoText.NOBODY_SUB, trailing = if (current == null) ({ Icon(BelfryIcons.Check, null, tint = Belfry.colors.accent) }) else null)
        }
    }
}

/**
 * One to-do of a conversation as a screen (todos/todo-screen; Xavier's rule: list rows open screens): its ring, title and
 * line, then Mark done / Reopen, Assign to…, Delete (its author only: anyone else's delete changes nothing), its comments and
 * a comment field. `Routes.convTodo(conv, id)`.
 */
@Composable
fun ConvTodoScreen(conv: String, id: String) {
    val world = LocalWorld.current
    val dms = sh.belfry.app.ui.nav.LocalDms.current
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val people = sh.belfry.core.model.ConvTodos.people(conv, world.me).orEmpty()
    val session = LocalSession.current
    // a pending to-do (its outbox item's local id) is replaced once sent: the screen follows it
    val t = dms.convTodos[conv].orEmpty().let { all -> all.firstOrNull { it.id == id } ?: session.sentAs(id)?.let { real -> all.firstOrNull { it.id == real } } }
    if (t == null) { Page(ConvTodoText.TODO_TITLE) { Hint(ConvTodoText.GONE) }; return }
    var choosing by remember(id) { mutableStateOf(false) }
    // CH-113 (todo-column/todo-who): who is on it is the top bar; a tap opens the choices
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).imePadding()) {
        Row(
            Modifier.fillMaxWidth().background(Belfry.colors.bg).windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sh.belfry.app.ui.kit.BackButton { nav.back() }
            ConvWhoBar(t, Modifier.weight(1f)) { choosing = true }
            if (!t.pending && t.author == world.me) ConvTodoOverflow(conv, t, onDeleted = { nav.back() })
        }
        // CH-113: ONE feed (its steps and comments by time) under the title; the comment box stays at the foot
        val scroll = rememberScrollState()
        // the comment box's files; "Add a picture or a file" on the to-do picks into them too
        val files = remember(id) { PickedFiles() }
        val addFiles = rememberFilesPicker(files)
        var seen by remember(id) { mutableStateOf(t.comments.size) }
        LaunchedEffect(t.comments.size) { if (t.comments.size > seen) scroll.animateScrollTo(scroll.maxValue); seen = t.comments.size }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
            ConvTodoBody(conv, t, world.agentsOnly(people), onDeleted = { nav.back() }, onAdd = addFiles)
        }
        if (!t.pending) ConvTodoComposer(conv, t, files) else Spacer(Modifier.navigationBarsPadding())
    }
    if (choosing && !t.done && !t.pending) ConvWhoSheet(conv, t, onClose = { choosing = false })
}

/** Who is on a conversation's to-do, as the top bar (CH-113): face (dashed for nobody), name, "Working on it" / "Up next" / "Open". */
@Composable
private fun ConvWhoBar(t: ConvTodo, modifier: Modifier, onWho: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val who = t.assignee
    val working = t.onItSince != null
    val choices = if (t.pending) emptyList() else sh.belfry.core.model.TodoWho.choices(who, world.me, working, t.done)
    Row(
        modifier.clip(RoundedCornerShape(8.dp))
            .clickable(enabled = choices.isNotEmpty(), role = Role.Button, onClickLabel = sh.belfry.core.model.TodoWho.CHOOSE, onClick = onWho)
            .padding(4.dp).testTag("conv-todo-onit"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (who != null) Avatar(who, world.displayName(who), size = 34.dp) else DashedFace(34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(sh.belfry.core.model.TodoWho.title(who, world.me) { world.displayName(it) }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sh.belfry.core.model.TodoWho.sub(who, working, t.done, null), fontSize = 13.sp, color = c.muted, maxLines = 1)
        }
        if (choices.isNotEmpty()) Icon(BelfryIcons.ChevronDown, null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/** The top bar's choices on a conversation's to-do (todo-who, -todo-who-mine). */
@Composable
private fun ConvWhoSheet(conv: String, t: ConvTodo, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val busy = rememberBusy()
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    val choices = sh.belfry.core.model.TodoWho.choices(t.assignee, world.me, t.onItSince != null, t.done)
    BelfrySheet(onDismiss = { if (!busy.busy) onClose() }, title = sh.belfry.core.model.TodoWho.title(t.assignee, world.me) { world.displayName(it) }, modifier = Modifier.testTag("conv-who-sheet")) {
        ActionGroup {
            for (ch in choices) ActionRow(
                ch.label, enabled = !busy.busy, modifier = Modifier.testTag("conv-who-" + ch.tag),
                icon = when (ch) { sh.belfry.core.model.TodoWho.Choice.MARK_DONE -> BelfryIcons.Check; sh.belfry.core.model.TodoWho.Choice.GIVE -> BelfryIcons.Users; else -> BelfryIcons.User },
                onClick = {
                    error = null
                    if (ch == sh.belfry.core.model.TodoWho.Choice.GIVE) { onClose(); nav.go(sh.belfry.app.ui.nav.Routes.convTodoGive(conv, t.id)) }
                    else busy.run({ error = sh.belfry.core.model.TodoAssign.FAILED }) {
                        when (ch) {
                            sh.belfry.core.model.TodoWho.Choice.TO_ME -> session.assignConvTodo(conv, t.id, world.me)
                            sh.belfry.core.model.TodoWho.Choice.START -> session.setConvTodoWorking(conv, t.id, true)
                            sh.belfry.core.model.TodoWho.Choice.STOP -> session.setConvTodoWorking(conv, t.id, false)
                            sh.belfry.core.model.TodoWho.Choice.MARK_DONE -> session.setConvTodoDone(conv, t.id, true)
                            else -> session.assignConvTodo(conv, t.id, null, from = world.me)
                        }
                        onClose()
                    }
                },
            )
        }
        error?.let { Text(it, color = c.danger, fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
    }
}

@Composable
private fun ConvTodoBody(conv: String, t: ConvTodo, agent: Boolean, onDeleted: () -> Unit, onAdd: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    val doneBusy = rememberBusy()
    val delBusy = rememberBusy()
    val chat = sh.belfry.app.ui.chat.rememberChatState("conv-todo:" + t.id)
    chat.viewer?.let { v -> sh.belfry.app.ui.chat.ImageViewer(v) { chat.viewer = null } }
    if (t.pending) {
        // UI-72: it is still in the outbox (its files uploading): shown from this device, nothing to do on it but Discard
        Column(Modifier.fillMaxWidth().testTag("conv-todo-screen")) {
            Text(t.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(vertical = 8.dp))
            if (t.media.isNotEmpty()) Column(Modifier.fillMaxWidth().testTag("conv-todo-media")) { sh.belfry.app.ui.chat.MediaList(t.media, chat) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                Icon(BelfryIcons.Clock, null, tint = c.muted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(PENDING, fontSize = 14.sp, color = c.muted)
            }
            ActionGroup {
                ActionRow(
                    "Discard", icon = BelfryIcons.Trash, danger = true, enabled = !delBusy.busy,
                    trailing = if (delBusy.busy) ({ Spinner(size = 16.dp) }) else null,
                    onClick = { delBusy.run({ error = it.message }) { session.discard(t.id); onDeleted() } },
                    modifier = Modifier.testTag("conv-todo-discard"),
                )
            }
            error?.let { Text(it, color = c.danger, fontSize = 13.sp) }
        }
        return
    }
    Column(Modifier.fillMaxWidth().testTag("conv-todo-screen")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // the ring is the tick: tap to mark it done, or to reopen it (no big buttons, CH-113)
            Box(
                Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(enabled = !doneBusy.busy, role = Role.Checkbox, onClickLabel = if (t.done) ConvTodoText.REOPEN else ConvTodoText.MARK_DONE) {
                        error = null
                        doneBusy.run({ error = it.message }) { session.setConvTodoDone(conv, t.id, !t.done) }
                    }
                    .padding(6.dp).testTag("conv-todo-done"),
                contentAlignment = Alignment.Center,
            ) { if (doneBusy.busy) Spinner(size = 26.dp) else ConvTodoRingView(ConvTodoText.ring(t), 26.dp) }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(ConvTodoText.lineWithDue(t, ConvTodoText.line(t, world.me, agent, { world.shortName(it) }) { ChatFormat.time(world, it) }, world.ctx.zone, session.now()), fontSize = 13.sp, color = c.muted)
            }
        }
        // CH-111: the to-do's own pictures, "Add" at the end of their row, then its other files
        if (t.media.isNotEmpty()) Column(Modifier.fillMaxWidth().testTag("conv-todo-media")) { MediaWithAdd(t.media, chat, tag = "conv-todo-add-files", onAdd = onAdd) }
        else AddToTodoRow(false, tag = "conv-todo-add-files", onAdd = onAdd)
        error?.let { Text(it, color = c.danger, fontSize = 13.sp) }
        val feed = remember(t, world) { sh.belfry.core.model.ConvTodoFeed.of(t, world.me) { world.displayName(it) } }
        var lastDay: java.time.LocalDate? = null
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("conv-todo-feed")) {
            for (item in feed) {
                val d = world.dayOf(item.at)
                if (d != lastDay) {
                    lastDay = d
                    Text(ChatFormat.day(world, item.at, session.now()), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.muted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                when (item) {
                    is sh.belfry.core.model.ConvTodoFeed.Step -> ConvStepLine(item)
                    is sh.belfry.core.model.ConvTodoFeed.Comment -> ConvCommentRow(item.comment, chat) { delBusy.run({ error = it.message }) { session.discard(item.comment.id) } }
                }
            }
        }
    }
}

/** A step of the feed: its icon, the person's name and what they did, the time (as a channel to-do's quiet line). */
@Composable
private fun ConvStepLine(s: sh.belfry.core.model.ConvTodoFeed.Step) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val icon = when (s.what) { "done" -> BelfryIcons.Check; "undone" -> BelfryIcons.Retry; "made" -> BelfryIcons.Plus; else -> BelfryIcons.User }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}.testTag("conv-todo-step-" + s.what), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = c.muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(if (s.who == world.me) "You" else world.displayName(s.who)) }
                append(" " + s.words)
            },
            fontSize = 14.sp, lineHeight = 19.sp, color = c.muted, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(ChatFormat.time(world, s.at), fontSize = 12.sp, color = c.faint)
    }
}

/** A comment of the feed: face, name and time, its words and files; one still in the outbox has the clock and Discard. */
@Composable
private fun ConvCommentRow(cm: ConvComment, chat: sh.belfry.app.ui.chat.ChatState, onDiscard: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("conv-todo-comment-row"), verticalAlignment = Alignment.Top) {
        Avatar(cm.author, world.displayName(cm.author), size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (cm.author == world.me) "You" else world.displayName(cm.author), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text(ChatFormat.time(world, cm.at), fontSize = 12.sp, color = c.faint)
            }
            if (cm.text.isNotEmpty()) Text(cm.text, fontSize = 15.sp, color = c.text)
            else if (cm.media.isNotEmpty()) {
                val n = cm.media.size
                Text(if (cm.media.all { it.isImage }) (if (n == 1) "added a picture" else "added $n pictures") else (if (n == 1) "added a file" else "added $n files"), fontSize = 14.sp, color = c.muted)
            }
            if (cm.media.isNotEmpty()) sh.belfry.app.ui.chat.MediaList(cm.media, chat, edge = 0.dp)
            if (cm.pending) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("conv-comment-pending")) {
                Icon(BelfryIcons.Clock, null, tint = c.muted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(PENDING, fontSize = 12.sp, color = c.muted, modifier = Modifier.weight(1f))
                Text("Discard", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.danger,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onDiscard).padding(6.dp).testTag("conv-comment-discard"))
            }
        }
    }
}

/** The comment box at the foot: + for files (CH-111), the words (2000 at most), Send. */
@Composable
private fun ConvTodoComposer(conv: String, t: ConvTodo, files: PickedFiles) {
    val c = Belfry.colors
    val session = LocalSession.current
    var comment by remember(t.id) { mutableStateOf("") }
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    val sendBusy = rememberBusy()
    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        PickedFilesList(files, enabled = !sendBusy.busy)
        error?.let { Text(it, color = c.danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AddFilesButton(files, enabled = !sendBusy.busy, tag = "conv-todo-comment-files")
            BelfryTextField(
                comment, { comment = it }, Modifier.weight(1f).testTag("conv-todo-comment"), placeholder = ConvTodoText.COMMENT_HINT, enabled = !sendBusy.busy, singleLine = false, maxLines = 4,
                error = sh.belfry.core.model.TextLimit.COMMENT.error(comment), counter = sh.belfry.core.model.TextLimit.COMMENT.counter(comment),
            )
            Spacer(Modifier.width(8.dp))
            BusyButton("Send", onClick = {
                if (comment.isNotBlank() || files.files.isNotEmpty()) { session.commentConvTodo(conv, t.id, comment, files.files.toList()); comment = ""; files.clear() }
            }, small = true, enabled = (comment.isNotBlank() || files.files.isNotEmpty()) && sh.belfry.core.model.TextLimit.COMMENT.error(comment) == null, busy = sendBusy, onError = { error = it.message }, modifier = Modifier.testTag("conv-todo-comment-send"))
        }
    }
}

/** ⋯ on its author's to-do: Delete. */
@Composable
private fun ConvTodoOverflow(conv: String, t: ConvTodo, onDeleted: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    val busy = rememberBusy()
    Box {
        androidx.compose.material3.IconButton(onClick = { open = true }, enabled = !busy.busy, modifier = Modifier.testTag("conv-todo-overflow")) {
            if (busy.busy) Spinner(size = 18.dp) else Icon(BelfryIcons.More, contentDescription = "More", tint = c.text)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.bg) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(ConvTodoText.DELETE, color = c.danger) },
                onClick = {
                    open = false
                    busy.run({ android.widget.Toast.makeText(context, it.message ?: ConvTodoText.DELETE, android.widget.Toast.LENGTH_SHORT).show() }) { session.deleteConvTodo(conv, t.id); onDeleted() }
                },
                leadingIcon = { Icon(BelfryIcons.Trash, null, tint = c.danger) },
                modifier = Modifier.testTag("conv-todo-delete"),
            )
        }
    }
}

/** A to-do someone else made, as a card in the feed (boards): "Lina made a to-do", then the to-do as it is now. */
@Composable
fun ConvTodoCard(t: ConvTodo, agent: Boolean, onOpen: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    Column(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface)
            .padding(10.dp).testTag("conv-todo-card-" + t.id),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(if (t.author == world.me) "You" else world.shortName(t.author)) }
                append(" made a to-do")
            }, fontSize = 13.sp, color = c.muted, modifier = Modifier.weight(1f))
            Text(ChatFormat.time(world, t.at), fontSize = 12.sp, color = c.muted)
        }
        Spacer(Modifier.size(6.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.bg).border(1.dp, c.line, RoundedCornerShape(10.dp))) {
            ConvTodoRow(t, agent, onOpen = onOpen)
        }
    }
}

/** An activity line (boards): the to-do's ring, "Lina is on Book the hall", the time. A tap opens the to-do. */
@Composable
fun ConvTodoLine(words: String, title: String, ring: ConvTodoRing, at: Long, now: Boolean, onOpen: () -> Unit, tag: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).background(if (now) c.accent.copy(alpha = 0.08f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 6.dp).semantics { contentDescription = words }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConvTodoRingView(ring, 16.dp)
        val i = words.lastIndexOf(title)
        Text(buildAnnotatedString {
            val who = words.substringBefore(' ')
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(who) }
            val mid = if (i > who.length) words.substring(who.length, i) else words.substring(who.length)
            append(mid)
            if (i > who.length) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(title) }
                append(words.substring(i + title.length))
            }
        }, fontSize = 13.sp, color = c.muted, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (now) Text(
            ConvTodoText.NOW, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.orange,
            modifier = Modifier.border(1.dp, c.orange, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
        )
        Text(ChatFormat.time(world, at), fontSize = 12.sp, color = c.muted)
    }
}
