package sh.belfry.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import okio.buffer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Nip98
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import java.io.IOException

/**
 * The belfry said no (or could not be reached). [code] is the server's `error` key, or one of
 * ours: `network` (no connection), `http` (an answer without a known key). [message] is a fixed
 * text of this app chosen by that key: safe to show. The server's own free text is never kept.
 */
class ApiException(
    val code: String,
    val status: Int,
    message: String,
    /** 409 `taken` of `/guest/save/verify`: the belfry gave that account the channel (guest mode). */
    val moved: Boolean = false,
    /** 409 `taken`: that account's `name@domain`, when the belfry could read it (not checked here). */
    val nip05: String? = null,
    /** 422 `wrong_code`: how many tries the code has left, when the belfry says. */
    val triesLeft: Int? = null,
) : Exception(message)

data class GuestLink(val url: String, val agentUrl: String?, val days: Int, val people: Int, val linkDays: Int, val expiresAt: String?, val ownAgent: Boolean = false)

/** What `POST /channel-guests` did: a guest of another channel became this one's guest ([added]),
 *  was in it already, or is a member (who needs no guest pass: invite them with a message). */
data class ChannelGuest(val added: Boolean, val already: Boolean, val member: Boolean)

/** A member's own agent, as `POST /agents` lists it. */
data class MyAgent(val pubkey: String, val name: String, val since: String)

/** My agents and how many I may have. */
data class MyAgents(val agents: List<MyAgent>, val limit: Int) {
    val room: Int get() = limit - agents.size
}

/** What the join screen shows before anyone signs anything. All of it comes from the belfry's answer, not from the link. */
data class InviteInfo(
    val community: String,
    val channel: String,
    val channelName: String,
    val about: String,
    val inviter: String,
    /** open | used | expired | revoked */
    val state: String,
    val days: Int,
    /** A member link (roles.py): using it makes the person a member with this role; null = a guest link. */
    val memberLink: MemberLink? = null,
    /** A printed card's guest link (docs/cards.md §3): `group` or `topic`; null on every other invite. */
    val card: String? = null,
) {
    val isOpen: Boolean get() = state == "open"

    /** Why a closed invite cannot be used (fixed text), or null when it is open. */
    val closedMessage: String? get() = when (state) {
        "open" -> null
        "expired" -> "This invite has expired. Ask for a new one."
        "revoked" -> "This invite was withdrawn. Ask for a new one."
        else -> "This invite was used already. Ask for a new one."
    }
}

/**
 * What a member link gives (collective-belfry roles.py, docs/roles.md): the role (id and label)
 * and how long the membership lasts. Read from the invite's info and from the join answer
 * (`"as": "member"`, `member_role`, `member_role_label`, `membership`); the web's `memberLinkOf`.
 */
data class MemberLink(val role: String, val label: String, val membership: String) {
    companion object {
        /** Null unless the answer says `"as": "member"`. Fixed values only; the label is cut to 40. */
        fun of(b: JsonObject?): MemberLink? {
            if (b == null || b.s("as") != "member") return null
            val m = b.s("membership")
            val label = b.s("member_role_label")?.trim()?.take(40)?.takeIf { it.isNotEmpty() } ?: "Member"
            return MemberLink(b.s("member_role") ?: "member", label, if (m == "month" || m == "year") m else "permanent")
        }
    }
}

/** A new guest account: its NIP-46 session (bound to the key that signed the request). */
data class JoinedNew(
    val bunkerUrl: String,
    val channel: String,
    val pubkey: String?,
    /** A co-host link (an event's): a host needs a proven e-mail; after saving it, use the link again with the account. */
    val emailNeeded: Boolean = false,
    /** Guest mode (SPEC 19.26): a nameless guest who reads until they join with a name and an e-mail. */
    val reading: Boolean = false,
    /** A member link: saving the e-mail (name, e-mail, code) makes them a member. */
    val member: MemberLink? = null,
    /** The link was a printed card's (docs/cards.md §3): `group` or `topic`. */
    val card: String? = null,
)

/** `"card": "group" | "topic"` of an invite's info or a join answer; anything else is no card. */
fun cardOf(b: JsonObject?): String? = b?.s("card")?.takeIf { it == "group" || it == "topic" }

/**
 * What `POST /guest/save/verify` did: the account is saved; [joined]: they were in guest mode
 * until now; [member]: the link they came with was a member link and they are a member now.
 */
data class GuestSaved(val joined: Boolean, val member: Boolean = false, val signedIn: GuestSignIn? = null)

/**
 * The right code for an address that is another account's here (canvas onboarding/guest-code v41;
 * collective-belfry docs/guests.md, last section): a new session on that account's signer, bound
 * to the session key this phone sent. [secret] is that key (set by the caller, never sent).
 */
data class GuestSignIn(val bunkerUrl: String, val pubkey: String, val nip05: String?, val channel: String?, val moved: Boolean, val secret: String = "")

/**
 * An existing account used a guest link. [member]: a member link made this guest a member;
 * [emailNeeded]: a member link used by a guest without an e-mail (saving it makes them a member).
 */
data class JoinedAccount(val channel: String, val already: Boolean, val guest: Boolean, val member: Boolean = false, val emailNeeded: Boolean = false, /** A printed card's link: `group` or `topic`. */ val card: String? = null)

