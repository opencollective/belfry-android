package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.belfry.core.receipts.Receipt
import sh.belfry.core.receipts.Receipts
import sh.belfry.core.store.Store

/**
 * When my receipts go out (receipts.md §2, §3): for one place (a group or a conversation) 3 s after the last change
 * ([debounceMs]), at most one per place every 10 s ([gapMs]), at most one place per second ([spacingMs]), and never a
 * receipt equal to (or behind) the last one this device sent there ([Receipts.movesForward]; kept in the [Store]
 * under [storeKey] across restarts). [make] gives the values to send at that moment (null: nothing to send, the place
 * is held or over 100 people); [emit] queues it in the outbox (false: not sent, tried at the next change). A failure
 * is silent.
 */
class ReceiptWriter(
    private val store: Store,
    private val scope: CoroutineScope,
    private val storeKey: String,
    private val make: suspend (place: String) -> Receipt?,
    private val emit: suspend (place: String, r: Receipt) -> Boolean,
) {
    @Volatile var debounceMs = 3_000L
    @Volatile var gapMs = 10_000L
    @Volatile var spacingMs = 1_000L

    private val lock = Any()
    private val timers = HashMap<String, Job>()
    private val lastAt = HashMap<String, Long>()
    private val sent = HashMap<String, Receipt>()
    private val one = Mutex()
    @Volatile private var lastAny = 0L

    init {
        sent.putAll(ReceiptBook.parse(store.get(storeKey) ?: "").mapValues { it.value[ME]?.receipt }.filterValues { it != null }.mapValues { it.value!! })
    }

    /** What this device last sent in PLACE. */
    fun lastSent(place: String): Receipt? = synchronized(lock) { sent[place] }

    /** Something moved in PLACE: a write is considered after the debounce. */
    fun changed(place: String) {
        synchronized(lock) {
            timers.remove(place)?.cancel()
            timers[place] = scope.launch(Dispatchers.Default) {
                try {
                    delay(debounceMs)
                    val wait = (synchronized(lock) { lastAt[place] } ?: 0L) + gapMs - System.currentTimeMillis()
                    if (wait > 0) delay(wait)
                    one.withLock {
                        val gap = lastAny + spacingMs - System.currentTimeMillis()
                        if (gap > 0) delay(gap)
                        writeNow(place)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // silent (receipts.md §2): the next change tries again
                }
            }
        }
    }

    private suspend fun writeNow(place: String) {
        val now = make(place) ?: return
        if (!Receipts.movesForward(lastSent(place), now)) return
        if (!emit(place, now)) return
        val t = System.currentTimeMillis()
        lastAny = t
        synchronized(lock) { sent[place] = now; lastAt[place] = t; save() }
    }

    private fun save() {
        val all = sent.mapValues { (_, r) -> mapOf(ME to sh.belfry.core.receipts.Seen(r, 0)) }
        try { store.set(storeKey, ReceiptBook.serialize(all)) } catch (e: Exception) { }
    }

    fun stop() = synchronized(lock) { timers.values.forEach { it.cancel() }; timers.clear() }

    private companion object { const val ME = "me" }
}
