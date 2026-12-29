package sh.belfry.core.outbox

import sh.belfry.core.nostr.Event
import java.util.regex.Pattern

// The outbox rules (SPEC 5): classified errors, created_at that only grows, and one flush pass.
// The pass is pure so it is tested against vectors/outbox.json; the engine runs it with real
// relays and writes the result to the store.

enum class ErrorClass(val key: String) {
    /** The relay has it already (`duplicate:`), or a newer one of what is replaced whole (rnostr: `replaced: have newer event`): counts as sent. */
    DUPLICATE("duplicate"),
    /** Refused for good: kept as failed with its reason, does not block later items. */
    FAILED("failed"),
    /** Anything else (timeouts, auth-required, rate-limited, no connection, an upload that may pass later): try again later. */
    RETRY("retry"),
}

object Outbox {
    /** A receipt that has not gone after this many tries is dropped, silently (receipts.md §3: a failure is silent). */
    const val RECEIPT_TRIES = 20 // as iPhone (OutboxItem.receiptTries, belfry-ios 50e23ea)

    private val PERMANENT_PREFIX = Pattern.compile("^(blocked|invalid|restricted|pow|duplicate|error):")
    private val PERMANENT_WORDS = Pattern.compile("not allowed|denied|unauthori[sz]ed", Pattern.CASE_INSENSITIVE)
    // "upload failed (<status>…)": a file the storage refuses (too big, a type it does not take,
    // not allowed) is refused again, so it fails that one message instead of holding back every
    // later one to the relay. 401, 408 and 429 can pass on a later try (web sync.ts, 1834584).
    private val REFUSED_UPLOAD = Pattern.compile("^upload failed \\((4\\d\\d)")
    private val UPLOAD_MAY_PASS = setOf("401", "408", "429")

    // The community relay (rnostr main, 2026-11-23; web 92e5012): an authenticated key that is not on
    // its whitelist gets "restricted: pubkey not in whitelist". A member just let in is listed within
    // seconds, so a send to THAT relay refused with THAT reason is tried again, with the back-off,
    // for 10 minutes from its first such refusal; then it counts as refused. Every other
    // "restricted:" is refused for good, as before (SPEC 19.79).
    private val NOT_LISTED = Pattern.compile("^restricted\\b.*whitelist", Pattern.CASE_INSENSITIVE)
    const val NOT_LISTED_RETRY_S = 600L

    /** The community relay's "restricted: pubkey not in whitelist". */
    fun notListed(message: String): Boolean = NOT_LISTED.matcher(message).find()

    /** ITEM, for the community relay, was told "not in whitelist" less than 10 minutes after the first time (NOW in seconds). */
    fun notListedYet(message: String, item: OutboxItem, now: Long): Boolean =
        item.target == Target.MAIN && notListed(message) && (item.notListedAt == 0L || now - item.notListedAt < NOT_LISTED_RETRY_S)

    /** ITEM and NOW (seconds): given, the community relay's whitelist refusal is a retry for its 10 minutes. */
    fun classify(message: String, item: OutboxItem? = null, now: Long = 0): ErrorClass = when {
        message.startsWith("duplicate:") || message.startsWith("replaced:") -> ErrorClass.DUPLICATE
        item != null && notListedYet(message, item, now) -> ErrorClass.RETRY
        PERMANENT_PREFIX.matcher(message).find() || PERMANENT_WORDS.matcher(message).find() || refusedUpload(message) -> ErrorClass.FAILED
        else -> ErrorClass.RETRY
    }

    private fun refusedUpload(message: String): Boolean {
        val m = REFUSED_UPLOAD.matcher(message)
        return m.find() && m.group(1) !in UPLOAD_MAY_PASS
    }

    private val HTTP_MAY_PASS = setOf(401, 408, 429)

    /**
     * UI-71 / SRV-67 (docs/membership.md, docs/agents.md): Accept / Decline on a request to join goes through the outbox
     * as these calls. The answers that mean it is decided already (the same decision sent again, the opposite one while
     * the first works, someone else's, or the request is gone) count as sent.
     */
    const val DECIDE_APPLICATION = "/applications"
    const val DECIDE_AGENT = "/agent-requests"
    const val DECIDE_GROUP = "/group-requests/decide"
    private val DECIDE_DONE = mapOf(
        DECIDE_APPLICATION to setOf("decided", "not_found"),
        DECIDE_AGENT to setOf("decided", "not_found", "in_already"),
        DECIDE_GROUP to setOf("no_request"),
    )

