package sh.belfry.core.engine

import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.Event
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * MSG-105 (the lead, 2026-12-14): Diagnostics says when the live subscription was closed and reopened, how long each
 * encrypted event took to arrive, and how long a note took to reach the relay. Never content, ids, keys or pubkeys.
 */
class LiveDiagnosticsTest {
    private var now = 1_800_000_000_000L
    private val d = LiveDiagnostics({ now }, ZoneOffset.UTC)
    private val me = "a".repeat(64)
    private val other = "b".repeat(64)

    private fun ev(kind: Int, tags: List<List<String>>, at: Long = now / 1000 - 2) =
        Event("c".repeat(64), "d".repeat(64), at, kind, tags, "SECRET-CONTENT")

    @Test fun closedAndReopenedByPrefixOnly() {
        assertEquals("main live subscription: never closed, reopened 0×", d.lines(listOf("main")).first())
        d.closedLive("main", "rate-limited: slow down, you sent ${other}")
        now += 4_000
        d.reopened("main")
        val line = d.lines(listOf("main")).first()
        assertEquals("main live subscription: closed 4.0s ago (rate-limited), reopened 1×", line)
        assertEquals("no reason", LiveDiagnostics.prefix(""))
    }

    @Test fun eachEncryptedArrivalHasItsDelayAndNothingElse() {
        d.received(listOf(
            ev(Enc.MSG, listOf(listOf("p", me), listOf("d", other), Enc.SILENT)),
            ev(Enc.MSG, listOf(listOf("p", me), listOf("d", other), Enc.SILENT, Enc.RECEIPT)),
            ev(Enc.KEY, listOf(listOf("p", me))),
            ev(Enc.MSG, listOf(listOf("h", "garden"), listOf("d", other))),
            ev(14, listOf(listOf("p", me))), // not format 3: no line
        ))
        val text = d.lines(emptyList()).joinToString("\n")
        assertTrue("my own copy · written 07:59:58 · here after 2.0s" in text, text)
        assertTrue("receipt · written" in text, text)
        assertTrue("envelope · written" in text, text)
        assertTrue("group message · written" in text, text)
        for (secret in listOf("SECRET", me, other, "c".repeat(64), "d".repeat(64), "garden")) assertTrue(secret !in text, "never $secret")
    }

    @Test fun aNoteIsTimedFromWritingToTheRelaysOk() {
        d.noteQueued("L1", writtenAt = now / 1000 - 3)
        now += 1_500
        d.sent("L1")
        d.sent("L2") // not a note: nothing
        val text = d.lines(emptyList()).joinToString("\n")
        assertTrue("note written 07:59:57 · queued after 3.0s · relay OK after 1.5s" in text, text)
        assertEquals(1, text.lines().count { it.startsWith("note written") })
    }

    @Test fun onlyTheLastTenAreKept() {
        repeat(15) { d.received(listOf(ev(Enc.KEY, emptyList()))) }
        assertEquals(LiveDiagnostics.MAX, d.lines(emptyList()).count { it.startsWith("envelope") })
    }

    @Test fun liveFiltersAreChunkedWithinRelayLimit() {
        val fs = (0 until 15).map { sh.belfry.core.net.Filters.of(kinds = listOf(it)) }
        val chunks = Session.chunkFilters(fs)
        assertEquals(2, chunks.size)
        assertEquals(Session.MAX_FILTERS_PER_REQ, chunks[0].size)
        assertEquals(5, chunks[1].size)
        assertEquals("main", Session.liveSubId(0))
        assertEquals("main-2", Session.liveSubId(1))
        assertTrue(Session.isLiveSub("main"))
        assertTrue(Session.isLiveSub("main-2"))
        assertTrue(!Session.isLiveSub("receipts"))
    }

    @Test fun outboxOrdersKeyEnvelopesBeforeMessagesAndPacksBeforeAnswersOnTie() = kotlinx.coroutines.runBlocking {
        val items = listOf(
            sh.belfry.core.outbox.OutboxItem("a-msg", sh.belfry.core.outbox.Target.MAIN, Enc.MSG, "", emptyList(), 1000L, dm = "r1"),
            sh.belfry.core.outbox.OutboxItem("z-key", sh.belfry.core.outbox.Target.MAIN, Enc.KEY, "", emptyList(), 1000L, dm = "r1"),
            sh.belfry.core.outbox.OutboxItem("a-ans", sh.belfry.core.outbox.Target.MAIN, Enc.ANSWER, "", emptyList(), 1000L),
            sh.belfry.core.outbox.OutboxItem("z-pack", sh.belfry.core.outbox.Target.MAIN, Enc.PACK, "", emptyList(), 1000L),
        )
        val order = ArrayList<Int>()
        sh.belfry.core.outbox.Outbox.run(items) { item ->
            order += item.kind
            sh.belfry.core.outbox.SendOutcome.Ok(null)
        }
        assertEquals(listOf(Enc.KEY, Enc.MSG, Enc.PACK, Enc.ANSWER), order)
    }

    @Test fun outsideFromMeIsRejected() {
        val belfry = "e".repeat(64)
        val bad = Event("f".repeat(64), belfry, 1000L, 14, listOf(listOf("outside-from", me)), "hi")
        assertEquals("", sh.belfry.core.dm.Outside.convOf(bad, me, belfry))
        val good = Event("f".repeat(64), belfry, 1000L, 14, listOf(listOf("outside-from", other)), "hi")
        assertEquals("x:$other", sh.belfry.core.dm.Outside.convOf(good, me, belfry))
    }
}
