package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.net.Relay
import sh.belfry.core.nostr.Event
import sh.belfry.core.net.Filters

/**
 * Which groups' settings (39000) were read on the groups relay's connection as it is now, signed in. One read of them all per
 * connection; a group that isn't in it (just made, or the answer was cut) is asked for alone. What is kept from before says how a
 * group was, not how it is: an event for a group that is written readable waits for this ([Session.encWriteGroup]).
 */
internal class GroupsHere(
    private val scope: CoroutineScope,
    private val relay: () -> Relay?,
    /** Into the log, before a group counts as read; throws when the phone can't keep it. */
    private val keep: (List<Event>) -> Unit,
    /** Something was read that a write waited for. */
    private val go: () -> Unit,
    private val nowMs: () -> Long = { Relay.nowMs() },
) {
    private val lock = Any()
    private var conn = 0
    /** Every group's settings were asked for on [conn]. */
    private var all = false
    private val read = HashSet<String>()
    private val askedAloneAt = HashMap<String, Long>()
    private var asking: Deferred<Unit>? = null
    private var askingSince = 0L
    private var waited = false
    /** How long the last read of them all took, and when it began (Diagnostics; the added wait at a start). */
    @Volatile var lastReadMs: Long? = null
        private set

    private fun id(author: String, group: String) = "$author:$group"

    /** GROUP's settings, signed by KEY, were read on the connection that is up now. */
    private fun here(group: String, key: String?): Boolean {
        val r = relay()?.takeIf { it.isUp } ?: return false
        return synchronized(lock) { conn == r.socketsMade && key != null && id(key, group) in read }
    }

    /** As [here]; waits for a read under way, at most [WAIT_MS] after it began, so one that gets no answer holds up nothing else for long. */
    suspend fun has(group: String, key: String?): Boolean {
        if (here(group, key)) return true
        repeat(2) { // (a read of all under way, then the one for this group alone)
            val job = ask(group, key) ?: return@repeat
            val left = synchronized(lock) { askingSince } + WAIT_MS - nowMs()
            if (left > 0 && relay()?.isUp == true) withTimeoutOrNull(left) { job.join() }
            if (here(group, key)) return true
        }
        synchronized(lock) { waited = true }
        return here(group, key) // (read just before it was noted that something waits)
    }

    /** Starts what has to be read, unless it is being read: all of them, or GROUP alone. */
    fun ask(group: String? = null, key: String? = null): Deferred<Unit>? {
        val r = relay() ?: return null
        synchronized(lock) {
            asking?.takeIf { it.isActive }?.let { return it }
            val whole = !(all && conn == r.socketsMade)
            if (!whole) {
                if (group == null || (key != null && id(key, group) in read)) return null
                if (askedAloneAt[group]?.let { nowMs() - it < ALONE_AGAIN_MS } == true) return null
                askedAloneAt[group] = nowMs()
            }
            askingSince = nowMs()
            return scope.async(Dispatchers.Default) { try { read(r, if (whole) null else group) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* asked again at the next try */ } }.also { asking = it }
        }
    }

    private suspend fun read(r: Relay, group: String?) {
        r.connect(READ_MS)
        val at = r.socketsMade
        val began = nowMs()
        val f: JsonObject = if (group == null) Filters.of(kinds = listOf(39000), limit = LIMIT) else Filters.of(kinds = listOf(39000), tags = mapOf("d" to listOf(group)))
        val got = r.queryAuthed(listOf(f), READ_MS, tries = 1) ?: return
        if (r.socketsMade != at) return // (the answer came on another connection than the one it was asked on)
        keep(got)
        if (group == null) lastReadMs = nowMs() - began
        note(at, got, whole = group == null)
    }

    /** EVENTS arrived on connection AT and are in the log. */
    fun note(at: Int, events: List<Event>, whole: Boolean = false) {
        val ids = events.filter { it.kind == 39000 }.mapNotNull { e -> e.tag("d")?.let { id(e.pubkey, it) } }
        if (ids.isEmpty() && !whole) return
        val wake = synchronized(lock) {
            if (at < conn) return
            if (at > conn) { conn = at; all = false; read.clear(); askedAloneAt.clear() }
            read += ids
            if (whole) all = true
            waited.also { waited = false }
        }
        if (wake) go()
    }

    companion object {
        /** A write waits this long, counted from the read's start, before it goes back in line. */
        const val WAIT_MS = 2_000L
        const val READ_MS = 8_000L
        const val ALONE_AGAIN_MS = 5_000L
        const val LIMIT = 1_000
    }
}
