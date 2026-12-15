package sh.belfry.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.crypto.Random
import sh.belfry.core.model.AppComment
import sh.belfry.core.model.AppPerson
import sh.belfry.core.model.AppReaction
import sh.belfry.core.model.AppState
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventApplicationRecord
import sh.belfry.core.model.EventApps
import sh.belfry.core.model.tickets
import sh.belfry.core.net.EventsApi
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.obj

/**
 * Applications to events kept at the belfry (open-belfry/server docs/event-applications.md at 5c602c1; EV-73…EV-78): my own
 * (`GET /me/applications`), the hosts' list of an event, one application's thread (comments and reactions), deciding by
 * the application's id. Never on a relay; never queued (each call is answered by the belfry; a write carries a
 * `client_id`, so a repeat is not done twice). Every list a screen draws from is kept on the device (UI-72).
 * The demo's belfry is [demo]: application id → record.
 */
class EventApplicationsService internal constructor(private val s: Session) {
    private val world get() = s.world.value

    private suspend fun <T> api(write: Boolean = true, block: suspend (EventsApi) -> T): T = s.apiCall(write) { block(EventsApi(it, s.signer)) }

    /** The demo's belfry (tests and the demo fill it): id → the record as a host reads it. */
    val demo = java.util.concurrent.ConcurrentHashMap<String, EventApplicationRecord>()

    // ---- kept copies ----

    private fun keptList(key: String): List<EventApplicationRecord>? = Kept.read(s.store, key) { EventApps.list(it) }
    private fun keepList(key: String, l: List<EventApplicationRecord>) = Kept.put(s.store, key, EventApps.listJson(l.take(Kept.MAX_ROWS)))

    private val _mine = MutableStateFlow(keptList(MINE) ?: emptyList())
    /** Every application of mine, newest activity first. */
    val mine: StateFlow<List<EventApplicationRecord>> = _mine

    /** My application to the event D (from my list), else null. */
    fun mineFor(d: String): EventApplicationRecord? = EventApps.mineFor(_mine.value, d)

    private val _forEvent = MutableStateFlow<Map<String, List<EventApplicationRecord>>>(readHostLists())
    /** Event d → the hosts' list (records only), newest activity first. */
    val forEvent: StateFlow<Map<String, List<EventApplicationRecord>>> = _forEvent

    private fun readHostLists(): Map<String, List<EventApplicationRecord>> =
        (Kept.obj(s.store, HOSTS) ?: return emptyMap()).mapNotNull { (d, v) -> EventApps.list(v.obj()).let { d to it } }.toMap()

    private fun keepHostList(d: String, l: List<EventApplicationRecord>) {
        _forEvent.update { it + (d to l) }
        val all = LinkedHashMap(Kept.obj(s.store, HOSTS) ?: JsonObject(emptyMap()))
        all.remove(d); all[d] = EventApps.listJson(l.take(Kept.MAX_ROWS))
        while (all.size > 50) all.remove(all.keys.first())
        Kept.put(s.store, HOSTS, JsonObject(all))
    }

    private val _threads = MutableStateFlow<Map<String, EventApplicationRecord>>(readThreads())
    /** One application with its comments, by [threadKey]. */
    val threads: StateFlow<Map<String, EventApplicationRecord>> = _threads

    private fun readThreads(): Map<String, EventApplicationRecord> =
        (Kept.obj(s.store, THREADS) ?: return emptyMap()).mapNotNull { (k, v) -> EventApps.parse(v.obj())?.let { k to it } }.toMap()

    private fun keepThread(key: String, a: EventApplicationRecord) {
        _threads.update { it + (key to a) }
        val all = LinkedHashMap(Kept.obj(s.store, THREADS) ?: JsonObject(emptyMap()))
        all.remove(key); all[key] = EventApps.toJson(a)
        while (all.size > 100) all.remove(all.keys.first())
        Kept.put(s.store, THREADS, JsonObject(all))
    }

    /** A thread's key: a host's view by the application's id; mine by the event. */
    fun threadKey(e: CalEvent, id: String?): String = if (id == null) "mine:${e.d}" else "host:$id"

    // ---- reading ----

