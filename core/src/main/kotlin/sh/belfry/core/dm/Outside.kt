package sh.belfry.core.dm

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.Event

/**
 * Outside messages (server docs/outside-messages.md; MSG-95…103; Messages canvas v75 boards messages/outside-*): someone
 * on any Nostr app writes to a member at name@domain; the belfry opens it once and hands it to the member's devices in
 * format 3 as a kind 14 BY THE BELFRY KEY with `outside-from` (§3). An answer goes to the belfry key with `outside-to`
 * (§4). Not end to end: the "through the belfry" lock, never the end-to-end one (MSG-98, MSG-103).
 * Port of the web's dm.ts convOf / sendOutside, outside.ts and outsidecore.ts (chat 4b62c61).
 */
object Outside {
    /** An outside conversation: `x:` + the outside person's key (the web's). */
    const val PREFIX = "x:"
    fun isOutside(conv: String): Boolean = conv.startsWith(PREFIX)
    fun key(conv: String): String = conv.removePrefix(PREFIX)
    fun conv(key: String): String = PREFIX + key

    const val NIP17 = "nip17"
    const val NIP04 = "nip04"

    /**
     * The conversation of a format-3 rumor that carries an outside tag; null when it carries none (the usual rules
     * apply). "" = drop it, show nothing: an `outside-from` is believed only on a kind 14 by the belfry key (its seal is
     * the belfry's: format 3 accepts a service copy only so, encrypted.md §17); from anyone else it is a forgery (§3).
     * BELFRY: belfry.json's key, null where the copy did not come through format 3 (then any outside tag is dropped).
     */
    fun convOf(rumor: Event, me: String, belfry: String?): String? {
        if (rumor.kind != 14 && rumor.kind != DmFiles.KIND) return null
        val from = rumor.tag("outside-from")
        if (from != null) return if (rumor.kind == 14 && belfry != null && rumor.pubkey == belfry && Hex.isKey(from)) conv(from) else ""
        val to = rumor.tag("outside-to")
        if (to != null) return if (rumor.kind == 14 && belfry != null && rumor.pubkey == me && Hex.isKey(to) && to != me) conv(to) else ""
        return null
    }

    /** How a message came from outside, or goes (§3, §4): anything but `nip04` is NIP-17. */
    fun mode(rumor: Event): String = if (rumor.tag("outside") == NIP04) NIP04 else NIP17

    /**
     * The tags of my answer to KEY (§4): to the belfry key, never their key as a `p`; `["outside","nip04"]` only when
     * their newest message came as NIP-04 (MSG-100: NIP-04 is answered, never started); `e` = the outside-id of their
     * newest message, when there is one.
     */
    fun answerTags(belfry: String, key: String, theirNewest: Dm?): List<List<String>> =
        listOf(listOf("p", belfry), listOf("outside-to", key)) +
            (if (theirNewest?.outside == NIP04) listOf(listOf("outside", NIP04)) else emptyList()) +
            (theirNewest?.outsideId?.takeIf { it.isNotEmpty() }?.let { listOf(listOf("e", it, "", "reply")) } ?: emptyList())

    // ---- message requests (MSG-99; vectors/outside-requests.json; belfry:settings "outside_people") ----

    enum class State(val wire: String, val rank: Int) { ACCEPTED("accepted", 0), DELETED("deleted", 1), BLOCKED("blocked", 2) }
    data class Entry(val s: State, val at: Long, val upto: Long? = null)
    enum class Place { CONVERSATION, REQUEST, HIDDEN }

    const val MAX_ENTRIES = 2000
    const val SETTINGS_KEY = "outside_people"

