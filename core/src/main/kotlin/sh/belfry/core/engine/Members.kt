package sh.belfry.core.engine

import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.runs
import sh.belfry.core.model.keepsSafe
import sh.belfry.core.model.noStewardHere
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Random
import sh.belfry.core.model.AcceptedHere
import sh.belfry.core.model.AcceptedMark
import sh.belfry.core.model.Actions
import sh.belfry.core.model.RefusedDecision
import sh.belfry.core.model.Req
import sh.belfry.core.model.ReqKind
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.Requests
import sh.belfry.core.model.Agreement
import sh.belfry.core.model.Application
import sh.belfry.core.model.AttendeeList
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.ChannelCategory
import sh.belfry.core.model.Charter
import sh.belfry.core.model.CheckInResult
import sh.belfry.core.model.Group
import sh.belfry.core.model.GroupRole
import sh.belfry.core.model.archive
import sh.belfry.core.model.channelLayout
import sh.belfry.core.model.charter
import sh.belfry.core.model.charterGroup
import sh.belfry.core.model.groupMeta
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.GuestMode
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.mayModerate
import sh.belfry.core.model.townChannels
import sh.belfry.core.model.vouch
import sh.belfry.core.net.AgentRequest
import sh.belfry.core.net.applyToJoin
import sh.belfry.core.net.mailForward
import sh.belfry.core.net.ApplyStatus
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.DirMember
import sh.belfry.core.net.EventsApi
import sh.belfry.core.net.GuestLink
import sh.belfry.core.net.JoinsAs
import sh.belfry.core.net.MembersApi
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.net.MembershipSettings
import sh.belfry.core.net.MyApplication
import sh.belfry.core.net.PublicAgreement
import sh.belfry.core.net.Role
import sh.belfry.core.net.RolesInfo
import sh.belfry.core.net.publicCharter
import sh.belfry.core.net.publicEvents
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull

/**
 * The belfry's people and its town for one [Session]: roles, membership settings, requests to
 * join (people, agents, vouches), the members directory, member links, a guest's request to
 * become a member, the public charter and events, the charter's actions, channel categories,
 * roles in a group, archiving, check-in. What the belfry answers is kept in the account's store
 * (offline first: a screen draws from the stored copy and refreshes it in the background). Every
 * write goes through [Session.apiCall] (refused in guest mode) or the outbox.
 */
class MembersService internal constructor(private val s: Session) {
    private val world get() = s.world.value
    private val demo: Boolean get() = s.localOnly

    // decisions held for Undo (UI-78; see [decide]): first, as the kept lists below leave them out
    private class Holding(val held: Held, val go: suspend () -> Unit, val back: () -> Unit) { var job: kotlinx.coroutines.Job? = null }
    private val holding = java.util.concurrent.ConcurrentHashMap<String, Holding>()

    private suspend fun <T> api(write: Boolean = true, block: suspend (MembersApi) -> T): T = s.apiCall(write) { block(MembersApi(it, s.signer)) }
    private suspend fun <T> events(write: Boolean = true, block: suspend (EventsApi) -> T): T = s.apiCall(write) { block(EventsApi(it, s.signer)) }

    private fun stored(key: String): JsonObject? = parseJsonOrNull(s.store.get(key) ?: "").obj()

    private val _roles = MutableStateFlow(stored(K_ROLES)?.let { RolesInfo.parse(it) } ?: RolesInfo())
    /** The belfry's roles and each member's (stored copy first). */
    val roles: StateFlow<RolesInfo> = _roles

    private val _membership = MutableStateFlow(stored(K_MEMBERSHIP)?.let { MembershipSettings.parse(it) } ?: MembershipSettings())
    val membership: StateFlow<MembershipSettings> = _membership

    private val _requests = MutableStateFlow(
        withoutQueued(Kept.read(s.store, Kept.REQUESTS, Kept::requests) ?: emptyList(), queuedDecisions()),
    )
    /** People asking to join the belfry (stewards; members while it accepts by vouches). Kept copy first (UI-72). */
    val requests: StateFlow<List<BelfryRequest>> = _requests

    private val _agentRequests = MutableStateFlow(
        (Kept.read(s.store, Kept.AGENT_REQUESTS, Kept::agentRequests) ?: emptyList()).let { l -> val q = queuedDecisions(); l.filter { "agent-request:${it.id}" !in q } },
    )
    val agentRequests: StateFlow<List<AgentRequest>> = _agentRequests

    private val _directory = MutableStateFlow(parseDirectory(stored(K_DIRECTORY)))
    /** Every member of the belfry (cached locally first, refreshed from the belfry when online). */
    val directory: StateFlow<List<DirMember>> = _directory

    private val _apply = MutableStateFlow(stored(K_APPLY)?.let { ApplyStatus.parse(it) })
    /** A guest's request to become a member, as last known (null: never asked). */
    val apply: StateFlow<ApplyStatus?> = _apply

    private val _publicCharter = MutableStateFlow(
        stored(K_PUBLIC_CHARTER)?.let { PublicAgreement.parseList(it) }?.map { it.agreement } ?: emptyList(),
    )
    /** The charter for those who can't read its group (guests, applicants). */
    val publicCharter: StateFlow<List<Agreement>> = _publicCharter

    private val _publicEvents = MutableStateFlow(Kept.read(s.store, Kept.PUBLIC_EVENTS) { Kept.publicEvents(it, s.community.domain) } ?: emptyList())
    /** The belfry's public events (a guest's Calendar). */
    val publicEvents: StateFlow<List<ApiEvent>> = _publicEvents

    /** The agreements to show: the group's own when I can read it, else the public copy. */
    fun charterRules(): List<Agreement> = world.charter().ifEmpty { _publicCharter.value }

    // ---- roles and membership (docs/roles.md, docs/membership.md) ----

    suspend fun refreshRoles(): RolesInfo {
        val r = if (demo) demoRoles() else api(write = false) { it.roles() }
        _roles.value = r
        s.store.set(K_ROLES, r.toJson().toString())
        return r
    }

