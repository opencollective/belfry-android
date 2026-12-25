package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** PRIV-55 (the lead, 2026-12-25): only `private` limits who reads; `closed` says who joins and writes. */
class WhoReadsTest {
    private val me = "a".repeat(64)
    private val other = "b".repeat(64)
    private fun meta(id: String, vararg marks: String) = Event(id.padEnd(64, '0').take(64).replace(Regex("[^0-9a-f]"), "1"), "c".repeat(64), 100, 39000,
        listOf(listOf("d", id), listOf("name", id)) + marks.map { listOf(it) }, "")
    private fun members(id: String, vararg who: String) = Event(id.reversed().padEnd(64, '0').take(64).replace(Regex("[^0-9a-f]"), "2"), "c".repeat(64), 100, 39002,
        listOf(listOf("d", id)) + who.map { listOf("p", it) }, "")
    private fun world(guest: Boolean = false) = World(
        listOf(meta("pod-open-0001", "public", "open"), meta("pod-shut-0002", "public", "closed"), meta("pod-priv-0003", "private", "closed"), meta("tools", "public", "closed"), meta("ev-party-01", "public", "closed"),
            members("pod-open-0001", other), members("pod-shut-0002", other), members("pod-priv-0003", other, me), members("tools", other), members("ev-party-01", other)),
        emptyList(), WorldContext(me = me, communityName = "Riverside", kinds = if (guest) mapOf(me to "guest") else mapOf(me to "member")),
    )

    @Test fun oneSentence() {
        val w = world()
        fun s(id: String) = w.whoReads(w.group(id)!!)
        assertEquals("Every member of Riverside can read it.", s("pod-open-0001"))
        assertEquals("Every member of Riverside can read it.", s("pod-shut-0002"), "closed is not private")
        assertEquals("Every member of Riverside can read it.", s("tools"))
        assertEquals("The people in this group can read it.", s("pod-priv-0003"))
        assertEquals("Every member of Riverside can read it.", GroupJoin.CLOSED.reads("Riverside"))
        assertEquals("Only the people in it can read it.", GroupJoin.PRIVATE.reads("Riverside"))
    }

    @Test fun aLinkIntoAClosedGroupOpensForAMember() {
        val w = world()
        assertTrue(w.canOpenRef(w.group("pod-shut-0002")!!))
        assertTrue(w.canOpenRef(w.group("tools")!!))
        assertIs<RefSeen.GroupSeen>(w.refSeen(RefTarget.Group("pod-shut-0002")))
        assertTrue(w.readOnlyClosed(w.group("pod-shut-0002")!!), "read only: Ask to join where the field would be")
        assertFalse(w.canOpenRef(w.group("ev-party-01")!!), "an event's chat stays shut")
        val g = world(guest = true)
        assertFalse(g.canOpenRef(g.group("pod-shut-0002")!!), "anything closed, for a guest")
    }

    @Test fun anInboxOfAChannel() {
        val s = LockPath.of(LockPath.Kind.MAIL_CHANNEL, "Riverside", "contact")
        assertEquals("Every member's devices", s.stops.last().title)
        assertEquals("Comments never leave the belfry; every member can read them.", s.line2)
        assertEquals(s.stops.size - 1, s.edges.size)
    }
}
