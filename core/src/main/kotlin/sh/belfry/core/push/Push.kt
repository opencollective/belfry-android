package sh.belfry.core.push

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.B64
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.Nip44
import sh.belfry.core.crypto.Random
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import java.net.URI

// Push notifications (collective-belfry docs/push.md; SPEC 19.19). The belfry encrypts each
// notification with NIP-44 v2 under a random 32-byte device key K that this phone made and
// registered, used directly as the conversation key (no ECDH). FCM carries it as data.b; the app
// decrypts it and posts the notification itself. Vectors: vectors/push.json.

/** The Android notification channels, one per kind of notification. */
enum class PushChannel(val id: String, val title: String) {
    DMS("dms", "Direct messages"),
    MENTIONS("mentions", "Mentions and replies"),
    ANNOUNCEMENTS("announcements", "Announcements"),
    PINS("pins", "Pinned"),
    /** cohost_invite (docs/push.md §4): its own channel, so it can be kept on while All messages is off (the lead 2026-12-15). */
    COHOST("cohost", "Invitations to co-host"),
    MESSAGES("messages", "All messages");

    companion object {
        /** The payload's `type` → its channel (an unknown type: All messages). */
        fun of(type: String): PushChannel = when (type) {
            "dm" -> DMS
            "mention", "reply" -> MENTIONS
            "announcement" -> ANNOUNCEMENTS
            "pin" -> PINS
            "cohost_invite" -> COHOST
            else -> MESSAGES
        }
    }
}

/** What a tap on a notification opens. */
sealed interface PushOpen {
    data class Channel(val channel: String, val message: String?) : PushOpen
    /** A thread reply: its thread (`#/c/<id>/thread/<root id>`). */
    data class Thread(val channel: String, val root: String) : PushOpen
    /** A mention in a to-do comment (CH-101, server ff57680): the to-do's screen, never the channel (`#/c/<id>/todo/<to-do id>`). */
    data class Todo(val channel: String, val task: String) : PushOpen
    /** An expense, or a comment on one (`#/c/<id>/expense/<id>`, `…/c/<comment>`). */
    data class Expense(val channel: String, val id: String) : PushOpen
    /** An event (`#/events/<link>`: cohost_invite, event_invite, docs/push.md §4): its screen, with Accept / Decline when I'm invited to co-host. */
    data class Event(val link: String) : PushOpen
    data object Dms : PushOpen
    data object Home : PushOpen
}

/** A decrypted notification (docs/push.md §4), ready to show. */
data class PushNote(
    val type: String,
    val domain: String,
    val title: String,
    val body: String,
    val channel: String?,
    val event: String?,
    val url: String?,
) {
    val androidChannel: PushChannel get() = PushChannel.of(type)
    /** Notifications of one conversation replace each other: `dm`, else the group id. */
    val collapse: String get() = if (type == "dm") "dm" else channel ?: type
}

object Push {
    private val GROUP = Regex("^[A-Za-z0-9_.-]{1,64}$")

    /** A new device key K: base64 of 32 random bytes (what `POST /push/devices` takes as `key`). */
    fun newDeviceKey(): String = B64.encode(Random.bytes(32))

    /**
     * Decrypts data.b with the device key ([keyB64]) and reads it; null when it is not for this key,
     * not a version-1 payload, or not JSON. Title and body are cut to what a notification shows.
     */
    fun open(payload: String, keyB64: String): PushNote? {
        val k = B64.decodeOrNull(keyB64)?.takeIf { it.size == 32 } ?: return null
        val text = try { Nip44.decryptWithKey(payload, k) } catch (e: Exception) { return null }
        val o = parseJsonOrNull(text) as? JsonObject ?: return null
        if (o["v"].int() != 1) return null
        val type = o.s("type") ?: return null
        return PushNote(
            type = type,
            domain = o.s("domain") ?: "",
            title = (o.s("title") ?: "").take(120),
            body = (o.s("body") ?: "").take(400),
            channel = o.s("channel")?.takeIf { GROUP.matches(it) },
            event = o.s("event")?.takeIf(Hex::isKey),
            url = o.s("url"),
        )
    }

    private val ID = "[A-Za-z0-9_.-]{1,64}"
    private val TO_MESSAGE = Regex("^/c/($ID)/m/([0-9a-f]{64})$")
    private val TO_THREAD = Regex("^/c/($ID)/thread/([0-9a-f]{64})$")
    private val TO_TODO = Regex("^/c/($ID)/todo/([0-9a-f]{64})$")
    private val TO_EXPENSE = Regex("^/c/($ID)/expense/([0-9a-f]{64})(?:/c/[0-9a-f]{64})?$")
    private val TO_CHANNEL = Regex("^/c/($ID)/?$")
    private val TO_EVENT = Regex("^/events/([a-z0-9-]{1,40})/?$")

