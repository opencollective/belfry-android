package sh.belfry.app.ui.people

import androidx.compose.foundation.layout.Box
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

/** The people to-dos were given to recently, from every to-do this device holds (channels and conversations). */
@Composable
internal fun rememberRecentGiven(): List<String> {
    val world = LocalWorld.current
    val dms = LocalDms.current
    return remember(world, dms.convTodos) { TodoSwipe.recent(world.todoAssignments() + convAssignments(dms.convTodos), world.me) }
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
    GiveTo(t?.title, everyone, place, current = t?.assignee) { pk -> session.send(Actions.assignTask(groupId, taskId, pk, world.me)) }
}

/** A conversation's to-do: Give to (CH-112's Other…): the conversation's people. */
@Composable
fun ConvTodoGiveScreen(conv: String, id: String) {
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val t = dms.convTodos[conv].orEmpty().firstOrNull { it.id == id }
    val everyone = ConvTodos.people(conv, world.me).orEmpty().filter { it != world.me }
    GiveTo(t?.title, everyone, null, current = t?.assignee) { pk -> session.assignConvTodo(conv, id, pk) }
}

/**
 * Give to (todo-column/swipe-other-android): its own screen, ← back; the to-do's title, Search people, Recently (the faces
 * of the swipe), then Everyone in the place. A tap locks the list ("Assigning…" on that row) until it is queued, then back.
 */
@Composable
private fun GiveTo(title: String?, everyone: List<String>, place: String?, current: String?, give: suspend (String) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val recent = rememberRecentGiven().filter { it in everyone }
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = rememberBusy()
    fun match(pk: String) = query.isBlank() || world.displayName(pk).contains(query.trim(), ignoreCase = true)
    val all = everyone.sortedBy { world.displayName(it).lowercase() }
    Page(TodoSwipe.GIVE_TO, subtitle = title) {
        BelfryTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("todo-give-search"), placeholder = TodoSwipe.SEARCH, enabled = !busy.busy)
        @Composable
        fun Person(pk: String) {
            val going = busy.busy && chosen == pk
            ActionRow(
                world.displayName(pk),
                onClick = { chosen = pk; busy.run({ error = TodoAssign.FAILED }) { give(pk); nav.back() } },
                sub = if (going) TodoAssign.ASSIGNING else if (pk == current) TodoAssign.ON_IT_NOW else null,
                enabled = !busy.busy && pk != current,
                leading = {
                    if (going) Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) }
                    else Avatar(pk, world.displayName(pk), size = 32.dp)
                },
                modifier = Modifier.testTag("todo-give-" + pk.take(8)),
            )
        }
        val near = recent.filter(::match)
        if (near.isNotEmpty()) {
            Section(TodoSwipe.RECENTLY)
            ActionGroup(Modifier.testTag("todo-give-recent")) { for (pk in near) Person(pk) }
        }
        val rest = all.filter(::match)
        Section(TodoSwipe.everyone(place, everyone.size))
        if (rest.isEmpty()) Text(TodoAssign.NO_MATCH, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
        else ActionGroup(Modifier.testTag("todo-give-everyone")) { for (pk in rest) Person(pk) }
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
