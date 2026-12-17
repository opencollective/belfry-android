package sh.belfry.core.model

import kotlinx.serialization.json.JsonObject
import sh.belfry.core.nostr.parseJsonOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The belfry's homepage (UI-88; open-belfry/server docs/branding.md §3.1). */
class BelfryHomeTest {
    private val ana = "a".repeat(64)
    private val lina = "b".repeat(64)
    private fun parse(s: String) = BelfryHome.parse(parseJsonOrNull(s) as? JsonObject)

    @Test
    fun theDocsAnswerReadsFieldByField() {
        val h = parse(
            """{"audience": "steward", "name": "Riverside Commons", "description": "Neighbours sharing tools, food and time along the river.",
               "logo": "https://blossom.demo.belfry.sh/l.png", "cover": "http://insecure/c.jpg", "domain": "demo.belfry.sh", "since": "2025-03",
               "links": {"chat": "https://chat.demo.belfry.sh/", "console": "https://belfry.demo.belfry.sh/"},
               "stats": {"members": 128, "members_new_month": 4, "open_channels": 9, "events_month": 3, "active_month": 46, "groups": 12, "channels": 9},
               "updates": [
                 {"channel": "announcements", "channel_name": "announcements", "at": 1765900000, "text": "The kitchen opens on Sundays from January.",
                  "author": {"name": "Ana Silva", "pubkey": "$ana"}, "id": "${"c".repeat(64)}"},
                 {"channel": "garden", "at": 1765800000, "text": "  "},
                 {"channel": "garden", "at": 1765800000, "text": "Seed swap on Saturday.", "author": {"name": ""}}
               ],
               "most_active": [{"pubkey": "$ana", "name": "Ana Silva", "messages": 40}, {"pubkey": "nope", "name": "X"}, {"pubkey": "$lina", "name": "Lina Moreau"}],
               "me": {"most_active": false}}""",
        )!!
        assertTrue(h.steward)
        assertEquals("Riverside Commons", h.name)
        assertEquals("https://blossom.demo.belfry.sh/l.png", h.logo)
        assertNull(h.cover, "https only")
        assertEquals(128, h.stats.members)
        assertEquals(46, h.stats.activeMonth)
        assertEquals(12, h.stats.groups)
        assertEquals(2, h.updates.size, "an empty update is left out, never the page")
        assertEquals(BelfryHome.SOMEBODY, h.updates[1].author)
        assertEquals("garden", h.updates[1].channelName)
        assertEquals(listOf(ana, lina), h.mostActive.map { it.pubkey }, "a bad key drops its face only")
        assertEquals(false, h.meMostActive)
        assertEquals("https://belfry.demo.belfry.sh/", h.console)
    }

    @Test
    fun aMembersAnswerHasNoConsoleAndAStrangerIsNoPage() {
        val m = parse("""{"audience": "member", "name": "R", "links": {"console": "https://belfry.x/"}}""")!!
        assertFalse(m.steward)
        assertNull(m.console)
        assertNull(m.stats.groups)
        assertNull(parse("""{"audience": "admin", "name": "R"}"""))
        assertNull(parse("""{"audience": "member"}"""))
        assertNull(parse("""[]"""))
    }

    @Test
    fun theBoardsWords() {
        assertEquals("demo.belfry.sh · 128 members", HomeText.address("demo.belfry.sh", 128))
        assertEquals("1 member", HomeText.count(1, "member"))
        assertEquals("Ana, Lina, Ben and 2 more", HomeText.faces(listOf("Ana Silva", "Lina Moreau", "Ben Okafor", "Emma", "Chloé")))
        assertEquals("Ana and Lina", HomeText.faces(listOf("Ana Silva", "Lina Moreau")))
        assertEquals("Ana", HomeText.faces(listOf("Ana")))
        assertEquals("Kitchen crew, Garden team…", HomeText.some(listOf("Kitchen crew", "Garden team", "Tools")))
        assertEquals("#general", HomeText.some(listOf("#general")))
        val now = 1765900000L
        assertEquals("2 h", HomeText.ago(now - 7200, now))
        assertEquals("yesterday", HomeText.ago(now - 90_000, now))
        assertEquals("3 days", HomeText.ago(now - 3 * 86_400, now))
        val u = HomeUpdate("announcements", "announcements", now - 7200, "x", "Ana Silva", null, null, null)
        assertEquals("Ana Silva · #announcements · 2 h", HomeText.updateLine(u, now))
    }
}
