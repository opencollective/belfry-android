package sh.belfry.core.engine

import sh.belfry.core.model.cardTown
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import sh.belfry.core.crypto.Random
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.EventActions
import sh.belfry.core.model.EventForm
import sh.belfry.core.model.EventLinks
import sh.belfry.core.model.eventByKey
import sh.belfry.core.model.EventStatus
import sh.belfry.core.model.MeetingForm
import sh.belfry.core.model.Meetings
import sh.belfry.core.model.Named
import sh.belfry.core.model.World
import sh.belfry.core.model.attendance
import kotlinx.coroutines.delay
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.SlugCheck
import sh.belfry.core.model.Ticket
import sh.belfry.core.model.TicketForm
import sh.belfry.core.model.eventByLink
import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.tickets
import sh.belfry.core.net.EventsApi
import sh.belfry.core.net.boundedTo
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate

/** What the belfry said about an event read through its API (cached a minute; no answer is never kept). */
data class RemoteEvent(val api: ApiEvent? = null, val error: String? = null, val at: Long = 0) {
    /** The belfry could not be reached (offline, a timeout, the signer silent): it may load later. Never "no such event". */
    val unreachable: Boolean get() = error != null && error in UNREACHABLE

    /** What an event page says when it has no event to show (UI-76: "no such event" only for the belfry's own 404). */
    data class Words(val title: String, val text: String?)

    companion object {
        val UNREACHABLE = setOf("network", "signer")
        const val OPENING = "Opening the event…"
        const val MISSING = "There is no such event here."
        const val MEMBERS = "This event is for members."
        const val OFFLINE = "No connection"
        const val OFFLINE_TEXT = "The event will load when you are back online."
        const val FAILED = "The event could not be read just now."
        const val FAILED_TEXT = "Try again in a moment."

        /** The words for the belfry's answer GOT about a link (null: not asked yet). */
        fun words(got: RemoteEvent?): Words = when {
            got == null -> Words(OPENING, null)
            got.error == "members_only" -> Words(MEMBERS, null)
            got.error == "not_found" -> Words(MISSING, null)
            got.unreachable -> Words(OFFLINE, OFFLINE_TEXT)
            else -> Words(FAILED, FAILED_TEXT)
        }
    }
}

/**
 * Belfry events for one [Session] (PROTOCOL.md; the web chat's src/core/events.ts): making and
 * changing events, tickets, RSVPs, applications, hosts' decisions, co-host links, and the
 * belfry's answer for events this device can't read from the community relay (a guest).
 * Every write goes through the outbox, except the calls the belfry itself answers (a ticket
 * it issues, a guest's application, a guest co-host's decision, the custom URL).
 */
class EventsService internal constructor(private val s: Session) {
    private val _remote = MutableStateFlow<Map<String, RemoteEvent>>(emptyMap())
    /** link → what the belfry said. */
    val remote: StateFlow<Map<String, RemoteEvent>> = _remote

    private val world get() = s.world.value
    private val amGuest: Boolean get() = world.amGuest

    /** WRITE false: a read (GET), allowed in guest mode. */
    private suspend fun <T> api(write: Boolean = true, block: suspend (EventsApi) -> T): T = s.apiCall(write) { block(EventsApi(it, s.signer)) }

    /** The coordinate of an event the belfry told us about (for the `a` tag of a message). */
    fun knownCoord(link: String): String? = _remote.value[link]?.api?.coord

    /**
     * Asks the belfry for an event this device doesn't have (cached a minute; FORCE asks again).
     * The demo has no belfry: unknown events stay unknown (`not_found`).
     */
    suspend fun fetch(link: String, force: Boolean = false): RemoteEvent {
        val had = _remote.value[link]
        // an answer is kept a minute; "no connection" is not an answer: asked again every time
        if (!force && had != null && !had.unreachable && s.now() - had.at < 60) return had
        // the demo knows no event by its address, but one that a guest is told is for members (SPEC 19.71)
        val got = if (s.localOnly) RemoteEvent(error = if (link == Demo.MEMBERS_EVENT && s.guest.value != null) "members_only" else "not_found", at = s.now())
        else if (!s.status.value.online) RemoteEvent(error = "network", at = s.now()) // offline: not asked (UI-76), asked again once back
        else try {
            val (ev, body) = api(write = false) { it.eventWithBody(link) }
            Kept.keepRemoteEvent(s.store, link, body)
            RemoteEvent(api = ev, at = s.now())
        } catch (e: ActionException) {
            if (e.code == "not_found" || e.code == "members_only") Kept.keepRemoteEvent(s.store, link, null)
            RemoteEvent(error = e.code, at = s.now())
        }
        // no connection never takes away what the belfry said before: the event stays on screen, from memory or (UI-72)
        // as this device kept it the last time it was read (dated 0: asked again as soon as the belfry can be reached)
        if (got.unreachable && had?.api != null) return had
        if (got.unreachable) Kept.remoteEvent(s.store, link, s.community.domain)?.let { kept ->
            val k = RemoteEvent(api = kept, at = 0)
            _remote.update { it + (link to k) }
            return k
        }
        _remote.update { it + (link to got) }
        return got
    }

    /** The demo's (tests): what the belfry says of my links now; null: it doesn't answer. */
    @Volatile var demoGifts: () -> List<sh.belfry.core.model.GiftLink>? = { emptyList() }

