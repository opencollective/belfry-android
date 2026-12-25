package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.SwipeAct
import sh.belfry.app.ui.kit.SwipeRow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.app.ui.chat.face
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.CalendarList
import sh.belfry.core.model.CohostText
import sh.belfry.core.model.InvitedNew
import sh.belfry.core.model.calendarList
import sh.belfry.core.model.invitedBy
import sh.belfry.core.model.PendingCohost
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.Requests
import sh.belfry.core.model.WhoReacted
import sh.belfry.core.model.World
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

// My pending invitations where people look: Calendar's Invited (Events canvas v24 on Xavier's comment, 2026-12-15:
// events/cohost-cal-many, -list, -list-swipe, -list-undo, -list-open). The list is core's `EventsService.cohostInvites`
// (GET /me/cohost-invites); Ignore is this device's (`CohostIgnored`, one state with the event's banner).

private val ACCEPT_GREEN = Color(0xFF2E9E4F)
private val DECLINE_RED = Color(0xFFE5352B)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/** The invitations shown: pending, not ignored here, not held for Undo, soonest event first. */
@Composable
fun rememberShownCohost(): List<PendingCohost> {
    val session = LocalSession.current
    val list by session.events.cohostInvites.collectAsState()
    val ignored = CohostIgnored.current()
    return remember(list, ignored) { CohostText.shown(list, ignored) }
}

/** "Thu 17 Dec" in the viewer's days; empty when the belfry gave no start. */
internal fun cohostDay(world: World, p: PendingCohost): String =
    if (p.start <= 0) "" else DAY.format(Instant.ofEpochSecond(p.start).atZone(world.ctx.zone))

private fun PendingCohost.face(): Face = Face(bySlug ?: byName.ifBlank { d }, byName.ifBlank { "?" }, byPicture)

/** The number on Invited (and Calendar's dot): co-host and event invitations not shown here yet (events/cohost-cal-many). */
@Composable
fun rememberInvitedNew(): Int {
    val world = LocalWorld.current
    val session = LocalSession.current
    val cohost = rememberShownCohost()
    val seen by session.events.invitedSeen.collectAsState()
    val nowH = session.now() / 3600
    return remember(world, cohost, seen, nowH) {
        if (world.amGuest) 0 else InvitedNew.count(cohost, world.calendarList(CalendarList.INVITED, session.now()), seen)
    }
}

/**
 * Calendar's Invited (Events canvas v24, Xavier 2026-12-15: events/cohost-list, -list-swipe, -list-undo, -list-open): "To co-host"
 * first, then the event invitations, each soonest first; one row per event (date chip, title, who invited, when), no buttons
 * (UI-78): a tap opens the event (a co-host one with its banner). A co-host row swipes: right = Accept, left = Decline, the row
 * leaves at once and Undo stays 8 s before anything is sent; a long press gives both. Shown = no longer new.
 */
@Composable
fun InvitedList(events: List<CalEvent>, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    val cohost = rememberShownCohost()
    val keys = remember(cohost, events) { InvitedNew.keys(cohost, events) }
    LaunchedEffect(keys) { session.events.markInvitedSeen(keys) }
    Column(modifier.fillMaxWidth().testTag("invited-list")) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (cohost.isEmpty() && events.isEmpty()) item(key = "<none>") {
                Text(CohostText.NONE, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("invited-none"))
            }
            if (cohost.isNotEmpty()) {
                item(key = "<cohost>") { SectionHead(CohostText.section(CohostText.TO_COHOST, cohost.size), "invited-cohost-head") }
                items(cohost, key = { "c:" + it.d }) { p -> CohostRow(p) }
            }
            if (events.isNotEmpty()) {
                item(key = "<events>") { SectionHead(CohostText.section(CohostText.INVITED, events.size), "invited-events-head") }
                items(events.sortedBy { it.start }, key = { "e:" + it.coord }) { e -> InvitedEventRow(world, e) { nav.go(Routes.event(if (e.remote) e.link else e.coord)) } }
            }
        }
        CohostUndoBar(Modifier.navigationBarsPadding())
    }
}

/** One account's invitations, not scrolling by itself: a place that mixes communities puts these under one another. */
@Composable
internal fun InvitedPart(events: List<CalEvent>) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    val cohost = rememberShownCohost()
    val keys = remember(cohost, events) { InvitedNew.keys(cohost, events) }
    LaunchedEffect(keys) { session.events.markInvitedSeen(keys) }
    if (cohost.isEmpty() && events.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        sh.belfry.app.ui.panes.RowCommunity(Modifier.padding(start = 16.dp, top = 16.dp))
        if (cohost.isNotEmpty()) {
            SectionHead(CohostText.section(CohostText.TO_COHOST, cohost.size), "invited-cohost-head")
            for (p in cohost) androidx.compose.runtime.key(p.d) { CohostRow(p) }
        }
        if (events.isNotEmpty()) {
            SectionHead(CohostText.section(CohostText.INVITED, events.size), "invited-events-head")
            for (e in events.sortedBy { it.start }) androidx.compose.runtime.key(e.coord) { InvitedEventRow(world, e) { nav.go(Routes.event(if (e.remote) e.link else e.coord)) } }
        }
    }
}

