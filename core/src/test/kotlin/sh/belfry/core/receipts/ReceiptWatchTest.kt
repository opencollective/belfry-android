package sh.belfry.core.receipts

import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.withId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** receipts.md §2 (the lead, 2026-11-30): which groups' 38576 the groups relay sends live. */
class ReceiptWatchTest {
    private val me = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val relay = "d".repeat(64)
    private val now = 1_800_000_000L

    private fun ev(pk: String, at: Long, kind: Int, tags: List<List<String>>, content: String = ""): Event = Event("", pk, at, kind, tags, content).withId()

    private fun group(id: String, members: List<String>) = listOf(
        ev(relay, 10, 39000, listOf(listOf("d", id), listOf("name", id))),
        ev(relay, 10, 39002, listOf(listOf("d", id)) + members.map { listOf("p", it) }),
    )

    private val many = (1..101).map { it.toString().padStart(64, '0') }
    private val events = group("garden", listOf(me, bob)) + group("kitchen", listOf(me, bob)) + group("tools", listOf(me, bob)) +
        group("old", listOf(me, bob)) + group("hall", listOf(me) + many) + listOf(
            ev(me, now - 100, 9, listOf(listOf("h", "garden")), "Who has the key?"),
            ev(me, now - 90, 9, listOf(listOf("h", "kitchen")), "Dinner at 7"),
            ev(me, now - 8 * 86400, 9, listOf(listOf("h", "old")), "Last week's news"),
            ev(me, now - 50, 9, listOf(listOf("h", "hall")), "Market on Sunday"),
        )
    private val world = World(events, emptyList(), WorldContext(me = me, domain = "belfry.example"))

    private fun blue(group: String, at: Long) = mapOf("g:$group" to mapOf(bob to Seen.first(Receipt(at, ReadValue.At(at)), at)))

    @Test
    fun onScreenPlusMyRecentMessagesNotBlueYet() {
        // nothing on screen: garden and kitchen (my messages there aren't blue), not tools (none of mine), not old (8 days)
        assertEquals(setOf("garden", "kitchen"), ReceiptWatch.groups(world, emptySet(), emptyMap(), false, now))
        // tools on screen joins
        assertEquals(setOf("garden", "kitchen", "tools"), ReceiptWatch.groups(world, setOf("tools"), emptyMap(), false, now))
        // garden read by bob: blue, it leaves (unless on screen)
        assertEquals(setOf("kitchen"), ReceiptWatch.groups(world, emptySet(), blue("garden", now - 100), false, now))
        assertEquals(setOf("garden", "kitchen"), ReceiptWatch.groups(world, setOf("garden"), blue("garden", now - 100), false, now))
        // delivered but not read is not blue
        val delivered = mapOf("g:garden" to mapOf(bob to Seen.first(Receipt(now, ReadValue.At(0)), now)))
        assertTrue("garden" in ReceiptWatch.groups(world, emptySet(), delivered, false, now))
    }

    @Test
    fun aThreadReplyOfMineNotBlueYetKeepsItsChannelToo() {
        // tools: no message of mine, but a reply of mine under bob's message (receipts.md §2, 68f798d)
        val root = ev(bob, now - 300, 9, listOf(listOf("h", "tools")), "Who borrowed the saw?")
        val reply = ev(me, now - 200, 1111, listOf(listOf("h", "tools"), listOf("E", root.id), listOf("K", "9"), listOf("e", root.id), listOf("k", "9")), "Me, back tomorrow")
        val w = World(events + root + reply, emptyList(), WorldContext(me = me, domain = "belfry.example"))
        assertTrue("tools" in ReceiptWatch.groups(w, emptySet(), emptyMap(), false, now))
        // more than 7 days ago: not watched
        assertFalse("tools" in ReceiptWatch.groups(w, emptySet(), emptyMap(), false, now + 8 * 86400))
        // bob's own reply never counts
        val bobs = ev(bob, now - 100, 1111, listOf(listOf("h", "tools"), listOf("E", root.id), listOf("K", "9"), listOf("e", root.id), listOf("k", "9")), "Fine")
        val w2 = World(events + root + bobs, emptyList(), WorldContext(me = me, domain = "belfry.example"))
        assertFalse("tools" in ReceiptWatch.groups(w2, emptySet(), emptyMap(), false, now))
    }

    @Test
    fun theSevenDayLimit() {
        assertFalse("old" in ReceiptWatch.groups(world, emptySet(), emptyMap(), false, now))
        // the same message seen a little earlier: 7 days at most
        assertTrue("old" in ReceiptWatch.groups(world, emptySet(), emptyMap(), false, now - 86400 - 1))
    }

    @Test
    fun groupsOverAHundredAreNeverWatched() {
        assertFalse("hall" in ReceiptWatch.groups(world, emptySet(), emptyMap(), false, now))
        assertFalse("hall" in ReceiptWatch.groups(world, setOf("hall"), emptyMap(), false, now), "not even on screen")
    }

    @Test
    fun movingToAChannelAlreadyInTheSetSendsNothing() {
        val sent = ArrayList<List<String>?>()
        val w = ReceiptWatcher { sent.add(it) }
        assertFalse(w.update(emptySet()), "empty: no subscription at all")
        assertTrue(sent.isEmpty())
        val onGarden = ReceiptWatch.groups(world, setOf("garden"), emptyMap(), false, now)
        assertTrue(w.update(onGarden))
        // the screen moves to kitchen, which is in the set already: the same set, nothing re-sent
        val onKitchen = ReceiptWatch.groups(world, setOf("kitchen"), emptyMap(), false, now)
        assertEquals(onGarden, onKitchen)
        assertFalse(w.update(onKitchen))
        assertEquals<List<List<String>?>>(listOf(listOf("garden", "kitchen")), sent.toList())
        // tools on screen: the set changes, sent again
        assertTrue(w.update(ReceiptWatch.groups(world, setOf("tools"), emptyMap(), false, now)))
        assertEquals<List<String>?>(listOf("garden", "kitchen", "tools"), sent.last())
        // everything blue and nothing on screen: closed
        assertTrue(w.update(emptySet()))
        assertNull(sent.last())
        assertEquals(emptySet<String>(), w.now())
    }
}
