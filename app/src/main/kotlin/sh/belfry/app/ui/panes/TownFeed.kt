package sh.belfry.app.ui.panes

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import sh.belfry.app.ui.kit.Hairline
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.app.ui.chat.EditRequest
import sh.belfry.app.ui.chat.ImageViewer
import sh.belfry.app.ui.chat.MessageRow
import sh.belfry.app.ui.chat.MessageSheets
import sh.belfry.app.ui.chat.NewTodoContent
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.DaySeparator
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.rememberInFront
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Group
import sh.belfry.core.model.TownSaid
import sh.belfry.core.model.townFeed
import sh.belfry.core.model.townFeedChannels
import sh.belfry.core.model.townWriteIn
import sh.belfry.core.read.OnShow
import sh.belfry.core.read.Unread

private const val PAGE = 40
private const val LOOK_MS = 250L

internal fun channelWord(g: Group): String = g.word

/** One message of the mixed feed and whose community it is from. */
private class Said(val a: OpenAccount, val x: TownSaid) { val key = a.id + "/" + x.m.id }

/**
 * Town (docs/panes.md): what is said in every channel of the town as one conversation, the newest at the bottom. One community:
 * the channels are its chips and the field under it writes in the Town square, or in the channel chosen. All communities: every
 * town at once, each message saying its channel and community, and writing asks which first; its chips are the
 * channels' names, one for a name whoever has it (Xavier, 29 Dec 2026: "Townsquare should show the list of channels / tags
 * horizontally at the top for easy filtering.").
 */
@Composable
fun TownPlace(chosen: Chosen, doing: (Doing) -> Unit, again: Int = 0, header: @Composable (channel: String?, write: (() -> Unit)?) -> Unit) {
    val one = chosen.one
    // the channel chosen, of this community only; of several, its name
    var picked by rememberSaveable(one?.id) { mutableStateOf<String?>(null) }
    val channels = remember(one?.world) { one?.world?.townFeedChannels().orEmpty() }
    val on = channels.firstOrNull { it.id == picked }
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("town")) {
        // Town in the bar tapped again: everything, at its newest message ([ToNewest])
        val opened = remember { again }
        LaunchedEffect(again) { if (again != opened) picked = null }
        val chips = chipsOf(chosen)
        val name = if (one == null) picked?.takeIf { p -> chips.any { it.id == p } } else null
        // of several communities a message belongs to one: the + asks which. Under a name only who has that channel, at once when it is one; a guest starts nothing there
        val there = if (name == null) emptyList() else chosen.shown.filter { !it.guest }.mapNotNull { a -> a.world.townFeedChannels().firstOrNull { channelWord(it) == name }?.let { a to it.id } }
        header(on?.id, if (one != null || (if (name == null) chosen.shown.all { it.guest } else there.isEmpty())) null else ({
            val single = there.singleOrNull()
            if (single != null) single.first.nav.openChannel(single.second)
            else doing(Doing("New message", if (name == null) null else there.map { it.first.id }.toSet()) { a -> a.nav.openChannel(there.firstOrNull { it.first.id == a.id }?.second ?: "general") })
        }))
        // (All channels is one screen of every community on show, each under its name)
        ChannelChips(chips, on?.id ?: name, onPick = { picked = if (it == picked) null else it }, onAll = { (one ?: chosen.shown.firstOrNull())?.nav?.go(Routes.ALL_CHANNELS) })
        if (one != null) InAccount(one) {
            val writeIn = on ?: remember(one.world, channels) { one.world.townWriteIn(channels) }
            if (on != null) key(on.id) { ChannelScreen(on.id, modifier = Modifier.weight(1f), embedded = true) }
            else {
                val list = rememberLazyListState()
                ToNewest(list, again)
                val scope = rememberCoroutineScope()
                val feed: @Composable () -> Unit = { MixedFeed(chosen.shown, list) }
                if (writeIn != null) key(writeIn.id) {
                    ChannelScreen(writeIn.id, modifier = Modifier.weight(1f), embedded = true, feed = feed, fieldName = channelWord(writeIn), onSent = { scope.launch { list.scrollToItem(0) } })
                } else Box(Modifier.weight(1f)) { feed() }
            }
        } else {
            key(name) {
                val list = rememberLazyListState()
                ToNewest(list, again)
                Box(Modifier.weight(1f)) { MixedFeed(chosen.shown, list, name) }
            }
        }
    }
}