    /**
     * The links of the tickets I bought for others at the event at LINK, asked for now: one may have been used a minute ago. Null: no
     * answer (offline). What the belfry says goes into memory with the event ([remote]); nothing of the links is kept ([Kept.keepRemoteEvent]).
     */
    suspend fun giftLinks(link: String): List<sh.belfry.core.model.GiftLink>? {
        if (s.localOnly) return demoGifts()
        if (!s.status.value.online) return null
        val (ev, body) = try { api(write = false) { it.eventWithBody(link) } } catch (e: ActionException) { return null }
        Kept.keepRemoteEvent(s.store, link, body)
        _remote.update { it + (link to RemoteEvent(api = ev, at = s.now())) }
        return ev.me?.gifts.orEmpty()
    }

    /**
     * What a discount code does to COUNT of ticket T (EV-73; sales.md §18.5): a read, never queued, allowed for a guest.
     * Offline: refused at once with our words. The demo's belfry knows the board's codes (`EventCodes.demo`).
     */
    suspend fun checkCode(t: sh.belfry.core.model.Ticket, code: String, count: Int): sh.belfry.core.model.CodeAnswer {
        val zone = world.ctx.zone
        fun refused(error: String) = sh.belfry.core.model.CodeAnswer.Refused(error, sh.belfry.core.model.EventCodes.refusal(error, t.title, null, zone))
        if (s.localOnly) {
            val (error, ok) = sh.belfry.core.model.EventCodes.demo(code, t, count)
            return ok?.let { sh.belfry.core.model.CodeAnswer.Ok(it) } ?: refused(error ?: "unknown_code")
        }
        if (!s.status.value.online) return refused("network")
        return try { api(write = false) { it.checkCode(t.d, t.title, code, count, zone) } } catch (e: ActionException) { refused(e.code) }
    }

    private fun forget(e: CalEvent) = _remote.update { it - e.d - e.link }

    // ---- discount codes, the hosts' side (EV-73; docs/sales.md §18.3; Events canvas events/codes-*) ------------------------
    // Reads are kept (UI-72: `kept-event-codes`, event d → the belfry's list) and shown at once; writes wait for the belfry's
    // answer (making a code is not safe twice without its client_id, and pause / delete answer with the code as it now is).

    private val _codes = MutableStateFlow<Map<String, List<sh.belfry.core.model.EventCode>>>(emptyMap())
    /** Event d → its codes, newest first, as last read here (kept on the device). */
    val codes: StateFlow<Map<String, List<sh.belfry.core.model.EventCode>>> = _codes
    private val _codeDetails = MutableStateFlow<Map<String, sh.belfry.core.model.EventCodeDetail>>(emptyMap())
    /** "<event d>/<CODE>" → the code and who used it (this session only). */
    val codeDetails: StateFlow<Map<String, sh.belfry.core.model.EventCodeDetail>> = _codeDetails
    /** The demo's belfry: event d → its codes. */
    private val demoCodes = HashMap<String, MutableList<sh.belfry.core.model.EventCode>>()

    /** The codes this device kept for E (null: never read here). */
    fun keptCodes(e: CalEvent): List<sh.belfry.core.model.EventCode>? {
        _codes.value[e.d]?.let { return it }
        val o = Kept.obj(s.store, KEPT_CODES)?.get(e.d) as? kotlinx.serialization.json.JsonObject ?: return null
        val l = sh.belfry.core.model.HostCodes.list(o)
        _codes.update { it + (e.d to l) }
        return l
    }

    private fun tookCodes(d: String, l: List<sh.belfry.core.model.EventCode>) {
        _codes.update { it + (d to l) }
        if (s.localOnly) return
        val all = LinkedHashMap(Kept.obj(s.store, KEPT_CODES) ?: kotlinx.serialization.json.JsonObject(emptyMap()))
        all.remove(d)
        all[d] = kotlinx.serialization.json.buildJsonObject { put("codes", kotlinx.serialization.json.JsonArray(l.map { sh.belfry.core.model.HostCodes.json(it) })) }
        while (all.size > 50) all.remove(all.keys.first())
        Kept.put(s.store, KEPT_CODES, kotlinx.serialization.json.JsonObject(all))
    }

    private fun tookCode(d: String, c: sh.belfry.core.model.EventCode, gone: Boolean = false) {
        val l = (_codes.value[d] ?: emptyList())
        val next = if (gone) l.filter { it.code != c.code } else if (l.any { it.code == c.code }) l.map { if (it.code == c.code) c else it } else listOf(c) + l
        tookCodes(d, next)
        val key = d + "/" + c.code
        _codeDetails.update { m -> if (gone) m - key else m[key]?.let { m + (key to it.copy(code = c)) } ?: m }
    }

    private fun demoCodesOf(e: CalEvent): MutableList<sh.belfry.core.model.EventCode> = demoCodes.getOrPut(e.d) {
        sh.belfry.core.model.HostCodes.demoCodes(world.tickets(e).map { it.d }, e.creator, s.now())
    }

    /** Reads E's codes again. Null = read; else the words of why not (the kept list stays). */
    suspend fun loadCodes(e: CalEvent): String? {
        if (s.localOnly) { tookCodes(e.d, demoCodesOf(e).toList()); return null }
        if (!s.status.value.online) return sh.belfry.core.model.HostCodes.HOST_ERRORS["network"]
        return try { tookCodes(e.d, api(write = false) { it.eventCodes(e.link) }); null } catch (x: ActionException) { x.message }
    }

