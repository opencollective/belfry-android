package sh.belfry.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Hex
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.ApiMe
import sh.belfry.core.model.ApiTicket
import sh.belfry.core.model.EventStatus
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.SlugCheck
import sh.belfry.core.model.TicketScan
import sh.belfry.core.model.Attendee
import sh.belfry.core.model.AttendeeList
import sh.belfry.core.model.CheckInResult
import sh.belfry.core.model.GroupRole
import sh.belfry.core.nostr.long
import sh.belfry.core.model.Visibility
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

/**
 * Belfry events through the belfry's API (services/onboarding/belfry_onboarding/events.py):
 * `<api base>/events/<link>` (read), `/events/slug`, `PUT /events/<d>/slug`, `POST /events/<d>/join`,
 * `/apply`, `/decide`, and co-host links (`POST /channel-invites` with `role: host`). Every call is
 * signed by the member (NIP-98). Failures are [ApiException]s with fixed messages chosen by the
 * server's `error` key; for a key not known here, its own words ([ServerWords]).
 */
class EventsApi(private val api: BelfryApi, private val signer: Signer) {
    private val base: String get() = api.community.apiBase + "/events"

    private fun fail(status: Int, body: JsonObject?, fallback: String, own: Map<String, String> = emptyMap()): Nothing {
        val code = body?.s("error")?.ifEmpty { null } ?: if (status == 0) "network" else "http"
        throw ApiException(code, status, own[code] ?: ERRORS[code] ?: ServerWords.of(status, body) ?: fallback)
    }

    /** The event as the belfry tells it to me. Codes: `not_found`, `members_only`. */
    suspend fun event(link: String): ApiEvent = eventWithBody(link).first

    /** The event and the belfry's JSON for it (kept on the device, UI-72). */
    suspend fun eventWithBody(link: String): Pair<ApiEvent, JsonObject> {
        val (status, body) = api.signedFetch(signer, "$base/${encodeURIComponent(link)}")
        if (status == 403) throw ApiException("members_only", 403, ERRORS.getValue("members_only"))
        if (status == 404) throw ApiException("not_found", 404, ERRORS.getValue("not_found"))
        if (status !in 200..299 || body == null) fail(status, body, "The event could not be read just now.")
        return (parse(body, api.community.domain) ?: throw ApiException("http", status, "The event could not be read just now.")) to body
    }

    /** Is that custom URL free? EVENT: the event it is for (its own name counts as free). */
    suspend fun slug(name: String, event: String = ""): SlugCheck {
        val q = "name=" + encodeURIComponent(name) + if (event.isNotEmpty()) "&event=" + encodeURIComponent(event) else ""
        val (status, body) = api.signedFetch(signer, "$base/slug?$q")
        if (status !in 200..299 || body == null) fail(status, body, "Could not check the URL.")
        return SlugCheck(body["free"].bool() ?: false, body.s("suggestion") ?: name, body.s("problem"))
    }

    /**
     * What the belfry reads from an event's own site (SPEC 19.93; `GET <api>/event-details?url=`, members and their
     * agents): null when nothing usable came, it isn't allowed, or the belfry can't be reached.
     */
    suspend fun details(url: String): sh.belfry.core.model.EventDetails.Found? {
        val (status, body) = try { api.signedFetch(signer, api.community.apiBase + "/event-details?url=" + encodeURIComponent(url)) } catch (e: Exception) { return null }
        if (status !in 200..299) return null
        return sh.belfry.core.model.EventDetails.read(body, url, sh.belfry.core.model.EventDetails.originOf(api.community.apiBase))
    }

    /** A host sets the event's URL to /events/<slug>. Codes: `taken`, `invalid`, `not_host`. */
    suspend fun claimSlug(d: String, slug: String) {
        val (status, body) = api.signedFetch(signer, "$base/$d/slug", "PUT", buildJsonObject { put("slug", JsonPrimitive(slug)) })
        if (status !in 200..299) fail(status, body, "That URL could not be set.")
    }

