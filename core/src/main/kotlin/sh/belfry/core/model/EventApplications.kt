package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

// Applications to an event, kept at the belfry (open-belfry/server docs/event-applications.md at 5c602c1; EV-73…EV-78; Xavier
// via the lead, 2026-12-15): an application goes to the event's hosts only, never to the event's chat. Each is a thread
// (comments + reactions) between the applicant and the hosts, read and written through the belfry's API (not on a relay,
// not end-to-end encrypted). The event's chat is for people approved (and, on a priced ticket, paid).

/** Where an application stands (§2). */
enum class AppState(val wire: String) {
    PENDING("pending"), APPROVED("approved"), PAID("paid"), IN("in"), DECLINED("declined");

    companion object { fun of(s: String?): AppState? = entries.firstOrNull { it.wire == s } }
}

/** A person as the belfry names them: name, picture (https only), profile slug. Never a key or an address. */
data class AppPerson(val name: String, val picture: String?, val slug: String?)

/** One emoji on an application or a comment: how many, and whether one is mine. */
data class AppReaction(val emoji: String, val count: Int, val mine: Boolean)

data class AppComment(
    val id: String,
    val author: AppPerson,
    /** "host" or "applicant". */
    val byHost: Boolean,
    val at: Long,
    val text: String,
    val mine: Boolean,
    val reactions: List<AppReaction>,
)

data class EventApplicationRecord(
    val id: String,
    val eventD: String,
    val eventLink: String,
    val eventTitle: String,
    val ticketD: String?,
    val ticketTitle: String,
    val priced: Boolean,
    val waitlist: Boolean,
    val state: AppState,
    val answer: String,
    val created: Long,
    val lastActivity: Long,
    val decidedAt: Long?,
    val person: AppPerson,
    val reactions: List<AppReaction>,
    /** Oldest first; empty in a list (see [commentCount]). */
    val comments: List<AppComment>,
    val commentCount: Int,
    val canPay: Boolean,
    val checkoutUrl: String?,
    /** For hosts only: the applicant's account key. */
    val pubkey: String?,
) {
    val decided: Boolean get() = state != AppState.PENDING
}

/** Every rule and word of applications (the belfry's JSON read field by field; anything odd is left out). */
object EventApps {
    private val ID = Regex("^ap_[A-Za-z0-9]{6,40}$")
    private val COMMENT_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    const val MAX_ANSWER = 2000
    const val MAX_COMMENT = 8000

    fun isId(s: String?): Boolean = s != null && ID.matches(s)

    private fun https(s: String?): String? = s?.takeIf { it.startsWith("https://") && it.length <= 2000 }

    fun person(o: JsonObject?): AppPerson? {
        val name = o?.s("name")?.trim()?.take(100)?.takeIf { it.isNotEmpty() } ?: return null
        return AppPerson(name, https(o.s("picture")), o.s("slug")?.takeIf { Regex("^[a-z0-9._-]{1,64}$").matches(it) })
    }

