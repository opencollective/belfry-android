package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncFormatState
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What this phone kept says how a group was: a readable event leaves only once the group's settings were read on the connection it leaves on ([GroupsHere]). */
class GroupsHereTest : PrivateGroupSessions() {
    private val guest = GuestInfo("general", saved = true)
    private fun wholeReads() = g.reqTexts.count { "\"kinds\":[39000]" in it && "#d" !in it }
    private fun queued(text: String) = store.putOutbox(OutboxItem("local-$text", Target.GROUPS, 9, text, listOf(listOf("h", gid)), now()))

    /** Kept here: an open group and a message written offline. On the relay: private since. Its answers take a moment. */
    private fun privateMeanwhile(guest: GuestInfo?): Session {
        val s = session(private = false, guest = guest)
        g.stored.removeAll { it.kind == 39000 }
        g.stored.add(meta(true, t0 + 60))
        g.slowMs = 700
        queued("written offline")
        return s
    }

    @Test fun aMembersMessageFromBeforeGoesEncrypted() = runBlocking<Unit> {
        privateMeanwhile(null).start()
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(emptyList(), inClear())
    }

    @Test fun aGuestsMessageFromBeforeIsHeld() = runBlocking<Unit> {
        privateMeanwhile(guest).start()
        until("held") { store.outbox().singleOrNull()?.error == "held: enc3:GUEST" }
        delay(1_500)
        assertEquals(emptyList(), inClear())
        assertTrue(9 !in asked, "nobody was asked to sign it readable")
    }

    @Test fun withoutAnAnswerItWaits() = runBlocking<Unit> {
        val s = session(private = false)
        queued("written offline")
        g.closeReqs = true
        s.start()
        until("it was tried") { (store.outbox().singleOrNull()?.tries ?: 0) >= 2 }
        assertEquals(emptyList(), inClear())
        assertEquals(Session.GROUP_NOT_READ, store.outbox().single().error)
        g.closeReqs = false
        until("out once the relay answers", 40_000) { inClear().size == 1 && store.outbox().isEmpty() }
    }

    /** The app stays open, the connection breaks, the group becomes private meanwhile: what was read before counts no more. */
    @Test fun aNewConnectionReadsAgain() = runBlocking<Unit> {
        val s = started(private = false)
        s.postMessage(gid, "one")
        until("one is out") { inClear().size == 1 }
        g.slowMs = 700
        g.stored.removeAll { it.kind == 39000 }
        g.stored.add(meta(true, now()))
        g.dropAll()
        s.postMessage(gid, "two")
        until("two is out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(1, inClear().size)
    }

    @Test fun oneReadForAllMessages() = runBlocking<Unit> {
        val s = started(private = false)
        for (i in 1..6) s.postMessage(gid, "message $i")
        until("all out") { inClear().size == 6 && store.outbox().isEmpty() }
        assertEquals(1, wholeReads())
        assertEquals(6, asked.count { it == 9 }, "each signed once")
        assertNotNull(s.groupsReadMs)
    }

    /** A group made after that read: its settings arrive live, or are asked for alone. */
    @Test fun aGroupThatCameLater() = runBlocking<Unit> {
        val s = started(private = false)
        val id = "pod-later-0000"
        g.inject(relayKey.signNow(sh.belfry.core.nostr.EventTemplate(39000, "", listOf(listOf("d", id), listOf("name", "Later"), listOf("public"), listOf("open")), now())))
        until("known here") { s.world.value.group(id) != null }
        s.send(sh.belfry.core.model.Draft(Target.GROUPS, 9, "hello", listOf(listOf("h", id))))
        until("out") { inClear().size == 1 }
        assertEquals(1, wholeReads())
    }

    /** What a message written before the start waits more for: the read, with a relay whose every answer takes 150 ms. Printed; compared with format 1, which doesn't wait. */
    @Test fun theAddedWaitAtAStart() = runBlocking<Unit> {
        val s = session(private = false)
        s.formatKnownForTests(EncFormatState.DOC_3)
        g.slowMs = 150
        queued("written offline")
        val at = java.util.concurrent.atomic.AtomicLong(); val out = java.util.concurrent.atomic.AtomicLong()
        g.onPublished = { _, e -> if (e.kind == 9) out.compareAndSet(0, System.nanoTime()) }
        val t = Thread { while (g.authedAs == null) Thread.sleep(1); at.set(System.nanoTime()) }.also { it.isDaemon = true; it.start() }
        s.start()
        until("out") { out.get() != 0L }
        t.join(1_000)
        val ms = (out.get() - at.get()) / 1_000_000
        println("ADDED-WAIT sign-in to out $ms ms, the read ${s.groupsReadMs} ms, relay's answers 150 ms late")
        assertTrue(ms < 1_500, "$ms ms")
    }
}