    /** A stored value read leniently: unknown or malformed entries are left out, never an error. */
    fun readPeople(v: JsonElement?): Map<String, Entry> {
        val o = v as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, Entry>()
        for ((k, e) in o) {
            if (!Hex.isKey(k)) continue
            val eo = e as? JsonObject ?: continue
            val s = (eo["s"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { w -> State.entries.firstOrNull { it.wire == w } } ?: continue
            val at = number(eo["at"]) ?: continue
            val upto = if (s == State.DELETED) number(eo["upto"]) else null
            out[k] = Entry(s, at, upto)
        }
        return out
    }

    private fun number(v: JsonElement?): Long? {
        val p = v as? JsonPrimitive ?: return null
        if (p.isString) return null
        val d = p.doubleOrNull ?: return null
        return if (d.isFinite()) d.toLong() else null
    }

    fun peopleJson(p: Map<String, Entry>): JsonObject = buildJsonObject {
        for ((k, e) in p) put(k, buildJsonObject {
            put("s", JsonPrimitive(e.s.wire)); put("at", JsonPrimitive(e.at))
            if (e.s == State.DELETED && e.upto != null) put("upto", JsonPrimitive(e.upto))
        })
    }

    private fun wins(a: Entry, b: Entry): Boolean = if (a.at != b.at) a.at > b.at else a.s.rank >= b.s.rank

    /** Two devices' maps as one: per key the greater `at` wins (equal: blocked > deleted > accepted). */
    fun merge(a: Map<String, Entry>, b: Map<String, Entry>): Map<String, Entry> {
        val out = LinkedHashMap(a)
        for ((k, e) in b) { val have = out[k]; if (have == null || !wins(have, e)) out[k] = e }
        return prune(out)
    }

    /** Over [MAX_ENTRIES]: the oldest deleted go first, then the oldest accepted; blocked are never dropped. */
    fun prune(p: Map<String, Entry>): Map<String, Entry> {
        if (p.size <= MAX_ENTRIES) return p
        val order = p.keys.filter { p[it]!!.s != State.BLOCKED }.sortedWith(compareBy({ -p[it]!!.s.rank }, { p[it]!!.at }))
        val out = LinkedHashMap(p)
        for (k in order.take(p.size - MAX_ENTRIES)) out.remove(k)
        return out
    }

    /** Where a message from outside person KEY dated AT goes. I_WROTE: I sent a message in this conversation. */
    fun placeOf(p: Map<String, Entry>, key: String, at: Long, iWrote: Boolean): Place {
        val e = p[key]
        if (e?.s == State.BLOCKED) return Place.HIDDEN
        if (e?.s == State.DELETED && at <= (e.upto ?: e.at)) return Place.HIDDEN
        if (e?.s == State.ACCEPTED || iWrote) return Place.CONVERSATION
        return Place.REQUEST
    }

    /** The member's choice now. Delete: everything dated up to UPTO (the newest message shown) goes. */
    fun decide(p: Map<String, Entry>, key: String, s: State, now: Long, upto: Long? = null): Map<String, Entry> {
        val at = maxOf(now, (p[key]?.at ?: 0) + 1)
        return prune(LinkedHashMap(p).apply { put(key, if (s == State.DELETED) Entry(s, at, upto ?: now) else Entry(s, at)) })
    }

    /**
     * What the Messages screens need to know: the belfry has it on for me, what I decided about each person, and the
     * names their profiles give (through the belfry; a person without one is [SOMEONE]).
     */
    data class View(val on: Boolean, val people: Map<String, Entry> = emptyMap(), val names: Map<String, String> = emptyMap()) {
        companion object { val OFF = View(false) }
    }

    /** CONV's messages I see: none while it is off; an outside one without what I deleted or blocked. */
    fun visible(view: View, conv: String, list: List<Dm>): List<Dm> {
        if (!isOutside(conv)) return list
        if (!view.on) return emptyList()
        val k = key(conv)
        val iWrote = list.any { it.mine }
        return list.filter { it.mine || placeOf(view.people, k, it.at, iWrote) != Place.HIDDEN }
    }

    /** An outside conversation that waits in Message requests: nobody here wrote back, not accepted (MSG-99). */
    fun isRequest(view: View, conv: String, shown: List<Dm>): Boolean =
        isOutside(conv) && shown.isNotEmpty() && shown.all { !it.mine && placeOf(view.people, key(conv), it.at, false) == Place.REQUEST }

    // ---- profiles: only through the belfry (PRIV-21/23) ----

    /** A text from the belfry's answer, trimmed, spaces folded, at most N characters; null when empty. */
    fun clean(s: String?, n: Int): String? = s?.trim()?.replace(Regex("\\s+"), " ")?.take(n)?.ifEmpty { null }

    /** Their picture only from the belfry's image proxy (`https://<api host>/api/v1/link-preview/image/…`); never another address. */
    fun picture(url: String?, apiBase: String): String? {
        val u = try { java.net.URI(url ?: return null) } catch (e: Exception) { return null }
        val api = try { java.net.URI(apiBase) } catch (e: Exception) { return null }
        if (u.scheme != "https" || u.rawUserInfo != null || u.host == null || !u.host.equals(api.host, ignoreCase = true) || u.port != api.port) return null
        return if (u.rawPath?.startsWith("/api/v1/link-preview/image/") == true && u.rawQuery == null && u.rawFragment == null) u.toString() else null
    }

    /** New message: an address the belfry should be asked about: an npub, name@domain, a bare domain. */
    fun looksOutside(v: String): Boolean {
        val t = v.trim()
        return NPUB.matches(t) || ADDRESS.matches(t) || DOMAIN.matches(t)
    }
    private val NPUB = Regex("^npub1[02-9ac-hj-np-z]{58}$")
    private val ADDRESS = Regex("^[^@\\s]+@[a-z0-9.-]+\\.[a-z]{2,}$", RegexOption.IGNORE_CASE)
    private val DOMAIN = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$", RegexOption.IGNORE_CASE)

    // ---- words (the web's, Messages v75) ----

    /** The name of an outside person: their profile's name, else their confirmed address; never a key or an npub. */
    const val SOMEONE = "Someone on Nostr"
    const val ON_NOSTR = "On Nostr"
    const val REQUESTS = "Message requests"
    const val NO_REQUESTS = "No message requests."
    const val REQUESTS_HINT = "Swipe right to accept, left to delete or block. Open a request to read it all; they don’t know you saw it until you answer."
    const val ACCEPT = "Accept"
    const val DELETE = "Delete"
    const val BLOCK = "Block"
    const val CANCEL = "Cancel"
    fun requestsFrom(community: String) = "From outside $community"
    fun requestsRow(first: String, n: Int, community: String) =
        (if (n > 1) "$first and ${n - 1} other${if (n > 2) "s" else ""}" else first) + ", outside $community"
    fun requestBar(first: String, community: String) = "$first isn’t in $community. Accept to answer; $first only knows once you write back."
    fun blockTitle(name: String) = "Block $name?"
    fun blockText(name: String) = "You won’t see messages from $name. They aren’t told."

    // the lock (MSG-98, MSG-103): the plain sheet with the approved words; the path sketch waits for Xavier
    const val LOCK_TITLE = "Through your belfry"
    const val LOCK_LABEL = "Through your belfry: how this conversation travels"
    fun lockNostrSub(name: String) = "Conversation with $name"
    fun lockMailSub(name: String, address: String?) = "E-mail with $name" + (if (address != null && address.isNotEmpty() && address != name) " ($address)" else "")
    val LOCK_NOSTR = listOf(
        "These messages travel in the standard Nostr format. Your belfry receives them, encrypts them for your devices at once and keeps no readable copy.",
        "Their app and relays are outside your belfry.",
        "Read receipts and typing are not sent outside.",
    )
    val LOCK_MAIL = listOf(
        "Like any e-mail, it is encrypted on the way, and your belfry’s server can read it as it passes.",
        "Their mail server is outside your belfry.",
    )
    const val LOCK_MAIL_TEAM = "Comments for the team never leave the belfry."

    // Me › Privacy (messages/outside-privacy)
    fun privacyTitle(community: String) = "Outside $community"
    fun privacySwitch(community: String) = "People outside $community can message me"
    fun privacyHint(address: String) = "Your address $address works in any Nostr app. First messages wait in Message requests."
    const val PRIVACY_CANT_READ = "Couldn’t read this setting. Try again later."

    // the ticks of an answer (messages/outside-mark-sheet, outside-mark-failed)
    const val SENT_TO_RELAYS = "Sent to their relays"
    const val NO_RECEIPTS = "Read receipts are not sent outside"

    /** A failed answer's code (§4) in fixed words: never the server's text. */
    fun failWords(code: String?): String = FAILED[code ?: ""] ?: "Not sent."
    private val FAILED = mapOf(
        "refused" to "The relays refused it.", "timeout" to "No relay could be reached.", "no_relays" to "They have no relay to send to.",
        "off" to "Messages to people outside are off.", "not_member" to "Your account can’t write outside.",
        "inside" to "They are in this belfry: write to them the usual way.", "rate" to "Too many messages outside this hour.",
        "nip04" to "This conversation can’t use the old format.", "too_big" to "This message is too long.", "invalid" to "The belfry couldn’t read this message.",
        // "sent" never fails; kept so every code of the contract has its words
        "sent" to "Sent to their relays.",
    )

    // sending (dm.ts)
    const val NEEDS_ENC = "Messages to people outside need encryption on this belfry."
    const val CANT_SEND = "This belfry can’t send outside yet."
    const val NO_FILES = "Files can’t be sent outside yet."
    const val NO_REACTIONS = "Reactions aren’t sent outside."

    /** The lookup's and the profile's error codes in fixed words (outside.ts). */
    fun lookupWords(code: String): String = LOOKUP[code] ?: "Not done: try again."
    private val LOOKUP = mapOf(
        "unknown" to "No one on Nostr has this address.",
        "invalid" to "This isn’t an address to write to.",
        "too_many" to "Too many searches. Try again in a minute.",
        "unreachable" to "Their server didn’t answer. Try again in a moment.",
        "off" to "People outside can’t be written to from here.",
        "network" to "No connection to the belfry. Try again.",
    )
}
