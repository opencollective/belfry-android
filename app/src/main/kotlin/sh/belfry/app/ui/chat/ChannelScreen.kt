package sh.belfry.app.ui.chat

import sh.belfry.app.ui.kit.onTapThrough
import sh.belfry.core.model.conflicts
import sh.belfry.core.model.runs
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import sh.belfry.app.ui.kit.TodoTextField
import sh.belfry.core.model.TodoLimit
import androidx.activity.compose.BackHandler
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.rememberNameLoading
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.ComposerDraft
import sh.belfry.core.model.FormDrafts
import sh.belfry.app.ui.kit.Keep
import sh.belfry.app.ui.kit.rememberFormDraft
import sh.belfry.core.model.pinned
import sh.belfry.core.model.todosBySource
import sh.belfry.core.model.agentOwner
import sh.belfry.core.model.unsubstituteChannels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import sh.belfry.core.model.World
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.cards.ChannelBars
import sh.belfry.core.model.readOnlyClosed
import sh.belfry.core.model.needsJoinBar
import sh.belfry.app.ui.cards.EventHandoff
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Banner
import sh.belfry.app.ui.kit.BannerKind
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.DaySeparator
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.OneHeader
import sh.belfry.app.ui.kit.OnePulled
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.SaveAccountBar
import sh.belfry.app.ui.people.GuestBar
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.FeedItem
import sh.belfry.core.model.expensePlace
import sh.belfry.core.model.FeedRow
import sh.belfry.core.model.feedRowsWithPreviews
import sh.belfry.core.model.Mentions
import sh.belfry.core.model.Message
import sh.belfry.core.model.Topics
import sh.belfry.core.model.isDeletedGroup
import sh.belfry.core.model.isLocked
import androidx.compose.ui.text.style.TextOverflow
import sh.belfry.app.ui.kit.Avatar

/**
 * A channel: its one-shape header (☰ or ‹ · name over one icon row · the bell; tapped or dragged
 * down, [ChannelMenu] over the feed), the feed anchored at the bottom with its activity previews,
 * and the composer. [focusMessage] scrolls to a message and
 * highlights it briefly (search results, links); [onFocusDone] is called once it did.
 */
