package sh.belfry.core.engine

import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two copies the relay made in one second: which one counts. Each with either id the lower one. */
class RelayCopiesTest {
    private val relay = "d".repeat(64)
    private var kept: String? = null
    private fun copies() = RelayCopies({ kept }, { kept = it })
    private fun ev(id: String, kind: Int, vararg says: String, at: Long = 100, by: String = relay) = Event(id.repeat(64), by, at, kind, listOf(listOf("d", "a")) + says.map { listOf(it) }, "")
    private fun RelayCopies.counts(kind: Int) = winners()["$kind:$relay:a"]?.take(1)
    private fun RelayCopies.open() = undecided(relay).isNotEmpty()
    private fun eitherWay(test: (String, String) -> Unit) { for ((a, b) in listOf("1" to "2", "2" to "1")) { kept = null; test(a, b) } }

    @Test fun aQuestionAskedSinceDecides() = eitherWay { a, b ->
        val c = copies(); val x = ev(a, 39002); val y = ev(b, 39002)
        c.came(listOf(x), RelayCopies.LIVE)
        assertFalse(c.open()); assertNull(c.counts(39002), "only one")
        val early = c.asking()
        assertTrue(c.came(listOf(y), RelayCopies.LIVE))
        assertTrue(c.open() && c.membersOpen("a", relay))
        assertEquals(b, c.counts(39002), "the last that came live is shown")
        assertFalse(c.came(listOf(x), early), "asked before the second was here")
        assertTrue(c.open())
        assertTrue(c.came(listOf(x), c.asking()), "one that is here, given again")
        assertFalse(c.open() || c.membersOpen("a", relay))
        assertEquals(a, c.counts(39002))
        assertFalse(c.came(listOf(y), early), "a late answer")
        assertEquals(a, c.counts(39002))
    }

    @Test fun liveBeforeAnAnswerAndTheLaterQuestion() = eitherWay { a, b ->
        val c = copies()
        val one = c.asking(); val two = c.asking()
        c.came(listOf(ev(a, 39001)), RelayCopies.LIVE)
        c.came(listOf(ev(b, 39001)), one)
        assertEquals(a, c.counts(39001))
        assertTrue(c.open())
        val d = copies()
        val first = d.asking(); val second = d.asking()
        d.came(listOf(ev(b, 39001)), second)
        d.came(listOf(ev(a, 39001)), first)
        assertEquals(b, d.counts(39001))
        assertTrue(d.open())
        assertEquals(two, second)
    }

    @Test fun privateAlwaysCounts() = eitherWay { a, b ->
        val c = copies(); val closed = ev(a, 39000, "private"); val open = ev(b, 39000, "public")
        c.came(listOf(closed), RelayCopies.LIVE); c.came(listOf(open), RelayCopies.LIVE)
        assertEquals(a, c.counts(39000))
        c.came(listOf(open), c.asking())
        assertFalse(c.open())
        assertEquals(a, c.counts(39000), "also when the relay gives the other")
    }

    @Test fun twoOpenOnes() = eitherWay { a, b ->
        val c = copies(); val x = ev(a, 39000, "public"); val y = ev(b, 39000, "public")
        val early = c.asking()
        c.came(listOf(x), RelayCopies.LIVE); c.came(listOf(y), early)
        assertEquals(a, c.counts(39000))
        c.came(listOf(y), c.asking())
        assertEquals(b, c.counts(39000))
    }

    @Test fun afterAStart() = eitherWay { a, b ->
        val c = copies(); val x = ev(a, 39002); val y = ev(b, 39002)
        c.came(listOf(x, y), RelayCopies.LIVE)
        assertTrue(copies().also { it.load(listOf(x, y)) }.open(), "not decided before: asked now")
        c.came(listOf(x), c.asking())
        val again = copies().also { it.load(listOf(x, y)) }
        assertFalse(again.open())
        assertEquals(a, again.counts(39002))
        // a third of that second: decided anew
        again.came(listOf(ev("3", 39002)), RelayCopies.LIVE)
        assertTrue(again.open())
        assertTrue(copies().also { it.load(listOf(x, y, ev("3", 39002))) }.open())
    }

    @Test fun aLaterOneEndsIt() = eitherWay { a, b ->
        val c = copies()
        c.came(listOf(ev(a, 39002), ev(b, 39002)), RelayCopies.LIVE)
        assertTrue(c.came(listOf(ev("3", 39002, at = 101)), RelayCopies.LIVE))
        assertFalse(c.open())
        assertEquals(emptyMap(), c.winners())
        assertFalse(c.came(listOf(ev(a, 39002)), c.asking()), "an older one said again")
    }

    @Test fun anotherKeysIsNoCopyOfIt() {
        val c = copies()
        c.came(listOf(ev("1", 39000, "private"), ev("2", 39000, "public", by = "e".repeat(64))), RelayCopies.LIVE)
        assertFalse(c.open())
        assertEquals(emptyMap(), c.winners())
    }
}
