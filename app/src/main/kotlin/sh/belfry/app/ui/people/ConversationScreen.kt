package sh.belfry.app.ui.people

import sh.belfry.app.ui.kit.onTapThrough
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.belfry.app.push.AndroidPush
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.Composer
import sh.belfry.app.ui.chat.rememberComposerState
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.DaySeparator
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.OnePulled
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmNewFile
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.model.DeviceNotice
import sh.belfry.core.model.SharedBlock
import androidx.compose.runtime.collectAsState
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.World
import sh.belfry.core.model.reads

/** One conversation: direct messages between members, or an e-mail thread with someone outside. */
@Composable
fun ConversationScreen(conv: String, /** Opens at this message (a link to it). */ at: String? = null) {
    // while this is on screen, a "dm" push is not shown (the person is reading their messages)
    val account = LocalSession.current.accountId
    DisposableEffect(account) {
        AndroidPush.dmShown(account, true)
        onDispose { AndroidPush.dmShown(account, false) }
    }
    // MSG-105: a socket that died silently is found sooner while a conversation is open (never for e-mail: no live copy)
    sh.belfry.app.ui.kit.PrivateOnScreen(!conv.startsWith("m:"))
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val list = dms.thread(conv)
    // replies show under their root, not in line (docs/one-shape.md 3); a reply whose root is unknown does
    val inline = dms.inline(conv)
    val mail = dms.isMail(conv)
    val newMail = dms.isNewMail(conv)
    // an outside conversation (docs/outside-messages.md; board messages/outside-thread, APPROVED): their picture, their
    // name with the through-the-belfry lock right next to it, their confirmed address under it; text only, no receipts,
    // typing, files, reactions or replies (MSG-102); a request (MSG-99) has Accept · Delete · Block in place of the composer
    val outside = dms.isOutside(conv)
    val outsideKey = if (outside) sh.belfry.core.dm.Outside.key(conv) else ""
    if (outside) session.outside.version.collectAsState().value
    val outsideAddress = if (outside) session.outside.profile(outsideKey)?.nip05 else null
    var lockOpen by remember(conv) { mutableStateOf(false) }
    val address = if (mail) dms.mailAddress(conv) else ""
    val who = if (mail) dms.convName(conv, world) else ""
    val peers = if (mail) emptyList() else dms.peers(conv)
    val toSelf = !mail && !outside && (peers.isEmpty() || peers == listOf(world.me))
    val title = when {
        newMail -> "New e-mail to $who"
        mail -> dms.threadName(conv)
        toSelf -> sh.belfry.core.model.Notes.TITLE
        else -> dms.convName(conv, world)
    }
    val sub = when {
        mail -> if (who != address) "$who · $address" else "E-mail · $address"
        toSelf -> ""
        outside -> outsideAddress?.takeIf { it != title } ?: ""
        else -> peers.mapNotNull { world.profiles[it]?.nip05?.takeIf { a -> a.isNotEmpty() } }.joinToString(", ")
    }
    val state = rememberLazyListState()
    val composer = rememberComposerState(conv)
    var subject by rememberSaveable(conv) { mutableStateOf("") }
    val now = session.now()
    // a long-press on a bubble (or its ☺+): the menu with the reactions row
    var acting by remember(conv) { mutableStateOf<Pair<String, Boolean>?>(null) }
    // one person: their face and name at the top open their profile (canvas home/conversation)
    val peer = if (!mail && !toSelf && peers.size == 1) peers[0] else null
    // sealed (canvas messages/encryption-*): a lock by the name and device lines among the messages;
    // a conversation that isn't sealed shows neither. Channels never have a lock.
    val sealState by session.encryption.state.collectAsState()
    val seal = if (newMail) null else sealState.seal(conv)
    val openNotice = rememberNoticeOpener(conv)
    // format 3 (SPEC 19.84): the lock next to the name opens Who can read this; on a format-3 belfry the v1 lock never shows
    val enc3 = session.enc3View
    // the one switch for version-1 lock screens (Session.format3Here): never on a format-3 belfry, runtime up or not
    val f3here by session.format3Here.collectAsState()
    val format3 = enc3?.format3 == true || f3here
    // MSG-110: the double lock only when nobody but its people can read it; with an agent the belfry runs the single one,
    // stored encrypted here or not; while it isn't known which agents the belfry runs, none
    val reads = if (mail || newMail || outside) sh.belfry.core.model.Reads.TheyAlone else world.reads(peers)
    val enc3Lock = enc3?.locks(conv, mail, newMail) == true && reads == sh.belfry.core.model.Reads.TheyAlone
    val agentsHere = (reads as? sh.belfry.core.model.Reads.Belfry)?.agents
    val firstEnc = if (enc3 != null && !mail) enc3.firstKeyAt(conv) else null
    var whoOpen by remember(conv) { mutableStateOf(false) }
    // MSG-104 / messages/e2e-lock-sheet: the end-to-end lock opens the path first; its last row opens Who can read this
    var e2eOpen by remember(conv) { mutableStateOf(false) }
    // Notes to myself on a format-3 belfry (Xavier, Encrypted canvas v33 encrypted/notes-self): "Encrypted for your N
    // devices" under the name, N = the devices on my current list (not my agent); null while this device has no list
    val notesDevices: Int? = if (toSelf && format3) enc3?.mine()?.devices?.size?.takeIf { it > 0 } else null
    val beside = whoBeside()
    // a sealed conversation opened: its people's chains asked again, kept messages tried again (§4)
    LaunchedEffect(conv, seal != null) { if (seal != null) session.sealedOpened(conv) }
    // a device not yet allowed (canvas v84): messages from before the conversation was sealed read
    // as usual, then one amber block in place of the rest; no composer
    // format 3 (SPEC 19.85): the version-1 locked block, waiting lines and Start fresh never show on a format-3 belfry
    val enc3Dev by rememberEnc3Device()
    val v1Ui = !enc3Dev.on && !f3here
    val lockedHere = v1Ui && seal != null && conv in sealState.locked
    val until = if (lockedHere) seal?.since ?: Long.MIN_VALUE else Long.MAX_VALUE
    // format 3 (SPEC 19.86): version 1's "Shared by" history lines never show on a format-3 belfry (format 1 keeps them)
    val v1Shared = if (format3 || !v1Ui) emptyList() else seal?.shared.orEmpty()
    // CH-102: my personal to-dos are cards in Notes to myself, at their 2100's time (never message lines)
    val todos = if (toSelf) dms.personalTodos else emptyList()
    // CH-103: to-dos of a people conversation (format 3): the header's line, the list, and lines in the feed
    val todoPeople = if (mail || outside || toSelf) null else sh.belfry.core.model.ConvTodos.people(conv, world.me)
    val convTodos = todoPeople?.let { dms.convTodos[conv] }.orEmpty()
    val agentConv = todoPeople != null && world.agentsOnly(todoPeople)
    // CH-104: the header and the list keep a done one until the viewer's midnight; the feed and its own sheet keep it after
    val todoNow = sh.belfry.app.ui.kit.rememberNow(60_000).value
    val shownTodos = remember(convTodos, todoNow / 60) { sh.belfry.core.model.ConvTodoText.shown(convTodos, todoNow, world.ctx.zone) }
    var todosHere by remember(conv) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(conv, todoPeople) { todosHere = todoPeople != null && session.convTodosHere(conv) }
    // what the bar pulls down; a screen opened from it leaves it open (UI-99)
    var menuOpen by androidx.compose.runtime.saveable.rememberSaveable(conv) { mutableStateOf(false) }
    val menu = !mail && !outside
    var newTodoOpen by remember(conv) { mutableStateOf(false) }
    var newTodoFor by remember(conv) { mutableStateOf<String?>(null) }
    // CH-109: one moved away keeps the lines it made here (and opens, read-only)
    val lineTodos = remember(dms, conv, convTodos) { if (todoPeople == null) emptyList() else convTodos + dms.movedTodos[conv].orEmpty() }
    val todoLines = remember(lineTodos) {
        val byId = lineTodos.associateBy { it.id }
        sh.belfry.core.model.ConvTodoText.feed(lineTodos).mapNotNull { l -> byId[l.todo]?.let { ConvTodoFeed(l, it) } }
    }
    // expenses (docs/expenses.md §3): cards and lines in the feed, the account behind the header's receipt
    val purse = if (todoPeople == null) null else sh.belfry.app.ui.expenses.expensePlace(conv)
    var recordingExpense by remember(conv) { mutableStateOf<sh.belfry.core.model.Expenses.Type?>(null) }
    // as in a channel: a tap in the feed or the menu opened puts the keyboard and a new expense away
    val expenseInput = remember(conv) { sh.belfry.app.ui.expenses.ExpenseInput() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val putAway: () -> Unit = { focus.clearFocus(); if (!expenseInput.sending) recordingExpense = null }
    LaunchedEffect(menuOpen) { if (menuOpen) putAway() }
    val moneyLines = remember(dms.expenses[conv]) { dms.expenses[conv]?.let { sh.belfry.core.model.ExpensePlace.feed(it.records, it.switches) }.orEmpty() }
    val rows: List<Any> = remember(inline, seal, until, firstEnc, format3, v1Shared, todos, todoLines, moneyLines) {
        val bubbles = DmGroups.collapse(inline.filter { it.at < until })
        val shown = if (todos.isEmpty() && todoLines.isEmpty() && moneyLines.isEmpty()) bubbles
        else (bubbles.map { r -> (if (r is DmGroup) r.at else (r as Dm).at) to r } + todos.filter { it.at < until }.map { it.at to it } +
            todoLines.filter { it.line.at < until }.map { it.line.at to it } + moneyLines.filter { it.at < until }.map { it.at to it }).sortedBy { it.first }.map { it.second }
        // format 3: version 1's device lines never show (other people's devices are a count in Who can read this)
        val merged = if (seal == null || seal.notices.isEmpty() || format3) shown
        else (shown.map { r -> (when (r) { is DmGroup -> r.at; is sh.belfry.core.model.PersonalTodo -> r.at; is ConvTodoFeed -> r.line.at; is sh.belfry.core.model.FeedItem -> r.at; else -> (r as Dm).at }) to r } + seal.notices.filter { it.at < until && (peers.size > 1 || it.who == world.me) }.map { it.at to it }).sortedBy { it.first }.map { it.second }
        // history someone shared with this device (canvas v86): a "Shared by" line above each block
        val out = ArrayList<Any>()
        var open: SharedBlock? = null
        for (r in merged) {
            val block = when (r) { is Dm -> v1Shared.firstOrNull { it.holds(r.at) }; is DmGroup -> v1Shared.firstOrNull { it.holds(r.at) }; else -> null }
            if (block != null && block != open) out.add(block)
            open = block ?: open.takeIf { r !is Dm && r !is DmGroup }
            out.add(r)
        }
        if (lockedHere) out.add(LockedHere)
        // encrypted/not-before: one line where the unencrypted messages end (format 3)
        withNotBefore(out, firstEnc, { r -> when (r) { is Dm -> r.at; is DmGroup -> r.at; else -> null } }) { r -> (r as? Dm)?.let { it.plain && !it.isMail } ?: ((r as? DmGroup)?.files?.any { it.plain } == true) }
    }
    fun atOf(r: Any): Long? = when (r) {
        is Dm -> r.at
        is DmGroup -> r.at
        is DeviceNotice -> r.at
        is SharedBlock -> r.from
        is sh.belfry.core.model.PersonalTodo -> r.at
        is ConvTodoFeed -> r.line.at
        is sh.belfry.core.model.FeedItem -> r.at
        else -> null
    }
    var notEncryptedOpen by remember(conv) { mutableStateOf(false) }
    var plusOpen by remember(conv) { mutableStateOf(false) }
    var recording by remember(conv) { mutableStateOf(false) }

    var sought by remember(conv, at) { mutableStateOf(at == null) }
    LaunchedEffect(conv, rows.size) {
        val i = if (sought) -1 else rows.indexOfFirst { r -> (r as? Dm)?.rid == at || (r as? DmGroup)?.files.orEmpty().any { it.rid == at } }
        if (i >= 0) { sought = true; state.scrollToItem(i) }
        else if (rows.isNotEmpty()) state.scrollToItem(rows.size) // the last row, also with a line above the history
    }
    // read state (SPEC 19.27, docs/panes.md rule 11): at its end, and it counts as read → up to its newest message
    val showing = sh.belfry.app.ui.kit.rememberReading()
    val atEnd by sh.belfry.app.ui.kit.rememberAtEnd(state)
    val readNow = showing && (rows.isEmpty() || atEnd)
    LaunchedEffect(conv, list.size, readNow) { if (readNow) session.markRead(conv) }
    if (mail || outside) LaunchedEffect(conv) { session.checkReports() }

    Row(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxHeight().background(c.bg).imePadding()) {
        // one-shape header (docs/one-shape.md 2): the name, then ✓ · 📁 · 🖼 (no people count, no
        // face); an e-mail thread's line 2 says who it is with. A tap on one person's name: their profile.
        val dmFiles = list.mapNotNull { it.file }
        val dmPhotos = dmFiles.count { it.mime.startsWith("image/") }
        // boards messages/writing-dm (never for e-mail, never in Notes to myself): while the other person writes,
        // "writing…" in blue under the name in place of the row; in a group, who ("Lina is writing…")
        val lastDm = remember(list) { HashMap<String, Long>().also { m -> for (d in list) if (d.at > (m[d.from] ?: 0L)) m[d.from] = d.at } }
        val writers = sh.belfry.app.ui.chat.writersIn(if (mail || toSelf || outside) null else sh.belfry.core.typing.TypingPlace.dm(conv)) { lastDm[it] ?: 0L }
        val writingLine = when {
            writers.isEmpty() -> null
            peer != null -> sh.belfry.core.typing.Typing.LIST_WORD
            else -> sh.belfry.core.typing.Typing.writing(writers.map { world.displayName(it) })
        }
        sh.belfry.app.ui.kit.OneHeader(
            title,
            items = if (writingLine != null) sh.belfry.app.ui.chat.writingItems(writingLine)
            else if (mail) listOf(sh.belfry.app.ui.kit.RowItem("lead", BelfryIcons.Mail, sub, "E-mail with $sub", lead = true))
            else if (outside) (if (sub.isNotEmpty()) listOf(sh.belfry.app.ui.kit.RowItem("outside-address", null, sub, sub)) else emptyList())
            else if (notesDevices != null) listOf(sh.belfry.app.ui.kit.RowItem("notes-devices", null, sh.belfry.core.enc.EncText.notesDevices(notesDevices), sh.belfry.core.enc.EncText.notesDevices(notesDevices)))
            // the to-dos first, on the second line as a channel's (Xavier, 29 Dec 2026)
            else convTodoHeaderItems(shownTodos, agentConv) + listOfNotNull(purse?.takeIf { it.setting?.on == true && it.counted.isNotEmpty() }?.let { sh.belfry.app.ui.kit.RowItem("expenses", sh.belfry.app.ui.kit.MoreIcons.receipt(it.unit), "${it.counted.size}", if (it.counted.size == 1) "1 expense" else "${it.counted.size} expenses") }) + sh.belfry.app.ui.chat.dmRowItems(0, dms.documents(conv).size + list.sumOf { it.attachments.size }, dmPhotos),
            navigation = { BackButton { nav.back() } },
            onPull = if (menu) ({ menuOpen = true }) else peer?.let { p -> { nav.go(Routes.profile(p)) } },
            onPush = if (menu) ({ menuOpen = false }) else null,
            pulled = menuOpen,
            pullLabel = if (menu) (if (menuOpen) "Close the menu" else "Open the menu") else peer?.let { "Open ${world.displayName(it)}'s profile" },
            arrow = menu,
            // while this device waits to be allowed, every conversation shows the lock (the lead, 2026-11-22):
            // it can't know which are sealed until it can read them
            // MSG-103: everything through the belfry (an outside person, an e-mail thread) carries the one belfry lock
            // CH-103 (dm-todos-group): a group conversation's faces, each with a blue badge of its open to-dos
            leading = if (outside) ({ OutsideFace(outsideKey, 34.dp) })
            else if (writingLine == null && todoPeople != null && !agentConv && todoPeople.count { it != world.me } >= 2 && shownTodos.isNotEmpty()) ({ ConvTodoFaces(todoPeople, shownTodos) })
            else null,
            titleMark = if (outside || mail) ({ BelfryLockButton { lockOpen = true } })
            else if (agentsHere != null) ({ BelfryLockButton { e2eOpen = true } })
            else if (reads == sh.belfry.core.model.Reads.Unknown) null
            else if (enc3Lock) ({ Enc3Lock { if (whoOpen) whoOpen = false else e2eOpen = true } })
            else if (!format3 && (seal != null || (!newMail && (sealState.earlierLocked || sealState.waitingKeys)))) ({ SealLock { nav.go(Routes.encryption(conv)) } }) else null,
            actions = {
                if (mail && !newMail) IconAction(BelfryIcons.Plus, "New e-mail to $who", { nav.go(Routes.conversation("m:$address")) })
            },
        )
        // Notes to myself (docs/one-shape.md, SPEC 19.66): the screen starts with one fixed line; the lock and the
        // "nobody else" sentence only when sealed
        // on format 3 the header's subline says it (encrypted/notes-self); the fixed line stays for version 1
        if (toSelf && notesDevices == null) NotesLine(sealed = enc3Lock || (seal != null && !format3)) { if (enc3Lock) e2eOpen = true else nav.go(Routes.encryption(conv)) }
        Box(Modifier.weight(1f).fillMaxWidth().onTapThrough(putAway).testTag("conv-feed")) {
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize()) {
                EmptyState(
                    if (mail) "A new e-mail to $address" else if (toSelf) sh.belfry.core.model.Notes.TITLE else "No messages yet",
                    text = if (outside) {
                        sh.belfry.core.dm.Outside.NEW_THREAD
                    } else if (mail) {
                        "Its subject names the thread. It goes out from ${world.myAddress ?: "your address here"}; answers land in the thread."
                    } else if (toSelf) {
                        sh.belfry.core.model.Notes.EMPTY_TEXT
                    } else sh.belfry.core.model.Reads.empty(reads, peers.size > 1),
                    icon = if (toSelf) BelfryIcons.Note else BelfryIcons.Mail,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 10.dp + sh.belfry.app.ui.chat.TYPING_ROOM)) {
                // format 3, part 5 (encrypted/new-thread, new-asked, new-arrived, transition, lost-all-thread): above the history
                if (enc3Dev.on && session.encConvHere(conv)) item(key = "enc3-earlier") { Enc3EarlierLine(EarlierWhere.THREAD) }
                itemsIndexed(rows, key = { _, r ->
                    when (r) {
                        is Dm -> r.rid
                        is DmGroup -> "group:" + r.key
                        is DeviceNotice -> "notice:" + r.id
                        is SharedBlock -> "shared:" + r.by + ":" + r.from
                        NotBefore -> "not-before"
                        is sh.belfry.core.model.PersonalTodo -> "todo:" + r.id
                        is ConvTodoFeed -> "conv-todo:" + r.line.todo + ":" + r.line.kind + ":" + r.line.at
                        is sh.belfry.core.model.FeedItem -> r.key
                        else -> "locked"
                    }
                }) { i, r ->
                    // the not-before line carries no date: the day separator looks past it
                    val prev = rows.getOrNull(i - 1)?.let { p -> if (p === NotBefore) rows.getOrNull(i - 2) else p }
                    val at = atOf(r)
                    val prevAt = prev?.let { atOf(it) }
                    if (at != null && (prevAt == null || world.dayOf(prevAt) != world.dayOf(at))) DaySeparator(ChatFormat.day(world, at, now))
                    when (r) {
                        is Dm -> {
                            val shared = v1Shared.any { it.holds(r.at) }
                            val replies = dms.replies(conv, r.rid).size
                            val openReplies = if (replies > 0) ({ nav.go(Routes.dmThread(conv, r.rid)) }) else null
                            if (shared) {
                                SharedRule { Bubble(r, dms, world, group = peers.size > 1, onMenu = { emojiOnly -> acting = r.rid to emojiOnly }, notSealed = if (dms.notEncrypted(r)) ({ notEncryptedOpen = true }) else null, onCancelHeld = { session.cancelHeldDm(r.rid)?.let { t -> composer.value = androidx.compose.ui.text.input.TextFieldValue(t); true } ?: false }, replies = replies, onReplies = openReplies) }
                            } else {
                                Bubble(r, dms, world, group = peers.size > 1, onMenu = { emojiOnly -> acting = r.rid to emojiOnly }, notSealed = if (dms.notEncrypted(r)) ({ notEncryptedOpen = true }) else null, onCancelHeld = { session.cancelHeldDm(r.rid)?.let { t -> composer.value = androidx.compose.ui.text.input.TextFieldValue(t); true } ?: false }, replies = replies, onReplies = openReplies)
                            }
                        }
                        is DmGroup -> FilesBubble(r, dms, world, group = peers.size > 1, onMenu = { rid, emojiOnly -> acting = rid to emojiOnly }) {
                            Bubble(it, dms, world, group = false, onMenu = { emojiOnly -> acting = it.rid to emojiOnly })
                        }
                        is DeviceNotice -> DeviceNoticeRow(r, world) { openNotice(r) }
                        is SharedBlock -> SharedByRow(r, world)
                        NotBefore -> NotBeforeLine()
                        is sh.belfry.core.model.PersonalTodo -> sh.belfry.app.ui.places.PersonalTodoCard(r)
                        is ConvTodoFeed -> {
                            val l = r.line
                            // someone else's new to-do is a card; the rest are one-line activity rows (boards)
                            if (l.kind == sh.belfry.core.model.ConvTodoText.FeedLine.Kind.MADE && l.who != world.me) ConvTodoCard(r.todo, agentConv) { nav.go(Routes.convTodo(conv, r.todo.id)) }
                            else ConvTodoLine(
                                sh.belfry.core.model.ConvTodoText.words(l, sh.belfry.app.ui.kit.shownLine(r.todo.title), world.me) { sh.belfry.core.typing.Typing.firstName(world.displayName(it)) },
                                sh.belfry.app.ui.kit.shownLine(r.todo.title), sh.belfry.core.model.ConvTodoText.ring(r.todo), l.at,
                                now = agentConv && l.kind == sh.belfry.core.model.ConvTodoText.FeedLine.Kind.ON && r.todo.onItSince != null && todoLines.lastOrNull { it.todo.id == r.todo.id } === r,
                                onOpen = { nav.go(Routes.convTodo(conv, r.todo.id)) }, tag = "conv-todo-line-" + l.todo.take(8) + "-" + l.kind.name.lowercase(),
                            )
                        }
                        is sh.belfry.core.model.FeedItem -> purse?.let { sh.belfry.app.ui.expenses.ConvExpense(it, r) }
                        else -> LockedBlock(sealState) { nav.go(Routes.UNLOCK_STEPS) }
                    }
                }
            }
        }
            // the menu under the bar (docs/panes.md): who can read it, to-dos, photos, files, their profile
            androidx.activity.compose.BackHandler(enabled = menuOpen) { menuOpen = false }
            OnePulled(menuOpen, onClose = { menuOpen = false }) {
                ConvMenu(conv, if (enc3Lock || agentsHere != null || (format3 && reads == sh.belfry.core.model.Reads.Unknown)) world.convReadBy(peers + world.me, reads) else null, single = agentsHere != null) {
                    menuOpen = false
                    if (!toSelf && (enc3Lock || agentsHere != null)) e2eOpen = true else whoOpen = true
                }
            }
        }
        // boards messages/writing-dm (never for e-mail, never in Notes to myself): the dots in a bubble above the
        // composer; a person's conversation shows no picture (the header says who), a group's their pictures
        if (!mail && !toSelf && !outside) {
            sh.belfry.app.ui.chat.TypingLine(sh.belfry.core.typing.TypingPlace.dm(conv), faces = peer == null) { lastDm[it] ?: 0L }
        }
        if (notEncryptedOpen) NotSealedSheet(sh.belfry.core.enc.EncText.NOT_ENCRYPTED_WHY) { notEncryptedOpen = false }
        // the box has its own frame (UI-100); what stands in its place gets the line
        if (newMail || lockedHere || (v1Ui && seal != null && sealState.waitingKeys) || (outside && dms.isRequest(conv))) Hairline()
        if (newMail) {
            BelfryTextField(
                subject, { subject = it.take(200) }, placeholder = "Subject",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp).testTag("dm-subject"),
            )
        }
        acting?.let { (rid, emojiOnly) ->
            val d = list.firstOrNull { it.rid == rid }
            if (d == null) acting = null else DmMessageSheet(
                d, dms.reactionsOf(d.rid), emojiOnly, onClose = { acting = null },
                onReply = if (!outside && DmThreadRules.canReply(d, lockedHere)) ({ m -> nav.go(Routes.dmThread(conv, m.rid)) }) else null,
            )
        }
        // an older device, a letterbox behind (messages/encryption-waiting-device): the newer messages wait for the
        // device that added itself; a locked wrap does not say which conversation it is for, so the line shows in
        // every sealed conversation while any waits. The composer stays.
        if (v1Ui && seal != null && sealState.waitingFor.isNotEmpty() && !lockedHere && maxOf(dms.lockedCount, sealState.demoWaiting) > 0) WaitingForLine(sealState)
        if (v1Ui && seal != null && sealState.waitingKeys && !lockedHere) {
            // allowed, the key not here yet (canvas v96): clears by itself when it arrives
            // "Asked 9:40 PM · waiting for one of your devices" / "Open ‹device›. Nothing to approve here." (Messages v5)
            WaitingKeysLines(sealState, Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp).testTag("seal-waiting-keys"))
        } else if (lockedHere) {
            Text(
                sh.belfry.core.model.SealedText.WRITE_LATER, fontSize = 14.sp, color = c.muted,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp).testTag("seal-write-later"),
            )
        } else if (outside && dms.isRequest(conv)) {
            OutsideRequestBar(conv, list.lastOrNull()?.at ?: session.now())
        } else if (recordingExpense != null && purse?.mayAdd == true) {
            sh.belfry.app.ui.expenses.QuickExpense(purse, expenseInput, recordingExpense!!, onType = { recordingExpense = it }, onClose = { recordingExpense = null }, onDone = { recordingExpense = null }, onPlus = { plusOpen = true }, modifier = Modifier.navigationBarsPadding())
        } else Composer( // link previews (SPEC 19.87): built here, the picture encrypted like the conversation's files, inside the rumor
            composer,
            placeholder = if (mail && !newMail && seal != null) "Reply by e-mail" else if (mail) "Write an e-mail" else if (toSelf) sh.belfry.core.model.Notes.PLACEHOLDER else "Message",
            onSend = { typed, files, picked, _ ->
                // UI-84 / CH-101: a mention is nostr:npub in the text only, never a p (every p of a kind 14 is a participant)
                val text = if (mail || outside) typed else sh.belfry.core.model.Mentions.substitute(typed, picked).trim()
                if (files.isNotEmpty() && !mail) {
                    // pictures with the text as their caption (canvas v109)
                    session.sendDmFiles(conv, files.map { DmNewFile(it.name, it.mime, it.bytes, it.width, it.height) }, text.takeIf { it.isNotBlank() })
                    return@Composer
                }
                if (newMail && subject.isBlank()) throw ActionException("subject", "Give it a subject: it names the thread.")
                val target = session.sendDm(conv, text, if (newMail) subject.trim() else null, preview = if (mail || outside) emptyList() else composer.previewTags(world.ctx.domain, session.community.blossom))
                subject = ""
                if (target != conv) {
                    // A new e-mail became its thread: show it in this screen's place.
                    nav.back()
                    nav.go(Routes.conversation(target))
                }
            },
            modifier = Modifier.navigationBarsPadding(),
            photos = !mail && !outside,
            linkPreview = if (mail || outside) null else sh.belfry.core.engine.LinkPreviewService.modeForDm(),
            onPlus = if (!mail && !outside) ({ plusOpen = true }) else null,
            typingPlace = if (mail || toSelf || outside) null else sh.belfry.core.typing.TypingPlace.dm(conv),
            // e-mail and outside: plain text (no @ / #: nothing on their wire reads them); the rest: @ and # in the text
            plain = mail || outside,
            channels = !mail && !outside,
            draftKey = sh.belfry.core.model.ComposerDraft.dm(conv),
            onRecord = if (!mail && !outside) ({ recording = true }) else null,
            chip = if (mail || outside) null else sh.belfry.app.ui.chat.ComposerChip("Message", if (toSelf) "to myself" else peer?.let { world.shortName(it) } ?: title, buildList {
                if (todosHere) add("To-do" to { newTodoOpen = true })
                if (todosHere && purse?.mayAdd == true) for (t in sh.belfry.core.model.Expenses.Type.entries) add(sh.belfry.core.model.ExpenseWords.kind(t) to { recordingExpense = t })
            }),
        )
        if (lockOpen) {
            if (outside) OutsideLockSheet { lockOpen = false } else MailLockSheet { lockOpen = false }
        }
        if (plusOpen) DmPlusSheet(conv, composer, onClose = { plusOpen = false }, onRecord = { recording = true }, onTodo = if (todosHere) ({ newTodoOpen = true }) else null,
            onExpense = if (todosHere && purse?.mayAdd == true) ({ recordingExpense = it }) else null)
        if (newTodoOpen && todoPeople != null) NewConvTodoSheet(conv, todoPeople, newTodoFor) { newTodoOpen = false; newTodoFor = null }
        if (recording) DmRecorderSheet(conv) { recording = false }
        if (e2eOpen && agentsHere != null) AgentLockSheet(agentsHere, many = peers.count { it != world.me } > 1, onClose = { e2eOpen = false }, onWho = { e2eOpen = false; whoOpen = true })
        else if (e2eOpen) E2ELockSheet(onClose = { e2eOpen = false }, onWho = { e2eOpen = false; whoOpen = true })
        if (whoOpen && (enc3Lock || agentsHere != null || reads == sh.belfry.core.model.Reads.Unknown) && !beside) WhoCanReadSheet(conv) { whoOpen = false }
    }
    // encrypted/laptop-who: beside the conversation when the window has room for both
    if (whoOpen && (enc3Lock || agentsHere != null || reads == sh.belfry.core.model.Reads.Unknown) && beside) WhoCanReadPanel(conv) { whoOpen = false }
    }
}