@Composable
fun ChannelScreen(
    groupId: String,
    modifier: Modifier = Modifier,
    /** The back arrow, to what it was opened over. */
    onBack: (() -> Unit)? = null,
    /** Inside another screen (an event's Chat tab): no header of its own. */
    embedded: Boolean = false,
    /** Embedded with nothing said yet: what stands there instead of "… is new · Invite people" (an event's short menu). */
    emptyContent: (@Composable () -> Unit)? = null,
    focusMessage: String? = null,
    onFocusDone: () -> Unit = {},
    /** Bumped by a second tap on Town: scroll to the newest message. */
    newestTick: Int = 0,
    chat: ChatState = rememberChatState(groupId),
    composer: ComposerState = rememberComposerState(groupId),
    /** A large screen: threads open beside the channel instead of on their own screen. */
    onOpenThread: ((rootId: String) -> Unit)? = null,
    /** A proposal's chat: the level its header opens at (round 6: half; from a proposal's card: full). */
    proposalStart: sh.belfry.app.ui.cards.EventLevel = sh.belfry.app.ui.cards.EventLevel.HALF,
    /**
     * Town (docs/panes.md): this feed stands in place of the channel's own; the field under it is still this channel's, with
     * everything it can. The channel is then not read by being "open": the feed says what stood on show.
     */
    feed: (@Composable () -> Unit)? = null,
    /** What the field is called then ("Town square"); null = the channel's name. */
    fieldName: String? = null,
    /** Something of mine just went out from the field. */
    onSent: () -> Unit = {},
    /** Read only for now (an event I haven't answered): no field, and nothing in its place. */
    readOnlyHere: Boolean = false,
    /** The field's own draft, when another field writes in this channel too (an event's Updates beside its Chat). */
    draftOf: String = ComposerDraft.channel(groupId),
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val openThread: (String) -> Unit = { id -> if (onOpenThread != null) onOpenThread(id) else nav.go(Routes.thread(groupId, id)) }
    val status = LocalStatus.current
    val dms = LocalDms.current
    val g = world.group(groupId)
    val admin = world.runs(g)
    val now = session.now()
    if (world.isDeletedGroup(groupId)) {
        GroupGone(onBack)
        return
    }
    // guest mode (SPEC 19.26): reading only; the composer's place says so, with Join
    val guestInfo by session.guest.collectAsState()
    val guestReading = guestInfo?.reading == true
    // a topic reached through a card (SPEC 19.77): the one place where a reading guest has a composer
    val guestTopic = sh.belfry.core.model.GuestTopic.here(guestReading, guestInfo?.channel, guestInfo?.card, groupId) && !world.isLocked(groupId)

    if (!embedded) androidx.compose.runtime.DisposableEffect(groupId) {
        sh.belfry.app.push.AndroidPush.channelShown(session.accountId, groupId)
        onDispose { sh.belfry.app.push.AndroidPush.channelGone(session.accountId, groupId) }
    }
    LaunchedEffect(groupId, g != null) { if (g != null && feed == null) session.markSeen(groupId) }
    // a new event made from this channel's ＋: its URL waits in the composer, ready to send
    val handed = EventHandoff.pending
    LaunchedEffect(handed, groupId) {
        EventHandoff.take(groupId)?.let { url ->
            val t = composer.value.text.trimEnd()
            composer.set((if (t.isEmpty()) "" else "$t ") + url + " ", composer.picked.toList())
            composer.focus?.invoke()
        }
    }

    val openRoots = chat.openThreads.keys.filter { !it.startsWith("act:") }.toSet()
    // The feed is drawn from the snapshot it was last drawn from until something its rows show
    // changes (World.feedKey): a message arriving in another channel redraws nothing here.
    val feedWorld = rememberFeedWorld(world, groupId)
    val feedNow = now - now % 60
    // format 3, a private group (SPEC 19.88): who joined, was removed, can read from here or no longer can
    val encLines = remember(feedWorld, groupId) { sh.belfry.app.ui.people.groupFeedLines(session, feedWorld, groupId) }
    // CH-85: four or more similar activity lines in a row by one author are one line (core ActivityRuns)
    val rows = remember(feedWorld, groupId, chat.topic, openRoots, encLines) { sh.belfry.core.model.ActivityRuns.fold(feedWorld.feedRowsWithPreviews(groupId, chat.topic, openRoots, encLines)) }
    // which runs are open while the channel shows (folded again once it is left) and the activity line held
    val activityLines = rememberActivityLines(groupId)
    val threads = feedWorld.threadsOf(groupId)
    val reversed = rows.asReversed()
    val list = rememberLazyListState()
    // UI-99: the pull-down menu stays open across a screen pushed from it (the screen's ChatState is made anew on return)
    var lineKept by androidx.compose.runtime.saveable.rememberSaveable(groupId) { mutableStateOf(false) }
    LaunchedEffect(chat) {
        if (lineKept) chat.pullLine()
        snapshotFlow { chat.lineOpen }.collect { lineKept = it }
    }
    // a tap on the open main channel goes to its newest (newestTick); coming back to the channel does not
    var tickSeen by androidx.compose.runtime.saveable.rememberSaveable(groupId) { mutableStateOf(newestTick) }
    var highlight by remember { mutableStateOf<String?>(null) }

    val rawFocus = focusMessage ?: chat.focus
    // SPEC 19.88: a push names a private group's outer 8572; resolve reactively once decrypted
    val focus = remember(rawFocus, world) { rawFocus?.let { session.messageIdFor(it) } }
    // a message link to something not shown here (deleted, unknown, not readable): a grey line (canvas channels/message-link)
    var unavailable by remember(focusMessage) { mutableStateOf(false) }
    val rowsNow by androidx.compose.runtime.rememberUpdatedState(reversed)
    val worldNow by androidx.compose.runtime.rememberUpdatedState(world)
    val focusNow by androidx.compose.runtime.rememberUpdatedState(focus)
    LaunchedEffect(focusMessage) {
        if (focusMessage == null) return@LaunchedEffect
        // Give cold-start relay catch-up + decryption time to arrive; demo mode stays at 3 s
        delay(if (session.localOnly) 3_000L else 12_000L)
        val target = focusNow ?: focusMessage
        if (sh.belfry.core.model.ActivityRuns.indexOf(rowsNow, target) < 0 && worldNow.replyRoot(groupId, target) == null) { unavailable = true; onFocusDone() }
    }
    // it stays at the top until the feed is scrolled
    LaunchedEffect(unavailable) { if (unavailable) { snapshotFlow { list.isScrollInProgress }.first { it }; unavailable = false } }
    LaunchedEffect(focus, rows.size) {
        if (focus != null) {
            // an activity line's link may name its event, or a line inside a folded run (opened to show it)
            val i = sh.belfry.core.model.ActivityRuns.indexOf(reversed, focus)
            sh.belfry.core.model.ActivityRuns.runOf(reversed, focus)?.let { activityLines.open[it.key] = true }
            // a thread reply: its thread, the reply centred and flashed
            val root = if (i < 0) world.replyRoot(groupId, focus) else null
            if (root != null) {
                if (focusMessage != null) onFocusDone()
                chat.focus = null
                if (onOpenThread != null) onOpenThread(root) else nav.go(Routes.thread(groupId, root, focus))
            } else if (i >= 0) {
                unavailable = false
                list.scrollToItem(i)
                highlight = focus
                if (focusMessage != null) onFocusDone()
                chat.focus = null
                delay(1800)
                highlight = null
            }
        }
    }
    LaunchedEffect(newestTick) { if (newestTick > tickSeen && rows.isNotEmpty()) { tickSeen = newestTick; list.animateScrollToItem(0) } }
    // What I just wrote shows at once: go to the end.
    val lastKey = rows.lastOrNull()?.item?.key
    LaunchedEffect(lastKey) {
        val last = rows.lastOrNull()?.item
        if (last is FeedItem.Msg && last.m.pubkey == world.me && world.isPending(last.m.id) && focus == null) list.scrollToItem(0)
    }

    // Read state (SPEC 19.27): on screen, app in the foreground, at the newest message → read up to it.
    val showing = sh.belfry.app.ui.kit.rememberReading()
    val atNewest by remember(list) { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex == 0 } }
    val newest = sh.belfry.core.read.Unread.channelMark(world, groupId)
    LaunchedEffect(groupId, showing, atNewest, newest) { if (feed == null && showing && atNewest && newest != null) session.markChannelRead(groupId) }

    // the channel's address as the belfry says (SPEC 19.60): once a session, kept; shown and answered from
    LaunchedEffect(groupId) { if (!groupId.startsWith("ev-") && !groupId.startsWith("prop-")) try { session.mailAlias.info(groupId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }
    BackHandler(enabled = chat.lineOpen) { chat.pushLine() }
    // what was typed as a message goes along; closed without saving it is back in the field, its mentions too
    val takeText: () -> Unit = {
        val text = composer.value.text
        val picks = composer.picked.toList()
        val chans = composer.pickedChannels.toList()
        chat.giveBack = { said -> if (composer.value.text.isBlank()) composer.set(said ?: text, picks, chans) }
        composer.clear()
    }
    val toExpense: (sh.belfry.core.model.Expenses.Type) -> Unit = {
        // (with a picture attached the message stays where it is)
        val along = chat.expense == null && composer.photos.isEmpty()
        chat.expenseTitle = if (along) composer.value.text.trim().replace(Regex("\\s+"), " ").take(sh.belfry.core.model.Expenses.TITLE_MAX - 12) else ""
        if (along) takeText()
        chat.expense = it
    }

    // a tap in the feed or the menu under the bar opened: the keyboard goes and a new expense is put away, what is in it kept (Xavier, 29 Dec 2026)
    val expenseInput = remember(groupId) { sh.belfry.app.ui.expenses.ExpenseInput() }
    val keyboard = androidx.compose.ui.platform.LocalFocusManager.current
    val putAway: () -> Unit = { if (chat.openThreads.isEmpty()) keyboard.clearFocus(); if (chat.expense != null && !expenseInput.sending) { chat.expense = null; chat.handBack() } }
    LaunchedEffect(chat.lineOpen) { if (chat.lineOpen) putAway() }

    val pinnedIds = remember(world, groupId) { world.pinned(groupId).map { it.id }.toSet() }
    val todos = remember(world, groupId) { world.todosBySource(groupId) }
    // A message right after one that is still queued or was refused starts its own block, so the
    // "Waiting for the connection…" / "Not sent" line never sits between two texts of one block.
    val afterPending = remember(rows, world) {
        val out = HashSet<String>()
        for (i in 1 until rows.size) {
            val prev = rows[i - 1].item
            val cur = rows[i].item
            if (prev is FeedItem.Msg && cur is FeedItem.Msg && world.isPending(prev.m.id)) out.add(cur.key)
        }
        out
    }

    Column(modifier.fillMaxSize().background(c.bg).imePadding()) {
        // one-shape header (docs/one-shape.md 2): the name, one icon row, the bell; tap or drag for the rest
        val writers = if (embedded) emptyList<String>() else channelWriters(groupId)
        if (!embedded) OneHeader(
            title = g?.name ?: "Channel", // never the id (SPEC 19.39)
            // who writes here, in blue, in place of the counts (board messages/writing-channel)
            items = when {
                g == null -> emptyList()
                writers.isNotEmpty() -> writingItems(sh.belfry.core.typing.Typing.writing(writers.map { world.displayName(it) }).orEmpty())
                else -> channelRowItems(world, groupId, now)
            },
            onPull = { chat.pullLine() },
            onPush = { chat.closeLine() },
            pulled = chat.lineOpen,
            pullLabel = if (chat.lineOpen) "Close the channel summary" else "Open the channel summary",
            navigation = onBack?.let { back -> { BackButton(back) } },
            // nothing at the top right but the bell (search is a row of the pull-down)
            arrow = g != null,
            leading = if (g?.isPod == true) ({ sh.belfry.app.ui.kit.PodShape(g.members.size, size = 20.dp, color = c.text) }) else null,
            titleMark = run {
                val failed = g != null && world.failedSettings(groupId).isNotEmpty()
                val clash = g != null && !failed && world.conflicts(groupId).isNotEmpty()
                // SPEC 19.88: a private group's lock (encrypted/group) opens Who can read this
                val lock = g != null && session.enc3View?.groupPrivate(groupId) == true
                if (!failed && !clash && !lock) null else ({
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (lock) sh.belfry.app.ui.people.GroupLock(groupId)
                        if (failed) SettingsFailedMark(groupId) else if (clash) sh.belfry.app.ui.people.ConflictMark(groupId)
                    }
                })
            },
            titleLoading = g != null && rememberNameLoading(g.named),
        )
        if (g != null && g.archived) ArchivedBar(g)
        status.banner?.let { Banner(it, kind = BannerKind.Warning) }
        if (!embedded) ChannelBars(groupId)
        // a proposal's chat: the proposal on top (round 6, SPEC 19.42); the keyboard folds it
        val proposal = if (!embedded && g?.isProposal == true) world.proposalFor(groupId) else null
        var pLevel by androidx.compose.runtime.saveable.rememberSaveable(groupId) { mutableStateOf(proposalStart) }
        var pTab by remember(groupId) { mutableStateOf(sh.belfry.app.ui.cards.ProposalTab.CHAT) }
        val imeOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (proposal != null) {
            sh.belfry.app.ui.cards.ProposalTop(proposal, if (imeOpen) sh.belfry.app.ui.cards.EventLevel.UP else pLevel) { pLevel = it }
            val tabs = sh.belfry.app.ui.cards.proposalTabs(world, proposal)
            if (pTab !in tabs) pTab = sh.belfry.app.ui.cards.ProposalTab.CHAT
            sh.belfry.app.ui.cards.ProposalTabsRow(tabs, pTab) { pTab = it }
            Hairline()
        }

        Box(Modifier.weight(1f).fillMaxWidth().onTapThrough(putAway).testTag("channel-feed")) {
            if (proposal != null && pTab == sh.belfry.app.ui.cards.ProposalTab.VERSIONS) {
                sh.belfry.app.ui.cards.ProposalVersionsPane(proposal) { pLevel = sh.belfry.app.ui.cards.EventLevel.FULL }
            } else if (proposal != null && pTab == sh.belfry.app.ui.cards.ProposalTab.VOTES) {
                sh.belfry.app.ui.cards.ProposalVotesPane(proposal)
            } else if (feed != null) {
                feed()
            } else if (rows.isEmpty()) {
                // sealed messages wait here (GroupWaitingLine says so, under this): never "No messages yet"
                val sealedHere = (session.hostApplications || !sh.belfry.core.model.AppGroups.isAppGroup(groupId)) && session.enc3View?.groupWaiting(groupId)?.let { (a, b) -> a + b > 0 } == true
                if (sealedHere) {
                    androidx.compose.foundation.layout.Spacer(Modifier.fillMaxSize())
                } else if (chat.topic != null) {
                    EmptyState("Nothing here yet", text = if (chat.topic == Topics.ANNOUNCE && g?.isEvent == true) sh.belfry.core.model.EventPage.NO_UPDATES else if (chat.topic == Topics.ANNOUNCE) "No announcements in this channel." else "No messages in #${chat.topic}.")
                } else if (guestReading) {
                    EmptyState("No messages here yet.", icon = BelfryIcons.Hash)
                } else if (emptyContent != null) {
                    emptyContent()
                } else if (sh.belfry.core.model.AppGroups.isAppGroup(groupId)) {
                    // EV-96: what it is for is said at the top (AppGroupContext); no Invite people here
                    EmptyState(sh.belfry.core.model.AppGroupWords.EMPTY, icon = BelfryIcons.Users)
                } else {
                    EmptyState(
                        "${g?.name ?: "This channel"} is new",
                        text = "No messages yet. Bring the people who belong here, then say hi.",
                        icon = BelfryIcons.Hash,
                        action = { BusyButton("Invite people", onClick = { nav.go(Routes.invite(groupId)) }, kind = ButtonKind.Ghost, icon = BelfryIcons.Users, small = true) },
                    )
                }
            } else {
                if (unavailable) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp).testTag("message-unavailable"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(BelfryIcons.Lock, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("This message isn't available", fontSize = 15.sp, color = c.text)
                    }
                }
                CompositionLocalProvider(LocalWorld provides feedWorld) {
                    LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + TYPING_ROOM)) {
                        items(reversed, key = { it.item.key }, contentType = { it.item::class }) { row ->
                            FeedRowView(groupId, row, chat, threads[row.item.key], highlight == row.item.key, feedNow, row.item.key in afterPending, row.item.key in pinnedIds, todos[row.item.key], openThread, activityLines)
                        }
                    }
                }
            }
            // the header pulled down, over the feed: about and pins, then the rows (each pushes its screen)
            if (g != null) OnePulled(chat.lineOpen, onClose = { chat.closeLine() }) {
                ChannelMenu(groupId, now)
            }
        }

        // canvas v110 messages/typing-channel: drawn over the feed's bottom, the feed doesn't move
        ChannelTyping(groupId)
        WatchReceipts(groupId)
        // a recording that runs, or one that was not posted (the web's RecordingBar)
        RecordingBar(groupId)
        SaveAccountBar(session)
        // SPEC 19.88: a private group's messages that wait here (opening, or no copy for this device)
        sh.belfry.app.ui.people.GroupWaitingLine(groupId)
        val privateHere = session.privateNow(groupId)
        sh.belfry.app.ui.kit.PrivateOnScreen(privateHere) // MSG-105: a dead socket found sooner in a private group
        // §25: a guest's session can't take part in a private group; one I was removed from reads only
        val privateGuest = privateHere && !guestReading && (guestInfo != null || world.amGuest)
        val removedHere = g != null && g.isPrivate && world.me !in g.members && world.me !in g.admins && !guestReading
        if (guestTopic) sh.belfry.app.ui.people.GuestTopicComposer(groupId) else if (guestReading) GuestBar(groupId)
        else if (privateGuest) sh.belfry.app.ui.people.PrivateGuestBar() else if (removedHere) sh.belfry.app.ui.people.RemovedFromGroupBar()
        // a group I'm not in; a closed channel I'm not in and don't run (round 6, SPEC 19.41): Join / Ask to join where the composer would be
        else if (!embedded && sh.belfry.app.ui.cards.answersOnWeb(groupId)) sh.belfry.app.ui.cards.AnswerOnWebBar(groupId)
        else if (g != null && !embedded && world.needsJoinBar(g)) sh.belfry.app.ui.cards.JoinBar(g)
        val readOnly = readOnlyHere || guestReading || privateGuest || removedHere || (g != null && world.readOnlyClosed(g)) || world.isLocked(groupId)
        val editing = chat.editing
        // Posts (SPEC 19.60): with Messages and Threads off, the composer's plain send is replaced
        // by the kinds that are on (#proposals, #events, #bookings: web 2026-11-11)
        val page = world.webPage(g)
        val accepts = page?.accepts ?: sh.belfry.core.model.ChannelPosts.ALL
        val kinds = if (sh.belfry.core.model.ChannelPosts.plainSend(accepts) || privateHere) emptyList() // §26: not in a private group yet
            else listOf(sh.belfry.core.model.PostKind.EVENT, sh.belfry.core.model.PostKind.PROPOSAL).filter { it in accepts }
        val only = kinds.singleOrNull()?.key
        val isPub = page?.on == true && page.visibility == "public"
        if (!readOnly && kinds.isNotEmpty()) {
            Hairline()
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        only == null -> if (isPub) "Public: anyone on the web sees what is posted." else "Events and proposals only."
                        only == "proposal" && isPub -> "Public proposals: anyone on the web sees them."
                        only == "proposal" -> "Members only: proposals to discuss and vote on."
                        isPub -> "Public: anyone on the web sees these events."
                        else -> "Members only: internal bookings."
                    },
                    fontSize = 13.sp, color = c.muted, modifier = Modifier.weight(1f),
                )
                for (k in kinds) {
                    Spacer(Modifier.width(8.dp))
                    BusyButton(
                        if (k == sh.belfry.core.model.PostKind.PROPOSAL) "New proposal" else "New event",
                        onClick = { nav.go(if (k == sh.belfry.core.model.PostKind.PROPOSAL) Routes.createProposal(groupId) else Routes.createEvent(groupId)) },
                        small = true, modifier = Modifier.testTag("post-${k.key}"),
                    )
                }
            }
        }
        // Navigation v2: a channel not in my menu is a preview (nav2/channel-preview)
        if (!readOnly && !embedded) sh.belfry.app.ui.shell.PreviewBar(groupId)
        if (!readOnly && kinds.isEmpty() && (chat.topic != Topics.ANNOUNCE || admin)) {
            val purse = if (chat.expense == null) null else world.expensePlace(groupId)?.takeIf { it.mayAdd }
            val money = chat.expense
            if (money != null && purse != null) sh.belfry.app.ui.expenses.QuickExpense(purse, expenseInput, money, onType = { chat.expense = it }, onPlus = { chat.plusOpen = true }, onClose = { chat.expense = null; chat.handBack() }, onDone = { chat.expense = null; chat.giveBack = null; onSent() }, title = chat.expenseTitle, onMessage = { chat.expense = null; chat.handBack(it) }, modifier = Modifier.navigationBarsPadding())
            else {
            if (editing != null) EditingBar(onCancel = { chat.editing = null; composer.clear() })
            Composer(
                composer,
                placeholder = when {
                    editing != null -> "Edit your message"
                    composer.announce || chat.topic == Topics.ANNOUNCE -> "Announcement"
                    chat.topic != null -> "Message #${chat.topic}"
                    sh.belfry.core.model.PostKind.MESSAGE !in accepts -> "Start a thread"
                    fieldName != null -> "Message $fieldName"
                    else -> "Message " + (g?.let { if (it.type == sh.belfry.core.model.ChannelType.CHANNEL) "#" + it.name else it.name } ?: "this channel")
                },
                onSend = { text, files, picked, announce ->
                    if (editing != null) {
                        session.editMessage(groupId, editing, text, picked)
                        // emptied while the edit is still open: the draft keeper is paused then, so
                        // the emptied box is not taken for an emptied draft, and the channel's own
                        // draft comes back once the edit is over
                        composer.clear()
                        chat.editing = null
                    } else {
                        val topic = chat.topic?.takeIf { it != Topics.ANNOUNCE }
                        session.postMessage(groupId, text, files, topic, admin && (announce || chat.topic == Topics.ANNOUNCE), picked, preview = composer.previewTags(world.ctx.domain, session.community.blossom))
                        onSent()
                    }
                },
                modifier = Modifier.navigationBarsPadding(),
                draftKey = draftOf,
                draftPaused = { chat.editing != null },
                linkPreview = if (editing == null) session.previewModeForGroup(groupId) else null,
                photos = editing == null,
                onPlus = if (editing == null) ({ chat.plusOpen = true }) else null,
                groupId = groupId,
                publicIn = groupId,
                onInvite = { pk -> inviteSaid(session.inviteMember(groupId, pk)) },
                typingPlace = sh.belfry.core.typing.TypingPlace.channel(groupId),
                onRecord = if (editing == null) ({ chat.recorderOpen = true }) else null,
                chip = if (editing != null || g == null) null else ComposerChip("Message", placeWord(g), buildList {
                    if (composer.photos.isNotEmpty() || composer.loadingPhotos > 0) return@buildList // (an attached picture has nowhere to go there)
                    add("To-do" to { chat.todoText = composer.value.text; takeText(); chat.newTodo = true })
                    if (world.expensePlace(groupId)?.mayAdd == true) for (t in sh.belfry.core.model.Expenses.Type.entries) add(sh.belfry.core.model.ExpenseWords.kind(t) to { toExpense(t) })
                }),
            )
            }
        } else if (!guestReading) {
            Spacer(Modifier.navigationBarsPadding())
        }
    }

    val startEdit: (Message) -> Unit = { m ->
        val (named, chans) = world.unsubstituteChannels(m.text)
        val (text, picks) = Mentions.unsubstitute(named) { world.realName(it) }
        chat.editing = m
        composer.set(text, picks, chans)
        composer.focus?.invoke()
    }
    // "Edit" chosen on a message of Town's feed: its channel opens on it, in the field
    LaunchedEffect(groupId) { EditRequest.pending?.takeIf { it.first == groupId && feed == null }?.let { EditRequest.pending = null; startEdit(it.second) } }
    MessageSheets(
        groupId, chat,
        onReply = { m -> openThread(m.id) },
        onOpenThread = { m -> openThread(m.id) },
        onEdit = startEdit,
    )
    // CH-86: holding an activity line; its Reply is a message here, naming the line's author
    ActivityLineSheet(groupId, activityLines) { l ->
        val t = composer.value.text.trimEnd()
        if (l.who != world.me) {
            val name = world.displayName(l.who)
            composer.set((if (t.isEmpty()) "" else "$t ") + "@$name ", composer.picked.toList() + (name to l.who), composer.pickedChannels.toList())
        }
        composer.focus?.invoke()
    }
    if (chat.plusOpen) PlusSheet(groupId, admin, composer, onClose = { chat.plusOpen = false }, onTodo = { chat.newTodo = true }, onRecord = { chat.recorderOpen = true }, onExpense = toExpense)
    if (chat.recorderOpen) RecorderSheet(groupId, onClose = { chat.recorderOpen = false })
    if (chat.newTodo) {
        val close = { chat.newTodo = false; chat.todoText = ""; chat.todoFrom = null }
        BelfrySheet(onDismiss = { close(); chat.handBack() }, title = "New to-do") { NewTodoContent(groupId, onDone = { close(); chat.giveBack = null }, initial = chat.todoText, from = chat.todoFrom) }
    }
    chat.viewer?.let { ImageViewer(it) { chat.viewer = null } }
}

