package sh.belfry.app.ui.expenses

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.Composer
import sh.belfry.app.ui.chat.FilesPlusSheet
import sh.belfry.app.ui.chat.ImageViewer
import sh.belfry.app.ui.chat.LocalPosted
import sh.belfry.app.ui.chat.MediaList
import sh.belfry.app.ui.chat.Posted
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.chat.rememberChatState
import sh.belfry.app.ui.chat.rememberComposerState
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.AvatarStack
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.kit.shownLine
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.addExpense
import sh.belfry.core.engine.commentExpense
import sh.belfry.core.engine.removeExpense
import sh.belfry.core.engine.restoreExpense
import sh.belfry.core.engine.setExpenses
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.core.model.ComposerDraft
import sh.belfry.core.model.ExpensePlace
import sh.belfry.core.model.ExpenseWords
import sh.belfry.core.model.who
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.Imeta
import sh.belfry.core.model.TextLimit
import sh.belfry.core.model.expenseDay
import sh.belfry.core.model.expenseName
import sh.belfry.core.model.expensePaid
import sh.belfry.core.model.expensePart
import sh.belfry.core.model.expenseWho
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.needsJoinBar
import sh.belfry.core.model.readOnlyClosed

/** Expenses of a channel or group (board expenses/account): my balance, who settles with whom, the records by day. */
@Composable
fun ExpensesScreen(place: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    val p = expensePlace(place)
    val may = p?.mayAdd == true && (p.group != null || convWrites(place))
    var adding by remember { mutableStateOf<Expenses.Type?>(null) }
    var settling by remember { mutableStateOf<Pair<Expenses.Payment, String>?>(null) }
    var settings by remember { mutableStateOf(false) }
    var showGone by remember { mutableStateOf(false) }
    val all = p?.records.orEmpty()
    val (gone, list) = remember(all) { all.partition { it.now.removed } }
    val balances = remember(all) { Expenses.balances(list) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("expenses-screen")) {
        TopBar("Expenses", subtitle = p?.name, navigation = { BackButton { nav.back() } }, actions = {
            if (p != null && p.group == null) IconAction(BelfryIcons.Settings, "Settings", { settings = true }, Modifier.testTag("expenses-settings"))
            if (may && adding == null) IconAction(BelfryIcons.Plus, "Add an expense", { adding = Expenses.Type.EXPENSE }, Modifier.testTag("expenses-add"))
        })
        if (p == null) return@Column
        val today = world.dayOf(now)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            // every currency the account holds
            for (u in list.map { it.now.unit }.distinct().sorted()) item(key = "balance-$u") {
                Balance(p, u, balances[u].orEmpty()) { settling = it to u }
            }
            for ((day, xs) in list.groupBy { it.now.date }) {
                item(key = "day-$day") { SectionTitle(expenseDay(day, today), Modifier.padding(horizontal = 16.dp)) }
                items(xs, key = { it.id }) { ExpenseRow(p, it) }
            }
            if (list.isEmpty()) item(key = "empty") {
                EmptyState(
                    "No expenses yet", icon = MoreIcons.receipt(p.unit),
                    text = if (p.setting?.on != true) "Expenses are off here." else if (may) "Add what somebody paid for the others: everyone sees who owes whom." else "Only the stewards add them here.",
                    action = if (may) ({ BusyButton("Add an expense", { adding = Expenses.Type.EXPENSE }, small = true) }) else null,
                )
            }
            if (gone.isNotEmpty()) item(key = "gone") {
                Text(
                    if (showGone) "Hide what was removed" else "Removed: ${gone.size}", fontSize = 14.sp, color = c.text, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { showGone = !showGone }.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            }
            if (showGone) items(gone, key = { it.id }) { ExpenseRow(p, it) }
            if (list.isNotEmpty()) item(key = "foot") { Text(ExpenseWords.MOVES, fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(16.dp)) }
        }
        val type = adding
        if (type != null && may) QuickExpense(p, type, onType = { adding = it }, onClose = { adding = null }, onDone = { adding = null }, modifier = Modifier.navigationBarsPadding().imePadding())
        else Spacer(Modifier.navigationBarsPadding())
    }
    if (settings && p != null) ConvSwitchSheet(p) { settings = false }
    settling?.let { (pay, u) -> if (p != null) SettleSheet(p, pay, u) { settling = null } }
}

