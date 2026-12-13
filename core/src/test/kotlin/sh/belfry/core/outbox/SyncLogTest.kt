package sh.belfry.core.outbox

import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-75: the sync log's records, words and rules (never content), and the 24 h rule for changes to a state. */
class SyncLogTest {
    private fun msg(id: String, at: Long = 100) = OutboxItem(id, Target.GROUPS, 9, "secret words", listOf(listOf("h", "garden")), at)
    private fun call(id: String, key: String, path: String, at: Long = 100) =
        OutboxItem(id, Target.API, Outbox.CALL_KIND, "", listOf(listOf("d", key)), at, path = path, body = """{"username":"ana"}""")
    private fun ev(kind: Int, n: Int) = Event(n.toString(16).padStart(64, '0'), "a".repeat(64), 1, kind, emptyList(), "hello there")

    @Test
    fun anItemGoesThroughItsStatesAndKeepsItsWords() {
        var saved: String? = null
        val log = SyncLog(null, { saved = it })
        val m = msg("local-1")
        log.waiting(m, 100)
        log.waiting(m, 101) // seen again: unchanged
        assertEquals(1, log.records.value.size)
        assertEquals(SyncState.WAITING, log.records.value[0].state)
        assertEquals("A message", log.records.value[0].what)
        assertEquals("An other event", SyncWords.of(OutboxItem("o", Target.GROUPS, 4242, "", emptyList(), 1)))
        assertEquals("A to-do", SyncWords.of(OutboxItem("t", Target.GROUPS, 2100, "", emptyList(), 1)))
        assertTrue(log.records.value[0].open)
        log.retrying(m.copy(tries = 1), "timeout: no connection", 110)
        assertEquals(SyncState.RETRYING, log.records.value[0].state)
        assertEquals("No connection", log.records.value[0].reason)
        assertEquals(1, log.records.value[0].tries)
        log.sent(m, 120)
        val r = log.records.value[0]
        assertEquals(SyncState.SENT, r.state)
        assertEquals(100, r.at)
        assertEquals(120, r.updated)
        assertFalse(r.open)
        // never the text
        log.saveIfDue(200)
        assertFalse(saved!!.contains("secret"))
        // kept: read back the same
        assertEquals(log.records.value, SyncLog.parse(saved))
        assertEquals(log.records.value, SyncLog(saved, {}).records.value)
    }

    @Test
    fun callsAreConfirmedOrRefusedInPlainWords() {
        val log = SyncLog(null, {})
        val c = call("local-2", "username", "/username")
        log.waiting(c, 100)
        assertEquals("Your username", log.records.value[0].what)
        log.refused(c.copy(status = OutboxStatus.FAILED, error = "invalid: http 409 taken"), "invalid: http 409 taken", 105)
        assertEquals(SyncState.REFUSED, log.records.value[0].state)
        assertEquals("Refused by the belfry (taken)", log.records.value[0].reason)
        assertTrue(log.records.value[0].open)
        log.sent(c, 110)
        assertEquals(SyncState.CONFIRMED, log.records.value[0].state)
        val d = call("local-3", "mail-alias:garden", "/mail-alias")
        log.waiting(d, 120)
        log.cancelled(d, 121)
        assertEquals(SyncState.CANCELLED, log.records.value[0].state)
        assertFalse(log.records.value[0].open)
    }

    @Test
    fun receiptsAreNeverRecorded() {
        val log = SyncLog(null, {})
        val receipt = OutboxItem("r", Target.GROUPS, 38576, "", listOf(listOf("d", "g"), listOf("h", "g")), 1)
        log.waiting(receipt, 1)
        log.sent(receipt, 2)
        log.refused(receipt, "blocked: no", 3)
        assertTrue(log.records.value.isEmpty())
    }

    @Test
    fun whatArrivesIsCountedAndCloseBatchesMerge() {
        val log = SyncLog(null, {})
        log.received(listOf(ev(9, 1), ev(9, 2), ev(7, 3)), 100)
        assertEquals("3 events: 2 messages, 1 reaction", log.records.value[0].what)
        log.received(listOf(ev(9, 4)), 105)
        assertEquals(1, log.records.value.size)
        assertEquals("4 events: 3 messages, 1 reaction", log.records.value[0].what)
        assertEquals(4, log.records.value[0].count)
        log.received(listOf(ev(0, 5)), 200) // later: a new record
        assertEquals(2, log.records.value.size)
        assertEquals("1 event: 1 profile", log.records.value[0].what)
        assertFalse(log.records.value.any { it.what.contains("hello") })
    }

    @Test
    fun theLogKeepsItsNewestAndSavesAtMostEveryFewSeconds() {
        var saves = 0
        val log = SyncLog(null, { saves++ }, max = 3)
        for (i in 1..5) log.waiting(msg("l$i"), i.toLong())
        assertEquals(listOf("l5", "l4", "l3"), log.records.value.map { it.id })
        log.saveIfDue(10)
        log.waiting(msg("l6"), 11)
        log.saveIfDue(12) // within 5 s: not yet
        assertEquals(1, saves)
        log.saveIfDue(12, force = true)
        assertEquals(2, saves)
        assertTrue(SyncLog.parse("not json").isEmpty())
    }

    @Test
    fun reasonsNeverCarryTheRelaysWords() {
        assertEquals("No connection", SyncWords.reason("timeout: the relay did not answer"))
        assertEquals("The signer did not answer", SyncWords.reason("timeout: the signer did not answer"))
        assertEquals("The belfry did not allow this", SyncWords.reason("restricted: you said something private here"))
        assertEquals("A group with this name already exists", SyncWords.reason("duplicate: group already exists", 9007))
        assertEquals("Refused by the belfry (403)", SyncWords.reason("invalid: http 403"))
        assertEquals("The belfry could not answer (503)", SyncWords.reason("http 503"))
        assertEquals("Waiting before it can be sent", SyncWords.reason("held: enc3:NO_KEY"))
        assertEquals("Not sent", SyncWords.reason("something odd"))
        assertNull(SyncWords.reason(null))
    }

    @Test
    fun aChangeToAStateOlderThanADayIsNotSent() {
        val day = Outbox.SET_MAX_AGE_S
        val now = 10 * day
        assertTrue(Outbox.tooOld(call("a", "username", "/username", at = now - day - 1), now))
        assertFalse(Outbox.tooOld(call("a", "username", "/username", at = now - day), now))
        assertTrue(Outbox.tooOld(call("b", "mail-alias:g", "/mail-alias", at = 0), now))
        assertTrue(Outbox.tooOld(call("c", "group-role:g:p", "/group-roles", at = 0), now))
        val meta = OutboxItem("m", Target.API, 9002, "", listOf(listOf("h", "g")), 0, path = "/group-meta", body = "{}")
        assertTrue(Outbox.tooOld(meta, now))
        // a decision, a message: they keep waiting
        val decide = OutboxItem("d", Target.API, Outbox.DECIDE_KIND, "", listOf(listOf("d", "application:7")), 0, path = Outbox.DECIDE_APPLICATION, body = "{}")
        assertFalse(Outbox.tooOld(decide, now))
        assertFalse(Outbox.tooOld(msg("x", at = 0), now))
    }
}
