package sh.belfry.core.outbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.model.OneShape
import sh.belfry.core.model.World
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull

/**
 * What is replaced whole (my profile, my pins and settings, the channels' order, a channel's web settings; SPEC 19.107,
 * vectors/rebase.json, one rule for the three apps): a write says what it CHANGED against what this phone showed ([OutboxItem.base]),
 * and only that is put on the newest copy its relay has, read right before it goes. Every other field stays, known to the app or not.
 */
object Rebase {
    private val NONE = JsonObject(emptyMap())
    /** A form's own first value, not a choice: it gives way to what is there. */
    private val FIRST = mapOf("share" to JsonPrimitive("city"))
    private const val PEOPLE = "outside_people"
    private val NAMES = setOf("name", "display_name")

    /**
     * The content to write: BASE → NEW, done on CURRENT. CURRENT null: there is none, NEW goes as it is. BASE null (queued by an
     * earlier build): what stands in NEW counts as changed, what is absent is no deletion. FILLS: fields the app only filled in
     * where it saw none: they give way too.
     */
    fun content(base: String?, new: String, current: String?, fills: Collection<String> = emptyList()): String =
        if (current == null) new else merge(fields(base), fields(new), fields(current), fills).toString()

    fun merge(base: JsonObject, new: JsonObject, onto: JsonObject, fills: Collection<String> = emptyList()): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(onto)
        for (k in base.keys + new.keys) {
            val b = base[k]; val n = new[k]
            if (b == n) continue
            if (n == null) { out.remove(k); continue }
            // nothing was shown and nothing filled in: no change
            if (b == null && blank(n)) { if (k !in out) out[k] = n; continue }
            if (b == null && k in out && (k in fills || FIRST[k] == n)) continue
            val nl = names(n)
            out[k] = when {
                k == PEOPLE && n is JsonObject -> decisions(b as? JsonObject ?: NONE, n, out[k] as? JsonObject ?: NONE)
                nl != null && (b == null || names(b) != null) -> JsonArray(list(names(b).orEmpty(), nl, names(out[k]).orEmpty()).map { JsonPrimitive(it) })
                // entries added without seeing those that are there
                b == null && n is JsonArray && (out[k] as? JsonArray)?.isNotEmpty() == true -> JsonArray((out[k] as JsonArray) + n)
                else -> n // a value, a place included: its parts belong together
            }
        }
        return JsonObject(out)
    }

    /** The fields a change (BASE → NEW) is about: the same rule as [merge]. */
    private fun changed(base: JsonObject, new: JsonObject, fills: Collection<String> = emptyList()): Set<String> = (base.keys + new.keys).filterTo(HashSet()) { k ->
        val b = base[k]; val n = new[k]
        if (b == n) false else if (b != null || n == null) true else !blank(n) && k !in fills && FIRST[k] != n
    }

    /**
     * A newer change (NEWER_BASE → NEWER) went out: what is left of an OLDER one that still waits or was refused, as its new content;
     * null: nothing. A field the newer one is about is taken out of it. Of a list, what the newer one still holds stays added and what
     * it does not hold stays taken away; of `outside_people`, the others. A profile's two names are one field.
     */
    fun left(olderBase: JsonObject, older: JsonObject, newerBase: JsonObject, newer: JsonObject, fills: Collection<String> = emptyList()): JsonObject? {
        val out = LinkedHashMap<String, JsonElement>(older)
        fun set(m: MutableMap<String, JsonElement>, k: String, v: JsonElement?) { if (v == null) m.remove(k) else m[k] = v }
        for (k in changed(newerBase, newer, fills).let { if (it.any(NAMES::contains)) it + NAMES else it }) {
            val b = olderBase[k]; val o = older[k]
            val ol = names(o); val nl = names(newer[k])
            if (k == PEOPLE && o is JsonObject) {
                val was = b as? JsonObject ?: NONE
                val kept = LinkedHashMap<String, JsonElement>(o)
                for (p in changed(newerBase[k] as? JsonObject ?: NONE, newer[k] as? JsonObject ?: NONE)) set(kept, p, was[p])
                out[k] = JsonObject(kept)
            } else if (ol != null && nl != null && (b == null || names(b) != null)) {
                val was = names(b).orEmpty(); val seen = names(newerBase[k]).orEmpty()
                val next = was.filter { it in ol || it in nl } + ol.filter { it !in was && (it in nl || it !in seen) }
                out[k] = JsonArray(next.map { JsonPrimitive(it) })
            } else set(out, k, b)
        }
        return JsonObject(out).takeIf { changed(olderBase, it).isNotEmpty() }
    }

    /** What becomes of a write once its relay was asked what it has. */
    sealed interface Next {
        /** Done. */
        data object Out : Next
        /** Never arrived, and nothing newer did: written as the first time. */
        data object First : Next
        /** LEFT, what is left of the change, goes on what is there. */
        data class On(val left: JsonObject) : Next
        /** It can't be known whether it arrived: LEFT waits for the person ("Not sent"; Try again puts it on what is there). */
        data class NotSent(val left: JsonObject) : Next
    }

    /**
     * MINE (changed from BASE) was put on the copy ON and went out as event ID, dated AT. The relay was asked since, and its newest copy
     * is ANSWER (null: none). OK: it took it on this try; false: "duplicate:", "replaced:", or no answer. LATER: this is a later try
     * than the one that sent it. GIVEN: that very event was among what it gave. OWN: only I write and read it.
     * What changed there since ON is newer than this change and stands.
     */
    fun next(base: JsonObject, mine: JsonObject, on: JsonObject, id: String, at: Long, answer: Copy?, ok: Boolean, later: Boolean, given: Boolean, own: Boolean, fills: Collection<String> = emptyList()): Next {
        if (answer?.id == id || (later && given)) return Next.Out
        if (answer == null || answer.at < at) return if (ok) Next.Out else Next.First // (OK: it isn't readable yet)
        return rest(base, mine, on, answer.content, fills)?.let { if (later && !own) Next.NotSent(it) else Next.On(it) } ?: Next.Out
    }
    class Copy(val id: String, val at: Long, val content: JsonObject)

    /** What is left of BASE → MINE, put on ON before, now that NOW is there; null: nothing. */
    fun rest(base: JsonObject, mine: JsonObject, on: JsonObject, now: JsonObject, fills: Collection<String> = emptyList()): JsonObject? =
        left(base, mine, on, now)?.takeIf { merge(base, it, now, fills) != now }

    /** The tags of a write put on a copy with CURRENT: those whose name MINE doesn't set are kept. */
    fun tags(mine: List<List<String>>, current: List<List<String>>): List<List<String>> {
        val set = mine.mapNotNullTo(HashSet()) { it.firstOrNull() }
        return mine + current.filter { it.isNotEmpty() && it[0] !in set }
    }

    /** Person by person; a later decision (`at`) stands. What an entry holds beside is kept. */
    private fun decisions(base: JsonObject, new: JsonObject, onto: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(onto)
        for (k in base.keys + new.keys) {
            if (base[k] == new[k]) continue
            val n = new[k] as? JsonObject ?: run { out.remove(k); null } ?: continue
            val there = out[k] as? JsonObject ?: NONE
            val theirs = there["at"].long(); val mine = n["at"].long()
            if (theirs != null && mine != null && theirs > mine) continue
            out[k] = merge(base[k] as? JsonObject ?: NONE, n, there)
        }
        return JsonObject(out)
    }

    /** What was added, taken away and moved (BASE → NEW), done on ONTO: what came there meanwhile stays, what was taken away there stays away. */
    fun list(base: List<String>, new: List<String>, onto: List<String>): List<String> {
        if (onto == base) return new
        val was = base.toSet(); val now = new.toSet(); val there = onto.toSet()
        // of the entries both lists had: was one moved?
        if (base.filter { it in now } == new.filter { it in was }) {
            val out = onto.filterTo(ArrayList()) { it !in was || it in now }
            for (x in new) if (x !in was && x !in out) out.add(x)
            return out
        }
        val out = new.filterTo(ArrayList()) { it in there || it !in was }
        // what this phone did not know: behind the entry it stands behind there
        onto.forEachIndexed { i, x ->
            if (x !in was && x !in out) out.add(onto.subList(0, i).lastOrNull { it in out }?.let { out.indexOf(it) + 1 } ?: 0, x)
        }
        return out
    }

    /** The relays refuse what is dated further ahead than this (seconds). */
    const val AHEAD_S = 300L

    /** The date of a change made at CHANGE that replaces a copy dated CURRENT (null: none): later than that copy. Null: the relay would refuse that date now, it waits. */
    fun date(change: Long, current: Long?, now: Long): Long? = maxOf(change, (current ?: (change - 1)) + 1).takeIf { it <= now + AHEAD_S }

    /** CONTENT's fields; none when it is no object. */
    fun fields(content: String?): JsonObject = parseJsonOrNull(content ?: "").obj() ?: NONE

    /** A list of names (an empty one too); null: something else. */
    private fun names(x: JsonElement?): List<String>? = (x as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

    private fun blank(x: JsonElement): Boolean = when (x) {
        is JsonNull -> true
        is JsonPrimitive -> x.isString && x.content.isEmpty()
        is JsonArray -> x.isEmpty()
        is JsonObject -> x.isEmpty()
    }

    private fun d(i: OutboxItem): String? = i.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)

    /** ITEM replaces something whole: it says what it was changed from, or an earlier build queued it, which kept that nowhere. */
    fun isWhole(i: OutboxItem): Boolean = i.signed == null && i.target != Target.API && !i.byDevice &&
        (i.base != null || (i.target == Target.MAIN && (i.kind == 0 || (i.kind == 30078 && d(i) in WHOLE))))

    /** Two changes of the same event. */
    fun same(a: OutboxItem, b: OutboxItem): Boolean = a.target == b.target && a.kind == b.kind && d(a) == d(b)

    /** Encrypted to myself: my pins and settings (an earlier build queued them encrypted already). */
    fun toMe(i: OutboxItem): Boolean = i.kind == 30078 && i.target == Target.MAIN && d(i) in TO_ME

    private val TO_ME = setOf(OneShape.PINS_D, "belfry:settings")
    private val WHOLE = TO_ME + setOf(World.PROFILE_D, World.ORDER_D)
}
