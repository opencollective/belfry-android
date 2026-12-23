package sh.belfry.core.model

import sh.belfry.core.net.AgentRequest
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.MembershipSettings
import sh.belfry.core.net.Voucher
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// Requests to join as rows (UI-78, ONB-84; Home canvas "Accept / Decline are instant", boards home/members-request-post,
// -request-open, -request-swipe, -request-undo, home/members-accepted, -accepted-offline, -failed, home/members-vouch-who,
// groups/request-post, groups/requests-accepted, -failed): a port of the web's src/ui/Requests.tsx `Req` (open-belfry/chat
// effd96a, bca4d9e). One row for every kind of request (the belfry, an agent, a group, an event): who, what they ask,
// what they wrote, the 👍 chip; no buttons in a list. The row opens the request (Accept / Decline live there); a swipe is
// the shortcut; a decision is held 8 s for Undo before it goes to the outbox.

/** What a request asks for: the belfry, an agent, a group (pod or channel), an event's chat. */
enum class ReqKind { PERSON, AGENT, GROUP, EVENT }

/** The 👍 chip of a request (ONB-84): a vouch is a 👍. */
data class VouchInfo(val count: Int, val mine: Boolean, val needs: Int?, val who: List<Voucher>, val can: Boolean)

/** One request, whatever it asks for (the same row and the same opened screen for all). */
data class Req(
    /** The decision's key: `p:<id>`, `a:<id>`, `g:<group>:<pubkey>`; also its route. */
    val key: String,
    val kind: ReqKind,
    val name: String,
    val pubkey: String?,
    /** "Asks to join Riverside Commons", "Asks to be your agent", "Asks to follow #Tool library". */
    val asks: String,
    /** The opened screen's subtitle: "to join Riverside Commons". */
    val to: String,
    /** Unix seconds; 0 = unknown. */
    val at: Long,
    val say: String,
    /** A group's question, above the answer. */
    val prompt: String? = null,
    /** Under the name on the opened request: "@lina · lina@example.org" (stewards), the guest line. */
    val extra: List<String> = emptyList(),
    val vouch: VouchInfo? = null,
    val canDecide: Boolean,
    /** ONB-85: the request is a message in `joining` (its other reactions, replies, outcome); null without one here. */
    val thread: ReqThread? = null,
    /** The belfry gave only a day ("2026-11-19"): show the day, never "00:00". */
    val dayOnly: Boolean = false,
    /** An agent asking to be MY agent: "Let in" / "Let it in as my agent". */
    val forMe: Boolean = false,
    /** A group's request: the group and the applicant (for the decision). */
    val groupId: String? = null,
    /** A belfry request's id, an agent request's id. */
    val id: Int = 0,
) {
    val isAgent: Boolean get() = kind == ReqKind.AGENT
}

object Requests {
    const val UNDO_MS = 8000L
    const val ACCEPTED_KEEP_S = 86400L

    fun personKey(id: Int) = "p:$id"
    fun agentKey(id: Int) = "a:$id"
    fun groupKey(groupId: String, pubkey: String) = "g:$groupId:$pubkey"
    /** A group key's group and applicant, else null. */
    fun groupOf(key: String): Pair<String, String>? {
        if (!key.startsWith("g:")) return null
        val rest = key.removePrefix("g:")
        val at = rest.lastIndexOf(':')
        if (at <= 0) return null
        return rest.substring(0, at) to rest.substring(at + 1)
    }

    /** The outbox `d` of a belfry / agent decision (Outbox.DECIDE_KIND items), from its key. */
    fun decidesOf(key: String): String? = when {
        key.startsWith("p:") -> "application:" + key.removePrefix("p:")
        key.startsWith("a:") -> "agent-request:" + key.removePrefix("a:")
        else -> null
    }

    /** A belfry list's time ("2026-11-19", "2026-11-19 10:00:00", ISO) as unix seconds; 0 when unreadable. */
    /** A bare day ("2026-11-19"), no time of day. */
    fun dayOnly(s: String): Boolean = Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(s.trim())