    /** Reads one code and who used it. Null = read; else the words of why not. */
    suspend fun loadCode(e: CalEvent, code: String): String? {
        val got = if (s.localOnly) {
            val c = demoCodesOf(e).firstOrNull { it.code == code } ?: return sh.belfry.core.model.HostCodes.HOST_ERRORS["unknown_code"]
            sh.belfry.core.model.EventCodeDetail(c, sh.belfry.core.model.HostCodes.demoUses(c, s.now()))
        } else if (!s.status.value.online) return sh.belfry.core.model.HostCodes.HOST_ERRORS["network"]
        else try { api(write = false) { it.eventCode(e.link, code) } } catch (x: ActionException) { return x.message }
        _codeDetails.update { it + (e.d + "/" + got.code.code to got) }
        tookCode(e.d, got.code)
        return null
    }

    /** Makes a code from DRAFT (CLIENT_ID: one per form, the same on a retry). Throws an [ActionException] with the words. */
    suspend fun createCode(e: CalEvent, draft: sh.belfry.core.model.CodeDraft, clientId: String): sh.belfry.core.model.EventCode {
        val body = draft.body(clientId, s.now()) ?: throw ActionException("invalid", sh.belfry.core.model.HostCodes.fieldMessage(""))
        val c = if (s.localOnly) {
            s.checkWrite()
            val l = demoCodesOf(e)
            if (l.any { it.code == draft.normCode } || draft.normCode == "TAKENCODE") throw ActionException("code_taken", sh.belfry.core.model.HostCodes.HOST_ERRORS.getValue("code_taken"))
            val v = draft.parsedValue ?: 0
            sh.belfry.core.model.EventCode(draft.normCode, draft.kind, v, if (draft.kind == "amount") "EUR" else null, draft.tickets,
                draft.parsedMaxTickets?.getOrNull(), draft.parsedMaxValue?.getOrNull(), draft.expiresAt, madeBy = s.me, madeAt = s.now())
                .also { l.add(0, it) }
        } else {
            if (!s.status.value.online) throw ActionException("network", sh.belfry.core.model.HostCodes.HOST_ERRORS.getValue("network"))
            api { it.createEventCode(e.link, body) }
        }
        tookCode(e.d, c)
        return c
    }

    /** Pauses or resumes CODE. Throws an [ActionException] with the words. */
    suspend fun pauseCode(e: CalEvent, code: sh.belfry.core.model.EventCode, paused: Boolean) {
        val c = if (s.localOnly) {
            s.checkWrite()
            val l = demoCodesOf(e)
            val i = l.indexOfFirst { it.code == code.code }
            val n = code.copy(state = if (paused) "paused" else "active", closed = if (paused) "paused" else null)
            if (i >= 0) l[i] = n
            n
        } else {
            if (!s.status.value.online) throw ActionException("network", sh.belfry.core.model.HostCodes.HOST_ERRORS.getValue("network"))
            api { it.setEventCode(e.link, code.code, paused) }
        }
        tookCode(e.d, c)
    }

    /** Deletes CODE for good. Throws an [ActionException] with the words. */
    suspend fun deleteCode(e: CalEvent, code: sh.belfry.core.model.EventCode) {
        if (s.localOnly) { s.checkWrite(); demoCodesOf(e).removeAll { it.code == code.code } }
        else {
            if (!s.status.value.online) throw ActionException("network", sh.belfry.core.model.HostCodes.HOST_ERRORS.getValue("network"))
            api { it.deleteEventCode(e.link, code.code) }
        }
        tookCode(e.d, code, gone = true)
    }

    // ---- an invitation to co-host, the invitee's side (docs/checkin.md "Inviting a member to co-host") ----------------------

    private val _answeredCohost = MutableStateFlow<Map<String, String>>(emptyMap())
    /** event d → what I answered here ("accepted" / "declined"): the banner goes at once, whatever the next read says. */
    val answeredCohost: StateFlow<Map<String, String>> = _answeredCohost

    /** The demo's belfry: event d → a pending invitation (tests and the demo set it). */
    val demoCohostInvites = java.util.concurrent.ConcurrentHashMap<String, sh.belfry.core.model.CohostInvite>()

    private val _cohostInvites = MutableStateFlow<List<sh.belfry.core.model.PendingCohost>>(emptyList())
    /**
     * Every invitation to co-host I haven't answered (`GET /me/cohost-invites`), soonest event first: shown where people
     * look, not only on the event's page, which an invitee outside the event's group may never open. Those answered here
     * are left out at once. Read by [refreshCohostInvites].
     */
    val cohostInvites: StateFlow<List<sh.belfry.core.model.PendingCohost>> = _cohostInvites

    /**
     * Asks the belfry for my pending invitations to co-host (the demo: its own, for the events it holds). Not asked by a
     * guest, nor offline; a refusal or no connection keeps the list I had. Returns the list.
     */
    suspend fun refreshCohostInvites(): List<sh.belfry.core.model.PendingCohost> {
        val got = if (s.localOnly) {
            val w = world
            demoCohostInvites.entries.mapNotNull { (d, i) ->
                val e = w.calendar.firstOrNull { it.d == d } ?: return@mapNotNull null
                sh.belfry.core.model.PendingCohost(i.id, d, e.link, e.title, e.start, i.byName, null, null, i.at)
            }.sortedBy { it.start }
        } else {
            if (amGuest || s.guest.value != null || !s.status.value.online) return cohostInvites.value
            try { api(write = false) { it.cohostInvites() } } catch (e: Exception) { return cohostInvites.value }
        }
        val answered = _answeredCohost.value
        _cohostInvites.value = got.filter { it.d !in answered && !cohostHolding.containsKey(it.d) }
        return _cohostInvites.value
    }

