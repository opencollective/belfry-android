package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.parseJsonOrNull

/** EV-94: an application's thread and an event's hosts' group read by what they are about (iOS AppGroupsTests, 15dc278). */
class AppGroupsTest {
    private val me = "a".repeat(64)
    private val lina = "b".repeat(64)
    private fun json(s: String) = parseJsonOrNull(s)

    @Test fun ids() {
        assertTrue(AppGroups.isThread("pod-apply-garden-7f3a"))
        assertTrue(AppGroups.isHosts("pod-hosts-garden-7f3a"))
        assertTrue(!AppGroups.isThread("pod-apply-x"))
        assertTrue(!AppGroups.isAppGroup("pod-garden-1a2b"))
        assertTrue(AppGroups.isAppGroup("pod-hosts-garden-7f3a"))
    }

    @Test fun aRecordNamesBothGroups() {
        val rec = json("""{"thread":"pod-apply-garden-7f3a","hosts":"pod-hosts-garden-1c2d","pubkey":"$lina",
            "event":{"d":"garden-day","link":"garden","title":"Garden day"},"person":{"name":"Lina Moreau"}}""")
        val got = AppGroups.take(rec, mine = false, me = me)
        val t = got.getValue("pod-apply-garden-7f3a")
        val h = got.getValue("pod-hosts-garden-1c2d")
        assertEquals("Hosts of Garden day", AppGroups.name(h, me))
        assertEquals("Lina Moreau’s application to Garden day", AppGroups.name(t, me))
        assertEquals("Lina’s application to Garden day", AppGroups.name(t, me, "Lina"), "the profile's own name wins")
        assertEquals(lina, t.applicant)
        assertEquals("garden", t.link)
    }

    @Test fun mineAndAnOlderBelfry() {
        val rec = json("""{"thread":"pod-apply-fair-9a9a","hosts":"pod-hosts-fair-8b8b","event":"fair-2027","person":{"name":"Me"}}""")
        val t = AppGroups.take(rec, mine = true, me = me).getValue("pod-apply-fair-9a9a")
        assertEquals(me, t.applicant)
        assertNull(t.person)
        assertEquals("Your application to an event", AppGroups.name(t, me))
        val with = AppGroups.take(rec, mine = true, me = me, event = AppGroups.EventRef("fair-2027", "fair", "Spring fair"))
        assertEquals("Your application to Spring fair", AppGroups.name(with.getValue("pod-apply-fair-9a9a"), me))
        assertEquals("Hosts of Spring fair", AppGroups.name(with.getValue("pod-hosts-fair-8b8b"), me))
    }

    @Test fun whatIsNotARecord() {
        assertTrue(AppGroups.take(json("""{"thread":"general","hosts":"pod-hosts-fair-8b8b","event":"x"}"""), false, me).isEmpty())
        assertTrue(AppGroups.take(json("""{"thread":"pod-apply-fair-9a9a","hosts":"pod-hosts-fair-8b8b"}"""), false, me).isEmpty())
        assertTrue(AppGroups.take(json("\"no\""), false, me).isEmpty())
        val g = AppGroup(AppGroup.Kind.THREAD, "x", "x", "Fair", applicant = lina)
        assertEquals("Someone’s application to Fair", AppGroups.name(g, me), "no name anywhere: never a key")
    }

    @Test fun keptAndReadBack() {
        val all = mapOf(
            "pod-apply-garden-7f3a" to AppGroup(AppGroup.Kind.THREAD, "g", "garden", "Garden day", lina, "Lina"),
            "pod-hosts-garden-1c2d" to AppGroup(AppGroup.Kind.HOSTS, "g", "garden", "Garden day"),
        )
        assertEquals(all, AppGroups.fromJson(AppGroups.toJson(all)))
        assertTrue(AppGroups.fromJson("nonsense").isEmpty())
    }

    @Test fun theRelaysNameIsNeverShown() {
        fun meta(id: String, name: String, c: Char) = Event(c.toString().repeat(64), lina, 10, 39000, listOf(listOf("d", id), listOf("name", name)), "", "")
        val events = listOf(meta("pod-apply-garden-7f3a", "Application", '1'), meta("pod-hosts-garden-1c2d", "Hosts", '2'))
        var w = World(events, emptyList(), WorldContext(me = me))
        assertEquals(false, w.allGroups.first { it.id == "pod-apply-garden-7f3a" }.named, "not known yet: unnamed, never \"Application\"")
        val ctx = WorldContext(me = me, appGroups = mapOf(
            "pod-apply-garden-7f3a" to AppGroup(AppGroup.Kind.THREAD, "g", "g", "Garden day", lina, "Lina"),
            "pod-hosts-garden-1c2d" to AppGroup(AppGroup.Kind.HOSTS, "g", "g", "Garden day"),
        ))
        w = World(events, emptyList(), ctx)
        assertEquals("Lina’s application to Garden day", w.allGroups.first { it.id == "pod-apply-garden-7f3a" }.name)
        assertEquals("Hosts of Garden day", w.allGroups.first { it.id == "pod-hosts-garden-1c2d" }.name)
    }
}

class AppGroupWordsTest {
    @Test fun theWords() {
        fun eq(a: String?, b: String?) = kotlin.test.assertEquals(a, b)
        eq("Lena applied to Solstice dinner · Sat 9 Jan", AppGroupWords.head(false, "Solstice dinner", "Lena", false, "Sat 9 Jan"))
        eq("You applied to this event", AppGroupWords.head(false, "", "", true, null))
        eq("Someone applied to this event", AppGroupWords.head(false, " ", "", false, null))
        eq("Solstice dinner · Sat 9 Jan", AppGroupWords.head(true, "Solstice dinner", "", false, "Sat 9 Jan"))
        eq(null, AppGroupWords.head(true, "", "", false, null))
        eq("This group is for the co-hosts of Solstice dinner.", AppGroupWords.about(true, "Solstice dinner", false))
        eq("This group is for the co-hosts of this event to talk privately with the applicant.", AppGroupWords.about(false, "Solstice dinner", false))
        eq("This group is for the co-hosts of this event to talk privately with you.", AppGroupWords.about(false, "", true))
    }
}