@Composable
private fun FeedRowView(groupId: String, row: FeedRow, chat: ChatState, thread: sh.belfry.core.model.ThreadInfo?, highlight: Boolean, now: Long, ownBlock: Boolean, pinned: Boolean, todo: Task?, openThread: (String) -> Unit, lines: ActivityLinesState) {
    val world = LocalWorld.current
    Column(Modifier.fillMaxWidth()) {
        if (row.newDay) DaySeparator(ChatFormat.day(world, row.item.at, now))
        when (val item = row.item) {
            is FeedItem.Msg -> {
                val m = item.m
                // an event's chat: a host's "invited" line is a system line, not a message (SPEC 19.65)
                val invited = world.calEventFor(groupId)?.let { sh.belfry.core.model.EventInvites.invitedBy(world, it, m.ev) }
                if (invited != null) { sh.belfry.app.ui.cards.InvitedLine(m.pubkey, invited, m.at); return@Column }
                // a printed card's first line, signed by the groups key: an activity line in our words (SPEC 19.75)
                world.cardLine(groupId, m)?.let { (who, line) -> sh.belfry.app.ui.cards.CardStartedLine(who, line, m.at); return@Column }
                val open = chat.openThreads.containsKey(m.id)
                MessageRow(
                    groupId, m, row.first || ownBlock, chat,
                    announcement = row.announcement, highlight = highlight, thread = thread, threadOpen = open,
                    onToggleThread = { openThread(m.id) }, // no replies unfolded in the channel (web 2026-11-11)
                    onOpenThread = { openThread(m.id) },
                    pinned = pinned, todo = todo,
                )
                if (open) {
                    InlineThread(groupId, m, chat, focus = chat.openThreads[m.id] == true, onHide = { chat.openThreads.remove(m.id) }, onOpen = { openThread(m.id) })
                }
            }
            is FeedItem.Join -> GuestJoinRow(item.j)
            is FeedItem.BelfryJoined -> BelfryJoinRow(item.j)
            // the iPhone's swipes on a thread row (Xavier 2026-12-08): the swipe row owns the tap and the long press
            is FeedItem.MailThread -> MailSwipeRow(groupId, item.t, onOpen = { openThread(item.t.id) }) {
                MailThreadRow(item.t, privateGroup = LocalSession.current.enc3View?.groupPrivate(groupId) == true, tappable = false) { openThread(item.t.id) }
            }
            is FeedItem.Preview -> ActivityPreviewRow(groupId, item.p, now, lines = lines)
            is FeedItem.Run -> ActivityRunRow(groupId, item, lines)
            is FeedItem.Joins -> JoinsRunRow(item, lines) { j ->
                if (j is FeedItem.Join) GuestJoinRow(j.j) else if (j is FeedItem.BelfryJoined) BelfryJoinRow(j.j)
            }
            is FeedItem.Answer -> sh.belfry.app.ui.cards.AnswerLine(item)
            is FeedItem.Money -> sh.belfry.app.ui.expenses.InPlace(groupId) { sh.belfry.app.ui.expenses.ExpenseCard(it, item.x) }
            is FeedItem.MoneySwitch -> Unit // (a private conversation's)
            is FeedItem.MoneyLine -> sh.belfry.app.ui.expenses.InPlace(groupId) { sh.belfry.app.ui.expenses.ExpenseLine(it, item) }
            is FeedItem.EncLine -> sh.belfry.app.ui.people.GroupLineRow(groupId, item.line)
            is FeedItem.Activity -> {
                val key = item.key
                val open = chat.openThreads.containsKey(key)
                // channels/reply-row (web aa4a9a5, as on iOS): the message it answers on one grey line
                // with an elbow (opens the thread), then the reply as a normal message with its own menu
                ReplyQuote(item.root, open) { openThread(item.root.id) }
                MessageRow(groupId, item.last, true, chat, onOpenThread = { openThread(item.root.id) })
                if (open) {
                    InlineThread(groupId, item.root, chat, focus = chat.openThreads[key] == true, onHide = { chat.openThreads.remove(key) }, onOpen = { openThread(item.root.id) })
                }
            }
        }
    }
}

