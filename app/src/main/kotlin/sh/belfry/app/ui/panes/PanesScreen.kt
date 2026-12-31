package sh.belfry.app.ui.panes

import sh.belfry.app.ui.people.ConflictDot
import sh.belfry.core.model.conflicts
import sh.belfry.core.model.guestLine
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.nav.Routes
import sh.belfry.core.model.PlusKind
import sh.belfry.app.ui.shell.LocalShell
import sh.belfry.app.ui.shell.PlaceCounts
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.rememberPlaceCounts
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.PlaceNames
import sh.belfry.core.model.welcomeDue

/** What each place shows (an account id; none: everything), kept on this device only: no belfry ever hears of it. */
class PlaceChoices(private val context: Context?) {
    private val prefs get() = context?.getSharedPreferences("panes", Context.MODE_PRIVATE)
    private val map = mutableStateMapOf<String, String>().apply { prefs?.all?.forEach { (k, v) -> if (v is String) put(k, v) } }
    operator fun get(place: ShellState.Place): String? = map["place:" + place.name]
    operator fun set(place: ShellState.Place, id: String?) = put("place:" + place.name, id)
    /** The community something new was last written in: offered first. */
    var last: String?
        get() = map["last"]
        set(v) = put("last", v)
    private fun put(k: String, v: String?) {
        if (v == null) map.remove(k) else map[k] = v
        prefs?.edit()?.let { if (v == null) it.remove(k) else it.putString(k, v) }?.apply()
    }
}

/** The places on this window, in the bar's order (Xavier, 29 Dec 2026: "Messages then groups at the bottom."); on a phone Contacts opens from Messages. A guest everywhere has three. */
internal fun placesFor(guest: Boolean, wide: Boolean): List<ShellState.Place> =
    listOfNotNull(
        ShellState.Place.HOME, ShellState.Place.CALENDAR, ShellState.Place.CONTACTS.takeIf { wide && !guest }, ShellState.Place.MESSAGES.takeIf { !guest },
        ShellState.Place.GROUPS.takeIf { !guest }, ShellState.Place.TOWN,
    )

private fun title(p: ShellState.Place) = when (p) {
    ShellState.Place.HOME -> PlaceNames.TODAY
    ShellState.Place.CALENDAR -> PlaceNames.CALENDAR
    ShellState.Place.CONTACTS -> "Contacts"
    ShellState.Place.MESSAGES -> PlaceNames.MESSAGES
    ShellState.Place.GROUPS -> PlaceNames.GROUPS
    ShellState.Place.TOWN -> PlaceNames.TOWN_PLACE
}

private fun icons(p: ShellState.Place): Pair<ImageVector, ImageVector> = when (p) {
    ShellState.Place.HOME -> Icons.Outlined.WbSunny to Icons.Filled.WbSunny
    ShellState.Place.CALENDAR -> Icons.Outlined.CalendarMonth to Icons.Filled.CalendarMonth
    ShellState.Place.CONTACTS -> Icons.Outlined.PeopleOutline to Icons.Filled.People
    ShellState.Place.MESSAGES -> Icons.Outlined.ChatBubbleOutline to Icons.Filled.ChatBubble
    ShellState.Place.GROUPS -> Icons.Outlined.Groups to Icons.Filled.Groups
    ShellState.Place.TOWN -> Icons.Outlined.AccountBalance to Icons.Filled.AccountBalance
}

/** What is new in a place, per community: the tab's number, and the numbers in the list of communities. */
private fun newsOf(p: ShellState.Place, c: PlaceCounts): Int = when (p) {
    ShellState.Place.HOME -> c.requests + c.toAgree + c.todosOnMe + c.mentions
    ShellState.Place.CALENDAR -> c.invitedNew
    ShellState.Place.CONTACTS -> c.requests
    ShellState.Place.MESSAGES -> c.dmConvs
    ShellState.Place.GROUPS -> c.groups
    ShellState.Place.TOWN -> c.town
}

/**
 * The app's home: five places over ALL my communities (Xavier, 2026-12-25: "oriented on the user, not the community"). Each
 * shows everything until one community is chosen, from its title or by holding its tab, and keeps its own choice.
 */
