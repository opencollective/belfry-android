package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Moving
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.Group
import sh.belfry.core.model.Moved
import sh.belfry.core.model.TodoMove
import sh.belfry.core.model.TodoPlace
import sh.belfry.core.model.TodoWho
import sh.belfry.core.model.movePlaceName
import sh.belfry.core.model.moveTargets
import sh.belfry.core.model.moveWhat

// CH-109: moving a to-do (To-dos column canvas todo-column/todo-move, -move-confirm, -move-moving, -moved-old, -moved-old-private,
// -moved-new; the web's TodoMove.tsx). The rules and words are core's TodoMove, the sending TodoMoves.

/** The ⋯ lines every open to-do has: Move to… (MOVE null: not from here), Copy link. */
@Composable
internal fun todoPlaceItems(prefix: String, move: String?, link: String): List<TodoMenuItem> {
    val nav = LocalNav.current
    val context = LocalContext.current
    return listOfNotNull(
        move?.let { TodoMenuItem(TodoMove.MENU, Icons.AutoMirrored.Outlined.DriveFileMove, prefix + "move", go = { nav.go(it) }) },
        TodoMenuItem("Copy link", BelfryIcons.Link, prefix + "copy-link", go = { if (copyText(context, link)) android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show() }),
    )
}

/** Where to-do ID is on its way to, read again as things change. */
@Composable
internal fun rememberMoving(id: String): Moving? {
    val session = LocalSession.current
    val world = LocalWorld.current
    val changes by session.todoMoves.changes.collectAsState()
    return remember(id, world, changes) { session.todoMoves.moving(id) }
}

