package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventPage
import sh.belfry.core.model.EventStatus
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.channelCounts

/*
 * The event's page (boards events/evp-*, 2026-12-25; the web's EventTop.tsx / Events.tsx at 54c6245): the bar alone on top
 * (title, when and where, ⌄), what the event is on the page only until I answered (then in the panel ⌄ brings down), my part
 * in one line, and the tabs Updates · Attendees · Chat · Photos over the chat.
 */

/** The bar: ‹, the title, when · where, ⌄. A tap on the words opens the panel too. [onCut]: the title didn't fit. */
@Composable
internal fun EventBar(e: CalEvent, online: Boolean, open: Boolean, onBack: () -> Unit, onMenu: () -> Unit, onCut: (Boolean) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now = LocalSession.current.now()
    val sub = listOfNotNull(
        if (e.meeting) "Meeting" else null,
        sh.belfry.app.ui.chat.ChatFormat.day(world, e.start, now) + if (e.allDay) "" else ", " + CardFormat.whenText(world, e).substringBefore(" – "),
        e.location?.ifEmpty { null } ?: if (online) "Online" else null,
    ).joinToString(" · ")
    Column(Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars).testTag("event-bar")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onBack)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = EventPage.menuLabel(open), onClick = onMenu)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, onTextLayout = { onCut(it.hasVisualOverflow) }, modifier = Modifier.testTag("event-title"),
                )
                Text(sub, fontSize = 13.sp, lineHeight = 17.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("event-when"))
            }
            IconAction(if (open) BelfryIcons.ChevronUp else BelfryIcons.ChevronDown, EventPage.menuLabel(open), onMenu, Modifier.testTag("event-more"))
        }
        Hairline()
    }
}

/** "About the event ⌃": folds what the event is; it is in ⌄ then. */
@Composable
internal fun EventFoldLine(onFold: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Hide", onClick = onFold).semantics { stateDescription = "Shown" }
            .padding(horizontal = 16.dp).testTag("event-fold"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(EventPage.ABOUT, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f))
        Icon(BelfryIcons.ChevronUp, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
    }
}

/** What the event is: picture, when, where, hosts and who goes, the text, its links. The same on the page and in the panel. */
@Composable
internal fun EventFacts(
    e: CalEvent, hosts: List<String>, api: ApiEvent?, going: Int, maybe: Int, online: Boolean, holds: Boolean, title: Boolean,
    onPeople: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now = LocalSession.current.now()
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("event-details"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        e.cover?.let { androidx.compose.foundation.layout.Box(Modifier.testTag("event-cover")) { EventCover(it, Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(16.dp))) } }
        // the bar has it in one line; whole here when it was cut there
        if (title) Text(sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.testTag("event-title-whole"))
        Fact(Icons.Outlined.Schedule, "event-date") {
            Text(CardFormat.dayAndWhen(world, e, now), fontSize = 16.sp, lineHeight = 21.sp, color = c.text)
        }
        EventWhere(e, directions = true, online = online)
        val names = (api?.hostedBy?.map { it.second.ifEmpty { world.displayName(it.first) } }?.ifEmpty { null } ?: hosts.map { if (it == world.me) "you" else world.displayName(it) })
        if (names.isNotEmpty()) Fact(BelfryIcons.Users, "event-hosted-by", onPeople) {
            Text(EventPage.hostedBy(sh.belfry.core.model.EventShape.names(names), going, maybe), fontSize = 16.sp, lineHeight = 21.sp, color = c.text)
        }
        if (e.description.isNotEmpty()) {
            var all by rememberSaveable(e.coord) { mutableStateOf(false) }
            // six lines, then Show more (the chat stays near); a guess by length keeps Markdown whole
            val long = e.description.length > 320 || e.description.count { it == '\n' } > 6
            sh.belfry.app.ui.kit.MarkdownText(e.description, fontSize = 16.sp, maxLines = if (all || !long) Int.MAX_VALUE else 6)
            if (long) Text(
                if (all) "Show less" else "Show more", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { all = !all }.padding(vertical = 10.dp).testTag("event-more-details"),
            )
        }
        EventLinkRows(e, online, holds, null) {}
    }
}

@Composable
private fun Fact(icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "See who is coming", onClick = onClick).heightIn(min = 40.dp) else Modifier).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
        GapW(12)
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { content() }
        if (onClick != null) Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(18.dp))
    }
}

