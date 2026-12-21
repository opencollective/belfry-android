package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CH-120: five rows of a menu section, the new and the open one first, then Show more. */
class MenuFoldTest {
    private val ids = listOf("a", "b", "c", "d", "e", "f", "g")

    @Test fun fiveThenShowMore() {
        assertEquals(listOf("a", "b", "c", "d", "e"), MenuFold.shown(ids, false) { false })
        assertEquals(listOf("a", "b", "c", "d", "g"), MenuFold.shown(ids, false) { it == "g" }, "a new one is among the five, in its place")
        assertEquals(ids, MenuFold.shown(ids, true) { false }, "opened: all")
        assertEquals(listOf("a", "b"), MenuFold.shown(listOf("a", "b"), false) { false })
        assertEquals("Show more", MenuFold.more(7, false))
        assertEquals("Show fewer", MenuFold.more(7, true))
        assertNull(MenuFold.more(5, false))
    }
}
