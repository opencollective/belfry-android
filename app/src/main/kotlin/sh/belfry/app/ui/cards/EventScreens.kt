package sh.belfry.app.ui.cards

import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ConfirmationNumber
import sh.belfry.core.model.plainLine
import sh.belfry.core.model.hostsApplications
import sh.belfry.core.model.Prices
import sh.belfry.core.model.waitingForPayment
import sh.belfry.core.model.mayCheckIn
import sh.belfry.core.model.onEventDays
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.BackButton
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.AvatarStack
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.BusyState
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.Tabs
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.isSafeLink
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.shareText
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.signin.openInBrowser
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventPage
import sh.belfry.core.model.EventPeople
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.key
import sh.belfry.app.ui.kit.OnePulled
import sh.belfry.core.model.endOf
import sh.belfry.core.model.EventStatus
import sh.belfry.core.model.EventsTab
import sh.belfry.core.model.MyState
import sh.belfry.core.model.eventPeopleList
import sh.belfry.core.model.eventRole
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.Ticket
import sh.belfry.core.model.World
import sh.belfry.core.model.eventByKey
import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.eventUrl
import sh.belfry.core.model.eventsIn
import sh.belfry.core.model.getsCall
import sh.belfry.core.model.isHost
import sh.belfry.core.model.showsMyTicket
import sh.belfry.core.model.isOpen
import sh.belfry.core.model.meetingPeople
import sh.belfry.core.model.myState
import sh.belfry.core.model.stateLabel
import sh.belfry.core.model.stillGoing
import sh.belfry.core.model.eventNeedsMe
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.nestedscroll.nestedScroll
import sh.belfry.core.model.tickets

internal fun shownError(e: Throwable): String = (e as? ActionException)?.message ?: "That did not work. Try again."

private sealed interface EventsItem {
    data class Day(val label: String) : EventsItem
    data class Row(val e: CalEvent) : EventsItem
    data class Empty(val text: String) : EventsItem
    data object New : EventsItem
}