    /**
     * How a queued decision on a belfry or agent request shows meanwhile: nothing in the log (NIP-98's kind, never read
     * as an event); its `d` (`application:<id>`, `agent-request:<id>`) gives it a lane of its own.
     */
    const val DECIDE_KIND = 27235

    /**
     * UI-73: a call to the belfry queued for its own sake (a username, a channel's address, a role…): NIP-98's kind, never
     * read as an event and never in [sh.belfry.core.model.World.all]. Its `d` names what it changes (`username`,
     * `mail-alias:<channel>`, `group-role:<group>:<key>`): its own lane, and a newer one replaces a queued one
     * ([OutboxItem.callKey]). With an `h` it is one of that channel's settings ([sh.belfry.core.model.World.failedSettings]).
     */
    const val CALL_KIND = 27235

    /**
     * docs/retries.md (SRV-69, server 0f668f9): the writes that take a `client_id`, so a repeat gets the first answer
     * instead of acting twice. Only these: on a path that also reads it would freeze the reading, and the calls that set a
     * state (`/membership`, `/mail-alias`, `/notifications`, `/me/follows`, `/remote-apps/<id>/disconnect`) say so again anyway.
     */
    fun takesClientId(path: String?): Boolean {
        val p = path ?: return false
        return p in CLIENT_ID_PATHS || CLIENT_ID_PATTERNS.any { it.matches(p) }
    }

    private val CLIENT_ID_PATHS = setOf(
        "/roles", "/member-roles", "/places", "/meeting-guests", "/meeting-guests/transfer", "/channel-invites", "/channel-guests",
        "/invites", "/guest/save", "/applications", "/agent-requests", "/agents", "/admins", "/username", "/welcome",
        "/message-delete", "/group-roles", "/group-meta", "/group-requests/decide", "/group-delete", "/remote-apps", "/push/devices",
        "/website/publish",
    )
    private val CLIENT_ID_PATTERNS = listOf(
        Regex("^/roles/[^/]+(/delete)?$"), Regex("^/events/[^/]+/(join|apply|decide|checkin)$"), Regex("^/cards/[^/]+/(claim|retire)$"),
    )

    /** An item's `client_id`: its local id when that is one (8–64 of A-Z a-z 0-9 -), else a hash of it. The same on every try. */
    fun clientId(localId: String): String =
        if (Regex("^[A-Za-z0-9-]{8,64}$").matches(localId)) localId
        else "c-" + sh.belfry.core.crypto.sha256Hex(localId).take(40)

    /** How long a change to a state may wait in the outbox before it is dropped rather than sent ([tooOld]). */
    const val SET_MAX_AGE_S = 24 * 3600L

    /**
     * A call that sets something to a state (a username, a channel's address or settings, a role) queued over a day ago:
     * sending it now could undo a newer change made elsewhere, so it is dropped (the lead, 2026-12-05). Decisions on
     * requests, messages and everything else keep waiting.
     */
    fun tooOld(item: OutboxItem, now: Long): Boolean {
        // an expense's edit is a state others may have changed since (docs/expenses.md §2); a new record goes whatever its age
        if (item.kind == 1010 && item.signed == null && item.tags.any { it.size >= 2 && it[0] == "k" && it[1] == "2110" }) return now - item.createdAt > SET_MAX_AGE_S
        if (item.target != Target.API || now - item.createdAt <= SET_MAX_AGE_S) return false
        if (item.path == "/group-meta") return true
        val key = item.callKey ?: return false
        return key == "username" || key.startsWith("mail-alias:") || key.startsWith("mail-on:") || key.startsWith("group-role:")
    }

