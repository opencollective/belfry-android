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
}
