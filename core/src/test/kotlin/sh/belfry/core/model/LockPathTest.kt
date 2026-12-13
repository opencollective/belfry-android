package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The lock sheets' path sketch (APPROVED 14 Dec, still; note n-lockpath): words and who can read it, per kind. */
class LockPathTest {
    @Test fun belfryName() {
        assertEquals("Riverside Commons Belfry", LockPath.belfryName("Riverside Commons"))
        assertEquals("Open Belfry", LockPath.belfryName("Open Belfry"), "never … Belfry Belfry")
        assertEquals("The belfry", LockPath.belfryName("The belfry"))
        assertEquals("Your belfry", LockPath.belfryName("  "))
    }

    @Test fun outside() {
        val s = LockPath.of(LockPath.Kind.OUTSIDE, "Riverside Commons")
        assertEquals("Through your belfry", s.title)
        assertEquals(listOf("Their Nostr app", "Public Nostr relays", "Riverside Commons Belfry", "Your devices"), s.stops.map { it.title })
        assertEquals(listOf(null, LockPath.Pill.CANT_READ, LockPath.Pill.READS_PASSING, null), s.stops.map { it.pill })
        assertEquals("Holds your Nostr key.", s.stops[2].key)
        assertEquals("Keep it, encrypted", s.stops[1].sub)
        assertEquals(listOf(false, false, true, false), s.stops.map { it.hot })
        assertEquals(s.stops.size - 1, s.edges.size)
        assertEquals("Like e-mail, it's not end-to-end encrypted.", s.line)
        assertEquals("Messages between members are.", s.line2)
    }

    @Test fun endToEndBelfryCantRead() {
        val s = LockPath.of(LockPath.Kind.E2E, "Riverside Commons")
        assertEquals("End-to-end encrypted", s.title)
        assertEquals(LockPath.Pill.CANT_READ, s.stops[1].pill)
        assertTrue(s.stops.none { it.hot })
        assertEquals(listOf("Encrypted on their device", "Still encrypted"), s.edges)
    }

    @Test fun teamMailSaysItKeepsIt() {
        val s = LockPath.of(LockPath.Kind.MAIL_TEAM, "Riverside Commons", "contact")
        assertEquals("Keeps it in #contact, like any channel message.", s.stops[1].sub)
        assertEquals(LockPath.Pill.CAN_READ, s.stops[0].pill)
        assertEquals(LockPath.Pill.CAN_READ, s.stops[1].pill)
        assertTrue(s.stops[1].hot)
        assertEquals("Your team's devices", s.stops[2].title)
        assertEquals("Comments for the team never leave the belfry.", s.line2)
        // "keeps no copy" is not true for a channel (the lead, 13 Dec)
        assertFalse(s.stops.any { it.sub?.contains("no copy") == true })
    }

    @Test fun ownMail() {
        val s = LockPath.of(LockPath.Kind.MAIL_OWN, "Riverside Commons")
        assertEquals("Encrypts it for your devices at once, keeps no copy.", s.stops[1].sub)
        assertEquals(LockPath.Pill.READS_PASSING, s.stops[1].pill)
        assertNull(s.stops[1].key)
        assertEquals(listOf("Usually encrypted", "Encrypted"), s.edges)
    }
}