/** Under the title in the old place: "Moved to #garden by Lina · 11:02" and Open, or "Moving to #garden…" and Cancel. */
@Composable
internal fun MovedBar(id: String, moved: Moved?, moving: Moving?) {
    if (moved == null && moving == null) return
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(c.surface)
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("todo-moved"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (moved != null) {
            val place = world.movePlaceName(moved.group)
            val by = if (moved.by == world.me) TodoWho.YOU.lowercase() else world.shortName(moved.by)
            Text(TodoMove.movedLine(place, by) + " · " + ChatFormat.time(world, moved.at), fontSize = 14.sp, lineHeight = 19.sp, color = c.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            val g = moved.group?.let { world.group(it) }
            if (g != null && world.me in g.members) BusyButton("Open", { nav.go(Routes.todo(g.id, moved.id)) }, small = true, modifier = Modifier.testTag("todo-moved-open"))
        } else if (moving != null) {
            val place = world.movePlaceName(moving.to) ?: ""
            Text(
                if (moving.failed) TodoMove.couldNot(place) else TodoMove.moving(place), fontSize = 14.sp, lineHeight = 19.sp,
                color = if (moving.failed) c.danger else c.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            if (moving.failed) BusyButton("Try again", { session.todoMoves.retry(id) }, small = true, modifier = Modifier.testTag("todo-moving-retry"))
            Spacer(Modifier.width(6.dp))
            BusyButton("Cancel", { session.todoMoves.cancel(id) }, kind = ButtonKind.Ghost, small = true, modifier = Modifier.testTag("todo-moving-cancel"))
        }
    }
}

/** At the foot of the old place, where the comment box was. */
@Composable
internal fun MovedFoot() {
    val c = Belfry.colors
    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Text(TodoMove.FOOT, fontSize = 14.sp, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("todo-moved-foot"))
    }
}

/**
 * CH-130: a to-do that is mine says its next step as buttons: Start, or Pause and Done while I work on it. EVERYBODY's
 * (CH-132): always two, my own Start, Pause or Resume (PAUSED: I paused it) beside Done, for my part only.
 */
@Composable
internal fun TodoSteps(working: Boolean, modifier: Modifier = Modifier, everybody: Boolean = false, paused: Boolean = false, onFailed: (Throwable) -> Unit, act: suspend (TodoWho.Choice) -> Unit) {
    val busy = rememberBusy()
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("todo-steps"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (everybody && !working) {
            BusyButton(if (paused) TodoWho.RESUME else TodoWho.START, { act(TodoWho.Choice.START) }, Modifier.weight(1f).testTag("todo-step-start"), kind = ButtonKind.Ghost, enabled = !busy.busy, onError = onFailed)
            BusyButton(TodoWho.DONE, { act(TodoWho.Choice.MARK_DONE) }, Modifier.weight(1f).testTag("todo-step-done"), busy = busy, onError = onFailed)
        } else if (working) {
            BusyButton(TodoWho.PAUSE, { act(TodoWho.Choice.STOP) }, Modifier.weight(1f).testTag("todo-step-pause"), kind = ButtonKind.Ghost, enabled = !busy.busy, onError = onFailed)
            BusyButton(TodoWho.DONE, { act(TodoWho.Choice.MARK_DONE) }, Modifier.weight(1f).testTag("todo-step-done"), busy = busy, onError = onFailed)
        } else BusyButton(TodoWho.START, { act(TodoWho.Choice.START) }, Modifier.weight(1f).testTag("todo-step-start"), busy = busy, onError = onFailed)
    }
}

/** Where a conversation's to-do is, in its top bar: "with Lina", "in Lina, Ben". */
@Composable
internal fun convPlace(conv: String): String {
    val world = LocalWorld.current
    val people = ConvTodos.people(conv, world.me).orEmpty().filter { it != world.me }
    return if (people.size == 1) "with " + world.shortName(people[0]) else "in " + people.joinToString(", ") { world.shortName(it) }
}

@Composable
fun TodoMoveScreen(groupId: String, taskId: String) {
    val world = LocalWorld.current
    val t = world.tasks(groupId).firstOrNull { it.id == taskId }
    MoveTo(TodoPlace.Group(groupId), t?.title) { t?.let { world.moveWhat(groupId, it) } }
}

@Composable
fun ConvTodoMoveScreen(conv: String, id: String) {
    val t = LocalDms.current.convTodos[conv].orEmpty().firstOrNull { it.id == id }
    MoveTo(TodoPlace.Conv(conv), t?.title) { t?.let { ConvTodos.moveWhat(it) } }
}

/** "Move to": where it is now, Just me, then the channels, groups and conversations I can write in; leaving an encrypted place asks. */
@Composable
private fun MoveTo(from: TodoPlace, title: String?, what: () -> TodoMove.What?) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val nav = LocalNav.current
    val session = LocalSession.current
    var query by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<TodoPlace?>(null) }
    var going by remember { mutableStateOf<TodoPlace?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    val (channels, groups) = remember(world) { world.moveTargets() }
    val convs = remember(dms) { dms.threads.map { it.conv }.filter { !ConvTodos.people(it, world.me).isNullOrEmpty() } }
    fun name(p: TodoPlace): String = when (p) {
        TodoPlace.Me -> sh.belfry.core.model.PersonalTodos.JUST_ME
        is TodoPlace.Conv -> dms.convName(p.conv, world)
        is TodoPlace.Group -> world.movePlaceName(p.id) ?: p.id
    }
    fun hit(p: TodoPlace) = query.isBlank() || name(p).contains(query.trim(), ignoreCase = true)
    fun run(to: TodoPlace) {
        going = to; error = null
        busy.run({ error = it.message ?: sh.belfry.core.model.TodoAssign.FAILED }) {
            val r = session.todoMoves.move(from, what() ?: throw IllegalStateException(TodoMove.GONE), to)
            nav.back()
            val id = r.id ?: return@run
            // it opens in its new place, in the old screen's stead; Just me has no screen of its own
            when (val p = r.place) {
                is TodoPlace.Group -> { nav.back(); nav.go(Routes.todo(p.id, id)) }
                is TodoPlace.Conv -> { nav.back(); nav.go(Routes.convTodo(p.conv, id)) }
                TodoPlace.Me -> {}
            }
        }
    }
    val fromPrivate = (from as? TodoPlace.Group)?.let { world.group(it.id)?.isPrivate } == true
    @Composable
    fun Place(p: TodoPlace, sub: String, here: Boolean = false, g: Group? = null, face: String? = null) {
        val moving = busy.busy && going == p
        ActionRow(
            name(p), onClick = { if (TodoMove.asks(from, fromPrivate, p)) asking = p else run(p) }, enabled = !busy.busy && !here,
            sub = if (moving) TodoMove.MOVING else sub,
            leading = {
                Box(Modifier.size(32.dp).then(if (g != null) Modifier.clip(CircleShape).background(c.bg) else Modifier), contentAlignment = Alignment.Center) {
                    if (moving) Spinner(size = 18.dp)
                    else if (g != null) Icon(g.glyph(world).icon(), null, tint = c.text, modifier = Modifier.size(18.dp))
                    else if (face != null) Avatar(face, world.displayName(face), picture = world.profiles[face]?.picture, size = 32.dp)
                }
            },
            trailing = if (here) ({ Icon(BelfryIcons.Check, contentDescription = "It is here", tint = c.text, modifier = Modifier.size(20.dp)) }) else null,
            modifier = Modifier.testTag("todo-move-" + when (p) { TodoPlace.Me -> "me"; is TodoPlace.Conv -> p.conv; is TodoPlace.Group -> p.id }),
        )
    }
    fun people(n: Int) = "$n " + if (n == 1) "person" else "people"
    @Composable
    fun GroupRow(g: Group, here: Boolean = false) = Place(TodoPlace.Group(g.id), (if (g.isPod || g.closed) "Group" else "Channel") + " · " + people(g.members.size), here, g = g)
    @Composable
    fun ConvRow(conv: String, here: Boolean = false) {
        val others = ConvTodos.people(conv, world.me).orEmpty().filter { it != world.me }
        Place(TodoPlace.Conv(conv), if (others.size == 1) "Your DM" else "Conversation · " + people(others.size + 1), here, face = others.firstOrNull())
    }
    Page(TodoMove.TITLE, subtitle = title) {
        BelfryTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("todo-move-search"), placeholder = TodoMove.SEARCH, enabled = !busy.busy)
        ErrorLine(error)
        if (query.isBlank()) {
            Head(TodoMove.NOW_IN)
            ActionGroup {
                when (from) {
                    is TodoPlace.Group -> world.group(from.id)?.let { GroupRow(it, here = true) }
                    is TodoPlace.Conv -> ConvRow(from.conv, here = true)
                    TodoPlace.Me -> Place(TodoPlace.Me, TodoMove.ME_SUB, here = true, face = world.me)
                }
            }
        }
        val mine = from != TodoPlace.Me && hit(TodoPlace.Me)
        if (mine) { Spacer(Modifier.height(12.dp)); ActionGroup { Place(TodoPlace.Me, TodoMove.ME_SUB, face = world.me) } }
        val ch = channels.filter { TodoPlace.Group(it.id) != from && hit(TodoPlace.Group(it.id)) }
        val gr = groups.filter { TodoPlace.Group(it.id) != from && hit(TodoPlace.Group(it.id)) }
        val co = convs.filter { TodoPlace.Conv(it) != from && hit(TodoPlace.Conv(it)) }
        if (ch.isNotEmpty()) { Head("Channels"); ActionGroup { for (g in ch) GroupRow(g) } }
        if (gr.isNotEmpty()) { Head("Groups"); ActionGroup { for (g in gr) GroupRow(g) } }
        if (co.isNotEmpty()) { Head("Conversations"); ActionGroup { for (x in co) ConvRow(x) } }
        if (!mine && ch.isEmpty() && gr.isEmpty() && co.isEmpty() && query.isNotBlank()) Text(TodoMove.nothing(query), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 16.dp))
        Text(TodoMove.NOTE, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp))
    }
    asking?.let { p ->
        ConfirmSheet(TodoMove.ask(name(p)), "Move", onConfirm = { asking = null; run(p) }, onDismiss = { asking = null }, message = TodoMove.leaves(name(p)), danger = false, confirmTag = "todo-move-confirm")
    }
}

@Composable
private fun Head(text: String) = Text(
    text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.muted,
    modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
)
