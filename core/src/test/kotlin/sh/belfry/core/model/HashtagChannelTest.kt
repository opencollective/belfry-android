package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A #hashtag leads to the channel it names (the web's channelOfHashtag). */
class HashtagChannelTest {
    private val relay = "d".repeat(64)
    private val me = "a".repeat(64)
    private var n = 0
    private fun group(id: String, name: String, at: Long, vararg says: String, mine: Boolean = false): List<Event> = listOf(
        Event((++n).toString(16).padStart(64, '0'), relay, at, 9007, listOf(listOf("h", id), listOf("name", name)) + says.map { listOf(it) }, ""),
        Event((++n).toString(16).padStart(64, '0'), relay, at, 39000, listOf(listOf("d", id), listOf("name", name)) + says.map { listOf(it) }, ""),
        Event((++n).toString(16).padStart(64, '0'), relay, at, 39002, listOf(listOf("d", id)) + if (mine) listOf(listOf("p", me)) else emptyList(), ""),
    )
    private fun world(vararg l: List<Event>) = World(l.toList().flatten(), emptyList(), WorldContext(me = me, zone = ZoneOffset.UTC, groupsRelayKey = relay))

    @Test fun byItsIdThenItsName() {
        val w = world(group("garden", "The beds", 5), group("beds", "Garden", 1), group("c-1", "Tool library", 2))
        assertEquals("garden", w.channelOfHashtag("#Garden")?.id, "the id first")
        assertEquals("c-1", w.channelOfHashtag("tool-library")?.id, "a name as one writes it in a tag")
        assertNull(w.channelOfHashtag("nowhere"))
    }

    @Test fun ofSeveral() {
        assertEquals("c-2", world(group("c-1", "Kitchen", 1), group("c-2", "Kitchen", 9, mine = true)).channelOfHashtag("kitchen")?.id, "one I'm in")
        assertEquals("c-1", world(group("pod-1", "Kitchen", 1), group("c-1", "Kitchen", 9)).channelOfHashtag("kitchen")?.id, "a channel before a group")
        assertEquals("c-1", world(group("c-2", "Kitchen", 9), group("c-1", "Kitchen", 1)).channelOfHashtag("kitchen")?.id, "the oldest")
    }

    @Test fun neverWhatICantOpen() {
        assertNull(world(group("pod-9", "Finance", 1, "private", "closed")).channelOfHashtag("finance"))
        assertNull(world(group("ev-dinner-01", "Dinner", 1)).channelOfHashtag("dinner"), "an event's chat")
    }
}
