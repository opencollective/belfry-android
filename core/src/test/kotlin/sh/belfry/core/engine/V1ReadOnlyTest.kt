package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncFormatState
import sh.belfry.core.enc.EncWrite
import sh.belfry.core.enc.HoldReason
import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import sh.belfry.core.sealed.KeyChain
import sh.belfry.core.sealed.Sealing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Encryption version 1 is only read (Xavier, 31 Dec 2026): what an older app had sealed and queued never leaves, and no message is lost. */
class V1ReadOnlyTest : PrivateGroupSessions() {
    private val conv get() = "n:" + bob.pubkey
    private fun clear() = m.published.filter { it.kind == 1059 }
    private fun encrypted() = m.published.filter { it.kind == Enc.MSG }
    private fun Session.rows(text: String) = dms.value.items.filter { it.text == text }

    /** TEXT as v0.30.0 left it: its row, its sealed copies for TO in the outbox, and (WORDS) what was sealed. */
    private fun waiting(text: String, vararg to: String = arrayOf(bob.pubkey, account.pubkey), status: OutboxStatus = OutboxStatus.QUEUED, words: Boolean = true): Event {
        val r = GiftWrap.rumor(14, account.pubkey, listOf(listOf("p", bob.pubkey)), text, now() - 60)
        val lb = KeyChain.newLetterbox().first
        val wraps = to.associateWith { Sealing.seal(r, phone, it, lb, silent = it == account.pubkey) }
        wraps.forEach { (p, w) -> store.putOutbox(OutboxItem("local-$text-${p.take(4)}", Target.MAIN, w.kind, w.content, w.tags, w.createdAt, status = status, signed = w, dm = r.id)) }
        store.set("dm-items", JsonArray(listOf(Dm(r.id, conv, account.pubkey, true, r.createdAt, 14, text, pending = status == OutboxStatus.QUEUED, failed = if (status == OutboxStatus.FAILED) "blocked" else null).toJson())).toString())
        if (words) store.set("dm-sealed-queue", buildJsonObject {
            wraps.forEach { (p, w) -> put(w.id, buildJsonObject { put("rumor", r.toJson()); put("to", JsonPrimitive(p)); put("lb", JsonPrimitive(lb)) }) }
        }.toString())
        return r
    }

    @Test fun whatWaitedGoesOnceTheNewWay() = runBlocking<Unit> {
        val r = waiting("still waiting")
        val s = started(private = false)
        until("encrypted, for Bob and for me") { encrypted().size == 2 }
        until("out") { store.outbox().isEmpty() }
        assertEquals(listOf(r.id), s.rows("still waiting").map { it.rid }, "one message, under its id")
        assertFalse(encrypted().any { it.tag("p") == bob.pubkey && Enc.SILENT in it.tags }, "Bob hears of it")
        s.stop()
        // started again: nothing goes twice
        val again = phoneStarts().also { it.start() }
        until("connected") { again.status.value.online && m.authedAs != null }
        delay(1_500)
        assertEquals(2, encrypted().map { it.id }.distinct().size)
        assertEquals(1, again.rows("still waiting").size)
        assertTrue(clear().isEmpty(), "nothing of version 1 left")
    }

    /** Bob's copy had left, mine waits: under the same id again, which his app shows once. */
    @Test fun oneThatPartlyLeft() = runBlocking<Unit> {
        val r = waiting("half gone", account.pubkey)
        val s = started(private = false)
        until("the new way") { encrypted().size == 2 && store.outbox().isEmpty() }
        assertEquals(listOf(r.id), s.rows("half gone").map { it.rid })
        assertTrue(encrypted().all { Enc.SILENT in it.tags }, "Bob's phone doesn't ring twice")
        assertTrue(clear().isEmpty())
    }

    @Test fun aFailedOneWaitsForTryAgain() = runBlocking<Unit> {
        val r = waiting("refused then", status = OutboxStatus.FAILED)
        val s = started(private = false)
        delay(1_000)
        assertNotNull(s.rows("refused then").single().failed)
        assertTrue(encrypted().isEmpty() && s.dmCanRetry(r.id))
        s.retryDm(r.id)
        until("sent") { encrypted().size == 2 }
        assertEquals(1, s.rows("refused then").size); assertTrue(clear().isEmpty())
    }

    /** What was sealed isn't there any more: "Not sent", and Try again writes it anew. */
    @Test fun withoutItsWords() = runBlocking<Unit> {
        val r = waiting("only the row", words = false)
        val s = started(private = false)
        assertNotNull(s.rows("only the row").single().failed)
        s.retryDm(r.id)
        until("sent") { encrypted().size == 2 }
        assertEquals(1, s.rows("only the row").size); assertTrue(clear().isEmpty())
    }

    /** A belfry not on format 3: kept with its reason, a new message too; nothing goes any other way. */
    @Test fun aBelfryNotOnFormatThree() = runBlocking<Unit> {
        waiting("from before")
        val s = session(private = false, format = EncFormatState.DOC_1).also { it.start() }
        until("connected") { m.authedAs != null }
        s.sendDm(conv, "written now")
        for (t in listOf("from before", "written now")) until("$t waits with its reason") { s.rows(t).singleOrNull()?.let { DmSnapshot.enc3Hold(it)?.reason } == HoldReason.BELFRY_OLD }
        delay(1_000)
        assertTrue(clear().isEmpty() && encrypted().isEmpty())
        assertFalse(store.outbox().any { it.signed?.kind == 1059 })
    }

    /** A private group there: held too, nothing readable leaves. */
    @Test fun aPrivateGroupOnSuchABelfry() = runBlocking<Unit> {
        val s = session(private = true, format = EncFormatState.DOC_1).also { it.start() }
        until("the group is known") { g.authedAs != null && s.world.value.group(gid)?.isPrivate == true }
        assertEquals(EncWrite.Hold(HoldReason.BELFRY_OLD), s.encWriteGroup(gid, 9))
        s.send(sh.belfry.core.model.Draft(Target.GROUPS, 9, "for the group", listOf(listOf("h", gid))))
        delay(1_500)
        assertTrue(inClear().isEmpty() && g.published.none { it.kind == Enc.MSG })
        assertTrue(store.outbox().any { it.kind == 9 }, "kept")
    }
}
