package sh.belfry.core.outbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

/**
 * Which relay an event goes to: the NIP-29 groups relay or the community ("main") relay; or
 * [API]: a signed call to the belfry's HTTP API queued like an event (`OutboxItem.path` +
 * `body`, NIP-98 signed when it is sent; SPEC 19.37).
 */
enum class Target(val key: String) {
    GROUPS("groups"), MAIN("main"), API("api");

    companion object {
        fun of(key: String): Target = when (key) { "main" -> MAIN; "api" -> API; else -> GROUPS }
    }
}

/** A file waiting to be uploaded with its message. The bytes live in the store under [blobKey]. */
data class Attachment(
    val blobKey: String,
    val name: String,
    val mime: String,
    val size: Long,
    val width: Int? = null,
    val height: Int? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("blobKey", JsonPrimitive(blobKey))
        put("name", JsonPrimitive(name))
        put("mime", JsonPrimitive(mime))
        put("size", JsonPrimitive(size))
        if (width != null) put("width", JsonPrimitive(width))
        if (height != null) put("height", JsonPrimitive(height))
    }

    companion object {
        fun fromJson(o: JsonObject): Attachment = Attachment(
            blobKey = o.s("blobKey") ?: "",
            name = o.s("name") ?: "",
            mime = o.s("mime") ?: "application/octet-stream",
            size = o["size"].long() ?: 0,
            width = o["width"].int(),
            height = o["height"].int(),
        )
    }
}

enum class OutboxStatus(val key: String) { QUEUED("queued"), FAILED("failed") }

/**
 * A write saved locally before anything goes on the network (SPEC 5). Shown in the feed at once
 * as if published (see [asEvent]); removed when the relay says OK.
 */
