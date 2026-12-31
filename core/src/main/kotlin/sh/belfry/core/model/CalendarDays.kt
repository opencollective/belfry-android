package sh.belfry.core.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The row of days over the calendar (EV-121, Xavier 30 Dec 2026; the web's `lib/days.ts`): the first day on show says from when the list begins; it has no end. */
object CalendarDays {
    const val BACK = 90
    const val AHEAD = 365
    const val NO_EVENT = "No event."
    const val ADD = "Add an event"
    private val SHORT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val FAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

    /** "Today · Wed 30 Dec", "Thu 31 Dec"; more than 300 days away with its year. */
    fun title(day: LocalDate, today: LocalDate): String =
        (if (day == today) "Today · " else "") + (if (kotlin.math.abs(ChronoUnit.DAYS.between(today, day)) > 300) FAR else SHORT).format(day)

    /** The days START to LAST covers, for the dots (at most 60). */
    fun span(start: LocalDate, last: LocalDate): List<LocalDate> = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.take(60).toList().ifEmpty { listOf(start) }

    /** The day something stands under in a list that begins at FROM: its own, or FROM when it began before and still runs. */
    fun under(start: LocalDate, from: LocalDate): LocalDate = if (start.isBefore(from)) from else start
}
