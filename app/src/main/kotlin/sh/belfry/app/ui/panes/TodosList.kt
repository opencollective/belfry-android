package sh.belfry.app.ui.panes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.info.TodoListRow
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.places.PersonalTodoRow
import sh.belfry.app.ui.places.PlaceSection
import sh.belfry.app.ui.places.RowDivider
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.DoneToday
import sh.belfry.core.model.mineSince
import sh.belfry.core.model.myDoneToday
import sh.belfry.core.model.myTodos

const val TODOS_MINE = "mine"
const val TODOS_OPEN = "open"

private class TodoEntry(val key: String, val at: Long, val draw: @Composable () -> Unit)

/**
 * All to-dos of the communities shown (UI-130, Xavier 30 Dec 2026): Yours, those that became mine last on top, then Done today; Open,
 * the ones nobody is on, the newest on top, each with Claim. [start]: the chip it opens on; null: Yours, or Open with none on me.
 */
@Composable
fun TodosList(accounts: List<OpenAccount>, mixed: Boolean, start: String? = null, onBack: () -> Unit) {
    val c = Belfry.colors
    val now = rememberNow(60_000).value
    val mine = ArrayList<TodoEntry>()
    val open = ArrayList<TodoEntry>()
    val done = ArrayList<TodoEntry>()
    for (a in accounts) if (!a.guest) {
        val w = a.world
        fun entry(id: String, at: Long, draw: @Composable () -> Unit) = TodoEntry(a.id + id, at) { InAccount(a, mixed, draw) }
        val (on, free) = w.myTodos()
        for (r in on) mine.add(entry(r.task.id, w.mineSince(r.task)) { TodoListRow(r.group, r.task, sub = w.group(r.group)?.word, on = c.bg) })
        for (r in free) open.add(entry(r.task.id, r.task.at) { TodoListRow(r.group, r.task, sub = w.group(r.group)?.word, claim = true, on = c.bg) })
        for (r in w.myDoneToday(now)) done.add(entry("done" + r.task.id, r.task.doneAt ?: 0) { TodoListRow(r.group, r.task, sub = w.group(r.group)?.word, on = c.bg) })
        // CH-102: just mine, in Notes to myself
        for (t in a.dms.personalTodos) if (!t.done) mine.add(entry(t.id, t.at) { PersonalTodoRow(t) })
            else if (DoneToday.keeps(t.doneAt, now, w.ctx.zone)) done.add(entry("done" + t.id, t.doneAt ?: 0) { PersonalTodoRow(t) })
    }
    var tab by rememberSaveable { mutableStateOf(start ?: if (mine.isEmpty() && open.isNotEmpty()) TODOS_OPEN else TODOS_MINE) }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("my-todos")) {
        TopBar("To-dos", navigation = { BackButton { onBack() } })
        Chips(listOf(TODOS_MINE to "Yours", TODOS_OPEN to "Open"), tab) { tab = it }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("todos-$tab")) {
            fun rows(list: List<TodoEntry>) = items(list.sortedByDescending { it.at }, key = { it.key }) { e -> Column(Modifier.fillMaxWidth()) { e.draw(); RowDivider() } }
            fun none(words: String) = item(key = "<none>") { Text(words, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            if (tab == TODOS_OPEN) { if (open.isEmpty()) none("No open to-dos just now.") else rows(open) }
            else {
                if (mine.isEmpty()) none("Nothing is on you just now.") else rows(mine)
                item(key = "<looking>") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Looking for more to-dos?", fontSize = 15.sp, color = c.muted)
                        Text("View open to-dos", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                            modifier = Modifier.clickable(role = Role.Button) { tab = TODOS_OPEN }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("todos-view-open"))
                    }
                }
                if (done.isNotEmpty()) { item(key = "<done>") { PlaceSection(DoneToday.TITLE) }; rows(done) }
            }
            item(key = "<end>") { Spacer(Modifier.height(24.dp)) }
        }
    }
}
