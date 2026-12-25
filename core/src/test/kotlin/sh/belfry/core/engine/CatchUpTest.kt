package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** MSG-115 (the lead, 2026-12-25): nothing is missed by a break. A relay that cuts, breaks off, or hears something live first. */
class CatchUpTest {
    private var kept: String? = null
    private fun stream() = CatchUp(3600, { kept }, { kept = it })
    private var n = 0
    private fun ev(at: Long) = Event((++n).toString(16).padStart(64, '0'), "a".repeat(64), at, 9, emptyList(), "")

    /** Newest first, at most CUT of them; ANSWERS pages before it breaks off. */
    private inner class Server(val events: MutableList<Event>, val cut: Int = 300) {
        var answers = Int.MAX_VALUE
        val asked = ArrayList<Pair<Long, Long?>>()
        val got = LinkedHashSet<String>()
        suspend fun read(x: CatchUp, now: Long = 1_000_000) = x.run({ now }, { since, until ->
            asked += since to until
            if (answers-- <= 0) null
            else events.filter { it.createdAt >= since && (until == null || it.createdAt <= until) }.sortedWith(compareByDescending<Event> { it.createdAt }.thenBy { it.id }).take(cut) to true
        }, { p -> p.forEach { got += it.id } })
        fun all() = events.map { it.id }.toSet()
    }

    @Test fun fromTheBeginningOncePastTheRelaysLimitAndASharedSecond() = runBlocking<Unit> {
        // 40 events, a relay that gives 7 at most, five of them in one second
        val s = Server((1..35).map { ev(100_000L + it * 100) }.toMutableList().also { l -> repeat(5) { l += ev(101_500) } }, cut = 7)
        val x = stream()
        assertNull(x.since())
        assertTrue(s.read(x))
        assertEquals(s.all(), s.got.toSet())
        assertEquals(103_500L - 3600, x.since())
        // the next one starts there, also after a restart
        val y = stream()
        s.asked.clear()
        assertTrue(s.read(y))
        assertEquals(103_500L - 3600, s.asked.first().first)
    }

    @Test fun aReadThatBreaksOffGoesOnWhereItStopped() = runBlocking<Unit> {
        val s = Server((1..100).map { ev(100_000L + it * 5000) }.toMutableList(), cut = 10)
        val x = stream()
        s.answers = 4
        assertFalse(s.read(x))
        assertEquals(100L * 5000 + 100_000 - 3600, x.since(), "the live subscription starts at the newest that was read, not at the end of the hole")
        assertFalse(x.whole)
        // meanwhile something new; the app starts again
        s.events += ev(700_000)
        s.answers = Int.MAX_VALUE
        val again = stream()
        s.asked.clear()
        assertTrue(s.read(again))
        assertEquals(s.all(), s.got.toSet(), "the hole is filled")
        assertTrue(again.whole)
        assertTrue(s.asked.none { (it.second ?: 0) in 430_000L..590_000L }, "it went on, it didn't start over: ${s.asked}")
    }

    @Test fun somethingLiveBeforeTheOlderOnesMovesNothing() = runBlocking<Unit> {
        val s = Server((1..5).map { ev(100_000L + it) }.toMutableList())
        val x = stream()
        assertTrue(s.read(x))
        // away for a while: three come, then a live one arrives before the catch-up has asked
        s.events += listOf(ev(200_000), ev(210_000), ev(300_000))
        val live = ev(900_000)
        s.events += live
        s.answers = 0
        assertFalse(s.read(x), "the relay is slow: nothing known")
        assertEquals(100_005L - 3600, x.since(), "so the mark stays")
        s.answers = Int.MAX_VALUE
        assertTrue(s.read(x))
        assertEquals(s.all(), s.got.toSet())
    }

    @Test fun anAnswerThatIsNotWholeMovesNothing() = runBlocking<Unit> {
        val x = stream()
        val part = listOf(ev(500_000))
        val got = ArrayList<Event>()
        assertFalse(x.run({ 1_000_000 }, { _, _ -> part to false }, { got += it }))
        assertEquals(part, got.toList(), "what came is kept")
        assertNull(x.since(), "but it proves nothing")
    }

    @Test fun manyBreaksStayBoundedAndLoseNothing() = runBlocking<Unit> {
        val s = Server((1..50).map { ev(100_000L + it * 5000) }.toMutableList(), cut = 5)
        for (i in 1..30) {
            s.answers = 1 + i % 2
            s.read(stream())
            s.events += ev(400_000L + i * 9000)
        }
        s.answers = Int.MAX_VALUE
        assertTrue(s.read(stream()))
        assertEquals(s.all(), s.got.toSet())
        assertTrue(kept!!.length < 500)
    }

    /** The groups relay cuts every answer at 1000 events and still says it is the end (Open Source Village holds 4662). */
    @Test fun aRelayThatCutsAtAThousand() = runBlocking<Unit> {
        val s = Server((1..4662).map { ev(100_000L + it / 3) }.toMutableList(), cut = 1000)
        assertTrue(s.read(stream()))
        assertEquals(4662, s.got.size)
        assertEquals(0, s.asked.count { it.first != 0L })
    }

    @Test fun aGuestWhoBecomesAMemberReadsEverythingOnceMore() = runBlocking<Unit> {
        val s = Server((1..5).map { ev(100_000L + it) }.toMutableList())
        val x = stream()
        assertTrue(s.read(x))
        s.events += ev(50_000) // hidden from a guest until now, older than the mark
        x.reset()
        assertNull(x.since())
        assertTrue(s.read(x))
        assertEquals(s.all(), s.got.toSet())
        // reset while a read is under way: that read moves nothing any more
        assertFalse(x.run({ 1_000_000 }, { _, _ -> x.reset(); listOf(ev(900_000)) to true }, {}))
        assertNull(x.since())
        // nor how far it got: what is kept is "nothing read yet", and the next one starts at the very top
        assertNull(stream().since())
        s.asked.clear()
        assertTrue(s.read(stream()))
        assertEquals(0L to null, s.asked.first())
    }

    @Test fun aPageThatCantBeWrittenMovesNothing() = runBlocking<Unit> {
        val s = Server((1..30).map { ev(100_000L + it * 5000) }.toMutableList(), cut = 10)
        s.answers = 2
        assertFalse(s.read(stream()))
        val before = kept
        kotlin.test.assertFailsWith<IllegalStateException> {
            stream().run({ 1_000_000 }, { _, _ -> listOf(ev(400_000)) to true }, { error("the storage is full") })
        }
        assertEquals(CatchUp(3600, { before }, {}).since(), stream().since(), "the mark stays")
        s.answers = Int.MAX_VALUE
        assertTrue(s.read(stream()))
        assertEquals(s.all(), s.got.toSet(), "and nothing is skipped")
    }

    @Test fun aDateFromTheFutureDoesntPushTheMark() = runBlocking<Unit> {
        val s = Server(mutableListOf(ev(500), ev(9_000_000)))
        val x = stream()
        assertTrue(s.read(x, now = 600))
        assertEquals(0L, x.since())
        x.answered(4000)
        assertEquals(400L, x.since(), "the live subscription, answered whole, brings it up to date")
    }
}