    suspend fun saveRole(id: String?, label: String, description: String, makeDefault: Boolean?): RolesInfo {
        val r = if (demo) {
            val now = _roles.value
            val rid = id ?: ("role-" + Random.hex(3))
            val list = if (now.roles.any { it.id == rid }) now.roles.map { if (it.id == rid) it.copy(label = label.trim().take(40), description = description.trim().take(200)) else it }
            else now.roles.dropLast(1) + Role(rid, label.trim().take(40), description.trim().take(200)) + now.roles.last()
            val def = if (makeDefault == true) rid else now.defaultRole
            now.copy(roles = list.map { it.copy(isDefault = it.id == def) }, defaultRole = def)
        } else api { it.saveRole(id, label, description, makeDefault) }
        _roles.value = r
        s.store.set(K_ROLES, r.toJson().toString())
        return r
    }

    suspend fun deleteRole(id: String): RolesInfo {
        val r = if (demo) _roles.value.let { it.copy(roles = it.roles.filter { x -> x.id != id }) } else api { it.deleteRole(id) }
        _roles.value = r
        s.store.set(K_ROLES, r.toJson().toString())
        return r
    }

    /** A member's role; a saved guest becomes a member with it. */
    suspend fun setMemberRole(pubkey: String, role: String) {
        if (demo) {
            if (role == Role.ADMIN) s.setAdmin(pubkey, true) else if (pubkey in world.ctx.communityAdmins) s.setAdmin(pubkey, false)
        } else {
            api { it.setMemberRole(pubkey, role) }
            s.refreshCommunityQuietly()
        }
        _roles.value = _roles.value.let { it.copy(members = it.members + (pubkey to role)) }
        s.store.set(K_ROLES, _roles.value.toJson().toString())
    }

    suspend fun refreshMembership(): MembershipSettings {
        val m = if (demo) _membership.value.copy(admin = world.isCommunityAdmin, mayInviteMembers = world.isCommunityAdmin) else api(write = false) { it.membership() }
        _membership.value = m
        s.store.set(K_MEMBERSHIP, m.toJson().toString())
        return m
    }

    /** UI-73: shown at once, `POST /membership` from the outbox (absolute values: safe twice); the belfry's answer is kept. */
    suspend fun setMembership(invite: String? = null, accept: String? = null, vouches: Int? = null): MembershipSettings {
        val m = _membership.value.let { it.copy(invite = invite ?: it.invite, accept = accept ?: it.accept, vouches = (vouches ?: it.vouches).coerceIn(1, 5)) }
        if (!demo) s.queueCall("/membership", kotlinx.serialization.json.buildJsonObject {
            if (invite != null) put("invite", kotlinx.serialization.json.JsonPrimitive(invite))
            if (accept != null) put("accept", kotlinx.serialization.json.JsonPrimitive(accept))
            if (vouches != null) put("vouches", kotlinx.serialization.json.JsonPrimitive(vouches))
        }, "membership:" + listOfNotNull(invite?.let { "invite" }, accept?.let { "accept" }, vouches?.let { "vouches" }).joinToString(","))
        _membership.value = m
        s.store.set(K_MEMBERSHIP, m.toJson().toString())
        return m
    }

    /** The belfry's answer to a queued membership change, kept unless another change still waits. */
    internal fun tookMembership(answer: JsonObject?) {
        if (answer == null || s.store.outbox().any { it.callKey?.startsWith("membership:") == true && it.status == sh.belfry.core.outbox.OutboxStatus.QUEUED }) return
        val m = try { MembershipSettings.parse(answer) } catch (e: Exception) { return }
        _membership.value = m
        s.store.set(K_MEMBERSHIP, m.toJson().toString())
    }

    // ---- requests to join (people, agents) ----

    /**
     * Both lists, as far as I may see them (best effort: a member who can't see one gets it empty). Each is kept (UI-72) as
     * shown: after the queued decisions are left out. A refusal for who I am (not_admin, not_vouching, not_here) empties the
     * kept copy; no answer (offline, a timeout, a 5xx) keeps it.
     */
    suspend fun refreshRequests() {
        if (demo) {
            if (_requests.value.isEmpty() && world.isCommunityAdmin) _requests.value = DEMO_REQUESTS.map { r ->
                // stage 2: a request whose message the demo posted in `joining` (tag application = its id)
                val ev = world.messages(sh.belfry.core.model.Joining.ID).firstOrNull { m -> m.ev.tags.any { it.size >= 2 && it[0] == "application" && it[1] == r.id.toString() } }
                if (ev == null) r else r.copy(event = ev.id)
            }
            if (_agentRequests.value.isEmpty() && world.isCommunityAdmin) _agentRequests.value = DEMO_AGENTS
            return
        }
        var notAdmin = false
        try { setRequests(withoutQueued(api(write = false) { it.applications() }, queuedDecisions())) }
        catch (e: ActionException) {
            if (e.code in REFUSED_FOR_ME) setRequests(emptyList())
            notAdmin = e.code == "not_admin" || e.code == "not_here"
        }
        if (world.isCommunityAdmin) {
            try { setAgentRequests(api(write = false) { it.agentRequests() }.let { l -> val q = queuedDecisions(); l.filter { "agent-request:${it.id}" !in q } }) }
            catch (e: ActionException) { if (e.code in REFUSED_FOR_ME) setAgentRequests(emptyList()) }
        } else if (notAdmin) setAgentRequests(emptyList())
    }

    private fun setRequests(list: List<BelfryRequest>) {
        _requests.value = list
        if (!demo) Kept.put(s.store, Kept.REQUESTS, Kept.requestsJson(list))
    }

    private fun setAgentRequests(list: List<AgentRequest>) {
        _agentRequests.value = list
        if (!demo) Kept.put(s.store, Kept.AGENT_REQUESTS, Kept.agentRequestsJson(list))
    }

    /** The decisions still waiting in the outbox (UI-71): a refreshed list never puts their rows back. A refused one shows again. */
    private fun queuedDecisions(): Set<String> =
        s.store.outbox().filter { it.status == sh.belfry.core.outbox.OutboxStatus.QUEUED }.mapNotNullTo(HashSet()) { it.decides } +
            holding.keys.mapNotNull { Requests.decidesOf(it) }

    /**
     * Accept / Decline (UI-71): instant and offline. The row leaves at once; the call waits in the outbox (signed when it
     * goes, tried again on 5xx / no connection; `decided` means done). SRV-67: the belfry answers at once and does the work
     * behind it; a request it could not carry out comes back in the list with `failed`.
     */
    suspend fun decide(r: BelfryRequest, approve: Boolean) {
        if (!demo) s.queueApi(Outbox.DECIDE_APPLICATION, MembersApi.decideBody(r.id, approve), Outbox.DECIDE_KIND, listOf(listOf("d", "application:${r.id}")))
        setRequests(_requests.value.filter { it.id != r.id })
    }

