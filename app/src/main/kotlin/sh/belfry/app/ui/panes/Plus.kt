package sh.belfry.app.ui.panes

import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.withFrameMillis
import sh.belfry.core.model.cardTown
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.belfry.app.ui.cards.PickDate
import sh.belfry.app.ui.cards.PickTime
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.PickedPhoto
import sh.belfry.app.ui.expenses.ExpenseInput
import sh.belfry.app.ui.expenses.QuickExpense
import sh.belfry.app.ui.expenses.expensePlace
import sh.belfry.app.ui.info.addChannelTodo
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.readPickedFile
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.shownLine
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.DmFiles
import sh.belfry.core.dm.DmNewFile
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.NewAttachment
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.EventDetails
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.Group
import sh.belfry.core.model.NewMessage
import sh.belfry.core.model.NewMessage.Pick
import sh.belfry.core.model.Notes
import sh.belfry.core.model.PlusDraft
import sh.belfry.core.model.PlusKind
import sh.belfry.core.model.PlusText
import sh.belfry.core.model.PlusWhen
import sh.belfry.core.model.TodoLimit
import sh.belfry.core.model.Visibility
import sh.belfry.core.model.allPods
import sh.belfry.core.model.expensePlace
import sh.belfry.core.model.fold
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.madeTask
import sh.belfry.core.model.townChannels

/** Something was made: said for a few seconds, with where it is. */
internal class PlusMade(val account: String, val route: String, val words: String)

/**
 * What the round plus holds while the app is open. What is typed is kept on the device too, by the account it goes to and by no
 * other: logging out there deletes it with the rest of that account; the files picked stay in memory only.
 */
@Stable
internal class PlusState {
    var draft by mutableStateOf(PlusDraft())
    val photos = mutableStateListOf<PickedPhoto>()
    val files = mutableStateListOf<NewAttachment>()
    val expense = ExpenseInput()
    var open by mutableStateOf(false)
    /** From the calendar: the day on show there; no message is offered. */
    var fromDay by mutableStateOf<LocalDate?>(null)
    /** The day on show in the calendar, and whether it was tapped. */
    var onDay by mutableStateOf<Pair<LocalDate?, Boolean>?>(null)
    var made by mutableStateOf<PlusMade?>(null)
    /** The account whose storage has the draft. */
    var owner by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    val waits get() = draft.typed || photos.isNotEmpty() || files.isNotEmpty()

    fun fresh(kind: PlusKind = draft.kind) { draft = PlusDraft(kind); photos.clear(); files.clear() }

    /** Opened in a place whose own kind is KIND; something typed before is what comes back. DAY from the calendar; SURE: tapped there. */
    fun start(kind: PlusKind, day: LocalDate? = null, sure: Boolean = false, now: LocalDateTime) {
        val had = waits
        if (!had) draft = PlusDraft(kind)
        fromDay = day
        if (day != null && (sure || !had)) draft = draft.copy(
            due = day, whenEvent = eventWhen(draft, now).let { it.copy(day = day, last = null, time = it.time?.let { t -> PlusText.hourOn(day, t, now) }) },
            whenMeeting = meetingWhen(draft, now).let { it.copy(day = day, last = null, time = it.time?.let { t -> PlusText.hourOn(day, t, now) }) },
        )
        made = null
        open = true
    }
}

private fun eventWhen(d: PlusDraft, now: LocalDateTime): PlusWhen =
    d.whenEvent?.takeIf { !(it.last ?: it.day).isBefore(now.toLocalDate()) } ?: PlusWhen(now.toLocalDate().plusDays(if (now.hour < 17) 0 else 1), LocalTime.of(19, 0), 120)

private fun meetingWhen(d: PlusDraft, now: LocalDateTime): PlusWhen =
    d.whenMeeting?.takeIf { !it.day.isBefore(now.toLocalDate()) } ?: PlusWhen(now.toLocalDate().plusDays(1), LocalTime.of(10, 0), 30)

/** Reads what was kept once the accounts are open, and keeps it as it changes. */
@Composable
internal fun KeepPlus(state: PlusState, all: List<OpenAccount>) {
    val ids = all.map { it.id }
    LaunchedEffect(ids) {
        // signed out where it goes: gone with that account
        if (state.owner != null && state.owner !in ids) { state.fresh(); state.owner = null; state.open = false }
        if (!state.waits) for (a in all) {
            val kept = try { a.session.formDraft(PlusDraft.KEY) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: continue
            if (state.waits) break
            state.draft = PlusDraft.of(kept); state.owner = a.id
            break
        }
        state.loaded = true
    }
    val goes = homeOfPlus(state.draft, all)
    LaunchedEffect(state.draft, goes?.id, state.loaded) {
        if (!state.loaded) return@LaunchedEffect
        val had = all.firstOrNull { it.id == state.owner }
        if (!state.draft.typed) { had?.session?.saveFormDraft(PlusDraft.KEY, null); state.owner = goes?.id?.takeIf { state.waits }; return@LaunchedEffect }
        if (had != null && had.id != goes?.id) had.session.saveFormDraft(PlusDraft.KEY, null)
        goes?.session?.saveFormDraft(PlusDraft.KEY, state.draft.fields())
        state.owner = goes?.id
    }
}

private fun account(all: List<OpenAccount>, ref: String?) = ref?.substringBefore(' ')?.let { id -> all.firstOrNull { it.id == id && !it.guest } }
private fun usual(all: List<OpenAccount>): OpenAccount? = all.filter { !it.guest }.let { l -> l.maxByOrNull { a -> a.world.calendar.filter { it.creator == a.world.me }.maxOfOrNull { it.ev.createdAt } ?: 0L } }

/** The account a draft goes to (its first, when it goes to several). */
private fun homeOfPlus(d: PlusDraft, all: List<OpenAccount>): OpenAccount? = when (d.kind) {
    PlusKind.MESSAGE -> account(all, d.to)
    PlusKind.TODO -> if (d.who == "any") account(all, d.spot) else if (d.who == "people") d.doers.firstNotNullOfOrNull { account(all, it) } else null
    PlusKind.EXPENSE -> account(all, d.purse)
    else -> if (d.any) all.firstOrNull { it.id == d.com } else d.guests.firstNotNullOfOrNull { account(all, it) }
} ?: usual(all)

/** The plus itself, a floating button at the end of the place's list (Material's own place for it); filled dot: something isn't sent yet. */
@Composable
internal fun PlusButton(state: PlusState, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(modifier) {
        FloatingActionButton(
            onClick = onClick, shape = CircleShape, containerColor = c.accent, contentColor = c.onAccent,
            modifier = Modifier.testTag("plus").semantics { contentDescription = if (state.waits) "New, something isn’t sent yet" else "New" },
        ) { Icon(BelfryIcons.Plus, contentDescription = null, modifier = Modifier.size(26.dp)) }
        if (state.waits) Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(c.bg).padding(2.dp).clip(CircleShape).background(c.badge).testTag("plus-waits"))
    }
}

