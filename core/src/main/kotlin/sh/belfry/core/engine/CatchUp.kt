package sh.belfry.core.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull

/**
 * How far one stream of events was read whole (MSG-115, the lead 2026-12-25: "Nothing is missed by a break"). It starts where the
 * last read that FINISHED ended, never at the newest event held here: a live event can come before older ones, and a read can
 * break off in the middle. One of these per stream, kept in the store.
 *
 * [top]: everything up to it was read, but for the [Gap]s below it. A read goes from the newest page down to its `since`, until an
 * EMPTY page: a relay cuts an answer at its own limit, so a short page says nothing. Several events can share a second: the next
 * page starts at that second again. A read that breaks off leaves its gap, and the next one goes on there (after what is newer).
 * No top yet: from the beginning, once.
 */
class CatchUp(private val overlap: Long, private val load: () -> String?, private val save: (String) -> Unit) {
    /** Still to read: from [until] (null: the newest) down to [since]. */
    data class Gap(val since: Long, val until: Long? = null)

    private val lock = Any()
    private var top: Long? = null
    private var gaps: List<Gap> = emptyList()
    /** Counts [reset]s: a read that was under way then says nothing any more. */
    private var round = 0

    init {
        val o = parseJsonOrNull(load() ?: "").obj()
        top = o?.get("top").long()
        gaps = o?.get("gaps").arr()?.mapNotNull { g -> g.obj()?.let { x -> x["since"].long()?.let { Gap(it, x["until"].long()) } } } ?: emptyList()
    }

    private fun keep() = save(buildJsonObject {
        top?.let { put("top", JsonPrimitive(it)) }
        put("gaps", JsonArray(gaps.map { g -> buildJsonObject { put("since", JsonPrimitive(g.since)); if (g.until != null) put("until", JsonPrimitive(g.until)) } }))
    }.toString())

    /** Where a live subscription starts so that nothing is left out between it and what was read; null: never read whole here. */
    fun since(): Long? = synchronized(lock) { top?.let { maxOf(0, it - overlap) } }

    /** Read whole, nothing left. */
    val whole: Boolean get() = synchronized(lock) { top != null && gaps.isEmpty() }

    /** The live subscription, asked from [since], answered whole (its end, signed in, not cut): NEWEST is the newest event it can have given. */
    fun answered(newest: Long) = synchronized(lock) {
        val t = top ?: return@synchronized
        if (newest > t) { top = newest; keep() }
    }

    fun reset() = synchronized(lock) { top = null; gaps = emptyList(); round++; keep() }

    /**
     * Reads what is missing. PAGE asks for the newest events from since to until (inclusive): the events, and whether the answer
     * is whole (the relay's own end, signed in); null: no answer. APPLY writes each page to the store before anything here moves; when it
     * throws, neither the mark nor the place in the history does. NOW caps a date from the
     * future. True: everything read; false: it broke off, the rest is kept for the next time.
     */
    suspend fun run(now: () -> Long, page: suspend (since: Long, until: Long?) -> Pair<List<Event>, Boolean>?, apply: suspend (List<Event>) -> Unit, pause: suspend () -> Unit = {}): Boolean {
        val mine = synchronized(lock) {
            val g = Gap(since() ?: 0)
            // a gap whose reading never started covers nothing yet: replaced, reaching as far down
            val rest = if (gaps.firstOrNull()?.until == null) gaps.drop(1) else gaps
            val since = if (gaps.isNotEmpty() && gaps.first().until == null) minOf(gaps.first().since, g.since) else g.since
            gaps = listOf(Gap(since)) + rest
            // too many breaks: the newest ones read again as one
            if (gaps.size > MAX_GAPS) gaps = listOf(Gap(gaps.take(gaps.size - MAX_GAPS + 1).minOf { it.since })) + gaps.drop(gaps.size - MAX_GAPS + 1)
            keep()
            round
        }
        val seen = HashSet<String>()
        var first = true
        while (true) {
            val g = synchronized(lock) { if (round != mine) return false; gaps.firstOrNull() } ?: return true
            if (!first) pause()
            first = false
            val (events, answered) = page(g.since, g.until) ?: return false
            if (events.isNotEmpty()) apply(events)
            if (!answered) return false // what came is kept, but where it stopped isn't known
            val fresh = events.count { seen.add(it.id) }
            synchronized(lock) {
                if (round != mine) return false
                if (g.until == null) top = maxOf(top ?: 0, minOf(events.maxOfOrNull { it.createdAt } ?: 0, now()))
                val oldest = events.minOfOrNull { it.createdAt }
                val until = when {
                    oldest == null -> null // an empty page: the end
                    fresh == 0 && oldest == g.until -> oldest - 1 // that second is read
                    else -> oldest
                }
                gaps = (if (until == null || until < g.since) emptyList() else listOf(Gap(g.since, until))) + gaps.drop(1)
                keep()
            }
        }
    }

    companion object { const val MAX_GAPS = 8 }
}