/**
 * The fixed first line of Notes to myself. Sealed: a lock and "Encrypted for your own devices. Nobody else
 * can read your notes, not the belfry's admins either." (a tap opens Encryption, as the header's lock does).
 * Not sealed: no lock, "Private to your account. Not end-to-end encrypted on this account."
 */
@Composable
internal fun NotesLine(sealed: Boolean, onLock: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth()
            .then(if (sealed) Modifier.clickable(role = Role.Button, onClickLabel = "Encryption", onClick = onLock) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(if (sealed) "notes-line-sealed" else "notes-line-unsealed"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sealed) {
            Icon(BelfryIcons.Lock, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(sh.belfry.core.model.Notes.line(sealed), fontSize = 14.sp, lineHeight = 19.sp, color = c.text, modifier = Modifier.weight(1f))
    }
    Hairline()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Bubble(d: Dm, dms: DmSnapshot, world: World, group: Boolean, onMenu: (emojiOnly: Boolean) -> Unit, notSealed: (() -> Unit)? = null, onCancelHeld: (suspend () -> Boolean)? = null, replies: Int = 0, onReplies: (() -> Unit)? = null) {
    val c = Belfry.colors
    val session = LocalSession.current
    val shape = RoundedCornerShape(14.dp)
    val chips = if (d.isMail) emptyList() else dms.reactionsOf(d.rid)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalAlignment = if (d.mine) Alignment.End else Alignment.Start,
    ) {
        val waiting = d.heldSince != null
        // MSG-80: the mark after the time is the only tap that opens the send details; the bubble keeps its long-press
        // menu and its links, and stays faded while the mark is the clock or the red !
        val markFacts = rememberDmMark(d, dms, world)
        val faded = waiting || markFacts?.let { sh.belfry.core.outbox.SendMarks.of(it).faded } == true
        Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .widthIn(max = 320.dp)
                .alpha(if (faded) 0.6f else 1f) // faded while it waits (canvas v98, messages/ticks-dm)
                .clip(shape)
                .background(if (d.mine) c.surface2 else c.surface)
                .combinedClickable(onClickLabel = null, onLongClickLabel = "Message actions", onLongClick = { if (!d.opening) onMenu(false) }, onClick = {})
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("dm-bubble"),
        ) {
            if (!d.mine && !d.isMail && group && !d.opening) {
                Text(world.displayName(d.from), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            }
            // the header names the conversation and its subject: each mail doesn't repeat them
            // (Xavier, 2026-11-11); in a mail thread with several people, who wrote it still shows
            if (d.isMail && !d.mine && group) {
                val name = d.fromName?.takeIf { it.isNotEmpty() }
                Text(name ?: d.from, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            }
            if (d.opening) {
                // format 3 (§9): its key is here, the author's lists are coming (or offline)
                // encrypted/state-fetching: a spinner while it opens; offline, when it will
                val online = sh.belfry.app.ui.nav.LocalStatus.current.online
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("dm-opening")) {
                    if (online) { Spinner(size = 12.dp); Spacer(Modifier.width(8.dp)) }
                    Text(if (online) sh.belfry.core.enc.EncText.OPENING else sh.belfry.core.engine.WhoText.OPENS_ONLINE, fontSize = 15.sp, color = c.muted)
                }
            } else if (d.text.isNotEmpty()) {
                // MSG-111: folded at its author's `---` line; never an e-mail's body
                if (d.isMail) MarkdownText(d.text, rich = false, color = if (d.pending) c.muted else c.text)
                else sh.belfry.app.ui.kit.AuthorFoldText(d.rid, d.text, part = { MarkdownText(it, rich = false, color = if (d.pending) c.muted else c.text) }) {
                    MarkdownText(d.text, rich = false, color = if (d.pending) c.muted else c.text)
                }
            } else if (d.attachments.isEmpty()) {
                Text("(empty)", fontSize = 15.sp, color = c.muted)
            }
            if (d.attachments.isNotEmpty()) Attachments(d)
            if (!d.isMail && !d.opening) sh.belfry.app.ui.kit.AuthorFoldButton(d.rid, d.text)
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ChatFormat.time(world, d.at), fontSize = 11.sp, color = c.muted)
                // canvas v89: arrived the old way after the conversation was sealed
                if (notSealed != null) NotSealedMark(notSealed, sh.belfry.core.enc.EncText.NOT_ENCRYPTED)
                if (d.isMail && !d.mine) {
                    Spacer(Modifier.width(8.dp))
                    if (d.verified == true) {
                        Icon(BelfryIcons.Check, contentDescription = null, tint = c.muted, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("verified sender", fontSize = 11.sp, color = c.muted)
                    } else {
                        Text("unverified sender", fontSize = 11.sp, color = c.orange)
                    }
                }
                // one mark, no words (MSG-80); a held message also says why under the bubble (canvas v98)
                if (markFacts != null) {
                    Spacer(Modifier.width(2.dp))
                    DmSendMark(d, dms, world, markFacts)
                }
            }
        }
        }
        // og-dm: the sender's preview of the first outside link, under the bubble (SPEC 19.87)
        if (!d.opening) sh.belfry.app.ui.chat.DmLinkPreview(d, Modifier.widthIn(max = 320.dp))
        if (waiting) HeldLine(d, dms, world, onCancelHeld)
        // format 3 (§17.5): sent for the others; these people have no device
        if (d.mine && d.notTo.isNotEmpty() && !waiting) Text(
            sh.belfry.core.enc.EncText.wontGet(d.notTo.map { world.displayName(it) }), fontSize = 12.sp, color = c.muted,
            modifier = Modifier.padding(top = 3.dp, end = 2.dp).testTag("dm-wont-get"),
        )
        if (chips.isNotEmpty()) DmReactionChips(d, chips, onAdd = { onMenu(true) })
        if (replies > 0 && onReplies != null) RepliesLink(replies, onReplies)
    }
}

