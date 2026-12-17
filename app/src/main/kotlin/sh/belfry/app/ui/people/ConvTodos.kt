package sh.belfry.app.ui.people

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
import androidx.compose.ui.Alignment
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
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
 * now · Up next · Open · Done today. No "Add a to-do…" row (Xavier 2026-12-17): a screen's ＋ opens [TodoAddField] under
 * its header; pulled down in a conversation, the composer's ＋ makes one.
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
    /** Under the header, above the faces: a screen's add field, given who is filtered (todo-column/add-person). */
    addSlot: (@Composable (only: String?) -> Unit)? = null,
    /** False on a pushed screen whose top bar already says "To-dos". */
    title: Boolean = true,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    var only by remember { mutableStateOf<String?>(null) }
    val list = ConvTodoText.only(shown, only)
    val total = ConvTodoText.progress(shown)
    val green = DONE
    Column(modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 12.dp).testTag("conv-todos-sheet")) {
        // one person on a pushed screen: their face below carries the ring and the count (todo-column/phone-one-person)
        if (title || one == null) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (title) Text(ConvTodoText.TITLE, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.semantics { heading() })
                Text(sub ?: ConvTodoText.columnSub(people, world.me, agent, { world.shortName(it) }) { world.displayName(it) }, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (total.all > 0) Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = ConvTodoText.doneToday(total) }.testTag("conv-todos-total"),
            ) {
                sh.belfry.app.ui.kit.ProgressRing(total.fraction, if (agent) c.orange else green, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("${total.done}/${total.all}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            }
        }
        addSlot?.invoke(only)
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
                            .clickable(role = androidx.compose.ui.semantics.Role.Tab, onClickLabel = if (picked) ConvTodoText.SHOW_ALL else "Show only these") { only = if (picked) null else key }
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
        val o = only
        if (o != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).testTag("conv-todos-showing"), verticalAlignment = Alignment.CenterVertically) {
            Text(ConvTodoText.showing(o, list, world.me) { world.shortName(it) }, fontSize = 13.sp, color = c.muted, modifier = Modifier.weight(1f))
            Text(
                ConvTodoText.SHOW_ALL, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accent,
                modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { only = null }.padding(8.dp).testTag("conv-todos-show-all"),
            )
        }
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
                for (t in rows) ConvTodoRow(t, agent, face = !agent && one == null && only == null, lineText = line?.invoke(t)) { onOpen(t) }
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
 * The field a To-dos screen's ＋ opens just below its header (todo-column/add, -add-typed; Xavier 2026-12-17): focused,
 * Add (or the keyboard's Done) locks and says "Adding…", then the field stays open and empty for the next one.
 */
@Composable
fun TodoAddField(onAdd: suspend (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = ConvTodoText.NEW, hint: String? = null) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (e: IllegalStateException) { } }
    // the button runs it under its own busy state; the keyboard's Done goes through the same one
    val submit: suspend () -> Unit = {
        if (text.isBlank()) error = "Give it a title."
        else try {
            onAdd(text.trim())
            text = ""
            error = null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: "The to-do could not be saved. Try again."
        }
    }
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("todo-add-field"), verticalAlignment = Alignment.Top) {
        BelfryTextField(
            text, { text = it; error = null }, Modifier.weight(1f).focusRequester(focus).testTag("todo-add-title"),
            placeholder = placeholder, error = error, hint = hint, enabled = !busy.busy,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { busy.run { submit() } }),
        )
        Spacer(Modifier.width(8.dp))
        BusyButton(
            if (busy.busy) ConvTodoText.ADDING else "Add", onClick = submit,
            enabled = text.isNotBlank(), small = true, busy = busy, modifier = Modifier.padding(top = 4.dp).testTag("todo-add-button"),
        )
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
    val others = people.filter { it != world.me }
    val choices: List<String?> = listOf(world.me) + others + null
    val busy = rememberBusy()
    BelfrySheet(onDismiss = { if (!busy.busy) onClose() }, title = ConvTodoText.NEW, modifier = Modifier.testTag("conv-todo-new")) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            BelfryTextField(title, { title = it; error = null }, Modifier.fillMaxWidth().testTag("conv-todo-title"), placeholder = ConvTodoText.TITLE_HINT, error = error, enabled = !busy.busy)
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
                    if (title.isBlank()) { error = "Give it a title."; return@BusyButton }
                    try {
                        session.addConvTodo(conv, title, who)
                        onClose()
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        error = e.message ?: "The to-do could not be saved. Try again."
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("conv-todo-add"), busy = busy,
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
    val t = dms.convTodos[conv].orEmpty().firstOrNull { it.id == id }
    Page(ConvTodoText.TODO_TITLE) {
        if (t == null) Hint(ConvTodoText.GONE) else ConvTodoBody(conv, t, people, world.agentsOnly(people), onDeleted = { nav.back() })
    }
}

@Composable
private fun ConvTodoBody(conv: String, t: ConvTodo, people: List<String>, agent: Boolean, onDeleted: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var assigning by remember(t.id) { mutableStateOf(false) }
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    var comment by remember(t.id) { mutableStateOf("") }
    val doneBusy = rememberBusy()
    val delBusy = rememberBusy()
    val sendBusy = rememberBusy()
    Column(Modifier.fillMaxWidth().testTag("conv-todo-screen")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ConvTodoRingView(ConvTodoText.ring(t), 26.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(ConvTodoText.lineWithDue(t, ConvTodoText.line(t, world.me, agent, { world.shortName(it) }) { ChatFormat.time(world, it) }, world.ctx.zone, session.now()), fontSize = 13.sp, color = c.muted)
            }
        }
        error?.let { Text(it, color = c.danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        ActionGroup {
            ActionRow(
                if (t.done) ConvTodoText.REOPEN else ConvTodoText.MARK_DONE, icon = BelfryIcons.Check, enabled = !doneBusy.busy,
                trailing = if (doneBusy.busy) ({ Spinner(size = 16.dp) }) else null,
                onClick = { doneBusy.run({ error = it.message }) { session.setConvTodoDone(conv, t.id, !t.done) } },
                modifier = Modifier.testTag("conv-todo-done"),
            )
            if (!t.done) ActionRow(ConvTodoText.ASSIGN + "…", icon = BelfryIcons.Users, chevron = true, onClick = { assigning = true }, modifier = Modifier.testTag("conv-todo-assign"))
            if (t.author == world.me) ActionRow(
                ConvTodoText.DELETE, icon = BelfryIcons.Trash, danger = true, enabled = !delBusy.busy,
                trailing = if (delBusy.busy) ({ Spinner(size = 16.dp) }) else null,
                onClick = { delBusy.run({ error = it.message }) { session.deleteConvTodo(conv, t.id); onDeleted() } },
                modifier = Modifier.testTag("conv-todo-delete"),
            )
        }
        for (cm in t.comments) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(world.shortName(cm.author) + " · " + ChatFormat.time(world, cm.at), fontSize = 12.sp, color = c.muted)
            Text(cm.text, fontSize = 15.sp, color = c.text)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BelfryTextField(comment, { comment = it }, Modifier.weight(1f).testTag("conv-todo-comment"), placeholder = ConvTodoText.COMMENT_HINT, enabled = !sendBusy.busy)
            Spacer(Modifier.width(8.dp))
            BusyButton("Send", onClick = {
                if (comment.isNotBlank()) { session.commentConvTodo(conv, t.id, comment); comment = "" }
            }, small = true, enabled = comment.isNotBlank(), busy = sendBusy, onError = { error = it.message }, modifier = Modifier.testTag("conv-todo-comment-send"))
        }
        Spacer(Modifier.size(12.dp))
    }
    if (assigning) ConvAssignSheet(conv, t, people, onClose = { assigning = false })
}

/** Assign to (board dm-todos-assign): Me, each person ("On N to-dos here"), Nobody; ✓ on the current one; the picked row spins until sent. */
@Composable
fun ConvAssignSheet(conv: String, t: ConvTodo, people: List<String>, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val dms = sh.belfry.app.ui.nav.LocalDms.current
    val onHere = dms.convTodos[conv].orEmpty().filter { !it.done }.mapNotNull { it.assignee }.groupingBy { it }.eachCount()
    var picked by remember(t.id) { mutableStateOf<String?>(null) }
    var error by remember(t.id) { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    fun pick(k: String?, key: String) {
        picked = key
        busy.run({ error = it.message; picked = null }) {
            session.assignConvTodo(conv, t.id, k, from = if (k == null) t.assignee else null)
            onClose()
        }
    }
    BelfrySheet(onDismiss = { if (!busy.busy) onClose() }, title = ConvTodoText.ASSIGN, modifier = Modifier.testTag("conv-assign-sheet")) {
        Text(t.title, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp))
        error?.let { Text(it, color = c.danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        ActionGroup {
            for (k in listOf(world.me) + people.filter { it != world.me }) {
                val n = onHere[k] ?: 0
                ActionRow(
                    if (k == world.me) ConvTodoText.ME else world.displayName(k),
                    onClick = { if (t.assignee != k) pick(k, k) }, enabled = !busy.busy,
                    sub = if (k == world.me) world.displayName(k) else if (n > 0) ConvTodoText.onHere(n) else null,
                    leading = { Avatar(k, world.displayName(k), size = 32.dp) },
                    trailing = when {
                        picked == k -> ({ Spinner(size = 16.dp, color = c.accent) })
                        t.assignee == k -> ({ Icon(BelfryIcons.Check, null, tint = c.accent) })
                        else -> null
                    },
                    modifier = Modifier.testTag("conv-assign-" + k.take(8)),
                )
            }
            ActionRow(
                ConvTodoText.NOBODY, onClick = { if (t.assignee != null) pick(null, "nobody") }, enabled = !busy.busy, sub = ConvTodoText.NOBODY_SUB,
                trailing = when {
                    picked == "nobody" -> ({ Spinner(size = 16.dp, color = c.accent) })
                    t.assignee == null -> ({ Icon(BelfryIcons.Check, null, tint = c.accent) })
                    else -> null
                },
                modifier = Modifier.testTag("conv-assign-nobody"),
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
