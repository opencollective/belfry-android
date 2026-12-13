package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.dm.Outside
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.store.Store

/**
 * My settings kept across devices (receipts.md §5): one kind 30078, `["d", "belfry:settings"]`, its content NIP-44
 * encrypted to my own account through the signer, `{"v": 1, "read_receipts": true|false}`. Unknown keys are kept on
 * rewrite. Read receipts are on by default. Guests, guest mode and the demo keep the setting on the device only
 * ([Host.shared] false).
 */
class ReceiptSettings(private val store: Store, private val me: String, private val scope: CoroutineScope, private val host: Host) {
    interface Host {
        fun shared(): Boolean
        suspend fun encryptToSelf(text: String): String
        suspend fun decryptFromSelf(payload: String): String
        /** Queues the kind 30078 (d = [D]) created at least at MIN_CREATED_AT, replacing an unsent earlier one. */
        suspend fun publish(content: String, minCreatedAt: Long)
    }

    private val lock = Any()
    private val _readReceipts = MutableStateFlow(true)
    /** My read receipts (on by default). */
    val readReceipts: StateFlow<Boolean> get() = _readReceipts
    private var doc: JsonObject = JsonObject(emptyMap())
    private var docAt = 0L
    private var remoteAt = 0L
    private val handled = HashSet<String>()

    private val _outsidePeople = MutableStateFlow<Map<String, sh.belfry.core.dm.Outside.Entry>>(emptyMap())
    /**
     * What I decided about outside people (`outside_people`, MSG-99; vectors/outside-requests.json): accepted, deleted up to
     * a date, blocked. Kept in this same event so every device of mine shows the same.
     */
    val outsidePeople: StateFlow<Map<String, sh.belfry.core.dm.Outside.Entry>> get() = _outsidePeople
    /** Outside messages are on here (belfry.json): only then does an older copy of my settings still bring its decisions. */
    @Volatile var outsideOn: () -> Boolean = { false }

    init {
        parseJsonOrNull(store.get(K_DOC) ?: "").obj()?.let { o ->
            docAt = o["at"].long() ?: 0
            remoteAt = o["remote_at"].long() ?: docAt
            doc = o["doc"].obj() ?: JsonObject(emptyMap())
        }
        _readReceipts.value = read(doc)
        _outsidePeople.value = sh.belfry.core.dm.Outside.readPeople(doc[sh.belfry.core.dm.Outside.SETTINGS_KEY])
    }

    private fun read(d: JsonObject): Boolean = try { d["read_receipts"]?.jsonPrimitive?.booleanOrNull ?: true } catch (e: Exception) { true }

    /** Events that arrived: my newest `belfry:settings` is decrypted and taken when newer than what is here. */
    fun offer(events: Collection<Event>) {
        // an older copy changes nothing, except outside_people: merged per person (a device that wrote before it saw
        // another's choice must not undo it; the web's settings.ts). Only where outside messages are on.
        val older = outsideOn()
        val mine = synchronized(lock) { events.filter { it.kind == KIND && it.pubkey == me && it.tag("d") == D && it.id !in handled && (older || it.createdAt > docAt) } }
        if (mine.isEmpty()) return
        scope.launch(Dispatchers.Default) {
            for (e in mine.sortedBy { it.createdAt }) {
                val got = try { parseJsonOrNull(host.decryptFromSelf(e.content)).obj() } catch (x: Exception) { null }
                synchronized(lock) {
                    handled.add(e.id)
                    if (got != null) {
                        val people = Outside.merge(Outside.readPeople(doc[Outside.SETTINGS_KEY]), Outside.readPeople(got[Outside.SETTINGS_KEY]))
                        fun withPeople(o: JsonObject): JsonObject = if (people.isEmpty()) o else JsonObject(o + (Outside.SETTINGS_KEY to Outside.peopleJson(people)))
                        if (e.createdAt > docAt) { doc = withPeople(got); docAt = e.createdAt; remoteAt = maxOf(remoteAt, e.createdAt); save() }
                        else if (people.isNotEmpty()) { doc = withPeople(doc); save() }
                    }
                }
                if (got != null) synchronized(lock) { doc }.let { _readReceipts.value = read(it); _outsidePeople.value = Outside.readPeople(it[Outside.SETTINGS_KEY]) }
            }
        }
    }

    /**
     * Accept, Delete (UPTO: the newest of their messages shown) or Block an outside person: kept here at once, then my
     * settings event goes out with every other key kept. Block is this one call (a NIP-51 mute list can be added later).
     */
    suspend fun decideOutside(key: String, s: Outside.State, upto: Long? = null) {
        val now = System.currentTimeMillis() / 1000
        val people = synchronized(lock) {
            val p = Outside.decide(Outside.readPeople(doc[Outside.SETTINGS_KEY]), key, s, now, upto)
            doc = JsonObject(doc + mapOf("v" to JsonPrimitive(1), Outside.SETTINGS_KEY to Outside.peopleJson(p)))
            docAt = maxOf(docAt + 1, now)
            save()
            p
        }
        _outsidePeople.value = people
        publishPending()
    }

    /** Me › Privacy › Read receipts. Kept here at once; published (when shared) with every other key kept.
     *  Never fails offline: any pending change syncs automatically on [wake]. */
    suspend fun set(on: Boolean) {
        synchronized(lock) {
            doc = JsonObject(doc + mapOf("v" to JsonPrimitive(1), "read_receipts" to JsonPrimitive(on)))
            docAt = maxOf(docAt + 1, System.currentTimeMillis() / 1000)
            save()
        }
        _readReceipts.value = on
        publishPending()
    }

    /** Back online / foreground: publish any local setting change that couldn't be encrypted while offline. */
    fun wake() {
        if (!host.shared()) return
        val pending = synchronized(lock) { docAt > remoteAt }
        if (pending) scope.launch(Dispatchers.Default) { publishPending() }
    }

    private suspend fun publishPending() {
        if (!host.shared()) return
        val (content, minAt) = synchronized(lock) {
            if (docAt <= remoteAt) return
            doc.toString() to docAt
        }
        val encrypted = try { host.encryptToSelf(content) } catch (e: Exception) { return }
        try { host.publish(encrypted, minAt) } catch (e: Exception) { return }
        synchronized(lock) {
            if (minAt > remoteAt) { remoteAt = minAt; save() }
        }
    }

    private fun save() {
        try { store.set(K_DOC, JsonObject(mapOf("at" to JsonPrimitive(docAt), "remote_at" to JsonPrimitive(remoteAt), "doc" to doc)).toString()) } catch (e: Exception) { }
    }

    companion object {
        const val KIND = 30078
        const val D = "belfry:settings"
        const val K_DOC = "settings-doc"
    }
}