/** While it is on (evp-host-on): until when, and the one thing to do. Green, and in words: no colour alone says it. */
@Composable
internal fun EventOnNow(until: String?, action: String?, onAction: () -> Unit) {
    val green = goingColor()
    Row(
        Modifier.fillMaxWidth().background(green.copy(alpha = 0.10f)).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp).testTag("event-on-now"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = green, modifier = Modifier.size(20.dp))
        GapW(10)
        Text(EventPage.onNow(until), fontSize = 16.sp, color = green, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) sh.belfry.app.ui.kit.BusyButton(action, onClick = { onAction() }, small = true, modifier = Modifier.testTag("event-on-now-do"))
    }
    Hairline()
}

/**
 * Updates · Attendees (24) · Chat · Photos, each on one line (EV-129). ASKING: who asks to come, for a host, as a count on the tab
 * (Xavier, 18 Dec: here, not a button on the event). What is left of the width is shared; when they don't fit (a large number, a large
 * font) each keeps its own width and the line slides sideways.
 */
@Composable
internal fun EventTabs(e: CalEvent, going: Int, asking: Int, on: EventPage.Tab, onPick: (EventPage.Tab) -> Unit) {
    val c = Belfry.colors
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().testTag("event-tabs")) {
        val room = constraints.maxWidth
        androidx.compose.ui.layout.Layout(modifier = Modifier.horizontalScroll(rememberScrollState()), content = {
            for (t in EventPage.Tab.entries) {
                val chosen = t == on
                val n = if (t == EventPage.Tab.PEOPLE) asking else 0
                Column(
                    Modifier.clickable(role = Role.Tab) { onPick(t) }.semantics { selected = chosen; if (n > 0) stateDescription = "$n asking to come" }.testTag("event-tab-" + t.name.lowercase()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            EventPage.label(t, e.meeting, going), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                            color = if (chosen) c.text else c.muted, maxLines = 1, softWrap = false,
                        )
                        if (n > 0) { GapW(4); sh.belfry.app.ui.kit.CountBadge(n, Modifier.testTag("event-tab-asking"), small = true) }
                    }
                    // the line is as wide as its tab
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) c.text else c.bg))
                }
            }
        }) { tabs, _ ->
            val own = tabs.map { it.maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) }
            val more = (room - own.sum()).coerceAtLeast(0) / tabs.size
            val high = maxOf(48.dp.roundToPx(), tabs.maxOf { it.minIntrinsicHeight(androidx.compose.ui.unit.Constraints.Infinity) })
            val placed = tabs.mapIndexed { i, t -> t.measure(androidx.compose.ui.unit.Constraints.fixed(own[i] + more, high)) }
            layout(placed.sumOf { it.width }, high) { var x = 0; for (p in placed) { p.placeRelative(x, 0); x += p.width } }
        }
    }
    Hairline()
}

/**
 * The panel ⌄ brings down (evp-menu): [facts] first, who reads the chat, then the rows; one with nothing behind it isn't
 * shown. A row that pushes a screen leaves the panel open, as in a channel (UI-99); one that opens a sheet closes it.
 */