@Composable
fun PanesScreen(shell: ShellState, choices: PlaceChoices = LocalContext.current.let { c -> remember { PlaceChoices(c.applicationContext) } }) {
    val c = Belfry.colors
    val all = rememberOpenAccounts()
    val counts = remember { mutableStateMapOf<String, PlaceCounts>() }
    for (a in all) key(a.id) {
        InAccount(a) {
            val n = rememberPlaceCounts()
            SideEffect { if (counts[a.id] != n) counts[a.id] = n }
            FirstMinutes(a)
        }
    }
    val plus = remember { PlusState() }
    KeepPlus(plus, all)
    val wide = navColumnStays()
    val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder() // each place comes back as it was left
    val guest = all.all { it.guest }
    val places = placesFor(guest, wide)
    // Contacts of a phone: over Messages, whose tab stays lit; ‹ leads back there
    val over = shell.place == ShellState.Place.CONTACTS && !wide && !guest
    val place = shell.place.takeIf { it in places || over } ?: ShellState.Place.HOME
    val lit = if (over) ShellState.Place.MESSAGES else place
    val toMessages: (() -> Unit)? = if (over) ({ shell.place = ShellState.Place.MESSAGES }) else null
    androidx.activity.compose.BackHandler(enabled = over) { toMessages?.invoke() }
    // the place's own tab tapped again: Town goes to its newest message
    val go: (ShellState.Place) -> Unit = { if (it == shell.place) shell.again++; shell.place = it }
    fun whoHas(p: ShellState.Place) = if (p == ShellState.Place.CONTACTS || p == ShellState.Place.MESSAGES || p == ShellState.Place.GROUPS) all.filter { !it.guest } else all
    fun chosen(p: ShellState.Place) = Chosen(whoHas(p), choices[p])
    fun news(p: ShellState.Place) = whoHas(p).associate { a -> a.id to (counts[a.id]?.let { newsOf(p, it) } ?: 0) }
    val badges = places.associateWith { p -> news(p).values.sum() }
    var held by remember { mutableStateOf<ShellState.Place?>(null) }
    val holds: (ShellState.Place) -> (() -> Unit)? = { p -> if (whoHas(p).size > 1) ({ held = p }) else null }
    val tab: @Composable (ShellState.Place) -> Unit = { p ->
        CommunityMenu(held == p, { held = null }, chosen(p), news(p)) { id -> choices[p] = id; shell.place = p }
    }
    sh.belfry.app.update.UnderUpdateBar {
        androidx.compose.runtime.CompositionLocalProvider(LocalShell provides shell) {
            val body: @Composable (Modifier) -> Unit = { m -> Box(m) { kept.SaveableStateProvider(place.name) { Body(plus, place, chosen(place), choices, news(place), counts, shell.again, toMessages, if (wide) null else ({ shell.place = ShellState.Place.CONTACTS })) }; PlusOf(plus, place, chosen(place)) } }
            if (wide) Row(Modifier.fillMaxSize().background(c.bg)) {
                PlacesRail(places, lit, badges, holds, tab, go)
                Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                body(Modifier.weight(1f).fillMaxHeight())
            } else {
                val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                Column(Modifier.fillMaxSize().background(c.bg)) {
                    body(Modifier.weight(1f).then(if (!keyboard) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier))
                    if (!keyboard) PlacesBar(places, lit, badges, holds, tab, go)
                }
            }
        }
    }
}

