package sh.belfry.core.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.net.AgentRequest
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.EventsApi
import sh.belfry.core.net.GroupCard
import sh.belfry.core.net.GroupCards
import sh.belfry.core.net.MailForward
import sh.belfry.core.net.MailForwards
import sh.belfry.core.net.MembersApi
import sh.belfry.core.net.MyAgent
import sh.belfry.core.net.MyAgents
import sh.belfry.core.net.RemoteApp
import sh.belfry.core.net.SessionInfo
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.store.Store

/**
 * UI-72 "Local first": what the belfry answered last to a read a screen draws from, kept in the session's [Store] (one
 * per account, so no [Slots.key]). A screen shows the kept copy at once and refreshes it behind; a refresh that fails for
 * want of a network keeps it. Each list is written in the belfry's own shape and read back through the same parser as
 * the answer (bad JSON: nothing kept). Never a secret: no token, no code, no ticket.
 */
/** A kept answer that may be "none" (VALUE null), told apart from nothing kept (a [KeptAnswer] itself null). */
data class KeptAnswer<T>(val value: T?)

internal object Kept {

    const val REQUESTS = "kept-requests"
    const val AGENT_REQUESTS = "kept-agent-requests"
    const val SESSIONS = "kept-sessions"
    const val MY_AGENTS = "kept-my-agents"
    const val REMOTE_APPS = "kept-remote-apps"
    /** channel → {"forward": … | null} (a channel absent: never read here). */
    const val MAIL_FORWARDS = "kept-mail-forwards"
    /** group → {"card": … | null}. */
    const val GROUP_CARDS = "kept-group-cards"
    const val PUBLIC_EVENTS = "kept-public-events"
    /** Events read through the belfry's API by their link (a guest, another belfry's link): link → its JSON, without `me` / `viewer`. */
    const val REMOTE_EVENTS = "kept-remote-events"
    /** The belfry's homepage (`GET /belfry-home`), as answered: names, counts and announcements, no secret. */
    const val BELFRY_HOME = "kept-belfry-home"
    /** {"most_active": bool}: Me › Privacy's switch for the homepage. */
    const val PRIVACY = "kept-privacy"
    const val MAX_REMOTE_EVENTS = 100

    /** Keeps (or with null forgets) the belfry's JSON for the event at LINK; the oldest go past [MAX_REMOTE_EVENTS]. */
    fun keepRemoteEvent(store: Store, link: String, body: JsonObject?) {
        val all = LinkedHashMap(obj(store, REMOTE_EVENTS) ?: JsonObject(emptyMap()))
        all.remove(link)
        if (body != null) all[link] = JsonObject(body - "me" - "viewer")
        while (all.size > MAX_REMOTE_EVENTS) all.remove(all.keys.first())
        put(store, REMOTE_EVENTS, JsonObject(all))
    }

    /** The event at LINK as last read here, or null. */
    fun remoteEvent(store: Store, link: String, domain: String): ApiEvent? =
        obj(store, REMOTE_EVENTS)?.get(link).obj()?.let { try { EventsApi.parse(it, domain) } catch (e: Exception) { null } }

    /** A list kept longer than this keeps its first rows only (stored JSON stays small). */
    const val MAX_ROWS = 300

    fun obj(store: Store, key: String): JsonObject? = try { parseJsonOrNull(store.get(key) ?: "").obj() } catch (e: Exception) { null }

    fun <T> read(store: Store, key: String, parse: (JsonObject) -> T): T? = try { obj(store, key)?.let(parse) } catch (e: Exception) { null }

    fun put(store: Store, key: String, o: JsonObject) { try { store.set(key, o.toString()) } catch (e: Exception) { } }

