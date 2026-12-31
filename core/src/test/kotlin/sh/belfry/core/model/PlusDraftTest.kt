package sh.belfry.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Days, hours and lengths of the plus, what it keeps, and the hosts' file. */
class PlusDraftTest {
    private val day = LocalDate.of(2027, 1, 7)

    @Test fun lengthsAndEnds() {
        val w = PlusWhen(day, LocalTime.of(19, 0), 120)
        assertEquals(LocalDateTime.of(2027, 1, 7, 21, 0), w.end)
        assertNull(w.until(LocalDateTime.of(2027, 1, 7, 19, 0)), "not after its start")
        assertEquals(45, w.until(LocalDateTime.of(2027, 1, 7, 19, 45))!!.mins)
        // over midnight it is still one event of some hours; from a day on it has a last day
        assertEquals(null to 360, w.until(LocalDateTime.of(2027, 1, 8, 1, 0))!!.let { it.last to it.mins })
        val long = w.until(LocalDateTime.of(2027, 1, 9, 12, 0))!!
        assertEquals(LocalDateTime.of(2027, 1, 9, 12, 0), long.end)
        assertEquals(day.plusDays(2), PlusWhen(day, null, 60).until(day.plusDays(2).atStartOfDay())!!.last)
        val f = PlusWhen(day, null, 60).form("Fair", ZoneOffset.UTC)
        assertTrue(f.allDay && f.startDate == "2027-01-07" && f.end == null)
        for (x in listOf(w, long, PlusWhen(day, null, 60, day.plusDays(1)))) assertEquals(x, PlusWhen.of(x.toString()))
    }

    @Test fun words() {
        assertEquals(listOf("today", "tomorrow", "Sat 9 Jan", "Fri 7 Jan 2028"), listOf(day, day.plusDays(1), day.plusDays(2), day.plusYears(1)).map { PlusText.day(it, day) })
        assertEquals(listOf("45 min", "1 h", "1 h 30"), listOf(45, 60, 90).map(PlusText::length))
        assertEquals("https://example.org/fair", PlusText.address(" example.org/fair "))
        assertEquals("", PlusText.address("hello"))
        assertEquals(LocalTime.of(15, 0), PlusText.hourOn(day, LocalTime.of(9, 0), day.atTime(14, 20)))
    }

    @Test fun keptAndRead() {
        val d = PlusDraft(PlusKind.MEETING, "Plan it", who = "people", doers = listOf("a 1", "b 2"), due = day, whenMeeting = PlusWhen(day, LocalTime.of(10, 0), 30), guests = listOf("a 1"), sees = Visibility.LINK, onlineEvent = true, byHand = true)
        assertEquals(d, PlusDraft.of(d.fields()))
        assertEquals(PlusDraft(), PlusDraft.of(PlusDraft().fields()))
        assertFalse(PlusDraft(to = "a 1").typed)
    }

    /** Sent again as it was: a repeat. With one word changed: a new one, never swallowed as the first. */
    @Test fun aRepeatAndAChange() {
        val d = PlusDraft(PlusKind.TODO, "Sweep", who = "any", spot = "a general")
        assertFalse(d.again())
        val t = d.trying(100)
        assertTrue(t.again() && PlusDraft.of(t.fields()).again())
        assertEquals(t, t.trying(200))
        val changed = t.copy(text = "Sweep twice")
        assertFalse(changed.again())
        assertEquals(200, changed.trying(200).tried)
        assertTrue(changed.trying(200).eventId != t.eventId)
    }

    /** A photo added after the first try is a change: it is never dropped as a repeat. */
    @Test fun aFileIsPartOfIt() {
        val t = PlusDraft(PlusKind.MESSAGE, "Look", to = "a 1").trying(100)
        assertTrue(t.again())
        assertFalse(t.again(listOf("photo.jpg:12")))
        val with = t.trying(200, listOf("photo.jpg:12"))
        assertEquals(200, with.tried)
        assertTrue(with.again(listOf("photo.jpg:12")) && !with.again(listOf("photo.jpg:13")) && !with.again())
    }

    /** Two of three are added: the third alone is still the same try. */
    @Test fun whatIsLeftIsStillThisTry() {
        val t = PlusDraft(PlusKind.TODO, "Sweep", who = "people", doers = listOf("a 1", "a 2", "b 3")).trying(100)
        val rest = t.without(setOf("a 1", "a 2"))
        assertEquals(listOf("b 3"), rest.doers)
        assertTrue(rest.again())
        assertEquals(100, rest.trying(300).tried)
    }

    @Test fun theHostsFile() {
        val a = Attendee("k1", "Ana, \"the\" host", "day", "Day pass", "accepted", 1_800_000_000, "host", "ana@example.org")
        val b = Attendee("k2", "=1+1", "day", "Day pass", "tentative", null, "member", "")
        val t = AttendeesCsv.text(listOf(a, b), ZoneOffset.UTC) { "?" }.split("\r\n")
        assertEquals("﻿Name,E-mail,Ticket,Answer,Checked in", t[0])
        assertEquals("\"Ana, \"\"the\"\" host\",ana@example.org,Day pass,Going,2027-01-15 08:00", t[1])
        assertEquals("'=1+1,,Day pass,Maybe,", t[2])
        assertEquals("﻿Name,Ticket,Answer,Checked in", AttendeesCsv.text(listOf(a.copy(email = null)), ZoneOffset.UTC) { "?" }.split("\r\n")[0], "an older belfry gives no addresses")
        assertEquals("fete-du-village-attendees.csv", AttendeesCsv.name("Fête du village · Thu 28 Jan"))
    }
}
