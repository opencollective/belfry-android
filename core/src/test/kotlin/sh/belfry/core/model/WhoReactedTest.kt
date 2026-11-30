package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.withId
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** MSG-23, canvas channels/react-sheet + react-dm-single: who reacted, newest first, and when in words. */
class WhoReactedTest {
    private val utc = ZoneOffset.UTC
    /** Monday 30 November 2026, 10:30 UTC. */
    private val now = Instant.parse("2026-11-30T10:30:00Z").epochSecond

    @Test fun timeWords() {
        assertEquals("Just now", WhoReacted.ago(now, now, utc))
        assertEquals("Just now", WhoReacted.ago(now - 59, now, utc))
        assertEquals("Just now", WhoReacted.ago(now + 30, now, utc)) // a clock ahead of ours
        assertEquals("1 min ago", WhoReacted.ago(now - 60, now, utc))
        assertEquals("12 min ago", WhoReacted.ago(now - 12 * 60, now, utc))
        assertEquals("59 min ago", WhoReacted.ago(now - 3599, now, utc))
        assertEquals("1 h ago", WhoReacted.ago(now - 3600, now, utc))
        assertEquals("2 h ago", WhoReacted.ago(now - 2 * 3600 - 59 * 60, now, utc))
        assertEquals("10 h ago", WhoReacted.ago(Instant.parse("2026-11-30T00:00:00Z").epochSecond, now, utc))
        assertEquals("Yesterday", WhoReacted.ago(Instant.parse("2026-11-29T23:59:00Z").epochSecond, now, utc))
        assertEquals("Yesterday", WhoReacted.ago(Instant.parse("2026-11-29T00:00:00Z").epochSecond, now, utc))
        assertEquals("Nov 27", WhoReacted.ago(Instant.parse("2026-11-27T18:00:00Z").epochSecond, now, utc))
        assertEquals("Jan 3", WhoReacted.ago(Instant.parse("2026-01-03T08:00:00Z").epochSecond, now, utc))
        assertEquals("Dec 24, 2025", WhoReacted.ago(Instant.parse("2025-12-24T08:00:00Z").epochSecond, now, utc))
    }

    @Test fun daysInTheGivenZone() {
        // 23:30 UTC on the 29th is already the 30th in Auckland (+13)
        val at = Instant.parse("2026-11-29T23:30:00Z").epochSecond
        assertEquals("Yesterday", WhoReacted.ago(at, now, utc))
        assertEquals("11 h ago", WhoReacted.ago(at, now, ZoneId.of("Pacific/Auckland")))
    }

    @Test fun newestFirstAndLabels() {
        val s = WhoReacted.set("❤️", linkedMapOf("lina" to 100L, "me" to 300L, "ben" to 200L))
        assertEquals(listOf("me", "ben", "lina"), s.people.map { it.pubkey })
        assertEquals("❤️ · 3", s.label)
        assertEquals(3, s.count)
        // a channel reaction without a known time goes last
        val r = WhoReacted.of(Reaction("👍", linkedSetOf("a", "b", "c"), null, mapOf("a" to 5L, "c" to 9L)))
        assertEquals(listOf("c", "a", "b"), r.people.map { it.pubkey })
        assertEquals(0L, r.people.last().at)
    }

    @Test fun opensOnTheChipHeld() {
        val sets = listOf(WhoReacted.set("👍", mapOf("a" to 1L)), WhoReacted.set("🎉", mapOf("b" to 1L)))
        assertEquals(1, WhoReacted.startIndex(sets, "🎉"))
        assertEquals(0, WhoReacted.startIndex(sets, "😂")) // gone meanwhile: the first
    }

    /** World.reactions keeps each person's time: the kind 7's created_at (the latest when they reacted twice). */
    @Test fun worldKnowsWhen() {
        val me = "a".repeat(64); val ana = "b".repeat(64); val ben = "c".repeat(64)
        fun ev(pk: String, at: Long, kind: Int, tags: List<List<String>>, content: String = ""): Event = Event("", pk, at, kind, tags, content).withId()
        val msg = ev(ana, 1000, 9, listOf(listOf("h", "garden")), "Seeds on Saturday")
        fun react(pk: String, at: Long, emoji: String) = ev(pk, at, 7, listOf(listOf("h", "garden"), listOf("e", msg.id), listOf("p", ana)), emoji)
        val w = World(
            listOf(msg, react(ben, 1100, "👍"), react(me, 1200, "👍"), react(ana, 1300, "🎉"), react(ben, 1400, "👍")),
            emptyList(), WorldContext(me = me, domain = "example.org", communityName = "Example", zone = utc),
        )
        val thumbs = w.reactionsOf("garden", msg.id).first { it.emoji == "👍" }
        assertEquals(mapOf(ben to 1400L, me to 1200L), thumbs.at)
        assertEquals(listOf(ben, me), WhoReacted.of(thumbs).people.map { it.pubkey })
    }
}