    fun seconds(s: String): Long {
        val t = s.trim()
        if (t.isEmpty()) return 0
        return try { OffsetDateTime.parse(t).toEpochSecond() } catch (e: Exception) {
            try { Instant.parse(t).epochSecond } catch (e2: Exception) {
                try { LocalDateTime.parse(t.replace(' ', 'T')).toEpochSecond(ZoneOffset.UTC) } catch (e3: Exception) {
                    try { LocalDate.parse(t.take(10)).atStartOfDay().toEpochSecond(ZoneOffset.UTC) } catch (e4: Exception) { 0 }
                }
            }
        }
    }
}

/** Every word of the requests (the boards' and the web's). */
object RequestText {
    fun waiting(n: Int) = "Waiting for you · $n"
    // ONB-89 (Xavier 2026-12-09): one line on Members opening the list (boards home/members-pending-line, -request-post)
    fun pending(n: Int) = "$n pending ${if (n == 1) "request" else "requests"}"
    fun pendingLabel(n: Int) = pending(n) + ". Open them"
    const val PENDING_TITLE = "Pending requests"
    const val PENDING_INFO = "Stewards see every request to join the belfry. Everyone sees requests for groups they are in, and vouches when the group asks for vouches."
    const val PENDING_DISMISS = "Dismiss, for good"
    const val NOTHING_WAITS = "Nothing waits for you."
    const val THUMB = "👍"
    // stage 2 (the web's Requests.tsx at chat 14e6efc)
    fun replies(n: Int) = "$n ${if (n == 1) "reply" else "replies"}"
    fun repliesLabel(n: Int) = "${replies(n)}. Open the request"
    fun replyTo(name: String) = "Reply to " + (name.trim().split(Regex("\\s+")).firstOrNull()?.ifEmpty { null } ?: name)
    fun outcome(o: String) = if (o == "accepted") "Accepted" else "Declined"
    const val SEND = "Send"
    /** Board groups/request-empty: the chip while nobody replied. */
    const val REPLY_CHIP = "💬 Reply"
    const val REPLY_LABEL = "Reply. Open the request"
    const val REPLY_FAILED = "Not sent. Try again."
    const val ADD_REACTION = "Add a reaction"
    const val ACCEPT = "Accept"
    const val DECLINE = "Decline"
    /** An agent's swipe right (n-home-instant: "For an agent, swipe right reads "Let in""). */
    const val LET_IN = "Let in"
    const val LET_IN_MY_AGENT = "Let it in as my agent"
    const val TITLE = "Request"
    const val GONE = "This request is answered or gone."
    const val NO_ANSWER = "(no answer)"
    const val ACCEPTED_BY_YOU = "Accepted by you"
    const val NOT_SENT = "Not sent yet."
    const val AT_BELFRY = "At the belfry, being checked."
    const val SAVED = "Saved on this device"
    const val REFUSED_STEP = "Refused by the belfry"
    const val DID_NOT_GO = "Your answer did not go through. Try again."
    const val TRY_AGAIN = "Try again"
    const val DISCARD = "Discard"
    const val NOBODY = "Nobody has vouched yet."
    const val WHO_LATER = "Who vouched shows once the belfry tells."
    const val TAKE_BACK = "Take back my vouch"
    const val VOUCH = "👍 Vouch"
    const val VOUCH_TOO = "👍 Vouch too"
    const val YOU = "You"

    fun openLabel(r: Req) = "${r.name}, ${r.asks}. Open the request"
    fun acceptWord(r: Req) = if (r.isAgent) LET_IN else ACCEPT
    fun acceptButton(r: Req) = if (r.isAgent && r.forMe) LET_IN_MY_AGENT else ACCEPT
    fun acceptLabel(r: Req) = if (r.isAgent) "Let ${r.name} in" else "Accept ${r.name}"
    fun declineLabel(r: Req) = "Decline ${r.name}"

    /** The Undo bar's line: "Lina Moreau accepted", "Scout let in as your agent", "Scout declined". */
    fun undoLine(r: Req, approve: Boolean) = r.name + " " + when {
        !approve -> "declined"
        r.isAgent -> "let in as your agent"
        else -> "accepted"
    }
    fun undoButton(secondsLeft: Int) = "Undo · $secondsLeft"
    fun undoLabel(secondsLeft: Int) = "Undo, $secondsLeft seconds left"

