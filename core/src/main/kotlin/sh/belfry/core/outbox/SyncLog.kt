package sh.belfry.core.outbox

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s

/**
 * UI-75 (Local first): the log of what this app sent and received, with each one's sync state, for the log screen in
 * About / Diagnostics. Plain words only ([SyncWords]): never a message's text, a key, an address or a link. Sent items
 * are recorded by their outbox id (Try again / Cancel act on that id); what arrived is counted per batch, batches close
 * together merged into one record.
 */
enum class SyncState(val key: String) {
    /** In the outbox, not sent yet. */
    WAITING("waiting"),
    /** Tried, not out yet: tried again later. */
    RETRYING("retrying"),
    /** The relay took it. */
    SENT("sent"),
    /** The belfry answered yes (a call). */
    CONFIRMED("confirmed"),
    /** Refused for good: it waits for Try again or Cancel. */
    REFUSED("refused"),
    /** Given up without asking (a change older than a day, a receipt out of tries). */
    DROPPED("dropped"),
    /** Cancelled by the person. */
    CANCELLED("cancelled"),
    /** Events that arrived. */
    RECEIVED("received");

    companion object {
        fun of(key: String?): SyncState? = entries.firstOrNull { it.key == key }
    }
}

data class SyncRecord(
    /** The outbox item's local id; `in:<time>` for what arrived. */
    val id: String,
    /** What it is, in plain words ("A message", "Your username", "12 events: 9 messages, 3 reactions"). */
    val what: String,
    val sent: Boolean,
    /** When it was first recorded and last changed (seconds). */
    val at: Long,
    val updated: Long,
    val state: SyncState,
    val tries: Int = 0,
    /** Why it is not out, in plain words; null when nothing needs saying. */
    val reason: String? = null,
    /** Events counted (received records). */
    val count: Int = 0,
) {
    /** Try again and Cancel make sense: it is still in the outbox. */
    val open: Boolean get() = sent && (state == SyncState.WAITING || state == SyncState.RETRYING || state == SyncState.REFUSED)
}

class SyncLog(stored: String?, private val save: (String) -> Unit, private val max: Int = MAX) {
    private val lock = Any()
    private val _records = MutableStateFlow(parse(stored))
    /** Newest first. */
    val records: StateFlow<List<SyncRecord>> = _records
    @Volatile private var dirty = false
    @Volatile private var savedAt = 0L

    private fun put(r: SyncRecord) = synchronized(lock) {
        val list = _records.value
        val i = list.indexOfFirst { it.id == r.id }
        val next = if (i >= 0) listOf(r) + list.filterIndexed { j, _ -> j != i } else listOf(r) + list
        _records.value = next.take(max)
        dirty = true
    }

    private fun get(id: String): SyncRecord? = _records.value.firstOrNull { it.id == id }

    /** A new item in the outbox (receipts are silent: never recorded, receipts.md §3). */
    fun waiting(item: OutboxItem, now: Long) {
        if (item.isReceipt || get(item.localId) != null) return
        put(SyncRecord(item.localId, SyncWords.of(item), true, now, now, SyncState.WAITING, item.tries))
    }

    /** Out: the relay took it, or the belfry said yes. */
    fun sent(item: OutboxItem, now: Long) = moved(item, now, if (item.target == Target.API) SyncState.CONFIRMED else SyncState.SENT, null)

    fun retrying(item: OutboxItem, error: String?, now: Long) = moved(item, now, SyncState.RETRYING, SyncWords.reason(error, item.kind))

    fun refused(item: OutboxItem, error: String?, now: Long) = moved(item, now, SyncState.REFUSED, SyncWords.reason(error, item.kind))

    fun dropped(item: OutboxItem, why: String, now: Long) = moved(item, now, SyncState.DROPPED, why)

    fun cancelled(item: OutboxItem, now: Long) = moved(item, now, SyncState.CANCELLED, null)

    private fun moved(item: OutboxItem, now: Long, state: SyncState, reason: String?) {
        if (item.isReceipt) return
        val old = get(item.localId)
        put(SyncRecord(item.localId, old?.what ?: SyncWords.of(item), true, old?.at ?: now, now, state, maxOf(item.tries, old?.tries ?: 0), reason))
    }

    /** EVENTS arrived; a batch within [MERGE_S] of the last received record is counted into it. */
    fun received(events: List<Event>, now: Long) {
        if (events.isEmpty()) return
        synchronized(lock) {
            val last = _records.value.firstOrNull()
            val merge = last != null && last.state == SyncState.RECEIVED && now - last.updated <= MERGE_S
            val counts = HashMap<String, Int>()
            if (merge) for ((k, v) in SyncWords.countsIn(last!!.what)) counts[k] = v
            for (e in events) SyncWords.kindWord(e.kind)?.let { counts[it] = (counts[it] ?: 0) + 1 }
            val total = (if (merge) last!!.count else 0) + events.size
            val id = if (merge) last!!.id else "in:$now:${_records.value.size}"
            put(SyncRecord(id, SyncWords.batch(total, counts), false, if (merge) last!!.at else now, now, SyncState.RECEIVED, count = total))
        }
    }

    /** Saved at most every [SAVE_S] seconds (and when FORCE): a busy relay never writes on each event. */
    fun saveIfDue(now: Long, force: Boolean = false) {
        if (!dirty || (!force && now - savedAt < SAVE_S)) return
        dirty = false
        savedAt = now
        save(toJson(_records.value))
    }

