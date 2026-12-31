package sh.belfry.app.ui.panes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.push.AndroidPush
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import sh.belfry.app.ui.cards.CohostUndoBar
import sh.belfry.app.ui.cards.InvitedPart
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.MemberRow
import sh.belfry.app.ui.people.MembersScreen
import sh.belfry.app.ui.people.MessagesNotices
import sh.belfry.app.ui.people.NotesRow
import sh.belfry.app.ui.people.PendingRequestsLine
import sh.belfry.app.ui.people.QuietAgentRow
import sh.belfry.app.ui.people.ThreadRow
import sh.belfry.app.ui.people.UndoBar
import sh.belfry.app.ui.people.agentsOnlyConv
import sh.belfry.app.ui.people.name
import sh.belfry.app.ui.places.GroupRow
import sh.belfry.app.ui.places.PlaceCard
import sh.belfry.app.ui.places.PlaceSection
import sh.belfry.app.ui.places.RowDivider
import sh.belfry.app.ui.places.TimeEventRow
import sh.belfry.app.ui.places.DaysRow
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.MessagesSearch
import sh.belfry.core.model.AppGroups
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.CalendarDays
import sh.belfry.core.model.CalendarList
import sh.belfry.core.model.Group
import sh.belfry.core.model.MembersFold
import sh.belfry.core.model.allPods
import sh.belfry.core.model.calendarList
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.isPast
import sh.belfry.core.model.lastDay
import sh.belfry.core.model.memberKeys
import sh.belfry.core.model.onDay
import sh.belfry.core.net.DirMember
import sh.belfry.core.net.Role as BelfryRole
import sh.belfry.core.read.Unread

/** One row of a list that may mix communities: what it is sorted by, and how it draws itself (in its own account). */
private class Entry(val key: String, val at: Long, val draw: @Composable () -> Unit)

/** The chips of Messages (docs/panes.md); groups have a place of their own (Xavier, 29 Dec 2026). */
enum class MessagesChip(val label: String) { ALL("All"), DIRECT("Direct"), AGENTS("Agents") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Chips(labels: List<Pair<String, String>>, on: String, onPick: (String) -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((id, label) in labels) FilterChip(
            selected = on == id, onClick = { onPick(id) }, label = { Text(label, fontSize = 15.sp, fontWeight = if (on == id) FontWeight.SemiBold else FontWeight.Normal) },
            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accent, selectedLabelColor = c.onAccent, labelColor = c.text),
            modifier = Modifier.testTag("chip-" + id.lowercase()),
        )
    }
}

/** Account A's notices over a list; in a mixed list its community stands above them, only when there are any. */
@Composable
private fun Notices(a: OpenAccount, mixed: Boolean, requests: Boolean) = InAccount(a, mixed) {
    var tall by remember { mutableIntStateOf(0) }
    if (tall > 0) RowCommunity(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    Column(Modifier.onSizeChanged { tall = it.height }) { MessagesNotices(requests) }
}

/**
 * A list whose first row is its search (Xavier, 28 Dec 2026: "always be there … hidden behind the top bar"): it opens just past it;
 * let go with less than half of it on show it goes back, with more it stands whole. A list too short to scroll shows it.
 */
@Composable
internal fun rememberSearchList(q: String): androidx.compose.foundation.lazy.LazyListState {
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = 1)
    LaunchedEffect(list, q.isEmpty()) {
        if (q.isNotEmpty()) { list.scrollToItem(0); return@LaunchedEffect }
        androidx.compose.runtime.snapshotFlow { list.isScrollInProgress }.collect { moving ->
            if (moving || list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset == 0) return@collect
            val tall = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.size ?: return@collect
            list.animateScrollToItem(if (list.firstVisibleItemScrollOffset > tall / 2) 1 else 0)
        }
    }
    return list
}

