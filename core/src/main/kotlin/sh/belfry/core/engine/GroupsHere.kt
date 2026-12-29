package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
 *
 * That a group was read lasts only while the live subscription it was read beside stands, answered: that one brings what changes.
 * With none (the relay ended it, or it was just asked again) a read serves only the send that asked for it. And nothing counts for
 * a group while settings of it came in that aren't kept yet, or that the phone couldn't keep.
 */
internal class GroupsHere(
    private val scope: CoroutineScope,
    private val relay: () -> Relay?,
    /** Into the log, before a group counts as read; throws when the phone can't keep it. Either way it says so here ([stored], [refused]). */
    private val keep: (List<Event>, Long) -> Unit,
    /** Something was read that a write waited for. */
    private val go: () -> Unit,
    /** The live subscription for every group's settings, as it was last asked; null: none ([Relay.asking]). */
    private val asking: () -> String?,
    /** The same, once it was answered and while it stands ([Relay.standing]). */
    private val standing: () -> String?,
    /** Every 39000 in the log. */
    private val kept: () -> List<Event>,
    /** The groups something waits to be sent to. */
    private val waiting: () -> Collection<String> = { emptyList() },
    /** Made or changed from here just now: the relay may not have its settings yet. */
    private val justMade: (String) -> Boolean = { false },
    private val nowMs: () -> Long = { Relay.nowMs() },
    /** The question's place in the order of what came and was asked ([RelayCopies.asking]). */
    private val number: () -> Long = { RelayCopies.EARLIER },
) {
    /** READ: here. WAIT: not known yet, asked again. ABSENT: a complete answer about this very group was without it. */
    enum class Look { READ, WAIT, ABSENT }

    /** A group was in an answer: beside which live subscription ([asking]), and when it was asked for ([order]). */
    private class Mark(val beside: String?, val asked: Long)

    private val lock = Any()
    private var conn = 0
    /** Every group's settings were asked for on [conn]. */
    private var all = false
    private val read = HashMap<String, Mark>()
    /** Counts questions and sends: which came first. */
    private var order = 0L
    /** Came in and aren't in the log yet: group → event ids. */
    private val arriving = HashMap<String, HashSet<String>>()
    /** The newest the phone couldn't keep, until it or a newer one is. */
    private val unkept = HashMap<String, Event>()
    /** Moves when [arriving] gets shorter. */
    private val settled = MutableStateFlow(0L)
    /** Asked for by name on [conn], and the complete answer was without it: when. */
    private val absentAt = HashMap<String, Long>()
    private var asked: Deferred<Unit>? = null
    private var askedSince = 0L
    private var waited = false
    /** How long the last read of them all took (Diagnostics: the most a message written before the start waits more). */
    @Volatile var lastReadMs: Long? = null
        private set
    /** The most groups in one answer, and in one question by name (tests make them small). */
    @Volatile var limit = 1_000
    @Volatile var perQuestion = 100

    private fun id(author: String, group: String) = "$author:$group"
    private fun id(e: Event): String? = e.tag("d")?.let { id(e.pubkey, it) }

    /** Under [lock]: it was read, for good while the live subscription stands, or by a question asked after SINCE. */
    private fun counts(id: String, since: Long): Boolean {
        if (id in arriving || id in unkept) return false
        val m = read[id] ?: return false
        return m.asked > since || (m.beside != null && m.beside == standing())
    }

    private fun look(group: String, key: String?, since: Long): Look {
        val r = relay()?.takeIf { it.isUp } ?: return Look.WAIT
        val absent = synchronized(lock) {
            if (conn != r.socketsMade) return Look.WAIT
            if (key != null && counts(id(key, group), since)) return Look.READ
            absentAt[group]?.let { nowMs() - it < ABSENT_MS } == true
        }
        return if (absent && !coming(group, key) && !justMade(group)) Look.ABSENT else Look.WAIT
    }

    /** Settings of GROUP came in that aren't in the log (yet): nothing is decided on the ones before. */
    fun coming(group: String, key: String?): Boolean = key != null && synchronized(lock) { id(key, group).let { it in arriving || it in unkept } }
    private fun onItsWay(group: String, key: String?): Boolean = key != null && synchronized(lock) { id(key, group) in arriving }

    /** GROUP's settings, signed by KEY: waits for a read, at most [WAIT_MS] after it began, so one that gets no answer holds up nothing else for long. */
    suspend fun has(group: String, key: String?): Look {
        val since = synchronized(lock) { ++order }
        repeat(3) { // (one under way since before, the read of all, then the one by name)
            look(group, key, since).let { if (it != Look.WAIT) return it }
            if (onItsWay(group, key)) { withTimeoutOrNull(WAIT_MS) { settled.first { !onItsWay(group, key) } }; return@repeat }
            val job = ask(group, key) ?: return@repeat
            val left = synchronized(lock) { askedSince } + WAIT_MS - nowMs()
            if (left > 0 && relay()?.isUp == true) withTimeoutOrNull(left) { job.join() }
        }
        synchronized(lock) { waited = true }
        return look(group, key, since) // (it may have been read just before it was noted that something waits)
    }

    /** Starts what has to be read, unless something is being read: all of them, or GROUP by name. */
    fun ask(group: String? = null, key: String? = null): Deferred<Unit>? {
        val r = relay() ?: return null
        val again = if (group != null && justMade(group)) MADE_AGAIN_MS else ABSENT_MS
        synchronized(lock) {
            asked?.takeIf { it.isActive }?.let { return it }
            val whole = !(all && conn == r.socketsMade)
            if (!whole) {
                if (group == null || (key != null && counts(id(key, group), order))) return null
                if (absentAt[group]?.let { nowMs() - it < again } == true) return null
            }
            askedSince = nowMs()
            return scope.async(Dispatchers.Default) {
                try { read(r, if (whole) null else group) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* asked again at the next try */ }
            }.also { asked = it }
        }
    }

    private suspend fun read(r: Relay, group: String?) {
        r.connect(READ_MS)
        val at = r.socketsMade
        val start = synchronized(lock) { order }
        if (group == null) {
            val began = nowMs()
            answer(r, at, Filters.of(kinds = listOf(39000), limit = limit), whole = true) ?: return
            lastReadMs = nowMs() - began
        }
        // what waits and wasn't in it is asked for by name, never taken as read
        val here = synchronized(lock) { read.keys.filter { counts(it, start) }.mapTo(HashSet()) { it.substringAfter(':') } }
        val missing = (listOfNotNull(group) + waiting()).distinct().filter { it == group || it !in here }
        for (some in missing.chunked(perQuestion)) {
            val there = answer(r, at, Filters.of(kinds = listOf(39000), tags = mapOf("d" to some))) ?: return
            synchronized(lock) { if (conn == at) for (g in some) if (g in there) absentAt.remove(g) else absentAt[g] = nowMs() }
        }
    }

    /** Asks F: the groups in a complete answer, signed in, on connection AT, once they are kept and count as read; null: no such answer. */
    private suspend fun answer(r: Relay, at: Int, f: JsonObject, whole: Boolean = false): Set<String>? {
        val (n, beside) = synchronized(lock) { ++order to asking() }
        val question = number()
        val got = r.queryAuthed(listOf(f), READ_MS, tries = 1)?.takeIf { r.socketsMade == at } ?: return null
        arrived(got)
        keep(got, question)
        note(at, got, Mark(beside, n), whole)
        return got.mapNotNullTo(HashSet()) { it.tag("d") }
    }

    /** EVENTS were the answer to a question on connection AT, and are in the log: those that are the newest kept of their group count. */
    private fun note(at: Int, events: List<Event>, mark: Mark, whole: Boolean) {
        val said = events.filter { it.kind == 39000 && id(it) != null }
        val newest = if (said.isEmpty()) emptyMap() else {
            val ids = said.mapTo(HashSet()) { id(it) }
            kept().filter { id(it) in ids }.groupBy { id(it) }.mapValues { (_, l) -> l.maxOf { it.createdAt }.let { t -> l.filter { it.createdAt == t } } }
        }
        // (of two of one second either may be the relay's: the group is private when one of them says so)
        val current = said.filter { e -> newest[id(e)].orEmpty().any { it.id == e.id } }
        val wake = synchronized(lock) {
            if (at < conn) return
            if (at > conn) { conn = at; all = false; read.clear(); absentAt.clear() }
            val ids = current.mapNotNull { id(it) }.filter { it !in unkept }
            for (i in ids) if ((read[i]?.asked ?: 0) < mark.asked) read[i] = mark
            if (whole) all = true
            (waited && (ids.isNotEmpty() || whole)).also { if (it) waited = false }
        }
        if (wake) go()
    }

    /** EVENTS came in from the relay; [stored], [refused] or [dropped] says what became of them. */
    fun arrived(events: List<Event>) = synchronized(lock) {
        for (e in events) if (e.kind == 39000) id(e)?.let { arriving.getOrPut(it) { HashSet() }.add(e.id) }
    }

    /** EVENTS are in the log. */
    fun stored(events: List<Event>) = done(events) { i, e -> unkept[i]?.let { if (it.id == e.id || it.createdAt < e.createdAt) unkept.remove(i) } }

    /** The phone couldn't keep EVENTS: what was read before counts no more for their groups. */
    fun refused(events: List<Event>) {
        val metas = events.filter { it.kind == 39000 }
        if (metas.isEmpty()) return
        val ids = kept().mapTo(HashSet()) { it.id }
        done(metas, wakes = false) { i, e -> if (e.id !in ids && (unkept[i]?.createdAt ?: 0) <= e.createdAt) unkept[i] = e }
    }

    /** E was not what it says. */
    fun dropped(e: Event) = done(listOf(e)) { _, _ -> }

    private fun done(events: List<Event>, wakes: Boolean = true, each: (String, Event) -> Unit) {
        val wake = synchronized(lock) {
            var some = false
            for (e in events) if (e.kind == 39000) {
                val i = id(e) ?: continue
                each(i, e)
                e.tag("d")?.let { absentAt.remove(it) }
                arriving[i]?.let { if (it.remove(e.id)) some = true; if (it.isEmpty()) arriving.remove(i) }
            }
            if (some) settled.value++
            (wakes && some && waited).also { if (it) waited = false }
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