/** #/events: every event I can read (or one channel's cards): Upcoming / Mine / Hosting / Past. */
@Composable
fun EventsScreen(channel: String?, initialTab: Int = 0) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val now = session.now()
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val g = channel?.let { world.group(it) }
    val which = EventsTab.entries[tab]
    val list = world.eventsIn(which, now, channel)
    val rows = ArrayList<EventsItem>()
    if (list.isEmpty()) rows.add(EventsItem.Empty(which.empty))
    var lastDay = ""
    for (e in list) {
        val day = ChatFormat.day(world, e.start, now)
        if (which != EventsTab.PAST && day != lastDay) rows.add(EventsItem.Day(day))
        lastDay = day
        rows.add(EventsItem.Row(e))
    }
    rows.add(EventsItem.New)
    val create = { nav.go(Routes.createEvent(Routes.NO_CHANNEL)) }

    CardScreen(
        "Events",
        subtitle = g?.let { "# " + it.name },
        actions = { IconAction(BelfryIcons.Plus, "New event", create) },
    ) {
        Tabs(EventsTab.entries.map { it.label }, tab, { tab = it }, Modifier.testTag("events-tabs"))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(rows, key = { item ->
                when (item) {
                    is EventsItem.Day -> "day:" + item.label
                    is EventsItem.Row -> "event:" + item.e.coord
                    is EventsItem.Empty -> "<empty>"
                    is EventsItem.New -> "<new>"
                }
            }) { item ->
                when (item) {
                    is EventsItem.Day -> SectionTitle(item.label, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp))
                    is EventsItem.Row -> EventRow(item.e)
                    is EventsItem.Empty -> Muted(item.text, Modifier.padding(horizontal = 16.dp, vertical = 28.dp))
                    is EventsItem.New -> Box(Modifier.padding(16.dp)) {
                        BusyButton("New event", onClick = { create() }, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Ghost, icon = BelfryIcons.Plus)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventRow(e: CalEvent) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val c = Belfry.colors
    val s = world.stateLabel(e)
    Row(
        Modifier.fillMaxWidth().alpha(if (world.isPending(e.ev.id)) 0.6f else 1f).clickable { nav.go(Routes.event(e.coord)) }
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("event-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        e.cover?.let { cv -> EventCover(cv, Modifier.size(46.dp).clip(RoundedCornerShape(10.dp))) } ?: DateChip(world, e.start)
        GapW(12)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (e.status == EventStatus.CANCELLED) { Badge("Cancelled", Tone.Bad); GapW(6) }
                if (e.meeting) { Badge("Meeting"); GapW(6) }
                Text(sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Muted(CardFormat.dayAndWhen(world, e, LocalSession.current.now()) + (if (!e.location.isNullOrEmpty()) " · " + e.location else "") + (if (e.links.isNotEmpty()) " · online" else ""), maxLines = 1)
            Muted((if (s != null) "$s · " else "") + if (e.meeting) "${world.meetingPeople(e).size} people" else "${e.going} going", maxLines = 1)
        }
    }
}

/** An event's cover: a picture on the file server (when pictures load), or kept on the device (the demo). */
@Composable
internal fun EventCover(url: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val session = LocalSession.current
    val network = LocalNetworkImages.current
    if (url.startsWith(Session.LOCAL_BLOB)) {
        var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(url) { bitmap = withContext(Dispatchers.Default) { session.localBlob(url)?.let { Photos.decodeBytes(it) } } }
        bitmap?.let { Image(it, contentDescription = null, contentScale = contentScale, modifier = modifier.testTag("cover-loaded")) } ?: Box(modifier.background(Belfry.colors.surface2))
    } else if (url.startsWith("https://") && network) {
        AsyncImage(model = url, contentDescription = null, contentScale = contentScale, modifier = modifier)
    } else {
        Box(modifier.background(Belfry.colors.surface2))
    }
}

/**
 * One event (#/events/<link>): KEY is its coordinate or the last part of its URL. Ours when the
 * relay gave it to us, else the belfry's answer (a guest can't read the community relay).
 */
@Composable
fun EventScreen(key: String, ticket: String? = null) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val local = world.eventByKey(key)
    if (local != null) return EventView(local, null, ticket)
    val remote by session.events.remote.collectAsState()
    val isLink = !key.contains(':')
    // asked again when the connection comes back (offline is never "no such event", UI-76)
    val online = sh.belfry.app.ui.nav.LocalStatus.current.online
    LaunchedEffect(key, online) { if (isLink) session.events.fetch(key) }
    val got = remote[key]
    val api = got?.api
    if (api != null) return EventView(api.toCalEvent(world.ctx.zone, world.me), api, ticket)
    // a guest of this belfry (SPEC 19.71): the words of the signed-out screen and the two ways in
    val guest by session.guest.collectAsState()
    if (isLink && got?.error == "members_only" && (guest != null || world.amGuest)) {
        val accounts = sh.belfry.app.ui.nav.LocalAccounts.current
        val name = world.ctx.communityName.ifEmpty { session.community.name }
        CardScreen(name.ifBlank { "Event" }) {
            sh.belfry.app.ui.signin.MembersOnlyBody(name, onSignIn = { accounts.wayIn(key, false) }, onApply = { accounts.wayIn(key, true) }, modifier = Modifier.weight(1f))
        }
        return
    }
    val words = if (!isLink) sh.belfry.core.engine.RemoteEvent.Words("This event is not here (yet)", "It may still be syncing.") else sh.belfry.core.engine.RemoteEvent.words(got)
    CardScreen("Event") {
        EmptyState(words.title, text = words.text, icon = BelfryIcons.Calendar, modifier = Modifier.testTag(if (got?.unreachable == true) "event-offline" else "event-empty"), action = if (isLink && got != null && got.error != "not_found" && got.error != "members_only") {
            { BusyButton("Try again", onClick = { session.events.fetch(key, force = true) }, kind = ButtonKind.Ghost, small = true) }
        } else null)
    }
}

/** The sheets of an event's screen. */
internal enum class EventSheet { None, Take, Tickets, AllTickets, Guests, Qr, CoHost, Invite, Cancel, Reopen, Delete, Answer, Leave, Gifts }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventView(e: CalEvent, api: ApiEvent?, ticket: String? = null) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val c = Belfry.colors
    val now = session.now()
    var sheet by remember(e.coord) { mutableStateOf(EventSheet.None) }
    var ticketFor by remember(e.coord) { mutableStateOf<Ticket?>(null) }
    val p = world.eventPeople(e)
    // Buy for members too (EV-73): the belfry's own read of an event this device has says can_pay / checkout_url / codes
    val remoteEvents by session.events.remote.collectAsState()
    val netUp = sh.belfry.app.ui.nav.LocalStatus.current.online
    LaunchedEffect(e.link, netUp) { if (api == null && !e.remote && !world.amGuest) try { session.events.fetch(e.link) } catch (x: Exception) { } }
    val shop = api ?: remoteEvents[e.link]?.api
    val tks = buyable(world.tickets(e, api), api, shop)
    // "Your order" is a screen of its own (canvas 2026-12-17): the event by its link when the belfry is all I know of it
    val buy = { t: Ticket -> sheet = EventSheet.None; nav.go(Routes.order(if (e.remote) e.link else e.coord, t.d)) }
    val st = world.myState(e, p, api)
    val host = world.isHost(e)
    val g = world.group(e.groupId)
    val open = world.isOpen(e, now)
    val plain = tks.size == 1 && tks[0].implicit
    val guest = world.amGuest || e.remote
    val threaded by session.events.applications.collectAsState()
    LaunchedEffect(e.d, host) { if (world.hostsApplications(e)) session.events.loadApplications(e) }
    val asking = if (host) p.applications.size + (if (session.hostApplications) threaded[e.d]?.asking?.size ?: 0 else 0) else 0
    val going = if (e.remote) e.going else e.goingKeys.size
    val inside = g != null && (!g.closed || world.me in g.members || world.me in g.admins || world.me in p.holders)
    val busy = rememberBusy()
    // applying is on the event's page on the web (ApplyOnWeb): the button opens it, no sheet here
    val onWeb = { t: Ticket, applies: Boolean -> session.events.onWeb(e, t, applies) }
    val pick = { t: Ticket ->
        if (onWeb(t, t.closed || t.cost.priced || p.placesLeft(t) == 0)) { sheet = EventSheet.None; ticketFor = null; sh.belfry.app.ui.signin.openWebPage(context, world.eventUrl(e)) }
        else { ticketFor = t; sheet = EventSheet.Take }
    }
    // RSVP in one tap where it can be (a member, the plain free ticket); else the ticket's sheet
    val take: suspend () -> Unit = {
        if (plain && !guest && !onWeb(tks[0], false)) session.events.rsvp(e, Rsvp.ACCEPTED)
        else if (tks.size == 1) pick(tks[0])
        else { ticketFor = null; sheet = EventSheet.Take }
    }
    val url = world.eventUrl(e)
    // SPEC 19.93: the call link only for people going: a place, a plain RSVP, a ticket (the web's `holds`, exactly); and for its hosts
    val holds = world.me in p.holders || (plain && e.rsvps[world.me] == Rsvp.ACCEPTED)
    val online = e.links.isNotEmpty() || api?.online == true
    // SPEC 19.92: every version of it, any author, once per session (a co-host's version made elsewhere)
    LaunchedEffect(e.d) { if (!e.remote) session.events.askVersions(listOf(e.d)) }

    // events/evp-* (2026-12-25): the bar alone on top; what the event is on the page only until I answered, then in ⌄;
    // my part in one line; Updates · Attendees · Chat · Photos.
    val viewer = rememberViewer(e)
    val mayCheck = viewer?.mayCheckIn ?: world.mayCheckIn(e)
    // EV-120: my links to give away, from the belfry's last answer in this run. Kept is only that there are some, for the menu offline
    val gifts = if (session.localOnly) remember(sheet) { session.events.demoGifts().orEmpty() } else (remoteEvents[e.link]?.api ?: remoteEvents[e.d]?.api)?.me?.gifts.orEmpty()
    val giftKey = "gifts:" + e.d
    LaunchedEffect(gifts.isNotEmpty()) { if (gifts.isNotEmpty()) session.store.set(giftKey, "1") }
    val buyer = gifts.isNotEmpty() || remember(e.d) { session.store.get(giftKey) == "1" }
    var ticketOpen by remember(e.coord) { mutableStateOf(false) }
    var people by rememberSaveable(e.coord) { mutableStateOf(false) }
    var cardOpen by remember(ticket) { mutableStateOf(true) }
    var menu by rememberSaveable(e.coord) { mutableStateOf(false) }
    var part by rememberSaveable(e.coord) { mutableStateOf(EventPage.Tab.CHAT) }
    // null: by my part in it; else what I last did with "About the event"
    var unfolded by rememberSaveable(e.coord) { mutableStateOf<Boolean?>(null) }
    var cut by remember(e.coord) { mutableStateOf(false) }
    val (hostList, _, maybeList) = world.eventPeopleList(e)
    // a meeting: who made it and the co-hosts they named, never the belfry's admins or the door
    val hostsShown = if (e.meeting) hostList.filter { world.eventRole(e, it) == sh.belfry.core.model.EventRole.HOST || world.eventRole(e, it) == sh.belfry.core.model.EventRole.COHOST }
        else api?.hostedBy?.map { it.first }?.ifEmpty { null } ?: hostList.ifEmpty { e.hosts.toList() }
    val goingShown = if (e.meeting) world.meetingPeople(e).size else going
    val onBack = { nav.back() }
    if (people) return EventPeopleScreen(e, onGuests = { people = false; sheet = EventSheet.Guests }) { people = false }

    val inChat = g != null && inside
    // someone who hasn't answered reads an open event's chat; the tabs come with an answer
    // it is mine: I made it or co-host it. [host] is wider, who may edit it: a community's admin answers like everybody (EV-14)
    val mineToHost = world.eventRole(e, world.me).let { it == sh.belfry.core.model.EventRole.HOST || it == sh.belfry.core.model.EventRole.COHOST }
    val part0 = world.me in g?.members.orEmpty() || mineToHost || holds || st == MyState.MAYBE || st == MyState.CANT
    val peek = inChat && plain && !part0
    val openFacts = unfolded ?: (EventPage.factsOpen(mineToHost, st) || !inChat)
    val showTicket = !e.meeting && viewer?.ticketUrl != null && world.showsMyTicket(e) // hosts never: their own event is no ticket to show (Xavier, 2026-11-24)
    val checks = !e.meeting && mayCheck && world.onEventDays(e, now) && e.status != EventStatus.CANCELLED
    val end = world.endOf(e)
    // the green line while it is on, with the one button; that button is not in the strip under it too
    val lineOn = inChat && !openFacts && EventPage.isOn(e, e.start, end, now)
    val check = { nav.go(Routes.checkIn(e.coord)) }
    val onLine = if (!lineOn) null else if (checks) EventPage.CHECK_IN else if (showTicket) EventPage.SHOW_TICKET else null
    val toPeople = { if (inChat && !peek) { part = EventPage.Tab.PEOPLE; unfolded = false; menu = false } else { menu = false; people = true } }

    /** My answer, my ticket, the door: one line, in reach whatever is open. */
    @Composable
    fun Strip(modifier: Modifier = Modifier) {
        val mine: (@Composable () -> Unit)? = when {
            e.status == EventStatus.CANCELLED -> { { PartLine(BelfryIcons.Close, "Cancelled" + (e.statusReason?.let { " · $it" } ?: ""), "event-cancelled") } }
            world.stillGoing(e) -> {
                {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("event-line")) {
                        Text(EventPage.STILL_GOING, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp, color = c.text)
                        GapW(8)
                        BusyButton("Yes", onClick = { session.events.rsvp(e, Rsvp.ACCEPTED, p.holders[world.me]) }, small = true, busy = busy, modifier = Modifier.testTag("still-yes"))
                        GapW(6)
                        BusyButton("No", onClick = { session.events.rsvp(e, Rsvp.DECLINED, p.holders[world.me]) }, small = true, kind = ButtonKind.Ghost, busy = busy)
                    }
                }
            }
            st == MyState.APPLIED && world.waitingForPayment(e, p) -> { { PartLine(BelfryIcons.Check, "Waiting for the host to confirm your payment", "event-mine") } }
            st == MyState.APPLIED || st == MyState.WAITLIST || st == MyState.DECLINED -> { { RsvpRow(e, p, tks, st, guest, busy, onPick = pick, onTake = take) } }
            mineToHost -> null // "Hosted by you" says it (Xavier, 25 Dec)
            st == MyState.TICKET -> if (onLine == EventPage.SHOW_TICKET) null else {
                {
                    PartLine(BelfryIcons.Check, EventPage.going(now >= end), "event-mine") {
                        if (showTicket) BusyButton(EventPage.SHOW_TICKET, onClick = { ticketOpen = true }, small = true, modifier = Modifier.testTag("event-ticket"))
                    }
                }
            }
            !open -> st.line?.let { l -> { PartLine(BelfryIcons.Check, l, "event-mine") } }
            !plain && st == MyState.NONE -> { { BusyButton(EventPage.GET_TICKETS, onClick = { take() }, modifier = Modifier.fillMaxWidth().testTag("rsvp-take"), busy = busy) } }
            else -> { { RsvpRow(e, p, tks, st, guest, busy, onPick = pick, onTake = take) } }
        }
        val door = checks && onLine != EventPage.CHECK_IN
        if (mine == null && !door) return
        Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("event-strip"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            mine?.invoke()
            if (door) BusyButton(EventPage.CHECK_IN, onClick = { check() }, kind = ButtonKind.Ghost, icon = BelfryIcons.Qr, modifier = Modifier.fillMaxWidth().testTag("event-checkin"))
        }
        Hairline()
    }

    @Composable
    fun Facts(title: Boolean) = EventFacts(e, hostsShown, api, goingShown, if (e.meeting) 0 else maybeList.size, online, world.getsCall(e, holds || viewer?.ticketUrl != null), title, onPeople = if (e.remote) null else toPeople)

    Column(Modifier.fillMaxSize().background(c.bg).testTag("event-screen")) {
        EventBar(e, online, menu, onBack, onMenu = { menu = !menu }, onCut = { cut = it })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                if (inChat && openFacts) EventFoldLine { unfolded = false }
                if (lineOn) EventOnNow(if (e.allDay) null else CardFormat.time(world, end), onLine) { if (onLine == EventPage.CHECK_IN) check() else ticketOpen = true }
                if (ticket != null && mayCheck && cardOpen) Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { TicketLinkCard(e, ticket, onClose = { cardOpen = false }) }
                // an invitation to co-host (events/cohost-banner), also on an event this device only knows from the belfry
                CohostBanner(e, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                if (gifts.any { !it.used } && open) Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    BusyButton(sh.belfry.core.model.GiftText.left(gifts), onClick = { sheet = EventSheet.Gifts }, kind = ButtonKind.Ghost, small = true, icon = androidx.compose.material.icons.Icons.Outlined.ConfirmationNumber, modifier = Modifier.testTag("event-gifts"))
                }
                if (openFacts) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("event-top-scroll")) {
                        Facts(cut)
                        if (!inChat) Muted(
                            when {
                                st == MyState.APPLIED || st == MyState.WAITLIST -> "The event's chat opens once the hosts give you a place."
                                e.status == EventStatus.CANCELLED -> "This event is cancelled."
                                g == null && !e.isNew -> "This event has no chat yet."
                                else -> "The chat, photos and people open once you have a place."
                            },
                            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("event-closed"),
                        )
                        if (g == null && !e.isNew && !e.remote) Box(Modifier.padding(horizontal = 16.dp)) {
                            ActionGroup { BusyRow("Open a chat for it", onClick = { session.send(Actions.openEventChat(e)); nav.openChannel(e.groupId) }, icon = BelfryIcons.Thread) }
                        }
                    }
                    Hairline()
                    Strip(Modifier.navigationBarsPadding())
                } else {
                    Strip()
                    if (!peek) EventTabs(e, goingShown, asking, part) { part = it }
                    when {
                        peek || part == EventPage.Tab.CHAT -> sh.belfry.app.ui.chat.ChannelScreen(
                            e.groupId, Modifier.weight(1f), embedded = true, fieldName = EventPage.shortTitle(e.title), readOnlyHere = peek,
                            emptyContent = { EventEmptyChat(goingShown, mineToHost, part0) { sheet = EventSheet.Invite } },
                        )
                        part == EventPage.Tab.UPDATES -> key("updates") {
                            val chat = remember(e.groupId) { sh.belfry.app.ui.chat.ChatState(e.groupId).also { it.topic = sh.belfry.core.model.Topics.ANNOUNCE } }
                            sh.belfry.app.ui.chat.ChannelScreen(
                                e.groupId, Modifier.weight(1f), embedded = true, chat = chat, composer = sh.belfry.app.ui.chat.rememberComposerState("updates:" + e.groupId),
                                draftOf = sh.belfry.core.model.ComposerDraft.channel(e.groupId) + ":updates", // never the chat's half-written message
                            )
                        }
                        part == EventPage.Tab.PEOPLE -> Column(Modifier.weight(1f).fillMaxWidth()) {
                            if (e.meeting) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding()) { MeetingPeople(e, host) }
                            else EventPeoplePane(e) { sheet = EventSheet.Guests }
                        }
                        else -> Column(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) { sh.belfry.app.ui.info.FilesTab(e.groupId, start = sh.belfry.app.ui.info.FilesChip.IMAGES) }
                    }
                }
            }
            androidx.activity.compose.BackHandler(enabled = menu) { menu = false }
            OnePulled(menu, onClose = { menu = false }) {
                EventMenu(
                    e, inChat && !peek, host, checks, answered = open && !mineToHost && (st == MyState.TICKET || st == MyState.MAYBE || st == MyState.CANT), leaves = open && !mineToHost && st == MyState.TICKET,
                    going = goingShown, asking = asking, tickets = if (plain) 0 else tks.size, gifts = if (buyer) gifts.count { !it.used } else null, facts = { Facts(cut) },
                    onTab = { t -> if (inChat && !peek) { part = t; unfolded = false; menu = false } else if (t == EventPage.Tab.PEOPLE) toPeople() }, open = { menu = false; sheet = it },
                )
            }
        }
    }
    if (ticketOpen) viewer?.ticketUrl?.let { TicketSheet(e, it, viewer.checkedIn) { ticketOpen = false } }

    val close = { sheet = EventSheet.None; ticketFor = null }
    when (sheet) {
        EventSheet.None -> Unit
        EventSheet.Take -> TakeSheet(e, tks, p, ticketFor, onPick = { pick(it) }, onDismiss = close, onBuy = buy)
        EventSheet.Tickets -> TicketsSheet(e, onDismiss = close)
        EventSheet.Gifts -> GiftLinksSheet(e, onMore = { sh.belfry.app.ui.signin.openWebPage(context, url) }, onDismiss = close)
        // "Tickets" of the menu: all of them, to take while I have none; a host edits them from here
        EventSheet.AllTickets -> sh.belfry.app.ui.kit.BelfrySheet(onDismiss = close, title = "Tickets") {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp).testTag("event-tickets")) {
                for (t in tks) TicketRow(t, p, onPick = if (open && st == MyState.NONE && !mineToHost) ({ pick(t) }) else null, onBuy = buy)
                if (host && e.isNew && !e.remote) BusyButton("Edit tickets", onClick = { sheet = EventSheet.Tickets }, modifier = Modifier.fillMaxWidth().testTag("menu-tickets"), kind = ButtonKind.Ghost, icon = BelfryIcons.Edit)
            }
        }
        EventSheet.Answer -> sh.belfry.app.ui.kit.BelfrySheet(onDismiss = close, title = "Your answer") {
            Column(Modifier.padding(bottom = 24.dp)) { RsvpRow(e, p, tks, st, guest, busy, onPick = pick, onTake = take) }
        }
        EventSheet.Leave -> ConfirmSheet(
            title = "Leave ${sh.belfry.app.ui.kit.shownLine(e.title)}?", confirmLabel = "Leave",
            onConfirm = { session.events.rsvp(e, Rsvp.DECLINED, p.holders[world.me]); close() }, onDismiss = close,
            message = "Your place goes to someone else. You can answer again while there is room.",
        )
        EventSheet.Reopen -> ConfirmSheet(
            title = "Reopen this event?", confirmLabel = "Reopen",
            onConfirm = { session.events.setStatus(e, EventStatus.SCHEDULED); close() }, onDismiss = close, message = "It is on again for everyone.",
        )
        EventSheet.Guests -> GuestListSheet(e, onDismiss = close)
        EventSheet.Qr -> QrSheet(url, "Our page", onDismiss = close)
        EventSheet.CoHost -> CoHostSheet(e, onDismiss = close)
        EventSheet.Invite -> EventInviteSheet(e, onDismiss = close)
        EventSheet.Cancel -> CancelSheet(e, onDismiss = close)
        EventSheet.Delete -> ConfirmSheet(
            title = "Delete this event?",
            confirmLabel = "Delete",
            onConfirm = { session.events.delete(e); close(); nav.back() },
            onDismiss = close,
            message = if (e.isNew) "It disappears for everyone; its chat stays. To tell the guests, cancel it instead." else "It disappears from everyone's calendar.",
        )
    }
}