/** An e-mail's files: a tap asks where to save one (the system's own file saver), then writes it there. */
@Composable
private fun Attachments(d: Dm) {
    val c = Belfry.colors
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableIntStateOf(-1) }
    var note by remember { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val index = saving
        if (uri == null || index < 0) {
            saving = -1
        } else {
            scope.launch {
                note = try {
                    val part = session.attachmentsOf(d).getOrNull(index)
                    if (part == null) {
                        "This file is not on this device."
                    } else {
                        withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(part.data) } }
                        "Saved."
                    }
                } catch (e: Exception) {
                    "Not saved. Try again."
                }
                saving = -1
            }
        }
    }
    // pictures in the message (Xavier, 2026-11-22), the rest as file rows that save the file; a picture
    // that can't be read (a large mail not fetched, an undecodable part) falls back to its row
    val pictures = d.attachments.indices.filter { sh.belfry.core.model.Pictures.isPicture(d.attachments[it].type, d.attachments[it].name) }
    val fileRow: @Composable (Int, Boolean) -> Unit = { i, failed ->
        val a = d.attachments[i]
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.bg)
                    .clickable(enabled = saving < 0, role = Role.Button) {
                        saving = i
                        note = null
                        try { saver.launch(a.name.ifEmpty { "attachment" }) } catch (e: Exception) { saving = -1; note = "No app on this device can save files." }
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (saving == i) Spinner(size = 16.dp) else Icon(sh.belfry.app.ui.kit.MoreIcons.File, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(a.name.ifEmpty { "attachment" }, fontSize = 14.sp, color = c.text, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(if (failed) sh.belfry.app.ui.kit.PICTURE_FAILED else fileSize(a.size), fontSize = 12.sp, color = c.muted)
            }
    }
    Column(Modifier.padding(top = 6.dp)) {
        if (pictures.isNotEmpty()) {
            androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.chat.LocalPosted provides sh.belfry.app.ui.chat.Posted(d.from, d.at)) { sh.belfry.app.ui.kit.InlinePictures(
                key = d.rid, count = pictures.size, names = pictures.map { d.attachments[it].name.ifEmpty { null } },
                load = { val parts = session.attachmentsOf(d); pictures.map { parts.getOrNull(it)?.data } },
                fallback = { j -> fileRow(pictures[j], true) },
            ) }
            Spacer(Modifier.height(4.dp))
        }
        for (i in d.attachments.indices) if (i !in pictures) fileRow(i, false)
        val n = note
        if (n != null) Text(n, fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * canvas v98 messages/encryption-held: one grey line under a message that waits or can't be sent,
 * with Cancel (the text goes back to the message box). Never a technical reason. When the send won
 * the race: "Already sent" for two seconds.
 */
@Composable
private fun HeldLine(d: Dm, dms: DmSnapshot, world: World, onCancel: (suspend () -> Boolean)?) {
    val c = Belfry.colors
    val busy = rememberBusy()
    var alreadySent by remember(d.rid) { mutableStateOf(false) }
    if (alreadySent) LaunchedEffect(Unit) { kotlinx.coroutines.delay(2_000); alreadySent = false }
    val why = d.heldWhy
    val who = if (why != null && why.startsWith("device:")) why.removePrefix("device:") else null
    val text = if (alreadySent) "Already sent" else dms.stateLine(d) { world.displayName(it) } ?: DmSnapshot.heldDevice(if (who != null) world.displayName(who) else "They")
    // format 3 (SPEC 19.83): the text stays here; Try again decides it again now
    val enc3 = DmSnapshot.enc3Hold(d)
    val session = LocalSession.current
    val again = rememberBusy()
    val tryAgain = !alreadySent && enc3 != null && sh.belfry.core.enc.EncText.canTryAgain(enc3)
    if (tryAgain) {
        // format 3: the words on their own lines, Try again · Cancel under them (never squeezed into the words' row)
        Column(Modifier.padding(top = 3.dp, end = 2.dp).widthIn(max = 300.dp).testTag("dm-held-line"), horizontalAlignment = Alignment.End) {
            Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = c.muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (again.busy) Spinner(size = 12.dp) else Text(
                    sh.belfry.core.enc.EncText.TRY_AGAIN, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                    modifier = Modifier.clickable(role = Role.Button) { again.run { session.retryHeldDms() } }.padding(horizontal = 2.dp, vertical = 2.dp).testTag("dm-held-try-again"),
                )
                if (onCancel != null) {
                    Text(" · ", fontSize = 12.sp, color = c.muted)
                    Text(
                        "Cancel", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                        modifier = Modifier.clickable(enabled = !busy.busy, role = Role.Button) { busy.run { if (!onCancel()) alreadySent = true } }
                            .padding(horizontal = 2.dp, vertical = 2.dp).testTag("dm-cancel-held"),
                    )
                }
            }
        }
        return
    }
    Row(Modifier.padding(top = 3.dp, end = 2.dp).testTag("dm-held-line"), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = c.muted, modifier = Modifier.widthIn(max = 280.dp))
        if (!alreadySent && onCancel != null) {
            Text(" · ", fontSize = 12.sp, color = c.muted)
            Text(
                "Cancel", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                modifier = Modifier.clickable(enabled = !busy.busy, role = Role.Button) { busy.run { if (!onCancel()) alreadySent = true } }
                    .padding(horizontal = 2.dp, vertical = 2.dp).testTag("dm-cancel-held"),
            )
        }
    }
}

/** CH-103: one feed line of a conversation's to-do, with the to-do as it is now. */
internal class ConvTodoFeed(val line: sh.belfry.core.model.ConvTodoText.FeedLine, val todo: sh.belfry.core.model.ConvTodo)
