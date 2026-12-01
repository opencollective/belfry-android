package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.SignerTimeout
import sh.belfry.core.store.MemoryStore
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regression tests for the local-first, offline-retry, and sync fundamentals fixes.
 */
class FundamentalsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private suspend fun until(what: String, cond: () -> Boolean) {
        if (withTimeoutOrNull(5_000) { while (!cond()) delay(20); true } != true) fail("timed out waiting for: $what")
    }

    @Test
    fun pinSyncRetriesOfflineToggleOnWake() = runBlocking<Unit> {
        val signer = LocalSigner.random()
        val store = MemoryStore()
        var now = 1_700_000_000L
        var online = false
        val published = CopyOnWriteArrayList<String>()

        val sync = PinSync(store, signer.pubkey, { now }, scope, object : PinSync.Host {
            override fun shared(): Boolean = true
            override suspend fun encryptToSelf(text: String): String {
                if (!online) throw SignerTimeout("offline")
                return signer.nip44Encrypt(signer.pubkey, text)
            }
            override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(signer.pubkey, payload)
            override suspend fun publish(content: String, minCreatedAt: Long) {
                published.add(content)
            }
        })
        sync.relayAnswered()

        // Toggle pin while offline: immediate local state, initial publish attempt fails silently
        sync.toggle("garden")
        assertEquals(listOf("garden"), sync.state.value.c)
        delay(PinSync.DEBOUNCE_MS + 200)
        assertTrue(published.isEmpty(), "nothing published while offline")

        // Coming back online + wake() publishes the pending pin change
        online = true
        now += 10
        sync.wake()
        until("pin published after wake") { published.size == 1 }
        val decrypted = signer.nip44Decrypt(signer.pubkey, published.single())
        assertEquals(listOf("garden"), PinSync.parse(decrypted))
    }

    @Test
    fun receiptSettingsTogglesOfflineAndSyncsOnWake() = runBlocking<Unit> {
        val signer = LocalSigner.random()
        val store = MemoryStore()
        var online = false
        val published = CopyOnWriteArrayList<Pair<String, Long>>()

        val settings = ReceiptSettings(store, signer.pubkey, scope, object : ReceiptSettings.Host {
            override fun shared(): Boolean = true
            override suspend fun encryptToSelf(text: String): String {
                if (!online) throw SignerTimeout("offline")
                return signer.nip44Encrypt(signer.pubkey, text)
            }
            override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(signer.pubkey, payload)
            override suspend fun publish(content: String, minCreatedAt: Long) {
                published.add(content to minCreatedAt)
            }
        })

        // Toggling read receipts offline succeeds locally without throwing
        settings.set(false)
        assertFalse(settings.readReceipts.value)
        assertTrue(published.isEmpty(), "nothing published while offline")

        // Survives restart and still knows it hasn't synced remotely yet
        val reopened = ReceiptSettings(store, signer.pubkey, scope, object : ReceiptSettings.Host {
            override fun shared(): Boolean = true
            override suspend fun encryptToSelf(text: String): String {
                if (!online) throw SignerTimeout("offline")
                return signer.nip44Encrypt(signer.pubkey, text)
            }
            override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(signer.pubkey, payload)
            override suspend fun publish(content: String, minCreatedAt: Long) {
                published.add(content to minCreatedAt)
            }
        })
        assertFalse(reopened.readReceipts.value)

        // Back online: wake() encrypts and publishes the pending change
        online = true
        reopened.wake()
        until("settings published after wake") { published.size == 1 }
        val decrypted = signer.nip44Decrypt(signer.pubkey, published.single().first)
        assertTrue(decrypted.contains("\"read_receipts\":false"))
    }

    @Test
    fun storeSetAllWritesAllKeys() {
        val store = MemoryStore()
        store.setAll(mapOf("a" to "1", "b" to "2", "c" to "3"))
        assertEquals("1", store.get("a"))
        assertEquals("2", store.get("b"))
        assertEquals("3", store.get("c"))
    }
}
