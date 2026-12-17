package sh.belfry.app.ui.info

import sh.belfry.app.ui.kit.TodoTextField
import sh.belfry.core.model.TodoLimit
import sh.belfry.app.ui.kit.LinkText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.*
import sh.belfry.app.ui.people.shortName
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.todoWho
import sh.belfry.core.model.isLocked
import androidx.compose.runtime.getValue

/** The channel's to-dos (tasklist.sh protocol, kinds 2100-2103): add and tick off here; a row opens the to-do. */
@Composable
fun TasksTab(groupId: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val tasks = remember(world, groupId) { world.tasks(groupId) }
    var title by remember { mutableStateOf("") }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        TodoTextField(title, { title = it }, Modifier.weight(1f).testTag("todo-field"), placeholder = "Add a to-do…", maxLines = 4)
        Spacer(Modifier.width(8.dp))
        BusyButton(
            "Add",
            onClick = {
                val t = title.trim()
                if (TodoLimit.fits(t)) {
                    session.send(Actions.addTask(groupId, t))
                    title = ""
                }
            },
            small = true, enabled = TodoLimit.fits(title), modifier = Modifier.testTag("todo-add"),
        )
    }
    Spacer(Modifier.height(8.dp))
    val todo = tasks.filter { !it.done }
    // CH-104: a done one stays under "Done today" until the viewer's midnight; after that only its activity line and its own screen keep it
    val now by rememberNow(60_000)
    val done = tasks.filter { it.done && sh.belfry.core.model.DoneToday.keeps(it.doneAt, now, world.ctx.zone) }.sortedByDescending { it.doneAt }
    Hint("${todo.size} open · ${done.size} done")
    Spacer(Modifier.height(8.dp))
    if (tasks.isEmpty()) {
        EmptyState("No to-dos yet.", icon = BelfryIcons.Check)
    } else {
        // tick box · title · ›: the row opens the to-do (assign, discuss: TodoScreen); swiped right it is assigned (TodoListRow)
        if (todo.isNotEmpty()) ActionGroup { todo.forEach { t -> TodoListRow(groupId, t) } }
        if (done.isNotEmpty()) {
            Text(
                sh.belfry.core.model.DoneToday.TITLE, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.muted,
                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() }.testTag("todos-done-today"),
            )
            ActionGroup { done.forEach { t -> TodoListRow(groupId, t) } }
        }
    }
    Spacer(Modifier.height(24.dp))
}

/**
 * A channel's To-dos (CH-105, todo-column/many; the one To-dos component): its to-dos as the column (faces of everyone with
 * to-dos, sections, done today); the screen's top bar says "To-dos" and the summary ([rememberChannelTodos]); ＋ opens the add
 * field; a row opens the to-do.
 */
@Composable
fun ChannelTodos(groupId: String, modifier: Modifier = Modifier, adding: Boolean = false) {
    val world = LocalWorld.current
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val shown = rememberChannelTodos(groupId)
    val people = remember(shown) { listOf(world.me) + shown.mapNotNull { it.assignee }.distinct().filter { it != world.me } }
    val session = sh.belfry.app.ui.nav.LocalSession.current
    // the screen's ＋ (todo-column/add, Xavier 2026-12-17): the field just below the header; a new one goes under Open, on nobody
    // with a face tapped it goes on that person (todo-column/add-person): the 2100, then its assign (SPEC 19.40), both queued
    sh.belfry.app.ui.people.ConvTodosColumn(
        shown, people, agent = false,
        onOpen = { nav.go(sh.belfry.app.ui.nav.Routes.todo(groupId, it.id)) },
        modifier = modifier,
        title = false, emptySub = sh.belfry.core.model.TodoColumn.EMPTY_CHANNEL,
        addSlot = if (!adding) null else { only ->
            val on = only?.takeIf { it != sh.belfry.core.model.ConvTodoText.NOBODY_KEY }
            sh.belfry.app.ui.people.TodoAddField(
                { title ->
                    val id = session.send(sh.belfry.core.model.Actions.addTask(groupId, title))
                    if (on != null) session.send(sh.belfry.core.model.Actions.assignTask(groupId, id, on, world.me))
                },
                placeholder = sh.belfry.core.model.ConvTodoText.newFor(on, world.me) { world.shortName(it) },
                hint = sh.belfry.core.model.ConvTodoText.newForHint(on, world.me) { world.shortName(it) },
            )
        },
    )
}

/** A channel's to-dos as the column shows them (today's done and every open one), for the column and its top bar's summary. */
@Composable
fun rememberChannelTodos(groupId: String): List<sh.belfry.core.model.ConvTodo> {
    val world = LocalWorld.current
    val now by rememberNow(60_000)
    val all = remember(world, groupId) { world.tasks(groupId).map(sh.belfry.core.model.TodoColumn::of) }
    return remember(all, now / 60) { sh.belfry.core.model.ConvTodoText.shown(all, now, world.ctx.zone) }
}