/** "To-do added. Open", over the places' bar for a few seconds. */
@Composable
internal fun PlusSaid(state: PlusState, all: List<OpenAccount>, modifier: Modifier = Modifier) {
    val m = state.made ?: return
    val c = Belfry.colors
    LaunchedEffect(m) { kotlinx.coroutines.delay(6_000); if (state.made === m) state.made = null }
    Row(
        modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(14.dp)).background(c.accent).padding(start = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("plus-made"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(m.words, fontSize = 15.sp, lineHeight = 20.sp, color = c.onAccent, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
        TextButton(onClick = { state.made = null; all.firstOrNull { it.id == m.account }?.nav?.go(m.route) }, modifier = Modifier.testTag("plus-open")) { Text("Open", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.onAccent) }
    }
}

/** Each kind's own colour, behind its title (the web's multi.css .t-…): told by its name too, for who sees no colour. */
private fun tint(k: PlusKind, dark: Boolean): Color = Color(when (k) {
    PlusKind.MESSAGE -> if (dark) 0xFF17304F else 0xFFD9E7FC
    PlusKind.TODO -> if (dark) 0xFF173A22 else 0xFFD5EFDB
    PlusKind.EXPENSE -> if (dark) 0xFF453410 else 0xFFFBE7B8
    PlusKind.EVENT -> if (dark) 0xFF4A2620 else 0xFFFCDCD6
    PlusKind.MEETING -> if (dark) 0xFF32254F else 0xFFE6DCFA
})
/** The same behind the card in the dark, where the title's own colour would hardly be seen in so few pixels; light: no other. */
private fun edgeTint(k: PlusKind, dark: Boolean): Color = if (!dark) tint(k, false) else Color(when (k) {
    PlusKind.MESSAGE -> 0xFF4A80C8
    PlusKind.TODO -> 0xFF459A5E
    PlusKind.EXPENSE -> 0xFFB98D2B
    PlusKind.EVENT -> 0xFFC96655
    PlusKind.MEETING -> 0xFF8A68CF
})
private val TOP = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
private val CARD = RoundedCornerShape(26.dp)
/** How much of a card lies under the next one. */
private val UNDER = 26.dp
/** What is seen of each kind behind the card: its colour, until they are spread (UI-137). */
private val EDGE = 6.dp
/** The line of choices under the card; its room is kept, so that the card stays where it is. */
private val LINE = 64.dp
@Composable private fun floor() = if (Belfry.colors.isDark) Color(0xFF1C1C21) else Color(0xFFE4E5EA)
@Composable private fun edge() = if (Belfry.colors.isDark) Color(0xFF8B8B94) else Color(0xFF85858D)
@Composable private fun paper() = if (Belfry.colors.isDark) Color(0xFF141417) else Belfry.colors.bg
@Composable private fun soft() = if (Belfry.colors.isDark) Color(0xFF26262B) else Belfry.colors.surface

/** Where a word stands: in the title, in the sentence, or among the choices. */
private enum class At(val size: Int, val side: Int, val high: Int) { TITLE(15, 10, 36), SENTENCE(17, 12, 36), CHOICE(17, 16, 44) }

/** A word of the sentence, or one of its choices: filled when it is on, only a ring while nothing is chosen ([hint]). */
@Composable
private fun Pill(label: String, tag: String, on: Boolean = false, choice: Boolean = false, face: (@Composable () -> Unit)? = null, hint: Boolean = false, at: At = if (choice) At.CHOICE else At.SENTENCE, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    val fill = when { on -> c.accent; hint -> Color.Transparent; at == At.SENTENCE -> soft(); else -> paper() }
    Box(Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { if (choice) selected = on }.testTag(tag), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = at.high.dp).clip(CircleShape).background(fill).then(if (hint && !on) Modifier.border(1.5.dp, edge(), CircleShape) else Modifier)
                .padding(start = if (face == null) at.side.dp else 7.dp, end = at.side.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (face != null) { face(); Spacer(Modifier.width(6.dp)) }
            Text(shownLine(label), fontSize = at.size.sp, fontWeight = if (hint && !on) FontWeight.Medium else FontWeight.SemiBold, color = if (on) c.onAccent else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Say(t: String, size: Int = 17) = Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { Text(t, fontSize = size.sp, color = Belfry.colors.text) }

/** What one can choose from: one line that slides sideways, under the card. */
@Composable
private fun Line(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = LINE).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp).testTag("plus-line"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)

/** How long the card takes no tap after it opened, in ms. */
private const val EARLY = 500L

private fun Modifier.noTaps() = pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } }

/** A round button of the card: the arrow that sends, a picture to add. */
@Composable
internal fun PlusRound(icon: ImageVector, label: String, tag: String, enabled: Boolean, filled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(if (!filled) Color.Transparent else if (enabled || busy) c.accent else soft()).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; if (busy) stateDescription = "Working" }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { if (busy) Spinner(size = 20.dp, color = if (filled) c.onAccent else c.muted) else Icon(icon, contentDescription = null, tint = if (!enabled) c.muted else if (filled) c.onAccent else c.text, modifier = Modifier.size(24.dp)) }
}

/** A word to tap at the foot of the card: "Done", "Add", "Edit details". */
@Composable
private fun Wide(label: String, tag: String, filled: Boolean, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (filled) c.accent else soft()).clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) { Spinner(size = 16.dp, color = if (filled) c.onAccent else c.muted); Spacer(Modifier.width(8.dp)) }
        Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = (if (filled) c.onAccent else c.text).copy(alpha = if (enabled) 1f else .5f))
    }
}

/** The foot of the card: what can be done. No cross: a tap outside, a swipe down and Back close it (UI-137). */
@Composable
internal fun PlusFoot(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), content = content)

/** A white box of its own above the card: the length. */
@Composable
private fun Above(tag: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp).shadow(10.dp, RoundedCornerShape(22.dp)).background(paper()).padding(14.dp).testTag(tag), content = content)

/** The words themselves, without a frame: they are the card. */
@Composable
private fun Words(value: String, asks: String, enabled: Boolean, focus: FocusRequester, onValue: (String) -> Unit) {
    val c = Belfry.colors
    val style = sh.belfry.app.ui.chat.WRITING.copy(fontSize = 17.sp, lineHeight = 23.sp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("plus-text")) {
        BasicTextField(
            value, onValue, Modifier.fillMaxWidth().focusRequester(focus), enabled = enabled, maxLines = 6, cursorBrush = SolidColor(c.text), textStyle = style.copy(color = c.text),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner -> Box(Modifier.defaultMinSize(minHeight = 48.dp).padding(vertical = 12.dp)) { if (value.isEmpty()) Text(asks, style = style, color = c.muted); inner() } },
        )
    }
}

/**
 * Where the cursor is while the card changes (UI-143). A field that goes takes the keyboard with it, and the next card's would bring it
 * up again: [keeper], a field nobody sees, has the cursor in between, so that the keyboard stays and the card with it.
 */
@Stable
private class Hands {
    val first = FocusRequester()
    val keeper = FocusRequester()
    var holding by mutableStateOf(false)
    /** One more: the cursor goes to the first field of the card as it is then. */
    var asked by mutableIntStateOf(0)
    // the sheet's own, its window is another than the screen's
    var focus: FocusManager? = null
    var keyboard: SoftwareKeyboardController? = null

    /** HOLD: the field that has the cursor now goes away. */
    fun write(hold: Boolean) { if (hold) { holding = true; runCatching { keeper.requestFocus() } }; asked++ }
}

/** What a word opens. */
private enum class Ask { NONE, KIND, TO, WHO, SPOT, COM, PURSE, DUE, LONG, WITH, WHERE }
private enum class Dialogs { NONE, DAY, TIME, LAST_DAY, LAST_TIME, PEOPLE }

/** Where a to-do for anybody can go in community A: its town square first; from Today its other places too. */
private class Spot(val a: OpenAccount, val g: Group, val town: Boolean) { val key get() = a.id + " " + g.id }
private class Purse(val a: OpenAccount, val id: String, val name: String) { val key get() = a.id + " " + id }

private fun town(a: OpenAccount): Group? = a.world.group("general")?.takeIf { !a.world.isLocked(it.id) } ?: a.world.townChannels().firstOrNull { !a.world.isLocked(it.id) }

