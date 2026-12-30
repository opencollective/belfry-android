package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class GuestWordsTest {
    @Test fun words() {
        assertEquals("Guest · 7 days left", guestWords(7))
        assertEquals("Guest · 1 day left", guestWords(1))
        assertEquals("Guest · last day", guestWords(0))
        assertEquals("Guest", guestWords(null), "the end isn't known")
        assertEquals("Guest", guestWords(-2))
    }
}
