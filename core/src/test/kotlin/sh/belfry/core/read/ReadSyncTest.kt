package sh.belfry.core.read

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sh.belfry.core.engine.ReadSync
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two devices of one person sharing their read state through a fake relay (SPEC 19.27). */
class ReadSyncTest {
    private val signer = LocalSigner("7f".repeat(32))
    private val relay = ArrayList<Event>() // what the community relay holds (all versions, for the test)
    private var now = 1_763_200_000L

    private inner class Device(seed: Map<String, Long> = emptyMap(), var shared: Boolean = true, val store: MemoryStore = MemoryStore()) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val published = ArrayList<Event>()
        val sync = ReadSync(store, signer.pubkey, { now }, scope, object : ReadSync.Host {
            override fun shared() = shared
            override suspend fun encryptToSelf(text: String) = signer.nip44Encrypt(signer.pubkey, text)
            override suspend fun decryptFromSelf(payload: String) = signer.nip44Decrypt(signer.pubkey, payload)
            override suspend fun publish(content: String, minCreatedAt: Long) {
                val e = signer.sign(EventTemplate(ReadState.KIND, content, listOf(listOf("d", ReadState.READ_D)), maxOf(minCreatedAt, now)))
                synchronized(relay) { relay.add(e) }
                synchronized(published) { published.add(e) }
            }
        }, seedD = { seed })
    }

    private suspend fun until(what: String, ok: () -> Boolean) {
        try { withTimeout(20_000) { while (!ok()) delay(50) } } catch (e: Exception) { throw AssertionError("timed out: $what") }
    }

    private fun <T> asTestApp(share: Boolean, f: () -> T): T {
        val g = sh.belfry.core.receipts.ReceiptGates
        g.testApp(share)
        try { return f() } finally { g.groupWriter = true; g.privateWriter = true; g.readMarks = true; g.onlyWhatIsReadNow = false }
    }
    private fun said(e: Event) = runBlocking { ReadState.parse(signer.nip44Decrypt(signer.pubkey, e.content)) }

    /**
     * The test app's first start after sharing came (the lead, 2026-12-26): the marks it collected before, and its own start, never
     * leave; the account's marks are read first; only what is read from then on goes out, on top of what the account said.
     */
    @Test
    fun theTestAppSharesOnlyWhatIsReadFromNowOn() = asTestApp(share = true) {
        runBlocking {
            // the account, as another device left it
            val said = signer.sign(EventTemplate(ReadState.KIND, signer.nip44Encrypt(signer.pubkey, ReadState(s = 100, c = mapOf("general" to now - 900, "kitchen" to now - 50)).serialize()), listOf(listOf("d", ReadState.READ_D)), now - 10))
            synchronized(relay) { relay.add(said) }
            val old = MemoryStore().apply { set(ReadSync.K_STATE, ReadState(s = now - 40, c = mapOf("garden" to now - 5, "general" to now - 3)).serialize()) }
            val app = Device(store = old)
            try {
                app.sync.relayAnswered()
                app.sync.offer(synchronized(relay) { relay.toList() })
                until("the account's marks are here") { app.sync.state.value.c["kitchen"] == now - 50 }
                app.sync.flush()
                delay(4_000)
                assertTrue(app.published.isEmpty(), "nothing read since: nothing said")
                assertEquals(now - 5, app.sync.state.value.c["garden"], "here it stays read")
                app.sync.mark('c', "hall", now)
                until("the new mark goes out") { app.published.isNotEmpty() }
                val out = said(app.published.single())
                assertEquals(mapOf("general" to now - 900, "kitchen" to now - 50, "hall" to now), out.c, "the account's own and the new one, not garden, not the newer general")
                assertEquals(100, out.s, "never its own start: that would read everything before it on every device")
                // started again it still knows which was which
                val again = Device(store = old)
                again.sync.relayAnswered()
                delay(3_500)
                assertTrue(again.published.isEmpty())
                again.scope.cancel()
            } finally { app.scope.cancel() }
        }
    }

    /** Switched off: marks stay on the device, those of the others still arrive, and switching on again sends nothing read meanwhile. */
    @Test
    fun switchedOffTheMarksStayHere() = asTestApp(share = false) {
        runBlocking {
            val app = Device()
            try {
                app.sync.relayAnswered()
                app.sync.mark('c', "garden", now + 6)
                app.sync.flush()
                delay(4_000)
                assertEquals(now + 6, app.sync.state.value.c["garden"])
                assertTrue(app.published.isEmpty())
                sh.belfry.core.receipts.ReceiptGates.readMarks = true
                app.sync.wake()
                delay(3_500)
                assertTrue(app.published.isEmpty(), "what was read while it was off isn't sent later")
                app.sync.mark('c', "hall", now + 7)
                until("a new one goes") { app.published.isNotEmpty() }
                assertEquals(mapOf("hall" to now + 7), said(app.published.last()).c)
            } finally { app.scope.cancel() }
        }
    }

    @Test
    fun twoDevices() = runBlocking {
        val phone = Device(seed = mapOf("n:abc" to now - 500))
        val laptop = Device()
        try {
            // first run: s = now, the old DM marks seeded
            assertEquals(now, phone.sync.state.value.s)
            assertEquals(now - 500, phone.sync.state.value.d["n:abc"])
            // nothing is published before the relay answered
            phone.sync.mark('c', "general", now + 10)
            delay(300)
            assertTrue(phone.published.isEmpty())
            phone.sync.relayAnswered()
            until("phone publishes") { phone.published.isNotEmpty() }
            // the laptop gets it, merges, has its own mark, publishes the merge
            now += 20
            laptop.sync.relayAnswered()
            laptop.sync.offer(synchronized(relay) { relay.toList() })
            until("laptop merged") { laptop.sync.state.value.c["general"] == now - 10 }
            assertEquals(now - 520, laptop.sync.state.value.d["n:abc"])
            laptop.sync.mark('d', "n:abc", now)
            until("laptop publishes") { laptop.published.isNotEmpty() }
            phone.sync.offer(synchronized(relay) { relay.toList() })
            until("phone has the laptop's mark") { phone.sync.state.value.d["n:abc"] == now }
            // the phone's state now equals the relay's: nothing more to publish
            delay(3_500)
            assertEquals(1, phone.published.size)
            // a guest device never publishes
            val guest = Device(shared = false)
            guest.sync.relayAnswered()
            guest.sync.mark('c', "general", now + 99)
            delay(3_500)
            assertTrue(guest.published.isEmpty())
            guest.scope.cancel()
        } finally {
            phone.scope.cancel(); laptop.scope.cancel()
        }
    }
}