/** My part in one line, with at most one button. */
@Composable
private fun PartLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tag: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Belfry.colors.text, modifier = Modifier.size(20.dp))
        GapW(10)
        Text(text, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 21.sp, color = Belfry.colors.text)
        trailing()
    }
}

/** Nothing said yet: one line and at most one button. */
@Composable
private fun EventEmptyChat(going: Int, host: Boolean, part: Boolean, onInvite: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).testTag("event-empty-chat"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Muted(EventPage.emptyChat(going, host, part))
        if (host && going <= 1) BusyButton("Invite people", onClick = { onInvite() }, kind = ButtonKind.Ghost, icon = BelfryIcons.Users, small = true, modifier = Modifier.testTag("event-empty-invite"))
    }
}

/** Going / Maybe / Can't go (the plain RSVP), or the ticket I hold, or my application. */
@Composable
private fun RsvpRow(e: CalEvent, p: EventPeople, tks: List<Ticket>, st: MyState, guest: Boolean, busy: BusyState, onPick: (Ticket) -> Unit, onTake: suspend () -> Unit) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val held = p.holders[world.me]
    val plain = tks.size == 1 && tks[0].implicit && !guest
    when {
        st == MyState.APPLIED || st == MyState.WAITLIST -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.line ?: "", Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.sp, color = Belfry.colors.text)
            GapW(8)
            BusyButton("Withdraw", onClick = { session.events.withdraw(e) }, small = true, kind = ButtonKind.Ghost, modifier = Modifier.testTag("withdraw"))
        }
        st == MyState.DECLINED -> Muted((st.line ?: "") + ".")
        !plain && held == null && st == MyState.NONE -> BusyButton(
            if (tks.size == 1) (if (tks[0].closed) "Apply" else "RSVP") else "Pick a ticket",
            onClick = { if (tks.size == 1) onPick(tks[0]) else onTake() },
            modifier = Modifier.fillMaxWidth().testTag("rsvp-take"), busy = busy,
        )
        else -> {
            val mine = e.rsvps[world.me] ?: if (held != null) Rsvp.ACCEPTED else null
            RsvpControl(mine, busy) { s -> session.events.rsvp(e, s, held) }
        }
    }
}