    /** My applications from the belfry; no connection or a refusal keeps what I had. Not for a guest of a channel link. */
    suspend fun refreshMine(): List<EventApplicationRecord> {
        val got = if (s.localOnly) demo.values.filter { it.pubkey == s.me }.map { it.copy(comments = emptyList(), pubkey = null) }.sortedByDescending { it.lastActivity }
        else {
            if (s.guest.value != null || !s.status.value.online) return _mine.value
            try { api(write = false) { it.myApplications() } } catch (e: Exception) { return _mine.value }
        }
        _mine.value = got
        keepList(MINE, got)
        return got
    }

    /** The hosts' list of event E; a failure keeps the kept one and throws only when there was none. */
    suspend fun refreshFor(e: CalEvent): List<EventApplicationRecord> {
        val got = if (s.localOnly) demo.values.filter { it.eventD == e.d }.map { it.copy(comments = emptyList(), commentCount = it.comments.size) }.sortedByDescending { it.lastActivity }
        else try { api(write = false) { it.applications(e.link) } } catch (x: ActionException) {
            _forEvent.value[e.d]?.let { return it }
            throw x
        }
        keepHostList(e.d, got)
        return got
    }

    /** One application's thread: a host's (ID) or mine (ID null). Null when I have none. */
    suspend fun open(e: CalEvent, id: String?): EventApplicationRecord? {
        val key = threadKey(e, id)
        val got = if (s.localOnly) demoRead(e, id)
        else try {
            api(write = false) { if (id == null) it.myApplication(e.link) else it.application(e.link, id) }
        } catch (x: ActionException) {
            _threads.value[key]?.let { return it }
            throw x
        }
        if (got != null) keepThread(key, got) else _threads.update { it - key }
        return got
    }

    private fun demoRead(e: CalEvent, id: String?): EventApplicationRecord? {
        val a = (if (id == null) demo.values.firstOrNull { it.eventD == e.d && it.pubkey == s.me } else demo[id]) ?: return null
        val mine = a.pubkey == s.me
        return a.copy(comments = a.comments.map { c -> c.copy(mine = if (mine) !c.byHost else c.byHost && c.author.name == ME_NAME) }, pubkey = if (id == null) null else a.pubkey)
    }

    // ---- writing ----

    /** Apply with the answer (§3). Returns the application's id, or null when an older belfry made me publish the 9021. */
    internal suspend fun apply(e: CalEvent, ticket: String, answer: String): String? {
        if (s.localOnly) {
            s.checkWrite()
            val t = world.tickets(e).firstOrNull { it.d == ticket }
            val had = demo.values.firstOrNull { it.eventD == e.d && it.pubkey == s.me }
            val now = s.now()
            val a = (had ?: EventApplicationRecord(
                id = "ap_" + Random.hex(6), eventD = e.d, eventLink = e.link, eventTitle = e.title, ticketD = ticket, ticketTitle = t?.title ?: "",
                priced = t?.cost?.priced == true, waitlist = false, state = AppState.PENDING, answer = answer, created = now, lastActivity = now,
                decidedAt = null, person = AppPerson(ME_NAME, null, null), reactions = emptyList(), comments = emptyList(), commentCount = 0,
                canPay = false, checkoutUrl = null, pubkey = s.me,
            )).copy(answer = answer, ticketD = ticket, state = AppState.PENDING, lastActivity = now)
            demo[a.id] = a
            refreshMine()
            return a.id
        }
        val id = api { it.applyAnswer(e.d, ticket, answer, newClientId()) }
        refreshMine()
        return id
    }

    /** A comment on a thread (ID null: my own application). The thread shows it at once from the belfry's answer. */
    suspend fun comment(e: CalEvent, id: String?, text: String, clientId: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val key = threadKey(e, id)
        val c = if (s.localOnly) {
            s.checkWrite()
            val a = demoTarget(e, id) ?: throw ActionException("unknown", EventApps.ERRORS.getValue("unknown"))
            val host = id != null
            val c = AppComment("c_" + Random.hex(6), if (host) AppPerson(ME_NAME, null, null) else a.person, host, s.now(), clean.take(EventApps.MAX_COMMENT), true, emptyList())
            demo[a.id] = a.copy(comments = a.comments + c, commentCount = a.comments.size + 1, lastActivity = s.now())
            c
        } else api { it.comment(e.link, id, clean.take(EventApps.MAX_COMMENT), clientId) }
        if (c != null) _threads.value[key]?.let { keepThread(key, it.copy(comments = it.comments + c, commentCount = it.comments.size + 1, lastActivity = c.at)) }
        if (!s.localOnly || c == null) try { open(e, id) } catch (x: Exception) { }
    }