    /** Vouch (or take it back); true when they got in by it. */
    suspend fun vouch(r: BelfryRequest, on: Boolean): Boolean {
        val accepted = if (demo) false else api { it.vouchApplication(r.id, on) }
        setRequests(if (accepted) _requests.value.filter { it.id != r.id }
        else _requests.value.map { if (it.id == r.id) it.copy(vouched = on, vouches = (it.vouches + if (on) 1 else -1).coerceAtLeast(0)) else it })
        return accepted
    }

    /** The 👍 chip (ONB-84): vouch for R, or take it back (a belfry request through the belfry; a group's as its label). */
    /** Any emoji on a request's message, `joining`'s kind 9 or a group's 9021 (`k` = its kind; a 👍 on a belfry request is a vouch). */
    suspend fun react(r: Req, emoji: String) {
        val t = r.thread ?: return
        s.toggleReaction(t.group, t.id, t.author, emoji, t.kind)
    }

    /**
     * A reply in the request's thread: a 1111 in its group (`E` / `e` = the request, `K` / `k` = its kind), through the outbox.
     * In `joining` the person asking reads it on their waiting screen; a group's request has no such view (ONB-89).
     */
    /** A member's reply on a request (a 1111, UI-84: everything a thread reply carries — @ as nostr:npub + p, files as imeta). */
    suspend fun reply(r: Req, text: String, files: List<NewAttachment> = emptyList(), picked: List<Pair<String, String>> = emptyList(), preview: List<sh.belfry.core.nostr.Tag> = emptyList()) {
        val t = r.thread ?: return
        val clean = sh.belfry.core.model.Mentions.substitute(text, picked).trim().take(2000)
        if (clean.isEmpty() && files.isEmpty()) return
        s.send(sh.belfry.core.model.Actions.postThreadReply(t.group, t.id, t.author, t.kind, clean).let { d -> d.copy(tags = d.tags + LinkPreviewService.onSend(preview)) }, files)
    }

    suspend fun vouch(r: Req, on: Boolean) {
        // stage 2 (docs/join-requests.md §3): with its message here, my vouch is my own 👍 on it (kind 7 / 5, the outbox)
        val t = r.thread
        if (r.kind == ReqKind.PERSON && t != null) {
            if (on != t.mineThumb) s.toggleReaction(sh.belfry.core.model.Joining.ID, t.id, t.author, RequestText.THUMB)
            return
        }
        when (r.kind) {
            ReqKind.PERSON -> {
                val p = _requests.value.firstOrNull { it.id == r.id } ?: throw ActionException("not_found", MembersApi.REQUEST_ERRORS.getValue("not_found"))
                vouch(p, on)
                // who vouched: mine at once (the belfry's own list says so at the next read)
                setRequests(_requests.value.map { x ->
                    if (x.id != p.id) x else x.copy(vouchesBy = x.vouchesBy.filter { it.pubkey != world.me } + if (on) listOf(sh.belfry.core.net.Voucher(world.me, "", s.now())) else emptyList())
                })
            }
            else -> {
                val g = r.groupId?.let { world.group(it) } ?: return
                val a = g.applications.firstOrNull { it.pubkey == r.pubkey } ?: return
                vouchInGroup(g, a, on)
            }
        }
    }

    /** Let an agent in (or not), the same way as [decide]. */
    suspend fun decideAgent(r: AgentRequest, approve: Boolean) {
        if (!demo) s.queueApi(Outbox.DECIDE_AGENT, MembersApi.decideBody(r.id, approve), Outbox.DECIDE_KIND, listOf(listOf("d", "agent-request:${r.id}")))
        setAgentRequests(_agentRequests.value.filter { it.id != r.id })
    }

    /**
     * Accept or decline someone asking to join closed group G, through the belfry (every admin,
     * admins by role too; round 6 channels/closed-requests). Instant and offline (UI-71): queued as
     * `POST /group-requests/decide`, shown meanwhile as its 9000 / 9001 (they are in, or the request
     * is gone); a refusal shows the request again. The demo writes the 9000 / 9001 itself.
     */
    suspend fun decideGroupRequest(g: Group, pubkey: String, approve: Boolean) {
        // an event's requests are answered on the event (the belfry refuses them with `event`): its own 9000 / 9001
        if (g.isEvent) {
            // with the ticket they asked for: a 9000 without it lets them in with none
            val e = world.calendar.firstOrNull { it.groupId == g.id }
            val a = e?.let { world.eventPeople(it).applications.firstOrNull { x -> x.pubkey == pubkey } }
            if (e != null && a != null) { s.events.decide(e, pubkey, approve, a.ticket.takeIf { approve }, a.ev.takeIf { approve }); return }
        }
        if (demo || g.isEvent) { s.send(if (approve) Actions.admit(g.id, pubkey) else Actions.decline(g.id, pubkey)); return }
        s.queueApi(Outbox.DECIDE_GROUP, MembersApi.groupDecideBody(g.id, pubkey, approve), if (approve) 9000 else 9001, listOf(listOf("h", g.id), listOf("p", pubkey)))
    }

    // ---- Undo, accepted here, refused (UI-78; boards home/members-request-swipe, -request-undo, home/members-accepted,
    // -failed; the web's src/core/requests.ts hold / undoDecision / acceptedHere, chat effd96a) ----

    /** A decision shown at once and held for Undo ([Requests.UNDO_MS]); only when Undo lapses does it go to the outbox. */
    data class Held(val key: String, val line: String, val approve: Boolean, val until: Long)
    private val _held = MutableStateFlow<List<Held>>(emptyList())
    /** The decisions held for Undo, oldest first (the Undo bar shows the newest). */
    val held: StateFlow<List<Held>> = _held
    /** How long Undo lasts (8 s; a test seam, also for the app's tests). */
    var undoMs: Long = Requests.UNDO_MS

    private fun publishHeld() { _held.value = holding.values.map { it.held }.sortedBy { it.until } }