data class Place(
    val id: String? = null,
    val name: String? = null,
    val region: String? = null,
    val country: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val near: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        if (id != null) put("id", JsonPrimitive(id))
        if (name != null) put("name", JsonPrimitive(name))
        if (region != null) put("region", JsonPrimitive(region))
        put("country", JsonPrimitive(country))
        if (lat != null) put("lat", JsonPrimitive(lat))
        if (lon != null) put("lon", JsonPrimitive(lon))
        if (near != null) put("near", JsonPrimitive(near))
    }

    companion object {
        fun fromJson(o: JsonObject): Place = Place(
            id = o.s("id"), name = o.s("name"), region = o.s("region"), country = o.s("country") ?: "",
            lat = (o["lat"] as? JsonPrimitive)?.doubleOrNull, lon = (o["lon"] as? JsonPrimitive)?.doubleOrNull, near = o.s("near"),
        )
    }
}

data class Places(val places: List<Place>, val attribution: String?)

/** The frequencies of an e-mail follow (`weekly`: the server, 2026-11-23). */
val FOLLOW_FREQUENCIES = setOf("asap", "weekly", "monthly")

/** E-mail follows of channels' announcements: channel id → `asap` | `weekly` | `monthly`. */
data class Follows(val email: String, val byChannel: Map<String, String>)

/** A session open on my key: an app or device that can sign as me. */
data class SessionInfo(
    val applicationName: String,
    val device: String?,
    val redirectOrigin: String,
    val bunkerPubkey: String,
    val createdAt: String,
    val lastActivity: String?,
    /** The session's client key (sealed.md: a device key), when the belfry says it. */
    val clientPubkey: String? = null,
    /** True for the belfry's own chat clients (sealed.md §5.2 / §6); false for other approved apps. */
    val chat: Boolean = false,
)

/**
 * The belfry's HTTP API (`<api base>`, default `https://belfry.<domain>/api/v1`). Calls made as
 * the member carry a NIP-98 `Authorization` signed through the member's [Signer] (the bunker).
 * Every failure is an [ApiException].
 */
class BelfryApi(val community: Community, private val http: OkHttpClient) {
    private val base: String get() = community.apiBase

    // ---- plumbing -------------------------------------------------------------------------------

    private class Answer(val status: Int, val body: JsonObject?) {
        val ok: Boolean get() = status in 200..299
        val error: String get() = body?.s("error") ?: ""
    }

    private fun build(url: String, method: String, body: String?, authorization: String?): Request {
        val b = try { Request.Builder().url(url) } catch (e: IllegalArgumentException) { throw ApiException("http", 0, GENERIC) }
        if (authorization != null) b.header("Authorization", authorization)
        b.header("Accept", "application/json")
        when {
            body != null -> b.method(method, body.toRequestBody(JSON))
            method == "GET" -> b.get()
            else -> b.method(method, "".toRequestBody(null))
        }
        return b.build()
    }

    private suspend fun send(req: Request): Answer {
        val (status, text) = try { http.fetch(req) } catch (e: IOException) { throw ApiException("network", 0, NETWORK) }
        return Answer(status, parseJsonOrNull(text) as? JsonObject)
    }

    private suspend fun plain(url: String): Answer = send(build(url, "GET", null, null))

    /** A request signed by the member (NIP-98). BODY null = no body (GET), else JSON. */
    private suspend fun signed(signer: Signer, url: String, method: String = "GET", body: JsonObject? = null): Answer {
        val text = body?.toString()
        val auth = try {
            Nip98.header(signer, url, method, text)
        } catch (e: Exception) {
            throw ApiException("signer", 0, "Your signer did not answer. Check your connection and try again.")
        }
        return send(build(url, method, text, auth))
    }

    /** A signed request as a raw status + JSON body, for calls this class has no method for yet. */
    suspend fun signedFetch(signer: Signer, url: String, method: String = "GET", body: JsonObject? = null): Pair<Int, JsonObject?> {
        val a = signed(signer, url, method, body)
        return a.status to a.body
    }

    /** An unsigned POST as a raw status + JSON body (applying to join, no account yet). */
    suspend fun plainPost(url: String, body: JsonObject): Pair<Int, JsonObject?> {
        val a = send(build(url, "POST", body.toString(), null))
        return a.status to a.body
    }

    /** An unsigned GET as a raw status + JSON body (the public charter, public events). */
    suspend fun plainFetch(url: String): Pair<Int, JsonObject?> {
        val a = plain(url)
        return a.status to a.body
    }

    private fun fail(a: Answer, messages: Map<String, String>, fallback: String): Nothing {
        val code = a.error.ifEmpty { "http" }
        throw ApiException(code, a.status, messages[code] ?: COMMON[code] ?: fallback)
    }

    // ---- branding (branding.py) -------------------------------------------------------------------

    /** An admin sets the belfry's logo, cover and two colours ("" clears one). Returns them as saved. */
    suspend fun saveBranding(signer: Signer, b: Branding): Branding {
        val a = signed(signer, "$base/branding", "POST", b.toJson())
        if (!a.ok || a.body == null) fail(a, BRANDING_ERRORS, "The branding could not be saved just now.")
        return Branding.clean(a.body)
    }

