package sh.belfry.app.ui.places

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import sh.belfry.app.ui.chat.ChatFormat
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
internal val DAY_TITLE = java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.ENGLISH)
internal val WEEKDAY = java.time.format.DateTimeFormatter.ofPattern("EEEE d", java.util.Locale.ENGLISH)
private val SHORT_DAY = java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.ENGLISH)

/** The week of DAY (Monday first) with ‹ ›: the picked day filled, today underlined, a dot under days with events. */
@Composable
internal fun WeekStrip(day: java.time.LocalDate, today: java.time.LocalDate, busy: Set<java.time.LocalDate>, onPick: (java.time.LocalDate) -> Unit) {
    val c = Belfry.colors
    val monday = day.minusDays((day.dayOfWeek.value - 1).toLong())
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("week-strip")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(MONTH_YEAR.format(day), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconAction(BelfryIcons.Back, "Week before", { onPick(day.minusWeeks(1)) })
            IconAction(BelfryIcons.Chevron, "Week after", { onPick(day.plusWeeks(1)) })
        }
        Row(Modifier.fillMaxWidth()) {
            for (i in 0..6) {
                val d = monday.plusDays(i.toLong())
                val on = d == day
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).semantics { selected = on }.clickable(role = Role.Tab) { onPick(d) }.padding(vertical = 6.dp)
                        .testTag("week-day-$i"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(SHORT_DAY.format(d).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.muted)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.size(36.dp).clip(CircleShape).then(if (on) Modifier.background(c.text) else Modifier), contentAlignment = Alignment.Center) {
                        Text(d.dayOfMonth.toString(), fontSize = 17.sp, fontWeight = if (d == today || on) FontWeight.Bold else FontWeight.Medium, color = if (on) c.bg else c.text,
                            textDecoration = if (d == today && !on) androidx.compose.ui.text.style.TextDecoration.Underline else null)
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (d in busy) c.text else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
    }
}

/** An event as the calendar's board shows it: start and end on the left, a bar, the title and where / my state. */
@Composable
internal fun TimeEventRow(world: sh.belfry.core.model.World, e: sh.belfry.core.model.CalEvent, now: Long, withDay: Boolean, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(64.dp)) {
            if (withDay) Text(SHORT_DAY.format(world.dayOf(e.start)), fontSize = 14.sp, color = c.text)
            Text(if (e.allDay) "All day" else ChatFormat.time(world, e.start), fontSize = 14.sp, color = c.text)
            if (!withDay && !e.allDay) e.end?.let { Text(ChatFormat.time(world, it), fontSize = 14.sp, color = c.muted) }
        }
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(if (world.isHost(e)) c.orange else c.text))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(e.location?.ifEmpty { null }, world.eventStatus(e, now)).joinToString(" · "), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sh.belfry.app.ui.panes.RowCommunity()
        }
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(18.dp))
    }
}
