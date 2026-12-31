package sh.belfry.core.model

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class CalendarDaysTest {
    private val today = LocalDate.of(2026, 12, 30)

    @Test fun words() {
        assertEquals("Today · Wed 30 Dec", CalendarDays.title(today, today))
        assertEquals("Thu 31 Dec", CalendarDays.title(today.plusDays(1), today))
        assertEquals("Wed 1 Dec 2027", CalendarDays.title(LocalDate.of(2027, 12, 1), today), "far away: with its year")
    }

    @Test fun days() {
        assertEquals(listOf(today, today.plusDays(1)), CalendarDays.span(today, today.plusDays(1)))
        assertEquals(60, CalendarDays.span(today, today.plusDays(400)).size)
        assertEquals(today, CalendarDays.under(today.minusDays(3), today), "still running: under the first day on show")
        assertEquals(today.plusDays(2), CalendarDays.under(today.plusDays(2), today))
    }
}