    fun reactions(a: Any?): List<AppReaction> = (a as? JsonArray)?.mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        val emoji = o.s("emoji")?.takeIf { it.isNotEmpty() && it.length <= 16 } ?: return@mapNotNull null
        val n = o["count"].int() ?: return@mapNotNull null
        if (n <= 0) null else AppReaction(emoji, n, o["mine"].bool() ?: false)
    } ?: emptyList()

    fun comment(o: JsonObject?): AppComment? {
        val id = o?.s("id")?.takeIf { COMMENT_ID.matches(it) } ?: return null
        val author = person(o["author"].obj()) ?: return null
        val text = o.s("text")?.take(MAX_COMMENT) ?: return null
        return AppComment(id, author, o["author"].obj()?.s("role") == "host", o["at"].long() ?: 0, text, o["mine"].bool() ?: false, reactions(o["reactions"]))
    }

    /** One application (§2), or null when its id, state or person is missing. */
    fun parse(o: JsonObject?): EventApplicationRecord? {
        if (o == null) return null
        val id = o.s("id")?.takeIf(::isId) ?: return null
        val state = AppState.of(o.s("state")) ?: return null
        val ev = o["event"].obj()
        val d = ev?.s("d")?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: return null
        val t = o["ticket"].obj()
        val person = person(o["person"].obj()) ?: AppPerson("Someone", null, null)
        val comments = (o["comments"] as? JsonArray)?.mapNotNull { comment(it as? JsonObject) } ?: emptyList()
        return EventApplicationRecord(
            id = id, eventD = d, eventLink = ev.s("link")?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: d,
            eventTitle = ev.s("title")?.take(300) ?: "", ticketD = t?.s("d"), ticketTitle = t?.s("title")?.take(200) ?: "",
            priced = t?.get("priced").bool() ?: false, waitlist = o["waitlist"].bool() ?: false, state = state,
            answer = o.s("answer")?.take(MAX_ANSWER) ?: "", created = o["created"].long() ?: 0,
            lastActivity = o["last_activity"].long() ?: o["updated"].long() ?: o["created"].long() ?: 0, decidedAt = o["decided_at"].long(),
            person = person, reactions = reactions(o["reactions"]), comments = comments,
            commentCount = o["comment_count"].int() ?: comments.size, canPay = o["can_pay"].bool() ?: false,
            checkoutUrl = https(o.s("checkout_url")), pubkey = o.s("pubkey")?.takeIf(Hex::isKey),
        )
    }

    /** A list answer (`applications`), newest activity first. */
    fun list(o: JsonObject?): List<EventApplicationRecord> =
        ((o?.get("applications")) as? JsonArray)?.mapNotNull { parse(it as? JsonObject) }?.sortedByDescending { it.lastActivity } ?: emptyList()

    // ---- the belfry's shape again, to keep a copy on the device (UI-72), read back through [parse] ----

    private fun str(s: String?): kotlinx.serialization.json.JsonElement = if (s == null) kotlinx.serialization.json.JsonNull else JsonPrimitive(s)
    private fun personJson(p: AppPerson) = JsonObject(mapOf("name" to JsonPrimitive(p.name), "picture" to str(p.picture), "slug" to str(p.slug)))
    private fun reactionsJson(l: List<AppReaction>) = JsonArray(l.map { JsonObject(mapOf("emoji" to JsonPrimitive(it.emoji), "count" to JsonPrimitive(it.count), "mine" to JsonPrimitive(it.mine))) })

    fun toJson(a: EventApplicationRecord): JsonObject = JsonObject(buildMap {
        put("id", JsonPrimitive(a.id))
        put("event", JsonObject(mapOf("d" to JsonPrimitive(a.eventD), "link" to JsonPrimitive(a.eventLink), "title" to JsonPrimitive(a.eventTitle))))
        put("ticket", JsonObject(mapOf("d" to str(a.ticketD), "title" to JsonPrimitive(a.ticketTitle), "priced" to JsonPrimitive(a.priced))))
        put("waitlist", JsonPrimitive(a.waitlist)); put("state", JsonPrimitive(a.state.wire)); put("answer", JsonPrimitive(a.answer))
        put("created", JsonPrimitive(a.created)); put("last_activity", JsonPrimitive(a.lastActivity))
        a.decidedAt?.let { put("decided_at", JsonPrimitive(it)) }
        put("person", personJson(a.person)); put("reactions", reactionsJson(a.reactions))
        put("comments", JsonArray(a.comments.map { c -> JsonObject(mapOf(
            "id" to JsonPrimitive(c.id), "author" to JsonObject(personJson(c.author) + ("role" to JsonPrimitive(if (c.byHost) "host" else "applicant"))),
            "at" to JsonPrimitive(c.at), "text" to JsonPrimitive(c.text), "mine" to JsonPrimitive(c.mine), "reactions" to reactionsJson(c.reactions),
        )) }))
        put("comment_count", JsonPrimitive(a.commentCount)); put("can_pay", JsonPrimitive(a.canPay)); put("checkout_url", str(a.checkoutUrl))
        a.pubkey?.let { put("pubkey", JsonPrimitive(it)) }
    })

    fun listJson(l: List<EventApplicationRecord>): JsonObject = JsonObject(mapOf("applications" to JsonArray(l.map(::toJson))))

    /** My application of event D in a list of mine, else null. */
    fun mineFor(list: List<EventApplicationRecord>, d: String): EventApplicationRecord? = list.firstOrNull { it.eventD == d }

    /** A reaction toggled here, before the belfry's answer: mine added (or taken back). */
    fun toggled(list: List<AppReaction>, emoji: String): List<AppReaction> {
        val had = list.firstOrNull { it.emoji == emoji }
        return when {
            had == null -> list + AppReaction(emoji, 1, true)
            had.mine -> list.mapNotNull { if (it.emoji != emoji) it else if (it.count <= 1) null else it.copy(count = it.count - 1, mine = false) }
            else -> list.map { if (it.emoji != emoji) it else it.copy(count = it.count + 1, mine = true) }
        }
    }

    /**
     * Where I stand with an event once the belfry's record of my application is known (§4): BASE is what the relay and
     * the event's read say. A ticket, a maybe, a can't-go or hosting stay; otherwise the record says applied / waitlist /
     * declined (an application of the new kind has no 9021 to read).
     */
    fun myState(base: MyState, mine: EventApplicationRecord?): MyState {
        if (mine == null) return base
        if (base == MyState.TICKET || base == MyState.MAYBE || base == MyState.CANT || base == MyState.HOST) return base
        return when (mine.state) {
            AppState.PENDING, AppState.APPROVED, AppState.PAID -> if (mine.waitlist) MyState.WAITLIST else MyState.APPLIED
            AppState.DECLINED -> MyState.DECLINED
            AppState.IN -> base
        }
    }

    // ---- words ----

    const val TITLE = "Applications"
    const val MINE = "My application"
    const val NONE = "No applications yet."
    const val NONE_PENDING = "Nobody is waiting for an answer."
    const val PRIVATE_NOTE = "Only you and the event’s hosts see this."
    const val HOSTS_NOTE = "Only the applicant and the event’s hosts see this."
    const val APPROVE = "Approve"
    const val APPROVE_PAID = "Approve, paid elsewhere"
    const val DECLINE = "Decline"
    const val REPLY_HINT = "Write to the hosts"
    const val SEND = "Send"
    const val PAY = "Pay for your ticket"
    const val NOT_READ = "The application could not be read just now."
    const val OFFLINE = "It will load when you are back online."

    fun replyHintHost(first: String): String = "Write to $first"

    fun stateWord(s: AppState, priced: Boolean): String = when (s) {
        AppState.PENDING -> "Waiting for the hosts"
        AppState.APPROVED -> if (priced) "Approved: you can pay for your ticket" else "Approved"
        AppState.PAID -> "Paid: your place is on its way"
        AppState.IN -> "You have a place"
        AppState.DECLINED -> "Declined"
    }

    /** The same state as a host reads it (about the applicant). */
    fun hostStateWord(s: AppState, priced: Boolean): String = when (s) {
        AppState.PENDING -> "Waiting for an answer"
        AppState.APPROVED -> if (priced) "Approved, not paid yet" else "Approved"
        AppState.PAID -> "Paid"
        AppState.IN -> "Has a place"
        AppState.DECLINED -> "Declined"
    }

    fun countLine(pending: Int): String = when (pending) {
        0 -> "None waiting"
        1 -> "1 waiting for an answer"
        else -> "$pending waiting for an answer"
    }

    fun comments(n: Int): String = if (n == 1) "1 comment" else "$n comments"

    /** The refusals of §3, in our words. */
    val ERRORS = mapOf(
        "none" to "You have no application to this event.",
        "unknown" to "This application is no longer there.",
        "not_host" to "Only the event’s hosts can do this.",
        "use_app" to "Decide from the app.",
        "invalid" to "That can’t be sent.",
        "too_many" to "Too many messages for now. Try again in a little while.",
        "unsupported" to "This belfry does not take applications this way.",
        "in_progress" to "Still being sent. Try again in a moment.",
        "relay" to "The event’s chat could not be reached. Nothing changed: try again.",
        "unauthorized" to "Your session was not accepted. Sign in again.",
        "not_found" to "There is no such event here.",
        "network" to "No connection to the belfry.",
    )
    const val FAILED = "That did not work. Try again."
}
