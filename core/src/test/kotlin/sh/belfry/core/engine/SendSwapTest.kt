package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.Actions
import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.store.Store
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An item leaving the outbox is in every snapshot exactly once, and a flush asked while another ends is never lost (2026-12-22). */
class SendSwapTest {
    /** A store that lets the test look at the moment something moves. */
    private class Watched(val mem: MemoryStore = MemoryStore()) : Store by mem {
        @Volatile var moved: (() -> Unit)? = null
        @Volatile var onOutbox: (() -> Unit)? = null
        override fun addEvents(events: List<Event>): List<Event> = mem.addEvents(events).also { moved?.invoke() }
        override fun dropOutbox(localId: String) { moved?.invoke(); mem.dropOutbox(localId); moved?.invoke() }
        override fun outbox(): List<OutboxItem> = mem.outbox().also { onOutbox?.invoke() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ArrayList<Session>()

    @AfterTest fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private suspend fun demo(store: Store): Session =
        Onboarding(MemoryVault(), store, OkHttpClient(), scope, clock = { 1_800_000_000 }, zone = ZoneOffset.UTC).demo().also { sessions.add(it); it.settle() }

    @Test fun aSentMessageIsInEverySnapshotOnce() = runBlocking<Unit> {
        val store = Watched()
        val s = demo(store)
        val seen = CopyOnWriteArrayList<Int>()
        for (i in 1..20) {
            val text = "Swap $i"
            // counted from the first look that has it (before it is queued it is rightly nowhere): every step of its way out builds
            // a world at that very moment
            val there = java.util.concurrent.atomic.AtomicBoolean(false)
            store.moved = {
                s.rebuildNow()
                val n = s.world.value.messages(Demo.GARDEN).count { it.text == text }
                if (n > 0) there.set(true)
                if (there.get()) seen.add(n)
            }
            s.postMessage(Demo.GARDEN, text)
            s.flush()
            var n = 0
            while (store.mem.outbox().any { it.content == text } && n++ < 500) delay(10)
            store.moved = null
            assertTrue(store.mem.outbox().none { it.content == text }, "out")
        }
        assertTrue(seen.isNotEmpty(), "the store was watched")
        assertEquals(emptyList(), seen.filter { it != 1 }, "never gone, never twice (${seen.size} looks)")
    }

    @Test fun aFlushAskedWhileAnotherEndsIsNotLost() = runBlocking<Unit> {
        val store = Watched()
        val s = demo(store)
        s.flush()
        delay(300) // the demo's own first sends are over
        val d = Actions.postMessage(Demo.GARDEN, "At the last moment")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        // the pass reads the outbox twice (too old? then what is queued): after its second reading, something is queued and asks to go
        store.onOutbox = {
            if (reads.incrementAndGet() == 2) {
                store.onOutbox = null
                store.mem.putOutbox(OutboxItem("late-1", d.target, d.kind, d.content, d.tags, 1_800_000_000))
                runBlocking { s.flush() }
            }
        }
        s.flush()
        assertTrue(store.mem.outbox().none { it.localId == "late-1" }, "sent by the pass that was ending")
    }

    /** A store that stops writing at a given moment, as when Android kills the app. */
    private class Killed(val mem: MemoryStore, val text: String, val logFirst: Boolean) : Store by mem {
        @Volatile var dead = false
        override fun addEvents(events: List<Event>): List<Event> {
            if (dead) return emptyList()
            if (events.none { it.kind == 9 && it.content == text }) return mem.addEvents(events)
            val out = if (logFirst) mem.addEvents(events) else emptyList()
            dead = true
            return out
        }
        override fun putOutbox(item: OutboxItem) { if (!dead) mem.putOutbox(item) }
        override fun dropOutbox(localId: String) { if (!dead) mem.dropOutbox(localId) }
        override fun set(key: String, value: String) { if (!dead) mem.set(key, value) }
        override fun remove(key: String) { if (!dead) mem.remove(key) }
        override fun deleteEvents(ids: List<String>) { if (!dead) mem.deleteEvents(ids) }
    }

    /** Killed right after the relay took it, with or without its event in the log: the next start sends no new event and shows it once. */
    @Test fun killedOnTheWayOutItIsNeitherSentNorShownTwice() = runBlocking<Unit> {
        for (logFirst in listOf(true, false)) {
            val text = "Killed, log first: $logFirst"
            val g = sh.belfry.core.FakeRelay(false).also { it.expect(6) }
            val m = sh.belfry.core.FakeRelay(false).also { it.expect(6) }
            val community = sh.belfry.core.net.Community.defaults("example.org").copy(groupsRelay = g.url, mainRelay = m.url, blossom = "http://localhost:9")
            val signer = sh.belfry.core.nostr.LocalSigner.random()
            val mem = MemoryStore()
            fun session(store: Store) = Session(community, store, signer, OkHttpClient(), scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }
            suspend fun until(what: String, cond: () -> Boolean) {
                val end = System.currentTimeMillis() + 10_000
                while (!cond()) { if (System.currentTimeMillis() > end) kotlin.test.fail("timed out waiting for: $what ($logFirst)"); delay(20) }
            }
            val store = Killed(mem, text, logFirst)
            val first = session(store)
            first.start()
            first.send(sh.belfry.core.model.Actions.createGeneral("example.org"))
            until("general exists") { g.published.any { it.kind == 9002 } && mem.outbox().isEmpty() }
            first.postMessage("general", text)
            until("killed") { store.dead }
            first.stop()
            assertEquals(1, mem.outbox().count { it.content == text }, "still in the outbox, as a kill leaves it")
            assertEquals(logFirst, mem.allEvents().any { it.content == text })
            // the next start
            val next = session(mem)
            assertEquals(1, next.world.value.messages("general").count { it.text == text }, "shown once at once")
            next.start()
            until("gone from the outbox") { mem.outbox().none { it.content == text } }
            next.settle()
            assertEquals(1, next.world.value.messages("general").count { it.text == text }, "shown once")
            assertEquals(1, g.published.filter { it.kind == 9 && it.content == text }.map { it.id }.toSet().size, "one event, whatever was sent again")
            next.stop()
            for (r in listOf(g, m)) try { r.server.shutdown() } catch (e: Exception) { /* sockets still open */ }
        }
    }
}