@Composable
internal fun TicketRow(t: Ticket, p: EventPeople, onPick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, onBuy: ((Ticket) -> Unit)? = null) {
    val c = Belfry.colors
    val left = p.placesLeft(t)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("ticket-" + t.id), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (t.implicit) "RSVP" else sh.belfry.app.ui.kit.shownLine(t.title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            val price = Prices.line(t.cost, LocalWorld.current.ctx.zone)
            if (t.cost.priced) Text(price, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.testTag("ticket-price"))
            Muted((if (t.cost.priced) (if (t.closed) "By application" else null) else if (t.closed) "By application" else "Free")?.let { it + (if (t.members) " · Members only" else "") + (if (left != null) " · $left left" else "") }
                ?: listOfNotNull(if (t.members) "Members only" else null, if (left != null) "$left left" else null).joinToString(" · "))
            if (t.summary.isNotEmpty()) Muted(t.summary)
        }
        val checkout = t.checkoutUrl
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        if (onPick != null && checkout != null && left != 0) {
            GapW(8)
            // bought on the community's checkout page, in the browser (canvas events/get-tickets v38), after "Your order"
            // (EV-73, events/code-checkout) where the screen has one
            BusyButton(
                "Buy", onClick = { if (onBuy != null) onBuy(t) else try { uri.openUri(checkout) } catch (e: Exception) { } }, small = true,
                icon = Icons.AutoMirrored.Outlined.OpenInNew, modifier = Modifier.testTag("ticket-buy-" + t.id),
            )
        } else if (onPick != null) {
            GapW(8)
            // a priced ticket is asked for, never taken; not on sale now: the button is off
            BusyButton(
                when { left == 0 -> "Waitlist"; t.cost.priced -> "Ask"; t.closed -> "Apply"; else -> "RSVP" },
                onClick = { onPick() }, small = true, enabled = t.cost.onSale, kind = if (t.cost.priced && !t.closed || !t.asks) ButtonKind.Primary else ButtonKind.Ghost,
                modifier = Modifier.testTag("ticket-take-" + t.id),
            )
        }
        trailing?.invoke()
    }
}

