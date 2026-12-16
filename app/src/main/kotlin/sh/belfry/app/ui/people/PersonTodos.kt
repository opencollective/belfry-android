package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.ConvTodoText
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.TodoColumn

/**
 * One person's To-dos (CH-105; To-dos column canvas todo-column/one-person, -agent, -phone-one-person), pushed from their
 * profile's "All to-dos": the one To-dos component in one-person mode. Every to-do on them that I can see (channels and groups I
 * can read, my DM with them), each row saying where it lives; Add puts one in my DM with them, already on them.
 */
@Composable
fun PersonTodosScreen(pk: String) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow(60_000)
    val rows = rememberPersonTodos(pk)
    val shown = remember(rows, now / 60) { ConvTodoText.shown(rows.map { it.todo }, now, world.ctx.zone) }
    val byId = remember(rows) { rows.associateBy { it.todo.id } }
    val agent = world.agentsOnly(listOf(world.me, pk))
    val name = world.shortName(pk)
    val conv = TodoColumn.dmWith(pk)
    var adding by remember(pk) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("person-todos")) {
        TopBar(ConvTodoText.TITLE, subtitle = world.displayName(pk), navigation = { BackButton { nav.back() } })
        ConvTodosColumn(
            shown, listOf(pk), agent = agent, canAdd = pk != world.me && !world.amGuest,
            onAdd = { adding = true },
            onOpen = { t ->
                val r = byId[t.id]
                val group = r?.group
                val c = r?.conv
                if (group != null) nav.go(Routes.todo(group, t.id)) else if (c != null) nav.go(Routes.convTodo(c, t.id))
            },
            modifier = Modifier.weight(1f).navigationBarsPadding(), one = pk, title = false,
            line = { t -> byId[t.id]?.let { r -> TodoColumn.oneRowLine(t, TodoColumn.where(world, r)) { ChatFormat.time(world, it) } } ?: "" },
            addLabel = TodoColumn.addFor(name), addHint = TodoColumn.addHint(name), emptySub = TodoColumn.emptyOne(name),
        )
    }
    if (adding) NewConvTodoSheet(conv, ConvTodos.people(conv, world.me).orEmpty(), initialWho = pk, onClose = { adding = false })
}
