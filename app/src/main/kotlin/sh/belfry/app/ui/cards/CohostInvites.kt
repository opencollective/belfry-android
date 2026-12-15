package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import sh.belfry.app.ui.kit.AvatarStack
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.SwipeAct
import sh.belfry.app.ui.kit.SwipeRow
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.CohostText
import sh.belfry.core.model.PendingCohost
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.Requests
import sh.belfry.core.model.WhoReacted
import sh.belfry.core.model.World
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

// My pending invitations to co-host where people look (Events canvas v20: events/cohost-cal-two, -cal-many, -list,
// -list-swipe, -list-undo, -list-open; the lead's go 2026-12-15). The list is core's `EventsService.cohostInvites`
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

/**
 * The top of Calendar (events/cohost-cal-two, -cal-many): one or two pending invitations are a line each (the inviter's
 * picture, "Lina invited you to co-host", the event and its day; a tap opens the event with its banner); three or more are
 * one line "8 invitations to co-host" with the inviters' pictures and the count, opening Invitations to co-host. Nothing at
 * zero. The same row as Members' "N pending requests".
 */
@Composable
fun CohostLines() {
    val list = rememberShownCohost()
    if (list.isEmpty()) return
    val c = Belfry.colors
    val nav = LocalNav.current
    val world = LocalWorld.current
    Column(Modifier.fillMaxWidth().testTag("cohost-lines")) {
        if (list.size <= CohostText.LINES_MAX) {
            for (p in list) {
                val day = cohostDay(world, p)
                val label = CohostText.rowLabel(p, day)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.go(Routes.event(p.link)) }
                        .semantics(mergeDescendants = true) { contentDescription = label }
                        .padding(horizontal = 16.dp, vertical = 10.dp).testTag("cohost-line-${p.d}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p.face(), size = 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(CohostText.line(p.byName), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(p.title, day).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                Hairline()
            }
        } else {
            val n = list.size
            val label = CohostText.manyLabel(n)
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.go(Routes.COHOST_INVITES) }
                    .semantics(mergeDescendants = true) { contentDescription = label }
                    .padding(horizontal = 16.dp, vertical = 14.dp).testTag("cohost-many"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarStack(list.distinctBy { it.byName }.map { it.face() }, size = 24.dp, max = 3)
                Spacer(Modifier.width(10.dp))
                Text(CohostText.many(n), fontSize = 16.sp, color = c.text, modifier = Modifier.weight(1f))
                CountBadge(n)
                Spacer(Modifier.width(6.dp))
                Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            }
            Hairline()
        }
    }
}

/**
 * Invitations to co-host (events/cohost-list; route [Routes.COHOST_INVITES]): soonest first, one row per event (date chip,
 * title, who invited and when). No buttons (UI-78): a tap opens the event with its banner; swipe right = Accept (green), left
 * = Decline (red), the row leaves at once and Undo stays 8 s before anything is sent; a long press gives both.
 */
@Composable
fun CohostInvitesScreen() {
    val c = Belfry.colors
    val session = LocalSession.current
    val nav = LocalNav.current
    val world = LocalWorld.current
    val list = rememberShownCohost()
    LaunchedEffect(Unit) {
        try { session.events.refreshCohostInvites() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
    }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("cohost-list")) {
        TopBar(CohostText.LIST_TITLE, subtitle = world.ctx.communityName.ifEmpty { session.community.name }, navigation = { BackButton { nav.back() } })
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (list.isEmpty()) item(key = "<none>") {
                Text(CohostText.NONE, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("cohost-none"))
            }
            items(list, key = { it.d }) { p -> CohostRow(p) }
        }
        CohostUndoBar(Modifier.navigationBarsPadding())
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
                    DateChip(world, p)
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
private fun DateChip(world: World, p: PendingCohost) {
    val c = Belfry.colors
    Column(
        Modifier.width(44.dp).clip(RoundedCornerShape(10.dp)).background(c.surface2).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (p.start > 0) {
            val at = Instant.ofEpochSecond(p.start).atZone(world.ctx.zone)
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
