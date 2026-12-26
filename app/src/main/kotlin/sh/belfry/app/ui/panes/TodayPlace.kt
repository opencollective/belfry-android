package sh.belfry.app.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.places.EventRow
import sh.belfry.app.ui.places.GroupRow
import sh.belfry.app.ui.places.NavRow
import sh.belfry.app.ui.places.PersonalTodoRow
import sh.belfry.app.ui.places.PlaceCard
import sh.belfry.app.ui.places.PlaceSection
import sh.belfry.app.ui.places.RowDivider
import sh.belfry.app.ui.places.TodoPlacePicker
import sh.belfry.app.ui.shell.MentionRow
import sh.belfry.app.ui.shell.PlaceCounts
import sh.belfry.app.ui.shell.mentionsOfMe
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.charterToAgree
import sh.belfry.core.model.comingUp
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.myPods
import sh.belfry.core.model.myTodos
import sh.belfry.core.model.townChannels
import sh.belfry.core.read.Unread

private const val FEW = 5

/** Row by row in one card; nothing at all without rows. */
private fun androidx.compose.foundation.lazy.LazyListScope.part(id: String, title: String?, rows: List<@Composable () -> Unit>) {
    if (rows.isEmpty()) return
    item(key = "<$id>") {
        if (title != null) PlaceSection(title) else Spacer(Modifier.height(8.dp))
        PlaceCard(Modifier.testTag("today-$id")) { rows.forEachIndexed { i, r -> if (i > 0) RowDivider(); r() } }
    }
}

/**
 * Today (docs/panes.md): what waits for me, my to-dos, what is on, what is new for me; of every community at once, or of the one
 * chosen. A part with nothing in it isn't there. Not here yet: Latest activity, and typing the new to-do in its row.
 */
@Composable
fun TodayPlace(chosen: Chosen, counts: Map<String, PlaceCounts>, header: @Composable () -> Unit, doing: (Doing) -> Unit) {
    val c = Belfry.colors
    val mixed = chosen.mixed
    var all by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf<OpenAccount?>(null) }
    val waiting = ArrayList<@Composable () -> Unit>()
    val todos = ArrayList<Pair<Long, @Composable () -> Unit>>()
    val today = ArrayList<Pair<Long, @Composable () -> Unit>>()
    val next = ArrayList<Pair<Long, @Composable () -> Unit>>()
    val new = ArrayList<Pair<Long, @Composable () -> Unit>>()
    var mentions = false
    for (a in chosen.shown) key(a.id) {
        val w = a.world
        val now = a.session.now()
        val read by a.session.readState.collectAsState()
        val people by a.session.members.requests.collectAsState()
        fun row(f: @Composable () -> Unit): @Composable () -> Unit = { InAccount(a, mixed, f) }
        if (a.guest) {
            val apply by a.session.members.apply.collectAsState()
            waiting.add(row { NavRow(BelfryIcons.Users, apply?.line ?: "Become a member of ${a.community}", if (apply?.line == null) "You are a guest there" else null, { a.nav.go(Routes.APPLY) }, modifier = Modifier.testTag("today-apply")) })
        } else {
            val n = counts[a.id]?.requests ?: 0
            if (n > 0) waiting.add(row { NavRow(BelfryIcons.Users, "$n asking to join", people.map { it.name }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }, { a.nav.go(Routes.PENDING_REQUESTS) }, modifier = Modifier.testTag("today-requests")) })
            val agree = w.charterToAgree()
            if (agree.isNotEmpty()) waiting.add(row { NavRow(Icons.Outlined.Description, "${agree.size} new ${if (agree.size == 1) "agreement" else "agreements"} to read", agree.first().title, { a.nav.go(Routes.CHARTER) }, subLines = 2) })
            for (t in a.dms.personalTodos.filter { !it.done }) todos.add(Long.MAX_VALUE - 1 to row { PersonalTodoRow(t) })
            for (r in w.myTodos().first) todos.add((r.task.due ?: Long.MAX_VALUE) to row {
                TodoListRow(r.group, r.task, sub = w.group(r.group)?.name)
            })
        }
        for (e in w.comingUp(now)) (if (!w.dayOf(e.start).isAfter(w.dayOf(now))) today else next).add(e.start to row { EventRow(w, e, now) { a.nav.go(Routes.event(e.coord)) } })
        val named = remember(w) { w.mentionsOfMe(99) }
        if (named.isNotEmpty()) mentions = true
        for (m in named) if (Unread.mentionIsNew(read, m, now)) new.add(m.createdAt to row { MentionRow(m) })
        for (t in a.dms.threads) if (t.unread > 0) new.add(t.last.at to row { ThreadHere(a, t.conv) })
        for (g in w.myPods()) {
            val n = Unread.channel(w, read, g.id, now)
            if (n > 0) new.add(g.lastActivity to row { GroupRow(w, g, n, now) { a.nav.openChannel(g.id) } })
        }
    }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("today")) {
        header()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("today-list")) {
            item(key = "<date>") {
                val any = chosen.shown.firstOrNull()
                if (any != null) Text(
                    sh.belfry.core.model.TodayHeader.date(any.session.now(), any.world.ctx.zone), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.text,
                    modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 4.dp).testTag("today-date"),
                )
            }
            part("waiting", "Waiting for you", waiting)
            val mine = todos.sortedBy { it.first }.map { it.second }
            val members = chosen.shown.filter { !it.guest }
            if (members.isNotEmpty()) part("todos", "Your to-dos", buildList<@Composable () -> Unit> {
                add { NewTodoRow { doing(Doing("New to-do") { adding = it }) } }
                addAll(if (all) mine else mine.take(FEW))
                if (mine.size > FEW) add { MoreHere(if (all) "Show fewer" else "${mine.size - FEW} more", "today-more") { all = !all } }
                add { NavRow(Icons.Outlined.TaskAlt, "All open to-dos", null, { doing(Doing("To-dos") { it.nav.go(Routes.MY_TODOS) }) }, modifier = Modifier.testTag("today-all-todos")) }
            })
            if (today.isNotEmpty()) part("on-today", "On today", today.sortedBy { it.first }.map { it.second })
            else part("next", "Next", next.sortedBy { it.first }.take(1).map { it.second })
            part("new", "New for you", new.sortedByDescending { it.first }.map { it.second })
            if (mentions) part("mentions", null, listOf<@Composable () -> Unit>({ NavRow(Icons.Outlined.AlternateEmail, "All mentions", null, { doing(Doing("Mentions") { it.nav.go(Routes.MENTIONS) }) }, modifier = Modifier.testTag("today-all-mentions")) }))
            item(key = "<end>") { Spacer(Modifier.height(24.dp)) }
        }
    }
    adding?.let { a -> InAccount(a) { NewTodoSheet(a) { adding = null } } }
}

