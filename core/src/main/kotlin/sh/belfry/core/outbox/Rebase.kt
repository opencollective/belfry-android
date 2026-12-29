package sh.belfry.core.outbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.model.OneShape
import sh.belfry.core.model.World
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull

/**
 * What is replaced whole (my profile, my pins and settings, the channels' order, a channel's web settings; the web's rebase.ts,
 * vectors/save.json: change both together). A write says what it was changed FROM ([OutboxItem.base], what the screen showed), and only
 * what differs goes on the newest copy its relay has, read right before it is signed. Every other field stays, known to the app or not.
 * Somebody changed the same field meanwhile: nothing is saved, and the person is asked.
 */
object Rebase {
    private val NONE = JsonObject(emptyMap())
    /** A form's own first value, not a choice: it gives way to what is there. */
    private val FIRST = mapOf("share" to JsonPrimitive("city"))
    private const val PEOPLE = "outside_people"
    /** My pins' list (`belfry:pins`): only I write it and nobody is asked, so of what was pinned elsewhere nothing goes. */
    private const val PINS = "c"

    /**
     * The fields I changed (BASE → NEW) that aren't in CURRENT as I want them; what the app only filled in gives way. BASE null (queued by an
     * earlier build): what stands in NEW counts as changed, what is absent is no deletion.
     */
    private fun mine(base: JsonObject, new: JsonObject, current: JsonObject, fills: Collection<String>): List<String> = (base.keys + new.keys).filter { k ->
        val b = base[k]; val n = new[k]; val c = current[k]
        !same(b, n) && !same(c, n) && !(b == null && c != null && (k in fills || (k in FIRST && FIRST[k] == n))) &&
            // (when it was public: somebody opened or closed it just as I did)
            !(k == "periods" && !same(b, c) && same(new["visibility"], current["visibility"]))
    }

    /** Of these, the ones somebody else changed too: the person is asked. */
    fun clashes(base: String?, new: String, current: String?, fills: Collection<String> = emptyList()): List<String> {
        if (current == null) return emptyList()
        val b = fields(base); val c = fields(current)
        return mine(b, fields(new), c, fills).filter { it != PEOPLE && !same(b[it], c[it]) }
    }

    /** The content to write (CURRENT null: there is none, NEW goes as it is). Null: something clashes. ANYWAY: the person said that theirs goes over it. */
    fun content(base: String?, new: String, current: String?, fills: Collection<String> = emptyList(), anyway: Boolean = false): String? = when {
        current == null -> new
        !anyway && clashes(base, new, current, fills).isNotEmpty() -> null
        else -> over(fields(base), fields(new), fields(current), fills).toString()
    }

    /** What I changed (BASE → NEW) over CURRENT, nobody asked. */
    fun over(base: JsonObject, new: JsonObject, current: JsonObject, fills: Collection<String> = emptyList()): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(current)
        for (k in mine(base, new, current, fills)) {
            val n = new[k]
            when {
                k == PEOPLE -> out[k] = people(base[k].obj() ?: NONE, n.obj() ?: NONE, out[k].obj() ?: NONE)
                k == PINS && n is JsonArray -> out[k] = JsonArray(pins((base[k] as? JsonArray).orEmpty(), n, (out[k] as? JsonArray).orEmpty()))
                n == null -> out.remove(k)
                else -> out[k] = n // a value, a list or a place: its parts belong together
            }
        }
        return JsonObject(out)
    }

    /** What I pinned (BASE → NEW) is added to CURRENT, what I took away leaves it. */
    fun <T> pins(base: List<T>, new: List<T>, current: List<T>): List<T> =
        if (current == base) new else (current.filter { it in new || it !in base } + new.filter { it !in base }).distinct()

    /** Whom I let write to me from outside: person by person, the later decision (`at`) stands. */
    private fun people(base: JsonObject, new: JsonObject, current: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(current)
        for ((p, n) in new) {
            val there = out[p].obj() ?: NONE
            if (base[p] != n && !((there["at"].long() ?: 0) > (n.obj()?.get("at").long() ?: 0))) out[p] = JsonObject(there + (n.obj() ?: NONE))
        }
        return JsonObject(out)
    }

    /** NEWER, made while OLDER, a change of the same event, stood refused (it still shows): the two are one change, from what was there before. */
    fun joined(older: OutboxItem, newer: OutboxItem): OutboxItem {
        val from = fields(newer.base); val shown = JsonObject(from + fields(older.content))
        return newer.copy(content = over(from, fields(newer.content), shown).toString(), base = JsonObject(from + fields(older.base)).toString(), fills = (older.fills + newer.fills).distinct())
    }

    /** The tags of a write (MINE) put on a copy with the tags CURRENT: those whose name it doesn't set are kept. */
    fun tags(mine: List<Tag>, current: List<Tag>): List<Tag> = mine + current.filter { t -> mine.none { it.firstOrNull() == t.firstOrNull() } }

    /** The relays refuse what is dated further ahead than this (seconds). */
    const val AHEAD_S = 300L

    /** The date of a change made at CHANGE that replaces a copy dated CURRENT (null: none): later than that copy. Null: the relay would refuse that date now, it waits. */
    fun date(change: Long, current: Long?, now: Long): Long? = maxOf(change, (current ?: (change - 1)) + 1).takeIf { it <= now + AHEAD_S }

    /** CONTENT's fields; none when it is no object. */
    fun fields(content: String?): JsonObject = parseJsonOrNull(content ?: "").obj() ?: NONE

    /** The same value; nothing and empty are the same too. */
    private fun same(a: JsonElement?, b: JsonElement?): Boolean = a == b || (blank(a) && blank(b))

    private fun blank(x: JsonElement?): Boolean = when (x) {
        null, is JsonNull -> true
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

    /** Encrypted to myself: my pins and settings (an earlier build queued them encrypted already). Only I write them: my last word stands. */
    fun toMe(i: OutboxItem): Boolean = i.kind == 30078 && i.target == Target.MAIN && d(i) in TO_ME

    private val TO_ME = setOf(OneShape.PINS_D, "belfry:settings")
    private val WHOLE = TO_ME + setOf(World.PROFILE_D, World.ORDER_D)
}
