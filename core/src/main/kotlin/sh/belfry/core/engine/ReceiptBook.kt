package sh.belfry.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.receipts.ReadValue
import sh.belfry.core.receipts.Receipt
import sh.belfry.core.receipts.Seen
import sh.belfry.core.store.Store

/**
 * Every receipt this device has seen (receipts.md §2, §3), per place and author, the highest values ever seen ("up
 * to": a racing device's lower copy is never a step back), kept in the [Store] across restarts. A place is
 * `g:<group id>` (38576, or a private group's 8576) or `d:<conversation>` (an 8576 in a people conversation). Who
 * counts is decided where it is read (members, agents, reading guests), never here.
 */
class ReceiptBook(private val store: Store) {
    private val lock = Any()
    private val _state = MutableStateFlow<Map<String, Map<String, Seen>>>(emptyMap())
    val state: StateFlow<Map<String, Map<String, Seen>>> get() = _state

    init {
        _state.value = try { parse(store.get(K_BOOK) ?: "") } catch (e: Exception) { emptyMap() }
    }

    /** A copy R by AUTHOR in PLACE, created at CREATED. */
    fun take(place: String, author: String, r: Receipt, created: Long) = takeAll(listOf(Taken(place, author, r, created)))

    data class Taken(val place: String, val author: String, val receipt: Receipt, val created: Long)

    fun takeAll(list: List<Taken>) {
        if (list.isEmpty()) return
        val next = synchronized(lock) {
            val all = LinkedHashMap(_state.value)
            var changed = false
            for (t in list) {
                val inPlace = LinkedHashMap(all[t.place].orEmpty())
                val had = inPlace[t.author]
                val n = had?.with(t.receipt, t.created) ?: Seen.first(t.receipt, t.created)
                if (n != had) { inPlace[t.author] = n; all.remove(t.place); all[t.place] = inPlace; changed = true }
            }
            while (all.size > MAX_PLACES) all.remove(all.keys.first())
            if (!changed) return
            _state.value = all
            all
        }
        try { store.set(K_BOOK, serialize(next)) } catch (e: Exception) { /* kept in memory */ }
    }

    fun of(place: String): Map<String, Seen> = _state.value[place].orEmpty()

    companion object {
        const val K_BOOK = "receipts-seen"
        const val MAX_PLACES = 400

        fun group(id: String) = "g:$id"
        fun conv(conv: String) = "d:$conv"

        private fun receiptJson(r: Receipt): JsonObject = buildJsonObject {
            put("d", JsonPrimitive(r.delivered))
            put("r", if (r.readOff) JsonPrimitive("off") else JsonPrimitive(r.readAt))
            put("t", buildJsonObject { for ((k, v) in r.threads) put(k, JsonPrimitive(v)) })
        }

        private fun steps(l: List<Pair<Long, Long>>): JsonArray = buildJsonArray { for ((a, b) in l) add(buildJsonArray { add(JsonPrimitive(a)); add(JsonPrimitive(b)) }) }

        fun serialize(all: Map<String, Map<String, Seen>>): String = buildJsonObject {
            for ((place, m) in all) put(place, buildJsonObject {
                for ((author, s) in m) put(author, buildJsonObject {
                    put("r", receiptJson(s.receipt)); put("at", JsonPrimitive(s.newestAt))
                    put("ds", steps(s.deliveredSteps)); put("rs", steps(s.readSteps))
                    put("ts", buildJsonObject { for ((k, v) in s.threadSteps) put(k, steps(v)) })
                })
            })
        }.toString()

        private fun readSteps(a: JsonArray?): List<Pair<Long, Long>> = a?.mapNotNull { p -> p.arr()?.let { (it.getOrNull(0).long() ?: return@mapNotNull null) to (it.getOrNull(1).long() ?: 0) } } ?: emptyList()

        fun parse(text: String): Map<String, Map<String, Seen>> {
            val o = parseJsonOrNull(text).obj() ?: return emptyMap()
            val out = LinkedHashMap<String, Map<String, Seen>>()
            for ((place, v) in o) {
                val m = LinkedHashMap<String, Seen>()
                for ((author, sv) in v.obj() ?: continue) {
                    val so = sv.obj() ?: continue
                    val ro = so["r"].obj() ?: continue
                    val read = if (ro.s("r") == "off") ReadValue.Off else ReadValue.At(ro["r"].long() ?: 0)
                    val threads = ro["t"].obj()?.mapNotNull { (k, x) -> x.long()?.let { k to it } }?.toMap() ?: emptyMap()
                    m[author] = Seen(
                        Receipt(ro["d"].long() ?: 0, read, threads), so["at"].long() ?: 0,
                        readSteps(so["ds"].arr()), readSteps(so["rs"].arr()),
                        so["ts"].obj()?.mapValues { readSteps(it.value.arr()) } ?: emptyMap(),
                    )
                }
                out[place] = m
            }
            return out
        }
    }
}
