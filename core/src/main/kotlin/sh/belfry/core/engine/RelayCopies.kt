package sh.belfry.core.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.model.World
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.str

/**
 * What the groups relay itself says of a group (39000–39003): which copy counts when two have the same second. The relay keeps the one
 * it processed last, whatever its id. So its own answer decides, to a question sent after both copies were here; until then a copy that
 * came live is shown before one from an answer, and nothing is given away on it ([open]; [Enc3Groups.ready]). Of two 39000s the one
 * that says private always counts.
 *
 * Every copy stays in the log; which one was decided on is kept in SAVED, over a restart.
 */
internal class RelayCopies(private val saved: () -> String?, private val save: (String) -> Unit) {
    private class Copy(val event: Event, var came: Long, var live: Boolean, var asked: Long)
    private class Slot(val at: Long) { val copies = LinkedHashMap<String, Copy>(); var decided: String? = null }

    private val slots = HashMap<String, Slot>()
    /** Counts what came and what was asked: which was first. */
    private var order = 0L

    /** Before a question goes out: its place in the order. */
    fun asking(): Long = synchronized(this) { ++order }

    /** The log as it was kept: which copy came last isn't known any more, only what was decided. */
    fun load(events: List<Event>) = synchronized(this) {
        for (e in events) if (e.kind in KINDS) put(e, EARLIER)
        val was = parseJsonOrNull(saved() ?: "").obj() ?: return@synchronized
        for ((k, v) in was) {
            val ids = v.arr()?.mapNotNull { it.str() } ?: continue
            val s = slots[k] ?: continue
            if (ids.isNotEmpty() && s.copies.keys == ids.toSet()) s.decided = ids.first()
        }
    }

    /**
     * EVENTS are in the log now, and came [LIVE], or as the answer to the question that was number ASKED ([asking]; [EARLIER]: not known
     * which). One that is here already and is given again counts too. True: another copy counts now, or one more is to be decided on.
     */
    fun came(events: List<Event>, asked: Long): Boolean = synchronized(this) {
        var moved = false; var keep = false
        for (e in events) if (e.kind in KINDS) {
            val k = World.replaceKey(e) ?: continue
            val was = winner(slots[k]); val waited = open(slots[k]); val had = slots[k]?.decided
            put(e, asked)
            val s = slots[k]
            if (winner(s) != was || open(s) != waited) moved = true
            if (s?.decided != had) keep = true
        }
        if (keep) try { save(json()) } catch (e: Exception) { /* asked again after the next start */ }
        moved
    }

    private fun put(e: Event, asked: Long) {
        val k = World.replaceKey(e) ?: return
        var s = slots[k]
        if (s != null && e.createdAt < s.at) return
        if (s == null || e.createdAt > s.at) { s = Slot(e.createdAt); slots[k] = s }
        val c = s.copies[e.id]
        if (c == null) { s.copies[e.id] = Copy(e, ++order, asked == LIVE, maxOf(asked, 0)); s.decided = null }
        else if (asked == LIVE) { c.came = ++order; c.live = true }
        else c.asked = maxOf(c.asked, asked)
        if (s.copies.size > 1 && asked > 0 && s.copies.values.all { it.came < asked }) s.decided = e.id
    }

    private fun open(s: Slot?): Boolean = s != null && s.copies.size > 1 && s.decided == null

    private fun winner(s: Slot?): String? {
        if (s == null) return null
        val all = s.copies.values
        val of = if (all.first().event.kind == 39000) all.filter { World.saysPrivate(it.event) }.ifEmpty { all.toList() } else all.toList()
        return (of.firstOrNull { it.event.id == s.decided }
            ?: of.filter { it.live }.maxByOrNull { it.came }
            ?: of.maxWith(compareBy<Copy> { it.asked }.thenBy { it.came })).event.id
    }

    /** Where two have the same second: [World.replaceKey] → the id that counts. */
    fun winners(): Map<String, String> = synchronized(this) { slots.filterValues { it.copies.size > 1 }.mapValues { (_, s) -> winner(s)!! } }

    /** Not decided yet, of KEY's own (the groups relay's): group → the ids here. */
    fun undecided(key: String): Map<String, Set<String>> = synchronized(this) {
        val out = HashMap<String, Set<String>>()
        for (s in slots.values) if (open(s)) {
            val e = s.copies.values.first().event
            if (e.pubkey == key) e.tag("d")?.let { d -> out[d] = out[d].orEmpty() + s.copies.keys }
        }
        out
    }

    /** Two member lists of H by KEY with the same second, and the relay hasn't said which. */
    fun membersOpen(h: String, key: String): Boolean = synchronized(this) { open(slots["39002:$key:$h"]) }

    private fun json(): String = JsonObject(slots.filterValues { it.copies.size > 1 && it.decided != null }.mapValues { (_, s) ->
        JsonArray((listOf(s.decided!!) + (s.copies.keys - s.decided!!)).map { JsonPrimitive(it) })
    }).toString()

    companion object {
        val KINDS = 39000..39003
        /** Pushed by a subscription. */
        const val LIVE = -1L
        /** From a question, or from before: which one isn't known, so it decides nothing. */
        const val EARLIER = 0L
    }
}
