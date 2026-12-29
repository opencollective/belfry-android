package sh.belfry.app.ui.expenses

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.Segmented
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.kit.shownLine
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.ExpenseForm
import sh.belfry.core.model.ExpensePlace
import sh.belfry.core.model.ExpenseWords
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.FeedItem
import sh.belfry.core.model.Reads
import sh.belfry.core.model.reads
import sh.belfry.core.model.expenseDay
import sh.belfry.core.model.expenseName
import sh.belfry.core.model.expensePart
import sh.belfry.core.model.cardLine
import sh.belfry.core.model.expensePlace
import sh.belfry.core.model.who
import sh.belfry.core.model.expenseWho

/* The small parts of expenses (docs/expenses.md §7; boards expenses/quick-*, account, record): the web's ExpenseBits / ExpenseSettings. */

/** Up to four small faces, each over the one before, as wide as they look (the kit's stack keeps room for them side by side). */
@Composable
internal fun Faces(who: List<String>, size: androidx.compose.ui.unit.Dp) {
    val c = Belfry.colors
    val world = LocalWorld.current
    Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(-size * 0.25f)) {
        for (k in who.take(4)) Box(Modifier.clip(CircleShape).background(c.bg).padding(1.5.dp)) { Avatar(world.face(k), size = size) }
    }
}

/** A record's own emoji, else the receipt (two arrows for a transaction). */
@Composable
internal fun ExpenseMark(v: Expenses.Version, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val emoji = ExpenseWords.leadEmoji(v.title).first
    Box(modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(c.surface), contentAlignment = Alignment.Center) {
        if (emoji.isNotEmpty()) Text(emoji, fontSize = 20.sp)
        else Icon(if (v.type == Expenses.Type.TRANSFER) MoreIcons.Swap else MoreIcons.receipt(v.unit), contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
    }
}

/** The account of ID: a channel or group, or a private conversation (`n:…`). */
@Composable
internal fun expensePlace(id: String): ExpensePlace? {
    val world = LocalWorld.current
    val dms = LocalDms.current
    if (!ExpensePlace.isConv(id)) return remember(world, id) { world.expensePlace(id) }
    val names = sh.belfry.core.model.ConvTodos.people(id, world.me).orEmpty().filter { it != world.me }.joinToString(", ") { world.displayName(it) }
    return remember(world, dms, id, names) { ExpensePlace.of(world, id, names, dms.expenses[id]) }
}

@Composable
fun InPlace(id: String, content: @Composable (ExpensePlace) -> Unit) { expensePlace(id)?.let { content(it) } }

/** A record in the conversation (board quick/recorded): what it was, who paid and for whom, my part of it, and Edit. */
@Composable
fun ExpenseCard(p: ExpensePlace, x: Expenses.Expense) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val v = x.now
    var editing by remember(x.id) { mutableStateOf(false) }
    val made = world.dayOf(x.at)
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(shape).border(1.dp, c.line, shape).testTag("expense-card")) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open it") { nav.go(Routes.expense(p.id, x.id)) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExpenseMark(v)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(shownLine(world.expenseName(v)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    p.cardLine(x) + " · " + if (v.date == made.toString()) ChatFormat.time(world, x.at) else expenseDay(v.date, made),
                    fontSize = 13.sp, lineHeight = 17.sp, color = c.muted,
                )
            }
            Text(ExpenseWords.money(v.amount, v.unit), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        }
        Hairline(Modifier.padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val each = if (v.split == Expenses.Split.EQUAL && v.shares.map { it.amount }.distinct().size == 1) ExpenseWords.money(v.shares[0].amount, v.unit) + " each · " else ""
            Text(each + world.expensePart(v).text + (p.waits(x.now.id)?.let { " · $it" } ?: ""), fontSize = 14.sp, color = c.muted, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (p.mayChange(x)) Text(
                "Edit", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { editing = true }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("expense-edit"),
            )
        }
    }
    if (editing) ExpenseSheet(p, x) { editing = false }
}