    private fun str(v: String?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
    private fun num(v: Long?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)

    // ---- requests to join (POST /applications, /agent-requests {list}) ----

    fun requestsJson(list: List<BelfryRequest>): JsonObject = buildJsonObject {
        put("applications", JsonArray(list.take(MAX_ROWS).map { r ->
            buildJsonObject {
                put("id", JsonPrimitive(r.id)); put("name", JsonPrimitive(r.name)); put("motivation", JsonPrimitive(r.motivation))
                put("created", JsonPrimitive(r.created)); put("vouches", JsonPrimitive(r.vouches)); put("vouched", JsonPrimitive(r.vouched))
                put("email", str(r.email)); put("kind", JsonPrimitive(r.kind)); put("channels", JsonArray(r.channels.map { JsonPrimitive(it) }))
                put("inviter", JsonPrimitive(r.inviter)); put("pubkey", str(r.pubkey)); put("since", JsonPrimitive(r.since))
                put("username", JsonPrimitive(r.username)); put("verified", JsonPrimitive(r.verified)); put("failed", JsonPrimitive(r.failed))
                put("vouches_by", JsonArray(r.vouchesBy.map { v -> buildJsonObject { put("pubkey", JsonPrimitive(v.pubkey)); put("name", JsonPrimitive(v.name)); put("at", JsonPrimitive(v.at)) } }))
                if (r.event.isNotEmpty()) put("event", JsonPrimitive(r.event))
            }
        }))
    }

    fun requests(o: JsonObject): List<BelfryRequest> = MembersApi.parseRequests(o["applications"].arr())

    fun agentRequestsJson(list: List<AgentRequest>): JsonObject = buildJsonObject {
        put("requests", JsonArray(list.take(MAX_ROWS).map { r ->
            buildJsonObject {
                put("id", JsonPrimitive(r.id)); put("pubkey", JsonPrimitive(r.pubkey)); put("name", JsonPrimitive(r.name))
                put("about", JsonPrimitive(r.about)); put("created", JsonPrimitive(r.created)); put("for_me", JsonPrimitive(r.forMe))
            }
        }))
    }

    fun agentRequests(o: JsonObject): List<AgentRequest> = MembersApi.parseAgentRequests(o["requests"].arr())

    // ---- my sessions (GET /me/sessions): names, keys and dates only, as the screen shows them ----

    fun sessionsJson(list: List<SessionInfo>): JsonObject = buildJsonObject {
        put("sessions", JsonArray(list.take(MAX_ROWS).map { x ->
            buildJsonObject {
                put("application_name", JsonPrimitive(x.applicationName)); put("device", str(x.device)); put("redirect_origin", JsonPrimitive(x.redirectOrigin))
                put("bunker_pubkey", JsonPrimitive(x.bunkerPubkey)); put("created_at", JsonPrimitive(x.createdAt)); put("last_activity", str(x.lastActivity))
                put("client_pubkey", str(x.clientPubkey)); put("chat", JsonPrimitive(x.chat))
            }
        }))
    }

    /** Null when nothing is kept (an empty list kept is "no sessions"). */
    fun sessions(o: JsonObject): List<SessionInfo>? = o["sessions"].arr()?.mapNotNull { el ->
        val x = el.obj() ?: return@mapNotNull null
        SessionInfo(
            applicationName = (x.s("application_name") ?: "").take(120), device = x.s("device")?.take(120), redirectOrigin = x.s("redirect_origin") ?: "",
            bunkerPubkey = x.s("bunker_pubkey") ?: return@mapNotNull null, createdAt = x.s("created_at") ?: "", lastActivity = x.s("last_activity"),
            clientPubkey = x.s("client_pubkey")?.lowercase()?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }, chat = x["chat"].bool() ?: false,
        )
    }

    // ---- my agents (POST /agents {}) ----

    fun myAgentsJson(a: MyAgents): JsonObject = buildJsonObject {
        put("agents", JsonArray(a.agents.take(MAX_ROWS).map { x -> buildJsonObject { put("pubkey", JsonPrimitive(x.pubkey)); put("name", JsonPrimitive(x.name)); put("since", JsonPrimitive(x.since)) } }))
        put("limit", JsonPrimitive(a.limit))
    }