    // ---- what Invited showed me (its number counts the rest; the lead / Xavier 2026-12-15, events/cohost-cal-many) ----

    private val _invitedSeen = MutableStateFlow(readInvitedSeen())
    /** Invited's keys ([sh.belfry.core.model.InvitedNew]) already shown here: kept in this account's store. */
    val invitedSeen: StateFlow<Set<String>> = _invitedSeen

    private fun readInvitedSeen(): Set<String> = try {
        (s.store.get(K_INVITED_SEEN)?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) } as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.toSet() ?: emptySet()
    } catch (e: Exception) { emptySet() }

    /** Invited was opened showing KEYS: they no longer count as new. */
    fun markInvitedSeen(keys: Collection<String>) {
        val now = _invitedSeen.value
        if (now.containsAll(keys)) return
        val next = (now + keys).toList().takeLast(2000).toSet()
        _invitedSeen.value = next
        try { s.store.set(K_INVITED_SEEN, kotlinx.serialization.json.JsonArray(next.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()) } catch (e: Exception) { }
    }

    // ---- a swipe on Invitations to co-host: held 8 s for Undo, then answered (events/cohost-list-swipe, -list-undo; as
    // Members' requests, UI-78) ----

    /** An answer shown at once and held for Undo; only when Undo lapses does it go to the belfry. */
    data class HeldCohost(val d: String, val line: String, val accept: Boolean, val until: Long)
    private class CohostHolding(val held: HeldCohost, val p: sh.belfry.core.model.PendingCohost) { var job: kotlinx.coroutines.Job? = null }
    private val cohostHolding = java.util.concurrent.ConcurrentHashMap<String, CohostHolding>()
    private val _cohostHeld = MutableStateFlow<List<HeldCohost>>(emptyList())
    /** The answers held for Undo, oldest first (the Undo bar shows the newest). */
    val cohostHeld: StateFlow<List<HeldCohost>> = _cohostHeld
    /** How long Undo lasts (8 s; a test seam). */
    var cohostUndoMs: Long = sh.belfry.core.model.Requests.UNDO_MS
    private val _cohostRefused = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Event d → why the belfry refused a swiped answer (our words); the row is back with it. */
    val cohostRefused: StateFlow<Map<String, String>> = _cohostRefused

    private fun publishCohostHeld() { _cohostHeld.value = cohostHolding.values.map { it.held }.sortedBy { it.until } }

    /** Accept or decline P from the list: the row leaves at once, Undo for 8 s, then the belfry is asked (never queued). */
    fun holdCohost(p: sh.belfry.core.model.PendingCohost, accept: Boolean) {
        s.guardWrite()
        cohostHolding.remove(p.d)?.job?.cancel()
        _cohostRefused.update { it - p.d }
        _cohostInvites.update { l -> l.filter { it.d != p.d } }
        val h = CohostHolding(HeldCohost(p.d, sh.belfry.core.model.CohostText.undoLine(p.title, accept), accept, System.currentTimeMillis() + cohostUndoMs), p)
        cohostHolding[p.d] = h
        publishCohostHeld()
        h.job = s.launch {
            kotlinx.coroutines.delay(cohostUndoMs)
            if (cohostHolding.remove(p.d, h)) { publishCohostHeld(); sendHeldCohost(h) }
        }
    }

    private suspend fun sendHeldCohost(h: CohostHolding) {
        try {
            answer(h.p.d, h.p.link, "ev-${h.p.d}", h.held.accept)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            // refused or no connection: the row is back with the words
            _cohostRefused.update { it + (h.p.d to (e.message ?: sh.belfry.core.model.CohostText.FAILED)) }
            putBack(h.p)
        }
    }

    private fun putBack(p: sh.belfry.core.model.PendingCohost) {
        if (_answeredCohost.value.containsKey(p.d)) return
        _cohostInvites.update { l -> if (l.any { it.d == p.d }) l else (l + p).sortedBy { it.start } }
    }

    /** Undo: nothing was sent; the invitation is back as it was. */
    fun undoCohost(d: String) {
        val h = cohostHolding.remove(d) ?: return
        h.job?.cancel()
        putBack(h.p)
        publishCohostHeld()
    }

    /** The app goes to the background: what is held goes now (never lost, never sent twice). */
    fun flushCohostHeld() {
        for (d in cohostHolding.keys.toList()) {
            val h = cohostHolding.remove(d) ?: continue
            h.job?.cancel()
            s.launch { sendHeldCohost(h) }
        }
        publishCohostHeld()
    }

    /**
     * My pending invitation to co-host E, from the belfry's `me.cohost_invite` (else from the list); none once I answered it
     * here. The event's own answer wins: it is newer than the list.
     */
    fun cohostInvite(e: CalEvent): sh.belfry.core.model.CohostInvite? {
        if (_answeredCohost.value.containsKey(e.d)) return null
        if (s.localOnly) return demoCohostInvites[e.d]
        val read = _remote.value[e.link] ?: _remote.value[e.d]
        if (read?.api != null) return read.api.me?.cohostInvite
        return _cohostInvites.value.firstOrNull { it.d == e.d }?.invite
    }

    /**
     * Accept or Decline (never queued: the belfry makes me a host on Accept). Throws [ActionException] with our words on a refusal.
     * The demo writes the groups key's 9000 itself.
     */
    suspend fun answerCohost(e: CalEvent, accept: Boolean) {
        cohostHolding.remove(e.d)?.let { it.job?.cancel(); publishCohostHeld() } // the banner's answer wins over a held swipe
        answer(e.d, e.link, e.groupId, accept)
    }

    private suspend fun answer(d: String, link: String, groupId: String, accept: Boolean) {
        if (s.localOnly) {
            s.checkWrite()
            demoCohostInvites.remove(d)
            if (accept) s.demoAddEvents(listOf(Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(9000, "",
                listOf(listOf("h", groupId), listOf("p", s.me, "admin")), s.now()))))
        } else {
            api { it.answerCohost(d, accept) }
        }
        _answeredCohost.update { it + (d to if (accept) "accepted" else "declined") }
        _cohostInvites.update { l -> l.filter { it.d != d } }
        _cohostRefused.update { it - d }
        if (!s.localOnly) try { fetch(link, force = true) } catch (x: Exception) { }
    }

    // ---- making and changing ------------------------------------------------------------------------

    /** A new event (its group, the NIP-52 event, a ticket when it takes applications). Returns its link. */
    suspend fun create(n: EventForm, /** Made from no channel: its card goes in the town square (EV-125). */ town: Boolean = false): String {
        val d = EventLinks.newD(s.now())
        val made = EventActions.create(n, d, s.me, s.community.groupsRelay, s.community.mainRelay)
        s.send(made + if (town) listOfNotNull(townCard(n, made, d)) else emptyList())
        if (n.slug.isNotEmpty()) try { claimSlug(d, n.slug) } catch (e: ActionException) { return d }
        return n.slug.ifEmpty { d }
    }

    /** The card of event D (MADE: what makes it): an ordinary message with its address and its `a`, sent once the relay has the event. */
    private fun townCard(n: EventForm, made: List<sh.belfry.core.model.Draft>, d: String): sh.belfry.core.model.Draft? {
        val g = world.cardTown(n.closed || n.applicationPrompt != null, n.visibility) ?: return null
        val coord = (made.firstOrNull { it.kind == 31922 || it.kind == 31923 } ?: return null).let { "${it.kind}:${s.me}:$d" }
        return sh.belfry.core.model.Draft(sh.belfry.core.outbox.Target.GROUPS, 9, EventLinks.url(s.community.domain, d), listOf(listOf("h", g.id), listOf("a", coord, s.community.mainRelay)), needs = coord)
    }

    /**
     * The plus's event (EV-123; the web's multi/makes.ts): with PEOPLE it is for them (each `invited` on it and put in its chat, which is
     * closed); null: anybody of the community, its chat open. MEETING: `t` meeting, from CHANNEL, members only. Returns its d.
     */
    suspend fun make(n: EventForm, people: List<String>?, meeting: Boolean, channel: String, d: String = EventLinks.newD(s.now())): String {
        val who = people?.distinct()?.filter { it != s.me && sh.belfry.core.crypto.Hex.isKey(it) }
        if (who != null && who.isEmpty()) throw ActionException("people", "Choose who it is with.")
        val extra = (if (meeting) listOf(listOf("t", "meeting"), listOf("channel", channel)) else emptyList()) + who.orEmpty().map { listOf("p", it, "", "invited") }
        val form = n.copy(closed = who != null, visibility = if (meeting) sh.belfry.core.model.Visibility.MEMBERS else n.visibility)
        val made = EventActions.create(form, d, s.me, s.community.groupsRelay, s.community.mainRelay, extra = extra)
        s.send(made + listOfNotNull(townCard(form, made, d)) +
            who.orEmpty().map { sh.belfry.core.model.Draft(sh.belfry.core.outbox.Target.GROUPS, 9000, tags = listOf(listOf("h", "ev-$d"), listOf("p", it, "member"))) })
        return d
    }

    /** A host's new version; a new custom URL is claimed first (it may be taken). Returns the link. */
    suspend fun edit(e: CalEvent, n: EventForm): String {
        if (n.slug.isNotEmpty() && n.slug != e.slug) claimSlug(e.d, n.slug)
        // on the newest version this device has (it may have come while the form was open), with what changed in the form as it opened
        val cur = world.eventByKey(e.coord) ?: e
        s.send(EventActions.edit(cur, n, world.group(e.groupId), s.community.groupsRelay, was = sh.belfry.core.model.Meetings.formOf(e, n.tz)))
        forget(e)
        return n.slug.ifEmpty { e.d }
    }

    /** Is that custom URL free? The demo checks the events it knows. */
    suspend fun slugFree(name: String, d: String = ""): SlugCheck {
        val problem = EventLinks.slugProblem(name)
        if (s.localOnly) {
            val other = world.calendar.any { it.slug == name && it.d != d }
            return SlugCheck(problem == null && !other, name, problem)
        }
        if (problem != null) return SlugCheck(false, name, problem)
        return api(write = false) { it.slug(name, d) }
    }

    /**
     * "Event website" (SPEC 19.93): what the belfry reads from the site, to fill in what the form still has empty. The
     * demo knows one site ([EventDetails.DEMO_SITE]), after a moment, like the web's.
     */
    suspend fun details(url: String): sh.belfry.core.model.EventDetails.Found? {
        if (s.localOnly) {
            delay(900)
            if (url.trim().trimEnd('/') != sh.belfry.core.model.EventDetails.DEMO_SITE) return null
            return sh.belfry.core.model.EventDetails.read(sh.belfry.core.nostr.parseJsonOrNull(sh.belfry.core.model.EventDetails.DEMO_ANSWER) as? kotlinx.serialization.json.JsonObject, url, "")
        }
        return try { api(write = false) { it.details(url) } } catch (e: Exception) { null }
    }

    /**
     * A cover from the site's picture, through the belfry's proxy only (EventDetails.read keeps no other address): its
     * bytes uploaded as the event's cover. Null when it isn't a picture or can't be had.
     */
    suspend fun coverFrom(image: String): String? {
        if (s.localOnly) return null
        val bytes = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                s.httpClient.boundedTo(okhttp3.Request.Builder().url(image).build(), sh.belfry.core.net.HttpTimeouts.transferMs(15_000_000)).execute().use { r ->
                    val type = r.header("Content-Type").orEmpty()
                    if (!r.isSuccessful || !type.startsWith("image/")) null else r.body?.bytes()?.takeIf { it.size in 1..15_000_000 }?.let { it to type.substringBefore(';') }
                }
            }
        } catch (e: Exception) { null } ?: return null
        return try { s.uploadPicture(bytes.first, "cover.jpg", bytes.second) } catch (e: Exception) { null }
    }

    /** Every version of these events by `#d`, any author (SPEC 19.92): see [Session.askVersions]. */
    fun askVersions(ds: Collection<String>) = s.askVersions(ds)

    suspend fun claimSlug(d: String, slug: String) {
        if (s.localOnly) return
        api { it.claimSlug(d, slug) }
    }

    suspend fun setStatus(e: CalEvent, status: EventStatus, reason: String = "") {
        s.send(EventActions.setStatus(e, status, reason))
    }

    suspend fun saveTicket(e: CalEvent, t: TicketForm) {
        s.send(EventActions.saveTicket(e, t, world.tickets(e), world.group(e.groupId), s.community.mainRelay))
    }

    suspend fun deleteTicket(t: Ticket) {
        EventActions.deleteTicket(t)?.let { s.send(it) }
    }

    /** The creator deletes it (it disappears for everyone; its chat stays). */
    suspend fun delete(e: CalEvent) {
        s.send(sh.belfry.core.model.Actions.deleteEvent(e))
    }

    // ---- coming --------------------------------------------------------------------------------------

    /** Going / Maybe / Can't go: a member's on the community relay; a guest's in the event's group. */
    suspend fun rsvp(e: CalEvent, status: Rsvp, ticketD: String? = null) {
        // the same answer again (a second tap before the screen caught up): nothing to send
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        val had = now.rsvpEvents[s.me]
        if (now.rsvps[s.me] == status && (ticketD == null || had?.tags?.any { it.size >= 2 && it[0] == "ticket" && it[1] == ticketD } == true)) return
        s.send(EventActions.rsvp(e, status, s.me, ticketD, onGroups = amGuest || e.remote, eventPending = world.isPending(e.ev.id)))
    }

    /**
     * Take an open ticket. A member on the implicit free ticket simply RSVPs; otherwise the belfry
     * checks the places and issues it (a 9000 by the groups key). Throws [ActionException].
     */
    suspend fun takeTicket(e: CalEvent, t: Ticket) {
        refuseOnWeb(e, t, applies = false)
        if (t.implicit && !amGuest && !e.remote) return rsvp(e, Rsvp.ACCEPTED)
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        if (world.eventPeople(now).holders.containsKey(s.me)) return
        if (s.localOnly) {
            demoIssue(e, s.me, t.d)
            rsvp(e, Rsvp.ACCEPTED, t.d)
            return
        }
        api { it.join(e.d, t.d) }
        forget(e)
        fetch(e.link, force = true)
    }

    /**
     * T of E is taken on the event's page on the web ([sh.belfry.core.model.ApplyOnWeb]); APPLIES: an application, the waitlist
     * or a price asked for. The demo has no belfry: never there.
     */
    fun onWeb(e: CalEvent, t: Ticket, applies: Boolean): Boolean {
        if (s.localOnly) return false
        val api = _remote.value[e.link]?.api ?: _remote.value[e.d]?.api
        return sh.belfry.core.model.ApplyOnWeb.needed(s.community.eventApplications, t, applies, api?.questions)
    }

    private fun refuseOnWeb(e: CalEvent, t: Ticket, applies: Boolean) {
        if (onWeb(e, t, applies)) throw ActionException("apply_on_web", sh.belfry.core.model.ApplyOnWeb.WORDS)
    }

    /**
     * Apply (or join the waitlist): a member sends the 9021 to the group; a guest signs it and the
     * belfry hands it in (the relay takes it from people who are not members, zooid patch 0004).
     */
    suspend fun apply(e: CalEvent, t: Ticket, answer: String, waitlist: Boolean) {
        refuseOnWeb(e, t, applies = true) // whatever a screen forgot
        // asked already (a second tap): nothing to send again
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        if (world.eventPeople(now).applications.any { it.pubkey == s.me && it.ticket == t.d }) return
        val draft = EventActions.apply(e, t, answer.trim(), waitlist)
        if (!amGuest && !e.remote) {
            s.send(draft)
            return
        }
        val request = try {
            s.signer.sign(EventTemplate(draft.kind, draft.content, draft.tags, s.now()))
        } catch (x: Exception) {
            throw ActionException("signer", "Your signer did not answer. Check your connection and try again.")
        }
        if (!s.localOnly) api { it.apply(e.d, t.d, request) }
        s.addLocal(listOf(request))
        forget(e)
    }

    suspend fun withdraw(e: CalEvent) {
        s.send(EventActions.withdraw(e))
    }

    /**
     * A host approves an application (the ticket: a 9000 with `ticket`) or declines it. A guest
     * co-host can't moderate on the relay: the belfry does it for them (POST /events/<d>/decide).
     */
    suspend fun decide(e: CalEvent, pubkey: String, approve: Boolean, ticketD: String? = null, application: Event? = null) {
        if (amGuest && !s.localOnly) {
            api { it.decide(e.d, pubkey, approve, ticketD) }
            return
        }
        val paid = world.tickets(e).firstOrNull { it.d == ticketD }?.cost?.priced == true
        s.send(EventActions.decide(e, pubkey, approve, ticketD, application, paid))
    }

    // ---- applications with a thread, for the hosts (docs/event-applications.md §8, §9) ------------------------------------------
    // The list is kept (UI-72: event d → records, never an answer) and shown at once; a decision waits for the belfry's answer.

    private val _applications = MutableStateFlow<Map<String, sh.belfry.core.model.ApplicationList>>(emptyMap())
    /** Event d → its applications and holders, as last read here. */
    val applications: StateFlow<Map<String, sh.belfry.core.model.ApplicationList>> = _applications
    private val demoForms = HashMap<String, sh.belfry.core.model.QuestionForm>()

    fun keptApplications(e: CalEvent): sh.belfry.core.model.ApplicationList? {
        _applications.value[e.d]?.let { return it }
        val o = Kept.obj(s.store, KEPT_APPS)?.get(e.d) as? kotlinx.serialization.json.JsonObject ?: return null
        return sh.belfry.core.model.ApplicationList.of(o).also { l -> _applications.update { it + (e.d to l) } }
    }

    /** Reads E's applications again (its hosts only). Null = read, or not this belfry's way; else why not (the kept list stays). */
    suspend fun loadApplications(e: CalEvent): String? {
        if (!s.hostApplications || s.localOnly || s.community.eventApplications != sh.belfry.core.model.ApplyOnWeb.THREAD) return null
        keptApplications(e)
        if (!s.status.value.online) return if (_applications.value[e.d] != null) null else sh.belfry.core.model.Applications.LOAD_FAILED
        val body = try { api(write = false) { it.eventApplications(e.link) } } catch (x: ActionException) { null } ?: return sh.belfry.core.model.Applications.LOAD_FAILED
        val l = sh.belfry.core.model.ApplicationList.of(body)
        _applications.update { it + (e.d to l) }
        val all = LinkedHashMap(Kept.obj(s.store, KEPT_APPS) ?: kotlinx.serialization.json.JsonObject(emptyMap()))
        all.remove(e.d); all[e.d] = l.json()
        while (all.size > 50) all.remove(all.keys.first())
        Kept.put(s.store, KEPT_APPS, kotlinx.serialization.json.JsonObject(all))
        return null
    }

    /** What E asks for ticket TICKET, or null while the belfry's answer about the event isn't here ([fetch]). */
    fun asked(e: CalEvent, ticket: String?): sh.belfry.core.model.QuestionForm? {
        val api = _remote.value[e.link]?.api ?: _remote.value[e.d]?.api
        val form = demoForms[e.d] ?: api?.form
        if (form == null && (api == null || api.questions)) return null // not read, or in a shape this build can't
        return sh.belfry.core.model.Applications.asked(form, e, world.tickets(e, api).firstOrNull { it.d == ticket })
    }

    /** Approve, decline or mark paid; then the list is read again. Throws an [ActionException] with the words. */
    suspend fun decideApplication(e: CalEvent, r: sh.belfry.core.model.AppRecord, approve: Boolean, paid: Boolean = false) {
        val id = r.id ?: throw ActionException("none", "There is nothing to decide.")
        if (s.localOnly) {
            s.checkWrite()
            val st = if (!approve) sh.belfry.core.model.AppRecord.State.DECLINED else if (paid || world.tickets(e).firstOrNull { it.d == r.ticket }?.cost?.priced != true) sh.belfry.core.model.AppRecord.State.IN else sh.belfry.core.model.AppRecord.State.APPROVED
            _applications.update { m -> m[e.d]?.let { l -> m + (e.d to l.copy(applications = l.applications.map { if (it.id == id) it.copy(state = st) else it })) } ?: m }
            return
        }
        api { it.decideApplication(e.d, id, approve, r.ticket, paid) }
        loadApplications(e)
    }

    /** Tests and the demo: E's applications and questions as if the belfry had answered them. */
    fun demoApplications(e: CalEvent, l: sh.belfry.core.model.ApplicationList, form: sh.belfry.core.model.QuestionForm? = null) {
        if (form != null) demoForms[e.d] = form
        _applications.update { it + (e.d to l) }
    }

    suspend fun addCoHost(e: CalEvent, pubkey: String) {
        s.send(EventActions.addCoHost(e, pubkey))
    }

    /** A co-host invitation link (a channel invite with role host, guests.py). */
    suspend fun coHostLink(e: CalEvent): String {
        if (s.localOnly) return "https://chat.${s.community.domain}/join/demo-cohost-${e.d}"
        return api { it.coHostLink(e.groupId) }
    }

    // ---- meetings (web core/meetings.ts, 2026-11-12) ------------------------------------------------

    /**
     * A meeting made from CHANNEL: a members-only event with a closed chat, the members picked put
     * in it; then an account for each person added by name (once the chat is on the relay: tried a
     * few times; no connection: not at all), who are invited on a new version of the event. Returns the event's id (`d`).
     * Throws [ActionException]; [MeetingNamedException] (code `named`): the meeting is made, someone could not be added.
     */
    suspend fun createMeeting(channel: String, m: MeetingForm, announce: Boolean = false): String {
        s.refuseExtras(channel) // SPEC 19.88: not in a private group yet
        val d = EventLinks.newD(s.now())
        s.send(Meetings.create(channel, m, d, s.me, s.community.groupsRelay, s.community.mainRelay))
        // ANNOUNCE: its URL is sent in the channel it was made from (a card there), at once
        if (announce) s.postMessage(channel, EventLinks.url(s.community.domain, d))
        val named = m.named.filter { it.name.isNotBlank() }
        if (named.isEmpty()) return d
        // UI-76: offline, or a first try that can't reach the belfry, ends here at once (MeetingGuests)
        val added = MeetingGuests.add(named, s.status.value.online || s.localOnly, add = { n -> accountFor("ev-$d", n) })
        val keys = added.keys
        if (keys.isNotEmpty()) {
            // the new version needs the event as this device sees it: wait (2 s at most) for the snapshot that has it
            var e = world.calendar.firstOrNull { it.d == d }
            var waited = 0
            while (e == null && waited < 20) { delay(100); waited++; e = world.calendar.firstOrNull { it.d == d } }
            if (e != null) s.send(Meetings.invite(e, keys, world.group(e.groupId), s.community.groupsRelay, s.zoneId))
        }
        added.message?.let { throw MeetingNamedException(d, added.missing, added.offline, it) }
        return d
    }

    /**
     * An account for someone who isn't on the belfry (meetingguests.py): with an e-mail, the
     * account behind that address; without, one held by me until I hand it over. Returns its key;
     * the belfry puts it in the chat GROUPID. The demo makes a key and the join itself.
     */
    suspend fun accountFor(groupId: String, n: Named): String {
        val name = n.name.trim().take(100)
        val email = n.email?.trim()?.takeIf { it.isNotEmpty() }
        if (s.localOnly) {
            val pk = Random.hex(32)
            val tags = arrayListOf(listOf("h", groupId), listOf("p", pk, "member"), listOf("guest", ""), listOf("invited-by", s.me), listOf("name", name))
            if (email == null) tags.add(listOf("unsaved", "1"))
            s.addLocal(listOf(Demo.groups.signNow(EventTemplate(9000, "", tags, s.now()))))
            return pk
        }
        return api { it.meetingGuest(groupId, name, email) }
    }

    /** Invite more people (their keys) to a meeting: into its chat and on the event. */
    suspend fun invite(e: CalEvent, keys: List<String>) {
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        val drafts = Meetings.invite(now, keys, world.group(now.groupId), s.community.groupsRelay, s.zoneId)
        if (drafts.isNotEmpty()) s.send(drafts)
    }

    /** A host invites members to an event: on the event (a new version), and said in its chat. */
    suspend fun inviteTo(e: CalEvent, keys: List<String>) {
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        val fresh = keys.distinct().filter { it !in now.invited }
        if (fresh.isEmpty()) return
        val drafts = sh.belfry.core.model.EventInvites.version(now, fresh, world.group(now.groupId), s.community.groupsRelay, s.zoneId)
        if (drafts.isNotEmpty()) s.send(drafts)
        sh.belfry.core.model.EventInvites.message(now.groupId, fresh)?.let { s.send(it) }
    }

    /** A host takes someone off the meeting (out of its chat, off the event). */
    suspend fun uninvite(e: CalEvent, pubkey: String) {
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        val drafts = Meetings.uninvite(now, pubkey, world.group(now.groupId), s.community.groupsRelay, s.zoneId)
        if (drafts.isNotEmpty()) s.send(drafts)
    }

    /** Someone added by name joins the meeting: their account, invited. Returns their key. */
    suspend fun addByName(e: CalEvent, n: Named): String {
        val pk = accountFor(e.groupId, n)
        invite(e, listOf(pk))
        return pk
    }

    /** Hand a name-only account I made to its person: their address goes on it (they sign in with it). */
    suspend fun handOver(groupId: String, pubkey: String, email: String) {
        if (s.localOnly) {
            s.addLocal(listOf(Demo.groups.signNow(EventTemplate(1985, "", listOf(
                listOf("h", groupId), listOf("L", World.GUEST_NS), listOf("l", "saved", World.GUEST_NS), listOf("p", pubkey),
            ), s.now()))))
            return
        }
        api { it.meetingGuestTransfer(pubkey, email) }
    }

    /** A host marks someone as there, or not (a label in the meeting's chat). The same mark again: nothing sent. */
    suspend fun checkIn(e: CalEvent, pubkey: String, on: Boolean) {
        val now = world.calendar.firstOrNull { it.coord == e.coord } ?: e
        if (world.attendance(now)[pubkey] == on) return
        s.send(Meetings.checkIn(now, pubkey, on))
    }

    /** The event by its URL's last part: this device's, or null (ask [fetch]). */
    fun local(link: String): CalEvent? = world.eventByLink(link)

    // ---- the demo: what the belfry would publish --------------------------------------------------

    private fun demoIssue(e: CalEvent, pubkey: String, ticketD: String) {
        val ev = Demo.groups.signNow(EventTemplate(9000, "", listOf(
            listOf("h", e.groupId), listOf("p", pubkey, "member"), listOf("ticket", ticketD), listOf("paid", "free"), listOf("a", e.coord),
        ), s.now()))
        s.addLocal(listOf(ev))
    }

    companion object {
        /** A ticket id for a new ticket type. */
        fun newTicketId(): String = Random.hex(3)
        private const val K_INVITED_SEEN = "invited-seen"
        private const val KEPT_CODES = "kept-event-codes"
        private const val KEPT_APPS = "kept-event-applications"
    }
}
