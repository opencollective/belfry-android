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
    val tasks = remember(world, groupId) { world.tasks(groupId).map { it.forMe(world.me) } }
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
fun ChannelTodos(groupId: String, modifier: Modifier = Modifier, canAdd: Boolean = false) {
    val world = LocalWorld.current
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val session = sh.belfry.app.ui.nav.LocalSession.current
    val shown = rememberChannelTodos(groupId)
    val people = remember(shown) { listOf(world.me) + shown.mapNotNull { it.assignee }.distinct().filter { it != world.me } }
    val only = remember(groupId) { mutableStateOf<String?>(sh.belfry.core.model.ConvTodoText.FIRST_PICK) }
    val on = only.value?.takeIf { it != sh.belfry.core.model.ConvTodoText.NOBODY_KEY }
    val recent = sh.belfry.app.ui.people.rememberRecentGiven(everybody = true)
    Column(modifier) {
        sh.belfry.app.ui.people.ConvTodosColumn(
            shown, people, agent = false,
            onOpen = { nav.go(sh.belfry.app.ui.nav.Routes.todo(groupId, it.id)) },
            modifier = Modifier.weight(1f), title = false, emptySub = sh.belfry.core.model.TodoColumn.EMPTY_CHANNEL, onlyState = only,
            // CH-112: Me, then the recent people (Everybody among them) and Other… (the Give to screen)
            swipe = if (!canAdd) null else { t ->
                sh.belfry.app.ui.people.TodoRowSwipe(
                    mine = t.assignee == world.me, recent = recent.filter { it != if (t.everybody) sh.belfry.core.model.Actions.EVERYBODY else t.assignee },
                    onMe = { session.send(sh.belfry.core.model.Actions.assignTask(groupId, t.id, world.me, world.me)) },
                    onGive = { pk ->
                        session.send(
                            if (pk == sh.belfry.core.model.Actions.EVERYBODY) sh.belfry.core.model.Actions.assignEverybody(groupId, t.id)
                            else sh.belfry.core.model.Actions.assignTask(groupId, t.id, pk, world.me),
                        )
                    },
                    onOther = { nav.go(sh.belfry.app.ui.nav.Routes.todoGive(groupId, t.id)) },
                )
            },
        )
        // Xavier 2026-12-17: "just reuse the add a new message input at the bottom… A new todo is like sending a new message in
        // that view" (todo-column/add, -add-typed, -add-person): the one Composer; Send = a new to-do under Open, on nobody, or on
        // the face tapped
        if (canAdd) {
            val composer = sh.belfry.app.ui.chat.rememberComposerState(groupId)
            var plusOpen by remember(groupId) { mutableStateOf(false) }
            val add: suspend (String, List<sh.belfry.core.engine.NewAttachment>, List<Pair<String, String>>) -> Unit = { text, files, picked ->
                addChannelTodo(session, world.me, groupId, text, files, picked, on)
            }
            Hairline()
            sh.belfry.app.ui.chat.Composer(
                composer,
                placeholder = sh.belfry.core.model.ConvTodoText.newFor(on, world.me, { world.shortName(it) }, world.group(groupId)?.let { if (it.isPod) it.name else "#" + it.name }),
                onSend = { text, files, picked, _ -> add(text, files, picked) },
                modifier = Modifier.testTag("todo-column-composer"),
                onPlus = { plusOpen = true },
                groupId = groupId,
                limit = sh.belfry.core.model.TextLimit.TODO,
            )
            if (plusOpen) sh.belfry.app.ui.chat.FilesPlusSheet(composer, onClose = { plusOpen = false }) { text, file, picked ->
                sh.belfry.core.model.TextLimit.TODO.error(text)?.let { throw sh.belfry.core.engine.ActionException("too_long", it) }
                add(text, listOf(file), picked)
            }
        }
    }
}

/**
 * A to-do sent from the column's composer: the 2100 with the text as its title (a file alone: its name) and the files on it
 * as `imeta` (NIP-92, as on a kind 9; sealed where the channel is, encrypted.md §23: `Session.send` stores them as the place
 * needs), never as a first comment (CH-101, the lead 2026-12-17, server a9b6920); then, on the face tapped, its assign (SPEC
 * 19.40). All through the outbox.
 */
internal suspend fun addChannelTodo(
    session: sh.belfry.core.engine.Session, me: String, groupId: String, text: String,
    files: List<sh.belfry.core.engine.NewAttachment>, picked: List<Pair<String, String>>, on: String?,
) {
    val title = sh.belfry.core.model.Mentions.substitute(text, picked).trim().ifEmpty { files.firstOrNull()?.name ?: return }
    val id = session.send(sh.belfry.core.model.Actions.addTask(groupId, title), files)
    if (on != null) session.send(sh.belfry.core.model.Actions.assignTask(groupId, id, on, me))
}

/** A channel's to-dos as the column shows them (today's done and every open one), for the column and its top bar's summary. */
@Composable
fun rememberChannelTodos(groupId: String): List<sh.belfry.core.model.ConvTodo> {
    val world = LocalWorld.current
    val now by rememberNow(60_000)
    val all = remember(world, groupId) { world.tasks(groupId).let { ts ->
        val of = sh.belfry.core.model.TodoEverybody.total(world.group(groupId))
        ts.map { sh.belfry.core.model.TodoColumn.of(it, world.me, of, world::isPending) }
    } }
    return remember(all, now / 60) { sh.belfry.core.model.ConvTodoText.shown(all, now, world.ctx.zone) }
}