/** A private conversation's own setting: a switch there counts at once, for everybody in it (§5). */
@Composable
private fun ConvSwitchSheet(p: ExpensePlace, onClose: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val busy = rememberBusy()
    var error by remember { mutableStateOf<String?>(null) }
    val can = convWrites(p.id)
    BelfrySheet(onDismiss = onClose) {
        if (!can || !p.maySet(session.community.expenses)) Text("Nothing to set here.", fontSize = 15.sp, color = c.muted)
        else {
            ExpenseSettingRows(p, ExpenseWords.settingNow(p.setting), { s -> busy.run({ error = plain(it) }) { error = null; session.setExpenses(p.id, if (s.on) "everyone" else "off", s.unit) } }, enabled = !busy.busy)
            Text(
                if (p.everyone.size == 2) "Either of you can turn it on or off, for both of you. Both of you can add expenses." else "Any of you can turn it on or off, for everyone here. All of you can add expenses.",
                fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp),
            )
            error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 8.dp)) }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Whether this device can write expenses in private conversation CONV now (as its to-dos: encrypted ones only). */
@Composable
internal fun convWrites(conv: String): Boolean {
    val session = LocalSession.current
    var can by remember(conv) { mutableStateOf(false) }
    LaunchedEffect(session, conv) { can = ExpensePlace.isConv(conv) && session.convTodosHere(conv) }
    return can
}