/** The first of the to-dos is always the next one to write (UI-111). It opens the sheet for now. */
@Composable
private fun NewTodoRow(onClick: () -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp).testTag("today-new-todo"), verticalAlignment = Alignment.CenterVertically) {
        // in one column with the circles under it
        androidx.compose.foundation.layout.Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = null, tint = c.muted, modifier = Modifier.size(24.dp)) }
        Spacer(Modifier.width(6.dp))
        Text("A new to-do", fontSize = 16.sp, color = c.muted)
    }
}

@Composable
private fun MoreHere(words: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp).testTag(tag)) {
        Text(words, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text)
    }
}

/** A to-do for account A: Just me first, then its community's places. The title says the community. */
@Composable
private fun NewTodoSheet(a: OpenAccount, onDone: () -> Unit) {
    val world = LocalWorld.current
    var place by remember { mutableStateOf<String?>(null) }
    BelfrySheet(onDismiss = onDone, title = "New to-do · ${a.community}", modifier = Modifier.testTag("today-todo-sheet")) {
        TodoPlacePicker(place, world.townChannels().filter { !world.isLocked(it.id) }) { place = it }
        Spacer(Modifier.height(12.dp))
        sh.belfry.app.ui.chat.NewTodoContent(place, onDone = onDone)
    }
}

/** Whose picture I tapped: my profile in each community, and everything about the accounts. */
@Composable
fun MeSheet(chosen: Chosen, onDismiss: () -> Unit, onAccounts: () -> Unit) {
    BelfrySheet(onDismiss = onDismiss, title = "You", modifier = Modifier.testTag("me-sheet")) {
        sh.belfry.app.ui.kit.ActionGroup {
            for (a in chosen.all) sh.belfry.app.ui.kit.ActionRow(
                a.community, onClick = { onDismiss(); a.nav.go(Routes.ME) }, sub = a.world.myAddress ?: "Guest", chevron = true,
                leading = { CommunityMark(a, 24.dp) }, modifier = Modifier.testTag("me-in-" + a.id),
            )
        }
        Spacer(Modifier.height(12.dp))
        sh.belfry.app.ui.kit.ActionGroup {
            sh.belfry.app.ui.kit.ActionRow("Accounts", onClick = { onDismiss(); onAccounts() }, icon = Icons.Outlined.PersonOutline, sub = "Add one, other belfries, this app", chevron = true, modifier = Modifier.testTag("me-accounts"))
        }
        Spacer(Modifier.height(8.dp))
    }
}
