package sh.belfry.core.dm

import kotlin.test.Test
import kotlin.test.assertEquals

class MessagesSearchTest {
    @Test fun theWordsAreOnTheRow() {
        assertEquals("The gate code is 4417", MessagesSearch.around("The gate code\nis 4417", "gate"))
        assertEquals("…we said last week: the gate stays open", MessagesSearch.around("I was thinking a lot about what we said last week: the gate stays open", "gate"))
    }
}