    /** A steward sets the backdrop (`POST <api>/backdrop`, docs/branding.md §2.4): the whole state, files by sha256. */
    suspend fun saveBackdrop(signer: Signer, body: JsonObject): sh.belfry.core.model.Backdrop {
        val a = signed(signer, "$base/backdrop", "POST", body)
        if (!a.ok || a.body == null) fail(a, sh.belfry.core.model.BackdropText.ERRORS, "The backdrop could not be saved just now.")
        return sh.belfry.core.model.Backdrop.parse(a.body["backdrop"])
    }

    /** The belfry's homepage for me (`GET <api>/belfry-home`, docs/branding.md §3.1): the answer as is, read by `BelfryHome.parse`. */
    suspend fun belfryHome(signer: Signer): JsonObject {
        val a = signed(signer, "$base/belfry-home")
        if (!a.ok || a.body == null) fail(a, sh.belfry.core.model.HomeText.ERRORS, sh.belfry.core.model.HomeText.FAILED)
        return a.body
    }

    /** Me in "Most active lately" (`GET` / `POST <api>/privacy {most_active}`, §3.2). */
    suspend fun privacy(signer: Signer, mostActive: Boolean? = null): Boolean {
        val a = if (mostActive == null) signed(signer, "$base/privacy")
        else signed(signer, "$base/privacy", "POST", JsonObject(mapOf("most_active" to JsonPrimitive(mostActive))))
        val v = (a.body?.get("most_active") as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
        if (!a.ok || v == null) fail(a, sh.belfry.core.model.HomeText.ERRORS, "This setting could not be changed just now.")
        return v
    }

    // ---- guest links (guests.py) ------------------------------------------------------------------

    /**
     * A guest link for a channel. PEOPLE: 1 or 50. LINK_DAYS: how long the link works, 1, 7 or 30.
     * Whoever uses it is in that channel only, for [GuestLink.days] days.
     */
    suspend fun createGuestLink(signer: Signer, channel: String, people: Int = 1, linkDays: Int = 1, agent: Boolean = false): GuestLink {
        val a = signed(signer, community.channelInvites, "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel))
            put("people", JsonPrimitive(if (people == 50 && !agent) 50 else 1))
            put("link_days", JsonPrimitive(if (linkDays == 7 || linkDays == 30) linkDays else 1))
            // a link for one agent, which joins as my own (agents.py); its instructions are agent_url
            if (agent) put("agent", JsonPrimitive(true))
        })
        val b = a.body
        val url = b?.s("url")
        if (!a.ok || b == null || url == null || !url.startsWith("https://")) fail(a, INVITE_ERRORS, "The guest link could not be made.")
        return GuestLink(
            url = url,
            agentUrl = b.s("agent_url")?.takeIf { it.startsWith("https://") },
            days = b["days"].int() ?: 30,
            people = b["people"].int() ?: people,
            linkDays = b["link_days"].int() ?: linkDays,
            expiresAt = b.s("expires_at"),
            ownAgent = b["own_agent"].bool() ?: agent,
        )
    }