    companion object {
        const val MAX = 500
        const val MERGE_S = 10L
        const val SAVE_S = 5L

        fun toJson(list: List<SyncRecord>): String = JsonArray(list.map { r ->
            buildJsonObject {
                put("id", JsonPrimitive(r.id)); put("what", JsonPrimitive(r.what)); put("out", JsonPrimitive(r.sent))
                put("at", JsonPrimitive(r.at)); put("updated", JsonPrimitive(r.updated)); put("state", JsonPrimitive(r.state.key))
                put("tries", JsonPrimitive(r.tries)); put("reason", r.reason?.let { JsonPrimitive(it) } ?: JsonNull); put("count", JsonPrimitive(r.count))
            }
        }).toString()

        fun parse(stored: String?): List<SyncRecord> = parseJsonOrNull(stored ?: "").arr()?.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val id = o.s("id") ?: return@mapNotNull null
            val state = SyncState.of(o.s("state")) ?: return@mapNotNull null
            SyncRecord(
                id, (o.s("what") ?: "").take(200), (o["out"] as? JsonPrimitive)?.content == "true", o["at"].long() ?: 0, o["updated"].long() ?: 0,
                state, o["tries"].int() ?: 0, o.s("reason")?.take(200), o["count"].int() ?: 0,
            )
        }?.take(MAX) ?: emptyList()
    }
}

/** Every word of the log (UI-75): what an item is, why it is not out, what arrived. Never content. */
object SyncWords {
    private val CALLS = mapOf(
        "/username" to "Your username",
        "/mail-alias" to "A channel’s e-mail address",
        "/group-roles" to "Someone’s role in a group",
        "/group-meta" to "A group’s settings",
        Outbox.DECIDE_APPLICATION to "An answer to a request to join",
        Outbox.DECIDE_AGENT to "An answer to an agent’s request",
        Outbox.DECIDE_GROUP to "An answer to a request to join a group",
    )

    fun of(item: OutboxItem): String = when {
        item.target == Target.API -> CALLS[item.path] ?: "A change on the belfry"
        item.dm != null -> if (item.dm.startsWith("mail:") || item.tags.any { it.firstOrNull() == "email" }) "An e-mail" else "A private message"
        else -> kindWord(item.kind)?.removeSuffix("s")?.let { w -> (if (w.first() in "aeiou") "An " else "A ") + w } ?: "A change"
    }

    /** The word for a kind, plural ("messages"), or null for kinds people don't need to see. */
    fun kindWord(kind: Int): String? = when (kind) {
        9, 11, 1111, 1 -> "messages"
        7 -> "reactions"
        0 -> "profiles"
        5 -> "deletions"
        1059, 8572 -> "private messages"
        1985 -> "labels"
        30078 -> "settings"
        2100, 2101, 2102, 2103 -> "to-dos"
        2110 -> "expenses"
        31922, 31923, 31925 -> "events"
        9000, 9001, 9002, 9007, 9008, 9021, 9022 -> "group changes"
        in 39000..39003 -> "group details"
        8571 -> "keys"
        38576, 8576 -> null
        else -> "other events"
    }

    /** "12 events: 9 messages, 3 reactions". */
    fun batch(total: Int, counts: Map<String, Int>): String {
        val head = if (total == 1) "1 event" else "$total events"
        val parts = counts.entries.filter { it.value > 0 }.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${if (it.value == 1) it.key.removeSuffix("s") else it.key}" }
        return if (parts.isEmpty()) head else "$head: $parts"
    }

    internal fun countsIn(what: String): Map<String, Int> {
        val tail = what.substringAfter(": ", "")
        if (tail.isEmpty()) return emptyMap()
        return tail.split(", ").mapNotNull { p ->
            val n = p.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
            p.substringAfter(' ').let { w -> if (n == 1) w + "s" else w } to n
        }.toMap()
    }

    /** Why it is not out, from the outbox's error (machine words) to plain words; never the relay's own text ([RelayRefusal]). */
    fun reason(error: String?, kind: Int? = null): String? {
        val e = error?.trim().orEmpty()
        if (e.isEmpty()) return null
        return when {
            e.startsWith("timeout: the signer") -> "The signer did not answer"
            e.startsWith("timeout:") || e == "connection closed" -> "No connection"
            e.startsWith("held:") -> "Waiting before it can be sent"
            e.startsWith("invalid: http") -> {
                val code = Outbox.refusalCode(e)
                if (code == "always_private") return sh.belfry.core.model.GroupJoin.STAYS
                val status = Regex("http (\\d{3})").find(e)?.groupValues?.get(1)
                "Refused by the belfry" + (code?.let { " ($it)" } ?: status?.let { " ($it)" } ?: "")
            }
            e.startsWith("http ") -> "The belfry could not answer (" + e.removePrefix("http ").take(3) + ")"
            // an event the relay refused: fixed words by its prefix, never its text (the lead, 2026-12-10)
            Regex("^[a-z-]+:").containsMatchIn(e) -> RelayRefusal.words(e, kind)
            else -> "Not sent"
        }
    }

    /** A set-to-a-state change queued over a day ago, dropped rather than sent. */
    const val TOO_OLD = "Older than a day: not sent, a newer change may exist"
}