    /** Take an open ticket (the belfry checks the places and issues it). Codes: `full`, `needs_application`, `members_only`, `cancelled`, `ended`… */
    suspend fun join(d: String, ticket: String) {
        val (status, body) = api.signedFetch(signer, "$base/$d/join", "POST", buildJsonObject { put("ticket", JsonPrimitive(ticket)); DeviceModel.into(this) })
        if (status !in 200..299) fail(status, body, "That did not work. Try again.")
    }

    /**
     * `POST <api>/codes/check` (open-belfry/server docs/sales.md §18.5): what CODE does to COUNT of the ticket D (its full d
     * tag). Never queued: it only reads. A refusal comes back in the board's words (events/code-refusals), never the belfry's.
     */
    suspend fun checkCode(d: String, title: String, code: String, count: Int, zone: java.time.ZoneId): sh.belfry.core.model.CodeAnswer {
        val (status, body) = try {
            api.signedFetch(signer, api.community.apiBase + "/codes/check", "POST", buildJsonObject {
                put("ticket", JsonPrimitive(d)); put("code", JsonPrimitive(code.trim())); put("count", JsonPrimitive(count))
            })
        } catch (e: java.io.IOException) { 0 to null }
        val ok = if (status in 200..299 && body != null) sh.belfry.core.model.EventCodes.parse(code, body) else null
        if (ok != null) return sh.belfry.core.model.CodeAnswer.Ok(ok)
        val error = body?.s("error")?.ifEmpty { null } ?: when (status) { 0 -> "network"; 429 -> "too_many"; else -> null }
        val ends = (body?.get("expires_at") as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()
        return sh.belfry.core.model.CodeAnswer.Refused(error ?: "http", sh.belfry.core.model.EventCodes.refusal(error, title, ends, zone, ERRORS))
    }

    // ---- discount codes, the hosts' side (docs/sales.md §18.3): never queued, the screen waits for each answer --------------

    private fun codesBase(link: String) = "$base/" + java.net.URLEncoder.encode(link, "UTF-8").replace("+", "%20") + "/codes"
    private fun codePath(link: String, code: String) =
        codesBase(link) + "/" + java.net.URLEncoder.encode(sh.belfry.core.model.HostCodes.norm(code), "UTF-8")

    private fun codesFail(status: Int, body: JsonObject?): Nothing {
        val code = body?.s("error")?.ifEmpty { null } ?: if (status == 0) "network" else "http"
        if (code == "invalid") {
            val f = body?.s("field") ?: ""
            throw ApiException("invalid:$f", status, sh.belfry.core.model.HostCodes.fieldMessage(f))
        }
        throw ApiException(code, status, sh.belfry.core.model.HostCodes.HOST_ERRORS[code] ?: ERRORS[code] ?: ServerWords.of(status, body) ?: sh.belfry.core.model.HostCodes.FAILED)
    }

    /** The event's codes, newest first (hosts only; `GET /events/<link>/codes`). */
    suspend fun eventCodes(link: String): List<sh.belfry.core.model.EventCode> {
        val (status, body) = api.signedFetch(signer, codesBase(link))
        if (status !in 200..299 || body == null) codesFail(status, body)
        return sh.belfry.core.model.HostCodes.list(body)
    }

    /** One code and who used it. */
    suspend fun eventCode(link: String, code: String): sh.belfry.core.model.EventCodeDetail {
        val (status, body) = api.signedFetch(signer, codePath(link, code))
        val d = if (status in 200..299) sh.belfry.core.model.HostCodes.detail(body) else null
        return d ?: codesFail(status, body)
    }

    /** New code (BODY from `CodeDraft.body`). Codes: `invalid:<field>`, `invalid_code`, `code_taken`, `unknown_ticket`, `event_over`, `too_many`. */
    suspend fun createEventCode(link: String, body: JsonObject): sh.belfry.core.model.EventCode {
        val (status, answer) = api.signedFetch(signer, codesBase(link), "POST", body)
        val c = if (status in 200..299) sh.belfry.core.model.HostCodes.parse(answer) else null
        return c ?: codesFail(status, answer)
    }

    /** Pause (PAUSED) or resume; the same state again is the same answer. */
    suspend fun setEventCode(link: String, code: String, paused: Boolean): sh.belfry.core.model.EventCode {
        val (status, answer) = api.signedFetch(signer, codePath(link, code), "POST",
            buildJsonObject { put("state", JsonPrimitive(if (paused) "paused" else "active")) })
        val c = if (status in 200..299) sh.belfry.core.model.HostCodes.parse(answer) else null
        return c ?: codesFail(status, answer)
    }

    suspend fun deleteEventCode(link: String, code: String) {
        val (status, answer) = api.signedFetch(signer, codePath(link, code) + "/delete", "POST", JsonObject(emptyMap()))
        if (status !in 200..299) codesFail(status, answer)
    }

    /** A guest's application: their own signed 9021, which the belfry hands to the group. */
    suspend fun apply(d: String, ticket: String, request: Event) {
        val (status, body) = api.signedFetch(signer, "$base/$d/apply", "POST", buildJsonObject {
            put("ticket", JsonPrimitive(ticket))
            put("request", request.toJson())
            DeviceModel.into(this)
        })
        if (status !in 200..299) fail(status, body, "Your application did not go through. Try again.")
    }

    /**
     * The invitee answers an invitation to co-host (`POST /events/<d>/cohost-invites/answer {"accept"}`, docs/checkin.md): accept →
     * `{"state": "accepted", "host": true}` after the groups key's 9000; decline → `{"state": "declined"}`. Returns the state.
     */
    suspend fun answerCohost(d: String, accept: Boolean): String {
        val (status, body) = api.signedFetch(signer, "$base/$d/cohost-invites/answer", "POST", buildJsonObject { put("accept", JsonPrimitive(accept)) })
        if (status !in 200..299) fail(status, body, sh.belfry.core.model.CohostText.FAILED, sh.belfry.core.model.CohostText.ERRORS)
        return body?.s("state") ?: if (accept) "accepted" else "declined"
    }

    /**
     * Every pending invitation to co-host of the signed-in person (`GET /me/cohost-invites`, NIP-98, docs/checkin.md,
     * server 167051e), soonest event first. A belfry without the list (404) has none to give: empty.
     */
    suspend fun cohostInvites(): List<sh.belfry.core.model.PendingCohost> {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/me/cohost-invites")
        if (status == 404) return emptyList()
        if (status !in 200..299) fail(status, body, sh.belfry.core.model.CohostText.FAILED)
        return sh.belfry.core.model.PendingCohost.list(body)
    }

    /** EV-94: my own applications (`GET /me/applications`): each record names its thread and hosts' group. Null = no answer. */
    suspend fun myApplications(): kotlinx.serialization.json.JsonObject? {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/me/applications")
        return if (status in 200..299) body else null
    }

    /** EV-94: an event's applications, for its hosts (`GET /events/<link>/applications`). Null = no answer (not a host…). */
    suspend fun eventApplications(link: String): kotlinx.serialization.json.JsonObject? {
        val (status, body) = api.signedFetch(signer, "$base/" + java.net.URLEncoder.encode(link, "UTF-8").replace("+", "%20") + "/applications")
        return if (status in 200..299) body else null
    }

    /** A host who can't moderate on the relay (a guest co-host): the belfry approves or declines for them. */
    suspend fun decide(d: String, pubkey: String, approve: Boolean, ticket: String?) {
        val (status, body) = api.signedFetch(signer, "$base/$d/decide", "POST", buildJsonObject {
            put("pubkey", JsonPrimitive(pubkey))
            put("action", JsonPrimitive(if (approve) "approve" else "decline"))
            if (ticket != null) put("ticket", JsonPrimitive(ticket))
        })
        if (status !in 200..299) fail(status, body, "That did not work.")
    }

    /** §8: a host answers an application by its id (ACTION approve / decline; PAID: a priced ticket paid outside the checkout). */
    suspend fun decideApplication(d: String, id: String, approve: Boolean, ticket: String?, paid: Boolean) {
        val (status, body) = api.signedFetch(signer, "$base/$d/decide", "POST", buildJsonObject {
            put("application", id.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(id))
            put("action", JsonPrimitive(if (approve) "approve" else "decline"))
            if (ticket != null) put("ticket", JsonPrimitive(ticket))
            if (paid) put("paid", JsonPrimitive(true))
        })
        if (status !in 200..299) fail(status, body, "That did not work. Try again.")
    }

    /** A co-host invitation link: for one person, for a day. Whoever opens it becomes a host. */
    suspend fun coHostLink(groupId: String): String {
        val (status, body) = api.signedFetch(signer, api.community.channelInvites, "POST", buildJsonObject {
            put("channel", JsonPrimitive(groupId))
            put("role", JsonPrimitive("host"))
            put("people", JsonPrimitive(1))
            put("link_days", JsonPrimitive(1))
        })
        val url = body?.s("url")
        if (status !in 200..299 || url == null || !url.startsWith("https://")) fail(status, body, "The link could not be made.", mapOf("invalid" to "This event can’t have co-host links.", "not_allowed" to "You can’t invite here.", "guest" to "Guests can’t make co-host links."))
        return url
    }

    // ---- meetings: people who are not on the belfry (meetingguests.py) --------------------------------

    /**
     * The belfry makes an account for someone a meeting's host adds by name: with EMAIL, the
     * account behind that address (a member stays themselves); without, a guest account held by
     * the host until they hand it over. CHANNEL is the meeting's chat (`ev-<d>`); the person is
     * put in it. Returns their key. Codes: `invalid`, `not_host`, `guest`, `no_channel`,
     * `unsupported`, `signer`.
     */
    suspend fun meetingGuest(channel: String, name: String, email: String?): String {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/meeting-guests", "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel))
            put("name", JsonPrimitive(name.trim().take(100)))
            if (!email.isNullOrBlank()) put("email", JsonPrimitive(email.trim()))
        })
        val pubkey = body?.s("pubkey")?.lowercase()
        if (status !in 200..299 || pubkey == null || !Hex.isKey(pubkey)) fail(status, body, "Could not add them just now.", MEETING_ERRORS)
        return pubkey
    }

    /** The host who made a name-only account hands it to its person: their address goes on it. Codes: `invalid`, `not_yours`, `has_email`, `taken`. */
    suspend fun meetingGuestTransfer(pubkey: String, email: String) {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/meeting-guests/transfer", "POST", buildJsonObject {
            put("pubkey", JsonPrimitive(pubkey))
            put("email", JsonPrimitive(email.trim()))
        })
        if (status !in 200..299) fail(status, body, "That did not work. Try again.", MEETING_ERRORS)
    }

    // ---- check-in and roles in a group (SPEC 19.29, collective-belfry docs/checkin.md) ----------

    /** A 404 without one of the endpoint's codes (or a 405): the belfry is older ("This belfry needs an update."). */
    private fun checkinFail(status: Int, body: JsonObject?, fallback: String, known: Set<String>): Nothing {
        val code = body?.s("error") ?: ""
        if ((status == 404 && code !in known) || status == 405) throw ApiException("update_needed", status, UPDATE_NEEDED)
        fail(status, body, fallback, CHECKIN_ERRORS)
    }

    /** Ticket holders with their check-in state (hosts, co-hosts, stewards). Codes: `not_allowed`. */
    /** EMAILS (hosts, EV-119): each with the address the belfry writes to. */
    suspend fun attendees(d: String, emails: Boolean = false): AttendeeList {
        val (status, body) = api.signedFetch(signer, "$base/$d/attendees", "POST", JsonObject(if (emails) mapOf("emails" to JsonPrimitive(true)) else emptyMap()))
        if (status !in 200..299 || body == null) checkinFail(status, body, "The list could not be loaded.", setOf("not_allowed"))
        val people = body["people"].arr()?.mapNotNull { it.obj()?.let(::attendee) } ?: emptyList()
        return AttendeeList(people, body["going"].int() ?: people.size, body["checked_in"].int() ?: people.count { it.checkedIn != null })
    }

    /** Check someone in (by their ticket's CODE or their PUBKEY), or UNDO it; PEEK: who it is, nothing recorded. Codes: `no_ticket`, `not_allowed`. */
    suspend fun checkIn(d: String, code: String? = null, pubkey: String? = null, undo: Boolean = false, peek: Boolean = false): CheckInResult {
        val (status, body) = api.signedFetch(signer, "$base/$d/checkin", "POST", buildJsonObject {
            if (code != null) put("code", JsonPrimitive(code)) else if (pubkey != null) put("pubkey", JsonPrimitive(pubkey))
            if (undo) put("undo", JsonPrimitive(true))
            if (peek) put("peek", JsonPrimitive(true))
        })
        val p = body?.get("person")?.obj()?.let(::attendee)
        if (status !in 200..299 || body == null || p == null) checkinFail(status, body, "That did not work. Try again.", setOf("no_ticket", "not_allowed"))
        return CheckInResult(p, body["already"].bool() ?: false)
    }

    /** Change PUBKEY's role in a channel, group or event (`POST /group-roles`). */
    suspend fun setGroupRole(channel: String, pubkey: String, role: GroupRole): GroupRole {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/group-roles", "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel)); put("pubkey", JsonPrimitive(pubkey)); put("role", JsonPrimitive(role.key))
        })
        if (status !in 200..299) checkinFail(status, body, "The role could not be changed.", ROLE_CODES)
        return GroupRole.entries.firstOrNull { it.key == body?.s("role") } ?: role
    }

    /** Take PUBKEY out of a channel, group or event through the belfry (`role: removed`); an older belfry: `update_needed`. */
    suspend fun removeFromGroup(channel: String, pubkey: String) {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/group-roles", "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel)); put("pubkey", JsonPrimitive(pubkey)); put("role", JsonPrimitive("removed"))
        })
        if (status !in 200..299) checkinFail(status, body, "They could not be removed.", ROLE_CODES)
    }

    /**
     * A group's name / description / access / archived state through the belfry (an admin by role:
     * the relay refuses their own 9002). Returns the `archived` the belfry answers with, null when
     * it says nothing about it (a belfry from before archiving).
     */
    suspend fun groupMeta(channel: String, name: String? = null, about: String? = null, closed: Boolean? = null, prompt: String? = null, archived: Boolean? = null, isPrivate: Boolean? = null): Boolean? {
        val (status, body) = api.signedFetch(signer, api.community.apiBase + "/group-meta", "POST", buildJsonObject {
            put("channel", JsonPrimitive(channel))
            if (name != null) put("name", JsonPrimitive(name))
            if (about != null) put("about", JsonPrimitive(about))
            if (closed != null) put("closed", JsonPrimitive(closed))
            if (prompt != null) put("prompt", JsonPrimitive(prompt))
            if (archived != null) put("archived", JsonPrimitive(archived))
            if (isPrivate != null) put("private", JsonPrimitive(isPrivate))
        })
        if (status !in 200..299) checkinFail(status, body, "The change could not be saved.", setOf("not_allowed", "not_found", "invalid", "relay", "archived", "always_open"))
        return body?.get("archived")?.bool()
    }

    companion object {
        const val UPDATE_NEEDED = "This belfry needs an update."
        /** A queued role change's refusal in fixed words (UI-73). */
        fun roleWords(code: String?): String = CHECKIN_ERRORS[code] ?: "The role could not be changed."

        /** `POST /group-roles` from the outbox: a refusal that means the belfry is older than `role: removed` (404 with no known code, 405). */
        fun roleUnsupported(error: String?): Boolean {
            val e = error ?: return false
            if (e.startsWith("invalid: http 405")) return true
            return e.startsWith("invalid: http 404") && sh.belfry.core.outbox.Outbox.refusalCode(e) !in ROLE_CODES
        }

        /** The body of `POST /group-roles` (a role, or `removed`). */
        fun groupRoleBody(channel: String, pubkey: String, role: String): JsonObject = buildJsonObject {
            put("channel", JsonPrimitive(channel)); put("pubkey", JsonPrimitive(pubkey)); put("role", JsonPrimitive(role))
        }

        private val ROLE_CODES = setOf("not_allowed", "not_in_group", "last_admin", "guest_not_saved", "agent", "events_only", "always_admin", "invalid", "relay", "archived")
        private val CHECKIN_ERRORS = mapOf(
            "not_allowed" to "Only the admins can change this.",
            "not_in_group" to "This person isn’t in the group.",
            "last_admin" to "A group keeps at least one admin.",
            "guest_not_saved" to "This guest has no e-mail yet. Once they save their account, they can be an admin.",
            "agent" to "An agent can’t be an admin.",
            "events_only" to "Door is for events.",
            "always_admin" to "The host and the belfry’s stewards stay admins.",
            "invalid" to "That did not work. Try again.",
            "relay" to "The event could not be reached. Try again.",
            "no_ticket" to "Not a ticket for this event",
            "archived" to "This group is archived: nothing changes in it until it is unarchived.",
            "always_open" to "The Town square can’t be archived.",
            "update_needed" to UPDATE_NEEDED,
        )

        fun attendee(x: JsonObject): Attendee? {
            val pk = x.s("pubkey")?.takeIf { Hex.isKey(it) } ?: return null
            return Attendee(pk, (x.s("name") ?: "").take(100), (x.s("ticket") ?: "").take(200), (x.s("ticket_title") ?: "").take(120),
                x.s("rsvp"), x["checked_in"].long(), (x.s("role") ?: "member").take(20), if ("email" in x) x.s("email").orEmpty().take(320) else null)
        }

        private val MEETING_ERRORS = mapOf(
            "invalid" to "That name or e-mail can’t be used.",
            "invalid_json" to "That did not work. Try again.",
            "not_host" to "Only the meeting’s hosts add people to it.",
            "guest" to "Only members add people to a meeting.",
            "no_channel" to "The meeting is not on the belfry yet. Try again in a moment.",
            "not_yours" to "Only who added this person can hand their account over.",
            "has_email" to "This account has an e-mail already.",
            "taken" to "That address has an account already.",
            "unsupported" to "This belfry can’t make accounts for people yet.",
            "signer" to "The account could not be made just now. Try again.",
            "http" to "This belfry can’t make accounts for people yet.",
        )

        /** The API's answer, or null when it is not an event. Text fields are cut to sane lengths. */
        fun parse(o: JsonObject, domain: String = ""): ApiEvent? {
            val d = o.s("d") ?: return null
            val coord = o.s("coord") ?: return null
            val group = o.s("group") ?: return null
            // `me` (events v1) and `viewer` (the check-in contract, SPEC 19.29): read both, viewer's fields win
            val mo = o["me"].obj()
            val vo = o["viewer"].obj()
            val me = if (mo == null && vo == null) null else {
                val m = JsonObject((mo ?: JsonObject(emptyMap())) + (vo ?: JsonObject(emptyMap())))
                val code = m.s("ticket_code")?.takeIf { TicketScan.isCode(it) }
                val url = m.s("ticket_url")?.takeIf { code != null && it.startsWith("https://") && it.endsWith("/t/$code") && it.length <= 400 }
                ApiMe(
                    host = m["host"].bool() ?: false, ticket = m.s("ticket"), applied = m["applied"].bool() ?: false,
                    waitlist = m["waitlist"].bool() ?: false, declined = m["declined"].bool() ?: false,
                    rsvp = Rsvp.of(m.s("rsvp")), member = m["member"].bool() ?: false,
                    ticketCode = code, ticketUrl = url, checkedIn = m["checked_in"].long(),
                    roles = m["roles"].arr()?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.filter { it in setOf("host", "cohost", "steward") } ?: emptyList(),
                    mayCheckIn = m["may_check_in"].bool() ?: false,
                    cohostInvite = sh.belfry.core.model.CohostInvite.parse(mo?.get("cohost_invite").obj()),
                    gifts = m["gifts"].arr()?.flatMap { it.obj()?.get("invites").arr().orEmpty() }?.mapNotNull { i ->
                        val x = i.obj() ?: return@mapNotNull null
                        sh.belfry.core.model.GiftLink(
                            x.s("code")?.takeIf { it.length in 4..64 } ?: return@mapNotNull null, (x.s("ticket_title") ?: "Ticket").take(200),
                            x.s("url")?.takeIf { it.startsWith("https://") && it.length <= 600 }, x["used"].bool() ?: false,
                            x["used_at"].long() ?: x.s("used_at")?.let { t -> try { java.time.OffsetDateTime.parse(t).toEpochSecond() } catch (e: Exception) { null } },
                        )
                    }?.take(200) ?: emptyList(),
                )
            }
            return ApiEvent(
                d = d, coord = coord, kind = o["kind"].int() ?: 31923, group = group, link = o.s("link") ?: d, url = o.s("url") ?: "",
                title = (o.s("title") ?: "Untitled").take(200), description = (o.s("description") ?: "").take(20_000),
                allDay = o["all_day"].bool() ?: false, start = o.s("start"), end = o.s("end"), tz = o.s("tz") ?: "",
                location = (o.s("location") ?: "").take(300), online = o["online"].bool() ?: false,
                links = o["links"].arr()?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { u -> u.startsWith("https://") } } ?: emptyList(),
                website = o.s("website")?.takeIf { it.startsWith("https://") }?.take(2000),
                cover = o.s("cover")?.takeIf { it.startsWith("https://") },
                visibility = Visibility.of(o.s("visibility")),
                status = if (o.s("status") == "cancelled") EventStatus.CANCELLED else EventStatus.SCHEDULED,
                statusReason = (o.s("status_reason") ?: "").take(500),
                hosts = o["hosts"].arr()?.mapNotNull { h -> h.obj()?.let { x -> x.s("pubkey")?.let { it to (x.s("name") ?: "").take(100) } } } ?: emptyList(),
                hostedBy = o["hosted_by"].arr()?.mapNotNull { h ->
                    // objects like `hosts`, or bare keys
                    h.obj()?.let { x -> x.s("pubkey")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }?.let { it to (x.s("name") ?: "").take(100) } }
                        ?: (h as? JsonPrimitive)?.takeIf { it.isString && sh.belfry.core.crypto.Hex.isKey(it.content) }?.let { it.content to "" }
                } ?: emptyList(),
                tickets = o["tickets"].arr()?.mapNotNull { t ->
                    t.obj()?.let { x ->
                        val td = x.s("d") ?: return@let null
                        ApiTicket(
                            td, x.s("id") ?: td.substringAfter(':'), (x.s("title") ?: "Ticket").take(120), (x.s("summary") ?: "").take(300),
                            x["quantity"].int(), x["left"].int(), x["closed"].bool() ?: false, (x.s("prompt") ?: "").take(500),
                            x["members"].bool() ?: false, x["position"].int() ?: 0, x["implicit"].bool() ?: false,
                            cost = apiPrice(x),
                            checkoutUrl = if (x["can_pay"].bool() == true) sh.belfry.core.model.checkoutUrlOf(x.s("checkout_url"), domain) else null,
                        )
                    }
                } ?: emptyList(),
                going = o["going"].int() ?: 0, community = (o.s("community") ?: "").take(100), me = me,
                codes = o["codes"].bool() ?: false,
                questions = asks(o["questions"]),
                form = sh.belfry.core.model.QuestionForm.parsed(o["questions"]),
            )
        }

        /** `questions` (a form with `fields`, or a list) that asks at least one thing; in a shape this build doesn't know: it asks. */
        internal fun asks(q: kotlinx.serialization.json.JsonElement?): Boolean = when (q) {
            null, kotlinx.serialization.json.JsonNull -> false
            is kotlinx.serialization.json.JsonArray -> q.isNotEmpty()
            is JsonObject -> q["fields"].arr()?.isNotEmpty() ?: true
            else -> true
        }

        private val ERRORS = mapOf(
            "not_found" to "There is no such event here.",
            "members_only" to "This event is for members.",
            "too_many" to "Too many requests for now. Try again in a minute.",
            "cancelled" to "This event is cancelled.",
            "ended" to "This event is over.",
            "no_ticket" to "Pick one of the event’s tickets.",
            "needs_application" to "This ticket takes an application.",
            "full" to "This ticket is full: join the waitlist.",
            "use_join" to "This ticket is open: take it.",
            "name_needed" to "Tell us your name.",
            "email_needed" to "An application needs your e-mail address.",
            "member_email" to "This address belongs to a member: sign in with it instead.",
            "private_answers" to sh.belfry.core.model.ApplyOnWeb.WORDS,
            "publish_yourself" to "That did not work. Try again.",
            "request_needed" to "Your application did not go through. Try again.",
            "bad_request" to "Your application did not go through. Try again.",
            "relay" to "The event could not be reached. Try again.",
            "failed" to "That did not work just now. Try again.",
            "not_host" to "Only the event’s hosts can do this.",
            "taken" to "Another event has that URL.",
            "invalid" to "That URL can’t be used.",
            "unsupported" to "This belfry does not have event guests yet.",
            "unauthorized" to "Your session was not accepted. Sign in again.",
            "no_pass" to "Only members can do this.",
            "network" to "No connection to the belfry.",
        )
    }
}