/** "Priya Nair joined as a guest, invited by Lena": opens their profile. */
@Composable
private fun GuestJoinRow(j: sh.belfry.core.model.GuestJoin) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(BelfryIcons.User, contentDescription = null, tint = c.faint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            world.guestJoinLine(j).second, fontSize = 13.sp, color = c.muted,
            modifier = Modifier.weight(1f).clickable(role = Role.Button) { nav.go(Routes.profile(j.pubkey)) },
        )
        Text(ChatFormat.time(world, j.at), fontSize = 12.sp, color = c.faint)
    }
}

/** ＋ : what can be added to the conversation, as a Discord-style list. */
@Composable
private fun PlusSheet(groupId: String, admin: Boolean, composer: ComposerState, onClose: () -> Unit, onTodo: () -> Unit, onRecord: () -> Unit, onExpense: (sh.belfry.core.model.Expenses.Type) -> Unit) {
    val nav = LocalNav.current
    BelfrySheet(onDismiss = onClose) { PlusSheetContent(groupId, admin, composer, onClose, nav::go, onTodo, onRecord, onExpense) }
}

/**
 * The composer's ＋ (nav2/plus): Photos, File, Audio recording (and Announcement for admins), then
 * what can be made here, in the web's order. A message to someone is the Messages
 * place's ＋; a group, the ＋ on GROUPS in the menu.
 */