/** My conversations of every community, newest first; one chosen: that one's, Notes to myself on top. */
@Composable
fun MessagesPlace(chosen: Chosen, header: @Composable (alone: String?) -> Unit) {
    // while this is on screen, a "dm" push of these accounts is not shown (the person is reading their messages)
    for (a in chosen.shown) key(a.id) {
        DisposableEffect(a.id) { AndroidPush.dmShown(a.id, true); onDispose { AndroidPush.dmShown(a.id, false) } }
    }
    var chip by rememberSaveable { mutableStateOf(MessagesChip.ALL) }
    var q by rememberSaveable { mutableStateOf("") }
    val scroll = rememberSearchList(q)
    val asked = q.trim()
    // looked up off the main thread (every message of every conversation); until it is, the list stays as it was: null = all of it
    var found by remember { mutableStateOf<Map<String, Map<String, String?>>?>(null) }
    LaunchedEffect(asked, chosen.shown.map { it.dms }) {
        found = if (asked.isEmpty()) null else { delay(150); withContext(Dispatchers.Default) { chosen.shown.associate { it.id to MessagesSearch.find(it.dms, it.world, asked) } } }
    }
    val now = chip
    val mixed = chosen.mixed
    val list = ArrayList<Entry>()
    val first = ArrayList<Entry>()
    for (a in chosen.shown) key(a.id) {
        val agents = remember(a.world, a.dms) { a.dms.messagesRows.filter { !it.notes && agentsOnlyConv(it.conv, a.dms, a.world) }.map { it.conv }.toSet() }
        val hits = found?.let { it[a.id].orEmpty() }
        for (r in a.dms.messagesRows) {
            if (hits != null && r.conv !in hits) continue
            val t = r.thread
            if (r.notes) {
                if (now == MessagesChip.AGENTS) continue
                val e = Entry("n:" + a.id, t?.last?.at ?: 0) { InAccount(a, mixed) { NotesHere(a) } }
                // one community: on top for good. Several: among the others, once something is written in it
                if (!mixed) first.add(e) else if (t != null) list.add(e)
            } else if (t != null && (now == MessagesChip.ALL || (r.conv in agents) == (now == MessagesChip.AGENTS))) {
                list.add(Entry("t:${a.id}:${r.conv}", t.last.at) { InAccount(a, mixed) { ThreadHere(a, r.conv, hits?.get(r.conv)) } })
            }
        }
        if (now == MessagesChip.AGENTS && found == null) {
            val quiet = remember(a.world, a.dms) { a.world.ctx.agents.filterValues { it == a.world.me }.keys.filter { k -> a.dms.messagesRows.none { it.conv == "n:$k" } } }
            for (k in quiet) list.add(Entry("q:${a.id}:$k", 0) { InAccount(a, mixed) { QuietAgentRow(k, a.world) { a.nav.go(Routes.conversation("n:$k")) } } })
        }
    }
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("messages-place")) {
        header(chosen.one?.world?.myAddress)
        Chips(MessagesChip.entries.map { it.name to it.label }, now.name) { p -> chip = MessagesChip.valueOf(p).let { if (it == now) MessagesChip.ALL else it } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("messages-list"), state = scroll, contentPadding = PaddingValues(top = 6.dp, bottom = 88.dp)) {
            item(key = "<search>") { BelfryTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("messages-search"), placeholder = "Search") }
            if (asked.isEmpty()) items(chosen.shown, key = { "notices:" + it.id }) { a -> Notices(a, mixed, requests = now != MessagesChip.AGENTS) }
            items(first, key = { it.key }) { it.draw() }
            items(list.sortedByDescending { it.at }, key = { it.key }) { it.draw() }
            if (found != null) { if (list.isEmpty() && first.isEmpty()) item(key = "<none>") { Text("Nothing found for “$asked”.", fontSize = 15.sp, color = Belfry.colors.muted, modifier = Modifier.padding(16.dp)) } }
            else if (list.isEmpty()) item(key = "empty") {
                EmptyState(
                    when (now) {
                        MessagesChip.ALL -> "No messages yet"
                        MessagesChip.DIRECT -> "No conversations yet"
                        MessagesChip.AGENTS -> "No conversations with agents yet"
                    },
                    text = chosen.one?.takeIf { now == MessagesChip.ALL }?.let { a -> "Members can write to you here, and anyone can e-mail you at ${a.world.myAddress ?: ("you@" + a.session.community.shownDomain)}." },
                    icon = BelfryIcons.Mail,
                )
            }
            if (asked.isEmpty() && (now == MessagesChip.ALL || now == MessagesChip.DIRECT)) items(chosen.shown, key = { "earlier:" + it.id }) { a -> InAccount(a, mixed) { EarlierHere() } }
        }
    }
}

