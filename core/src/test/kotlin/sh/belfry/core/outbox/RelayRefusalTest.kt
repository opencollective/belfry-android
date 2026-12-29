package sh.belfry.core.outbox

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The web's words (chat 7e11652 refusalWords; the lead, 2026-12-10): fixed by the OK message's prefix, never its text. */
class RelayRefusalTest {
    @Test fun eachPrefixHasItsFixedWords() {
        assertEquals("Already there", RelayRefusal.words("duplicate: already have this event"))
        assertEquals("The belfry did not allow this", RelayRefusal.words("restricted: you are not a member"))
        assertEquals("The belfry did not allow this", RelayRefusal.words("auth-required: sign in first"))
        assertEquals("The belfry could not accept this", RelayRefusal.words("invalid: bad tag"))
        assertEquals("Too many at once, try again later", RelayRefusal.words("rate-limited: slow down"))
        assertEquals("Not allowed", RelayRefusal.words("blocked: gone"))
        assertEquals("Refused by the belfry", RelayRefusal.words("pow: difficulty 20"))
        assertEquals("Refused by the belfry", RelayRefusal.words("error: something broke"))
        assertEquals("Refused by the belfry", RelayRefusal.words("no prefix at all"))
        assertEquals("Refused by the belfry", RelayRefusal.words(null))
    }

    @Test fun aGroupThatExistsSaysSo() {
        assertEquals("A group with this name already exists", RelayRefusal.words("duplicate: group already exists", 9007))
        assertEquals("A private group stays private", RelayRefusal.words("restricted: a private group stays private", 9002))
        assertEquals("A group with this name already exists", RelayRefusal.words("invalid: group already exists", 9007))
        assertEquals("Already there", RelayRefusal.words("duplicate: group already exists", 9))
    }

    @Test fun theRelaysTextNeverShowsOnTheStep() {
        val sub = SendDetailsText.refusal("restricted: you said something private here", "something private")
        assertEquals("The belfry did not allow this", sub)
        assertFalse(sub.contains("private"))
        assertEquals("too many at once, try again later", SendWhy.short("rate-limited: slow down"))
        assertTrue(RelayRefusal.fromRelay("blocked: x"))
        assertFalse(RelayRefusal.fromRelay("timeout: no answer"))
    }
}