/**
 * The input of the round plus, a card over the place it was opened in (the web's Plus.tsx): its title in the kind's colour says what it
 * is and when; then a sentence of words to tap, what each can be on one line under the card; then the words themselves. A tap on the kind
 * spreads the others above it like a deck; an event's card turns over for its settings. [shown]: the communities it can go to; one: it isn't named.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun PlusSheet(state: PlusState, shown: List<OpenAccount>) {
    val makers = shown.filter { !it.guest }
    val any = makers.firstOrNull()
    if (any == null) { state.open = false; return }
    val c = Belfry.colors
    val context = LocalContext.current
    val d = state.draft
    fun set(n: PlusDraft) { state.draft = n }
    val single = makers.size == 1
    val zone = any.world.ctx.zone
    val now = Instant.ofEpochSecond(any.session.now()).atZone(zone).toLocalDateTime()
    val today = now.toLocalDate()
    var ask by remember { mutableStateOf(if (d.kind == PlusKind.MESSAGE && d.to == null) Ask.TO else Ask.NONE) }
    var dialog by remember { mutableStateOf(Dialogs.NONE) }
    var settings by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<EventDetails.Found?>(null) }
    var unread by remember { mutableStateOf<String?>(null) }
    var lastDay by remember { mutableStateOf<LocalDate?>(null) }
    val busy = rememberBusy()
    val reading = rememberBusy()
    fun close() { if (!busy.busy) state.open = false }
    val scope = rememberCoroutineScope()
    val hands = remember { Hands() }
    // the card turning over (UI-142): the others go behind it first, then away from its one side and in on its other; back: they come last
    val turn = remember { Animatable(0f) }
    val away = remember { Animatable(0f) }
    val alone by remember { derivedStateOf { away.value == 1f } }
    var turning by remember { mutableStateOf(false) }
    fun toggle(a: Ask) { if (turning) return; error = null; ask = if (ask == a) Ask.NONE else a }
    fun flip() {
        if (turning) return
        turning = true
        ask = Ask.NONE; hands.focus?.clearFocus()
        val way = if (settings) -1f else 1f
        scope.launch {
            if (!settings) away.animateTo(1f, tween(180))
            turn.animateTo(90f * way, tween(150)); settings = !settings; turn.snapTo(-90f * way); turn.animateTo(0f, tween(200))
            if (!settings) { hands.write(hold = false); away.animateTo(0f, tween(180)) }
            turning = false
        }
    }

    // ---- who there is
    val lists = makers.map { a -> a to listsOf(a) }
    fun pick(a: OpenAccount, key: String, name: String) = Pick(a.id, a.community, NewMessage.Kind.MEMBER, key, name, a.world.isGuest(key))
    val contacts = lists.flatMap { (a, l) -> l.members.map { pick(a, it.pubkey, it.name) } }.sortedWith(compareBy({ fold(it.name) }, { it.community }))
    val talked = makers.flatMap { a ->
        a.dms.threads.mapNotNull { t -> if (Notes.isNotes(t.conv, a.world.me)) null else ConvTodos.people(t.conv, a.world.me)?.filter { it != a.world.me }?.singleOrNull()?.let { t.last.at to pick(a, it, a.world.displayName(it)) } }
    }.sortedByDescending { it.first }.map { it.second }
    // those I write with, the latest first, then the others (an agent is given nothing here)
    val near = (talked.filter { p -> contacts.any { it.key == p.key } } + contacts).distinctBy { it.key }.take(8)
    fun of(ref: String): Pick? = account(makers, ref)?.let { a -> ref.substringAfter(' ').let { k -> contacts.firstOrNull { it.key == ref } ?: pick(a, k, a.world.displayName(k)) } }
    // of several communities: which one, beside the face (somebody can be in two, by the same name)
    fun face(p: Pick): @Composable () -> Unit = {
        val a = account(makers, p.key)
        PickFace(p, a, 24.dp)
        if (!single && a != null) { Spacer(Modifier.width(4.dp)); Box(Modifier.semantics { contentDescription = "in ${a.community}" }.testTag("plus-in")) { CommunityMark(a, 16.dp) } }
    }
    val mark: (OpenAccount) -> (@Composable () -> Unit)? = { a -> if (single) null else ({ CommunityMark(a, 18.dp) }) }

    // ---- where things go
    val spots = makers.flatMap { a ->
        val t = town(a)
        listOfNotNull(t?.let { Spot(a, it, true) }) + if (state.fromDay != null) emptyList() else
            (a.world.townChannels() + a.world.allPods().filter { a.world.me in it.members || a.world.me in it.admins }).filter { it.id != t?.id && !it.archived && !a.world.isLocked(it.id) }.distinctBy { it.id }
                .sortedByDescending { it.lastActivity }.take(30).map { Spot(a, it, false) }
    }
    val spot = spots.firstOrNull { it.key == d.spot } ?: spots.firstOrNull { it.town }?.takeIf { single }
    val purses = makers.flatMap { a ->
        val groups = remember(a.world) { a.world.groups.filter { !it.isEvent && !it.archived && a.world.expensePlace(it.id)?.mayAdd == true }.sortedByDescending { it.lastActivity }.map { it.id to it.name } }
        val convs = a.dms.expenses.filter { it.value.setting?.on == true }.keys.mapNotNull { conv -> ConvTodos.people(conv, a.world.me)?.filter { it != a.world.me }?.takeIf { it.isNotEmpty() }?.let { l -> conv to l.joinToString(", ") { a.world.displayName(it) } } }
        (groups + convs).map { (id, name) -> Purse(a, id, name) }
    }
    val purse = purses.firstOrNull { it.key == d.purse } ?: purses.firstOrNull()
    val doers = d.doers.mapNotNull { of(it) }
    val guests = d.guests.mapNotNull { of(it) }
    val com = makers.firstOrNull { it.id == d.com } ?: usual(makers) ?: any
    val homes = if (d.any) listOf(com) else makers.filter { a -> guests.any { it.account == a.id } }
    val whenIs = if (d.meeting) meetingWhen(d, now) else eventWhen(d, now)
    fun setWhen(w: PlusWhen) { set(if (d.meeting) d.copy(whenMeeting = w) else d.copy(whenEvent = w)) }
    val due = d.due?.takeIf { !it.isBefore(today) }
    val kinds = PlusKind.entries.filter { k ->
        when (k) { PlusKind.MESSAGE -> state.fromDay == null || d.kind == k; PlusKind.EXPENSE -> purses.isNotEmpty(); else -> true }
    }
    val timed = d.kind == PlusKind.EVENT || d.kind == PlusKind.MEETING
    val byUrl = d.kind == PlusKind.EVENT && !d.byHand && found == null
    val words = d.text.trim()
    val url = PlusText.address(d.url)
    val link = PlusText.address(d.link)
    val badLink = d.online && d.link.isNotBlank() && link.isEmpty()
    val mayFiles = when (d.kind) { PlusKind.MESSAGE -> true; PlusKind.TODO -> d.who != "me"; PlusKind.EVENT -> d.byHand && found == null; else -> false }
    val onePicture = d.kind == PlusKind.EVENT
    val loading = rememberBusy()

    // ---- files
    val anyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) loading.run({ error = "This file could not be read." }) {
            for (u in uris) {
                if (state.photos.size + state.files.size >= 10) { error = "At most 10 files."; break }
                if (context.contentResolver.getType(u)?.startsWith("image/") == true) Photos.load(context, u, state.photos.size)?.let { state.photos.add(it) } ?: run { error = "A photo could not be read." }
                else readPickedFile(context, u, DmFiles.MAX)?.let { state.files.add(NewAttachment(it.name, it.mime, it.bytes)) } ?: run { error = DmFiles.tooLarge(false) }
            }
        }
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? ->
        if (u != null) loading.run({ error = "This picture could not be read." }) { Photos.load(context, u, 0)?.let { state.photos.clear(); state.photos.add(it) } ?: run { error = "This picture could not be read." } }
    }
    val attached = if (!mayFiles) emptyList() else if (onePicture) state.photos.take(1).map { it.attachment } else state.photos.map { it.attachment } + state.files

    val attachedAs = attached.map { "${it.name}:${it.bytes.size}" }

    // ---- making it
    fun done(a: OpenAccount, route: String, said: String) {
        state.fresh(); state.open = false; state.made = PlusMade(a.id, route, said)
    }
    fun names(l: List<Pick>) = NewMessage.and(l.take(3).map { it.first } + if (l.size > 3) listOf("${l.size - 3} more") else emptyList())
    // GO: the draft as it goes out. A repeat of the same one (the app was closed in between) only makes what isn't there yet
    suspend fun make(page: EventDetails.Found?, go: PlusDraft, again: Boolean) {
        val since = go.tried ?: 0L
        suspend fun todo(a: OpenAccount, g: String, who: String?, at: Long?) {
            val w = a.session.world.value
            if (again && w.madeTask(g, words, since, who) != null) return
            val half = if (again && who != null) w.madeTask(g, words, since, null) else null
            if (half != null) a.session.send(Actions.assignTask(g, half.id, who!!, w.me)) else addChannelTodo(a.session, w.me, g, words, attached, emptyList(), who, at)
        }
        when (d.kind) {
            PlusKind.MESSAGE -> {
                val p = d.to?.let(::of) ?: return
                val a = account(makers, p.key) ?: return
                val there = again && a.session.dms.value.items.any { it.mine && it.conv == p.conv && it.text == words && it.at >= since }
                if (there) Unit
                else if (attached.isNotEmpty()) a.session.sendDmFiles(p.conv, attached.map { DmNewFile(it.name, it.mime, it.bytes, it.width, it.height) }, words.ifEmpty { null })
                else a.session.sendDm(p.conv, words)
                done(a, Routes.conversation(p.conv), if (a.status.online) "Sent to ${p.first}." else "It goes to ${p.first} once you’re online.")
            }
            PlusKind.TODO -> {
                // that day's noon, as every app writes it
                val at = due?.atTime(12, 0)?.atZone(zone)?.toEpochSecond()
                if (d.who == "me") { usual(makers)?.let { a -> if (!again || a.session.dms.value.personalTodos.none { it.title == words && it.at >= since }) a.session.addPersonalTodo(words, at); done(a, Routes.conversation(Notes.conv(a.world.me)), "To-do added.") }; return }
                if (d.who == "any") { val s = spot ?: return; todo(s.a, s.g.id, null, at); done(s.a, Routes.channelPlace(s.g.id, ChannelPlaceKey.TODOS), "To-do added."); return }
                val n = doers.size
                val first = doers.firstOrNull()?.let { account(makers, it.key) } ?: return
                val gone = HashSet<String>()
                try {
                    // one each, in the town square of their community; what is made stays made, sent again only the others are
                    for (p in doers) {
                        val a = account(makers, p.key) ?: continue
                        val t = town(a) ?: throw ActionException("town", "To-dos can’t be added in ${a.community} just now.")
                        todo(a, t.id, p.id, at)
                        gone.add(p.key)
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (gone.isEmpty()) throw e
                    set(go.without(gone, attachedAs))
                    throw ActionException("some", "${gone.size} of $n are added, the others not. Send it again: only they are made.")
                }
                done(first, Routes.channelPlace(town(first)!!.id, ChannelPlaceKey.TODOS), if (n > 1) "$n to-dos added, one each." else "To-do added.")
            }
            PlusKind.EXPENSE -> Unit
            PlusKind.EVENT, PlusKind.MEETING -> {
                val a = homes.singleOrNull() ?: return
                val said = if (d.any) (if (d.meeting) "Meeting added." else "Event added.") else "${names(guests)} invited."
                val made = go.eventId ?: return
                if (again && a.session.world.value.calendar.any { it.d == made }) { done(a, Routes.event(made), said); return }
                val t = town(a)?.id ?: throw ActionException("town", "Something is missing.")
                val pageZone = page?.tz?.let { z -> try { java.time.ZoneId.of(z) } catch (e: Exception) { null } } ?: zone
                val w = page?.start?.let { PlusWhen.of(it, page.end, page.allDay, pageZone) } ?: whenIs
                val form = w.form(page?.title ?: words, if (page != null) pageZone else zone).copy(
                    description = page?.description ?: if (d.meeting) "" else d.desc.trim(), website = page?.url ?: if (d.meeting) "" else url, visibility = d.sees,
                    location = page?.place ?: if (!d.online) d.place.trim() else if (link.isEmpty() && !d.meeting) "Online" else "",
                    online = if (page != null || !d.online) "" else link.ifEmpty { if (d.meeting) Actions.jitsiLink(words) else "" },
                )
                // always the community's own copy; the page's picture is left out when it can't be had
                val cover = attached.firstOrNull()?.let { a.session.uploadPicture(it.bytes, "cover.jpg", it.mime) } ?: page?.image?.let { a.session.events.coverFrom(it) }
                a.session.events.make(form.copy(cover = cover), if (d.any) null else guests.map { it.id }, d.meeting, t, made)
                done(a, Routes.event(made), said)
            }
        }
    }
    // (the button locks itself with [busy] while this runs)
    val send: suspend (EventDetails.Found?) -> Unit = { page ->
        ask = Ask.NONE; error = null
        val again = d.again(attachedAs)
        val go = d.trying(any.session.now(), attachedAs)
        set(go)
        // written before anything is made: closed in between, the next try knows it
        if (go.typed) homeOfPlus(go, makers)?.session?.store?.let { st -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { st.set(sh.belfry.core.model.FormDrafts.storeKey(PlusDraft.KEY), sh.belfry.core.model.FormDrafts.toJsonString(go.fields(), any.session.now())) } }
        make(page, go, again)
    }
    val failed: (Throwable) -> Unit = { error = (it as? ActionException)?.message ?: "That didn’t work. Try again." }
    fun byHand(f: EventDetails.Found?) {
        hands.write(hold = true)
        found = null
        set(d.copy(
            byHand = true, text = f?.title?.ifEmpty { null } ?: d.text, desc = f?.description?.ifEmpty { null } ?: d.desc, place = f?.place?.ifEmpty { null } ?: d.place,
            whenEvent = f?.start?.let { PlusWhen.of(it, f.end, f.allDay, zone) } ?: d.whenEvent,
        ))
    }
    fun read() = reading.run({ unread = EventDetails.hostOf(url); byHand(null) }) {
        error = null; unread = null
        val f = com.session.events.details(url)
        if (!state.open || state.draft.byHand) return@run
        if (f?.start != null && f.title.isNotEmpty()) found = f else { if (f == null) unread = EventDetails.hostOf(url); byHand(f) }
    }
    val apart = timed && homes.size > 1
    val ready = !busy.busy && !loading.busy && when (d.kind) {
        PlusKind.MESSAGE -> d.to?.let(::of) != null && (words.isNotEmpty() || attached.isNotEmpty())
        PlusKind.TODO -> TodoLimit.fits(words) && (d.who == "me" || (d.who == "any" && spot != null) || (d.who == "people" && doers.isNotEmpty()))
        PlusKind.EXPENSE -> false
        else -> words.isNotEmpty() && homes.size == 1 && !badLink
    }

    // the cards behind, from the top; the one picked changes places with the one in front
    var deck by remember { mutableStateOf(PlusKind.entries.filter { it != d.kind }) }
    val kindsBelow = (deck + kinds).distinct().filter { it in kinds && it != d.kind }
    // (the same field for all but an expense and an event's address)
    fun fieldOf(k: PlusKind) = if (k == PlusKind.EXPENSE) "amount" else if (k == PlusKind.EVENT && !d.byHand) "address" else "words"
    fun taken(k: PlusKind) { hands.write(hold = found != null || fieldOf(k) != fieldOf(d.kind)); deck = kindsBelow.map { if (it == k) d.kind else it }; error = null; found = null; set(d.copy(kind = k)); ask = if (k == PlusKind.MESSAGE && d.to == null) Ask.TO else Ask.NONE }
    val f = found

    // Material's own sheet, see-through: the card, its deck and the line of choices are what is seen of it
    ModalBottomSheet(
        onDismissRequest = ::close, modifier = Modifier.testTag("plus-sheet"), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = androidx.compose.ui.graphics.RectangleShape,
        containerColor = Color.Transparent, contentColor = c.text, tonalElevation = 0.dp, scrimColor = Color.Black.copy(alpha = if (c.isDark) .5f else .28f), dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        // back: what is open first, then the card's front, then the card
        BackHandler { if (ask != Ask.NONE) ask = Ask.NONE else if (settings) flip() else close() }
        // the card's button opens under the round plus: a second quick tap there must not send or add what was kept
        var early by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { val from = withFrameMillis { it }; while (withFrameMillis { it } - from < EARLY) Unit; early = false }
        hands.focus = LocalFocusManager.current; hands.keyboard = LocalSoftwareKeyboardController.current
        val window = LocalWindowInfo.current
        // the cursor in the card's first field: put there by the app, no tap needed (the first time once the sheet's window takes the keyboard)
        LaunchedEffect(hands.asked) {
            if (hands.asked == 0) { val from = withFrameMillis { it }; while (!window.isWindowFocused && withFrameMillis { it } - from < EARLY) Unit }
            if (runCatching { hands.first.requestFocus() }.isSuccess) hands.keyboard?.show() else hands.focus?.clearFocus()
            hands.holding = false
        }
        // no room for the names of all kinds above the keyboard: it goes while they are spread
        val scroll = rememberScrollState()
        val ime = WindowInsets.ime
        val px = LocalDensity.current
        var put by remember { mutableStateOf(false) }
        LaunchedEffect(ask == Ask.KIND) {
            if (ask == Ask.KIND) { snapshotFlow { scroll.maxValue in 1 until Int.MAX_VALUE && ime.getBottom(px) > 0 }.first { it }; put = true; hands.keyboard?.hide() }
            else if (put) { put = false; hands.keyboard?.show() }
        }
        Column(Modifier.fillMaxWidth().then(if (early) Modifier.noTaps() else Modifier).statusBarsPadding().verticalScroll(scroll, reverseScrolling = true)) {
            when (ask) {
                Ask.LONG -> Above("plus-length") {
                    // a bar the finger moves along: minutes, or days when it is all day
                    val steps = PlusText.LENGTHS.filter { !d.meeting || it <= 480 }
                    val days = whenIs.time == null
                    val end = if (days) (whenIs.last ?: whenIs.day) else whenIs.end.toLocalDate()
                    val n = if (days) java.time.temporal.ChronoUnit.DAYS.between(whenIs.day, end).toInt() else steps.indexOfLast { it <= whenIs.mins }.coerceAtLeast(0)
                    val most = if (days) 13 else steps.size - 1
                    val long = if (whenIs.several && !days) "until " + PlusText.day(whenIs.last!!, today) else if (days) (if (n == 0) "1 day" else "${n + 1} days") else PlusText.length(whenIs.mins)
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.Bottom) {
                        Text(long, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = c.text)
                        if (days || !whenIs.several) Text("until " + (if (days || end != whenIs.day) PlusText.day(end, today) + (if (days) "" else " ") else "") + (if (days) "" else PlusText.time(whenIs.end.toLocalTime())), fontSize = 17.sp, lineHeight = 26.sp, color = c.muted, modifier = Modifier.padding(start = 10.dp))
                    }
                    Slider(
                        n.coerceIn(0, most).toFloat(), { x -> val i = Math.round(x); if (days) setWhen(whenIs.copy(last = whenIs.day.plusDays(i.toLong()).takeIf { i > 0 })) else setWhen(whenIs.copy(mins = steps[i], last = null)) },
                        Modifier.fillMaxWidth().semantics { contentDescription = "How long"; stateDescription = long }.testTag("plus-bar"), valueRange = 0f..most.toFloat(), steps = most - 1,
                        colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.surface2, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
                    )
                    TextButton(onClick = { ask = Ask.NONE; lastDay = null; dialog = Dialogs.LAST_DAY }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("plus-long-end")) {
                        Text(if (days) "Set the last day instead" else "Set the end date and time instead", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
                    }
                }
                else -> Unit
            }
            Column(verticalArrangement = Arrangement.spacedBy(-UNDER)) {
                // ---- the other kinds, behind it: a few pixels of colour each; spread, each says what it is
                val spread = ask == Ask.KIND
                kindsBelow.forEachIndexed { i, k -> key(k) {
                    val high by androidx.compose.animation.core.animateDpAsState(if (spread) 48.dp else EDGE, tween(280))
                    val fill by androidx.compose.animation.animateColorAsState(if (spread) tint(k, c.isDark) else edgeTint(k, c.isDark), tween(280))
                    // (its room stays, so that nothing moves)
                    if (alone) Spacer(Modifier.height(high + UNDER)) else Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp).graphicsLayer { translationY = away.value * (kindsBelow.size - i) * high.toPx() }.shadow(3.dp, TOP).background(fill).then(if (c.isDark) Modifier.border(1.dp, Color.White.copy(alpha = .16f), TOP) else Modifier)
                            .then(
                                if (spread) Modifier.clickable(role = Role.Button) { taken(k) }.testTag("plus-kind-" + k.key)
                                // (for the finger only: TalkBack has the title for it)
                                else Modifier.pointerInput(turning, busy.busy) { detectTapGestures { if (!turning && !busy.busy) toggle(Ask.KIND) } }.testTag("plus-edge-" + k.key),
                            ).height(high + UNDER).padding(start = 16.dp, end = 16.dp, bottom = UNDER),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (spread) Text(k.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1)
                    }
                } }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).graphicsLayer { rotationY = turn.value; cameraDistance = 14f * density }.shadow(12.dp, CARD).background(paper())
                        .then(if (c.isDark) Modifier.border(1.dp, Color(0xFF2C2C33), CARD) else Modifier).testTag(if (settings) "plus-back" else "plus-front"),
                ) {
                    if (settings) Back(d, whenIs.time == null, { all -> setWhen(whenIs.copy(time = if (all) null else PlusText.hourOn(whenIs.day, LocalTime.of(19, 0), now), last = null)) }, ::set, ::flip) else {
                        // ---- what it is, and when
                        Row(
                            // anywhere on the title, beside its words
                            Modifier.fillMaxWidth().background(tint(d.kind, c.isDark)).pointerInput(busy.busy, kindsBelow.size) { detectTapGestures { if (!busy.busy && kindsBelow.isNotEmpty()) toggle(Ask.KIND) } }
                                .heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp).testTag("plus-title"), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.heightIn(min = 48.dp).clickable(enabled = !busy.busy && kindsBelow.isNotEmpty(), role = Role.Button, onClickLabel = "Change what to make") { toggle(Ask.KIND) }.semantics { stateDescription = if (ask == Ask.KIND) "Open" else "Closed" }.testTag("plus-kind"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(d.kind.title, textDecoration = if (ask == Ask.KIND) androidx.compose.ui.text.style.TextDecoration.Underline else null, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                                Icon(BelfryIcons.ChevronDown, contentDescription = null, tint = c.text, modifier = Modifier.padding(start = 3.dp, end = 6.dp).size(16.dp).rotate(if (ask == Ask.KIND) 180f else 0f))
                            }
                            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.Center) {
                                when {
                                    d.kind == PlusKind.MESSAGE -> { Say("to", 15); d.to?.let(::of).let { p -> Pill(p?.first ?: "whom?", "plus-to", ask == Ask.TO, face = p?.let(::face), hint = p == null, at = At.TITLE) { toggle(Ask.TO) } } }
                                    d.kind == PlusKind.TODO -> { if (due != null) Say("due", 15); Pill(due?.let { PlusText.day(it, today) } ?: "no due date", "plus-due", ask == Ask.DUE, hint = due == null, at = At.TITLE) { if (due == null) dialog = Dialogs.DAY else toggle(Ask.DUE) } }
                                    d.kind == PlusKind.EXPENSE -> if (purse != null) { Say("in", 15); Pill(purse.name, "plus-purse", ask == Ask.PURSE, face = mark(purse.a), at = At.TITLE) { if (purses.size > 1) toggle(Ask.PURSE) } }
                                    !byUrl && f == null -> {
                                        Pill(PlusText.day(whenIs.day, today).replaceFirstChar { it.uppercase() }, "plus-day", dialog == Dialogs.DAY, at = At.TITLE) { ask = Ask.NONE; dialog = Dialogs.DAY }
                                        Pill(whenIs.time?.let { PlusText.time(it) } ?: "All day", "plus-time", dialog == Dialogs.TIME, at = At.TITLE) { ask = Ask.NONE; dialog = Dialogs.TIME }
                                        Pill(if (whenIs.several) "until " + PlusText.day(whenIs.last!!, today) else if (whenIs.time == null) "1 day" else PlusText.length(whenIs.mins), "plus-long", ask == Ask.LONG, at = At.TITLE) { toggle(Ask.LONG) }
                                    }
                                }
                            }
                            if (d.kind == PlusKind.EVENT && !byUrl && f == null) IconAction(MoreIcons.Flip, "Event settings", ::flip, Modifier.testTag("plus-settings"), enabled = !busy.busy)
                        }
                        when {
                            // the same input as in a conversation, for the place chosen
                            d.kind == PlusKind.EXPENSE -> if (purse != null) InAccount(purse.a) {
                                expensePlace(purse.id)?.let { p ->
                                    val typed = remember(p.id) { d.text }
                                    var type by remember(p.id) { mutableStateOf(Expenses.Type.EXPENSE) }
                                    QuickExpense(p, state.expense, type, onType = { type = it }, onClose = ::close, onDone = { done(purse.a, Routes.expenses(purse.id), "Expense recorded.") }, title = typed, bare = true, focus = hands.first)
                                }
                            }
                            // an event starts with its web address
                            byUrl -> {
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BelfryTextField(
                                        d.url, { set(d.copy(url = it.take(2000))); error = null }, Modifier.weight(1f).focusRequester(hands.first).testTag("plus-url"), placeholder = "Paste the event’s web address", enabled = !reading.busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                                    )
                                    PlusRound(BelfryIcons.ArrowRight, "Next", "plus-next", url.isNotEmpty() && !reading.busy, filled = true, busy = reading.busy) { read() }
                                }
                                if (reading.busy) Text("Reading the page…", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag("plus-or"), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f).height(1.dp).background(c.line))
                                    Text("or", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(horizontal = 12.dp))
                                    Box(Modifier.weight(1f).height(1.dp).background(c.line))
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(soft()).clickable(role = Role.Button) { hands.write(hold = true); error = null; set(d.copy(byHand = true)) }.testTag("plus-by-hand"),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(BelfryIcons.Plus, contentDescription = null, tint = c.text, modifier = Modifier.padding(end = 8.dp).size(20.dp))
                                    Text("Create a new event", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                                }
                            }
                            else -> {
                                if (f != null) {
                                val w = PlusWhen.of(f.start!!, f.end, f.allDay, zone)
                                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag("plus-found")) {
                                    f.image?.let { InAccount(com) { sh.belfry.app.ui.cards.EventCover(it, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))) }; Spacer(Modifier.size(10.dp)) }
                                    Text(shownLine(f.title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                                    Text(
                                        PlusText.day(w.day, today).replaceFirstChar { it.uppercase() } + (if (w.time == null) (if (w.several) " – " + PlusText.day(w.last!!, today) else " · All day")
                                            else " · ${PlusText.time(w.time!!)} – " + (if (w.several) PlusText.day(w.last!!, today) + " " else "") + PlusText.time(w.end.toLocalTime())),
                                        fontSize = 15.sp, color = c.text, modifier = Modifier.padding(top = 4.dp),
                                    )
                                    if (f.place.isNotEmpty()) Text(shownLine(f.place), fontSize = 15.sp, color = c.text)
                                    if (f.description.isNotEmpty()) Text(shownLine(f.description), fontSize = 14.sp, lineHeight = 19.sp, color = c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                    Text("From ${EventDetails.hostOf(f.url)}", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 6.dp))
                                }
                                }
                                FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                                    fun some(l: List<Pick>) = if (l.size < 3) NewMessage.and(l.map { it.first }) else "${l.size} people"
                                    when {
                                        d.kind == PlusKind.TODO -> {
                                            Say("For")
                                            Pill(when (d.who) { "me" -> "me"; "any" -> "anybody"; else -> if (doers.isEmpty()) "whom?" else some(doers) }, "plus-who", ask == Ask.WHO, hint = d.who == "people" && doers.isEmpty(), face = doers.singleOrNull()?.takeIf { d.who == "people" }?.let(::face)) { toggle(Ask.WHO) }
                                            if (d.who == "any" && spots.size > 1) { Say("in"); Pill(spot?.let { spotName(it, single, makers) } ?: "which community?", "plus-spot", ask == Ask.SPOT, hint = spot == null, face = spot?.let { mark(it.a) }) { toggle(Ask.SPOT) } }
                                            if (d.who == "people" && !single && doers.isNotEmpty()) Say("in " + NewMessage.and(doers.map { it.community }.distinct()))
                                        }
                                        timed -> {
                                            Say("With")
                                            Pill(if (d.any) "anybody" else if (guests.isEmpty()) "whom?" else some(guests), "plus-with", ask == Ask.WITH, hint = !d.any && guests.isEmpty(), face = guests.singleOrNull()?.takeIf { !d.any }?.let(::face)) { toggle(Ask.WITH) }
                                            if (!single && homes.isNotEmpty()) { Say("in"); if (d.any) Pill(com.community, "plus-com", ask == Ask.COM, face = mark(com)) { toggle(Ask.COM) } else Say(NewMessage.and(homes.map { it.community })) }
                                            if (f == null) { if (!d.online) Say("at"); Pill(if (d.online) "online" else d.place.trim().ifEmpty { "where?" }, "plus-where", ask == Ask.WHERE, hint = !d.online && d.place.isBlank()) { toggle(Ask.WHERE) } }
                                        }
                                        else -> Unit
                                    }
                                }
                                var wrong = error != null
                                val means = when {
                                    !timed -> if (d.kind == PlusKind.TODO && doers.size > 1) "One to-do for each of them." else null
                                    apart -> null
                                    d.any && d.meeting -> "Every member of ${com.community} can come, and read its chat." + if (com.world.cardTown(false, Visibility.MEMBERS) != null) " Its card goes in the town square." else ""
                                    d.any && com.world.cardTown(false, d.sees) != null -> "Its card goes in the town square."
                                    !d.any && homes.isNotEmpty() && (d.meeting || d.sees == Visibility.MEMBERS) -> "Every member of ${homes[0].community} can see it in the calendar."
                                    else -> null
                                }
                                val note = error ?: (if (d.kind == PlusKind.TODO) TodoLimit.error(words) else null)?.also { wrong = true } ?: (if (badLink) "That isn’t an address." else null)?.also { wrong = true } ?: unread?.takeIf { d.kind == PlusKind.EVENT }?.let { "Nothing could be read from $it. Fill it in here; the address stays with the event." }
                                if (apart) Column(Modifier.padding(horizontal = 16.dp).testTag("plus-apart")) {
                                    Text(homes.joinToString(", ") { a -> guests.filter { it.account == a.id }.let { l -> "${NewMessage.and(l.map { it.first })} ${if (l.size > 1) "are" else "is"} in ${a.community}" } } + ". One ${d.kind.title.lowercase()} can’t be in several communities yet. Make it in:", fontSize = 14.sp, lineHeight = 20.sp, color = c.text)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (a in homes) Pill(a.community, "plus-pick", face = mark(a)) { set(d.copy(guests = d.guests.filter { it.startsWith(a.id + " ") })) } }
                                }
                                (note ?: means)?.let { Text(it, fontSize = 14.sp, lineHeight = 20.sp, color = if (wrong) c.danger else c.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("plus-note")) }
                                if (f != null) PlusFoot {
                                    Wide("Edit details", "plus-edit", filled = false, enabled = !busy.busy) { byHand(f) }
                                    Wide("Add", "plus-add", filled = true, enabled = homes.size == 1, busy = busy.busy) { busy.run(failed) { send(f) } }
                                } else {
                                    if (mayFiles && (state.photos.isNotEmpty() || state.files.isNotEmpty() || loading.busy)) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        for (p in state.photos.toList()) Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Remove this picture") { state.photos.remove(p) }) {
                                            androidx.compose.foundation.Image(p.thumb, contentDescription = "Picture, tap to remove it", contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            Icon(BelfryIcons.Close, contentDescription = null, tint = c.onAccent, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape).background(c.accent).padding(4.dp))
                                        }
                                        if (!onePicture) for (x in state.files.toList()) Row(Modifier.clip(RoundedCornerShape(12.dp)).background(soft()).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(shownLine(x.name), fontSize = 14.sp, color = c.text, maxLines = 1)
                                            IconAction(BelfryIcons.Close, "Remove ${x.name}", { state.files.remove(x) })
                                        }
                                        if (loading.busy) Spinner()
                                    }
                                    Words(d.text, d.kind.asks, !busy.busy, hands.first) { t -> error = null; set(d.copy(text = if (d.kind == PlusKind.MESSAGE) t else t.replace('\n', ' ').take(600))) }
                                    PlusFoot {
                                        if (mayFiles) PlusRound(if (onePicture) MoreIcons.Camera else MoreIcons.Clip, if (onePicture) "Add a picture" else "Attach photos or files", "plus-attach", !busy.busy, filled = false) {
                                            if (onePicture) picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else anyFile.launch(arrayOf("*/*"))
                                        }
                                        // a message: one button that is never off, the microphone while there is nothing to send (UI-138)
                                        if (d.kind == PlusKind.MESSAGE) {
                                            val nothing = words.isEmpty() && attached.isEmpty() && !loading.busy
                                            PlusRound(if (nothing) MoreIcons.Mic else BelfryIcons.ArrowUp, if (nothing) "Record a voice message" else "Send", "plus-send", !busy.busy && !loading.busy, filled = true, busy = busy.busy || loading.busy) {
                                                if (d.to?.let(::of) == null) { ask = Ask.TO; error = "Choose who it is for." } else if (nothing) recording = true else busy.run(failed) { send(null) }
                                            }
                                        } else PlusRound(BelfryIcons.ArrowUp, if (d.meeting && !d.any) "Invite them" else "Add it", "plus-send", ready, filled = true, busy = busy.busy) { busy.run(failed) { send(null) } }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // ---- what the word tapped can be
            val line = !settings && ask in setOf(Ask.DUE, Ask.TO, Ask.PURSE, Ask.WHO, Ask.SPOT, Ask.COM, Ask.WITH, Ask.WHERE)
            Spacer(Modifier.size(8.dp))
            Box(Modifier.fillMaxWidth().background(if (line) floor() else Color.Transparent).then(
                // outside the card too; for TalkBack the one Close there is
                if (line) Modifier else Modifier.clickable(interactionSource = null, indication = null, role = Role.Button) { close() }.semantics { contentDescription = "Close, what is typed is kept" }.testTag("plus-outside"),
            ).navigationBarsPadding().heightIn(min = LINE)) {
                BasicTextField("", {}, Modifier.size(1.dp).focusRequester(hands.keeper).focusProperties { canFocus = hands.holding }.clearAndSetSemantics { }, cursorBrush = SolidColor(Color.Transparent))
                fun toggled(l: List<String>, k: String) = if (k in l) l - k else l + k
                if (line) key(ask) { when (ask) {
                    Ask.DUE -> Line { Pill("Another day", "plus-due-day", at = At.CHOICE) { ask = Ask.NONE; dialog = Dialogs.DAY }; Pill("No due date", "plus-due-none", at = At.CHOICE) { set(d.copy(due = null)); ask = Ask.NONE } }
                    Ask.TO -> Line {
                        for (p in (talked + contacts).distinctBy { it.key }.take(6)) Pill(p.first, "plus-pick", p.key == d.to, true, face(p)) { set(d.copy(to = p.key)); ask = Ask.NONE }
                        Pill("Somebody else ›", "plus-somebody", at = At.CHOICE) { dialog = Dialogs.PEOPLE }
                    }
                    Ask.PURSE -> Line { for (p in purses) Pill(p.name, "plus-pick", p.key == purse?.key, true, mark(p.a)) { set(d.copy(purse = p.key)); ask = Ask.NONE } }
                    Ask.WHO -> Line {
                        Pill("Me", "plus-me", d.who == "me", true) { set(d.copy(who = "me", doers = emptyList())); ask = Ask.NONE }
                        Pill("Anybody", "plus-any", d.who == "any", true) { set(d.copy(who = "any", doers = emptyList())); ask = if (makers.size > 1) Ask.SPOT else Ask.NONE }
                        for (p in (doers + near).distinctBy { it.key }) Pill(p.first, "plus-pick", p.key in d.doers, true, face(p)) { val l = toggled(d.doers, p.key); set(d.copy(who = if (l.isEmpty()) "me" else "people", doers = l)) }
                        Pill("Somebody else ›", "plus-somebody", at = At.CHOICE) { dialog = Dialogs.PEOPLE }
                    }
                    Ask.SPOT -> Line { for (s in spots) Pill(spotName(s, single, makers), "plus-pick", s.key == spot?.key, true, mark(s.a)) { set(d.copy(spot = s.key)); ask = Ask.NONE } }
                    Ask.COM -> Line { for (a in makers) Pill(a.community, "plus-pick", a === com, true, mark(a)) { set(d.copy(com = a.id)); ask = Ask.NONE } }
                    Ask.WITH -> Line {
                        fun any(on: Boolean, l: List<String>) = set((if (d.meeting) d.copy(anyMeeting = on) else d.copy(anyEvent = on)).copy(guests = l))
                        Pill("Anybody", "plus-any", d.any, true) { any(true, emptyList()); ask = Ask.NONE }
                        for (p in (guests + near).distinctBy { it.key }) Pill(p.first, "plus-pick", !d.any && p.key in d.guests, true, face(p)) { any(false, toggled(if (d.any) emptyList() else d.guests, p.key)) }
                        Pill("Somebody else ›", "plus-somebody", at = At.CHOICE) { dialog = Dialogs.PEOPLE }
                    }
                    Ask.WHERE -> Line {
                        fun online(on: Boolean) = if (d.meeting) d.copy(onlineMeeting = on) else d.copy(onlineEvent = on)
                        val before = homes.flatMap { it.world.eventPlaces("") }.distinct().filter { it != "Online" }.take(8)
                        Pill("Online", "plus-online", d.online, true) { set(online(true)) }
                        if (d.online) Box(Modifier.width(250.dp)) { BelfryTextField(
                            d.link, { set(d.copy(link = it.take(2000))) }, Modifier.testTag("plus-link"), placeholder = if (d.meeting) "Your own link (or one is made)" else "Link of the meeting",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        ) }
                        for (p in before) Pill(p, "plus-place", !d.online && d.place == p, true) { set(online(false).copy(place = p)); ask = Ask.NONE }
                        Box(Modifier.width(230.dp)) { BelfryTextField(if (d.online || d.place in before) "" else d.place, { set(online(false).copy(place = it.take(300))) }, Modifier.testTag("plus-place-field"), placeholder = "Another place", keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)) }
                    }
                    else -> Unit
                } }
            }
        }
    }

    // ---- a voice message, by the recorder every conversation has
    if (recording) d.to?.let(::of)?.let { p -> account(makers, p.key)?.let { a ->
        InAccount(a) { sh.belfry.app.ui.people.DmRecorderSheet(p.conv, onSent = { recording = false; done(a, Routes.conversation(p.conv), if (a.status.online) "Sent to ${p.first}." else "It goes to ${p.first} once you’re online.") }) { recording = false } }
    } }

    // ---- the system's own pickers, and the list of everybody
    fun dayIs(x: LocalDate) {
        if (x.isBefore(today)) { error = PlusText.NO_CLEAR_DAY; return }
        if (d.kind == PlusKind.TODO) set(d.copy(due = x)) else setWhen(whenIs.copy(day = x, last = null, time = whenIs.time?.let { PlusText.hourOn(x, it, now) }))
    }
    when (dialog) {
        Dialogs.NONE -> Unit
        Dialogs.DAY -> PickDate(if (d.kind == PlusKind.TODO) due ?: today else whenIs.day, { dialog = Dialogs.NONE }) { dialog = Dialogs.NONE; dayIs(it) }
        Dialogs.TIME -> PickTime(whenIs.time ?: LocalTime.of(10, 0), { dialog = Dialogs.NONE }) { dialog = Dialogs.NONE; setWhen(whenIs.copy(time = it)) }
        Dialogs.LAST_DAY -> PickDate(whenIs.end.toLocalDate(), { dialog = Dialogs.NONE }) { x ->
            if (whenIs.time == null) { dialog = Dialogs.NONE; whenIs.until(x.atStartOfDay())?.let(::setWhen) ?: run { error = PlusText.BEFORE } } else { lastDay = x; dialog = Dialogs.LAST_TIME }
        }
        Dialogs.LAST_TIME -> PickTime(whenIs.end.toLocalTime(), { dialog = Dialogs.NONE }) { t -> dialog = Dialogs.NONE; whenIs.until(LocalDateTime.of(lastDay ?: whenIs.day, t))?.let(::setWhen) ?: run { error = PlusText.BEFORE } }
        Dialogs.PEOPLE -> PickPeople(
            title = when (d.kind) { PlusKind.MESSAGE -> "New message"; PlusKind.TODO -> "Who is it for?"; else -> "Who is invited?" },
            makers = makers, contacts = contacts, start = when (d.kind) { PlusKind.MESSAGE -> emptyList(); PlusKind.TODO -> d.doers; else -> if (d.any) emptyList() else d.guests }, many = d.kind != PlusKind.MESSAGE,
            onMore = if (d.kind == PlusKind.MESSAGE) ({ dialog = Dialogs.NONE; state.open = false; any.nav.go(Routes.NEW_CONVERSATION) }) else null, onDismiss = { dialog = Dialogs.NONE },
        ) { l ->
            dialog = Dialogs.NONE; ask = Ask.NONE
            set(when (d.kind) {
                PlusKind.MESSAGE -> d.copy(to = l.firstOrNull() ?: d.to)
                PlusKind.TODO -> d.copy(who = if (l.isEmpty()) "me" else "people", doers = l)
                else -> (if (d.meeting) d.copy(anyMeeting = false) else d.copy(anyEvent = l.isEmpty())).copy(guests = l)
            })
        }
    }
}