/**
 * Going / Maybe / Can't go as one control: the three share a lock, so a tap disables all of them
 * until the answer is saved (no double answers).
 */
@Composable
internal fun RsvpControl(mine: Rsvp?, busy: BusyState, onAnswer: suspend (Rsvp) -> Unit) {
    val c = Belfry.colors
    var tapped by remember { mutableStateOf<Rsvp?>(null) }
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in Rsvp.entries) {
            val on = mine == s
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(if (on) c.accent else c.bg)
                    .border(1.dp, if (on) c.accent else c.line, shape)
                    .alpha(if (busy.busy && tapped != s) 0.5f else 1f)
                    .semantics { selected = on }
                    .clickable(enabled = !busy.busy, role = Role.Button) {
                        // the answer I gave already: nothing to send again
                        if (mine != s) {
                            tapped = s
                            busy.run { onAnswer(s) }
                        }
                    }
                    .testTag("rsvp-" + s.key)
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (busy.busy && tapped == s) {
                    Spinner(color = if (on) c.onAccent else c.muted)
                } else {
                    // my answer: filled, a tick and bold (e-ink: never the fill alone)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (on) { Icon(BelfryIcons.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(16.dp)); GapW(4) }
                        Text(s.label, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) c.onAccent else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A person in the guest list: face, name, badges, a line under. */
@Composable
internal fun PersonRow(pubkey: String, sub: String?, host: Boolean, guest: Boolean, size: Dp = 34.dp, trailing: @Composable () -> Unit = {}) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Profile") { nav.go(Routes.profile(pubkey)) }) { Avatar(world.face(pubkey), size = size) }
        GapW(10)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(world.displayName(pubkey), Modifier.weight(1f, fill = false), fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (host) { GapW(6); Badge("Host") }
                if (guest) { GapW(6); Badge("Guest") }
            }
            if (!sub.isNullOrEmpty()) Muted(sub, maxLines = 3)
        }
        trailing()
    }
}
