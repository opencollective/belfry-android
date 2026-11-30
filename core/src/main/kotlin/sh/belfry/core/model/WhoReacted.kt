package sh.belfry.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The who-reacted sheet (MSG-23, canvas channels/react-sheet, react-dm-single): holding a reaction
 * chip shows, per emoji, who gave it and when, newest first. The same for channel reactions
 * (NIP-25 kind 7: its pubkey and created_at) and direct-message ones (`DmChip.who`).
 */
object WhoReacted {
    /** One person under an emoji: AT is when they reacted (Unix seconds). */
    data class Person(val pubkey: String, val at: Long)

    /** One emoji's tab: its people, newest first. */
    data class Set(val emoji: String, val people: List<Person>) {
        val count: Int get() = people.size

        /** The tab's (or, alone, the header's) label, as the iPhone: "❤️ · 2". */
        val label: String get() = "$emoji · $count"
    }

    /** WHO (pubkey → when) as a tab: newest first; equal times keep the given order. */
    fun set(emoji: String, who: Map<String, Long>): Set =
        Set(emoji, who.entries.map { Person(it.key, it.value) }.sortedByDescending { it.at })

    /** A channel reaction (anyone without a known time goes last). */
    fun of(r: Reaction): Set = set(r.emoji, r.who.associateWith { r.at[it] ?: 0L })

    /** The tab to open on: the chip held, else the first. */
    fun startIndex(sets: List<Set>, held: String): Int = sets.indexOfFirst { it.emoji == held }.coerceAtLeast(0)

    private val DATE = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val DATE_YEAR = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    /**
     * When, as the iPhone says it: "Just now" (under a minute, or a clock ahead of ours) ·
     * "12 min ago" · "2 h ago" (earlier today) · "Yesterday" · "Nov 27" (with the year when it
     * is another year: "Nov 27, 2025"). Days in ZONE.
     */
    fun ago(at: Long, now: Long, zone: ZoneId): String {
        val s = now - at
        if (s < 60) return "Just now"
        if (s < 3600) return "${s / 60} min ago"
        val day = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        return when {
            day == today -> "${s / 3600} h ago"
            day == today.minusDays(1) -> "Yesterday"
            day.year == today.year -> DATE.format(day)
            else -> DATE_YEAR.format(day)
        }
    }
}