    /**
     * Someone who is here already as another channel's guest becomes a guest of CHANNEL too
     * (guests.py `/channel-guests`). Codes: invalid, unsupported, guest, agent, no_channel,
     * not_allowed, unknown.
     */
    suspend fun addChannelGuest(signer: Signer, channel: String, pubkey: String): ChannelGuest {
        val a = signed(signer, "$base/channel-guests", "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel))
            put("pubkey", JsonPrimitive(pubkey))
        })
        val b = a.body
        if (!a.ok || b == null) fail(a, CHANNEL_GUEST_ERRORS, "Could not add them. Try again.")
        return ChannelGuest(b["added"].bool() == true, b["already"].bool() == true, b["member"].bool() == true)
    }

    // ---- push notifications (push.py, docs/push.md) ----------------------------------------------------

    /**
     * Registers this phone for push: its FCM [token], its device key (base64 of 32 bytes) and a
     * name. The same token again replaces the old row. Returns the device id. Codes: invalid,
     * unsupported (no push on this belfry: 404 → `http`).
     */
    suspend fun addPushDevice(signer: Signer, token: String, keyB64: String, name: String, env: String = "production"): String {
        val a = signed(signer, "$base/push/devices", "POST", buildJsonObject {
            put("add", buildJsonObject {
                put("platform", JsonPrimitive("fcm")); put("token", JsonPrimitive(token)); put("env", JsonPrimitive(env))
                put("key", JsonPrimitive(keyB64)); put("app", JsonPrimitive("belfry-android")); put("name", JsonPrimitive(name.take(60)))
            })
        })
        val id = a.body?.s("id")
        if (!a.ok || id == null) fail(a, PUSH_ERRORS, "This phone could not be registered for notifications.")
        return id
    }

    /** Stops pushes to this token (sign-out, before the session is revoked). */
    suspend fun removePushDevice(signer: Signer, token: String) {
        val a = signed(signer, "$base/push/devices", "POST", buildJsonObject { put("remove", JsonPrimitive(token)) })
        if (!a.ok) fail(a, PUSH_ERRORS, "Could not stop notifications to this phone.")
    }

    /** My notification settings; with [set], merged first. */
    suspend fun notifications(signer: Signer, set: JsonObject? = null): sh.belfry.core.push.NotificationSettings {
        val a = signed(signer, "$base/notifications", "POST", if (set == null) JsonObject(emptyMap()) else buildJsonObject { put("set", set) })
        if (!a.ok || a.body == null) fail(a, PUSH_ERRORS, "Could not read your notification settings.")
        return sh.belfry.core.push.NotificationSettings.parse(a.body)
    }

    // ---- who a key is (whois.py) ---------------------------------------------------------------------

    /**
     * What the register says each key is: "member", "agent" (a member's own) or "guest"; keys with
     * no active pass are left out. At most 500 keys per call (larger lists are split here). An old
     * belfry answers 404 (code `http`, status 404). Codes: not_here (I hold no pass), invalid.
     */
    suspend fun whois(signer: Signer, pubkeys: Collection<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (chunk in pubkeys.filter(Hex::isKey).distinct().chunked(WHOIS_MAX)) {
            val a = signed(signer, "$base/whois", "POST", buildJsonObject {
                put("pubkeys", kotlinx.serialization.json.JsonArray(chunk.map { JsonPrimitive(it) }))
            })
            val people = a.body?.get("people").obj()
            if (!a.ok || people == null) fail(a, WHOIS_ERRORS, "Could not ask the belfry who people are.")
            for ((k, v) in people) {
                val kind = v.str() ?: continue
                if (Hex.isKey(k) && kind in KINDS) out[k] = kind
            }
        }
        return out
    }

    // ---- a member's own agents (agents.py) ----------------------------------------------------------

    /**
     * BODY `{}` = my agents; `{pubkey, mine: true}` = a guest agent becomes mine; `{pubkey, mine:
     * false}` = my agent is removed. Codes: not_member, unknown, taken, not_guest_agent,
     * not_inviter, limit (refused on older belfries), not_agent, not_yours, invalid, unsupported.
     */
    private suspend fun agentsCall(signer: Signer, body: JsonObject): MyAgents {
        val a = signed(signer, "$base/agents", "POST", body)
        val b = a.body
        if (!a.ok || b == null) fail(a, AGENT_ERRORS, "Could not do that. Try again.")
        val list = b["agents"].arr()?.mapNotNull { it.obj() }?.mapNotNull { o ->
            o.s("pubkey")?.takeIf(Hex::isKey)?.let { MyAgent(it, o.s("name") ?: "", o.s("since") ?: "") }
        } ?: emptyList()
        return MyAgents(list, b["limit"].int() ?: 0)
    }

    suspend fun myAgents(signer: Signer): MyAgents = agentsCall(signer, JsonObject(emptyMap()))

    suspend fun setMyAgent(signer: Signer, pubkey: String, mine: Boolean): MyAgents = agentsCall(signer, buildJsonObject {
        put("pubkey", JsonPrimitive(pubkey))
        put("mine", JsonPrimitive(mine))
    })

    /**
     * UI-65 (docs/agents.md "the names their member gives them"): its member names an agent, `POST /agents {pubkey, name}`,
     * NIP-98 by that member. Answer `{pubkey, given_name, name}`: the name everyone sees now (null: the answer didn't say).
     * Codes: not_owner (403), unknown (404), not_agent (409), invalid_name (422), invalid (400).
     */
    suspend fun renameAgent(signer: Signer, pubkey: String, name: String): String? {
        val a = signed(signer, "$base/agents", "POST", buildJsonObject { put("pubkey", JsonPrimitive(pubkey)); put("name", JsonPrimitive(name)) })
        if (!a.ok) fail(a, AGENT_ERRORS, "The name could not be saved. Try again.")
        val b = a.body ?: return null
        return b.s("name") ?: b["agents"].arr()?.mapNotNull { it.obj() }?.firstOrNull { it.s("pubkey") == pubkey }?.s("name")
    }

    /** What a guest link leads to (no sign-in needed). */
    suspend fun inviteInfo(token: String): InviteInfo {
        if (!InviteLink.isToken(token)) throw ApiException("not_found", 404, INVITE_UNKNOWN)
        val a = plain("${community.channelInvites}/$token")
        if (a.status == 404) throw ApiException("not_found", 404, INVITE_UNKNOWN)
        val b = a.body
        val channel = b?.s("channel")
        if (!a.ok || b == null || channel == null) throw ApiException(a.error.ifEmpty { "http" }, a.status, "The invite could not be read just now. Try again.")
        return InviteInfo(
            community = (b.s("community") ?: "").take(100),
            channel = channel,
            channelName = (b.s("channel_name") ?: channel).take(80),
            about = (b.s("about") ?: "").take(300),
            inviter = (b.s("inviter") ?: "").take(100),
            state = b.s("state") ?: "used",
            days = b["days"].int() ?: 30,
            memberLink = MemberLink.of(b),
            card = cardOf(b),
        )
    }

    /**
     * A new guest: this device's fresh session key signs the request; the belfry makes the account
     * and answers with its session, bound to that key. NAME null = guest mode (body `{}`, SPEC
     * 19.26: the guest reads until they join with a name and an e-mail); a name = a named guest
     * at once (older flow). Keep ONE session key per invite until this succeeds (the server is
     * idempotent per key): a retry must sign with the same key. [ApiException.code]
     * `session_taken` (409) means that key belongs to another account: make a new key and try again.
     */
    suspend fun joinAsNew(token: String, name: String?, sessionSecretHex: String): JoinedNew {
        val url = "${community.channelInvites}/$token/join"
        val text = buildJsonObject { if (name != null) put("name", JsonPrimitive(name.trim().take(100))); DeviceModel.into(this) }.toString()
        val auth = try {
            Nip98.headerNow(LocalSigner(sessionSecretHex), url, "POST", text)
        } catch (e: Exception) {
            throw ApiException("signer", 0, GENERIC)
        }
        val a = send(build(url, "POST", text, auth))
        val b = a.body
        val bunker = b?.s("bunker_url")
        if (!a.ok || b == null || bunker == null || BunkerUrl.parse(bunker) == null) {
            if (a.status == 409 && a.error !in JOIN_ERRORS) throw ApiException("session_taken", 409, "Joining did not work just now. Try again.")
            fail(a, JOIN_ERRORS, "Joining did not work just now. Try again.")
        }
        // guest mode unless the belfry says it named them (an older belfry answers without `reading`
        // only to a name, so a request without one is in guest mode)
        val reading = b["reading"].bool() ?: (name == null)
        return JoinedNew(bunker, b.s("channel") ?: "general", b.s("pubkey")?.takeIf(Hex::isKey), b["email_needed"].bool() ?: false, reading, MemberLink.of(b), cardOf(b))
    }

    /** Someone signed in uses a guest link: their account gets the channel (no second account). */
    suspend fun joinWithAccount(signer: Signer, token: String): JoinedAccount {
        val a = signed(signer, "${community.channelInvites}/$token/join", "POST", buildJsonObject { })
        val b = a.body
        val channel = b?.s("channel")
        if (!a.ok || b == null || channel == null) {
            fail(a, JOIN_ERRORS + ("name_needed" to "This account can’t use invites."), "The invite could not be used just now.")
        }
        return JoinedAccount(channel, b["already"].bool() ?: false, b["guest"].bool() ?: false, b["member"].bool() == true, b["email_needed"].bool() == true, cardOf(b))
    }

    /**
     * A guest saves their account, or joins from guest mode (SPEC 19.26): a 6-digit code goes to
     * EMAIL. NAME is sent when the guest has none yet (guest mode needs it). Codes: `invalid`,
     * `name_needed`, `not_guest`, `too_many`.
     */
    suspend fun guestSave(signer: Signer, email: String, name: String? = null) {
        val a = signed(signer, "$base/guest/save", "POST", buildJsonObject {
            put("email", JsonPrimitive(email.trim()))
            if (name != null) put("name", JsonPrimitive(name))
        })
        if (!a.ok) fail(a, GUEST_ERRORS, "That did not work. Try again.")
    }

    /**
     * The code from the e-mail. Codes: `wrong_code`, `expired`, `name_needed`, `not_guest`,
     * `taken` (then [ApiException.moved]: the belfry gave that account the channel and closed this
     * guest).
     */
    suspend fun guestVerify(signer: Signer, email: String, code: String, name: String? = null, sessionKey: String? = null, summary: String? = null): GuestSaved {
        val a = signed(signer, "$base/guest/save/verify", "POST", buildJsonObject {
            put("email", JsonPrimitive(email.trim()))
            put("code", JsonPrimitive(code.trim()))
            if (name != null) put("name", JsonPrimitive(name))
            // guest mode: an address with an account signs straight in, on a new session for this key
            if (sessionKey != null) { put("session_key", JsonPrimitive(sessionKey)); put("client", JsonPrimitive("belfry-android")); DeviceModel.into(this) }
            // following a topic from a card: its e-mail summary, `weekly` or `monthly` (never sent otherwise)
            if (summary != null) put("summary", JsonPrimitive(summary))
        })
        if (!a.ok) {
            if (a.error == "taken") throw ApiException(
                "taken", a.status, GUEST_ERRORS.getValue("taken"),
                moved = a.body?.get("moved").bool() == true, nip05 = a.body?.s("nip05")?.take(320),
            )
            if (a.error == "wrong_code") throw ApiException("wrong_code", a.status, GUEST_ERRORS.getValue("wrong_code"), triesLeft = a.body?.get("tries_left").int())
            fail(a, GUEST_ERRORS, "That did not work. Try again.")
        }
        val b = a.body
        if (b != null && b["signed_in"].bool() == true) {
            val bunker = b.s("bunker_url")?.takeIf { BunkerUrl.parse(it) != null }
            val pubkey = b.s("pubkey")?.lowercase()?.takeIf(Hex::isKey)
            if (bunker != null && pubkey != null) {
                return GuestSaved(joined = false, member = true, signedIn = GuestSignIn(bunker, pubkey, b.s("nip05")?.take(320), b.s("channel")?.take(120), b.get("moved").bool() == true))
            }
            throw ApiException("signer", a.status, GUEST_ERRORS.getValue("signer"))
        }
        return GuestSaved(b?.get("joined").bool() == true, b?.get("member").bool() == true)
    }

    // ---- places (places.py) -----------------------------------------------------------------------

    /** Cities matching the start of a name (no sign-in). Fewer than 2 characters: nothing. */
    suspend fun searchPlaces(query: String, limit: Int = 8): Places {
        val q = query.trim()
        if (q.length < 2) return Places(emptyList(), null)
        val a = plain("$base/places?q=${encodeURIComponent(q)}&limit=$limit")
        val b = a.body
        if (!a.ok || b == null) throw ApiException(a.error.ifEmpty { "http" }, a.status, "The list of places is not available right now.")
        return Places(b["places"].arr()?.mapNotNull { el -> el.obj()?.let { Place.fromJson(it) } } ?: emptyList(), b.s("attribution"))
    }

    /** A place the list doesn't have: its name, its country code, and the id of the nearest listed city. */
    suspend fun addPlace(signer: Signer, name: String, country: String, nearId: String): Place {
        val a = signed(signer, "$base/places", "POST", buildJsonObject {
            put("name", JsonPrimitive(name))
            put("country", JsonPrimitive(country))
            put("near", JsonPrimitive(nearId))
        })
        val place = a.body?.get("place").obj()
        if (!a.ok || place == null) fail(a, PLACE_ERRORS, "Could not add the place. Try again.")
        return Place.fromJson(place)
    }

    // ---- admins of the belfry (admins.py) -----------------------------------------------------------

    /** Gives or takes the admin role. Codes: not_admin, not_member, guest_not_saved, agent, last_admin. */
    suspend fun setAdmin(signer: Signer, pubkey: String, admin: Boolean) {
        val a = signed(signer, "$base/admins", "POST", buildJsonObject {
            put("pubkey", JsonPrimitive(pubkey))
            put("admin", JsonPrimitive(admin))
        })
        if (!a.ok) fail(a, ADMIN_ERRORS, "Could not change it. Try again.")
    }

    // ---- following announcements by e-mail (followers.py) --------------------------------------------

    suspend fun follows(signer: Signer): Follows {
        val a = signed(signer, community.follows)
        val b = a.body
        if (!a.ok || b == null) fail(a, emptyMap(), "Your follows could not be read just now.")
        val map = LinkedHashMap<String, String>()
        for (f in b["follows"].arr() ?: emptyList()) {
            val o = f.obj() ?: continue
            val frequency = o.s("frequency") ?: continue
            val channel = o.s("channel") ?: continue
            if (o.s("state") == "active" && frequency in FOLLOW_FREQUENCIES) map[channel] = frequency
        }
        return Follows(b.s("email") ?: "", map)
    }

    /** CHOICE: `asap`, `weekly`, `monthly` or `stop`. Returns the frequency now in force, null when not following. */
    suspend fun setFollow(signer: Signer, channel: String, choice: String): String? {
        val a = signed(signer, community.follows, "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel))
            put("frequency", JsonPrimitive(choice))
        })
        if (!a.ok) fail(a, emptyMap(), "Not saved. Try again.")
        val b = a.body ?: return null
        val frequency = b.s("frequency") ?: return null
        return if (b.s("state") == "active" && frequency in FOLLOW_FREQUENCIES) frequency else null
    }

    // ---- my address and my sessions -----------------------------------------------------------------

    /** Change my address here (`<username>@<domain>`). Returns the full address. Codes: taken, invalid, not_member, own_key. */
    suspend fun setUsername(signer: Signer, username: String): String {
        val a = signed(signer, "$base/username", "POST", buildJsonObject { put("username", JsonPrimitive(username)) })
        val nip05 = a.body?.s("nip05")
        if (!a.ok || nip05 == null) fail(a, USERNAME_ERRORS, "Could not change the username. Try again.")
        return nip05
    }

    suspend fun sessions(signer: Signer): List<SessionInfo> {
        val a = signed(signer, "$base/me/sessions")
        val b = a.body
        if (!a.ok || b == null) fail(a, emptyMap(), "Your sessions could not be read just now.")
        return b["sessions"].arr()?.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            SessionInfo(
                applicationName = (o.s("application_name") ?: "").take(120),
                device = o.s("device")?.take(120),
                redirectOrigin = o.s("redirect_origin") ?: "",
                bunkerPubkey = o.s("bunker_pubkey") ?: return@mapNotNull null,
                createdAt = o.s("created_at") ?: "",
                lastActivity = o.s("last_activity"),
                clientPubkey = o.s("client_pubkey")?.lowercase()?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) },
                chat = o["chat"].bool() ?: false,
            )
        } ?: throw ApiException("odd", a.status, "Your sessions could not be read just now.") // a missing field is not "no sessions"
    }

    suspend fun revokeSession(signer: Signer, bunkerPubkey: String) {
        val a = signed(signer, "$base/me/sessions/revoke", "POST", buildJsonObject { put("bunker_pubkey", JsonPrimitive(bunkerPubkey)) })
        if (!a.ok) fail(a, emptyMap(), "Not ended. Try again.")
    }

    /**
     * Format 3 (SPEC 19.85; docs/encrypted.md §16.6): another of my devices revoked: by its BUNKER key when its session row
     * is known, else by its CLIENT key; BY = this device's key (the belfry names it to the removed device). False on a 404
     * (an older belfry without it).
     */
    suspend fun revokeDevice(signer: Signer, bunker: String?, client: String, by: String): Boolean {
        val a = signed(signer, "$base/me/sessions/revoke", "POST", buildJsonObject {
            if (bunker != null) put("bunker_pubkey", JsonPrimitive(bunker)) else put("client_pubkey", JsonPrimitive(client))
            put("by", JsonPrimitive(by))
        })
        if (a.status == 404) return false
        if (!a.ok) fail(a, emptyMap(), "That did not work. Try again.")
        return true
    }

    /** §11: my agent may read my encrypted conversations (or not any more). False on a 404 (an older belfry). */
    suspend fun agentReads(signer: Signer, pubkey: String, reads: Boolean): Boolean {
        val a = signed(signer, "$base/agents", "POST", buildJsonObject { put("pubkey", JsonPrimitive(pubkey)); put("reads", JsonPrimitive(reads)) })
        if (a.status == 404) return false
        if (!a.ok) fail(a, AGENT_ERRORS, "That did not work. Try again.")
        return true
    }

    /**
     * §16.6: was this device removed? `GET <api>/sessions/removed`, NIP-98 signed by the DEVICE key itself (a revoked
     * session can't sign through the signer). Null: no answer (offline, a 404 from an older belfry, an error, odd JSON).
     */
    suspend fun sessionsRemoved(device: sh.belfry.core.nostr.LocalSigner): sh.belfry.core.enc.RemovedAnswer? {
        val url = "$base/sessions/removed"
        val auth = try { Nip98.headerNow(device, url, "GET") } catch (e: Exception) { return null }
        val a = try { send(build(url, "GET", null, auth)) } catch (e: ApiException) { return null }
        if (!a.ok) return null
        return sh.belfry.core.enc.RemovedAnswer.parse(a.body)
    }

    /**
     * §29 (ENC-17): names this device's own session after the fact. `POST <api>/sessions/device`, NIP-98 signed by the
     * session's client key (DEVICE), body {device, pubkey = the account}. The answer's status and error: 200 named;
     * 404 no_session, 409 not_chat / unsupported, 422 invalid, 429, 503; 0 no answer. Never shown to the person.
     */
    suspend fun nameSession(device: LocalSigner, name: String, account: String): Pair<Int, String> {
        val url = "$base/sessions/device"
        val text = buildJsonObject { put("device", JsonPrimitive(name)); put("pubkey", JsonPrimitive(account)) }.toString()
        val auth = try { Nip98.headerNow(device, url, "POST", text) } catch (e: Exception) { return 0 to "signer" }
        return try { send(build(url, "POST", text, auth)).let { it.status to it.error } } catch (e: ApiException) { e.status to e.code }
    }

    /** Whether a [nameSession] answer settles that name for good (named, or never to be taken here): else try again next start. */
    fun nameSettled(answer: Pair<Int, String>): Boolean =
        answer.first == 200 || answer.first == 422 || (answer.first == 409 && answer.second in setOf("unsupported", "not_chat"))

    /** Admins: make the site a message links to (an nsite ref) the community's website. */
    suspend fun publishWebsite(signer: Signer, ref: String, messageId: String) {
        val a = signed(signer, "$base/website/publish", "POST", buildJsonObject {
            put("ref", JsonPrimitive(ref))
            put("message", JsonPrimitive(messageId))
        })
        if (!a.ok) fail(a, emptyMap(), "The website could not be published just now.")
    }

    // ---- files (Blossom BUD-02, SPEC 5) ---------------------------------------------------------------

    /** Uploads the bytes and returns their URL. Throws IOException (the outbox retries those). */
    suspend fun upload(signer: Signer, bytes: ByteArray, name: String, mime: String, onProgress: ((sent: Long, total: Long) -> Unit)? = null): String {
        val auth = Nip98.authorization(signer.sign(Nip98.blossomUpload(name, sha256Hex(bytes))))
        val plain = bytes.toRequestBody(mime.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType())
        val req = Request.Builder().url(community.blossom + "/upload")
            .header("Authorization", auth)
            .put(if (onProgress == null) plain else Counting(plain, bytes.size.toLong(), onProgress))
            .build()
        return withContext(Dispatchers.IO) {
            // bounded by its size, as the outbox's upload try (SendState.uploadMs); a timeout is an IOException: retried
            http.boundedTo(req, HttpTimeouts.transferMs(bytes.size.toLong())).execute().use { res ->
                val text = res.body?.string() ?: ""
                if (!res.isSuccessful) throw IOException("upload failed (${res.code})")
                val url = (parseJsonOrNull(text) as? JsonObject)?.s("url")
                if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) throw IOException("upload failed (no url)")
                url
            }
        }
    }

    /** A body that tells how much of it went out (the "uploading 2.2 of 4.8 MB" line, SPEC 19.50). */
    private class Counting(private val inner: okhttp3.RequestBody, private val total: Long, private val tell: (Long, Long) -> Unit) : okhttp3.RequestBody() {
        override fun contentType() = inner.contentType()
        override fun contentLength() = total
        override fun writeTo(sink: okio.BufferedSink) {
            var sent = 0L
            val counting = object : okio.ForwardingSink(sink) {
                override fun write(source: okio.Buffer, byteCount: Long) {
                    super.write(source, byteCount)
                    sent += byteCount
                    tell(sent, total)
                }
            }
            val buffered = counting.buffer()
            inner.writeTo(buffered)
            buffered.flush()
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private const val GENERIC = "That did not work. Try again."
        private const val NETWORK = "No connection to the belfry."
        private const val INVITE_UNKNOWN = "This invite link is not known here. Ask for a new one."

        private val COMMON = mapOf(
            "unauthorized" to "Your session was not accepted. Sign in again.",
            "no_pass" to "Only members can do this.",
            "invalid_json" to GENERIC,
        )
        private val BRANDING_ERRORS = mapOf(
            "not_admin" to "Only the belfry’s admins change its branding.",
            "invalid" to "The belfry did not accept these values: a picture’s address, and colours like #2563eb.",
            "no_key" to "This belfry has no key of its own yet: its branding can’t be saved.",
            "unsupported" to "This belfry has no branding settings yet.",
        )
        private val INVITE_ERRORS = mapOf(
            "invalid" to "This channel can’t have guest links.",
            "unsupported" to "This belfry does not have guest links.",
            "guest" to "Guests can’t invite guests.",
            "no_channel" to "This channel is not known to the belfry yet.",
            "not_allowed" to "You can’t invite guests here.",
            "refused" to "The belfry refused to make a guest link.",
            "agent" to "Agents can’t invite.",
        )
        private val CHANNEL_GUEST_ERRORS = mapOf(
            "invalid" to "Could not add them. Try again.",
            "unsupported" to "This belfry does not have guests.",
            "guest" to "Guests can’t invite guests.",
            "agent" to "Agents can’t invite.",
            "no_channel" to "This channel is not known to the belfry yet.",
            "not_allowed" to "You can’t invite guests here.",
            "unknown" to "This person is not in the belfry any more.",
        )
        private val PUSH_ERRORS = mapOf(
            "invalid" to "The belfry did not accept this phone's details.",
            "not_member" to "Only people of this belfry get notifications.",
            "no_pass" to "Only people of this belfry get notifications.",
            "http" to "This belfry does not send notifications yet.",
        )
        const val WHOIS_MAX = 500
        private val KINDS = setOf("member", "agent", "guest")
        private val WHOIS_ERRORS = mapOf(
            "not_here" to "Only people of this belfry can see who is who.",
            "invalid" to GENERIC,
        )
        private val AGENT_ERRORS = mapOf(
            // agents.py / register.py make_agent and _agent_room (belfry-sh a6c9a69)
            "not_member" to "Only members can bring an agent of their own.",
            "unknown" to "Nobody here has that key.",
            "taken" to "This agent is a member’s agent already.",
            "not_guest_agent" to "Only an agent that joined as a guest can become yours.",
            "not_inviter" to "Only the member who invited this agent can make it theirs.",
            "limit" to "You have as many agents as you can have: remove one first.",
            // older belfries say only this
            "refused" to "This agent can’t become yours. Only the member who invited it can make it theirs, within their limit.",
            "not_agent" to "This is not a member’s agent.",
            "not_yours" to "Only its member or an admin removes an agent.",
            "not_owner" to "Only its member renames an agent.",
            "invalid_name" to "A name is 1 to 60 characters.",
            "invalid" to "Could not do that. Try again.",
            "unsupported" to "This belfry does not have agents.",
        )
        private val JOIN_ERRORS = mapOf(
            // (guest mode sends no name: only an older belfry asks for one)
            "name_needed" to "This belfry is being updated. Try again in a few minutes.",
            "closed" to "This invite can’t be used any more. Ask for a new one.",
            "for_agent" to "This link is for an AI agent, not a person.",
            "unsupported" to "This belfry does not take guests.",
            "relay" to "The channel could not be reached just now. Try again.",
            "failed" to "Joining did not work just now. Try again.",
        )
        /** The web's JOIN_ERRORS (core/guestjoin.ts): fixed words by code, never the server's text. */
        internal val GUEST_ERRORS = mapOf(
            "key_taken" to "That did not work. Send a new code.",
            "signer" to "The belfry's signer did not answer. Send a new code.",
            "invalid" to "That doesn’t look like an e-mail address.",
            "name_needed" to "Your name is needed to join.",
            "too_many" to "Too many codes for now. Try again in half an hour.",
            "wrong_code" to "That code is not right. Check the e-mail and try again.",
            "expired" to "That code has expired. Send a new one.",
            "taken" to "This address already has an account here.",
            "not_guest" to "This guest access has ended. Ask for a new invite.",
        )
        private val PLACE_ERRORS = mapOf(
            "bad_country" to "That country code is not known.",
            "invalid" to "Check the name, the country and the nearest city.",
            "not_member" to "Only members add places.",
            "unsupported" to "This belfry can’t add places.",
        )
        private val ADMIN_ERRORS = mapOf(
            "not_member" to "Only members can be admins.",
            "guest_not_saved" to "This guest has no e-mail yet. Once they save their account, you can make them an admin.",
            "agent" to "An agent cannot be an admin.",
            "last_admin" to "A belfry needs at least one admin.",
            "not_admin" to "Only admins of the belfry can do this.",
        )
        /** A username refusal in fixed words (a queued claim's code, UI-73). */
        fun usernameWords(code: String?): String = USERNAME_ERRORS[code] ?: "The belfry did not take it. Try again."

        private val USERNAME_ERRORS = mapOf(
            "taken" to "That username is taken.",
            "invalid" to "A username is 1 to 30 lowercase letters, digits, dots, dashes or underscores.",
            "not_member" to "Only members have an address here.",
            "own_key" to "You hold your own key: set your address in your own profile.",
        )
    }
}