/** What of expenses stands in a private conversation. */
@Composable
internal fun ConvExpense(p: ExpensePlace, r: FeedItem) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    when (r) {
        is FeedItem.Money -> ExpenseCard(p, r.x)
        is FeedItem.MoneyLine -> ExpenseLine(p, r)
        is FeedItem.MoneySwitch -> QuietLine(r.unit, world.expenseWho(r.who) + " " + r.words, r.at) { nav.go(Routes.expenses(p.id)) }
        else -> Unit
    }
}

/** A change of one in the conversation: "Ana changed Dinner: €42.00 → €45.00"; a tap opens the record. */
@Composable
fun ExpenseLine(p: ExpensePlace, l: FeedItem.MoneyLine) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val v = l.v
    val was = l.was
    val name = shownLine(world.expenseName(v))
    val sum = ExpenseWords.money(v.amount, v.unit)
    val words = if (was == null) "added ${when (v.type) { Expenses.Type.EXPENSE -> "an expense"; Expenses.Type.INCOME -> "income"; Expenses.Type.TRANSFER -> "a transaction" }}: $name · $sum · Removed"
    else {
        val changed = Expenses.changed(was, v)
        val what = ExpenseWords.changes(was, v)
        when {
            "removed" in changed -> "removed $name · $sum"
            "restored" in changed -> "put back $name · $sum"
            "amount" in changed -> "changed $name: ${ExpenseWords.money(was.amount, was.unit)} → $sum" + if (what.isEmpty()) "" else ", and $what"
            else -> "changed $what of $name"
        }
    }
    QuietLine(v.unit, world.expenseWho(v.by) + " " + words + (p.waits(v.id)?.let { " · $it" } ?: ""), v.at) { nav.go(Routes.expense(p.id, l.x.id)) }
}

@Composable
private fun QuietLine(unit: String, words: String, at: Long, onOpen: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open it", onClick = onOpen).heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 6.dp).testTag("expense-line"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MoreIcons.receipt(unit), contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        Text(words, fontSize = 14.sp, color = c.text, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
        Text(ChatFormat.time(LocalWorld.current, at), fontSize = 12.sp, color = c.faint)
    }
}

/**
 * The people of a place on one line that scrolls sideways: a tap picks; ONE of them, or several. [leftToo]: who left and isn't settled
 * can still be the other side of a transaction (EXP-21); [only]: nobody else can be picked.
 */