@Composable
private fun EarlierHere() {
    val dev by sh.belfry.app.ui.people.rememberEnc3Device()
    if (dev.on) sh.belfry.app.ui.people.Enc3EarlierLine(sh.belfry.app.ui.people.EarlierWhere.LIST)
}

/** Is a version-1 look (a lock in the list) still possible here? Never on a format-3 belfry. */
@Composable
private fun oldLook(a: OpenAccount): Boolean {
    val dev by sh.belfry.app.ui.people.rememberEnc3Device()
    val f3 by a.session.format3Here.collectAsState()
    return !(a.session.enc3View?.format3 == true || dev.on || f3)
}

@Composable
private fun NotesHere(a: OpenAccount) {
    val row = a.dms.messagesRows.firstOrNull { it.notes } ?: return
    val seal by a.session.encryption.state.collectAsState()
    val old = oldLook(a)
    NotesRow(row, a.dms, a.world, a.session.now(), sealed = seal.seal(row.conv) != null && old, locked = old && row.conv in seal.locked) { a.nav.go(Routes.conversation(row.conv)) }
}

@Composable
internal fun ThreadHere(a: OpenAccount, conv: String, found: String? = null) {
    val t = a.dms.threads.firstOrNull { it.conv == conv } ?: return
    val seal by a.session.encryption.state.collectAsState()
    val typing by a.session.typing.collectAsState()
    ThreadRow(t, a.dms, a.world, a.session.now(), typing = typing, locked = oldLook(a) && conv in seal.locked, found = found) { a.nav.go(Routes.conversation(conv)) }
}

private fun mine(a: OpenAccount, g: Group) = a.world.me in g.members || a.world.me in g.admins

/** A's groups: mine by their last message, then (unless [mineOnly]) the ones I may ask to join. */
@Composable
private fun groupEntries(a: OpenAccount, mixed: Boolean, mineOnly: Boolean, tag: String? = null): List<Entry> {
    val read by a.session.readState.collectAsState()
    val groups = remember(a.world, mineOnly, tag) {
        sh.belfry.core.model.GroupTags.filter(a.world.allPods(), tag ?: sh.belfry.core.model.GroupTags.ALL).filter { !mineOnly || mine(a, it) }
            .map { g -> g to if (mine(a, g)) a.world.messages(g.id).lastOrNull()?.at ?: 1L else 0L }
    }
    return groups.map { (g, at) ->
        Entry("g:${a.id}:${g.id}", at) {
            InAccount(a, mixed) {
                val now = a.session.now()
                GroupRow(a.world, g, Unread.channel(a.world, read, g.id, now), now) { a.nav.openChannel(g.id) }
            }
        }
    }
}

/** Groups: of all communities the ones I am in, newest first; of one every group, mine first, with the tags in use as chips. */
@Composable
fun GroupsAllPlace(chosen: Chosen, header: @Composable () -> Unit) {
    val all = sh.belfry.core.model.GroupTags.ALL
    val tags = remember(chosen.shown.map { it.world }) { chosen.shown.flatMap { sh.belfry.core.model.GroupTags.chips(it.world.allPods()) }.distinct() }
    var tag by rememberSaveable { mutableStateOf(all) }
    val on = tag.takeIf { it in tags } ?: all
    val list = ArrayList<Entry>()
    for (a in chosen.shown) key(a.id) { list += groupEntries(a, chosen.mixed, mineOnly = chosen.mixed, tag = if (chosen.mixed) all else on) }
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("groups")) {
        header()
        if (!chosen.mixed) Chips((listOf(all) + tags.filter { it != all }).map { it to it }, on) { tag = if (it == on) all else it }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("groups-list")) {
            items(list.sortedByDescending { it.at }, key = { it.key }) { it.draw() }
            if (list.isEmpty()) item(key = "empty") { EmptyState(if (chosen.mixed) "You are in no group yet." else "No groups yet", icon = BelfryIcons.Pod) }
        }
    }
}

