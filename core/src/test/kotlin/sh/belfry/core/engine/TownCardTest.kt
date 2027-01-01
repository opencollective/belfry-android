package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import sh.belfry.core.model.EventForm
import sh.belfry.core.model.Visibility
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** EV-125: an open event's card goes in the town square once, and only once the relay has the event. */
class TownCardTest : PrivateGroupSessions() {
    private fun cards() = g.published.filter { it.kind == 9 && it.tag("h") == "general" }
    private fun events() = m.published.filter { it.kind == 31923 }
    private fun shown(s: Session) = s.world.value.messages("general").count { it.ev.pubkey == s.me }
    private fun form(sees: Visibility = Visibility.MEMBERS, closed: Boolean = false) =
        EventForm(title = "Garden day", start = t0 + 90_000, startDate = "2030-05-04", tz = "UTC", visibility = sees, closed = closed)
    private suspend fun here(): Session {
        val square = listOf(relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", "general"), listOf("name", "general"), listOf("public"), listOf("open")), t0)),
            relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", "general"), listOf("p", account.pubkey), listOf("p", bob.pubkey)), t0)))
        g.stored.addAll(square); store.addEvents(square)
        val s = started(private = false)
        until("the town square is known") { s.world.value.group("general") != null }
        return s
    }

    @Test fun afterTheEventAndOnce() = runBlocking<Unit> {
        val s = here()
        m.refuseEvent = { if (it.kind == 31923) "rate-limited: slow down" else null }
        val d = s.events.create(form(), town = true)
        delay(3_000)
        assertEquals(0, cards().size, "the relay hasn't the event")
        assertTrue(store.outbox().any { it.needs != null })
        assertEquals(0, shown(s), "a card that waits for its event isn't in the square")
        m.refuseEvent = { null }
        s.sendNow()
        until("the card is out") { cards().size == 1 }
        assertEquals(listOf("a", "31923:${s.me}:$d", s.community.mainRelay), cards().single().tags.first { it[0] == "a" })
        until("nothing waits") { store.outbox().isEmpty() }
        s.sendNow(); delay(1_500)
        assertEquals(1, cards().size)
        assertEquals(1, events().size)
        until("the card shows") { shown(s) == 1 }
    }

    @Test fun anEventTakenBackTakesItsCard() = runBlocking<Unit> {
        val s = here()
        m.refuseEvent = { if (it.kind == 31923) "invalid: no" else null }
        s.events.create(form(), town = true)
        until("refused") { store.outbox().any { it.kind == 31923 && it.error != null } }
        val card = store.outbox().single { it.needs != null }.localId
        assertEquals(0, shown(s), "the event is refused: it says so, its card isn't there")
        s.discard(store.outbox().first { it.kind == 31923 }.localId)
        assertEquals(sh.belfry.core.outbox.SyncState.CANCELLED, s.syncLog.records.value.first { it.id == card }.state)
        assertTrue(store.outbox().none { it.needs != null })
        delay(1_500)
        assertEquals(0, cards().size)
    }

    @Test fun neverAClosedOrHiddenOne() = runBlocking<Unit> {
        val s = here()
        s.events.create(form(Visibility.LINK), town = true)
        s.events.create(form(closed = true), town = true)
        s.events.make(form(), listOf(bob.pubkey), meeting = false, channel = "general")
        until("they are out") { events().size == 3 && store.outbox().isEmpty() }
        assertEquals(0, cards().size)
        s.events.make(form(), null, meeting = true, channel = "general")
        until("an open meeting's is") { cards().size == 1 }
    }
}