    /**
     * Accept or decline R (any kind): at once on screen. NOW (Try again on a refused one): straight to the outbox; otherwise
     * held 8 s for Undo first, then queued. Leaving the app sends what is held ([flushHeld]); Undo sends nothing.
     */
    suspend fun decide(r: Req, approve: Boolean, now: Boolean = false) {
        val g = r.groupId?.let { world.group(it) }
        val go: suspend () -> Unit = {
            when (r.kind) {
                ReqKind.PERSON -> (_requests.value.firstOrNull { it.id == r.id } ?: heldRows[r.key])?.let { queueDecision(it, approve) }
                ReqKind.AGENT -> (_agentRequests.value.firstOrNull { it.id == r.id } ?: heldAgents[r.key])?.let { queueAgentDecision(it, approve) }
                ReqKind.GROUP, ReqKind.EVENT -> if (g != null && r.pubkey != null) decideGroupRequest(g, r.pubkey, approve)
            }
            Unit
        }
        dropRefused(r.key)
        if (now) { go(); return }
        s.guardWrite()
        // the row leaves at once (a belfry or agent row from its list, kept here for Undo; a group's is hidden by its key)
        var back: () -> Unit = {}
        if (r.kind == ReqKind.PERSON) {
            val i = _requests.value.indexOfFirst { it.id == r.id }
            val p = _requests.value.getOrNull(i)
            if (p != null) {
                heldRows[r.key] = p
                setRequests(_requests.value.filter { it.id != r.id })
                back = {
                    if (heldRows.remove(r.key) != null && _requests.value.none { it.id == p.id }) {
                        val l = _requests.value.toMutableList(); l.add(i.coerceIn(0, l.size), p); setRequests(l)
                    }
                }
            }
        } else if (r.kind == ReqKind.AGENT) {
            val i = _agentRequests.value.indexOfFirst { it.id == r.id }
            val a = _agentRequests.value.getOrNull(i)
            if (a != null) {
                heldAgents[r.key] = a
                setAgentRequests(_agentRequests.value.filter { it.id != r.id })
                back = {
                    if (heldAgents.remove(r.key) != null && _agentRequests.value.none { it.id == a.id }) {
                        val l = _agentRequests.value.toMutableList(); l.add(i.coerceIn(0, l.size), a); setAgentRequests(l)
                    }
                }
            }
        }
        val accepted = if (approve && !r.isAgent) AcceptedHere(r.key, r.name, r.pubkey, r.groupId, s.now()) else null
        hold(r.key, RequestText.undoLine(r, approve), approve, accepted, back, go)
    }

    private val heldRows = java.util.concurrent.ConcurrentHashMap<String, BelfryRequest>()
    private val heldAgents = java.util.concurrent.ConcurrentHashMap<String, AgentRequest>()

    private fun hold(key: String, line: String, approve: Boolean, accepted: AcceptedHere?, back: () -> Unit, go: suspend () -> Unit) {
        holding.remove(key)?.job?.cancel()
        val h = Holding(Held(key, line, approve, System.currentTimeMillis() + undoMs), go, back)
        holding[key] = h
        if (accepted != null) addAccepted(accepted)
        publishHeld()
        h.job = s.launch {
            delay(undoMs)
            if (holding.remove(key, h)) { publishHeld(); send(key, h) }
        }
    }

