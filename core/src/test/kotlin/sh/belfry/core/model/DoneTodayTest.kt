package sh.belfry.core.model

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** CH-104: a done to-do stays in the lists until midnight of the day it was done, in the viewer's time zone. */
class DoneTodayTest {
    private val brussels = ZoneId.of("Europe/Brussels")
    private fun at(zone: ZoneId, d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toEpochSecond()

    @Test
    fun untilTheViewersMidnight() {
        val now = at(brussels, 16, 18)
        assertEquals(at(brussels, 16, 0), DoneToday.midnight(now, brussels), "this morning's midnight")
        assertTrue(DoneToday.keeps(at(brussels, 16, 0, 1), now, brussels), "done just after midnight")
        assertFalse(DoneToday.keeps(at(brussels, 15, 23, 59), now, brussels), "done yesterday evening")
        assertFalse(DoneToday.keeps(null, now, brussels), "no time, not kept")
        // the same moment read in New York: done there at 17:30 on the 15th, before their midnight of the 16th
        val ny = ZoneId.of("America/New_York")
        assertTrue(DoneToday.keeps(at(ny, 16, 9), at(ny, 16, 12), ny), "the viewer's own zone")
        assertFalse(DoneToday.keeps(at(brussels, 15, 23, 30), at(ny, 16, 12), ny), "23:30 in Brussels is 17:30 the day before in New York")
    }

    @Test
    fun aConversationsListKeepsOpenAndDoneToday() {
        val lina = "b".repeat(64)
        val now = at(brussels, 16, 18)
        val todos = listOf(
            ConvTodo("1", "Open", lina, 100, false, null),
            ConvTodo("2", "Done today", lina, 100, true, null, doneAt = at(brussels, 16, 9)),
            ConvTodo("3", "Done yesterday", lina, 100, true, null, doneAt = at(brussels, 15, 20)),
        )
        assertEquals(listOf("1", "2"), ConvTodoText.shown(todos, now, brussels).map { it.id }, "yesterday's done one leaves the list")
        assertEquals(null, ConvTodoText.header(ConvTodoText.shown(todos.drop(2), now, brussels), "a".repeat(64), false) { it }, "no header line when only old done ones are left")
    }
}