/** The back of an event's card: a plain form, Done turns it over again. */
@Composable
private fun Back(d: PlusDraft, allDay: Boolean, onAllDay: (Boolean) -> Unit, set: (PlusDraft) -> Unit, flip: () -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().background(tint(d.kind, c.isDark)).heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Event settings", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.weight(1f))
        IconAction(MoreIcons.Flip, "Back to the event", flip, Modifier.testTag("plus-flip-back"))
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(allDay, role = Role.Switch, onValueChange = onAllDay).heightIn(min = 48.dp).testTag("plus-all-day"), verticalAlignment = Alignment.CenterVertically) {
            Text("All day", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = c.text, modifier = Modifier.weight(1f))
            Switch(allDay, onCheckedChange = null, colors = SwitchDefaults.colors(checkedThumbColor = c.onAccent, checkedTrackColor = c.accent, uncheckedBorderColor = edge(), uncheckedThumbColor = edge()))
        }
        Spacer(Modifier.size(10.dp))
        BelfryTextField(d.desc, { set(d.copy(desc = it.take(5000))) }, Modifier.testTag("plus-desc"), label = "Description", placeholder = "What should people know?", singleLine = false, minLines = 3, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
        Spacer(Modifier.size(14.dp))
        BelfryTextField(d.url, { set(d.copy(url = it.take(2000))) }, label = "Web page", placeholder = "https://", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
        Text("Who sees it", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 14.dp))
        Column(Modifier.selectableGroup()) {
            for (v in listOf(Visibility.MEMBERS, Visibility.PUBLIC, Visibility.LINK)) Row(
                Modifier.fillMaxWidth().selectable(v == d.sees, role = Role.RadioButton) { set(d.copy(sees = v)) }.heightIn(min = 54.dp).testTag("plus-sees-" + v.key), verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(v == d.sees, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = edge()))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(v.label, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = c.text)
                    Text(v.hint, fontSize = 14.sp, color = c.muted)
                }
            }
        }
    }
    PlusFoot { Wide("Done", "plus-settings-done", filled = true, onClick = flip) }
}

