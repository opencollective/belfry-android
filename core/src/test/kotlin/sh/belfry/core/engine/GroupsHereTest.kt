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
    private fun wholeReads() = g.reqTexts.count { it.startsWith("[\"REQ\",\"q") && "\"kinds\":[39000]" in it && "#d" !in it } // (not the live subscription's)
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
        val opened = g.opens
        g.dropAll()
        until("connected again") { g.opens > opened } // (on the old one, what was read there still counts)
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

    private fun open(id: String, name: String, private: Boolean = false) = relayKey.signNow(sh.belfry.core.nostr.EventTemplate(39000, "",
        listOf(listOf("d", id), listOf("name", name)) + if (private) listOf(listOf("private"), listOf("closed")) else listOf(listOf("public"), listOf("open")), now()))

    /** A group made offline with a message in it: the relay has its settings only a while after its making arrived. */
    @Test fun aGroupMadeOffline() = runBlocking<Unit> {
        val s = session(private = false)
        open("general", "general").let { store.addEvents(listOf(it)); g.stored.add(it) } // (the group is announced there)
        val id = s.createPod("Seeds", "", "general")
        s.postMessage(id, "first words")
        val failed = java.util.concurrent.CopyOnWriteArrayList<String?>()
        g.onPublished = { _, e -> if (e.kind == 9007) Thread { Thread.sleep(2_500); g.inject(open(id, "Seeds")) }.start() }
        s.start()
        until("both arrived") { store.outbox().filter { it.status == sh.belfry.core.outbox.OutboxStatus.FAILED }.forEach { failed.add(it.error) }; inClear().any { it.content == "first words" && it.tag("h") == id } && store.outbox().isEmpty() }
        assertEquals(emptyList(), failed.toList(), "nothing was Not sent")
        assertTrue(g.stored.any { it.kind == 39000 && it.tag("d") == id })
    }

    /** The relay answers in whole and has no such group: said, and Try again asks anew. */
    @Test fun aGroupThatIsNotThere() = runBlocking<Unit> {
        val s = session(private = false)
        g.stored.removeAll { it.kind == 39000 }
        queued("to nobody")
        s.start()
        until("Not sent") { store.outbox().singleOrNull()?.status == sh.belfry.core.outbox.OutboxStatus.FAILED }
        assertEquals(Session.GROUP_ABSENT, store.outbox().single().error)
        assertEquals(emptyList(), inClear())
        g.stored.add(meta(false, now()))
        delay(GroupsHere.ABSENT_MS)
        s.retry(store.outbox().single().localId)
        until("out") { inClear().size == 1 && store.outbox().isEmpty() }
    }

    /** More waiting groups than one answer or one question holds, the last one private since. */
    @Test fun moreGroupsThanFitInOneQuestion() = runBlocking<Unit> {
        val s = session(private = false)
        s.groupsHere.limit = 2; s.groupsHere.perQuestion = 2
        g.cut = 2
        val ids = (1..7).map { "pod-many-000$it" }
        val kept = ids.map { open(it, it) } + ids.map { relayKey.signNow(sh.belfry.core.nostr.EventTemplate(39002, "", listOf(listOf("d", it), listOf("p", account.pubkey)), t0)) }
        store.addEvents(kept); g.stored.addAll(kept)
        g.stored.removeAll { it.kind == 39000 && it.tag("d") == ids.last() }
        g.stored.add(relayKey.signNow(sh.belfry.core.nostr.EventTemplate(39000, "", listOf(listOf("d", ids.last()), listOf("name", "x"), listOf("private"), listOf("closed")), now() + 1)))
        ids.forEachIndexed { i, id -> store.putOutbox(OutboxItem("local-$id", Target.GROUPS, 9, "to $id", listOf(listOf("h", id)), now() + i)) }
        s.start()
        until("all out", 40_000) { store.outbox().isEmpty() }
        assertEquals(ids.dropLast(1).map { "to $it" }.toSet(), inClear().map { it.content }.toSet())
        assertEquals(1, g.published.count { it.kind == Enc.MSG }, "the private one encrypted")
    }

    /**
     * What a message written before the start waits more for: from the sign-in to its way out, on format 3 (settings read first) and
     * on format 1 (nothing waited for). Every answer of the relay takes 85 ms, as measured on a real one (28 Dec 2026). In core/build/perf-start.txt.
     */
    private suspend fun signInToOut(name: String, doc: String) {
        val s = session(private = false, format = doc) // (a belfry seen on 3 never counts as 1 again)
        assertEquals(if (doc == EncFormatState.DOC_3) 3 else 1, s.encWriteFormat())
        g.slowMs = 85
        queued("written offline")
        val at = java.util.concurrent.atomic.AtomicLong(); val out = java.util.concurrent.atomic.AtomicLong()
        g.onPublished = { _, e -> if (e.kind == 9) out.compareAndSet(0, System.nanoTime()) }
        Thread { while (g.authedAs == null) Thread.sleep(1); at.set(System.nanoTime()) }.also { it.isDaemon = true; it.start() }
        s.start()
        until("out") { out.get() != 0L && at.get() != 0L }
        val ms = (out.get() - at.get()) / 1_000_000
        java.io.File("build").mkdirs()
        java.io.File("build/perf-start.txt").appendText("sign-in to a waiting group message's way out, $name: $ms ms (settings read in ${s.groupsReadMs} ms)\n")
        assertTrue(ms < 1_500, "$ms ms")
    }
    @Test fun theWaitAtAStart() = runBlocking<Unit> { signInToOut("format 3", EncFormatState.DOC_3) }
    @Test fun theWaitAtAStartWithoutTheRead() = runBlocking<Unit> { signInToOut("format 1", EncFormatState.DOC_NONE) }
}
