package sh.belfry.app.ui.expenses

import sh.belfry.app.ui.panes.PlusRound
import sh.belfry.app.ui.panes.PlusFoot
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.PickedPhoto
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.Keep
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.Segmented
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.rememberFormDraft
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.addExpense
import sh.belfry.core.engine.changeExpense
import sh.belfry.core.model.ExpenseForm
import sh.belfry.core.model.ExpensePlace
import sh.belfry.core.model.who
import sh.belfry.core.model.ExpenseWords
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.FormDrafts
import sh.belfry.core.model.expenseDay
import sh.belfry.core.model.expenseWho
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.paidBack
import java.time.LocalDate

private const val PHOTOS_MAX = 4
private val TITLE = Expenses.TITLE_MAX - 12
internal fun plain(e: Throwable): String = e.message?.takeIf { _ -> e is sh.belfry.core.engine.ActionException || e is sh.belfry.core.dm.DmException } ?: "That did not work. Try again."

/** Photos of a receipt: picked, drawn again without what the camera wrote in them (the place, the time: §7). Returns what opens the picker. */
@Composable
private fun receiptPicker(into: SnapshotStateList<PickedPhoto>, max: Int, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(PHOTOS_MAX)) { uris ->
        scope.launch {
            for ((i, u) in uris.withIndex()) if (into.size < max) Photos.load(context, u, i)?.let(into::add) ?: onError("A photo could not be read.")
        }
    }
    return { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

@Composable
private fun Thumbs(photos: SnapshotStateList<PickedPhoto>, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        photos.toList().forEachIndexed { i, p ->
            Box(Modifier.size(70.dp)) {
                Image(p.thumb, contentDescription = "Photo ${i + 1} of the receipt", contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).align(Alignment.BottomStart).clip(RoundedCornerShape(10.dp)))
                Box(
                    Modifier.align(Alignment.TopEnd).size(24.dp).clip(CircleShape).background(c.accent).clickable(role = Role.Button) { photos.remove(p) },
                    contentAlignment = Alignment.Center,
                ) { Icon(BelfryIcons.Close, contentDescription = "Remove this photo", tint = c.onAccent, modifier = Modifier.size(12.dp)) }
            }
        }
    }
}

/** What outlives a new expense put away ([QuickExpense]): its receipt photos (its fields are a draft on the device). [sending]: not put away now. */
@Stable
class ExpenseInput {
    val photos = mutableStateListOf<PickedPhoto>()
    var sending by mutableStateOf(false)
}