/** Town tapped again: to the bottom, where the newest message is. */
@Composable
private fun ToNewest(list: LazyListState, again: Int) {
    val opened = remember { again }
    LaunchedEffect(again) { if (again != opened) list.animateScrollToItem(0) }
}

/** A channel's chip; of several communities one for a name. [news]: something unread there, in one of them. */
private class TownChip(val id: String, val label: String, val news: Boolean)

/** One community: every channel, in its order. Several: the names of the channels something was said in, community after community. */
@Composable
private fun chipsOf(chosen: Chosen): List<TownChip> {
    val out = LinkedHashMap<String, TownChip>()
    for (a in chosen.shown) key(a.id) {
        val read by a.session.readState.collectAsState()
        val now = a.session.now()
        val here = remember(a.world, read, chosen.mixed) {
            a.world.townFeedChannels().filter { !chosen.mixed || a.world.messages(it.id).isNotEmpty() }
                .map { TownChip(if (chosen.mixed) channelWord(it) else it.id, channelWord(it), Unread.channel(a.world, read, it.id, now) > 0) }
        }
        for (x in here) out[x.id] = TownChip(x.id, x.label, x.news || out[x.id]?.news == true)
    }
    return out.values.toList()
}

@Composable
private fun ChannelChips(chips: List<TownChip>, on: String?, onPick: (String?) -> Unit, onAll: () -> Unit) = ChipsLine(Modifier.testTag("town-chips")) {
    PlaceChip("All", on == null, "town-chip-all") { onPick(null) }
    for (x in chips) key(x.id) { PlaceChip(x.label, on == x.id, "town-chip-" + x.id, news = x.news) { onPick(x.id) } }
    PlaceChip("All channels ›", false, "town-all-channels", onClick = onAll)
}

/** The messages, newest at the bottom; older ones come as one scrolls up. A tap opens the thread, a hold the message's menu. */
@Composable
private fun MixedFeed(accounts: List<OpenAccount>, list: LazyListState, only: String? = null) {
    var many by rememberSaveable { mutableIntStateOf(PAGE) }
    val mixed = accounts.size > 1
    val said = remember(accounts.map { it.world }, many, only) {
        accounts.flatMap { a -> a.world.townFeed(a.world.townFeedChannels().filter { only == null || channelWord(it) == only }, many).map { Said(a, it) } }.sortedWith(compareBy<Said> { it.x.m.at }.thenBy { it.key }).takeLast(many)
    }
    val rows = said.asReversed()
    val chats = remember { HashMap<String, ChatState>() }
    fun chat(s: Said) = chats.getOrPut(s.a.id + "/" + s.x.channel.id) { ChatState(s.x.channel.id) }
    val nearOldest by remember(list) { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 10 } }
    LaunchedEffect(nearOldest, rows.size) { if (nearOldest && rows.size >= many) many += PAGE }
    ReadWhatShows(accounts, rows, list, covered = { chats.values.any { it.acting != null || it.deleting != null || it.deletingOthers != null || it.newTodo || it.viewer != null } })
    // the system is told when Town can be read ("Fully drawn"), as Android measures a start
    androidx.activity.compose.ReportDrawnWhen { rows.isNotEmpty() }
    if (rows.isEmpty()) { EmptyState("Nothing said here yet."); return }
    LazyColumn(Modifier.fillMaxSize().testTag("town-feed"), state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
        items(rows.size, key = { rows[it].key }, contentType = { "said" }) { i ->
            val s = rows[i]
            val older = rows.getOrNull(i + 1)
            Column(Modifier.fillMaxWidth()) {
                if (older == null || s.a.world.dayOf(older.x.m.at) != s.a.world.dayOf(s.x.m.at)) DaySeparator(ChatFormat.day(s.a.world, s.x.m.at, s.a.session.now()))
                else if (older != null) Hairline()
                InAccount(s.a, mixed) { SaidRow(s, chat(s), mixed) }
            }
        }
    }
    for (s in rows.distinctBy { it.a.id + "/" + it.x.channel.id }) key(s.a.id, s.x.channel.id) { InAccount(s.a) { TownSheets(s.a, chat(s)) } }
}