    private suspend fun send(key: String, h: Holding) {
        try { h.go() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { h.back(); dropAccepted(key) }
        heldRows.remove(key); heldAgents.remove(key)
    }

    /** Undo: nothing was sent; the request is back as it was. */
    fun undo(key: String) {
        val h = holding.remove(key) ?: return
        h.job?.cancel()
        h.back()
        dropAccepted(key)
        publishHeld()
    }

    /** The app goes to the background: what is held goes now (never lost, never sent twice). */
    fun flushHeld() {
        for (key in holding.keys.toList()) {
            val h = holding.remove(key) ?: continue
            h.job?.cancel()
            s.launch { send(key, h) }
        }
        publishHeld()
    }

    /** The keys of requests answered here and not shown as waiting: held for Undo. */
    fun hiddenKeys(): Set<String> = holding.keys.toSet()

    private suspend fun queueDecision(r: BelfryRequest, approve: Boolean) {
        if (!demo) s.queueApi(Outbox.DECIDE_APPLICATION, MembersApi.decideBody(r.id, approve), Outbox.DECIDE_KIND, listOf(listOf("d", "application:${r.id}")))
        setRequests(_requests.value.filter { it.id != r.id })
    }

    private suspend fun queueAgentDecision(r: AgentRequest, approve: Boolean) {
        if (!demo) s.queueApi(Outbox.DECIDE_AGENT, MembersApi.decideBody(r.id, approve), Outbox.DECIDE_KIND, listOf(listOf("d", "agent-request:${r.id}")))
        setAgentRequests(_agentRequests.value.filter { it.id != r.id })
    }

    // people accepted here lately: in the list at once, "Accepted by you", kept a day on this device
    private val _accepted = MutableStateFlow(readAccepted())
    val accepted: StateFlow<List<AcceptedHere>> = _accepted

    private fun readAccepted(): List<AcceptedHere> = (parseJsonOrNull(s.store.get(K_ACCEPTED) ?: "") as? JsonArray)?.mapNotNull { el ->
        val o = el.obj() ?: return@mapNotNull null
        val key = (o["key"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        AcceptedHere(key, (o["name"] as? JsonPrimitive)?.content ?: "", (o["pubkey"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            (o["group"] as? JsonPrimitive)?.takeIf { it.isString }?.content, (o["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0)
    } ?: emptyList()

    private fun writeAccepted(list: List<AcceptedHere>) {
        _accepted.value = list
        if (demo) return
        try {
            s.store.set(K_ACCEPTED, JsonArray(list.map { a ->
                buildJsonObject {
                    put("key", JsonPrimitive(a.key)); put("name", JsonPrimitive(a.name)); a.pubkey?.let { put("pubkey", JsonPrimitive(it)) }
                    a.group?.let { put("group", JsonPrimitive(it)) }; put("at", JsonPrimitive(a.at))
                }
            }).toString())
        } catch (e: Exception) { }
    }

    private fun addAccepted(a: AcceptedHere) = writeAccepted(_accepted.value.filter { it.key != a.key } + a)
    private fun dropAccepted(key: String) { if (_accepted.value.any { it.key == key }) writeAccepted(_accepted.value.filter { it.key != key }) }

    /**
     * People I accepted here lately (in GROUP, or the belfry's when null) who are not shown as members for real yet: a day
     * at most; a belfry's until the directory has them, a group's until its own list has them and nothing waits to be sent.
     */
    fun acceptedHere(group: String?, members: Set<String>, names: Set<String> = emptySet()): List<AcceptedHere> {
        val now = s.now()
        return _accepted.value.filter { a ->
            if (a.group != group || now - a.at >= Requests.ACCEPTED_KEEP_S) return@filter false
            if (acceptedMark(a) != AcceptedMark.ONE) return@filter true // held or queued: shown as accepted
            // sent: a group's 9000 shows them as members; the belfry's directory once it has them
            group == null && !(a.pubkey != null && a.pubkey in members) && !(a.name.isNotEmpty() && a.name.lowercase() in names)
        }
    }

    /** The mark on an accepted row: none while Undo runs, the clock while its call waits in the outbox, else one tick. */
    fun acceptedMark(a: AcceptedHere): AcceptedMark = when {
        holding.containsKey(a.key) -> AcceptedMark.NONE
        queuedFor(a.key) -> AcceptedMark.CLOCK
        else -> AcceptedMark.ONE
    }

    private fun queuedFor(key: String): Boolean {
        val q = s.store.outbox().filter { it.status == sh.belfry.core.outbox.OutboxStatus.QUEUED }
        Requests.decidesOf(key)?.let { d -> return q.any { it.decides == d } }
        val (g, pk) = Requests.groupOf(key) ?: return false
        return q.any { (it.kind == 9000 || it.kind == 9001) && it.tags.any { t -> t.size >= 2 && t[0] == "h" && t[1] == g } && it.tags.any { t -> t.size >= 2 && t[0] == "p" && t[1] == pk } }
    }

    /** Decisions the belfry refused for good (their outbox items, kept FAILED): the rows are back with the red mark. */
    fun refused(): Map<String, RefusedDecision> = s.store.outbox().filter { it.isDecision && it.status == sh.belfry.core.outbox.OutboxStatus.FAILED }.mapNotNull { o ->
        val body = parseJsonOrNull(o.body ?: "").obj()
        val key = o.decides?.let { d ->
            when {
                d.startsWith("application:") -> Requests.personKey(d.removePrefix("application:").toIntOrNull() ?: return@mapNotNull null)
                d.startsWith("agent-request:") -> Requests.agentKey(d.removePrefix("agent-request:").toIntOrNull() ?: return@mapNotNull null)
                else -> null
            }
        } ?: run {
            val g = (body?.get("channel") as? JsonPrimitive)?.content ?: return@mapNotNull null
            val pk = (body["pubkey"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            Requests.groupKey(g, pk)
        }
        val approve = (body?.get("approve") as? JsonPrimitive)?.content == "true" || (body?.get("action") as? JsonPrimitive)?.content == "approve"
        val code = Outbox.refusalCode(o.error)
        val why = code?.let { MembersApi.REQUEST_ERRORS[it] ?: MembersApi.GROUP_REQUEST_ERRORS[it] }?.takeIf { code != "invalid" } ?: RequestText.DID_NOT_GO
        RefusedDecision(key, approve, why, o.localId)
    }.associateBy { it.key }

    /** Discard a refusal: the row stays, without its line (the refused item leaves the outbox). */
    suspend fun discardRefusal(key: String) { refused()[key]?.let { s.discard(it.localId) } }

    private suspend fun dropRefused(key: String) { refused()[key]?.let { s.discard(it.localId) } }

    /** Vouch for a request to join a closed group (a label in the group), then ask the belfry to count. */
    suspend fun vouchInGroup(g: Group, a: Application, on: Boolean) {
        s.send(Actions.vouch(g.id, a.ev.id, a.pubkey, on))
        // Best effort: the vouch event is already queued in the outbox; offline it still succeeds
        if (!demo) try { api { it.checkGroupRequests(g.id) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
    }

    // ---- the directory ----

    suspend fun refreshDirectory(): List<DirMember> {
        val w = world
        val list = if (demo) {
            val people = (w.group("general")?.members ?: emptySet()).filter { !w.isGuest(it) && !w.isAgent(it) }
            people.map { pk ->
                DirMember(pk, w.realName(pk), if (pk in w.ctx.communityAdmins) Role.ADMIN else Role.MEMBER,
                    w.ctx.agents.filterValues { it == pk }.keys.sorted().map { it to w.realName(it) })
            }
        } else api(write = false) { it.directory() }
        _directory.value = list
        if (!demo) try { s.store.set(K_DIRECTORY, serializeDirectory(list)) } catch (e: Exception) { }
        return list
    }

    private fun serializeDirectory(list: List<DirMember>): String = buildJsonObject {
        put("members", JsonArray(list.map { m ->
            buildJsonObject {
                put("pubkey", JsonPrimitive(m.pubkey))
                put("name", JsonPrimitive(m.name))
                m.role?.let { put("role", JsonPrimitive(it)) }
                put("agents", JsonArray(m.agents.map { (pk, n) -> buildJsonObject { put("pubkey", JsonPrimitive(pk)); put("name", JsonPrimitive(n)) } }))
            }
        }))
    }.toString()

    private fun parseDirectory(o: JsonObject?): List<DirMember> {
        val arr = (o?.get("members") as? JsonArray) ?: return emptyList()
        return arr.mapNotNull { el ->
            val m = el.obj() ?: return@mapNotNull null
            val pk = (m["pubkey"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val name = (m["name"] as? JsonPrimitive)?.content ?: ""
            val role = (m["role"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val agents = (m["agents"] as? JsonArray)?.mapNotNull { a ->
                val ao = a.obj() ?: return@mapNotNull null
                val apk = (ao["pubkey"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val an = (ao["name"] as? JsonPrimitive)?.content ?: ""
                apk to an
            } ?: emptyList()
            DirMember(pk, name, role, agents)
        }
    }

    // ---- links (docs/roles.md: guests for 1 / 7 / 30 days, my agent, members with a role) ----

    suspend fun createInvite(channel: String, who: JoinsAs, people: Int, linkDays: Int): GuestLink {
        if (demo) {
            s.checkWrite()
            val token = "demo-" + Random.hex(12)
            val d = s.community.domain
            return GuestLink("https://chat.$d/join/$token", "https://belfry.$d/invite/$token.md",
                (who as? JoinsAs.Guest)?.days ?: 0, who.people(people), linkDays, null, who is JoinsAs.Agent)
        }
        return api { it.createInvite(channel, who, people, linkDays) }
    }

    // ---- a guest asks to become a member (guestapply.py) ----

    suspend fun guestApply(answer: String, agreed: List<String>): ApplyStatus {
        val st = if (demo) {
            s.checkWrite(); delay(300)
            ApplyStatus(MyApplication(1, "new", 0, if (_membership.value.accept == "vouches") _membership.value.vouches else 0, emptyList()), null, _membership.value.accept)
        } else try {
            api { it.guestApply(answer, agreed) }
        } catch (e: ActionException) {
            // `not_guest`: this key holds no guest pass. Unless the register says I am a guest
            // or nobody at all, that is a member (a member link, an admin): no error, the belfry opens
            if (e.code != "not_guest") throw e
            if (s.registerSaysMember() == false) throw ActionException("gone", MembersApi.APPLY_ERRORS.getValue("gone"))
            s.becameMember(null)
            throw ActionException(GuestMode.ALREADY_MEMBER, GuestMode.ALREADY_MEMBER_TEXT)
        }
        keepApply(st)
        return st
    }

    suspend fun refreshApply(): ApplyStatus? {
        if (demo) return _apply.value
        val st = api(write = false) { it.applyStatus() }
        keepApply(st)
        return st
    }

    private fun keepApply(st: ApplyStatus) {
        _apply.value = st
        s.store.set(K_APPLY, st.toJson().toString())
    }

    // ---- forwarding a channel's e-mails (docs/mail.md "Forwarding") ----

    private val demoForwards = HashMap<String, sh.belfry.core.net.MailForward>()

    /** CHANNEL's forward as the belfry has it (null: none), kept for [keptMailForward]. The demo keeps one on this device. */
    suspend fun mailForward(channel: String): sh.belfry.core.net.MailForward? =
        if (demo) demoForwards[channel] else s.apiCall(write = false) { it.mailForward(s.signer, buildJsonObject { put("channel", JsonPrimitive(channel)) }) }.also { Kept.keepForward(s.store, channel, it) }

    /** UI-72: CHANNEL's forward as last answered here (its value null: none); null when never read on this device. */
    fun keptMailForward(channel: String): KeptAnswer<sh.belfry.core.net.MailForward>? = if (demo) KeptAnswer(demoForwards[channel]) else Kept.forward(s.store, channel)

    /** Set ADDRESS (pending until the outside address confirms) or turn it off (null). */
    suspend fun setMailForward(channel: String, address: String?): sh.belfry.core.net.MailForward? {
        if (demo) {
            if (address == null) { demoForwards.remove(channel); return null }
            val f = sh.belfry.core.net.MailForward(address.trim(), false, s.me, s.now(), false)
            demoForwards[channel] = f
            return f
        }
        return s.apiCall(write = true) { it.mailForward(s.signer, buildJsonObject { put("channel", JsonPrimitive(channel)); put("address", if (address == null) kotlinx.serialization.json.JsonNull else JsonPrimitive(address.trim())) }) }
            .also { Kept.keepForward(s.store, channel, it) }
    }

    suspend fun resendMailForward(channel: String): sh.belfry.core.net.MailForward? =
        if (demo) demoForwards[channel] else s.apiCall(write = true) { it.mailForward(s.signer, buildJsonObject { put("channel", JsonPrimitive(channel)); put("resend", JsonPrimitive(true)) }) }
            .also { Kept.keepForward(s.store, channel, it) }

    // ---- the public charter and events (no auth) ----

    /**
     * Logged in with an address that isn't a member's (onboarding/no-link, as the web's
     * MembershipScreen): the charter to tick, the e-mail the belfry knows for me (null when it
     * says none), and `POST /apply`. The demo answers itself.
     */
    suspend fun charterToApply(): List<sh.belfry.core.net.PublicAgreement> =
        if (demo) world.charter().mapIndexed { i, a -> sh.belfry.core.net.PublicAgreement(a.id, a.title, a.about, i, 0, 0) }
        else s.apiCall(write = false) { it.publicCharter() }.also { keepPublicCharter(it) }

    /** UI-72: the public charter as last read here (the same copy as [publicCharter]); empty when never read. */
    fun keptCharterToApply(): List<sh.belfry.core.net.PublicAgreement> =
        if (demo) emptyList() else stored(K_PUBLIC_CHARTER)?.let { PublicAgreement.parseList(it) } ?: emptyList()

    suspend fun myEmail(): String? = try { s.follows().email.trim().ifEmpty { null } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    suspend fun applyToJoin(email: String, motivation: String, agreed: List<String>) {
        if (demo) return
        s.apiCall(write = false) { it.applyToJoin(email, motivation, agreed) }
    }


    suspend fun refreshPublicCharter(): List<Agreement> {
        if (demo) return _publicCharter.value.ifEmpty { world.charter().also { _publicCharter.value = it } }
        val list = s.apiCall(write = false) { it.publicCharter() }
        keepPublicCharter(list)
        return _publicCharter.value
    }

    private fun keepPublicCharter(list: List<PublicAgreement>) {
        _publicCharter.value = list.map { it.agreement }
        s.store.set(K_PUBLIC_CHARTER, JsonObject(mapOf("agreements" to JsonArray(list.map { a ->
            buildJsonObject {
                put("id", JsonPrimitive(a.id)); put("title", JsonPrimitive(a.title)); put("about", JsonPrimitive(a.about))
                a.order?.let { put("order", JsonPrimitive(it)) }; put("added", JsonPrimitive(a.added)); put("text_at", JsonPrimitive(a.textAt))
            }
        }))).toString())
    }

    suspend fun refreshPublicEvents(): List<ApiEvent> {
        if (demo) return _publicEvents.value
        val raw = s.apiCall(write = false) { it.publicEvents(s.now() - 86400) }
        val list = raw.mapNotNull { EventsApi.parse(it, s.community.domain) }
        _publicEvents.value = list
        Kept.put(s.store, Kept.PUBLIC_EVENTS, Kept.publicEventsJson(raw))
        return list
    }

    // ---- the charter (SPEC 19.32) ----

    /** A steward writes an agreement; the first one makes the charter's group. */
    suspend fun addAgreement(title: String, about: String) {
        val w = world
        val drafts = ArrayList<sh.belfry.core.model.Draft>()
        if (w.charterGroup == null) drafts.addAll(Charter.create())
        val order = (w.charter().map { if (it.order == Int.MAX_VALUE) 0 else it.order }.maxOrNull() ?: 0) + 1
        drafts.add(Charter.add(title, about, order))
        s.send(drafts)
    }

    suspend fun editAgreement(a: Agreement, title: String, about: String, order: Int = a.order) {
        s.send(Charter.edit(a.id, title, about, if (order == Int.MAX_VALUE) 0 else order))
    }

    suspend fun removeAgreement(a: Agreement) { s.send(Charter.remove(a.id)) }

    /**
     * My tick on A (ONB-102): a 👍 reaction; taking it back deletes my live reactions on it. When my only tick is an older
     * 2101 `done` (no live reaction), taking it back is a 2101 `undone` (the lead, 2026-12-15, as iOS and the server).
     */
    suspend fun agree(a: Agreement, on: Boolean) {
        if (on) { s.send(Charter.agree(a)); return }
        val mine = world.myCharterReactions(a.id)
        s.send(Charter.unagree(mine) ?: Charter.legacyTick(a.id, false))
    }

    /** Moves agreement A up (-1) or down (+1): edits with the new orders of the two that swap. */
    suspend fun moveAgreement(a: Agreement, by: Int) {
        val list = world.charter()
        val i = list.indexOfFirst { it.id == a.id }
        val j = i + by
        if (i < 0 || j !in list.indices) return
        val b = list[j]
        s.send(listOf(Charter.edit(a.id, a.title, a.about, j + 1), Charter.edit(b.id, b.title, b.about, i + 1)))
    }

    // ---- channel categories (SPEC 19.34) ----

    /** A belfry admin's new arrangement of the town's channels: the order event at once. */
    suspend fun setChannelLayout(cats: List<ChannelCategory>) {
        val w = world
        val d = Actions.channelLayout(cats, w.channelLayoutRead, w.townChannels().map { it.id }.toSet())
        // every key it does not write stays (`pinned`, docs/one-shape.md §1)
        val prev = sh.belfry.core.nostr.parseJsonOrNull(w.channelOrderContent ?: "").obj()
        val next = sh.belfry.core.nostr.parseJsonOrNull(d.content).obj()
        s.send(if (prev != null && next != null) d.copy(content = kotlinx.serialization.json.JsonObject(prev + next).toString()) else d)
    }

    // ---- archiving and roles in a group (SPEC 19.29, 19.30) ----

    /**
     * Archive / unarchive G. Those the relay lets edit publish the 9002 themselves; an admin by
     * role asks the belfry, then the change is looked for for 5 s (or trusted from its answer).
     * Throws ActionException `update_needed` when a belfry from before archiving changed nothing.
     */
    suspend fun setArchived(g: Group, on: Boolean) {
        if (world.mayModerate(g) || demo) {
            s.send(Actions.archive(g, on))
            return
        }
        val said = events { it.groupMeta(g.id, archived = on) }
        if (said == on) return
        repeat(10) {
            delay(500)
            if (world.group(g.id)?.archived == on) return
        }
        throw ActionException("update_needed", "This belfry can’t archive yet: it needs an update.")
    }

    /**
     * What the belfry says of my powers in closed group G ("Who runs a closed group"): read, never queued; null when it can't
     * be asked (offline, an older belfry): the screens then go by what the device knows. The demo answers from the world.
     */
    suspend fun groupPowers(groupId: String): sh.belfry.core.model.GroupPowers? {
        if (demo) {
            val g = world.group(groupId) ?: return null
            val runs = world.runs(g)
            return sh.belfry.core.model.GroupPowers(groupId, g.closed, runs, world.keepsSafe(g),
                appoint = !runs && world.isCommunityAdmin && world.noStewardHere(g), stewards = g.ownStewards.filter { it in g.members }.sorted())
        }
        return try { api(write = false) { it.groupPowers(groupId) } } catch (e: Exception) { null }
    }

    /** Deletes an empty channel (the belfry publishes the 9008; the demo writes it itself). */
    suspend fun deleteGroup(groupId: String) {
        if (demo) { s.checkWrite(); s.addLocalEvents(listOf(demoEvent(world.ctx.groupsKey ?: s.me, 9008, listOf(listOf("h", groupId))))); return }
        api { it.deleteGroup(groupId) }
        s.checkPresence(force = true)
    }

    /**
     * A group's name / description / access, kept with every other setting. Returns at once
     * (SPEC 19.37): those the relay lets edit queue the 9002; an admin by role queues
     * `POST /group-meta` in the outbox. Both show the change at once; a final refusal shows in
     * the channel's header ([World.failedSettings]).
     */
    suspend fun saveGroupMeta(g: Group, name: String? = null, about: String? = null, closed: Boolean? = null, prompt: String? = null, vouches: Int? = null, isPrivate: Boolean? = null, tags: List<String>? = null, expenses: List<String>? = null) {
        val d = Actions.groupMeta(g, name = name, about = about, closed = closed, prompt = prompt, vouches = vouches, isPrivate = isPrivate, tagsNew = tags, expenses = expenses)
        if (world.mayModerate(g) || demo) { s.send(d); return }
        val body = kotlinx.serialization.json.buildJsonObject {
            put("channel", kotlinx.serialization.json.JsonPrimitive(g.id))
            if (name != null) put("name", kotlinx.serialization.json.JsonPrimitive(name))
            if (about != null) put("about", kotlinx.serialization.json.JsonPrimitive(about))
            if (closed != null && (closed || !g.isPrivate)) put("closed", kotlinx.serialization.json.JsonPrimitive(closed))
            if (prompt != null) put("prompt", kotlinx.serialization.json.JsonPrimitive(prompt))
            // SPEC 19.59: `private` next to `closed`
            if (isPrivate != null && (isPrivate || !g.isPrivate)) put("private", kotlinx.serialization.json.JsonPrimitive(isPrivate))
            // CH-123: a group's hashtags
            if (expenses != null) put("expenses", kotlinx.serialization.json.buildJsonObject { put("who", kotlinx.serialization.json.JsonPrimitive(expenses[1])); put("unit", kotlinx.serialization.json.JsonPrimitive(expenses[2])) })
            if (tags != null) put("tags", kotlinx.serialization.json.JsonArray(sh.belfry.core.model.GroupTags.clean(tags).map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
        s.queueApi("/group-meta", body, d.kind, d.tags)
    }

    /** PUBKEY's role in a channel, group or event (`POST /group-roles`); the demo writes what the belfry would. */
    suspend fun setGroupRole(groupId: String, pubkey: String, role: GroupRole): GroupRole {
        if (demo) {
            s.checkWrite()
            val key = world.ctx.groupsKey
            val ev = when (role) {
                GroupRole.ADMIN -> demoEvent(key ?: s.me, 9000, listOf(listOf("h", groupId), listOf("p", pubkey, "admin")))
                GroupRole.MEMBER -> demoEvent(key ?: s.me, 9000, listOf(listOf("h", groupId), listOf("p", pubkey), listOf("role", "member")))
                GroupRole.STEWARD -> demoEvent(key ?: s.me, 1985, listOf(listOf("h", groupId), listOf("L", "belfry/group-role"), listOf("l", "steward", "belfry/group-role"), listOf("p", pubkey), listOf("by", s.me)))
            }
            val extra = if (role != GroupRole.STEWARD) listOf(demoEvent(key ?: s.me, 1985, listOf(listOf("h", groupId), listOf("L", "belfry/group-role"), listOf("l", "none", "belfry/group-role"), listOf("p", pubkey), listOf("by", s.me)))) else emptyList()
            s.addLocalEvents(listOf(ev) + extra)
            return role
        }
        // UI-73: recorded at once (shown by [pendingGroupRole]), sent from the outbox; a refusal shows on the profile
        s.queueCall("/group-roles", EventsApi.groupRoleBody(groupId, pubkey, role.key), groupRoleKey(groupId, pubkey))
        return role
    }

    /** The role a queued (not refused) change gives PUBKEY in GROUP_ID, until the belfry's events say so; else null. */
    fun pendingGroupRole(groupId: String, pubkey: String): GroupRole? {
        val item = world.outboxItems.firstOrNull { it.callKey == groupRoleKey(groupId, pubkey) && it.status == sh.belfry.core.outbox.OutboxStatus.QUEUED } ?: return null
        val r = parseJsonOrNull(item.body ?: "").obj()?.get("role")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        return GroupRole.entries.firstOrNull { it.key == r }
    }

    /** Why the belfry refused the last role change for PUBKEY in GROUP_ID (fixed words), else null. */
    fun refusedGroupRole(groupId: String, pubkey: String): String? {
        val item = world.outboxItems.firstOrNull { it.callKey == groupRoleKey(groupId, pubkey) && it.status == sh.belfry.core.outbox.OutboxStatus.FAILED } ?: return null
        return EventsApi.roleWords(sh.belfry.core.outbox.Outbox.refusalCode(item.error))
    }

    /** Take PUBKEY out of a group: through the belfry, or (an older belfry) my own 9001. */
    suspend fun removeFromGroup(groupId: String, pubkey: String) {
        if (demo) { s.send(Actions.decline(groupId, pubkey)); return }
        // UI-73: from the outbox; an older belfry (no `removed`) gets my own 9001 instead ([Session] on its refusal)
        s.queueCall("/group-roles", EventsApi.groupRoleBody(groupId, pubkey, "removed"), groupRoleKey(groupId, pubkey))
    }

    // ---- check-in (SPEC 19.29) ----

    suspend fun attendees(d: String): AttendeeList = events(write = false) { it.attendees(d) }

    suspend fun checkIn(d: String, code: String? = null, pubkey: String? = null, undo: Boolean = false, peek: Boolean = false): CheckInResult =
        events(write = !peek) { it.checkIn(d, code, pubkey, undo, peek) }

    private var demoN = 0
    private fun demoEvent(pubkey: String, kind: Int, tags: List<List<String>>): sh.belfry.core.nostr.Event {
        demoN += 1
        return sh.belfry.core.nostr.Event("demo-role-" + Random.hex(6), pubkey, s.now() + demoN, kind, tags, "")
    }

    private fun demoRoles(): RolesInfo {
        val w = world
        val members = HashMap<String, String>()
        for (pk in w.group("general")?.members ?: emptySet()) if (!w.isGuest(pk) && !w.isAgent(pk)) members[pk] = if (pk in w.ctx.communityAdmins) Role.ADMIN else Role.MEMBER
        val gardener = Role("gardener-1a2b", "Gardener", "Looks after the shared garden.")
        return RolesInfo(listOf(Role.BUILTINS[0], gardener, Role.BUILTINS[1]), Role.MEMBER, members)
    }

    companion object {
        /** A queued role change's key ([sh.belfry.core.outbox.OutboxItem.callKey]). */
        fun groupRoleKey(groupId: String, pubkey: String): String = "group-role:$groupId:$pubkey"

        /**
         * A belfry's requests without those whose decision still waits in the outbox (UI-71); a row the belfry marks
         * `failed` always shows (SRV-67: its failure wins over what this device sent).
         */
        internal fun withoutQueued(list: List<BelfryRequest>, queued: Set<String>): List<BelfryRequest> =
            list.filter { it.failed || "application:${it.id}" !in queued }

        /** A refusal of a requests list for who I am: the kept copy goes. Anything else (no answer) keeps it. */
        internal val REFUSED_FOR_ME = setOf("not_admin", "not_vouching", "not_here")

        const val K_ROLES = "roles"
        const val K_MEMBERSHIP = "membership"
        const val K_APPLY = "apply-state"
        const val K_PUBLIC_CHARTER = "public-charter"
        const val K_DIRECTORY = "directory"
        const val K_ACCEPTED = "kept-accepted"

        val DEMO_REQUESTS = listOf(
            // the web's way in (membership.md 2026-11-19): a proven address and the username asked for
            BelfryRequest(13, "Lina Moreau", "I teach pottery and would like to run a Saturday class in the hall.", "2026-11-19", 0, false, "lina.moreau@example.org", username = "lina", verified = true),
            BelfryRequest(11, "Lena Fischer", "I run the repair café two streets away and would love to bring our tools here.", "2026-11-15", 1, false, null),
            BelfryRequest(12, "Omar", "Ana invited me to the garden: I'd like to stay and help.", "2026-11-16", 0, false, null, kind = "guest", channels = listOf("garden"), inviter = "Ana"),
        )
        val DEMO_AGENTS = listOf(
            AgentRequest(21, "7".repeat(64), "Minutes bot", "Writes the minutes of the assembly.", "2026-11-16", false),
        )
    }
}