@Composable
fun PlusSheetContent(groupId: String, admin: Boolean, composer: ComposerState, onClose: () -> Unit, go: (String) -> Unit, onTodo: (() -> Unit)? = null, onRecord: (() -> Unit)? = null, onExpense: ((sh.belfry.core.model.Expenses.Type) -> Unit)? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    // the sheet stays open under the system picker, so the answer comes back here
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            try {
                val f = sh.belfry.app.ui.kit.readPickedFile(context, uri, sh.belfry.core.dm.DmFiles.MAX)
                if (f == null) composer.error = sh.belfry.core.dm.DmFiles.tooLarge(false)
                else session.postMessage(groupId, composer.outgoing(composer.value.text).trim(), listOf(sh.belfry.core.engine.NewAttachment(f.name, f.mime, f.bytes)), picked = composer.picked.toList()).also { composer.clear() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: sh.belfry.core.engine.ActionException) {
                composer.error = e.message
            } catch (e: Exception) {
                composer.error = "This file could not be read."
            } finally {
                reading = false
                onClose()
            }
        }
    }
    // Xavier, 2026-12-26: in a group a meeting, an event, a to-do; no announcement, no proposal
    val group = world.group(groupId)?.isPod == true
    ActionGroup {
        ActionRow("Photos", onClick = { onClose(); composer.pickPhotos?.invoke() }, icon = BelfryIcons.Image, sub = "Pictures from this device", modifier = Modifier.testTag("plus-photos"))
        ActionRow(
            "File", onClick = { if (!reading) pickFile.launch(arrayOf("*/*")) }, icon = MoreIcons.File, sub = "A document or a video", modifier = Modifier.testTag("plus-file"),
            enabled = !reading, trailing = if (reading) ({ sh.belfry.app.ui.kit.Spinner(size = 16.dp) }) else null,
        )
        if (onRecord != null) {
            ActionRow("Audio recording", onClick = { onClose(); onRecord() }, icon = MoreIcons.Mic, sub = "Kept on this device until it is sent", modifier = Modifier.testTag("plus-record"))
        }
        if (!world.amGuest) ActionRow("Drop-box link", onClick = { onClose(); go(Routes.drop(groupId)) }, icon = BelfryIcons.Link, sub = "A link anyone can send photos and files to", modifier = Modifier.testTag("plus-drop"))
    }
    // §26 (SPEC 19.88): events, meetings and proposals can't be made in a private group yet: said, not offered
    val noExtras = session.privateNow(groupId)
    val no = sh.belfry.core.model.GroupEncText.NO_EXTRAS
    Spacer(Modifier.height(12.dp))
    // the web's order (hand-over of 29 Dec 2026, picture 14)
    ActionGroup {
        if (admin && !group) ActionRow("Announcement", onClick = { onClose(); composer.announce = true; composer.focus?.invoke() }, icon = BelfryIcons.Megaphone, sub = "Stands out; followers get it by e-mail")
        if (onTodo != null) {
            ActionRow("To-do", onClick = { onClose(); onTodo() }, icon = MoreIcons.Todo, sub = "Something to get done, on the ${if (group) "group" else "channel"}'s list", modifier = Modifier.testTag("plus-todo"))
        }
        val here = if (onExpense == null) null else world.expensePlace(groupId)
        if (onExpense != null && here?.mayAdd == true) {
            ActionRow("Expense", onClick = { onClose(); onExpense(sh.belfry.core.model.Expenses.Type.EXPENSE) }, icon = MoreIcons.receipt(here.unit), sub = "Who paid, and who it was for", modifier = Modifier.testTag("plus-expense"))
            ActionRow("Transaction", onClick = { onClose(); onExpense(sh.belfry.core.model.Expenses.Type.TRANSFER) }, icon = MoreIcons.Swap, sub = "Somebody paid somebody back", modifier = Modifier.testTag("plus-transaction"))
        }
        // a meeting makes accounts and puts members in a chat: not for guests (as the web)
        if (!world.amGuest) {
            ActionRow("Meeting", onClick = { onClose(); go(Routes.createMeeting(groupId)) }, icon = BelfryIcons.Users, sub = if (noExtras) no else "Members only: a topic, people, a time", enabled = !noExtras, modifier = Modifier.testTag("plus-meeting"))
        }
        ActionRow("Event", onClick = { onClose(); go(Routes.createEvent(groupId)) }, icon = BelfryIcons.Calendar, sub = if (noExtras) no else null, enabled = !noExtras, modifier = Modifier.testTag("plus-event"))
        if (!group) ActionRow("Proposal", onClick = { onClose(); go(Routes.createProposal(groupId)) }, icon = BelfryIcons.Proposal, sub = if (noExtras) no else "A text to discuss and vote on", enabled = !noExtras, modifier = Modifier.testTag("plus-proposal"))
    }
}