data class OutboxItem(
    val localId: String,
    val target: Target,
    val kind: Int,
    val content: String,
    val tags: List<Tag>,
    val createdAt: Long,
    val attachments: List<Attachment> = emptyList(),
    val status: OutboxStatus = OutboxStatus.QUEUED,
    val error: String? = null,
    val tries: Int = 0,
    /** An event signed already (a gift wrap, by its one-time key): published as is. */
    val signed: Event? = null,
    /** The direct message or e-mail it carries, told when it is out. */
    val dm: String? = null,
    /** [Target.API]: the call's path under the API base (`/group-meta`), POSTed with [body] (JSON). */
    val path: String? = null,
    val body: String? = null,
    /** When the community relay first refused it with "not in whitelist" (seconds; 0 = never): tried again for 10 minutes from then (SPEC 19.79). */
    val notListedAt: Long = 0,
    /**
     * Signed at sending by this DEVICE's own key (the session's NIP-46 client key), never through the signer and
     * never by the account: format 3's device-signed events (SPEC 19.82; the `belfry:device:reads` marker). Dated
     * when it is signed. With no device key it fails.
     */
    val byDevice: Boolean = false,
    /**
     * Format 3 (SPEC 19.83): a people 8572 under the conversation key K (public): it goes only once K's envelopes are
     * confirmed out ([sh.belfry.core.engine.Enc3.unconfirmed]); the session makes lost ones again first.
     */
    val encKey: String? = null,
    /**
     * The event as it was signed for its first try (a channel message, a reply, a file's message; UI-66): every later
     * try, Try again included, publishes exactly this event again (same id, same signature), never a new signature.
     * Null until a plain item is signed; never set for [signed] items (already signed) or a private group's 8572s.
     */
    val signedOnce: Event? = null,
    /** A wrapped copy ([Outbox.isWrapped]): when it was queued (milliseconds; 0: stored by a build before 0.29.9). Its own date is random. */
    val queuedAt: Long = 0,
    /** Grows with every wrapped copy queued ([Outbox.nextSeq]): the order within one second. */
    val seq: Long = 0,
    /** Of what is replaced whole ([Rebase]): the content it was changed from, `{}` when this phone held none. */
    val base: String? = null,
    /** Fields the app only filled in where it saw none. */
    val fills: List<String> = emptyList(),
    /** Whose copies count besides mine (a channel's web settings: its stewards'). */
    val authors: List<String> = emptyList(),
    /** The person said that theirs goes over what somebody else saved meanwhile. */
    val anyway: Boolean = false,
    /** An event of mine (its coordinate) that must be on its relay first: this one waits for it, and goes with it when it is discarded (an event's card). */
    val needs: String? = null,
) {
    /** An event of the calendar: its coordinate, by ME. */
    fun coord(me: String): String? = if (kind != 31922 && kind != 31923) null else tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.let { "$kind:$me:${it[1]}" }

    /**
     * Accept / Decline on a request to join, queued (UI-71): a belfry request, an agent's, or a group's (that one shows
     * meanwhile as its 9000 / 9001). A refused one shows nothing: the request is back.
     */
    val isDecision: Boolean get() = target == Target.API &&
        (kind == Outbox.DECIDE_KIND && (path == Outbox.DECIDE_APPLICATION || path == Outbox.DECIDE_AGENT) ||
            (kind == 9000 || kind == 9001) && path == Outbox.DECIDE_GROUP)

    /** A queued decision's `d` (`application:<id>`, `agent-request:<id>`), else null. */
    val decides: String? get() = if (isDecision && kind == Outbox.DECIDE_KIND) tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) else null

    /** A queued call (UI-73, [Outbox.CALL_KIND]): never shown as an event. */
    val isCall: Boolean get() = target == Target.API && kind == Outbox.CALL_KIND

    /** A queued call's `d`: what it changes (`username`, `mail-alias:<channel>`…), else null. */
    val callKey: String? get() = if (isCall) tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) else null

    /** The item as it shows in the log before it is signed: id = localId, no signature. */
    fun asEvent(me: String): Event = signed ?: Event(localId, me, createdAt, kind, tags, content, "")

    /**
     * It carries a receipt (receipts.md §2, §3): a 38576, a private group's 8576 (sealed at sending), or a copy of a
     * people conversation's 8576 (each 1059 / 8572 tagged `["receipt","1"]`). A failure is silent: no mark, in no
     * unsent count, dropped when refused or after [Outbox.RECEIPT_TRIES] tries ([Outbox.run]).
     */
    val isReceipt: Boolean
        get() = kind == 38576 || kind == 8576 || tags.any { it.size == 2 && it[0] == "receipt" && it[1] == "1" }

    fun toJson(): JsonObject = buildJsonObject {
        put("localId", JsonPrimitive(localId))
        put("target", JsonPrimitive(target.key))
        put("kind", JsonPrimitive(kind))
        put("content", JsonPrimitive(content))
        put("tags", Event.tagsJson(tags))
        put("created_at", JsonPrimitive(createdAt))
        put("attachments", buildJsonArray { attachments.forEach { add(it.toJson()) } })
        put("status", JsonPrimitive(status.key))
        if (error != null) put("error", JsonPrimitive(error))
        put("tries", JsonPrimitive(tries))
        if (signed != null) put("signed", signed.toJson())
        if (dm != null) put("dm", JsonPrimitive(dm))
        if (path != null) put("path", JsonPrimitive(path))
        if (body != null) put("body", JsonPrimitive(body))
        if (notListedAt != 0L) put("not_listed_at", JsonPrimitive(notListedAt))
        if (byDevice) put("by_device", JsonPrimitive(true))
        if (encKey != null) put("enc_key", JsonPrimitive(encKey))
        if (signedOnce != null) put("signed_once", signedOnce.toJson())
        if (queuedAt != 0L) put("queued_at", JsonPrimitive(queuedAt))
        if (seq != 0L) put("seq", JsonPrimitive(seq))
        if (base != null) put("base", JsonPrimitive(base))
        if (fills.isNotEmpty()) put("fills", buildJsonArray { fills.forEach { add(JsonPrimitive(it)) } })
        if (authors.isNotEmpty()) put("authors", buildJsonArray { authors.forEach { add(JsonPrimitive(it)) } })
        if (anyway) put("anyway", JsonPrimitive(true))
        if (needs != null) put("needs", JsonPrimitive(needs))
    }

    companion object {
        fun fromJson(o: JsonObject): OutboxItem = OutboxItem(
            localId = o.s("localId") ?: "",
            target = Target.of(o.s("target") ?: "groups"),
            kind = o["kind"].int() ?: 0,
            content = o.s("content") ?: "",
            tags = (o["tags"] as? JsonArray)?.map { t -> (t as JsonArray).map { (it as JsonPrimitive).content } } ?: emptyList(),
            createdAt = o["created_at"].long() ?: 0,
            attachments = o["attachments"].arr()?.mapNotNull { it.obj()?.let(Attachment::fromJson) } ?: emptyList(),
            status = if (o.s("status") == "failed") OutboxStatus.FAILED else OutboxStatus.QUEUED,
            error = o.s("error"),
            tries = o["tries"].int() ?: 0,
            signed = o["signed"]?.let { Event.fromJson(it) },
            dm = o.s("dm"),
            path = o.s("path"),
            body = o.s("body"),
            notListedAt = o["not_listed_at"].long() ?: 0,
            byDevice = (o["by_device"] as? JsonPrimitive)?.content == "true",
            encKey = o.s("enc_key"),
            signedOnce = o["signed_once"]?.let { Event.fromJson(it) },
            queuedAt = o["queued_at"].long() ?: 0,
            seq = o["seq"].long() ?: 0,
            base = o.s("base"),
            fills = o["fills"].arr()?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
            authors = o["authors"].arr()?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
            anyway = (o["anyway"] as? JsonPrimitive)?.content == "true",
            needs = o.s("needs"),
        )
    }
}