    fun refusedTitle(approve: Boolean) = if (approve) "Could not be accepted" else "Could not be declined"
    fun refusedWhat(r: Req) = r.name + " · " + lowerFirst(r.asks)
    /** "Asks to join Riverside Commons" → "asks to join Riverside Commons" (a name keeps its capitals). */
    fun lowerFirst(s: String) = s.replaceFirstChar { it.lowercase(Locale.ROOT) }

    fun needs(n: Int) = "Needs $n to join"
    fun chip(n: Int) = if (n > 0) "👍 $n" else "👍"
    fun chipLabel(v: VouchInfo): String {
        val n = v.count
        var s = "👍 $n: " + (if (n == 1) "a vouch" else "$n vouches") + (if (v.mine) ", yours among them" else "") + ". "
        if (v.can) s += "Tap to " + (if (v.mine) "take back your vouch" else "vouch") + ". "
        return s + "Long press to see who"
    }
    fun sheetTitle(n: Int) = "👍 $n " + if (n == 1) "vouch" else "vouches"
    fun sheetSub(r: Req) = r.name + " " + lowerFirst(r.asks) + (r.vouch?.needs?.let { " · needs $it" } ?: "")
    fun sheetButton(v: VouchInfo) = when { v.mine -> TAKE_BACK; v.count > 0 -> VOUCH_TOO; else -> VOUCH }

    private val WHEN = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)
    /** "Tue 10:12" (board home/members-vouch-who); "" for a vouch from before the belfry kept the time. */
    fun vouchedAt(at: Long, zone: java.time.ZoneId): String = if (at <= 0) "" else WHEN.format(Instant.ofEpochSecond(at).atZone(zone))
}

/** A request to join the belfry as a row. */
fun World.personReq(p: BelfryRequest, m: MembershipSettings, community: String): Req {
    val admin = isCommunityAdmin
    val guest = if (p.isGuest) {
        var s = "Guest"
        if (p.channels.isNotEmpty()) s += " in " + p.channels.joinToString(", ") { id -> group(id)?.takeIf { it.named }?.let { "#" + it.name } ?: "a channel" }
        if (p.since.length >= 10) s += " since " + p.since.take(10)
        if (p.inviter.isNotEmpty()) s += ", invited by " + p.inviter
        s
    } else null
    val first = listOfNotNull(p.username.takeIf { it.isNotEmpty() }?.let { "@$it" }, p.email?.takeIf { admin && it.isNotEmpty() }).joinToString(" · ")
    val who = p.vouchesBy.ifEmpty { if (p.vouched) listOf(Voucher(me, "", 0)) else emptyList() }
    return Req(
        Requests.personKey(p.id), ReqKind.PERSON, p.name.ifEmpty { "Someone" }, p.pubkey,
        "Asks to join $community", "to join $community", Requests.seconds(p.created), p.motivation,
        extra = listOfNotNull(first.takeIf { it.isNotEmpty() }, guest),
        vouch = VouchInfo(maxOf(p.vouches, who.size), p.vouched, if (m.accept == "vouches") m.vouches else null, who, can = !isGuest(me) && !isAgent(me)),
        canDecide = admin, id = p.id, dayOnly = Requests.dayOnly(p.created),
    ).let { r -> if (p.event.isEmpty()) r else withThread(r, p) }
}

/**
 * Stage 2 (docs/join-requests.md; the web's threadOf, chat 14e6efc): a request with its message here. The 👍 chip counts
 * members' 👍 still there, never below the list's count adjusted for my own change (the list also keeps vouches made
 * before); who = those, plus the list's others. Without the message here: the list alone.
 */
private fun World.withThread(r: Req, p: BelfryRequest): Req {
    val t = requestThread(p.event) ?: return r
    val v = r.vouch ?: return r
    val adjusted = p.vouches + (if (t.mineThumb == p.vouched) 0 else if (t.mineThumb) 1 else -1)
    val names = p.vouchesBy.associateBy { it.pubkey }
    val who = t.vouchers.map { (pk, at) -> Voucher(pk, names[pk]?.name?.ifEmpty { null } ?: displayName(pk), at) }.toMutableList()
    for (x in p.vouchesBy) if (x.pubkey !in t.vouchers && x.pubkey != me) who.add(x)
    return r.copy(vouch = v.copy(count = maxOf(t.vouchers.size, adjusted), mine = t.mineThumb, who = who), thread = t)
}