/** The ＋ sheet inside a channel or mail thread: Photos, File, and Audio recording. */
@Composable
fun ThreadPlusSheet(groupId: String, root: sh.belfry.core.nostr.Event, composer: ComposerState, onClose: () -> Unit, onRecord: () -> Unit) {
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            try {
                val f = sh.belfry.app.ui.kit.readPickedFile(context, uri, sh.belfry.core.dm.DmFiles.MAX)
                if (f == null) composer.error = sh.belfry.core.dm.DmFiles.tooLarge(false)
                else session.replyInThread(groupId, root, composer.outgoing(composer.value.text).trim(), listOf(sh.belfry.core.engine.NewAttachment(f.name, f.mime, f.bytes)), picked = composer.picked.toList()).also { composer.clear() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: sh.belfry.core.engine.ActionException) {
                composer.error = e.message
            } catch (e: Exception) {
                composer.error = "This file could not be read."
            } finally {
                reading = false
                onClose()
            }
        }
    }
    BelfrySheet(onDismiss = onClose) {
        ActionGroup {
            ActionRow("Photos", onClick = { onClose(); composer.pickPhotos?.invoke() }, icon = BelfryIcons.Image, sub = "Pictures from this device", modifier = Modifier.testTag("plus-photos"))
            ActionRow(
                "File", onClick = { if (!reading) pickFile.launch(arrayOf("*/*")) }, icon = MoreIcons.File, sub = "A document or a video", modifier = Modifier.testTag("plus-file"),
                enabled = !reading, trailing = if (reading) ({ sh.belfry.app.ui.kit.Spinner(size = 16.dp) }) else null,
            )
            ActionRow("Audio recording", onClick = { onClose(); onRecord() }, icon = MoreIcons.Mic, sub = "Record here; kept on this device until it is posted", modifier = Modifier.testTag("plus-record"))
        }
    }
}