    fun myAgents(o: JsonObject): MyAgents? {
        val arr = o["agents"].arr() ?: return null
        val list = arr.mapNotNull { it.obj() }.mapNotNull { x -> x.s("pubkey")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }?.let { MyAgent(it, x.s("name") ?: "", x.s("since") ?: "") } }
        return MyAgents(list, o["limit"].int() ?: 0)
    }

    // ---- connected apps (GET /remote-apps) ----

    fun remoteAppsJson(list: List<RemoteApp>): JsonObject = buildJsonObject {
        put("apps", JsonArray(list.take(MAX_ROWS).map { a ->
            buildJsonObject {
                put("id", JsonPrimitive(a.id)); put("name", str(a.name)); put("url", str(a.url)); put("host", str(a.host)); put("image", str(a.image))
                put("decrypt", JsonPrimitive(a.decrypt)); put("created", num(a.created)); put("used", num(a.used)); put("expires", num(a.expires))
            }
        }))
    }

    fun remoteApps(o: JsonObject): List<RemoteApp>? = o["apps"].arr()?.mapNotNull { it.obj()?.let(RemoteApp::parse) }

    // ---- a channel's mail forward (POST /mail-forward {channel}) ----

    fun forwardJson(f: MailForward?): JsonObject = buildJsonObject {
        put("forward", if (f == null) JsonNull else buildJsonObject {
            put("address", JsonPrimitive(f.address)); put("state", JsonPrimitive(if (f.on) "on" else "pending")); put("set_by", JsonPrimitive(f.setBy))
            put("since", JsonPrimitive(f.since)); put("same_domain_skipped", JsonPrimitive(f.sameDomainSkipped))
        })
    }

    /** CHANNEL's kept forward: null when never read here, else the forward (its value null: none). */
    fun forward(store: Store, channel: String): KeptAnswer<MailForward>? {
        val o = obj(store, MAIL_FORWARDS)?.get(channel)?.obj() ?: return null
        return KeptAnswer(MailForwards.parse(o))
    }

    fun keepForward(store: Store, channel: String, f: MailForward?) = keepIn(store, MAIL_FORWARDS, channel, forwardJson(f))

    // ---- a group's printed card (GET /groups/<id>/card) ----

    fun cardJson(c: GroupCard?): JsonObject = buildJsonObject {
        put("card", if (c == null) JsonNull else buildJsonObject {
            put("id", JsonPrimitive(c.id)); put("kind", JsonPrimitive(if (c.topic) "topic" else "group"))
            put("started_by", buildJsonObject { put("name", JsonPrimitive(c.startedName)); put("pubkey", str(c.startedBy)) })
            put("joined_by_scan", JsonPrimitive(c.joinedByScan))
        })
    }

    /** GROUP's kept card: null when never read here, else the card (its value null: none). */
    fun card(store: Store, group: String): KeptAnswer<GroupCard>? {
        val o = obj(store, GROUP_CARDS)?.get(group)?.obj() ?: return null
        return KeptAnswer(GroupCards.parse(o["card"].obj()))
    }

    fun keepCard(store: Store, group: String, c: GroupCard?) = keepIn(store, GROUP_CARDS, group, cardJson(c))

    // ---- a guest's public events (GET /events?visibility=public): the belfry's own objects ----

    /** The objects as the belfry gave them, without any viewer's part (`me` / `viewer`: a ticket's code is never kept). */
    fun publicEventsJson(raw: List<JsonObject>): JsonObject = buildJsonObject { put("events", JsonArray(raw.take(MAX_ROWS).map { JsonObject(it - "me" - "viewer") })) }

    fun publicEvents(o: JsonObject, domain: String): List<ApiEvent> = o["events"].arr()?.mapNotNull { it.obj() }?.mapNotNull { EventsApi.parse(it, domain) } ?: emptyList()

    /** One entry of a map kept under KEY (at most [MAX_ROWS] entries: the oldest go). */
    private fun keepIn(store: Store, key: String, name: String, value: JsonObject) {
        val now = obj(store, key)?.filterKeys { it != name } ?: emptyMap()
        put(store, key, JsonObject((now.entries.toList().takeLast(MAX_ROWS - 1).associate { it.key to it.value }) + (name to value)))
    }
}