    /** The group ITEM is about (`h`), or null. */
    fun groupOf(item: OutboxItem): String? = item.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)

    /**
     * Up to 0.29.6 the first member in a belfry without a channel opened #general, also when the relay only didn't show them the
     * channels yet. True for those two events ([sh.belfry.core.model.Actions.createGeneral]); a steward's own change to #general says more (open / closed).
     */
    fun opensGeneral(item: OutboxItem): Boolean {
        if (item.target != Target.GROUPS || groupOf(item) != "general") return false
        if (item.kind == 9007) return true
        fun tag(k: String) = item.tags.firstOrNull { it.size > 1 && it[0] == k }?.get(1)
        return item.kind == 9002 && item.tags.all { it.firstOrNull() in setOf("h", "name", "about", "client") } &&
            tag("name") == "general" && tag("about").orEmpty().let { it.startsWith("Everything about ") && it.endsWith(". Say hi 👋") }
    }

    /**
     * ITEM sets up a group: its settings (closed, private), people and roles. With a group whose own making (9007) still
     * waits, or waited with it, ALL of them go, in order, at any age: nobody else can have changed a group that isn't there
     * yet, and one made private would else arrive open.
     */
    fun setsUpGroup(item: OutboxItem): Boolean = groupOf(item) != null && (item.kind in 9000..9002 || item.path == "/group-meta" || item.path == "/group-roles")

    /** What of BOX is dropped now as [tooOld]; not what sets up a group in MADE (those made from this outbox) or made in BOX. */
    fun tooOldIn(box: List<OutboxItem>, made: Set<String>, now: Long): List<OutboxItem> {
        val here = made + box.filter { it.kind == 9007 }.mapNotNull(::groupOf)
        return box.filter { tooOld(it, now) && !(setsUpGroup(it) && groupOf(it) in here) }
    }

    /** What happens to a write that waited while this phone was signed out ([afterSignIn]). */
    enum class Waited { GOES, ASKS, DROPPED }

    /** Said by a person: older than a day they never go by themselves. (14, 15, 1301: inside a private message.) */
    val SAID = setOf(1, 9, 11, 12, 14, 15, 1111, 1301)
    /** Made rather than set, or about my own message: they go whatever their age. */
    private val MADE = setOf(5, 7, 1010, 1068, 2100, 2103, 2110, 9007)

    /**
     * The same account signs in again after the belfry had signed this phone out (docs/encrypted.md §16.6; the lead,
     * 2026-12-26, the same on the three apps): a write of KIND made at AT. Under a day it goes. Older: a message ([SAID])
     * asks, "Not sent" with Try again; what is made or takes back goes; everything else sets something to a state and is
     * dropped, for sent now it would beat what others did meanwhile.
     */
    fun afterSignIn(kind: Int, at: Long, now: Long): Waited = when {
        now - at <= SET_MAX_AGE_S || kind in MADE -> Waited.GOES
        kind in SAID -> Waited.ASKS
        else -> Waited.DROPPED
    }

    /** The code of a final refusal (`invalid: http 409 taken` → `taken`), else null. */
    fun refusalCode(error: String?): String? {
        val m = Regex("^invalid: http \\d{3} ([a-z_]+)").find(error ?: "") ?: return null
        return m.groupValues[1]
    }

    /**
     * How a queued API call went (SPEC 19.37): 2xx sent; a 4xx other than 401 / 408 / 429 is
     * refused for good (`invalid: http <status> <code>`, fails that item); anything else is
     * tried again later.
     */
    fun httpOutcome(status: Int, code: String?, path: String? = null): SendOutcome = when {
        status in 200..299 -> SendOutcome.Ok(null)
        // docs/retries.md: the first try with this client_id still runs: ask again later
        status == 409 && code == "in_progress" -> SendOutcome.Error("http 409 in_progress")
        // a decision someone (or this one, sent before) made already, or a request that is gone: done
        status in 400..499 && code != null && code in (DECIDE_DONE[path] ?: emptySet()) -> SendOutcome.Ok(null)
        status in 400..499 && status !in HTTP_MAY_PASS -> SendOutcome.Error("invalid: http $status" + (code?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""))
        else -> SendOutcome.Error("http $status")
    }

    /** created_at strictly increasing per client: `max(last + 1, now)`. */
    fun nextCreatedAt(last: Long, now: Long = System.currentTimeMillis() / 1000): Long = maxOf(last + 1, now)

    /** The line under a message that is not out yet; null once nothing needs saying. */
    fun stateText(item: OutboxItem, connected: Boolean = false): String = when {
        item.status == OutboxStatus.FAILED -> "Not sent"
        // the relay is connected: a send that is tried again says so (web 2026-11-11)
        item.tries > 0 && connected -> "Sending again…"
        item.tries > 0 -> "Waiting for the connection…"
        else -> "Sending…"
    }

    /**
     * Which items keep their order among themselves (SPEC 19.50): a direct message's wraps by whom
     * they go to, a group's events and API calls by the group (`h`), anything else by its kind
     * (and `d`). A retrying item holds back only its own lane, so a message never waits behind a
     * read marker or a settings call.
     */
    fun lane(item: OutboxItem): String {
        if (item.dm != null) return "dm:" + (item.signed?.tag("p") ?: item.dm)
        val h = item.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)
        if (h != null) return "h:$h"
        val d = item.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)
        return "k:${item.kind}" + (d?.let { ":$it" } ?: "")
    }

    // The copies of a direct message (vectors/outbox.json "copies"; one rule for the three apps, the lead, 2026-12-28).

    /** A NIP-17 copy: its date is a random one of the last two days, so it says nothing about its turn. */
    fun isWrapped(kind: Int): Boolean = kind == 1059 || kind == 21059

    /** Where ITEM stands in line (seconds): a wrapped copy by when it was queued (one of an older build, without that: by its date, before the new ones), the rest by date. */
    fun goesAt(item: OutboxItem): Long = if (isWrapped(item.kind) && item.queuedAt > 0) item.queuedAt / 1000 else item.createdAt

    /** The line: [goesAt], in the same second a format-3 key before its messages, then as queued. */
    val byLine: Comparator<OutboxItem> = compareBy<OutboxItem> { goesAt(it) }.thenBy { kindOrder(it.kind) }.thenBy { it.seq }

    private fun kindOrder(kind: Int): Int = when (kind) {
        sh.belfry.core.enc.Enc.KEY -> 0
        sh.belfry.core.enc.Enc.MSG -> 1
        sh.belfry.core.enc.Enc.PACK -> 2
        sh.belfry.core.enc.Enc.ANSWER -> 3
        else -> 1
    }

    /** What is queued for one message, my own (ME) wrapped copies moved to the end; everything else stays in its order. */
    fun ownLast(events: List<Event>, me: String): List<Event> {
        val (mine, others) = events.partition { isWrapped(it.kind) && it.tag("p") == me }
        return others + mine
    }

    private val lastSeq = java.util.concurrent.atomic.AtomicLong()
    /** Always more than the last, also after a restart (it starts from the clock). */
    fun nextSeq(): Long = lastSeq.updateAndGet { maxOf(it + 1, System.currentTimeMillis()) }

    /** After this many transient failures an item holds back only its own lane, never its whole relay. */
    const val STALLS_RELAY_UNTIL = 3

    /** The signer did not answer: nothing else that needs a signature goes in this pass. */
    fun signerDown(message: String): Boolean = message.startsWith("timeout: the signer")

    /** The relay (or the API) did not answer or is not reachable: its other items would wait the same. */
    fun connectionDown(message: String): Boolean = message.startsWith("timeout:") || message == "connection closed"

    /**
     * One flush pass over [items]. [send] signs (unless pre-signed), uploads and publishes one
     * item and says how it went. Items are walked in line ([byLine]); failed ones are skipped. After a
     * retryable error (SPEC 5, 19.50):
     * - the item's lane ([lane]) waits for the rest of the pass (order kept within it);
     * - a signer that did not answer holds back every item that still needs signing;
     * - (NOW, in seconds, dates the community relay's "not in whitelist": [notListedYet]);
     * - a relay that did not answer holds back its other items, unless the item failed
     *   [STALLS_RELAY_UNTIL] times already (then it stops holding back the others), and never a
     *   direct message for another item's sake.
     */
    suspend fun run(
        items: List<OutboxItem>,
        now: Long = System.currentTimeMillis() / 1000,
        /**
         * The item as stored at its turn (null: gone). An item dropped or replaced after the pass began (behind a slow
         * send) is skipped, not attempted; one changed meanwhile is sent as its current copy (vectors/outbox.json, the
         * shared rule of 2026-12-08). Null: the list given is taken as it is (tests).
         */
        current: (suspend (String) -> OutboxItem?)? = null,
        send: suspend (OutboxItem) -> SendOutcome,
    ): PassResult {
        val box = items.toMutableList()
        val attempted = ArrayList<String>()
        val sent = ArrayList<Sent>()
        val failed = ArrayList<OutboxItem>()
        val dropped = ArrayList<OutboxItem>()
        val stalled = HashSet<Target>()
        val lanes = HashSet<String>()
        val relayDown = HashSet<Target>() // by a direct message: holds back everything on that relay
        val relayDownForOthers = HashSet<Target>() // by anything else: direct messages still go
        var signerOut = false
        fun replace(next: OutboxItem) {
            val i = box.indexOfFirst { it.localId == next.localId }
            if (i >= 0) box[i] = next
        }
        for (given in items.sortedWith(byLine)) {
            val item = if (current == null) given else current(given.localId) ?: run {
                box.removeAll { it.localId == given.localId } // gone: nothing to try, nothing to write back
                null
            } ?: continue
            if (item != given) replace(item)
            if (item.status == OutboxStatus.FAILED) continue
            val lane = item.target.key + "/" + lane(item)
            val isDm = item.dm != null
            val held = lane in lanes || item.target in relayDown || (!isDm && item.target in relayDownForOthers) ||
                (signerOut && item.signed == null && !item.byDevice) // a device-signed item needs no signer
            if (held) { stalled.add(item.target); continue }
            attempted.add(item.localId)
            val outcome = send(item)
            // taken out while it was being sent (Discard, a newer call for the same key): out is out; a failed try keeps
            // nothing (never written back, never "Not sent"), though what it says about the relay or signer still holds
            val takenOut = outcome is SendOutcome.Error && current != null && current(item.localId) == null
            if (takenOut) box.removeAll { it.localId == item.localId }
            when (outcome) {
                is SendOutcome.Ok -> {
                    box.removeAll { it.localId == item.localId }
                    sent.add(Sent(item, outcome.event ?: item.signed))
                }
                is SendOutcome.Error -> when (classify(outcome.message, item, now)) {
                    ErrorClass.DUPLICATE -> {
                        box.removeAll { it.localId == item.localId }
                        sent.add(Sent(item, item.signed))
                    }
                    ErrorClass.FAILED -> {
                        val next = item.copy(tries = item.tries + 1, status = OutboxStatus.FAILED, error = outcome.message)
                        if (takenOut) Unit
                        else if (item.isReceipt) { box.removeAll { it.localId == item.localId }; dropped.add(next) } // silent
                        else { replace(next); failed.add(next) }
                    }
                    ErrorClass.RETRY -> {
                        // the first "not in whitelist" from the community relay starts that item's 10 minutes
                        val listedAt = if (item.notListedAt == 0L && item.target == Target.MAIN && notListed(outcome.message)) now else item.notListedAt
                        val next = item.copy(tries = item.tries + 1, status = OutboxStatus.QUEUED, error = outcome.message, notListedAt = listedAt)
                        if (takenOut) Unit
                        else if (item.isReceipt && next.tries >= RECEIPT_TRIES) { box.removeAll { it.localId == item.localId }; dropped.add(next) } // silent
                        else replace(next)
                        stalled.add(item.target)
                        lanes.add(lane)
                        when {
                            signerDown(outcome.message) -> signerOut = true
                            connectionDown(outcome.message) && item.tries < STALLS_RELAY_UNTIL ->
                                if (isDm) relayDown.add(item.target) else relayDownForOthers.add(item.target)
                        }
                    }
                }
            }
        }
        return PassResult(attempted, sent, failed, box, stalled, dropped)
    }
}

/** How publishing one item went. */
sealed interface SendOutcome {
    /** The relay said OK; [event] is the signed event (null in tests). */
    data class Ok(val event: Event? = null) : SendOutcome
    /** The relay's refusal text, or the error's message (timeout, no connection…). */
    data class Error(val message: String) : SendOutcome
}

data class Sent(val item: OutboxItem, val event: Event?)

data class PassResult(
    /** localIds tried in this pass, in order. */
    val attempted: List<String>,
    /** Items that are out (or were duplicates), with the signed event when there is one. */
    val sent: List<Sent>,
    /** Items refused for good in this pass (status failed, reason in `error`). */
    val failed: List<OutboxItem>,
    /** What is left in the outbox, in the order given. */
    val items: List<OutboxItem>,
    /** Relays with an item left to try again (it failed for now, or waited behind one that did): when not empty, run again soon, not at once. */
    val stalled: Set<Target>,
    /** Receipts given up in this pass (refused, or out of tries): to delete, silently (never [failed]). */
    val dropped: List<OutboxItem> = emptyList(),
)