/** A ticket's price as `GET /events/<link>` gives it: `price` {amount, currency, vat, vat_included, until}, `prices`, `on_sale`. */
internal fun apiPrice(x: kotlinx.serialization.json.JsonObject): sh.belfry.core.model.TicketPrice {
    fun str(o: kotlinx.serialization.json.JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
    fun long(o: kotlinx.serialization.json.JsonObject?, k: String) = str(o, k)?.toDoubleOrNull()?.toLong()
    val p = x["price"] as? kotlinx.serialization.json.JsonObject
    val price = p?.let { o ->
        // an unreadable price comes with an empty amount: priced, "Paid" (never "€" alone)
        val amount = str(o, "amount")?.takeIf { it.isNotEmpty() } ?: return@let null
        val cur = str(o, "currency")?.takeIf { it.isNotEmpty() } ?: return@let null
        sh.belfry.core.model.Price(amount.take(12), cur.take(12), str(o, "vat")?.takeIf { it.isNotEmpty() }?.take(6), str(o, "vat_included") == "true", long(o, "until"))
    }
    val rows = (x["prices"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { r ->
        val o = r as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        sh.belfry.core.model.PriceRow(str(o, "amount")?.take(12) ?: return@mapNotNull null, str(o, "currency")?.take(12) ?: return@mapNotNull null, long(o, "from"), long(o, "until"))
    } ?: emptyList()
    val priced = price != null || rows.isNotEmpty() || str(x, "needs_payment") == "true"
    return sh.belfry.core.model.TicketPrice(price, priced, rows, str(x, "on_sale")?.let { it == "true" } ?: true)
}

/** What someone with no account is told about an event's address (SPEC 19.71). */
enum class EventDoor { OPEN, MEMBERS_ONLY, MISSING }

/**
 * `GET <api>/events/<link>` with no signature, as the web chat asks it signed out: 403 = the event
 * is for members, 404 = no such event. Nothing of the answer is read. Throws [ApiException] when
 * the belfry can't be asked.
 */
suspend fun BelfryApi.eventDoor(link: String): EventDoor {
    val (status, _) = plainFetch(community.apiBase + "/events/" + encodeURIComponent(link))
    return when {
        status == 403 -> EventDoor.MEMBERS_ONLY
        status == 404 -> EventDoor.MISSING
        status in 200..299 -> EventDoor.OPEN
        else -> throw ApiException("http", status, "The event could not be read just now.")
    }
}