@Composable
private fun Balance(place: ExpensePlace, unit: String, b: Map<String, Long>, onSettle: (Expenses.Payment) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val me = world.me
    val n = b[me] ?: 0
    val pays = remember(b) { Expenses.settle(b) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).padding(16.dp).testTag("expenses-balance-$unit")) {
        Text(if (n > 0) "You are owed" else if (n < 0) "You owe" else if (pays.isNotEmpty()) "You are even" else "Everybody is even", fontSize = 15.sp, color = c.muted)
        Text(ExpenseWords.money(kotlin.math.abs(n), unit), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        for (p in pays.sortedBy { if (it.from == me || it.to == me) 0 else 1 }) {
            Hairline(Modifier.padding(vertical = 4.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(world.face(if (p.from == me) p.to else p.from), size = 30.dp)
                val sum = ExpenseWords.money(p.amount, unit)
                Text(
                    if (p.to == me) "${place.who(p.from)} pays you $sum" else if (p.from == me) "You pay ${place.who(p.to)} $sum" else "${place.who(p.from)} pays ${place.who(p.to)} $sum",
                    fontSize = 16.sp, color = c.text, modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                if (place.maySettle(p)) BusyButton("Settle", { onSettle(p) }, small = true, kind = ButtonKind.Ghost, modifier = Modifier.testTag("settle-${p.from}-${p.to}"))
            }
        }
    }
}

@Composable
private fun ExpenseRow(p: ExpensePlace, x: Expenses.Expense) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val v = x.now
    val part = world.expensePart(v)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.go(Routes.expense(p.id, x.id)) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("expense-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExpenseMark(v)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(shownLine(world.expenseName(v)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (v.removed) c.muted else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textDecoration = if (v.removed) TextDecoration.LineThrough else null)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarStack((v.payers + v.shares).map { it.who }.distinct().map { world.face(it) }, Modifier.padding(end = 6.dp), size = 18.dp, max = 4)
                Text(world.expensePaid(v), fontSize = 14.sp, color = c.muted)
            }
            for (s in listOfNotNull(p.waits(v.id), ExpenseWords.NOT_BY.takeIf { p.notBySteward(x) })) Text(s, fontSize = 13.sp, color = c.muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(ExpenseWords.money(v.amount, v.unit), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(if (v.removed) "removed" else part.text, fontSize = 14.sp, color = if (!v.removed && part.owed == true) sh.belfry.app.ui.cards.goingColor() else c.muted)
        }
    }
}

/** Settle: asked before it is recorded, the amount as the account works it out, or what was really paid (§6). */
@Composable
private fun SettleSheet(place: ExpensePlace, p: Expenses.Payment, unit: String, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    var text by remember { mutableStateOf(ExpenseWords.plain(p.amount, unit)) }
    var error by remember { mutableStateOf<String?>(null) }
    val amount = ExpenseWords.readAmount(text, unit)
    BelfrySheet(onDismiss = onClose, title = if (p.from == world.me) "You paid ${world.expenseWho(p.to)}" else if (p.to == world.me) "${world.expenseWho(p.from)} paid you" else "${world.expenseWho(p.from)} paid ${world.expenseWho(p.to)}") {
        AmountInput(text, { text = it }, unit, 34.sp, field = Modifier.testTag("settle-amount"))
        if (text.isNotBlank() && amount == null) Text(ExpenseWords.amountHint(unit), fontSize = 14.sp, color = c.muted)
        Text(ExpenseWords.MOVES + " Do this once it is paid.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(bottom = 8.dp)) }
        BusyButton(
            "Record it", {
                val n = amount ?: return@BusyButton
                session.addExpense(place.id, Expenses.Draft(Expenses.Type.TRANSFER, "", n, unit, world.dayOf(session.now()).toString(), listOf(Expenses.Part(p.from, n)), listOf(Expenses.Part(p.to, n)), Expenses.Split.AMOUNTS))
                onClose()
            },
            modifier = Modifier.fillMaxWidth().testTag("settle-record"), enabled = amount != null, onError = { error = plain(it) },
        )
    }
}

/** One record (board expenses/record): what it was, everybody's part, its receipt, its history, its comments. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpenseScreen(place: String, id: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val now by rememberNow()
    val p = expensePlace(place)
    val g = p?.group
    // one of mine gets its own id only once it is out: a screen open on the one it had before finds it
    val real = session.messageIdFor(id)
    val had = remember(id) { arrayOfNulls<Expenses.Expense>(1) }
    val x = p?.records.orEmpty().let { l -> l.firstOrNull { it.id == id || it.id == real } ?: had[0]?.let { h -> l.firstOrNull { it.author == h.author && it.at == h.at } } }
    if (x != null) had[0] = x
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var plus by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("expense-screen")) {
        TopBar(x?.let { ExpenseWords.kind(it.now.type) } ?: "Expense", subtitle = p?.name, navigation = { BackButton { nav.back() } }, actions = {
            if (x != null) IconAction(BelfryIcons.More, "More", { menu = true }, Modifier.testTag("expense-more"))
        })
        if (x == null || p == null) { EmptyState("This isn’t here", text = "Or it hasn’t reached this device yet.", icon = MoreIcons.receipt("eur")); return@Column }
        val v = x.now
        val mayEdit = p.mayChange(x)
        val failed = (listOf(x.id) + x.versions.map { it.id }).firstOrNull { p.waits(it) == ExpensePlace.NOT_SENT }
        val chat = rememberChatState("expense:" + x.id)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                ExpenseMark(v)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(shownLine(world.expenseName(v)), fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = if (v.removed) TextDecoration.LineThrough else null)
                    Text(ExpenseWords.money(v.amount, v.unit), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                }
            }
            if (v.removed) {
                Text("Removed. It no longer counts.", fontSize = 15.sp, color = c.text)
                if (mayEdit) BusyButton("Put it back", { session.restoreExpense(p.id, x) }, small = true, kind = ButtonKind.Ghost, onError = { error = plain(it) })
            }
            if (failed != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Not sent.", fontSize = 15.sp, color = c.danger, modifier = Modifier.padding(end = 8.dp))
                BusyButton("Try again", { session.retry(failed) }, small = true, kind = ButtonKind.Ghost)
            } else p.waits(v.id)?.let { Text(it, fontSize = 14.sp, color = c.muted) }
            error?.let { Text(it, fontSize = 14.sp, color = c.danger) }
            if (p.notBySteward(x)) Text(ExpenseWords.NOT_BY, fontSize = 14.sp, color = c.muted)
            fun name(k: String) = if (k == world.me) "You" else world.displayName(k)
            Fact(if (v.type == Expenses.Type.INCOME) "Received by" else if (v.type == Expenses.Type.TRANSFER) "From" else "Paid by", v.payers.joinToString(", ") { name(it.who) + if (v.payers.size > 1) " " + ExpenseWords.money(it.amount, v.unit) else "" })
            if (v.type == Expenses.Type.TRANSFER) Fact("To", name(v.shares[0].who))
            Fact("When", expenseDay(v.date, world.dayOf(now)))
            if (v.type != Expenses.Type.TRANSFER) {
                Fact(if (v.type == Expenses.Type.INCOME) "Belongs to" else "Split", ExpenseWords.split(v.split))
                SectionTitle("Shares")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (s in v.shares) Column(Modifier.widthIn(min = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(world.face(s.who), size = 46.dp)
                        Text(p.who(s.who), fontSize = 13.sp, color = c.text)
                        Text(ExpenseWords.money(s.amount, v.unit), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    }
                }
            }
            if (v.files.isNotEmpty()) {
                SectionTitle("Receipt")
                CompositionLocalProvider(LocalPosted provides Posted(v.by, v.at)) { MediaList(Imeta.media(v.files), chat) }
            }
            SectionTitle("History")
            Text("${world.expenseWho(x.author)} added it · ${ChatFormat.short(world, x.at, now)}", fontSize = 15.sp, color = c.muted)
            x.versions.zipWithNext { a, b ->
                val words = ExpenseWords.history(a, b)
                if (words.isNotEmpty()) Text("${world.expenseWho(b.by)} $words · ${ChatFormat.short(world, b.at, now)}", fontSize = 15.sp, lineHeight = 20.sp, color = c.muted, modifier = Modifier.padding(top = 6.dp))
            }
            if (x.comments.isNotEmpty()) SectionTitle("Comments")
            for (m in x.comments) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("expense-comment"), verticalAlignment = Alignment.Top) {
                Box(Modifier.clickable(role = Role.Button, onClickLabel = "Open the profile") { nav.go(Routes.profile(m.by)) }) { Avatar(world.face(m.by), size = 32.dp) }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(world.displayName(m.by) + " · " + ChatFormat.short(world, m.at, now), fontSize = 13.sp, color = c.muted)
                    val media = Imeta.media(m.files)
                    val text = Imeta.textWithout(m.text, media).trim()
                    if (text.isNotEmpty()) MarkdownText(text, fontSize = 15.sp)
                    CompositionLocalProvider(LocalPosted provides Posted(m.by, m.at)) { MediaList(media, chat) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        chat.viewer?.let { ImageViewer(it) { chat.viewer = null } }
        val waiting = p.waits(x.id) != null
        if (g != null && (g.archived || world.needsJoinBar(g) || world.readOnlyClosed(g) || world.isLocked(g.id) || world.me in world.readingOnly)) Spacer(Modifier.navigationBarsPadding())
        else if (waiting) Text("You can comment on it once it is sent.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(16.dp).navigationBarsPadding())
        else {
            val composer = rememberComposerState(x.id)
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Composer(
                    composer, placeholder = "Comment", onSend = { text, files, picked, _ -> session.commentExpense(p.id, x, text, files, picked) },
                    modifier = Modifier.testTag("expense-comment-box"), onPlus = { plus = true }, groupId = g?.id, draftKey = ComposerDraft.todo(x.id), limit = TextLimit.COMMENT,
                )
            }
            if (plus) FilesPlusSheet(composer, onClose = { plus = false }) { text, file, picked ->
                TextLimit.COMMENT.error(text)?.let { throw sh.belfry.core.engine.ActionException("too_long", it) }
                session.commentExpense(p.id, x, text, listOf(file), picked)
            }
        }
        if (menu) BelfrySheet(onDismiss = { menu = false }, title = shownLine(world.expenseName(v))) {
            ActionGroup {
                if (mayEdit && !v.removed) ActionRow("Edit", { menu = false; editing = true }, icon = BelfryIcons.Edit, modifier = Modifier.testTag("expense-menu-edit"))
                if (!waiting && g != null) ActionRow("Copy link", { copyText(context, session.community.expenseLink(g.id, x.id), "Link"); menu = false }, icon = BelfryIcons.Link)
                if (mayEdit && !v.removed) ActionRow("Remove…", { menu = false; removing = true }, icon = BelfryIcons.Trash, danger = true, modifier = Modifier.testTag("expense-menu-remove"))
            }
        }
        if (editing) ExpenseSheet(p, x) { editing = false }
        if (removing) {
            val left = world.pending(x.id)?.let { it.tries == 0 && it.signedOnce == null } == true
            ConfirmSheet(
                "Remove “${world.expenseName(v)}”?", "Remove",
                onConfirm = {
                    try { session.removeExpense(p.id, x); removing = false; if (left) nav.back() } catch (e: sh.belfry.core.engine.ActionException) { removing = false; error = e.message }
                },
                onDismiss = { removing = false }, confirmTag = "expense-remove",
                message = if (left) "It was not sent yet: nothing is left of it." else "It will no longer count, for anyone. It stays in the history and can be put back.",
            )
        }
    }
}

@Composable
private fun Fact(k: String, v: String) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(k, fontSize = 16.sp, color = c.muted, modifier = Modifier.padding(end = 16.dp))
        Text(v, fontSize = 16.sp, color = c.text, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
    }
    Hairline()
}
