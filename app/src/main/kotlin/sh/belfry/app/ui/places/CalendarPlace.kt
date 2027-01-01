package sh.belfry.app.ui.places

import sh.belfry.core.model.lastDay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import sh.belfry.app.ui.chat.ChatFormat
import kotlinx.coroutines.launch
import sh.belfry.core.model.CalendarDays
import sh.belfry.core.model.eventStatus
import sh.belfry.core.model.isHost
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.theme.Belfry

private val MONTH_YEAR = java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH)
private val SHORT_DAY = java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.ENGLISH)
private val SHORT_DATE = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)

/**
 * The days, moved sideways with a finger (EV-121): seven on show, [CalendarDays.BACK] back and a year ahead, stopping at a day. The
 * first on show is where the list begins; a tap picks a day (filled; today then outlined). A dot: something is on; a ring: an
 * invitation without an answer. [state]'s item 0 is today less BACK. A swipe from the screen's edge stays the system's back.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun DaysRow(state: androidx.compose.foundation.lazy.LazyListState, today: java.time.LocalDate, picked: java.time.LocalDate?, dots: Set<java.time.LocalDate>, rings: Set<java.time.LocalDate>, onToday: () -> Unit, onPick: (java.time.LocalDate) -> Unit) {
    val c = Belfry.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val start = today.minusDays(CalendarDays.BACK.toLong())
    val first by androidx.compose.runtime.remember(state) { androidx.compose.runtime.derivedStateOf { state.firstVisibleItemIndex } }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("days-row")) {
        val w = (maxWidth - 24.dp) / 7
        val wide = maxWidth > 500.dp
        Column {
            Row(Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(MONTH_YEAR.format(start.plusDays(first.toLong())), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f).padding(start = 6.dp).testTag("days-month"))
                if (first != CalendarDays.BACK || picked != null) Text(
                    "Today", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onToday).padding(horizontal = 12.dp, vertical = 10.dp).testTag("days-today"),
                )
                // a tablet, a keyboard: a week at a time
                if (wide) {
                    IconAction(BelfryIcons.Back, "Week before", { scope.launch { state.scrollToItem((first - 7).coerceAtLeast(0)) } })
                    IconAction(BelfryIcons.Chevron, "Week after", { scope.launch { state.scrollToItem(first + 7) } })
                }
            }
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("days"), state = state,
                flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state),
            ) {
                items(CalendarDays.BACK + CalendarDays.AHEAD + 1, key = { it }) { i ->
                    val d = start.plusDays(i.toLong())
                    val on = d == picked || (picked == null && d == today)
                    Column(
                        Modifier.width(w).clip(RoundedCornerShape(12.dp))
                            .semantics(mergeDescendants = true) {
                                selected = d == picked
                                contentDescription = CalendarDays.title(d, today) + (if (d in rings) ", an invitation without an answer" else if (d in dots) ", something is on" else "")
                            }.clickable(role = Role.Tab) { onPick(d) }.padding(vertical = 6.dp).testTag("day-$d"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(SHORT_DAY.format(d).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.muted)
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).then(if (on) Modifier.background(c.text) else if (d == today) Modifier.border(1.5.dp, c.text, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) { Text(d.dayOfMonth.toString(), fontSize = 17.sp, fontWeight = if (d == today || on) FontWeight.Bold else FontWeight.Medium, color = if (on) c.bg else c.text) }
                        Spacer(Modifier.height(3.dp))
                        Box(Modifier.size(7.dp).then(if (d in rings) Modifier.border(1.5.dp, c.text, CircleShape) else if (d in dots) Modifier.padding(1.dp).clip(CircleShape).background(c.text) else Modifier))
                    }
                }
            }
        }
    }
}

/** An event in the calendar and on Today: its title; when, where and my state; its community. */
@Composable
internal fun TimeEventRow(world: sh.belfry.core.model.World, e: sh.belfry.core.model.CalEvent, now: Long, onClick: () -> Unit) {
    val c = Belfry.colors
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 16.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // over several days: its last one is said, or the second hour would read as the same evening
        val over = world.lastDay(e).takeIf { it != world.dayOf(e.start) }?.let { SHORT_DATE.format(it) }
        val hours = if (e.allDay) listOfNotNull("All day", over?.let { "until $it" }).joinToString(" ")
            else ChatFormat.time(world, e.start) + (e.end?.let { " – " + (over?.let { d -> "$d " } ?: "") + ChatFormat.time(world, it) } ?: "")
        Text(listOfNotNull(hours, e.location?.ifEmpty { null }, world.eventStatus(e, now)).joinToString(" · "), fontSize = 14.sp, lineHeight = 18.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        sh.belfry.app.ui.panes.RowCommunity()
    }
}
