package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The first account's place is given to the next one after it left: nothing of the one before is in it (the lead, 2026-12-26). */
class SlotReuseTest {
    @Test
    fun theNextAccountStartsEmpty() = runBlocking<Unit> {
        val vault = MemoryVault(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val on = Onboarding(vault, MemoryStore(), OkHttpClient(), scope)
        try {
            val a = on.demo("Ana")
            assertEquals("", a.slot)
            a.store.set("ui:last", "ana's")
            on.signOut(a, revoke = false)
            // left behind by a sign-out that was cut short, or by an earlier version
            val names = Slots.NAMES + listOf(SealedKeyStore.V_KEYS, SealedKeyStore.V_KEYS + ":notes", EncKeyStore.V_KEYS)
            for (n in names) vault.set(n, "ana's")
            val b = on.demo("Ben")
            assertEquals("", b.slot, "the same place")
            for (n in names) assertNull(vault.get(n), n)
            assertNull(b.store.get("ui:last"))
            b.stop()
        } finally { scope.cancel() }
    }
}