    /**
     * Where a tap goes. The url is never opened as such: its host must be `chat.<domain>` of the
     * belfry I am signed in to (and the payload's domain that belfry); then only these fragments
     * count, read as ids: `#/c/<id>/m/<event>` (the channel at the message), `#/c/<id>/thread/<root>`
     * (a thread reply's thread), `#/c/<id>/todo/<to-do id>` (a mention in a to-do comment: the to-do), `#/c/<id>` (the channel), `#/dm` (Messages),
     * `#/events/<link>` (an event: cohost_invite, event_invite; the link an event id or a custom URL name). Anything else: home.
     */
    fun target(note: PushNote, signedInDomain: String): PushOpen {
        val d = signedInDomain.lowercase()
        if (d.isEmpty() || note.domain.lowercase() != d) return PushOpen.Home
        val uri = try { note.url?.let { URI(it) } } catch (e: Exception) { null } ?: return PushOpen.Home
        if (uri.scheme != "https" || uri.host?.lowercase() != "chat.$d") return PushOpen.Home
        val frag = uri.rawFragment ?: return PushOpen.Home
        if (frag == "/dm" || frag.startsWith("/dm/")) return PushOpen.Dms
        TO_THREAD.matchEntire(frag)?.let { return PushOpen.Thread(it.groupValues[1], it.groupValues[2]) }
        TO_TODO.matchEntire(frag)?.let { return PushOpen.Todo(it.groupValues[1], it.groupValues[2]) }
        TO_EXPENSE.matchEntire(frag)?.let { return PushOpen.Expense(it.groupValues[1], it.groupValues[2]) }
        TO_MESSAGE.matchEntire(frag)?.let { return PushOpen.Channel(it.groupValues[1], it.groupValues[2]) }
        TO_CHANNEL.matchEntire(frag)?.let { return PushOpen.Channel(it.groupValues[1], null) }
        TO_EVENT.matchEntire(frag)?.let { m -> m.groupValues[1].takeIf(sh.belfry.core.model.EventLinks::isLink)?.let { return PushOpen.Event(it) } }
        return PushOpen.Home
    }

    /**
     * The direct-message notification is read (and goes) once no conversation is unread AND no sealed
     * message waits locked on this device: a message it can't open counts in no conversation, and
     * its push must stay (Xavier's mail to himself, 2026-11-22).
     */
    fun dmsRead(unread: Int, locked: Int): Boolean = unread == 0 && locked == 0

    /** How long after sending a DM or e-mail a "dm" notification is taken for my own copy. */
    const val OWN_COPY_MS = 30_000L

    /**
     * Stay quiet? NIP-17 wraps a copy of each DM to its sender and the belfry can't tell them apart,
     * so a "dm" arriving within [OWN_COPY_MS] of this phone sending one is not shown; nor while
     * the person is looking at their messages in the foreground ([dmsOpen]).
     */
    fun quiet(note: PushNote, nowMs: Long, lastDmSentMs: Long, dmsOpen: Boolean): Boolean =
        note.type == "dm" && (dmsOpen || (lastDmSentMs > 0 && nowMs - lastDmSentMs in 0 until OWN_COPY_MS))

    /**
     * CH-96: a push for an e-mail of an unverified sender's thread (an older belfry still sends them) is dropped. The payload
     * says nothing of the check, so only what the open session already knows decides: [world] has the event (its id through
     * [idFor], a private group's outer id → its rumor) in a thread with no verified e-mail. Not known yet = shown.
     */
    fun fromUnverified(note: PushNote, world: sh.belfry.core.model.World, idFor: (String) -> String = { it }): Boolean {
        if (note.type == "dm") return false
        val g = note.channel ?: return false
        val ev = note.event ?: return false
        return world.mailThread(g, idFor(ev))?.unverified == true
    }
}

/** Per-channel push levels (docs/push.md §3). A channel not listed is `default`. */
enum class PushLevel(val key: String, val label: String, val sub: String) {
    ALL("all", "All messages", "Every message and thread reply"),
    DEFAULT("default", "Default", "Mentions, replies, announcements and pinned messages"),
    MENTIONS("mentions", "Mentions only", "Mentions of you and replies to you"),
    OFF("off", "Off", "Nothing from this channel");

    companion object {
        fun of(key: String?): PushLevel = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** `POST /notifications` settings: the four switches and the channels' levels. */
data class NotificationSettings(
    val dms: Boolean = true,
    val mentions: Boolean = true,
    val announcements: Boolean = true,
    val pins: Boolean = true,
    val channels: Map<String, PushLevel> = emptyMap(),
) {
    fun level(channel: String): PushLevel = channels[channel] ?: PushLevel.DEFAULT

    /** Merges a `set` the way the belfry does (the demo keeps settings on the phone). */
    fun merged(set: JsonObject): NotificationSettings {
        val ch = channels.mapValues { it.value.key }.toMutableMap()
        set["channels"].obj()?.forEach { (k, v) -> (v as? JsonPrimitive)?.content?.let { ch[k] = it } }
        return parse(JsonObject(toJson() + set.filterKeys { it != "channels" }), ch)
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("dms", JsonPrimitive(dms)); put("mentions", JsonPrimitive(mentions))
        put("announcements", JsonPrimitive(announcements)); put("pins", JsonPrimitive(pins))
        put("channels", buildJsonObject { channels.forEach { (k, v) -> put(k, JsonPrimitive(v.key)) } })
    }

    companion object {
        /** The belfry's answer; missing fields take the defaults. */
        fun parse(o: JsonObject?, channelsOverride: Map<String, String>? = null): NotificationSettings {
            val d = NotificationSettings()
            if (o == null) return d
            val ch = channelsOverride ?: o["channels"].obj()?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap() ?: emptyMap()
            return NotificationSettings(
                dms = o["dms"].bool() ?: d.dms,
                mentions = o["mentions"].bool() ?: d.mentions,
                announcements = o["announcements"].bool() ?: d.announcements,
                pins = o["pins"].bool() ?: d.pins,
                channels = ch.filterKeys { GROUP_ID.matches(it) }.mapValues { PushLevel.of(it.value) }.filterValues { it != PushLevel.DEFAULT },
            )
        }

        private val GROUP_ID = Regex("^[A-Za-z0-9_.-]{1,64}$")

        /** A `set` that changes one switch. */
        fun setSwitch(name: String, on: Boolean): JsonObject = buildJsonObject { put(name, JsonPrimitive(on)) }

        /** A `set` that changes one channel's level. */
        fun setLevel(channel: String, level: PushLevel): JsonObject =
            buildJsonObject { put("channels", buildJsonObject { put(channel, JsonPrimitive(level.key)) }) }
    }
}
