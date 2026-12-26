package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** How many people a header says (Xavier, 2026-12-26): the relay's list without agents; who only posted isn't in. */
class HeadCountTest {
    private val me = "a".repeat(64); private val maya = "b".repeat(64); private val bot = "c".repeat(64); private val left = "d".repeat(64); private val relay = "e".repeat(64)
    private var n = 0
    private fun ev(who: String, kind: Int, at: Long, vararg tags: List<String>) = Event((++n).toString(16).padStart(64, '0'), who, at, kind, tags.toList(), "x")

    @Test
    fun peopleOnly() {
        val w = World(
            listOf(
                ev(relay, 39000, 1, listOf("d", "pod-garden"), listOf("name", "Garden")),
                ev(relay, 39002, 10, listOf("d", "pod-garden"), listOf("p", me), listOf("p", maya), listOf("p", bot)),
                ev(left, 9, 20, listOf("h", "pod-garden")), ev(maya, 9, 21, listOf("h", "pod-garden")),
            ), emptyList(),
            WorldContext(me = me, domain = "example.net", communityName = "Example", zone = ZoneOffset.UTC, agents = mapOf(bot to maya)),
        )
        val g = w.group("pod-garden")!!
        assertEquals(2, w.peopleIn(g))
        val more = World(w.all + ev(relay, 9000, 30, listOf("h", "pod-garden"), listOf("p", "f".repeat(64))), emptyList(), w.ctx)
        assertEquals(3, more.peopleIn(more.group("pod-garden")!!), "let in since the list came")
        assertEquals(2, w.channelCounts("pod-garden", 100).members)
        assertEquals("2 people · 1 agent", HeadCount.both(2, 1))
        assertEquals("1 person", HeadCount.words(1))
    }
}