@Composable
private fun SectionHead(text: String, tag: String) {
    val c = Belfry.colors
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp).testTag(tag))
}

/** An event invitation (EV-4): the same row as a co-host one, no swipe (answering is the event's). */
@Composable
private fun InvitedEventRow(world: World, e: CalEvent, onOpen: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val (by, at) = remember(world, e) { world.invitedBy(e) }
    val face = world.face(by)
    val day = if (e.start <= 0) "" else DAY.format(Instant.ofEpochSecond(e.start).atZone(world.ctx.zone))
    val label = CohostText.invitedLabel(e.title, day, face.name)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = label }
                .padding(horizontal = 16.dp, vertical = 10.dp).testTag("invited-row-${e.d}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DateChip(world, e.start)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Avatar(face, size = 20.dp)
                    Spacer(Modifier.width(6.dp))
                    val ago = if (at > 0) " · " + WhoReacted.ago(at, session.now(), world.ctx.zone) else ""
                    Text(face.name + ago, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        }
        Hairline(Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun CohostRow(p: PendingCohost) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val refused by session.events.cohostRefused.collectAsState()
    var error by remember(p.d) { mutableStateOf<String?>(null) }
    val accept = SwipeAct("accept", CohostText.ACCEPT, BelfryIcons.Check, ACCEPT_GREEN, leaves = true, label = CohostText.acceptLabel(p.title)) { session.events.holdCohost(p, true) }
    val decline = SwipeAct("decline", CohostText.DECLINE, BelfryIcons.Close, DECLINE_RED, leaves = true, label = CohostText.declineLabel(p.title)) { session.events.holdCohost(p, false) }
    val day = cohostDay(world, p)
    Column(Modifier.fillMaxWidth()) {
        SwipeRow(
            listOf(accept), listOf(decline), onOpen = { nav.go(Routes.event(p.link)) }, openLabel = CohostText.rowLabel(p, day),
            tag = "cohost-row-${p.d}", onError = { error = it.message ?: CohostText.FAILED },
        ) { _ ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DateChip(world, p.start)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title.ifBlank { "Event" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            Avatar(p.face(), size = 20.dp)
                            Spacer(Modifier.width(6.dp))
                            val ago = if (p.at > 0) " · " + WhoReacted.ago(p.at, session.now(), world.ctx.zone) else ""
                            Text(p.byName.ifBlank { "A host" } + ago, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                (error ?: refused[p.d])?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 6.dp).testTag("cohost-row-error")) }
            }
        }
        Hairline(Modifier.padding(start = 16.dp))
    }
}

/** "Dec / 17": the event's month and day (none when the belfry gave no start). */
@Composable
private fun DateChip(world: World, start: Long) {
    val c = Belfry.colors
    Column(
        Modifier.width(44.dp).clip(RoundedCornerShape(10.dp)).background(c.surface2).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (start > 0) {
            val at = Instant.ofEpochSecond(start).atZone(world.ctx.zone)
            Text(MONTH.format(at), fontSize = 12.sp, color = c.muted, textAlign = TextAlign.Center)
            Text(at.dayOfMonth.toString(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
        } else Text("–", fontSize = 18.sp, color = c.muted)
    }
}

/** "Co-host of Repair café · Undo · 8" (events/cohost-list-undo): the newest answer held for Undo, counting down. */
@Composable
fun CohostUndoBar(modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val held by session.events.cohostHeld.collectAsState()
    val h = held.lastOrNull() ?: return
    var nowMs by remember(h.d, h.until) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(h.d, h.until) { while (true) { delay(250); nowMs = System.currentTimeMillis() } }
    val left = ((h.until - nowMs + 999) / 1000).toInt().coerceIn(1, (Requests.UNDO_MS / 1000).toInt())
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1C1E)).padding(start = 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("cohost-undo-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(h.line, fontSize = 15.sp, color = Color.White, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            RequestText.undoButton(left), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF7FB2FF),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { session.events.undoCohost(h.d) }
                .semantics { contentDescription = RequestText.undoLabel(left) }.padding(horizontal = 12.dp, vertical = 12.dp).testTag("cohost-undo"),
        )
    }
}