/** Where the row of days stands by its own doing: only a finger that moved it from there starts the list anew. */
private class RowAt { var at = CalendarDays.BACK; var following = false }

/** The calendar of every community, or of one: the same week, the same rows, each saying its community when they are mixed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarAllPlace(chosen: Chosen, invitedNew: Map<String, Int>, onAdd: ((java.time.LocalDate) -> Unit)? = null, onDay: (java.time.LocalDate?, Boolean) -> Unit = { _, _ -> }, header: @Composable () -> Unit) {
    val c = Belfry.colors
    val guestOnly = chosen.shown.all { it.guest }
    val lists = if (guestOnly) listOf(CalendarList.PUBLIC, CalendarList.MINE) else listOf(CalendarList.MINE, CalendarList.INVITED, CalendarList.DISCOVER)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val list = lists[tab.coerceIn(0, lists.size - 1)]
    val events = ArrayList<Pair<OpenAccount, CalEvent>>()
    val invited = ArrayList<Pair<OpenAccount, CalEvent>>()
    // which days are on show; not kept: the tab opened again begins at today
    val days = remember { androidx.compose.foundation.lazy.LazyListState(CalendarDays.BACK) }
    var first by remember { mutableIntStateOf(CalendarDays.BACK) }
    var tapped by remember { mutableStateOf<java.time.LocalDate?>(null) }
    // the day at the list's top once it is scrolled: the row goes along and marks it; nothing leaves the list (Xavier, 31 Dec 2026)
    var seen by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val rowAt = remember { RowAt() }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(days) {
        // the row moved by a finger lets go of the picked day; the list follows once the row stands
        androidx.compose.runtime.snapshotFlow { days.isScrollInProgress to days.firstVisibleItemIndex }.collect { (moving, at) -> if (!moving && !rowAt.following && at != rowAt.at) { rowAt.at = at; first = at; tapped = null; seen = null; scroll.scrollToItem(0) } }
    }
    for (a in chosen.shown) key(a.id) {
        val now = a.session.now()
        val dayOne = a.world.dayOf(now).minusDays(CalendarDays.BACK.toLong()).atStartOfDay(a.world.ctx.zone).toEpochSecond()
        val remote by a.session.members.publicEvents.collectAsState()
        // a guest's Discover: the community's public events
        val which = if (a.guest && list == CalendarList.DISCOVER) CalendarList.PUBLIC else list
        val here = a.world.calendarList(which, now, remote.map { it.toCalEvent(a.world.ctx.zone, a.world.me) }, since = if (list == CalendarList.INVITED) now else dayOne)
        if (!a.guest && list == CalendarList.MINE) for (e in a.world.calendarList(CalendarList.INVITED, now)) invited.add(a to e)
        for (e in here) events.add(a to e)
        if (a.guest) LaunchedEffect(a.session) { try { a.session.members.refreshPublicEvents() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }
        else LaunchedEffect(a.session) { try { a.session.events.refreshCohostInvites() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }
        val versions = here.filter { !it.remote && it.isNew && !a.world.isPast(it, now) }.map { it.d }
        LaunchedEffect(versions) { a.session.events.askVersions(versions) }
    }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("calendar")) {
        header()
        PrimaryTabRow(selectedTabIndex = tab.coerceIn(0, lists.size - 1), containerColor = c.bg, contentColor = c.text) {
            lists.forEachIndexed { i, l ->
                val fresh = if (l == CalendarList.INVITED) chosen.shown.sumOf { invitedNew[it.id] ?: 0 } else 0
                Tab(selected = tab == i, onClick = { tab = i }, selectedContentColor = c.text, unselectedContentColor = c.muted, modifier = Modifier.testTag("calendar-tab-$i"), text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(l.title, fontSize = 15.sp)
                        if (fresh > 0) sh.belfry.app.ui.kit.CountBadge(fresh, Modifier.padding(start = 6.dp).testTag("calendar-invited-new"))
                    }
                })
            }
        }
        if (list == CalendarList.INVITED) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("invited-list")) {
                items(chosen.shown.filter { !it.guest }, key = { it.id }) { a -> InAccount(a, chosen.mixed) { InvitedPart(events.filter { it.first === a }.map { it.second }) } }
                if (events.isEmpty() && chosen.shown.none { (invitedNew[it.id] ?: 0) > 0 }) item(key = "<none>") { NoInvitations(chosen.shown) }
            }
            for (a in chosen.shown) key(a.id) { InAccount(a) { CohostUndoBar(Modifier.navigationBarsPadding()) } }
            return@Column
        }
        // the phone's own days: every account reads its events in the phone's time zone
        val any = chosen.shown.firstOrNull() ?: return@Column
        val today = any.world.dayOf(any.session.now())
        val from = tapped ?: today.minusDays(CalendarDays.BACK.toLong()).plusDays(first.toLong())
        androidx.compose.runtime.SideEffect { onDay(seen ?: from, tapped != null && seen == null) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        DaysRow(
            days, today, seen ?: tapped, dots = events.flatMapTo(HashSet()) { (a, e) -> CalendarDays.span(a.world.dayOf(e.start), a.world.lastDay(e)) },
            rings = invited.flatMapTo(HashSet()) { (a, e) -> CalendarDays.span(a.world.dayOf(e.start), a.world.lastDay(e)) },
            onToday = { tapped = null; seen = null; first = CalendarDays.BACK; rowAt.at = first; scope.launch { days.scrollToItem(CalendarDays.BACK); scroll.scrollToItem(0) } },
        ) { tapped = it; seen = null; scope.launch { scroll.scrollToItem(0) } }
        Hairline()
        // today, not picked: what is over goes, as ever; any other day whole
        val sinceNow = tapped == null && from == today
        val shown = (events + if (tapped != null) invited.filter { (a, e) -> a.world.onDay(e, from) } else emptyList())
            .filter { (a, e) -> if (sinceNow) !a.world.isPast(e, a.session.now()) else !a.world.lastDay(e).isBefore(from) }
            .groupBy { (a, e) -> CalendarDays.under(a.world.dayOf(e.start), from) }.toSortedMap()
        if (shown.isEmpty() && tapped == null) {
            EmptyState(if (from != today) "Nothing planned from ${CalendarDays.title(from, today)}" else when (list) { CalendarList.MINE -> "Nothing on your calendar yet"; CalendarList.PUBLIC -> "No public events coming up"; else -> "No other events coming up" }, icon = BelfryIcons.Calendar)
            chosen.one?.let { AllEvents(it) }
            return@Column
        }
        // what stands at each place of the list, by day
        val dayAt = (if (tapped != null && from !in shown) listOf(from) else emptyList()) + shown.keys
        val dayAtNow by androidx.compose.runtime.rememberUpdatedState(dayAt)
        val startNow by androidx.compose.runtime.rememberUpdatedState(first)
        LaunchedEffect(scroll) {
            androidx.compose.runtime.snapshotFlow { scroll.firstVisibleItemIndex to (scroll.firstVisibleItemScrollOffset > 0) }.collect { (i, off) ->
                val day = if (i == 0 && !off) null else dayAtNow.getOrNull(i) ?: dayAtNow.lastOrNull()
                if (day == seen) return@collect
                seen = day
                val to = day?.let { CalendarDays.BACK + java.time.temporal.ChronoUnit.DAYS.between(today, it).toInt() } ?: startNow
                rowAt.following = true
                try { days.scrollToItem(to.coerceIn(0, CalendarDays.BACK + CalendarDays.AHEAD)); rowAt.at = days.firstVisibleItemIndex } finally { rowAt.following = false }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("calendar-list"), state = scroll) {
            // the picked day has its heading also with nothing on it
            if (tapped != null && from !in shown) item(key = "<none>") {
                PlaceSection(CalendarDays.title(from, today))
                // (a day that is over: its heading alone)
                Row(Modifier.padding(horizontal = 12.dp).testTag("calendar-no-event"), verticalAlignment = Alignment.CenterVertically) {
                    if (onAdd != null && !from.isBefore(today)) Text(
                        CalendarDays.ADD, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                        modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { onAdd(from) }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("calendar-add-on"),
                    )
                }
            }
            for ((day, list) in shown) item(key = day.toString()) {
                PlaceSection(CalendarDays.title(day, today))
                EventCard(list.sortedBy { it.second.start }, chosen.mixed, withDay = false)
            }
            // one community's calendar (hand-over, picture 36)
            item(key = "<all>") { chosen.one?.let { AllEvents(it) }; Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun AllEvents(a: OpenAccount) {
    Text(
        "All events, past ones too", fontSize = 15.sp, color = Belfry.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clickable(role = androidx.compose.ui.semantics.Role.Button) { a.nav.go(Routes.events()) }.padding(vertical = 14.dp).testTag("calendar-all"),
    )
}

/** "None" only when no account has an invitation to co-host either (those aren't among the events). */
@Composable
private fun NoInvitations(accounts: List<OpenAccount>) {
    var any = false
    for (a in accounts) key(a.id) { val l by a.session.events.cohostInvites.collectAsState(); if (l.isNotEmpty()) any = true }
    if (!any) Text(sh.belfry.core.model.CohostText.NONE, fontSize = 15.sp, color = Belfry.colors.muted, modifier = Modifier.padding(16.dp).testTag("invited-none"))
}