/** The `joining` group (docs/join-requests.md §1): where requests to join the belfry are messages; never listed as a channel. */
object Joining {
    const val ID = "joining"
    const val OUTCOME_NS = "belfry/request"

    /** "+" and an empty reaction are 👍; a skin tone is left out (§3). */
    fun emojiOf(content: String): String {
        val c = content.trim()
        if (c.isEmpty() || c == "+") return RequestText.THUMB
        val sb = StringBuilder(); var i = 0
        while (i < c.length) { val cp = c.codePointAt(i); if (cp !in 0x1F3FB..0x1F3FF) sb.appendCodePoint(cp); i += Character.charCount(cp) }
        return sb.toString()
    }
}

/** One emoji on a request's message (other than 👍 in the chips): who and whether I reacted. */
data class ReqReaction(val emoji: String, val who: Set<String>, val mine: Boolean)

/**
 * A request's message and what was said and done on it (the web's requestThread): in `joining` a person's kind 9 asking to
 * join the belfry; in a group its own 9021 (ONB-89, Xavier 2026-12-09: "When opening a request anyone should be able to chat
 * about it"). [group] and [kind] are where reactions (`k`) and replies (`K` / `k`) point.
 */
data class ReqThread(
    val id: String,
    val author: String,
    /** Members whose 👍 is there now (never the asker's own, a guest's or an agent's), with when. */
    val vouchers: Map<String, Long>,
    val mineThumb: Boolean,
    /** Every emoji but 👍, most first. */
    val others: List<ReqReaction>,
    val replies: List<Message>,
    /** "accepted" | "declined" (the groups key's 1985), or null. */
    val outcome: String?,
    val group: String = Joining.ID,
    val kind: Int = 9,
)

/** The request message ID in `joining`, from this device's log; null when it isn't here (yet). */
fun World.requestThread(id: String): ReqThread? {
    val msg = message(Joining.ID, id)?.takeIf { it.ev.kind == 9 } ?: return null
    return requestThreadOf(Joining.ID, msg.ev, thumbVouches = true)
}

/**
 * A group's request as a message (ONB-89): the person's own 9021 in G. The group's members react (kind 7) and reply (1111) on
 * it. A vouch stays the 1985 `belfry/vouch` label, so a 👍 is a vouch only by that label: in a group that asks for vouches the
 * 👍 chip is the label and 👍 reactions are not counted again; elsewhere a 👍 is a reaction like any other emoji.
 */
fun World.groupRequestThread(g: Group, a: Application): ReqThread = requestThreadOf(g.id, a.ev, thumbVouches = false, thumbShown = g.vouches <= 0)

private fun World.requestThreadOf(group: String, root: sh.belfry.core.nostr.Event, thumbVouches: Boolean, thumbShown: Boolean = false): ReqThread {
    val id = root.id
    val msg = root
    val per = LinkedHashMap<String, LinkedHashMap<String, Long>>()
    val mine = HashSet<String>()
    for (x in reactionsOf(group, id)) {
        val em = Joining.emojiOf(x.emoji)
        val m = per.getOrPut(em) { LinkedHashMap() }
        for (pk in x.who) m[pk] = maxOf(m[pk] ?: 0L, x.at[pk] ?: 0L)
        if (x.mine != null) mine.add(em)
    }
    val thumbs = if (thumbVouches) per[RequestText.THUMB] ?: emptyMap<String, Long>() else emptyMap()
    val vouchers = thumbs.filterKeys { it != msg.pubkey && !isGuest(it) && !isAgent(it) && it !in readingOnly }
    val others = per.filterKeys { it != RequestText.THUMB || (!thumbVouches && thumbShown) }.map { (em, m) -> ReqReaction(em, m.keys, em in mine) }.sortedByDescending { it.who.size }
    val key = ctx.groupsRelayKey ?: ctx.groupsKey
    var outcome: String? = null; var at = 0L
    for (e in ofKind(1985)) {
        if (e.t("h") != group || e.t("L") != Joining.OUTCOME_NS || e.t("e") != id) continue
        if (!key.isNullOrEmpty() && e.pubkey != key) continue
        val l = e.tags.firstOrNull { it.size >= 2 && it[0] == "l" }?.get(1)
        if ((l == "accepted" || l == "declined") && e.createdAt >= at) { outcome = l; at = e.createdAt }
    }
    return ReqThread(id, msg.pubkey, vouchers, thumbVouches && RequestText.THUMB in mine, others, threadReplies(group, id), outcome, group, root.kind)
}