    /** Adds my EMOJI on the application (COMMENT null) or a comment, or takes it back. Shown at once; a refusal puts it back. */
    suspend fun react(e: CalEvent, id: String?, emoji: String, comment: String?) {
        val key = threadKey(e, id)
        val before = _threads.value[key] ?: return
        val had = (if (comment == null) before.reactions else before.comments.firstOrNull { it.id == comment }?.reactions ?: emptyList())
            .firstOrNull { it.emoji == emoji }?.mine == true
        fun apply(a: EventApplicationRecord, f: (List<AppReaction>) -> List<AppReaction>) =
            if (comment == null) a.copy(reactions = f(a.reactions)) else a.copy(comments = a.comments.map { if (it.id == comment) it.copy(reactions = f(it.reactions)) else it })
        keepThread(key, apply(before) { EventApps.toggled(it, emoji) })
        try {
            val counts = if (s.localOnly) {
                s.checkWrite()
                val a = demoTarget(e, id) ?: throw ActionException("unknown", EventApps.ERRORS.getValue("unknown"))
                demo[a.id] = apply(a) { EventApps.toggled(it, emoji) }
                null
            } else api { it.react(e.link, id, emoji, comment, had, newClientId()) }
            if (counts != null) _threads.value[key]?.let { keepThread(key, apply(it) { counts }) }
        } catch (x: Exception) {
            keepThread(key, before)
            throw x
        }
    }

    private fun demoTarget(e: CalEvent, id: String?): EventApplicationRecord? =
        if (id == null) demo.values.firstOrNull { it.eventD == e.d && it.pubkey == s.me } else demo[id]

    /**
     * A host decides A (`POST /events/<d>/decide {application}`, the account's own key; never queued). PAID: admitted at
     * once, paid elsewhere (a priced ticket). The list and the thread take the new state.
     */
    suspend fun decide(e: CalEvent, a: EventApplicationRecord, approve: Boolean, paid: Boolean = false) {
        val state = if (s.localOnly) {
            s.checkWrite()
            val st = when {
                !approve -> AppState.DECLINED
                a.priced && !paid -> AppState.APPROVED
                else -> AppState.IN
            }
            val pk = a.pubkey
            if (st == AppState.IN && pk != null) s.demoAddEvents(listOf(Demo.relay.signNow(EventTemplate(9000, "", listOf(
                listOf("h", e.groupId), listOf("p", pk, "member"), listOf("ticket", a.ticketD ?: "${e.d}:free"),
                listOf("paid", if (a.priced) "paid" else "free"), listOf("by", s.me), listOf("application", a.id), listOf("a", e.coord),
            ), s.now()))))
            demo[a.id]?.let { demo[a.id] = it.copy(state = st, decidedAt = s.now(), lastActivity = s.now()) }
            st
        } else api { it.decideApplication(e.d, a.id, approve, paid, newClientId()) } ?: AppState.IN
        val now = s.now()
        fun moved(x: EventApplicationRecord) = if (x.id == a.id) x.copy(state = state, decidedAt = now) else x
        _forEvent.value[e.d]?.let { keepHostList(e.d, it.map(::moved)) }
        val key = threadKey(e, a.id)
        _threads.value[key]?.let { keepThread(key, moved(it)) }
        if (!s.localOnly) try { refreshFor(e) } catch (x: Exception) { }
    }

    /** A new client_id for one write (docs/retries.md); the caller keeps it across its own retries. */
    fun newClientId(): String = "ap-" + Random.hex(12)

    companion object {
        const val MINE = "kept-my-applications"
        const val HOSTS = "kept-event-applications"
        const val THREADS = "kept-application-threads"
        /** How the demo names me in a thread. */
        const val ME_NAME = "You"
    }
}