/** The town square goes by its community's name; another place says its own, with the community when there are several. */
private fun spotName(s: Spot, single: Boolean, all: List<OpenAccount>): String =
    if (s.town) (if (single) s.g.name else s.a.community) else if (all.size > 1) "${s.a.community} · ${s.g.word}" else s.g.word

/** Everybody of my communities, over the whole screen: a search that stays on top, a line to choose a community, ticks. */
@Composable
private fun PickPeople(title: String, makers: List<OpenAccount>, contacts: List<Pick>, start: List<String>, many: Boolean, onMore: (() -> Unit)?, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val c = Belfry.colors
    val picked = remember { mutableStateListOf<String>().apply { addAll(start) } }
    var q by remember { mutableStateOf("") }
    var only by remember { mutableStateOf("") }
    val asked = fold(q.trim())
    val hits = contacts.filter { (only.isEmpty() || it.account == only) && (asked.isEmpty() || fold(it.name).contains(asked)) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(c.bg).testTag("plus-people")) {
            TopBar(title, navigation = { IconAction(BelfryIcons.Close, "Cancel", onDismiss) }, actions = {
                if (many) TextButton(onClick = { onDone(picked.toList()) }, modifier = Modifier.testTag("plus-people-done")) { Text("Done", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text) }
            })
            BelfryTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("plus-people-search"), placeholder = "Search")
            if (makers.size > 1) Chips(listOf("" to "All") + makers.map { it.id to it.community }, only) { only = it }
            LazyColumn(Modifier.fillMaxSize()) {
                if (onMore != null && asked.isEmpty()) item {
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onMore).padding(16.dp).testTag("plus-people-more"), verticalAlignment = Alignment.CenterVertically) {
                        Icon(BelfryIcons.Mail, contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
                        Text("A group, an e-mail or an address", fontSize = 16.sp, color = c.text, modifier = Modifier.padding(start = 16.dp))
                    }
                }
                items(hits, key = { it.key }) { p -> PickRow(p, makers.firstOrNull { it.id == p.account }, p.key in picked) { if (!many) onDone(listOf(p.key)) else if (!picked.remove(p.key)) picked.add(p.key) } }
                if (hits.isEmpty()) item { Text(if (asked.isEmpty()) "Nobody else is there yet." else "Nobody found for “${q.trim()}”.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}
