package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.model.OneShape
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.SignerTimeout
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.str
import sh.belfry.core.outbox.Rebase
import sh.belfry.core.store.Store

/**
 * The channels I pinned for myself (docs/one-shape.md §1, SPEC 19.53): one kind 30078
 * `d=belfry:pins` per person on the community relay, its content NIP-44 v2 encrypted to myself,
 * `{"v":1,"c":[group ids]}`. What I pinned, took away or moved here since the relay's copy I last saw is put on every newer
 * copy that arrives, and on the newest one when it goes out ([sh.belfry.core.outbox.Rebase]). Published through the outbox once
 * the community relay has answered this session, and only when this device holds something newer
 * than the relay's copy. Guests, guest mode and the demo keep it on the device ([Host.shared] false).
 */
class PinSync(
    private val store: Store,
    private val me: String,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val host: Host,
) {
    interface Host {
        /** False: keep it on the device (guests, guest mode, the demo). */
        fun shared(): Boolean
        suspend fun decryptFromSelf(payload: String): String
        /**
         * Queues the kind 30078 for the community relay, created at least at [minCreatedAt], replacing an unsent earlier one.
         * CONTENT, changed from BASE, is encrypted to myself when it goes.
         */
        suspend fun publish(content: String, minCreatedAt: Long, base: String)
    }

    /** The list and when it was set (Unix seconds; 0 = never). */
    data class Pins(val c: List<String> = emptyList(), val at: Long = 0)

    private val lock = Any()
    private val _state: MutableStateFlow<Pins>
    /** My pins, in the order I pinned them. */
    val state: StateFlow<Pins> get() = _state

    // the relay's newest copy as far as this device knows (what it published counts too)
    private var remoteAt = 0L
    // the relay's newest copy I saw, and its date: what is here differs from it by what I changed
    private var base: List<String> = emptyList()
    private var baseAt = 0L
    @Volatile private var checked = false
    private val handled = HashSet<String>()
    private val backlog = ArrayList<Event>()
    private val busy = Mutex()
    private var timer: Job? = null
    @Volatile private var retryStep = 0

    init {
        val o = parseJsonOrNull(store.get(K_STATE) ?: "").obj()
        val local = if (o == null) Pins() else Pins(o["c"].arr()?.mapNotNull { it.str() }.orEmpty().distinct(), o["at"].long() ?: 0)
        remoteAt = store.get(K_REMOTE_AT)?.toLongOrNull() ?: 0
        // (an earlier build kept no base: what it published is taken for one, what it didn't is all added)
        baseAt = o?.get("base_at").long() ?: if (local.at <= remoteAt) local.at else 0
        base = o?.get("base").arr()?.mapNotNull { it.str() } ?: if (local.at <= remoteAt) local.c else emptyList()
        _state = MutableStateFlow(local)
    }

    /** Pins [channel] for me, or unpins it. */
    fun toggle(channel: String) {
        synchronized(lock) {
            val cur = _state.value
            set(Pins(OneShape.togglePin(cur.c, channel), maxOf(clock(), cur.at + 1, remoteAt + 1)))
        }
        schedule()
    }

    private fun set(p: Pins) {
        synchronized(lock) { _state.value = p }
        try {
            store.set(K_STATE, buildJsonObject {
                put("at", JsonPrimitive(p.at)); put("c", JsonArray(p.c.map { JsonPrimitive(it) }))
                put("base_at", JsonPrimitive(baseAt)); put("base", JsonArray(base.map { JsonPrimitive(it) }))
            }.toString())
        } catch (e: Exception) { /* a full disk: kept in memory */ }
    }

    /** Events that arrived: my `belfry:pins` events (exact `d`) wait for [process]. */
    fun offer(events: Collection<Event>) {
        var any = false
        synchronized(lock) {
            for (e in events) {
                if (e.kind != KIND || e.pubkey != me || e.tag("d") != OneShape.PINS_D || e.id in handled) continue
                if (backlog.none { it.id == e.id }) { backlog.add(e); any = true }
            }
        }
        if (any) scope.launch(Dispatchers.Default) { try { process() } catch (e: Exception) { /* next event or wake-up */ } }
    }

    /** Decrypts what waits; what I changed here is put on a copy newer than the last one seen. A signer that does not answer leaves the rest for later. */
    suspend fun process() = busy.withLock {
        val todo = synchronized(lock) { backlog.sortedBy { it.createdAt } }
        for (e in todo) {
            val got = try {
                parse(host.decryptFromSelf(e.content))
            } catch (x: SignerTimeout) {
                break
            } catch (x: Exception) {
                null // not readable: ignored
            }
            synchronized(lock) {
                handled.add(e.id); backlog.removeAll { it.id == e.id }
                if (got != null && e.createdAt > baseAt) {
                    val cur = _state.value
                    val unsent = cur.at > remoteAt
                    val next = if (cur.c == base) got else Rebase.pins(base, cur.c, got)
                    base = got; baseAt = e.createdAt
                    if (e.createdAt > remoteAt) { remoteAt = e.createdAt; saveRemote() }
                    set(Pins(next, maxOf(cur.at, if (unsent && next != got) e.createdAt + 1 else e.createdAt)))
                    if (next == got && _state.value.at > remoteAt) { remoteAt = _state.value.at; saveRemote() } // nothing of mine is left to say
                }
            }
        }
        schedule()
    }

    /** The community relay answered the subscription (EOSE): publishing may start. */
    fun relayAnswered() {
        if (checked) return
        checked = true
        scope.launch(Dispatchers.Default) {
            try { process() } catch (e: Exception) { }
            schedule()
        }
    }

    private fun needed(): Boolean = synchronized(lock) { _state.value.at > remoteAt }

    /** Back online / foreground: a pin change that is not in the outbox yet. */
    fun wake() {
        retryStep = 0
        schedule()
    }

    private fun schedule(delayMs: Long = DEBOUNCE_MS) {
        if (!checked || !host.shared() || !needed()) return
        synchronized(lock) {
            timer?.cancel()
            timer = scope.launch(Dispatchers.Default) {
                delay(delayMs)
                publishNow()
            }
        }
    }

    private suspend fun publishNow() {
        if (!checked || !host.shared() || !needed()) return
        val (p, was) = synchronized(lock) { _state.value to base }
        try { host.publish(OneShape.pinsContent(p.c), p.at, OneShape.pinsContent(was)) } catch (e: Exception) {
            schedule(minOf(30_000L, DEBOUNCE_MS * (1L shl minOf(retryStep++, 4))))
            return
        }
        retryStep = 0
        synchronized(lock) {
            if (p.at > remoteAt) { remoteAt = p.at; saveRemote() }
        }
    }

    private fun saveRemote() {
        try { store.set(K_REMOTE_AT, remoteAt.toString()) } catch (e: Exception) { }
    }

    companion object {
        const val KIND = 30078
        const val K_STATE = "pins"
        const val K_REMOTE_AT = "pins-remote-at"
        const val DEBOUNCE_MS = 1_500L

        /** `{"v":1,"c":[ids]}` → the ids (strings, first of each); null when it is not that shape. */
        fun parse(text: String): List<String>? {
            val o = parseJsonOrNull(text).obj() ?: return null
            val arr = o["c"] as? JsonArray ?: return null
            return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.distinct()
        }

        /** What the demo (or a test) keeps on the device. */
        fun localContent(c: List<String>, at: Long): String =
            buildJsonObject { put("at", JsonPrimitive(at)); put("c", JsonArray(c.map { JsonPrimitive(it) })) }.toString()
    }
}