/**
 * The ＋ of a composer whose place has no recorder yet (UI-84: a to-do comment): Photos, then File, which SEND sends with the
 * composer's text and picks (like [ThreadPlusSheet]).
 */
@Composable
fun FilesPlusSheet(composer: ComposerState, onClose: () -> Unit, send: suspend (text: String, file: sh.belfry.core.engine.NewAttachment, picked: List<Pair<String, String>>) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            try {
                val f = sh.belfry.app.ui.kit.readPickedFile(context, uri, sh.belfry.core.dm.DmFiles.MAX)
                if (f == null) composer.error = sh.belfry.core.dm.DmFiles.tooLarge(false)
                else send(composer.outgoing(composer.value.text).trim(), sh.belfry.core.engine.NewAttachment(f.name, f.mime, f.bytes), composer.picked.toList()).also { composer.clear() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: sh.belfry.core.engine.ActionException) {
                composer.error = e.message
            } catch (e: Exception) {
                composer.error = "This file could not be read."
            } finally {
                reading = false
                onClose()
            }
        }
    }
    BelfrySheet(onDismiss = onClose) {
        ActionGroup {
            ActionRow("Photos", onClick = { onClose(); composer.pickPhotos?.invoke() }, icon = BelfryIcons.Image, sub = "Pictures from this device", modifier = Modifier.testTag("plus-photos"))
            ActionRow(
                "File", onClick = { if (!reading) pickFile.launch(arrayOf("*/*")) }, icon = MoreIcons.File, sub = "A document or a video", modifier = Modifier.testTag("plus-file"),
                enabled = !reading, trailing = if (reading) ({ sh.belfry.app.ui.kit.Spinner(size = 16.dp) }) else null,
            )
        }
    }
}

