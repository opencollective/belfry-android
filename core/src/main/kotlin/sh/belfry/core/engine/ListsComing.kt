package sh.belfry.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import sh.belfry.core.nostr.Event

/**
 * The groups' member lists (39002) that came in and aren't in the log yet, or that the phone couldn't keep: until then nothing is
 * decided on the list before (as [GroupsHere] does for the settings).
 */
internal class ListsComing(
    /** Ids of the lists in the log, of those given. */
    private val kept: (List<Event>) -> Set<String>,
    /** One that something waited for is there. */
    private val go: () -> Unit,
) {
    private val arriving = HashMap<String, HashSet<String>>()
    /** The newest the phone couldn't keep, until it or a newer one is. */
    private val unkept = HashMap<String, Event>()
    private var waited = false
    private val settled = MutableStateFlow(0L)

    private fun id(e: Event): String? = if (e.kind == 39002) e.tag("d")?.let { "${e.pubkey}:$it" } else null

    /** A list of H by KEY came in that isn't kept (yet). */
    fun open(h: String, key: String): Boolean = synchronized(this) { "$key:$h".let { it in arriving || it in unkept }.also { if (it) waited = true } }

    /** Waits, at most MS, for what is just being kept. */
    suspend fun wait(h: String, key: String, ms: Long) {
        fun busy() = synchronized(this) { "$key:$h" in arriving }
        if (busy()) withTimeoutOrNull(ms) { settled.first { !busy() } }
    }

    fun arrived(e: Event) = synchronized(this) { id(e)?.let { arriving.getOrPut(it) { HashSet() }.add(e.id) }; Unit }

    /** EVENTS are in the log. */
    fun stored(events: List<Event>) = done(events, wakes = true) { i, e -> unkept[i]?.let { if (it.id == e.id || it.createdAt < e.createdAt) unkept.remove(i) } }

    /** The phone couldn't keep EVENTS. */
    fun refused(events: List<Event>) {
        if (events.none { it.kind == 39002 }) return
        val here = kept(events)
        done(events, wakes = false) { i, e -> if (e.id !in here && (unkept[i]?.createdAt ?: 0L) <= e.createdAt) unkept[i] = e }
    }

    /** E was not what it says. */
    fun dropped(e: Event) = done(listOf(e), wakes = true) { _, _ -> }

    private fun done(events: List<Event>, wakes: Boolean, each: (String, Event) -> Unit) {
        val wake = synchronized(this) {
            var some = false
            for (e in events) {
                val i = id(e) ?: continue
                each(i, e)
                arriving[i]?.let { if (it.remove(e.id)) some = true; if (it.isEmpty()) arriving.remove(i) }
            }
            if (some) settled.value++
            (wakes && some && waited).also { if (it) waited = false }
        }
        if (wake) go()
    }
}