/** An agent asking to join as a row (belfry admins). */
fun agentReq(a: AgentRequest): Req = Req(
    Requests.agentKey(a.id), ReqKind.AGENT, a.name.ifEmpty { "An agent" }, a.pubkey,
    if (a.forMe) "Asks to be your agent" else "Asks to join as an agent", if (a.forMe) "to be your agent" else "to join as an agent",
    Requests.seconds(a.created), a.about, canDecide = true, forMe = a.forMe, id = a.id, dayOnly = Requests.dayOnly(a.created),
)

/** A request to join group G (a pod, a closed channel, an event's chat) as a row. */
fun World.groupReq(g: Group, a: Application): Req {
    val label = if (g.isPod || g.isEvent) g.name else "#" + g.name
    val verb = if (g.isPod || g.isEvent) "join" else "follow"
    val vouchers = if (g.vouches > 0) vouchesFor(g, a) else emptyList()
    // an event's: the ticket asked for, when it has a name
    val ticket = if (!g.isEvent) null else calendar.firstOrNull { it.groupId == g.id }?.let { e -> tickets(e).firstOrNull { it.d == a.ev.t("ticket") && !it.implicit }?.title }
    return Req(
        Requests.groupKey(g.id, a.pubkey), if (g.isEvent) ReqKind.EVENT else ReqKind.GROUP, displayName(a.pubkey), a.pubkey,
        "Asks to $verb $label", "to $verb $label", a.at, a.answer, extra = listOfNotNull(ticket?.let { "Ticket: $it" }), prompt = g.prompt?.takeIf { it.isNotBlank() },
        vouch = if (g.vouches > 0) VouchInfo(
            vouchers.size, me in vouchers, g.vouches, vouchers.map { Voucher(it, displayName(it), vouchLabels()[a.ev.id]?.get(it)?.second ?: 0) },
            can = me in g.members && a.pubkey != me && !isGuest(me) && !isAgent(me),
        ) else null,
        // a closed group's requests are its own stewards' (MOD-9…11, Xavier 2026-12-09): never a belfry steward who is not one
        // an event's: only its hosts (EV-14; the lead 2026-12-09)
        canDecide = if (g.closed) runsClosed(g) else canAdmin(g), groupId = g.id,
        // ONB-89: the request is the person's own 9021; the group's members chat about it there
        thread = groupRequestThread(g, a),
    )
}

/**
 * Everything waiting for me (Members' "Waiting for you"), newest first, without what is HIDDEN (decisions held for Undo or
 * waiting in the outbox). Belfry requests: [people] as the belfry listed them; agents: belfry admins only; groups: those I
 * may act on ([groupRequests]).
 */
fun World.waitingReqs(people: List<BelfryRequest>, agents: List<AgentRequest>, m: MembershipSettings, community: String, hidden: Set<String>): List<Req> = (
    people.map { personReq(it, m, community) } +
        (if (isCommunityAdmin) agents.map { agentReq(it) } else emptyList()) +
        groupRequests().flatMap { x -> x.list.map { groupReq(x.group, it) } }
    ).filter { it.key !in hidden }.sortedByDescending { it.at }

/** A group's requests as rows (its Followers / Members screen), without the HIDDEN ones. */
fun World.groupReqs(g: Group, hidden: Set<String>): List<Req> =
    // its own stewards and its members see them all (ONB-89); a belfry steward who is neither sees none (MOD-9…11)
    groupRequestsFor(g).map { groupReq(g, it) }.filter { it.key !in hidden }

/** Someone I accepted here lately: in the people list at once, "Accepted by you" (boards home/members-accepted, groups/requests-accepted). */
data class AcceptedHere(val key: String, val name: String, val pubkey: String?, val group: String?, val at: Long)

/** The mark on an accepted row: none while Undo runs, the clock while queued, one tick once sent (until they are in). */
enum class AcceptedMark { NONE, CLOCK, ONE }

/** A decision the belfry refused (its outbox item, FAILED): the row is back with the red mark and its line. */
data class RefusedDecision(val key: String, val approve: Boolean, val why: String, val localId: String)