/** "New to-do": something to get done, on the channel's list; GROUP_ID null = Just me (CH-102, a personal to-do). */
@Composable
fun NewTodoContent(groupId: String?, onDone: () -> Unit, initial: String = "", from: String? = null) {
    val session = LocalSession.current
    var title by remember { mutableStateOf(initial) }
    // kept on this device until it is added (web 2026-11-11); a message turned into a to-do starts from its text
    val draft = rememberFormDraft(FormDrafts.todo(groupId ?: "just-me")) { kept -> if (initial.isEmpty()) title = kept["title"] ?: title }
    draft.Keep("title" to title)
    // never cut: past 300 the extra is tinted and Add is off (canvas todos/new-todo-limit)
    TodoTextField(title, { title = it }, label = "What needs doing?", placeholder = "e.g. Book the room for Friday", minLines = 3, autoFocus = true, modifier = Modifier.fillMaxWidth().testTag("todo-title"))
    Spacer(Modifier.height(12.dp))
    BusyButton(
        "Add to the list",
        onClick = {
            if (groupId == null) session.addPersonalTodo(title) else session.send(Actions.addTask(groupId, title.trim(), from))
            draft.clear()
            onDone()
        },
        modifier = Modifier.fillMaxWidth().testTag("todo-add-button"), enabled = TodoLimit.fits(title),
    )
    Spacer(Modifier.height(10.dp))
    Text(
        if (groupId == null) sh.belfry.core.model.PersonalTodos.HINT else (if (LocalWorld.current.group(groupId)?.isPrivate == true) "Everyone in the group sees it." else "Every member of ${LocalWorld.current.ctx.communityName.ifEmpty { "this belfry" }} can see it.") + " Anyone can take it or tick it off.",
        fontSize = 13.sp, color = Belfry.colors.muted, modifier = Modifier.testTag("todo-hint"),
    )
}


/**
 * The snapshot the feed is drawn from: the latest one whenever what the channel's rows show has
 * changed ([World.feedKey]), else the one it already has. The rows read it as `LocalWorld`.
 */
@Composable
private fun rememberFeedWorld(live: World, groupId: String): World {
    val key = live.feedKey(groupId)
    val held = remember(groupId) { arrayOf<Any>(live, key) }
    if (held[1] != key) { held[0] = live; held[1] = key }
    return held[0] as World
}

private val WS_CH = Regex("\\s+")

/** The answered message on one grey line: an elbow, its author's face and name, the start of its text. A tap opens the thread. */
@Composable
private fun ReplyQuote(root: Message, open: Boolean, onOpen: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val text = world.activitySnippet(root).replace(WS_CH, " ").trim().ifEmpty { if (root.media.isNotEmpty()) "a photo" else "" }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp).clip(RoundedCornerShape(8.dp))
            .background(if (open) c.surface else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "Open the thread") { onOpen() }
            .padding(start = 22.dp, end = 4.dp, top = 2.dp).heightIn(min = 24.dp).testTag("reply-quote"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the elbow: a line down from above, turning right towards the quote
        val line = c.line
        Box(Modifier.width(22.dp).height(12.dp).padding(top = 4.dp).drawBehind {
            val w = 2.dp.toPx()
            drawLine(line, androidx.compose.ui.geometry.Offset(w / 2, size.height), androidx.compose.ui.geometry.Offset(w / 2, w / 2), strokeWidth = w)
            drawLine(line, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Offset(size.width, w / 2), strokeWidth = w)
        })
        Spacer(Modifier.width(4.dp))
        Avatar(world.face(root.pubkey), size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(world.displayName(root.pubkey), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
        Spacer(Modifier.width(6.dp))
        Text(text.take(120), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** "#garden" for a channel; "in Finance", "in Town square", "in Seed swap" for everything else. */
internal fun placeWord(g: sh.belfry.core.model.Group): String = if (g.type == sh.belfry.core.model.ChannelType.CHANNEL && g.id != "general") "#" + g.name.removePrefix("#") else "in " + g.name
