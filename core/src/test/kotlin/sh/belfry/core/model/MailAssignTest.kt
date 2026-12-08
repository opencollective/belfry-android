package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.withId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CH-92: e-mails assigned like to-dos. The wire is the existing `assigned` label; this pins it and the words. */
class MailAssignTest {
    private val me = "a".repeat(64)
    private val ana = "b".repeat(64)
    private val lina = "c".repeat(64)
    private val relay = "d".repeat(64)
    private val gk = "9".repeat(64)
    private val g = "contact"

    private fun ev(pk: String, at: Long, kind: Int, tags: List<List<String>>, content: String = ""): Event =
        Event("", pk, at, kind, tags, content).withId()

    private val base = listOf(
        ev(relay, 10, 39000, listOf(listOf("d", g), listOf("name", "contact"))),
        ev(relay, 10, 39001, listOf(listOf("d", g), listOf("p", me, "admin"))),
        ev(relay, 10, 39002, listOf(listOf("d", g), listOf("p", me), listOf("p", ana), listOf("p", lina))),
        ev(ana, 11, 0, emptyList(), """{"name":"Ana Silva"}"""),
        ev(lina, 11, 0, emptyList(), """{"name":"Lina"}"""),
    )
    private val card = ev(gk, 1000, 9, listOf(
        listOf("h", g), listOf("subject", "Park cleaning on Saturday"), listOf("mail-from", "lou@example.com"), listOf("mail-name", "Lou"),
        listOf("message-id", "<p1@example.com>"), listOf("belfry-auth", "pass"), listOf("client", "belfry-mail"), // CH-96: verified, or it is under Unverified senders
    ), "**Park cleaning on Saturday**\n\nRakes?")

    private fun label(by: String, at: Long, to: String) = ev(by, at, 1985, Actions.assignCard(g, card.id, to).tags)
    private fun world(events: List<Event>) = World(base + listOf(card) + events, emptyList(), WorldContext(me = me, domain = "belfry.example", groupsKey = gk))
    private fun thread(events: List<Event>) = world(events).mailThreads(g).list.single()

    @Test fun theWireIsTheAssignedLabel() {
        val d = Actions.assignCard(g, card.id, ana)
        assertEquals(1985, d.kind)
        assertEquals(listOf(listOf("h", g), listOf("L", "belfry/inbox"), listOf("l", "assigned", "belfry/inbox"), listOf("e", card.id), listOf("p", ana)), d.tags)
        // unassign: no p
        assertEquals(listOf(listOf("h", g), listOf("L", "belfry/inbox"), listOf("l", "assigned", "belfry/inbox"), listOf("e", card.id)), Actions.assignCard(g, card.id, "").tags)
    }

    @Test fun latestWinsWithWhenAndByWhom() {
        val w0 = world(emptyList())
        assertEquals(MailHolder(null, null, null), w0.mailHolder(w0.mailThreads(g).list.single()))
        val evs = listOf(label(me, 1100, me), label(lina, 1200, ana))
        val w = world(evs)
        val t = w.mailThreads(g).list.single()
        assertEquals(MailHolder(ana, 1200, lina), w.mailHolder(t))
        assertEquals("Has it since T1200 · assigned by Lina", MailAssignText.sinceLine(w.mailHolder(t), me, { "T$it" }, w::displayName))
        // unassigned after
        val w2 = world(evs + label(ana, 1300, ""))
        assertNull(w2.mailHolder(w2.mailThreads(g).list.single()).who)
    }

    @Test fun words() {
        val name = { pk: String -> if (pk == ana) "Ana Silva" else "Lina" }
        assertEquals("Nobody has it yet", MailAssignText.rowLine(null, me, name))
        assertEquals("You have it", MailAssignText.rowLine(me, me, name))
        assertEquals("Ana Silva has it", MailAssignText.rowLine(ana, me, name))
        // took it themselves: no "assigned by"
        assertEquals("Has it since 9:20", MailAssignText.sinceLine(MailHolder(ana, 1, ana), me, { "9:20" }, name))
        assertEquals("Has it since 9:20 · assigned by you", MailAssignText.sinceLine(MailHolder(ana, 1, me), me, { "9:20" }, name))
        assertEquals("assigned it to Ana Silva", MailAssignText.labelWords(lina, ana, me, name))
        assertEquals("assigned it to you", MailAssignText.labelWords(lina, me, me, name))
        assertEquals("took it", MailAssignText.labelWords(ana, ana, me, name))
        assertEquals("unassigned it", MailAssignText.labelWords(ana, null, me, name))
        assertEquals("Has 1 e-mail here", MailAssignText.countLine(1))
        assertEquals("Has 2 e-mails here", MailAssignText.countLine(2))
        assertNull(MailAssignText.countLine(0))
        assertEquals("Search people in #contact", MailAssignText.searchHint("contact"))
    }

    @Test fun pickerMeFirstAndSearch() {
        val w = world(emptyList())
        val people = w.mailAssignees(g)
        assertEquals(me, people.first())
        assertEquals(setOf(me, ana, lina), people.toSet())
        assertEquals(listOf(ana), MailAssign.search(people, "ana", me, w::displayName))
        assertEquals(listOf(me), MailAssign.search(people, "Me", me, w::displayName))
        assertEquals(people, MailAssign.search(people, "  ", me, w::displayName))
    }

    @Test fun mailsOnCountsWhatIsNotClosed() {
        val w = world(listOf(label(me, 1100, ana)))
        assertEquals(1, w.mailsOn(g, ana))
        val closed = ev(me, 1200, 1985, Actions.setCardStatus(g, card.id, true).tags)
        assertEquals(0, world(listOf(label(me, 1100, ana), closed)).mailsOn(g, ana))
    }
}
