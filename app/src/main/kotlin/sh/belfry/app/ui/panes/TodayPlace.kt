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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.info.TodoListRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.places.EventRow
import sh.belfry.app.ui.places.GroupRow
import sh.belfry.app.ui.places.NavRow
import sh.belfry.app.ui.places.PersonalTodoRow
import sh.belfry.app.ui.places.PlaceCard
import sh.belfry.app.ui.places.PlaceSection
import sh.belfry.app.ui.places.RowDivider
import sh.belfry.app.ui.shell.MentionRow
import sh.belfry.app.ui.shell.PlaceCounts
import sh.belfry.app.ui.shell.mentionsOfMe
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Latest
import sh.belfry.core.model.charterToAgree
import sh.belfry.core.model.comingUp
import sh.belfry.core.model.myPods
import sh.belfry.core.model.mineSince
import sh.belfry.core.model.myTodos
import sh.belfry.core.read.Unread

/** To-dos on Today (UI-130). */
private const val FEW = 3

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
 * chosen. A part with nothing in it isn't there.
 */
@Composable
fun TodayPlace(chosen: Chosen, counts: Map<String, PlaceCounts>, header: @Composable () -> Unit, last: String? = null, onUsed: (String) -> Unit = {}, doing: (Doing) -> Unit) {
    val c = Belfry.colors
    val mixed = chosen.mixed
    // the whole list of to-dos, over Today: "" = not open, else the chip it opens on
    var list by rememberSaveable { mutableStateOf("") }
    if (list.isNotEmpty()) { TodosList(chosen.shown, mixed, list) { list = "" }; return }
    val waiting = ArrayList<@Composable () -> Unit>()
    val todos = ArrayList<Pair<Long, @Composable () -> Unit>>()
    val open = ArrayList<Pair<Long, @Composable () -> Unit>>()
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
            for (t in a.dms.personalTodos.filter { !it.done }) todos.add(t.at to row { PersonalTodoRow(t) })
            val (mine, free) = w.myTodos()
            for (r in mine) todos.add(w.mineSince(r.task) to row { TodoListRow(r.group, r.task, sub = w.group(r.group)?.word, on = c.bg) })
            for (r in free) open.add(r.task.at to row { TodoListRow(r.group, r.task, sub = w.group(r.group)?.word, claim = true, on = c.bg) })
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
    val latest = rememberLatest(chosen.shown)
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
            val mine = todos.sortedByDescending { it.first }.map { it.second }
            val free = open.sortedByDescending { it.first }.map { it.second }
            val members = chosen.shown.filter { !it.guest }
            if (members.isNotEmpty()) part("todos", "Your to-dos", buildList<@Composable () -> Unit> {
                add { NewTodoRow(members, last, onUsed) }
                addAll(mine.take(FEW))
                if (mine.size > FEW || (mine.isNotEmpty() && free.isNotEmpty())) add { MoreHere("Show more", "today-more") { list = TODOS_MINE } }
            })
            // none on me: what I could take
            if (mine.isEmpty()) part("open-todos", "Open to-dos", free.take(FEW) + if (free.size > FEW) listOf({ MoreHere("Show more", "today-more") { list = TODOS_OPEN } }) else emptyList())
            if (today.isNotEmpty()) part("on-today", "On today", today.sortedBy { it.first }.map { it.second })
            else part("next", "Next", next.sortedBy { it.first }.take(1).map { it.second })
            part("new", "New for you", new.sortedByDescending { it.first }.map { it.second })
            if (mentions) part("mentions", null, listOf<@Composable () -> Unit>({ NavRow(Icons.Outlined.AlternateEmail, "All mentions", null, { doing(Doing("Mentions") { it.nav.go(Routes.MENTIONS) }) }, modifier = Modifier.testTag("today-all-mentions")) }))
            part("latest", Latest.TITLE, latest.map { (a, x) -> { InAccount(a, mixed) { LatestActRow(x) } } })
            item(key = "<end>") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun MoreHere(words: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp).testTag(tag)) {
        Text(words, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text)
    }
}