@Composable
private fun SaidRow(s: Said, chat: ChatState, mixed: Boolean) {
    val g = s.x.channel
    val m = s.x.m
    val open = { s.a.nav.go(Routes.thread(g.id, m.id)) }
    MessageRow(
        g.id, m, true, chat, modifier = Modifier.testTag("town-said"), announcement = s.a.world.isAnnouncement(m, g), thread = s.a.world.threadsOf(g.id)[m.id],
        onToggleThread = open, onOpenThread = open, where = listOfNotNull(s.a.community.takeIf { mixed }, channelWord(g)).joinToString(" · "),
    )
    Spacer(Modifier.height(8.dp))
}

/** A message's menu and what it leads to, as in its channel; editing happens there. */
@Composable
private fun TownSheets(a: OpenAccount, chat: ChatState) {
    MessageSheets(
        chat.groupId, chat,
        onReply = { m -> a.nav.go(Routes.thread(chat.groupId, m.id)) }, onOpenThread = { m -> a.nav.go(Routes.thread(chat.groupId, m.id)) },
        onEdit = { m -> EditRequest.pending = chat.groupId to m; a.nav.openChannel(chat.groupId) },
    )
    if (chat.newTodo) {
        val close = { chat.newTodo = false; chat.todoText = ""; chat.todoFrom = null }
        BelfrySheet(onDismiss = close, title = "New to-do") { NewTodoContent(chat.groupId, onDone = close, initial = chat.todoText, from = chat.todoFrom) }
    }
    chat.viewer?.let { ImageViewer(it) { chat.viewer = null } }
}

/**
 * Marks what stood on show, by the shared rule ([OnShow]): a channel up to the newest of its messages seen, never past one that
 * names me and wasn't. Four looks a second while the app is in front; a screen over the feed takes the feed away altogether.
 */
@Composable
private fun ReadWhatShows(accounts: List<OpenAccount>, rows: List<Said>, list: LazyListState, covered: () -> Boolean) {
    val front = rememberInFront()
    val now by rememberUpdatedState(rows.associateBy { it.key })
    val open by rememberUpdatedState(accounts.associateBy { it.id })
    val over by rememberUpdatedState(covered)
    val show = remember { OnShow() }
    LaunchedEffect(front, list) {
        var at = 0L // counted in looks: a second here is never less than a second
        while (true) {
            val info = list.layoutInfo
            val height = info.viewportEndOffset - info.viewportStartOffset
            val drawn = info.visibleItemsInfo.map { OnShow.Drawn(it.key.toString(), it.size, minOf(it.offset + it.size, info.viewportEndOffset) - maxOf(it.offset, info.viewportStartOffset)) }
            val fresh = show.look(at, front && !over(), height, drawn).mapNotNull { now[it] }
            for (x in fresh.distinctBy { it.a.id to it.x.channel.id }) {
                val a = open[x.a.id] ?: continue
                val seen = show.seen.mapNotNullTo(HashSet()) { k -> k.substringAfter(a.id + "/", "").ifEmpty { null } }
                OnShow.mark(a.world, a.session.readState.value, x.x.channel.id, seen, a.session.now())?.let { a.session.markChannelReadUpTo(x.x.channel.id, it) }
            }
            if (!front) break // the timers were dropped; a new look starts when the app is back
            delay(LOOK_MS)
            at += LOOK_MS
        }
    }
}