@Composable
private fun EventCard(list: List<Pair<OpenAccount, CalEvent>>, mixed: Boolean, withDay: Boolean) = PlaceCard {
    list.forEachIndexed { i, (a, e) ->
        if (i > 0) RowDivider()
        InAccount(a, mixed) { TimeEventRow(a.world, e, a.session.now(), withDay = withDay) { a.nav.go(Routes.event(if (e.remote) e.link else e.coord)) } }
    }
}

/** The people of all my communities by name. The same person in two is two rows: nobody is matched across communities. */
@Composable
fun ContactsPlace(chosen: Chosen, header: @Composable (alone: String?, actions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)?) -> Unit) {
    // one community: its list as it always was (requests, Undo, who was just accepted, inviting)
    chosen.one?.let { a -> InAccount(a) { MembersScreen(header = { sub, actions -> header(sub, actions) }) }; return }
    val c = Belfry.colors
    var q by rememberSaveable { mutableStateOf("") }
    val rows = ArrayList<Pair<String, Entry>>()
    for (a in chosen.shown) key(a.id) {
        val dir by a.session.members.directory.collectAsState()
        val roles by a.session.members.roles.collectAsState()
        LaunchedEffect(a.session) {
            for (f in listOf<suspend () -> Unit>({ a.session.members.refreshDirectory() }, { a.session.members.refreshRequests() }, { a.session.members.refreshRoles() }))
                try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        }
        val lines = remember(a.world, dir, roles, q) {
            val list = dir.ifEmpty { a.world.memberKeys().map { pk -> DirMember(pk, a.world.realName(pk), roles.members[pk] ?: if (a.world.isBelfryAdmin(pk)) BelfryRole.ADMIN else null, a.world.ctx.agents.filterValues { it == pk }.keys.map { it to a.world.realName(it) }) } }
            MembersFold.lines(list, a.world.ctx.agents, { a.world.realName(it) }, q) { a.world.isAgent(it) }
        }
        for (l in lines) rows.add(name(a.world, l.member) to Entry("${a.id}:${l.member.pubkey}", 0) { InAccount(a, true) { MemberRow(a.world, l, roles, q) { a.nav.go(Routes.profile(it)) } } })
    }
    val sorted = rows.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
    Column(Modifier.fillMaxSize().background(c.bg).testTag("contacts")) {
        header(null, null)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("contacts-list"), state = rememberSearchList(q)) {
            item(key = "<search>") { BelfryTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("contacts-search"), placeholder = "Search") }
            if (q.isEmpty()) items(chosen.shown, key = { "requests:" + it.id }) { a -> InAccount(a, true) { PendingRequestsLine() } }
            items(sorted, key = { it.second.key }) { it.second.draw() }
            if (sorted.isEmpty()) item(key = "<none>") { Text(if (q.isEmpty()) "Nobody here yet." else "Nothing found for “$q”.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp)) }
        }
        for (a in chosen.shown) key(a.id) { InAccount(a) { UndoBar(Modifier) } }
    }
}
