package sh.belfry.core.model

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the round plus makes (Xavier, 31 Dec 2026; the web's docs/panes.md "the round plus", src/multi/Plus.tsx, lib/plus.ts). */
enum class PlusKind(val key: String, val title: String, val asks: String) {
    MESSAGE("message", "Message", "Write a message"), TODO("todo", "To-do", "What needs doing?"), EXPENSE("expense", "Expense", "What was it for?"),
    EVENT("event", "Event", "What is on?"), MEETING("meeting", "Meeting", "What is it about?"),
}

/** Day, hour and length, on the phone's own clock. [time] null: all day; [last]: over several days, its last one. */
data class PlusWhen(val day: LocalDate, val time: LocalTime?, val mins: Int, val last: LocalDate? = null) {
    val several get() = last != null && last.isAfter(day)
    val start: LocalDateTime get() = LocalDateTime.of(day, time ?: LocalTime.MIDNIGHT)
    /** An event over several days ends at the hour its length says, on its last day. */
    val end: LocalDateTime get() = start.plusMinutes(mins.toLong()).let { e -> if (several) LocalDateTime.of(last, e.toLocalTime()) else e }

    /** Ends at AT instead; null when that is not after its start. */
    fun until(at: LocalDateTime): PlusWhen? {
        if (time == null) return if (at.toLocalDate().isBefore(day)) null else copy(last = at.toLocalDate().takeIf { it.isAfter(day) })
        if (!at.isAfter(start)) return null
        val n = Duration.between(start, at).toMinutes().toInt()
        if (n < DAY) return copy(mins = n, last = null)
        val rest = Duration.between(start, LocalDateTime.of(day, at.toLocalTime())).toMinutes().toInt()
        return copy(mins = Math.floorMod(rest, DAY), last = at.toLocalDate())
    }

    fun form(title: String, zone: ZoneId): EventForm = EventForm(
        title = title, allDay = time == null, start = start.atZone(zone).toEpochSecond(), end = if (time == null) null else end.atZone(zone).toEpochSecond(),
        startDate = day.toString(), endDate = (last ?: day).toString().takeIf { time == null }, tz = zone.id,
    )

    override fun toString() = listOf(day, time ?: "", mins, last ?: "").joinToString("|")

    companion object {
        private const val DAY = 1440
        fun of(s: String?): PlusWhen? = try { s?.split('|')?.let { (d, t, n, l) -> PlusWhen(LocalDate.parse(d), t.ifEmpty { null }?.let(LocalTime::parse), n.toInt(), l.ifEmpty { null }?.let(LocalDate::parse)) } } catch (e: Exception) { null }
        /** …from what a web page said (Unix seconds), on ZONE's clock. */
        fun of(start: Long, end: Long?, allDay: Boolean, zone: ZoneId): PlusWhen {
            val a = java.time.Instant.ofEpochSecond(start).atZone(zone).toLocalDateTime()
            val b = end?.let { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDateTime() }
            val w = PlusWhen(a.toLocalDate(), if (allDay) null else a.toLocalTime().withSecond(0).withNano(0), 60)
            return b?.let { w.until(it) } ?: w
        }
    }
}

object PlusText {
    private val SHORT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val FAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    val LENGTHS = listOf(15, 30, 45, 60, 90, 120, 180, 240, 300, 360, 480, 600, 720)
    val HOURS = listOf(9, 10, 14, 18, 19, 20).map { LocalTime.of(it, 0) }

    /** "today", "tomorrow", "Sat 2 Jan"; more than 300 days away with its year. */
    fun day(d: LocalDate, today: LocalDate): String = when {
        d == today -> "today"
        d == today.plusDays(1) -> "tomorrow"
        kotlin.math.abs(ChronoUnit.DAYS.between(today, d)) > 300 -> FAR.format(d)
        else -> SHORT.format(d)
    }
    fun length(n: Int): String = if (n < 60) "$n min" else "${n / 60} h" + if (n % 60 != 0) " " + (n % 60).toString().padStart(2, '0') else ""
    fun time(t: LocalTime): String = t.toString().take(5)
    /** T on DAY, or, when that is over by now, the next full hour. */
    fun hourOn(day: LocalDate, t: LocalTime, now: LocalDateTime): LocalTime =
        if (day != now.toLocalDate() || t.isAfter(now.toLocalTime())) t else LocalTime.of(minOf(23, now.hour + 1), 0)
    /** An address as typed: https:// put in front; "" when it can't be one. */
    fun address(s: String): String {
        val t = s.trim()
        val u = if (t.startsWith("https://", true)) t else "https://" + t.removePrefix("http://")
        return if (t.isNotEmpty() && EventDetails.askable(u)) u else ""
    }
    const val NO_CLEAR_DAY = "That day is over."
    const val BEFORE = "That is before it starts."
}

/** What is typed in the plus, kept on this device by the account it goes to until it is sent. People as "account key". */
data class PlusDraft(
    val kind: PlusKind = PlusKind.MESSAGE,
    val text: String = "",
    val to: String? = null,
    /** A to-do: "me", "any", or "people" ([doers], one each). */
    val who: String = "me", val doers: List<String> = emptyList(),
    /** …for anybody: "account channel". */
    val spot: String? = null, val due: LocalDate? = null, val purse: String? = null,
    /** An event starts with its web address, until it is made by hand. */
    val byHand: Boolean = false, val url: String = "", val desc: String = "", val sees: Visibility = Visibility.MEMBERS,
    val whenEvent: PlusWhen? = null, val whenMeeting: PlusWhen? = null,
    /** With anybody of a community ([com], an account; null: proposed), or with [guests]. */
    val anyEvent: Boolean = true, val anyMeeting: Boolean = false, val com: String? = null, val guests: List<String> = emptyList(),
    val onlineEvent: Boolean = false, val onlineMeeting: Boolean = true, val place: String = "", val link: String = "",
    /** Send was tapped: when (Unix seconds), what it was then ([print]), and the id its event has. Still kept after that: the app may have been closed in between. */
    val tried: Long? = null, val triedAs: String? = null, val eventId: String? = null,
) {
    /** Something typed is waiting to be sent. */
    val typed get() = listOf(text, url, desc).any { it.isNotBlank() }
    val meeting get() = kind == PlusKind.MEETING
    val any get() = if (meeting) anyMeeting else anyEvent
    val online get() = if (meeting) onlineMeeting else onlineEvent

    /** What it says now, without the try. FILES: what is attached ("name:size" each); they are in memory only, so after a restart it counts as changed. */
    fun print(files: List<String> = emptyList()): String = (copy(tried = null, triedAs = null, eventId = null).fields().toString() + files).hashCode().toString()
    /** Sent as it is now, before: it may be made already. With something else in it it is a new one. */
    fun again(files: List<String> = emptyList()): Boolean = tried != null && triedAs == print(files)
    /** As it goes out at NOW: a repeat keeps its first try's marks. */
    fun trying(now: Long, files: List<String> = emptyList()): PlusDraft = if (again(files)) this else copy(tried = now, triedAs = print(files), eventId = EventLinks.newD(now))
    /** Some of its people have theirs: what is left is still this try, so one that was made and not given yet is finished, not made twice. */
    fun without(gone: Set<String>, files: List<String> = emptyList()): PlusDraft = copy(doers = doers.filter { it !in gone }).let { it.copy(triedAs = it.print(files)) }

    fun fields(): Map<String, String> = buildMap {
        tried?.let { put("tried", it.toString()) }; triedAs?.let { put("triedAs", it) }; eventId?.let { put("eventId", it) }
        put("kind", kind.key); put("text", text); to?.let { put("to", it) }; put("who", who); put("doers", doers.joinToString(","))
        spot?.let { put("spot", it) }; due?.let { put("due", it.toString()) }; purse?.let { put("purse", it) }
        put("byHand", if (byHand) "1" else "0"); put("url", url); put("desc", desc); put("sees", sees.key)
        whenEvent?.let { put("whenEvent", it.toString()) }; whenMeeting?.let { put("whenMeeting", it.toString()) }
        put("anyEvent", if (anyEvent) "1" else "0"); put("anyMeeting", if (anyMeeting) "1" else "0"); com?.let { put("com", it) }; put("guests", guests.joinToString(","))
        put("onlineEvent", if (onlineEvent) "1" else "0"); put("onlineMeeting", if (onlineMeeting) "1" else "0"); put("place", place); put("link", link)
    }

    companion object {
        const val KEY = "plus"
        fun of(m: Map<String, String>): PlusDraft {
            fun list(k: String) = m[k].orEmpty().split(',').filter { it.contains(' ') }
            return PlusDraft(
                kind = PlusKind.entries.firstOrNull { it.key == m["kind"] } ?: PlusKind.MESSAGE, text = m["text"].orEmpty(), to = m["to"],
                who = m["who"]?.takeIf { it in setOf("me", "any", "people") } ?: "me", doers = list("doers"), spot = m["spot"],
                due = try { m["due"]?.let(LocalDate::parse) } catch (e: Exception) { null }, purse = m["purse"],
                byHand = m["byHand"] == "1", url = m["url"].orEmpty(), desc = m["desc"].orEmpty(), sees = Visibility.of(m["sees"]),
                whenEvent = PlusWhen.of(m["whenEvent"]), whenMeeting = PlusWhen.of(m["whenMeeting"]),
                anyEvent = m["anyEvent"] != "0", anyMeeting = m["anyMeeting"] == "1", com = m["com"], guests = list("guests"),
                onlineEvent = m["onlineEvent"] == "1", onlineMeeting = m["onlineMeeting"] != "0", place = m["place"].orEmpty(), link = m["link"].orEmpty(),
                tried = m["tried"]?.toLongOrNull(), triedAs = m["triedAs"], eventId = m["eventId"],
            )
        }
    }
}

/** A to-do TITLE of mine in GROUPID made since SINCE: on WHO, or (null) on nobody. For a draft sent again. */
fun World.madeTask(groupId: String, title: String, since: Long, who: String?): Task? =
    tasks(groupId).firstOrNull { it.author == me && it.title == title && it.at >= since && it.assignee == who }