@Composable
private fun Body(plus: PlusState, place: ShellState.Place, chosen: Chosen, choices: PlaceChoices, news: Map<String, Int>, counts: Map<String, PlaceCounts>, again: Int, onBack: (() -> Unit)?, onContacts: (() -> Unit)?) {
    // what is written new goes to the place's one community, or asks which; a guest of one can't start anything there
    val doing = rememberDoing(chosen.shown.filter { !it.guest }, choices.last) { choices.last = it }
    val anyMember = chosen.shown.any { !it.guest }
    val from = chosen.one ?: homeOf(chosen.all)
    // a guest sees in Town how long they are in (0.30.0 had lost it); of several communities only in the one chosen
    val guest = if (place == ShellState.Place.TOWN) chosen.one?.let { it.world.guestLine(it.session.now()) } else null
    val header: @Composable (String?, @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) -> Unit = { alone, actions ->
        PlaceHeader(title(place), chosen, { choices[place] = it }, news, alone = guest ?: alone, note = guest, navigation = onBack?.let { b -> { BackButton(b) } }, actions = {
            OfflineWord(chosen)
            actions()
            // my face in every place: Me, in the community this place shows
            val mine = from
            if (mine != null) Box(Modifier.padding(horizontal = 8.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = MeText.TITLE) { mine.nav.go(Routes.meAll(chosen.one?.id?.takeIf { chosen.several })) }.testTag("top-me")) {
                Avatar(mine.world.face(mine.world.me), size = 34.dp)
                if (chosen.all.any { it.world.conflicts().isNotEmpty() }) ConflictDot()
            }
        })
    }
    when (place) {
        ShellState.Place.HOME -> TodayPlace(chosen, counts, header = {
            header(chosen.one?.community) {
                if (anyMember) IconAction(BelfryIcons.Search, "Search", { doing(Doing("Search") { it.nav.go(Routes.search()) }) }, modifier = Modifier.testTag("today-search"))
            }
        }, last = choices.last, onUsed = { choices.last = it }, doing = doing)
        ShellState.Place.CALENDAR -> CalendarAllPlace(chosen, news, onAdd = if (anyMember) ({ day -> plus.start(PlusKind.EVENT, day, sure = true, now = clockOf(chosen)) }) else null, onDay = { day, sure -> plus.onDay = day to sure }) { header(chosen.one?.community) {} }
        ShellState.Place.CONTACTS -> ContactsPlace(chosen) { alone, actions ->
            header(alone) { if (actions != null) actions() else IconAction(BelfryIcons.Plus, "Invite someone", { doing(Doing("Invite someone") { choices[place] = it.id }) }, Modifier.testTag("contacts-invite")) }
        }
        ShellState.Place.MESSAGES -> MessagesPlace(chosen, header = { alone ->
            header(alone) {
                // a phone's way to Contacts (Xavier, 31 Dec 2026); who asks to join stands in Today (UI-131)
                if (onContacts != null) IconAction(BelfryIcons.Users, "Contacts", onContacts, Modifier.testTag("messages-contacts"))
            }
        })
        ShellState.Place.GROUPS -> GroupsAllPlace(chosen) {
            header(chosen.one?.community) { IconAction(BelfryIcons.Plus, "New group", { doing(Doing("New group") { it.nav.go(Routes.createPod("general")) }) }, Modifier.testTag("groups-new")) }
        }
        ShellState.Place.TOWN -> TownPlace(chosen, { d -> doing(d) }, again) { channel ->
            header(chosen.one?.community) {
                // a channel chosen: its own screen has its menu, its people, its bell
                val a = chosen.one
                if (a != null && channel != null) IconAction(BelfryIcons.More, "Open the channel", { a.nav.openChannel(channel) }, Modifier.testTag("town-open-channel"))
                else if (anyMember) IconAction(BelfryIcons.Search, "Search", { doing(Doing("Search") { it.nav.go(Routes.search()) }) }, Modifier.testTag("town-search"))
            }
        }
    }
}

private fun clockOf(chosen: Chosen): java.time.LocalDateTime = (chosen.shown.firstOrNull { !it.guest } ?: chosen.all.first()).let { java.time.Instant.ofEpochSecond(it.session.now()).atZone(it.world.ctx.zone).toLocalDateTime() }

/** The round plus of Today (a to-do), Calendar (an event, on the day on show) and Messages (a message); Groups and Town have none (Xavier, 31 Dec 2026). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.PlusOf(plus: PlusState, place: ShellState.Place, chosen: Chosen) {
    val kind = when (place) { ShellState.Place.HOME -> PlusKind.TODO; ShellState.Place.CALENDAR -> PlusKind.EVENT; ShellState.Place.MESSAGES -> PlusKind.MESSAGE; else -> null }
    // an answer that can still be undone: its bar has the foot of the screen, nothing stands over its Undo
    var undo = false
    for (a in chosen.shown) key(a.id) { val held by a.session.events.cohostHeld.collectAsState(); if (held.isNotEmpty()) undo = true }
    if (undo && !plus.open) return
    if (kind != null && chosen.shown.any { !it.guest }) {
        PlusButton(plus, Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            val now = clockOf(chosen)
            val (day, sure) = plus.onDay.takeIf { place == ShellState.Place.CALENDAR } ?: (null to false)
            // a day that is over: today
            if (place == ShellState.Place.CALENDAR) plus.start(kind, day?.takeIf { !it.isBefore(now.toLocalDate()) } ?: now.toLocalDate(), sure, now) else plus.start(kind, now = now)
        }
        if (plus.open) PlusSheet(plus, chosen.shown)
    }
    PlusSaid(plus, chosen.all, Modifier.align(Alignment.BottomCenter))
}

/** A new member's first minutes in a community (SPEC 19.32): its welcome, once, on a device that saw them as a guest there. */
@Composable
private fun FirstMinutes(a: OpenAccount) {
    val w = a.world
    LaunchedEffect(w.amGuest, w.charterTicked) {
        val due = withContext(Dispatchers.IO) {
            val store = a.session.store
            if (w.amGuest) store.set("ui:saw-guest", "1")
            (store.get("ui:welcomed") == null && w.welcomeDue(store.get("ui:saw-guest") == "1")).also { if (it) store.set("ui:welcomed", "1") }
        }
        if (due) a.nav.go(Routes.WELCOME)
    }
}

