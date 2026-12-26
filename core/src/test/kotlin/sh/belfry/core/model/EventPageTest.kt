package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventPageTest {
    @Test fun whatItIsStandsOnThePageUntilIAnswered() {
        assertTrue(EventPage.factsOpen(false, MyState.NONE))
        assertTrue(EventPage.factsOpen(false, MyState.MAYBE), "a maybe still reads it")
        assertTrue(EventPage.factsOpen(false, MyState.APPLIED))
        for (s in listOf(MyState.TICKET, MyState.CANT)) assertFalse(EventPage.factsOpen(false, s))
        assertFalse(EventPage.factsOpen(true, MyState.NONE), "a host knows it")
    }

    @Test fun words() {
        assertEquals("Repair café", EventPage.shortTitle("Repair café · Mill festival 2027"))
        assertEquals("Attendees\n(24)", EventPage.label(EventPage.Tab.PEOPLE, false, 24))
        assertEquals("People", EventPage.label(EventPage.Tab.PEOPLE, true, 0))
        assertEquals("Hosted by Ana and Ben · 24 going", EventPage.hostedBy("Ana and Ben", 24, 0))
        assertEquals("On now, until 17:00", EventPage.onNow("17:00"))
        assertEquals("On now", EventPage.onNow(null))
        assertEquals("1 person is going. Nobody has written yet.", EventPage.emptyChat(1, false, true))
    }
}
