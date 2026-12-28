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
 * connection; a group that wasn't IN the answer (just made, or the answer was cut) is asked for by name, with the others that wait.
 * What is kept from before says how a group was, not how it is: an event for a group that is written readable waits for this
 * ([Session.encWriteGroup]).
 */
internal class GroupsHere(
    private val scope: CoroutineScope,
    private val relay: () -> Relay?,
    /** Into the log, before a group counts as read; throws when the phone can't keep it. */
    private val keep: (List<Event>) -> Unit,
    /** Something was read that a write waited for. */
    private val go: () -> Unit,
    /** The groups something waits to be sent to. */
    private val waiting: () -> Collection<String> = { emptyList() },
    /** Made or changed from here just now: the relay may not have its settings yet. */
    private val justMade: (String) -> Boolean = { false },
    private val nowMs: () -> Long = { Relay.nowMs() },
) {
    /** READ: here. WAIT: not known yet, asked again. ABSENT: a complete answer about this very group was without it. */
    enum class Look { READ, WAIT, ABSENT }

    private val lock = Any()
    private var conn = 0
    /** Every group's settings were asked for on [conn]. */
    private var all = false
    private val read = HashSet<String>()
    /** Asked for by name on [conn], and the complete answer was without it: when. */
    private val absentAt = HashMap<String, Long>()
    private var asking: Deferred<Unit>? = null
    private var askingSince = 0L
    private var waited = false
    /** How long the last read of them all took (Diagnostics: the most a message written before the start waits more). */
    @Volatile var lastReadMs: Long? = null
        private set
    /** The most groups in one answer, and in one question by name (tests make them small). */
    @Volatile var limit = 1_000
    @Volatile var perQuestion = 100

    private fun id(author: String, group: String) = "$author:$group"

    private fun look(group: String, key: String?): Look {
        val r = relay()?.takeIf { it.isUp } ?: return Look.WAIT
        val absent = synchronized(lock) {
            if (conn != r.socketsMade) return Look.WAIT
            if (key != null && id(key, group) in read) return Look.READ
            absentAt[group]?.let { nowMs() - it < ABSENT_MS } == true
        }
        return if (absent && !justMade(group)) Look.ABSENT else Look.WAIT
    }

    /** GROUP's settings, signed by KEY: waits for a read, at most [WAIT_MS] after it began, so one that gets no answer holds up nothing else for long. */
    suspend fun has(group: String, key: String?): Look {
        repeat(2) { // (the read of all, then the one by name)
            look(group, key).let { if (it != Look.WAIT) return it }
            val job = ask(group, key) ?: return@repeat
            val left = synchronized(lock) { askingSince } + WAIT_MS - nowMs()
            if (left > 0 && relay()?.isUp == true) withTimeoutOrNull(left) { job.join() }
        }
        synchronized(lock) { waited = true }
        return look(group, key) // (it may have been read just before it was noted that something waits)
    }

    /** Starts what has to be read, unless something is being read: all of them, or GROUP by name. */
    fun ask(group: String? = null, key: String? = null): Deferred<Unit>? {
        val r = relay() ?: return null
        val again = if (group != null && justMade(group)) MADE_AGAIN_MS else ABSENT_MS
        synchronized(lock) {
            asking?.takeIf { it.isActive }?.let { return it }
            val whole = !(all && conn == r.socketsMade)
            if (!whole) {
                if (group == null || (key != null && id(key, group) in read)) return null
                if (absentAt[group]?.let { nowMs() - it < again } == true) return null
            }
            askingSince = nowMs()
            return scope.async(Dispatchers.Default) {
                try { read(r, if (whole) null else group) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* asked again at the next try */ }
            }.also { asking = it }
        }
    }

    private suspend fun read(r: Relay, group: String?) {
        r.connect(READ_MS)
        val at = r.socketsMade
        if (group == null) {
            val began = nowMs()
            val got = answer(r, at, Filters.of(kinds = listOf(39000), limit = limit)) ?: return
            keep(got)
            lastReadMs = nowMs() - began
            note(at, got, whole = true)
        }
        // what waits and wasn't in it is asked for by name, never taken as read
        val here = synchronized(lock) { read.mapTo(HashSet()) { it.substringAfter(':') } }
        val missing = (listOfNotNull(group) + waiting()).distinct().filter { it == group || it !in here }
        for (some in missing.chunked(perQuestion)) {
            val got = answer(r, at, Filters.of(kinds = listOf(39000), tags = mapOf("d" to some))) ?: return
            keep(got)
            val there = got.mapNotNull { it.tag("d") }
            synchronized(lock) { if (conn == at) for (g in some) if (g in there) absentAt.remove(g) else absentAt[g] = nowMs() }
            note(at, got)
        }
    }

    /** A complete answer, signed in, on connection AT; null: none. */
    private suspend fun answer(r: Relay, at: Int, f: JsonObject): List<Event>? = r.queryAuthed(listOf(f), READ_MS, tries = 1)?.takeIf { r.socketsMade == at }

    /** EVENTS arrived on connection AT and are in the log. */
    fun note(at: Int, events: List<Event>, whole: Boolean = false) {
        val ids = events.filter { it.kind == 39000 }.mapNotNull { e -> e.tag("d")?.let { id(e.pubkey, it) } }
        if (ids.isEmpty() && !whole) return
        val wake = synchronized(lock) {
            if (at < conn) return
            if (at > conn) { conn = at; all = false; read.clear(); absentAt.clear() }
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
        /** An answer without the group counts this long; then (Try again) it is asked for anew. */
        const val ABSENT_MS = 5_000L
        /** A group just made is asked for again this soon. */
        const val MADE_AGAIN_MS = 1_000L
        /** This long after its making or change went out a group counts as just made. */
        const val JUST_MADE_S = 120L
    }
}
