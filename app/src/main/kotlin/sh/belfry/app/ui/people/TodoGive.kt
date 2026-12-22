package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import sh.belfry.app.ui.kit.BelfryIcons
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.TodoAssign
import sh.belfry.core.model.TodoSwipe
import sh.belfry.core.model.todoAssignments
import sh.belfry.core.model.todoPeople

/** Every assignment of a conversation's to-do this device holds (CH-112's "recently"). */
internal fun convAssignments(todos: Map<String, List<sh.belfry.core.model.ConvTodo>>): List<TodoSwipe.Given> =
    todos.values.flatten().flatMap { t -> t.history.filter { it.what == "assign" && it.to != null }.map { TodoSwipe.Given(it.to!!, it.at) } }

/** Whom to-dos were given to recently, from every to-do this device holds (channels and conversations); EVERYBODY: a channel's list. */
@Composable
internal fun rememberRecentGiven(everybody: Boolean): List<String> {
    val world = LocalWorld.current
    val dms = LocalDms.current
    return remember(world, dms.convTodos, everybody) { TodoSwipe.recent(world.todoAssignments() + convAssignments(dms.convTodos), world.me, everybody) }
}

/** Everybody where a person's face would be (CH-118): the people icon in a disc. */
@Composable
internal fun EverybodyFace(size: androidx.compose.ui.unit.Dp) {
    val c = Belfry.colors
    Box(Modifier.size(size).clip(CircleShape).background(c.bg), contentAlignment = Alignment.Center) {
        Icon(BelfryIcons.Users, null, tint = c.text, modifier = Modifier.size(size * 0.56f))
    }
}

/** A channel's to-do: Give to (CH-112's Other…). */
@Composable
fun TodoGiveScreen(groupId: String, taskId: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val t = world.tasks(groupId).firstOrNull { it.id == taskId }
    val group = world.group(groupId)
    val place = group?.let { if (it.isPod) it.name else "#" + it.name }
    val everyone = remember(world, groupId) { world.todoPeople(groupId, "").filter { it != world.me } }
    val todos = remember(world, groupId) { world.tasks(groupId).map { sh.belfry.core.model.TodoColumn.of(it) } }
    val current = if (t?.everybody == true) Actions.EVERYBODY else t?.assignee
    GiveTo(t?.title, everyone, place, current, todos, everybody = true) { pk ->
        // CH-118: Everybody, a person, or back to nobody (an everybody's: unassign with each)
        val d = if (t != null) Actions.giveTask(groupId, t, pk, world.me)
            else if (pk != null) Actions.assignTask(groupId, taskId, pk, world.me) else null
        if (d != null) session.send(d)
    }
}

/** A conversation's to-do: Give to (CH-112's Other…): the conversation's people. */
@Composable
fun ConvTodoGiveScreen(conv: String, id: String) {
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val t = dms.convTodos[conv].orEmpty().firstOrNull { it.id == id }
    val everyone = ConvTodos.people(conv, world.me).orEmpty().filter { it != world.me }
    GiveTo(t?.title, everyone, null, current = t?.assignee, dms.convTodos[conv].orEmpty()) { pk ->
        if (pk != null) session.assignConvTodo(conv, id, pk) else session.assignConvTodo(conv, id, null, from = t?.assignee ?: world.me)
    }
}

/**
 * Give to (CH-117; was todo-column/swipe-other-android): its own screen, ← back, its top bar left aligned; Search people; then
 * Unassigned, Me, and everyone else in the place, each person with "<done> of <assigned> done" of this place's to-dos (TODOS).
 * A tap locks the list ("Assigning…" on that row) until it is queued, then back. GIVE(null) = put it back to nobody.
 */
@Composable
private fun GiveTo(title: String?, everyone: List<String>, place: String?, current: String?, todos: List<sh.belfry.core.model.ConvTodo>, everybody: Boolean = false, give: suspend (String?) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    fun match(pk: String) = query.isBlank() || world.displayName(pk).contains(query.trim(), ignoreCase = true)
    val others = everyone.filter { it != world.me }.sortedBy { world.displayName(it).lowercase() }
    Page(TodoSwipe.GIVE_TO, subtitle = title) {
        BelfryTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("todo-give-search"), placeholder = TodoSwipe.SEARCH, enabled = !busy.busy)
        Spacer(Modifier.height(12.dp))
        @Composable
        fun Row(key: String, pk: String?, label: String, sub: String?) {
            val going = busy.busy && chosen == key
            ActionRow(
                label,
                onClick = { chosen = key; busy.run({ error = TodoAssign.FAILED }) { give(pk); nav.back() } },
                // the current choice is ticked (Unassigned while nobody has it; board todo-column/assign-sheet); "On it now" for a person only
                sub = if (going) TodoAssign.ASSIGNING else if (pk == current && pk != null && pk != Actions.EVERYBODY) TodoAssign.ON_IT_NOW else sub,
                enabled = !busy.busy && pk != current,
                trailing = if (pk == current && !going) ({
                    Icon(BelfryIcons.Check, contentDescription = "Chosen", tint = c.text, modifier = Modifier.size(20.dp).testTag("todo-give-tick"))
                }) else null,
                leading = {
                    if (going) Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) }
                    else if (pk == null) Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { DashedFace(30.dp) }
                    else if (pk == Actions.EVERYBODY) EverybodyFace(32.dp)
                    else Avatar(pk, world.displayName(pk), picture = world.profiles[pk]?.picture, size = 32.dp)
                },
                modifier = Modifier.testTag("todo-give-" + (if (pk == Actions.EVERYBODY) "everybody" else pk?.take(8) ?: "nobody")),
            )
        }
        if (query.isBlank()) ActionGroup(Modifier.testTag("todo-give-first")) {
            Row("nobody", null, TodoSwipe.UNASSIGNED, null)
            if (everybody) Row("everybody", Actions.EVERYBODY, sh.belfry.core.model.TodoEverybody.EVERYBODY, sh.belfry.core.model.TodoEverybody.SUB)
            Row(world.me, world.me, TodoSwipe.ME, TodoSwipe.tally(todos, world.me))
        }
        val rest = others.filter(::match)
        Section(TodoSwipe.everyone(place, others.size))
        if (rest.isEmpty()) Text(TodoAssign.NO_MATCH, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
        else ActionGroup(Modifier.testTag("todo-give-everyone")) { for (pk in rest) Row(pk, pk, world.displayName(pk), TodoSwipe.tally(todos, pk)) }
        ErrorLine(error)
    }
}

@Composable
private fun Section(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.muted,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp).semantics { heading() },
    )
}
