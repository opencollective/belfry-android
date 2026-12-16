package sh.belfry.core.model

import java.time.Instant
import java.time.ZoneId

/**
 * CH-104 (Xavier, 2026-12-16): a to-do marked done stays in the to-do lists (a conversation's pulled list, a channel's
 * To-dos, To-dos for you) until midnight of the day it was done, in the viewer's time zone, under "Done today"; after
 * that only its activity line and its own screen keep it.
 */
object DoneToday {
    const val TITLE = "Done today"

    /** The viewer's last midnight, Unix seconds. */
    fun midnight(now: Long, zone: ZoneId): Long = Instant.ofEpochSecond(now).atZone(zone).toLocalDate().atStartOfDay(zone).toEpochSecond()

    /** Done since the viewer's last midnight (a done to-do without a time is not kept). */
    fun keeps(doneAt: Long?, now: Long, zone: ZoneId): Boolean = doneAt != null && doneAt >= midnight(now, zone)
}