/**
 * Holding a tab opens the list of communities (the demo). Seen before the tab itself sees it, and the finger's lifting is then
 * taken, so holding never also opens the place. Screen readers get it as an action of the tab.
 */
private fun Modifier.held(onHold: (() -> Unit)?): Modifier = if (onHold == null) this else this
    .semantics { customActions = listOf(CustomAccessibilityAction(PanesText.CHOOSE) { onHold(); true }) }
    .pointerInput(onHold) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val long = try {
                withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(PointerEventPass.Initial) }
                false
            } catch (e: PointerEventTimeoutCancellationException) { true }
            if (long) {
                onHold()
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
            }
        }
    }

/** What is new, for a screen reader: Material leaves everything in a tab's icon out of what it says, the number with it. */
private fun Modifier.said(p: ShellState.Place, badge: Int): Modifier = if (badge <= 0) this else this.semantics {
    stateDescription = if (p == ShellState.Place.CALENDAR || p == ShellState.Place.TOWN) "Something new" else "$badge new"
}

/** A number, not a dot, wherever something can be counted; Calendar and Town only say that there is something (a filled shape: e-ink). */
@Composable
private fun PlaceIcon(p: ShellState.Place, on: Boolean, badge: Int) {
    val (plain, filled) = icons(p)
    BadgedBox(badge = {
        if (badge > 0 && (p == ShellState.Place.CALENDAR || p == ShellState.Place.TOWN)) Badge(containerColor = Belfry.colors.badge, modifier = Modifier.testTag("place-dot-" + p.name.lowercase()))
        else if (badge > 0) Badge(modifier = Modifier.offset(x = 8.dp, y = (-2).dp), containerColor = Belfry.colors.badge, contentColor = Belfry.colors.onBadge) { Text(if (badge > 99) "99+" else badge.toString()) }
    }) { Icon(if (on) filled else plain, contentDescription = null) }
}

@Composable
private fun PlacesBar(
    places: List<ShellState.Place>, on: ShellState.Place, badges: Map<ShellState.Place, Int>, holds: (ShellState.Place) -> (() -> Unit)?,
    menu: @Composable (ShellState.Place) -> Unit, go: (ShellState.Place) -> Unit,
) {
    val c = Belfry.colors
    val colors = NavigationBarItemDefaults.colors(selectedIconColor = c.text, selectedTextColor = c.text, indicatorColor = c.surface2, unselectedIconColor = c.muted, unselectedTextColor = c.muted)
    NavigationBar(containerColor = c.bg, contentColor = c.text, tonalElevation = 0.dp, modifier = Modifier.testTag("places-bar")) {
        // (on a narrow phone a word may use the room beside it: never cut)
        for (p in places) NavigationBarItem(
            selected = on == p, onClick = { go(p) }, colors = colors, label = { Text(title(p), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible) },
            icon = { Box { PlaceIcon(p, on == p, badges[p] ?: 0); menu(p) } },
            modifier = Modifier.testTag("place-" + p.name.lowercase()).said(p, badges[p] ?: 0).held(holds(p)),
        )
    }
}

@Composable
private fun PlacesRail(
    places: List<ShellState.Place>, on: ShellState.Place, badges: Map<ShellState.Place, Int>, holds: (ShellState.Place) -> (() -> Unit)?,
    menu: @Composable (ShellState.Place) -> Unit, go: (ShellState.Place) -> Unit,
) {
    val c = Belfry.colors
    val colors = NavigationRailItemDefaults.colors(selectedIconColor = c.text, selectedTextColor = c.text, indicatorColor = c.surface2, unselectedIconColor = c.muted, unselectedTextColor = c.muted)
    NavigationRail(containerColor = c.bg, contentColor = c.text, modifier = Modifier.testTag("places-rail")) {
        for (p in places) NavigationRailItem(
            selected = on == p, onClick = { go(p) }, colors = colors, label = { Text(title(p), maxLines = 1) },
            icon = { Box { PlaceIcon(p, on == p, badges[p] ?: 0); menu(p) } },
            modifier = Modifier.testTag("place-" + p.name.lowercase()).said(p, badges[p] ?: 0).held(holds(p)),
        )
    }
}

/**
 * Whether the places stand at the left: 840 dp and wider, and any landscape window from 600 dp (Xavier, 2026-11-11: "in landscape
 * mode, the left column should always stay there for navigation").
 */
@Composable
fun navColumnStays(): Boolean {
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    return conf.screenWidthDp >= 840 || (conf.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && conf.screenWidthDp >= 600)
}

/** Beside the lists while nothing is open. */
@Composable
fun NothingOpen() {
    Box(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("nothing-open"), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = Belfry.colors.line, modifier = Modifier.size(56.dp))
    }
}