@Composable
internal fun EventMenu(
    e: CalEvent, inside: Boolean, host: Boolean, mayCheck: Boolean, answered: Boolean, leaves: Boolean, going: Int, asking: Int, tickets: Int, /** My links to give away that are free; null: I bought none. */ gifts: Int? = null,
    facts: @Composable () -> Unit, onTab: (EventPage.Tab) -> Unit, closed: () -> Unit = {}, open: (EventSheet) -> Unit,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    val g = world.group(e.groupId)
    val n = world.channelCounts(e.groupId, session.now())
    var who by remember { mutableStateOf(false) }
    var notify by remember { mutableStateOf(false) }
    if (notify) sh.belfry.app.ui.info.NotifySheet(e.groupId, onDismiss = { notify = false })
    @Composable fun Item(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tag: String, value: String? = null, danger: Boolean = false, onClick: () -> Unit) {
        Hairline()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = if (danger) c.danger else c.text, modifier = Modifier.size(22.dp))
            GapW(12)
            Text(title, fontSize = 17.sp, color = if (danger) c.danger else c.text, modifier = Modifier.weight(1f))
            if (value != null) Text(value, fontSize = 15.sp, color = c.muted)
            GapW(6)
            Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(18.dp))
        }
    }
    Column(Modifier.fillMaxWidth().background(c.bg).verticalScroll(rememberScrollState()).testTag("event-menu")) {
        facts()
        if (g != null) {
            val own = g.isPrivate || session.privateNow(g.id)
            Item(BelfryIcons.Users, EventPage.readers(own), "event-menu-who") { who = true }
            if (who) BelfrySheet(onDismiss = { who = false }, title = "Who can read this chat") {
                Text(EventPage.readersWhole(own, g.closed), fontSize = 16.sp, lineHeight = 22.sp, color = c.text, modifier = Modifier.padding(bottom = 24.dp))
            }
        }
        if (inside) {
            Item(BelfryIcons.Search, "Search", "event-menu-search") { nav.go(Routes.search(e.groupId)) }
            if (n.todos > 0) Item(sh.belfry.app.ui.kit.MoreIcons.Todo, "To-dos", "event-menu-todos", (n.todos - n.todosDone).takeIf { it > 0 }?.toString()) { nav.go(Routes.channelPlace(e.groupId, ChannelPlaceKey.TODOS)) }
            sh.belfry.app.ui.chat.AddHere.of(e.groupId)?.let { add -> Item(BelfryIcons.Plus, "Add…", "event-menu-add") { closed(); add() } }
            Item(Icons.Outlined.Image, "Photos", "event-menu-photos", n.photos.takeIf { it > 0 }?.toString()) { onTab(EventPage.Tab.PHOTOS) }
            if (n.files > 0) Item(Icons.Outlined.AttachFile, "Files", "event-menu-files", n.files.toString()) { nav.go(Routes.files(e.groupId)) }
        }
        if (!e.remote) Item(BelfryIcons.Users, if (e.meeting) "People" else "Attendees", "event-menu-people", if (asking > 0) "$asking asking" else going.takeIf { it > 0 }?.toString()) { onTab(EventPage.Tab.PEOPLE) }
        if (tickets > 0) Item(Icons.Outlined.ConfirmationNumber, "Tickets", "event-menu-tickets", tickets.toString()) { open(EventSheet.AllTickets) }
        if (gifts != null) Item(Icons.Outlined.ConfirmationNumber, sh.belfry.core.model.GiftText.TITLE, "event-menu-gifts", gifts.takeIf { it > 0 }?.toString()) { open(EventSheet.Gifts) }
        if (inside && !world.amGuest && !world.isLocked(e.groupId)) Item(Icons.Outlined.NotificationsNone, "Notifications", "event-menu-notifications") { notify = true }
        if (e.isNew) Item(BelfryIcons.Share, "Share", "event-menu-share") { open(EventSheet.Qr) }
        if (host && e.isNew) {
            if (!e.meeting) Item(BelfryIcons.Users, "Invite people", "event-menu-invite") { open(EventSheet.Invite) }
            Item(BelfryIcons.Edit, "Edit event", "event-edit") { nav.go(Routes.editEvent(e.coord)) }
            Item(BelfryIcons.Link, "Co-host invitation link", "menu-cohost") { open(EventSheet.CoHost) }
            if (world.makesCodes(e)) Item(Icons.Outlined.LocalOffer, sh.belfry.core.model.HostCodes.TITLE, "menu-codes") { nav.go(Routes.codes(e.coord)) }
        }
        if (mayCheck) Item(BelfryIcons.Qr, EventPage.CHECK_IN, "event-menu-checkin") { nav.go(Routes.checkIn(e.coord)) }
        if (answered) Item(BelfryIcons.Check, "Change my answer", "event-menu-answer") { open(EventSheet.Answer) }
        if (leaves) Item(BelfryIcons.Close, "Leave the event…", "event-menu-leave", danger = true) { open(EventSheet.Leave) }
        if (host && e.isNew) {
            if (e.status == EventStatus.CANCELLED) Item(BelfryIcons.Calendar, "Reopen the event", "event-menu-reopen") { open(EventSheet.Reopen) }
            else Item(BelfryIcons.Close, "Cancel the event…", "event-menu-cancel", danger = true) { open(EventSheet.Cancel) }
        }
        if (e.isNew && host && e.creator == world.me || !e.isNew && e.author == world.me) Item(BelfryIcons.Trash, "Delete the event…", "event-delete", danger = true) { open(EventSheet.Delete) }
    }
}