@Composable
internal fun PeopleLine(
    p: ExpensePlace, picked: List<String>, onPick: (String) -> Unit, modifier: Modifier = Modifier,
    one: Boolean = false, without: String? = null, leftToo: Boolean = false, only: List<String>? = null, onAll: (() -> Unit)? = null,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    var finding by remember { mutableStateOf(false) }
    val opened = remember { picked.filter { it.isNotEmpty() } } // (as it was opened: nobody jumps away under the finger)
    val owing = if (leftToo) Expenses.balances(p.counted).values.flatMap { it.keys }.filter { !p.isHere(it) } else emptyList()
    val l = (only ?: (opened.filter { it !in p.faces } + p.faces + picked.filter { it.isNotEmpty() } + owing).distinct()).filter { it != without }
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("expense-people"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in l) {
            val on = k in picked
            Row(
                Modifier.clip(CircleShape).background(if (on) c.surface2 else c.surface).border(if (on) 1.5.dp else 0.dp, if (on) c.text else c.surface, CircleShape)
                    .selectable(on, role = if (one) Role.RadioButton else Role.Checkbox) { onPick(k) }.heightIn(min = 44.dp).padding(start = 6.dp, end = 14.dp).testTag("expense-who-$k"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(world.face(k), size = 30.dp)
                Text(p.who(k), fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = c.text, modifier = Modifier.padding(start = 8.dp))
                if (on) Icon(BelfryIcons.Check, contentDescription = null, tint = c.text, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
        }
        if (onAll != null) Pill("Everyone", onAll)
        if (p.large && only == null) Pill("Find") { finding = true }
    }
    if (finding) FindPerson(p, without, onPick = { finding = false; if (one || it !in picked) onPick(it) }) { finding = false }
}

@Composable
internal fun Pill(text: String, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(Modifier.clip(CircleShape).background(c.surface).clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 15.sp, color = c.text)
    }
}

@Composable
private fun FindPerson(p: ExpensePlace, without: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val world = LocalWorld.current
    var q by remember { mutableStateOf("") }
    val people = p.everybody
    BelfrySheet(onDismiss = onClose, title = "Find") {
        BelfryTextField(q, { q = it }, placeholder = "Search", autoFocus = true)
        Spacer(Modifier.height(12.dp))
        val s = q.trim().lowercase()
        val found = people.filter { it != without && world.displayName(it).lowercase().contains(s) }.take(20)
        if (found.isEmpty()) Text("Nobody by that name here.", fontSize = 14.sp, color = Belfry.colors.muted)
        else ActionGroup { for (k in found) ActionRow(if (k == world.me) "You" else world.displayName(k), onClick = { onPick(k) }) }
    }
}

/** How it is split, and a row for each person: their parts or their amount, and what it comes to. */
@Composable
internal fun SplitRows(p: ExpensePlace, f: ExpenseForm, unit: String, set: (ExpenseForm) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val shares = f.work(unit).shares
    val all = Expenses.Split.entries
    Column(Modifier.fillMaxWidth()) {
        Segmented(all.map(ExpenseWords::split), all.indexOf(f.split), { set(f.splitBy(all[it], unit)) }, Modifier.testTag("expense-split"))
        for (k in f.people) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(world.face(k), size = 30.dp)
            val name = p.who(k)
            Text(name, fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
            if (f.split == Expenses.Split.PARTS) {
                val w = f.weights[k] ?: 1
                fun to(n: Int) = set(f.copy(weights = f.weights + (k to n)))
                Step("−", "$name: one part less", w > 1) { to(w - 1) }
                Text("×$w", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(horizontal = 8.dp))
                Step("+", "$name: one part more", w < Expenses.WEIGHT_MAX) { to(w + 1) }
            }
            if (f.split == Expenses.Split.AMOUNTS) AmountInput(f.amounts[k].orEmpty(), { set(f.copy(amounts = f.amounts + (k to it))) }, unit, 16.sp, Modifier.testTag("expense-share-$k"), label = "$name: amount")
            else Text(shares?.firstOrNull { it.who == k }?.let { ExpenseWords.money(it.amount, unit) }.orEmpty(), fontSize = 15.sp, color = c.text, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun Step(sign: String, label: String, on: Boolean, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(
        Modifier.size(44.dp).clickable(enabled = on, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label }.padding(4.dp).clip(CircleShape).background(c.surface).alpha(if (on) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) { Text(sign, fontSize = 18.sp, color = c.text) }
}

/** An amount with its currency's sign, as wide as what is typed. */
@Composable
internal fun AmountInput(value: String, onChange: (String) -> Unit, unit: String, size: TextUnit, modifier: Modifier = Modifier, label: String = "Amount in ${ExpenseWords.currencyName(unit)}", field: Modifier = Modifier, enabled: Boolean = true) {
    val c = Belfry.colors
    val bad = value.isNotBlank() && ExpenseWords.readAmount(value, unit) == null
    Row(modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(ExpenseWords.sign(unit), fontSize = size, fontWeight = FontWeight.SemiBold, color = if (value.isEmpty()) c.muted else c.text)
        BasicTextField(
            value, onChange, enabled = enabled, singleLine = true, cursorBrush = SolidColor(c.text),
            textStyle = TextStyle(fontSize = size, fontWeight = FontWeight.SemiBold, color = if (bad) c.danger else c.text),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = field.width(IntrinsicSize.Min).widthIn(min = 24.dp).semantics { contentDescription = label },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(ExpenseWords.plain(0, unit), fontSize = size, fontWeight = FontWeight.SemiBold, color = c.faint, maxLines = 1, softWrap = false)
                    inner()
                }
            },
        )
    }
}

/** What isn't right yet, or null: said under the amount. */
internal fun expenseHint(f: ExpenseForm, unit: String, asks: Boolean): String? {
    val w = f.work(unit)
    return when {
        f.amount.isNotBlank() && w.amount == null -> ExpenseWords.amountHint(unit)
        w.amount == null || f.transfer || asks -> null
        f.split != Expenses.Split.AMOUNTS -> if (w.shares == null) "Too small to give everybody a part." else null
        w.left > 0 -> ExpenseWords.money(w.left, unit) + " left to place"
        w.left < 0 -> ExpenseWords.money(-w.left, unit) + " too much"
        w.blank -> "Give everybody an amount, or leave them out."
        else -> null
    }
}

/** A channel's or group's settings: expenses on or off, the currency, who can read them, who can add (§5). Saved with the rest. */
@Composable
fun ExpenseSettingRows(p: ExpensePlace, value: Expenses.Setting, onChange: (Expenses.Setting) -> Unit, enabled: Boolean) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    if (!p.maySet(session.community.expenses)) return
    val g = p.group
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("expense-settings")) {
        SectionTitle("Expenses")
        ActionGroup {
            SwitchRow("Expenses", value.on, { onChange(value.copy(on = it)) }, enabled = enabled, modifier = Modifier.testTag("expenses-switch"))
            if (value.on) {
                val sign = ExpenseWords.sign(value.unit)
                ActionRow("Currency", onClick = { picking = true }, value = value.unit.uppercase() + if (sign == value.unit.uppercase()) "" else " · $sign", chevron = true, enabled = enabled, modifier = Modifier.testTag("expenses-currency"))
            }
        }
        if (value.on) {
            Text(
                if (g == null || g.isPrivate) when (world.reads(g?.members ?: p.everyone)) {
                    is Reads.Belfry -> "Your belfry can read these amounts."
                    Reads.Unknown -> "Not known yet if your belfry can read these amounts. This device finds out once it reaches the belfry."
                    else -> if (g != null) "Only the people in ${g.name} can read these amounts." else if (p.everyone.size == 2) "Only you and ${p.name} can read these amounts." else "Only the ${p.everyone.size} people here can read these amounts."
                } else "Every member of ${world.ctx.communityName.ifEmpty { "this belfry" }} can read these amounts.",
                fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp),
            )
            if (g != null) {
            SectionTitle("Who can add expenses")
            Segmented(listOf("Stewards", "Everyone"), if (value.who == "everyone") 1 else 0, { onChange(value.copy(who = if (it == 1) "everyone" else "stewards")) }, Modifier.testTag("expenses-who"), enabled = enabled)
            Text("Whoever can add can also change and remove any record. Every change stays in its history.", fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    if (picking) CurrencySheet(value.unit, onPick = { onChange(value.copy(unit = it)); picking = false }) { picking = false }
}

@Composable
private fun CurrencySheet(value: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val all = remember(value) { (listOf(value, ExpenseWords.deviceCurrency(), "eur", "usd", "gbp", "chf") + Expenses.UNITS.keys.sorted()).distinct().map { it to ExpenseWords.currencyName(it) } }
    BelfrySheet(onDismiss = onClose, title = "Currency") {
        BelfryTextField(q, { q = it }, placeholder = "Search")
        Spacer(Modifier.height(12.dp))
        val s = q.trim().lowercase()
        val shown = all.filter { (u, n) -> u.contains(s) || n.lowercase().contains(s) }
        if (shown.isEmpty()) Text("No currency by that name.", fontSize = 14.sp, color = Belfry.colors.muted)
        else ActionGroup { for ((u, n) in shown) ActionRow(n, onClick = { onPick(u) }, value = u.uppercase(), icon = if (u == value) BelfryIcons.Check else null) }
        Text("Records already here keep the currency they were made in.", fontSize = 13.sp, color = Belfry.colors.muted, modifier = Modifier.padding(top = 8.dp))
    }
}