/**
 * Recording an expense where a message is written (Xavier, 29 Dec 2026; boards expenses/quick-*): "[You] paid €42.00 for [everyone]",
 * under it each one's part and how it is split, then what it was for; the row under it says what is sent and where. First record it;
 * anything can be changed here, or later (Edit expense). ✕ leaves.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickExpense(
    p: ExpensePlace, input: ExpenseInput, type: Expenses.Type, onType: (Expenses.Type) -> Unit, onClose: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier,
    /** What was typed as a message goes along as [title]; "Message" in the chip takes it back. */
    title: String = "", onMessage: ((String) -> Unit)? = null,
    /** Inside a card that has its own frame (the round plus). */
    bare: Boolean = false,
    /** …and that puts the cursor itself, in what it was for: the amount's keyboard has another height (UI-143). */
    focus: FocusRequester? = null,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val unit = p.setting?.unit ?: p.unit
    val faces = p.faces
    val today = world.dayOf(session.now()).toString()
    var f by remember(p.id) { mutableStateOf(ExpenseForm.fresh(p, type, today).copy(title = title)) }
    val draft = rememberFormDraft(FormDrafts.expense(p.id)) { kept -> f = f.restored(kept).ofType(type, faces).let { if (title.isEmpty()) it else it.copy(title = title) } }
    draft.Keep(*f.fields())
    LaunchedEffect(type) { if (f.type != type) f = f.ofType(type, faces) }
    // agents are never in it, also when one is known as an agent only later (EXP-51)
    val agents = (f.people + f.payer + f.to).filter { it != world.me && world.isAgent(it) }
    LaunchedEffect(agents) { if (agents.isNotEmpty()) f = f.copy(people = f.people - agents.toSet(), payer = if (f.payer in agents) world.me else f.payer, to = if (f.to in agents) "" else f.to) }
    var open by remember { mutableStateOf("") }
    fun toggle(x: String) { open = if (open == x) "" else x }
    val photos = input.photos
    var error by remember { mutableStateOf<String?>(null) }
    val pick = receiptPicker(photos, PHOTOS_MAX) { error = it }
    val busy = rememberBusy()
    DisposableEffect(busy.busy) { input.sending = busy.busy; onDispose { input.sending = false } }
    val amountFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focus == null) runCatching { amountFocus.requestFocus() } }
    BackHandler { if (open.isNotEmpty()) open = "" else onClose() }

    val work = f.work(unit)
    val asks = f.asks(p.large)
    val everyone = !p.large && f.people.toSet() == faces.toSet()
    fun low(k: String) = if (k == world.me) "you" else p.who(k)
    val whom = when {
        asks -> "whom?"
        f.transfer -> low(f.to)
        everyone -> if (faces.size == 2) "both" else "everyone"
        f.people.size == 1 -> low(f.people[0])
        else -> "${f.people.size} people"
    }
    val shares = work.shares?.map { it.amount }.orEmpty()
    val each = when {
        shares.isEmpty() || f.transfer || asks -> null
        f.split == Expenses.Split.EQUAL || shares.min() == shares.max() -> ExpenseWords.money(shares.max(), unit) + " each"
        else -> "From ${ExpenseWords.money(shares.min(), unit)} to ${ExpenseWords.money(shares.max(), unit)}"
    }
    val hint = expenseHint(f, unit, asks)
    val income = f.type == Expenses.Type.INCOME
    val send: () -> Unit = {
        val d = if (asks) null else f.draft(world, unit)
        if (d != null) busy.run({ error = plain(it) }) {
            error = null
            session.addExpense(p.id, d, photos.map { it.attachment })
            draft.clear()
            photos.clear()
            onDone()
        }
    }
    val shape = RoundedCornerShape(24.dp)
    val side = if (bare) 16.dp else 4.dp
    Column(modifier.fillMaxWidth().then(if (bare) Modifier else Modifier.background(c.bg)).padding(horizontal = if (bare) 0.dp else 8.dp, vertical = if (bare) 0.dp else 8.dp)) {
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        Column(Modifier.fillMaxWidth().then(if (bare) Modifier else Modifier.clip(shape).border(1.dp, c.text, shape)).heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(if (bare) 0.dp else 8.dp).testTag("quick-expense")) {
            if (photos.isNotEmpty()) Thumbs(photos, Modifier.padding(start = 4.dp, bottom = 4.dp))
            FlowRow(Modifier.fillMaxWidth().padding(start = side, end = side, top = if (bare) 8.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                Who(p.who(f.payer), open == "payer", "quick-payer", (if (income) "Received by " else "Paid by ") + p.who(f.payer) + ": change", bare) { toggle("payer") }
                Word(if (income) "received" else "paid")
                AmountInput(f.amount, { f = f.copy(amount = it) }, unit, 20.sp, if (bare) Modifier.clip(CircleShape).background(c.surface).padding(horizontal = 12.dp) else Modifier, field = Modifier.focusRequester(amountFocus).testTag("quick-amount"), enabled = !busy.busy)
                Word(if (f.transfer) "to" else "for")
                Who(whom, open == "whom" || (asks && work.amount != null), "quick-whom", (if (f.transfer) "To " else "For ") + whom + ": change", bare) { toggle("whom") }
            }
            if (hint != null || each != null) Row(Modifier.padding(horizontal = side), verticalAlignment = Alignment.CenterVertically) {
                Text(hint ?: each!!, fontSize = 14.sp, color = c.muted, modifier = Modifier.weight(1f, fill = false).testTag("quick-each"))
                if (!f.transfer && work.amount != null && !asks) Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Change how it is split") { toggle("split") }.heightIn(min = 44.dp).padding(horizontal = 8.dp).testTag("quick-split"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("· ", fontSize = 14.sp, color = c.muted)
                    Text(ExpenseWords.split(f.split), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Icon(BelfryIcons.ChevronDown, contentDescription = null, tint = c.text, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                }
            }
            when (open) {
                "payer" -> PeopleLine(p, listOf(f.payer), { k -> f = f.copy(payer = k, to = if (f.to == k) "" else f.to); open = "" }, Modifier.padding(horizontal = if (bare) 12.dp else 0.dp, vertical = 6.dp), one = true, leftToo = f.transfer)
                "whom" -> if (f.transfer) PeopleLine(p, listOf(f.to), { f = f.copy(to = it); open = "" }, Modifier.padding(horizontal = if (bare) 12.dp else 0.dp, vertical = 6.dp), one = true, without = f.payer, leftToo = true)
                else PeopleLine(p, f.people, { f = f.toggled(it) }, Modifier.padding(horizontal = if (bare) 12.dp else 0.dp, vertical = 6.dp), onAll = if (p.large || everyone) null else ({ f = f.copy(people = faces) }))
                "split" -> if (!f.transfer) SplitRows(p, f, unit) { f = it }
            }
            BasicTextField(
                f.title, { if (it.length <= TITLE) f = f.copy(title = it) }, enabled = !busy.busy, maxLines = 4, cursorBrush = SolidColor(c.text),
                textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = c.text), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier).padding(horizontal = if (bare) 16.dp else 6.dp, vertical = 10.dp).testTag("quick-title").semantics { contentDescription = "Title" },
                decorationBox = { inner -> Box { if (f.title.isEmpty()) Text(if (f.transfer) "What for (optional)" else "What was it for?", fontSize = 16.sp, color = if (bare) c.muted else c.faint); inner() } },
            )
            val ok = work.ok && !asks && !busy.busy
            // the card says what it is and where in its title; its foot is the card's own
            if (bare) PlusFoot {
                PlusRound(MoreIcons.Camera, "Add a photo of the receipt", "quick-photo", !busy.busy && photos.size < PHOTOS_MAX, filled = false, onClick = pick)
                PlusRound(BelfryIcons.ArrowUp, "Record it", "quick-send", ok, filled = true, busy = busy.busy, onClick = send)
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Round(BelfryIcons.Close, "Close", onClick = onClose)
                Box(Modifier.weight(1f)) {
                    var types by remember { mutableStateOf(false) }
                    Row(
                        Modifier.clip(CircleShape).background(c.surface).clickable(role = Role.Button, onClickLabel = "Change what is sent") { types = true }.heightIn(min = 40.dp).padding(horizontal = 14.dp).testTag("quick-type"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(ExpenseWords.kind(f.type), fontSize = 15.sp, color = c.text)
                        Text((if (p.group == null) " with " else " in ") + p.name, fontSize = 15.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(types, onDismissRequest = { types = false }, containerColor = c.bg) {
                        for (t in Expenses.Type.entries) DropdownMenuItem(text = { Text(ExpenseWords.kind(t), color = c.text) }, onClick = { types = false; open = ""; onType(t) }, modifier = Modifier.testTag("quick-type-${t.key}"))
                        if (onMessage != null) DropdownMenuItem(text = { Text("Message", color = c.text) }, onClick = { types = false; draft.clear(); photos.clear(); onMessage(f.title) }, modifier = Modifier.testTag("quick-type-message"))
                    }
                }
                Round(MoreIcons.Camera, "Add a photo of the receipt", on = !busy.busy && photos.size < PHOTOS_MAX, onClick = pick)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(if (ok) c.accent else c.surface2).clickable(enabled = ok, role = Role.Button, onClick = send).testTag("quick-send").semantics { contentDescription = "Record it" },
                    contentAlignment = Alignment.Center,
                ) { if (busy.busy) Spinner(size = 18.dp) else Icon(BelfryIcons.ArrowUp, contentDescription = null, tint = if (ok) c.onAccent else c.faint, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@Composable
private fun Word(t: String) = Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) { Text(t, fontSize = 16.sp, color = Belfry.colors.text) }

@Composable
private fun Who(name: String, on: Boolean, tag: String, label: String, soft: Boolean = false, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).testTag(tag).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (on) c.onAccent else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(CircleShape).background(if (on) c.accent else if (soft) c.surface else c.surface2).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

@Composable
private fun Round(icon: ImageVector, label: String, on: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(Modifier.size(40.dp).clip(CircleShape).background(c.surface2).clickable(enabled = on, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = if (on) c.text else c.faint, modifier = Modifier.size(22.dp))
    }
}

/** Edit expense (boards quick/change, -change-parts): title and amount on top, a closed row for each other thing, Save under them. */
@Composable
fun ExpenseSheet(p: ExpensePlace, edit: Expenses.Expense, onClose: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    // the version it was opened on: somebody else's change meanwhile is said, never written over unseen
    var base by remember(edit.id) { mutableStateOf(edit.now) }
    val now = p.record(edit.id)?.now
    val theirs = now?.takeIf { it.id != base.id && it.by != world.me }
    val unit = base.unit
    var f by remember(edit.id) { mutableStateOf(ExpenseForm.of(edit.now)) }
    var keep by remember(edit.id) { mutableStateOf(edit.now.files) }
    val photos = remember { mutableStateListOf<PickedPhoto>() }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf("") }
    val busy = rememberBusy()
    val pick = receiptPicker(photos, PHOTOS_MAX - keep.size) { error = it }
    var picking by remember { mutableIntStateOf(0) }
    // several people paid (another app's record): their parts stay as they are while the amount does
    val several = base.payers.takeIf { it.size > 1 && !f.transfer && f.payer == it[0].who }
    // my own repayment where only stewards add: it stays one between the same two people (§5)
    val own = !p.mayAdd
    val two = if (own) listOf(edit.now.payers[0].who, edit.now.shares[0].who) else null
    val faces = p.faces
    val today = world.dayOf(session.now())
    val draft = f.draft(world, unit, several, keep)
    val payersFit = several == null || several.sumOf { it.amount } == f.work(unit).amount

    BelfrySheet(onDismiss = { if (!busy.busy) onClose() }, title = "Edit " + ExpenseWords.kind(f.type).lowercase(), modifier = Modifier.testTag("expense-sheet")) {
        if (theirs != null) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface).padding(12.dp)) {
            Text(world.expenseWho(theirs.by) + " changed this since you opened it: " + ExpenseWords.history(base, theirs).removePrefix("changed ").ifEmpty { "nothing you see here" } + ".", fontSize = 15.sp, color = c.text)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BusyButton("Start from theirs", { base = theirs; f = ExpenseForm.of(theirs); keep = theirs.files }, small = true)
                BusyButton("Keep what I typed", { base = theirs }, small = true, kind = ButtonKind.Ghost)
            }
        }
        BasicTextField(
            f.title, { if (it.length <= Expenses.TITLE_MAX) f = f.copy(title = it) }, enabled = !busy.busy, singleLine = true, cursorBrush = SolidColor(c.text),
            textStyle = TextStyle(fontSize = 18.sp, color = c.text), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("expense-title").semantics { contentDescription = "Title" },
            decorationBox = { inner ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExpenseMark(base.copy(title = f.title, type = f.type)); Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f)) { if (f.title.isEmpty()) Text(if (f.transfer) world.paidBack(f.payer, f.to).ifEmpty { "What for (optional)" } else "What was it for?", fontSize = 18.sp, color = c.faint); inner() }
                }
            },
        )
        AmountInput(f.amount, { f = f.copy(amount = it) }, unit, 34.sp, Modifier.padding(vertical = 8.dp), field = Modifier.testTag("expense-amount"), enabled = !busy.busy)
        (if (!payersFit && f.work(unit).amount != null) "Several people paid this one: the amount has to stay the same, or pick one person." else expenseHint(f, unit, f.asks(false)))?.let {
            Text(it, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        @Composable
        fun Line(key: String, label: String, value: String, faces: List<String> = emptyList(), body: @Composable () -> Unit) {
            Hairline()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Change it") { open = if (open == key) "" else key }.heightIn(min = 52.dp).testTag("expense-row-$key"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, fontSize = 16.sp, color = c.muted, modifier = Modifier.width(104.dp))
                if (faces.isNotEmpty()) Faces(faces, 26.dp)
                Text(value, fontSize = 16.sp, color = c.text, modifier = Modifier.weight(1f))
                Icon(if (open == key) BelfryIcons.ChevronDown else BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(18.dp))
            }
            if (open == key) Box(Modifier.fillMaxWidth().padding(bottom = 12.dp)) { body() }
        }
        fun name(k: String) = if (k.isEmpty()) "Nobody yet" else p.who(k)
        Line("payer", if (f.transfer) "From" else if (f.type == Expenses.Type.INCOME) "Received by" else "Paid by", several?.joinToString(", ") { name(it.who) } ?: name(f.payer), if (several == null) listOf(f.payer) else emptyList()) {
            PeopleLine(p, several?.map { it.who } ?: listOf(f.payer), { k -> f = f.copy(payer = k, to = if (f.to != k) f.to else if (own) f.payer else ""); open = "" }, one = true, only = two, leftToo = f.transfer)
        }
        if (f.transfer) Line("to", "To", name(f.to), listOf(f.to).filter { it.isNotEmpty() }) {
            PeopleLine(p, listOf(f.to), { f = f.copy(to = it); open = "" }, one = true, only = two, without = f.payer, leftToo = true)
        } else {
            val everyone = !p.large && f.people.toSet() == faces.toSet()
            val words = (if (everyone) "Everyone" else if (f.people.size == 1) name(f.people[0]) else "${f.people.size} people") + if (f.split == Expenses.Split.EQUAL) "" else ", " + ExpenseWords.split(f.split).lowercase()
            Line("whom", if (f.type == Expenses.Type.INCOME) "Belongs to" else "For", words, f.people) {
                Column {
                    PeopleLine(p, f.people, { f = f.toggled(it) }, Modifier.padding(bottom = 10.dp), onAll = if (p.large || everyone) null else ({ f = f.copy(people = faces) }))
                    SplitRows(p, f, unit) { f = it }
                }
            }
        }
        val yesterday = today.minusDays(1).toString()
        Line("when", "When", expenseDay(f.date, today)) {
            Segmented(listOf("Today", "Yesterday", "Other day"), if (f.date == today.toString()) 0 else if (f.date == yesterday) 1 else 2, { i ->
                when (i) { 0 -> { f = f.copy(date = today.toString()); open = "" }; 1 -> { f = f.copy(date = yesterday); open = "" }; else -> picking = 1 }
            })
        }
        val n = keep.size + photos.size
        Line("receipt", "Receipt", if (n == 0) "Add a photo" else if (n == 1) "1 photo" else "$n photos") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                keep.forEachIndexed { i, t -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Photo ${i + 1}", fontSize = 15.sp, color = c.text, modifier = Modifier.weight(1f))
                    BusyButton("Remove", { keep = keep - listOf(t) }, small = true, kind = ButtonKind.Ghost)
                } }
                if (photos.isNotEmpty()) Thumbs(photos)
                BusyButton("Add a photo of the receipt", { pick() }, small = true, kind = ButtonKind.Ghost, icon = MoreIcons.Camera, enabled = n < PHOTOS_MAX)
            }
        }
        if (!own) Line("kind", "Kind", ExpenseWords.kind(f.type)) {
            Segmented(Expenses.Type.entries.map(ExpenseWords::kind), f.type.ordinal, { f = f.ofType(Expenses.Type.entries[it], faces) })
        }
        Hairline()
        Spacer(Modifier.height(12.dp))
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        BusyButton(
            "Save", {
                error = null
                val x = p.record(edit.id) ?: edit
                // a transaction that had no words keeps none while it is between the same two
                val d = draft!!.let { if (f.title.isBlank() && base.title.isBlank() && it.payers.map(Expenses.Part::who) == base.payers.map { p -> p.who } && it.shares.map(Expenses.Part::who) == base.shares.map { p -> p.who }) it.copy(title = "") else it }
                if (!p.mayBecome(x, d)) throw sh.belfry.core.engine.ActionException("steward", "Only a steward can change it into that.")
                if (d.title != x.now.title || Expenses.versionTags(d) != Expenses.versionTags(Expenses.draftOf(x.now)) || photos.isNotEmpty()) session.changeExpense(p.id, x, d, photos.map { it.attachment })
                onClose()
            },
            modifier = Modifier.fillMaxWidth().testTag("expense-save"), enabled = draft != null && theirs == null, busy = busy, onError = { error = plain(it) },
        )
    }
    if (picking == 1) sh.belfry.app.ui.cards.PickDate(LocalDate.parse(f.date), onDismiss = { picking = 0 }) { f = f.copy(date = it.toString()); picking = 0 }
}
