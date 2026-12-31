package sh.belfry.core.model

import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.crypto.Random
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Tag
import sh.belfry.core.outbox.Target
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

// Belfry events (collective-belfry work/events-design/PROTOCOL.md; the web chat's
// src/core/events.ts at belfry-chat ef9e1cc). See SPEC.md 19.18.
//
//   event         NIP-52 31922 / 31923 on the community relay, `d` = <year>-<6 of a-z0-9>, its
//                 chat = NIP-29 group ev-<d> (the hosts are its admins). Rule B: among the
//                 versions with that d signed by a host (the group's creator and admins), the
//                 newest counts; the coordinate stays the creator's.
//   ticket type   NIP-99 kind 30402, `d` = <event d>:<id>, `a` = the event, `h` = ev-<d>; no
//                 price in v1. None defined: the implicit free open ticket <d>:free.
//   holding one   kind 9000 in ev-<d> with `ticket` (a later 9001 takes it back)
//   application   kind 9021 in ev-<d>, `ticket`, content = the answer; `waitlist` when full
//   RSVP          NIP-52 31925 (`ticket` when one is held); a guest's goes on the groups relay with `h`
//   status        NIP-32 label belfry/event-status (cancelled | scheduled) by a host

enum class Visibility(val key: String, val label: String, val hint: String) {
    MEMBERS("members", "Members", "Only members see it"),
    LINK("link", "Hidden", "Not listed: anyone with the link"),
    PUBLIC("public", "Public", "Listed on the website");

    companion object { fun of(key: String?): Visibility = entries.firstOrNull { it.key == key } ?: MEMBERS }
}

enum class EventStatus(val key: String) { SCHEDULED("scheduled"), CANCELLED("cancelled") }

/** An event a message shows as a card: by its coordinate (known here) or by its URL's last part. */
data class EventRef(val coord: String? = null, val link: String? = null) {
    val key: String get() = coord ?: link ?: ""
}

data class Ticket(
    /** `<event d>:<id>` */
    val d: String,
    val id: String,
    val title: String,
    val summary: String = "",
    val quantity: Int? = null,
    /** Needs an application (the hosts approve). */
    val closed: Boolean = false,
    /** The question applicants answer. */
    val prompt: String = "",
    val members: Boolean = false,
    val position: Int = 0,
    /** The free open ticket an event has when it defines none. */
    val implicit: Boolean = false,
    val ev: Event? = null,
    /** Places left as the belfry counted them (remote events). */
    val apiLeft: Int? = null,
    /** Its price now (docs/checkin.md "Ticket prices"); free by default. */
    val cost: TicketPrice = TicketPrice.FREE,
    /** Bought on the community's own checkout page (GET /events: `can_pay` + `checkout_url`, docs/sales.md §10); checked: https on the belfry's domain. */
    val checkoutUrl: String? = null,
) {
    /** People ask for it (an application, a price) instead of taking it in one tap. */
    val asks: Boolean get() = closed || cost.priced
}

data class EventApplication(val pubkey: String, val answer: String, val ticket: String?, val waitlist: Boolean, val at: Long, val ev: Event)

data class EventPeople(
    /** pubkey → ticket d */
    val holders: Map<String, String>,
    val applications: List<EventApplication>,
    val declined: Set<String>,
) {
    fun taken(ticketD: String): Int = holders.values.count { it == ticketD }
    /** Null: no limit. */
    fun placesLeft(t: Ticket): Int? = t.apiLeft ?: t.quantity?.let { maxOf(0, it - taken(t.d)) }

    companion object { val EMPTY = EventPeople(emptyMap(), emptyList(), emptySet()) }
}

/** Where I stand with an event (PROTOCOL.md §2), first match. */
enum class MyState(
    /** On rows and cards ("Going · 12 going"); null = nothing to say. */
    val label: String?,
    /** On the event's line. */
    val line: String?,
) {
    HOST("Hosting", null),
    TICKET("Going", "You’re going"),
    MAYBE("Maybe", "Maybe"),
    CANT("Can't go", "Can’t go"),
    APPLIED("Applied", "Application sent: the hosts will answer"),
    WAITLIST("Waitlist", "On the waitlist: the hosts will tell you"),
    DECLINED("Not this time", "The hosts could not give you a place"),
    NONE(null, null),
}

/** What the event's page lists: the four tabs of All events. */
enum class EventsTab(val label: String, val empty: String) {
    UPCOMING("Upcoming", "Nothing planned yet. Make the first event."),
    MINE("Mine", "You’re not going to anything yet."),
    HOSTING("Hosting", "You’re not hosting anything yet."),
    PAST("Past", "No past events."),
}

// ---- what the belfry's API answers (GET /api/v1/events/<link>) --------------------------------

data class ApiTicket(
    val d: String, val id: String, val title: String, val summary: String, val quantity: Int?, val left: Int?,
    val closed: Boolean, val prompt: String, val members: Boolean, val position: Int, val implicit: Boolean,
    val cost: TicketPrice = TicketPrice.FREE,
    val checkoutUrl: String? = null,
) {
    fun ticket(): Ticket = Ticket(d, id, title, summary, quantity, closed, prompt, members, position, implicit, null, left, cost, checkoutUrl)
}

/**
 * A checkout address the app may open: `https`, on DOMAIN or a subdomain of it, no user info,
 * no port, at most 500 characters (docs/sales.md §10 "Where people buy tickets"). Null otherwise.
 */
fun checkoutUrlOf(raw: String?, domain: String): String? {
    val u = raw?.trim()?.takeIf { it.length in 1..500 && domain.isNotEmpty() } ?: return null
    val uri = try { java.net.URI(u) } catch (e: Exception) { return null }
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null) return null
    val host = uri.host?.lowercase() ?: return null
    if (host != domain && !host.endsWith(".$domain")) return null
    return u
}

data class ApiMe(
    val host: Boolean,
    val ticket: String?,
    val applied: Boolean,
    val waitlist: Boolean,
    val declined: Boolean,
    val rsvp: Rsvp?,
    val member: Boolean,
    /** The `viewer` fields of the check-in contract (SPEC 19.29); an older belfry sends none. */
    val ticketCode: String? = null,
    /** What my ticket's QR holds: https://chat.<domain>/events/<link>/t/<code> (never shown as text). */
    val ticketUrl: String? = null,
    val checkedIn: Long? = null,
    /** Subset of host, cohost, steward. */
    val roles: List<String> = emptyList(),
    val mayCheckIn: Boolean = false,
    /** A host invited me to co-host it and I haven't answered (`me.cohost_invite`, docs/checkin.md "Inviting a member to co-host"). */
    val cohostInvite: CohostInvite? = null,
    /** The tickets I bought for others, by their links ([GiftLink]: in memory only). */
    val gifts: List<GiftLink> = emptyList(),
)

/** A pending invitation to co-host an event: its id, who sent it (their name only), when. */
data class CohostInvite(val id: String, val byName: String, val at: Long) {
    companion object {
        fun parse(o: JsonObject?): CohostInvite? {
            val id = o?.s("id")?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: return null
            val by = o["by"].obj()?.s("name")?.trim()?.take(100).orEmpty()
            return CohostInvite(id, by, o["at"].long() ?: 0L)
        }
    }
}

/**
 * One of my pending invitations to co-host, as `GET /me/cohost-invites` lists them (docs/checkin.md, server 167051e): the
 * event (d, link, title, start) and who asked (name, slug, picture). Read field by field; an entry with a bad id, d or
 * link is dropped. The `url` is not kept: the app opens the event by its link.
 */
data class PendingCohost(
    val id: String,
    val d: String,
    val link: String,
    val title: String,
    val start: Long,
    val byName: String,
    val bySlug: String?,
    val byPicture: String?,
    val at: Long,
) {
    /** What the event's banner shows. */
    val invite: CohostInvite get() = CohostInvite(id, byName, at)

    companion object {
        private val SLUG = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

        fun parse(o: JsonObject?): PendingCohost? {
            val id = o?.s("id")?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: return null
            val d = o.s("d")?.takeIf { EventLinks.D.matches(it) } ?: return null
            val link = o.s("link")?.takeIf(EventLinks::isLink) ?: d
            val by = o["by"].obj()
            return PendingCohost(
                id = id, d = d, link = link,
                title = o.s("title")?.trim()?.take(200).orEmpty(),
                start = o["start"].long() ?: 0L,
                byName = by?.s("name")?.trim()?.take(100).orEmpty(),
                bySlug = by?.s("slug")?.takeIf { SLUG.matches(it) },
                byPicture = by?.s("picture")?.takeIf { it.startsWith("https://") && it.length <= 2000 },
                at = o["at"].long() ?: 0L,
            )
        }

        /** The answer's `invites`, soonest event first as the belfry sends them; one per event. */
        fun list(body: JsonObject?): List<PendingCohost> =
            (body?.get("invites") as? kotlinx.serialization.json.JsonArray).orEmpty()
                .mapNotNull { parse(it as? JsonObject) }.distinctBy { it.d }.take(500)
    }
}

/** Every word of the invitee's side (Events canvas events/cohost-banner, -accepted). */
object CohostText {
    fun banner(byName: String) = "${byName.ifBlank { "A host" }} invited you to co-host this event"
    const val WHAT = "Co-hosts can edit the event, check people in and invite."
    const val ACCEPT = "Accept"
    const val DECLINE = "Decline"
    const val IGNORE = "Ignore"
    const val ACCEPTED = "You're a co-host"
    val ERRORS = mapOf(
        "no_invite" to "This invitation is no longer open.",
        "event_over" to "This event is over.",
        "cancelled" to "This event was cancelled.",
        "archived" to "This event was archived.",
        "not_member" to "Only members of the belfry can co-host.",
        "relay" to "The belfry could not finish it. Try again.",
    )
    const val FAILED = "That did not work. Try again."

    // ---- Calendar's Invited (Events canvas v24, Xavier 2026-12-15: events/cohost-cal-many, -list, -list-swipe, -list-undo,
    // -list-open): "To co-host" first, then the event invitations, each soonest first ----
    const val TO_COHOST = "To co-host"
    const val INVITED = "Invited"
    /** A section's head: "To co-host · 8". */
    fun section(word: String, n: Int) = "$word · $n"
    /** What TalkBack says of a row: "Repair café, Thu 17 Dec: Lina Moreau invited you to co-host. Open the event". */
    fun rowLabel(p: PendingCohost, day: String) = "${listOf(p.title.ifBlank { "An event" }, day).filter { it.isNotBlank() }.joinToString(", ")}: ${p.byName.ifBlank { "A host" }} invited you to co-host. Open the event"
    /** An event invitation's row: "Solstice walk, Mon 21 Dec: Emma Lind invited you. Open the event". */
    fun invitedLabel(title: String, day: String, byName: String) = "${listOf(title.ifBlank { "An event" }, day).filter { it.isNotBlank() }.joinToString(", ")}: ${byName.ifBlank { "Someone" }} invited you. Open the event"
    /** The Undo bar's line after a swipe: "Co-host of Repair café" / "Declined Repair café". */
    fun undoLine(title: String, accept: Boolean) = (if (accept) "Co-host of " else "Declined ") + title.ifBlank { "the event" }
    fun acceptLabel(title: String) = "Accept: co-host ${title.ifBlank { "the event" }}"
    fun declineLabel(title: String) = "Decline: don't co-host ${title.ifBlank { "the event" }}"
    const val NONE = "No invitations waiting"

    /** What the line and the list show: the pending ones, without those ignored on this device, soonest event first. */
    fun shown(list: List<PendingCohost>, ignored: Set<String>): List<PendingCohost> = list.filter { it.id !in ignored }.sortedBy { it.start }
}

/** A ticket holder as the check-in list shows them (`POST /events/<d>/attendees`). */
data class Attendee(
    val pubkey: String,
    val name: String,
    val ticket: String,
    val ticketTitle: String,
    val rsvp: String?,
    val checkedIn: Long?,
    val role: String,
    /** Only when asked for (hosts, EV-119), for the file; "" : none known. */
    val email: String? = null,
)

data class AttendeeList(val people: List<Attendee>, val going: Int, val checkedIn: Int)

data class CheckInResult(val person: Attendee, val already: Boolean)

data class ApiEvent(
    val d: String,
    val coord: String,
    val kind: Int,
    val group: String,
    val link: String,
    val url: String,
    val title: String,
    val description: String,
    val allDay: Boolean,
    val start: String?,
    val end: String?,
    val tz: String,
    val location: String,
    val online: Boolean,
    val links: List<String>,
    /** The event's own site (`website`, https only; SPEC 19.93). */
    val website: String? = null,
    val cover: String?,
    val visibility: Visibility,
    val status: EventStatus,
    val statusReason: String,
    /** pubkey → name */
    val hosts: List<Pair<String, String>>,
    /** `hosted_by` (the creator and co-hosts, no service keys; belfry 2026-11-18): who "Hosted by" names. Empty from an older belfry. */
    val hostedBy: List<Pair<String, String>> = emptyList(),
    val tickets: List<ApiTicket>,
    val going: Int,
    val community: String,
    val me: ApiMe?,
    /** Its hosts ask every participant something (`questions`, docs/event-applications.md §11). */
    val questions: Boolean = false,
    /** Those questions, when this build can read them. */
    val form: QuestionForm? = null,
    /** The event has an active discount code (sales.md §18.8): the order shows a code field only then. */
    val codes: Boolean = false,
) {
    /** The event in the app's own shape (for guests, and cards they get). */
    fun toCalEvent(zone: ZoneId, me: String): CalEvent {
        val parts = coord.split(":")
        val k = parts.getOrNull(0)?.toIntOrNull() ?: kind
        val creator = parts.getOrNull(1) ?: ""
        val isAllDay = k == 31922
        fun parse(v: String?): Long? {
            if (v.isNullOrEmpty()) return null
            return try {
                if (isAllDay) LocalDate.parse(v.take(10)).atStartOfDay(zone).toEpochSecond()
                else try { OffsetDateTime.parse(v).toEpochSecond() } catch (e: Exception) { Instant.parse(v).epochSecond }
            } catch (e: Exception) { null }
        }
        val fake = Event("api-$d", creator, 0, k, listOf(listOf("d", d)), description)
        val mine = this.me?.rsvp
        return CalEvent(
            coord = coord, d = d, ev = fake, title = title, description = description, location = location.ifEmpty { null },
            allDay = isAllDay, start = parse(start) ?: 0, end = parse(end), groupId = group, links = links, channels = emptyList(),
            rsvps = if (mine != null) mapOf(me to mine) else emptyMap(), tz = tz.ifEmpty { null }, isNew = true, creator = creator,
            hosts = hosts.map { it.first }.toSet(), cover = cover, visibility = visibility, slug = if (link != d) link else null,
            status = status, statusReason = statusReason.ifEmpty { null }, versions = listOf(fake), goingKeys = emptyList(), remote = true, goingCount = going,
            website = website?.takeIf { it.startsWith("https://") },
        )
    }
}

/** The custom URL check (GET /events/slug). */
data class SlugCheck(val free: Boolean, val suggestion: String, val problem: String? = null)

/** What the event form says (make or edit). */
data class EventForm(
    val title: String,
    val description: String = "",
    val allDay: Boolean = false,
    /** Timed: Unix seconds. */
    val start: Long = 0,
    val end: Long? = null,
    /** All day: ISO dates. */
    val startDate: String = "",
    val endDate: String? = null,
    /** IANA zone of the times. */
    val tz: String = "UTC",
    val location: String = "",
    val online: String = "",
    /** The event's own outside site ("Event website", SPEC 19.93): https, or "" for none. */
    val website: String = "",
    val visibility: Visibility = Visibility.MEMBERS,
    val slug: String = "",
    /** A file server URL, uploaded before. */
    val cover: String? = null,
    /** Making an event: coming takes an application with this question (one 30402 ticket). Null: anyone RSVPs. */
    val applicationPrompt: String? = null,
    /** Making an event: its chat is closed without a ticket (a meeting: the invited are put in). */
    val closed: Boolean = false,
)

data class TicketForm(
    val id: String? = null,
    val title: String,
    val summary: String = "",
    /** Digits, or "" for no limit. */
    val quantity: String = "",
    val closed: Boolean = false,
    val prompt: String = "",
    val members: Boolean = false,
    val position: Int = 0,
)

/** Ids, links and URL names. */
object EventLinks {
    val D = Regex("^(\\d{4}-)?[a-z0-9]{6}$")
    val SLUG = Regex("^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$")
    private val RESERVED = setOf("new", "slug", "feed", "past", "mine")
    const val STATUS_NS = "belfry/event-status"
    private const val ALPHA = "abcdefghijklmnopqrstuvwxyz0123456789"

    /** A new event's id: 6 random characters (ids made before 2026-11-18 start with their year). Never recomputed. */
    @Suppress("UNUSED_PARAMETER")
    fun newD(now: Long = 0, random: ByteArray = Random.bytes(6)): String =
        random.take(6).joinToString("") { ALPHA[(it.toInt() and 0xff) % 36].toString() }

    /** Why a custom URL can't be used (fixed text), or null. */
    fun slugProblem(s: String): String? = when {
        !SLUG.matches(s) -> "3 to 40 of a–z, 0–9 and -"
        D.matches(s) -> "That is shaped like an event’s own id"
        s in RESERVED -> "That word is kept"
        else -> null
    }

    private val SLUG_MARKS = Regex("\\p{M}+")
    private val SLUG_NON_ALNUM = Regex("[^a-z0-9]+")
    private val SLUG_BAD = Regex("[^a-z0-9-]")
    private val LINK_REGEX_CACHE = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    /** The URL name a title suggests (the web's slugOf). */
    fun slugOf(title: String): String =
        java.text.Normalizer.normalize(title.lowercase(), java.text.Normalizer.Form.NFKD).replace(SLUG_MARKS, "")
            .replace(SLUG_NON_ALNUM, "-").trim('-').take(40).trimEnd('-')

    /** Keeps what a URL name may hold while it is typed. */
    fun cleanSlug(s: String): String = s.lowercase().replace(SLUG_BAD, "").take(40)

    fun url(domain: String, link: String): String = "https://$domain/events/$link"

    /** An event's link as the belfry gives it: its own id or a custom URL name (never anything else). */
    fun isLink(s: String): Boolean = D.matches(s) || SLUG.matches(s)

    /** https://<own domain>/events/<link> in a text: the links, at most three, in order. */
    fun linksIn(text: String, domain: String): List<String> {
        if (domain.isEmpty() || text.isEmpty() || !text.contains("/events/")) return emptyList()
        val re = LINK_REGEX_CACHE.getOrPut(domain) {
            Regex("https://" + Regex.escape(domain) + "/events/([a-z0-9][a-z0-9-]{1,38}[a-z0-9])(?![a-z0-9-])")
        }
        return re.findAll(text).map { it.groupValues[1] }.distinct().take(3).toList()
    }

    fun isEventKind(k: Int): Boolean = k == 31922 || k == 31923

    /** Every event coordinate a message's `a` tags name (up to three). */
    fun coordsOf(e: Event): List<String> =
        e.tags.filter { it.size >= 2 && it[0] == "a" && it[1].substringBefore(':').toIntOrNull()?.let(::isEventKind) == true }.map { it[1] }.distinct().take(3)

    /** Who holds a ticket, who applied, who was declined: from the event group's events (by time). */
    fun people(groupEvents: List<Event>): EventPeople {
        val put = HashMap<String, Event>()
        val out = HashMap<String, Long>()
        val decided = HashMap<String, Long>()
        val applied = LinkedHashMap<String, Event>()
        val left = HashMap<String, Long>()
        for (x in groupEvents) {
            val p = x.t("p")
            when (x.kind) {
                9000 -> if (!p.isNullOrEmpty()) { decided[p] = x.createdAt; if (!x.t("ticket").isNullOrEmpty()) put[p] = x }
                9001 -> if (!p.isNullOrEmpty()) { decided[p] = x.createdAt; out[p] = x.createdAt }
                9021 -> applied[x.pubkey] = x
                9022 -> left[x.pubkey] = x.createdAt
            }
        }
        val holders = LinkedHashMap<String, String>()
        for ((p, x) in put) if (x.createdAt > (out[p] ?: 0)) holders[p] = x.t("ticket")!!
        val apps = ArrayList<EventApplication>()
        for ((p, x) in applied) {
            if (p in holders || (decided[p] ?: 0) >= x.createdAt || (left[p] ?: 0) >= x.createdAt) continue
            apps.add(EventApplication(p, x.content, x.t("ticket"), x.tags.any { it.firstOrNull() == "waitlist" }, x.createdAt, x))
        }
        val declined = out.filter { (p, at) -> p !in holders && at >= (decided[p] ?: 0) }.keys
        return EventPeople(holders, apps.sortedBy { it.at }, declined)
    }

    fun freeTicket(d: String): Ticket = Ticket("$d:free", "free", "RSVP", implicit = true)
}

// ---- views on the world -------------------------------------------------------------------------

fun World.eventByCoord(coord: String): CalEvent? = calendar.firstOrNull { it.coord == coord }
fun World.eventByLink(link: String): CalEvent? = calendar.firstOrNull { it.d == link || it.slug == link }
/** The event by coordinate or by its URL's last part. */
fun World.eventByKey(key: String): CalEvent? = eventByCoord(key) ?: eventByLink(key)
fun World.eventUrl(e: CalEvent): String = EventLinks.url(ctx.domain, e.link)

fun World.eventPeople(e: CalEvent): EventPeople = if (e.remote) EventPeople.EMPTY else EventLinks.people(groupEventsSorted(e.groupId))

/** Its ticket types; the implicit free one when none is defined. */
fun World.tickets(e: CalEvent, api: ApiEvent? = null): List<Ticket> {
    if (api != null) return api.tickets.map { it.ticket() }.ifEmpty { listOf(EventLinks.freeTicket(e.d)) }
    if (e.remote) return listOf(EventLinks.freeTicket(e.d))
    val latest = LinkedHashMap<String, Event>()
    for (x in ofKind(30402)) {
        if (x.t("a") != e.coord || x.pubkey !in e.hosts) continue
        val d = x.t("d") ?: continue
        if (!d.startsWith(e.d + ":")) continue
        val had = latest[d]
        if (had == null || had.createdAt < x.createdAt) latest[d] = x
    }
    val deletions = ofKind(5).filter { it.pubkey in e.hosts }
    fun gone(d: String, at: Long) = deletions.any { x -> x.createdAt >= at && x.tags.any { it.size >= 2 && it[0] == "a" && it[1].endsWith(":$d") } }
    val out = ArrayList<Ticket>()
    for ((d, x) in latest) {
        if (gone(d, x.createdAt)) continue
        val q = x.t("quantity")?.toIntOrNull()
        out.add(Ticket(
            d = d, id = d.substring(e.d.length + 1), title = x.t("title").orEmpty().ifEmpty { "Ticket" }, summary = x.t("summary") ?: "",
            quantity = q?.takeIf { it >= 0 }, closed = x.tags.any { it.firstOrNull() == "closed" }, prompt = x.t("prompt") ?: "",
            members = x.tags.any { it.firstOrNull() == "members" }, position = x.t("position")?.toIntOrNull() ?: 0, ev = x,
            cost = Prices.of(x.tags, System.currentTimeMillis() / 1000),
        ))
    }
    return if (out.isEmpty()) listOf(EventLinks.freeTicket(e.d)) else out.sortedWith(compareBy<Ticket> { it.position }.thenBy { it.title })
}

/** Going: ticket holders who did not say otherwise, and RSVPs on the free ticket. */
fun goingList(e: CalEvent, p: EventPeople): List<String> {
    val keys = LinkedHashSet<String>(p.holders.keys)
    for ((k, s) in e.rsvps) if (s == Rsvp.ACCEPTED) keys.add(k)
    return keys.filter { (e.rsvps[it] ?: Rsvp.ACCEPTED) == Rsvp.ACCEPTED }
}

fun World.myState(e: CalEvent, p: EventPeople = eventPeople(e), api: ApiEvent? = null): MyState {
    val a = api?.me
    val rsvp = e.rsvps[me] ?: a?.rsvp
    if (me in p.declined || a?.declined == true) return MyState.DECLINED
    if (me in p.holders || a?.ticket != null) return when (rsvp) { Rsvp.TENTATIVE -> MyState.MAYBE; Rsvp.DECLINED -> MyState.CANT; else -> MyState.TICKET }
    val app = p.applications.firstOrNull { it.pubkey == me }
    if (app != null || a?.applied == true) return if (app?.waitlist == true || a?.waitlist == true) MyState.WAITLIST else MyState.APPLIED
    return when (rsvp) {
        Rsvp.ACCEPTED -> MyState.TICKET
        Rsvp.TENTATIVE -> MyState.MAYBE
        Rsvp.DECLINED -> MyState.CANT
        null -> if (me in e.hosts) MyState.HOST else MyState.NONE
    }
}

/** "Going" / "Hosting" / "Applied"… for rows and cards; null when I said nothing. */
fun World.stateLabel(e: CalEvent): String? = if (e.isNew) myState(e).label else e.rsvps[me]?.label

/** I host it (EV-14): I made it or I am one of its co-hosts. Only they edit it, run it and check people in; a belfry admin as such never. */
fun World.isHost(e: CalEvent): Boolean = me in e.hosts

/** The call's link is for me: I hold a place ([holds]), or I host it (a host has no answer to give). */
fun World.getsCall(e: CalEvent, holds: Boolean): Boolean = holds || isHost(e)

/** "Still going?": my RSVP predates a change of the date or the place. */
fun World.stillGoing(e: CalEvent): Boolean {
    val mine = e.rsvpEvents[me] ?: return false
    if (e.rsvps[me] == Rsvp.DECLINED) return false
    val said = mine.t("e")
    val base = e.versions.firstOrNull { it.id == said } ?: e.versions.lastOrNull { it.createdAt <= mine.createdAt } ?: return false
    fun key(v: Event) = listOf(v.t("start"), v.t("end"), v.t("location")).joinToString("|")
    return key(base) != key(e.ev)
}

/** The last day the event is on (an all-day event's end date is its last day, inclusive; SPEC 19.46). */
fun World.lastDay(e: CalEvent): LocalDate = dayOf(endOf(e) - 1).let { if (it.isBefore(dayOf(e.start))) dayOf(e.start) else it }

/**
 * When E is over (SPEC 19.46; the lead 2026-11-20 after an OSV bug, web chat 39a2b85): a timed
 * event at its end, or one hour after its start when it has none; an all-day event at the start of
 * the day after its last day (its end date is inclusive), in the event's time zone, the viewer's
 * when it has none. Every list of upcoming / past events and RSVP go by it.
 */
fun World.endOf(e: CalEvent): Long {
    if (!e.allDay) return e.end?.takeIf { it > e.start } ?: (e.start + 3600)
    val zone = e.tz?.let { try { ZoneId.of(it) } catch (x: Exception) { null } } ?: ctx.zone
    fun date(tag: String) = e.ev.t(tag)?.let { try { LocalDate.parse(it.trim().take(10)) } catch (x: Exception) { null } }
    val first = date("start") ?: dayOf(e.start)
    val last = (date("end") ?: e.end?.let { dayOf(it) } ?: first).let { if (it.isBefore(first)) first else it }
    return last.plusDays(1).atStartOfDay(zone).toEpochSecond()
}

/** Over: NOW is at or after its end. An event going on now is not past (it stays upcoming, and "next"). */
fun World.isPast(e: CalEvent, now: Long): Boolean = now >= endOf(e)
fun World.ended(e: CalEvent, now: Long): Boolean = isPast(e, now)

/** Does E take place on DAY (in the viewer's days): from its start's day to the day its last moment falls on. */
fun World.onDay(e: CalEvent, day: LocalDate): Boolean = !dayOf(e.start).isAfter(day) && !dayOf(endOf(e) - 1).isBefore(day)
/** Taking a place still makes sense: not cancelled, not over. */
fun World.isOpen(e: CalEvent, now: Long): Boolean = e.status != EventStatus.CANCELLED && !ended(e, now)

/** All events: one tab (of one channel's cards, or of all). */
fun World.eventsIn(tab: EventsTab, now: Long, channel: String? = null): List<CalEvent> {
    val list = calendar.filter { channel == null || channel in it.channels }
    fun mine(e: CalEvent) = myState(e).let { it != MyState.NONE && it != MyState.DECLINED && it != MyState.CANT }
    return when (tab) {
        EventsTab.PAST -> list.filter { isPast(it, now) }.reversed()
        EventsTab.UPCOMING -> list.filter { !isPast(it, now) }
        EventsTab.MINE -> list.filter { !isPast(it, now) && mine(it) }
        EventsTab.HOSTING -> list.filter { !isPast(it, now) && me in it.hosts }
    }
}

/** In the drawer: the events I host or have a place at, upcoming and up to 30 days after. */
fun World.yourEvents(now: Long): List<CalEvent> {
    val since = now - 30 * 86400L
    return calendar.filter { e ->
        e.isNew && endOf(e) >= since && (me in e.hosts || (e.meeting && me in e.invited) || myState(e) in setOf(MyState.HOST, MyState.TICKET, MyState.MAYBE, MyState.APPLIED, MyState.WAITLIST))
    }
}

/** The event whose chat this group is. */
fun World.eventOfGroup(groupId: String): CalEvent? = calendar.firstOrNull { it.groupId == groupId }

// ---- one shape: the event screen (SPEC 19.54) ------------------------------------------------------

object EventShape {
    /**
     * The form's end once its start moved: the event keeps its length (an all-day one its number of
     * days). An end that was before the start (nothing to keep): an hour after the new start.
     */
    fun endFor(
        startDate: java.time.LocalDate, startTime: java.time.LocalTime, endDate: java.time.LocalDate, endTime: java.time.LocalTime,
        newDate: java.time.LocalDate, newTime: java.time.LocalTime, allDay: Boolean,
    ): Pair<java.time.LocalDate, java.time.LocalTime> {
        if (allDay) {
            val days = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(0)
            return newDate.plusDays(days) to endTime
        }
        val was = java.time.Duration.between(java.time.LocalDateTime.of(startDate, startTime), java.time.LocalDateTime.of(endDate, endTime))
        val end = java.time.LocalDateTime.of(newDate, newTime).plus(if (was.isNegative) java.time.Duration.ofHours(1) else was)
        return end.toLocalDate() to end.toLocalTime()
    }

    /** Join opens this long before the start: 1 hour (the lead's ruling of 24 Nov, Event form canvas; it was 10 minutes). */
    const val JOIN_EARLY = 3600L
    /** An event with no end: Join stays open this long after the start. */
    const val NO_END = 2 * 3600L

    /**
     * The line under "Join online" (SPEC 19.93; Event form canvas evview-mid, -join-now, -not-going; web 649c8cf):
     * someone not going is told how to get the link (and never sees it); for people going, when it shows.
     */
    fun joinWord(e: CalEvent, now: Long, holds: Boolean): String {
        val end = e.end ?: (e.start + NO_END)
        val mins = Math.round(kotlin.math.abs(now - e.start) / 60.0)
        return when {
            !holds -> "For people going: answer Going to get the link"
            now > end -> "The event has ended"
            !joinOpen(e, now) -> "The link appears here 1 hour before"
            now < e.start -> "Starts in $mins min"
            mins < 60 -> "Started $mins min ago"
            else -> "Started ${Math.round(mins / 60.0)} h ago"
        }
    }

    /** May I join the call now? From 1 hour before the start until the end (start + 2 h without one). */
    fun joinOpen(e: CalEvent, now: Long): Boolean =
        e.status != EventStatus.CANCELLED && now >= e.start - JOIN_EARLY && now <= (e.end ?: (e.start + NO_END))

    /** The feed line of an answer: [name] null = mine ("You’re going"), else "Lina Moreau is going". */
    fun answerLine(name: String?, status: Rsvp): String = if (name == null) when (status) {
        Rsvp.ACCEPTED -> "You’re going"
        Rsvp.TENTATIVE -> "You might go"
        Rsvp.DECLINED -> "You can’t go"
    } else name + when (status) {
        Rsvp.ACCEPTED -> " is going"
        Rsvp.TENTATIVE -> " might go"
        Rsvp.DECLINED -> " can’t go"
    }

    /** "A", "A and B", "A, B and C". */
    fun names(list: List<String>): String = when (list.size) {
        0 -> ""
        1 -> list[0]
        else -> list.dropLast(1).joinToString(", ") + " and " + list.last()
    }
}

/**
 * Does this event need me (the lead's ruling, 22 Nov): not answered while it is open, "still
 * going?" after a change, or (a host) people asking to come. Then it opens mid; else tiny.
 */
fun World.eventNeedsMe(e: CalEvent, now: Long, api: ApiEvent? = null): Boolean {
    if (e.status == EventStatus.CANCELLED) return false
    if (stillGoing(e)) return true
    if (isHost(e) && eventPeople(e).applications.isNotEmpty()) return true
    return isOpen(e, now) && myState(e, eventPeople(e), api) == MyState.NONE
}

/** The `a` tags of the events a text links to (those this device knows). */
fun World.eventTagsFor(text: String, mainRelay: String, known: (String) -> String? = { null }): List<Tag> =
    EventLinks.linksIn(text, ctx.domain).mapNotNull { l -> eventByLink(l)?.coord ?: known(l) }.distinct().map { listOf("a", it, mainRelay) }

// ---- the events each action queues ---------------------------------------------------------------

object EventActions {
    private fun versionTags(d: String, n: EventForm, groupsRelay: String, extra: List<Tag> = emptyList()): Pair<Int, List<Tag>> {
        val tags = ArrayList<Tag>()
        tags.add(listOf("d", d)); tags.add(listOf("title", n.title.jsTrim())); tags.add(listOf("h", "ev-$d", groupsRelay)); tags.add(listOf("visibility", n.visibility.key))
        if (n.allDay) {
            tags.add(listOf("start", n.startDate.take(10)))
            if (!n.endDate.isNullOrEmpty()) tags.add(listOf("end", n.endDate.take(10)))
        } else {
            tags.add(listOf("start", n.start.toString())); tags.add(listOf("start_tzid", n.tz))
            if (n.end != null) { tags.add(listOf("end", n.end.toString())); tags.add(listOf("end_tzid", n.tz)) }
        }
        val where = n.location.jsTrim()
        if (where.isNotEmpty()) tags.add(listOf("location", where))
        val online = n.online.jsTrim()
        if (online.startsWith("https://")) tags.add(listOf("r", online))
        // the event's own site (SPEC 19.93; web 649c8cf, the lead's tag): after `r`, as the web writes it
        val site = n.website.jsTrim()
        if (site.startsWith("https://")) tags.add(listOf("website", site))
        if (!n.cover.isNullOrEmpty()) tags.add(listOf("image", n.cover))
        if (n.slug.isNotEmpty()) tags.add(listOf("slug", n.slug))
        return (if (n.allDay) 31922 else 31923) to (tags + extra)
    }

    private fun about(description: String): String = description.split("\n")[0].sliceUnits(200).ifEmpty { "The event’s chat" }

    /**
     * A new event: its group (ev-<d>, me as creator and admin), then the NIP-52 event; with an
     * application question, one ticket that takes applications (and the group closed). No post in
     * any channel: sending its URL in one shows its card there. Returns the drafts.
     */
    fun create(n: EventForm, d: String, me: String, groupsRelay: String, mainRelay: String, ticketId: String = Random.hex(3), extra: List<Tag> = emptyList()): List<Draft> {
        val groupId = "ev-$d"
        val byApplication = n.applicationPrompt != null
        val closed = byApplication || n.closed
        val out = ArrayList<Draft>()
        out.add(Draft(Target.GROUPS, 9007, tags = listOf(listOf("h", groupId))))
        out.add(Draft(Target.GROUPS, 9002, tags = listOf(listOf("h", groupId), listOf("name", n.title.jsTrim()), listOf("about", about(n.description))) +
            (if (!n.cover.isNullOrEmpty()) listOf(listOf("picture", n.cover)) else emptyList()) + listOf(listOf(if (closed) "closed" else "open"))))
        val (kind, tags) = versionTags(d, n, groupsRelay, extra)
        out.add(Draft(Target.MAIN, kind, n.description, tags))
        if (byApplication) {
            val coord = "$kind:$me:$d"
            out.add(ticketDraft(d, coord, groupId, TicketForm(ticketId, "Application", closed = true, prompt = n.applicationPrompt.orEmpty(), position = 1), mainRelay))
        }
        return out
    }

    /**
     * A host's new version (rule B), and the group's name / picture when they changed: the newest version's tags (E) with only
     * what the host changed in the form ([was]: the form as it opened), so what this app doesn't know stays ([KeepTags]): the
     * event it is part of, a second link or place, its time zone or its having none, what a later app wrote. EXTRA adds tags.
     */
    fun edit(e: CalEvent, n: EventForm, g: Group?, groupsRelay: String, extra: List<Tag> = emptyList(), drop: Set<String> = emptySet(), was: EventForm = Meetings.formOf(e, n.tz)): List<Draft> {
        val (kind, after) = versionTags(e.d, n, groupsRelay)
        // DROP: people no longer invited (a host removed them from the meeting)
        val kept = KeepTags.of(e.ev.tags, versionTags(e.d, was, groupsRelay).second, after, many = setOf("a", "r", "location"))
            .filter { t -> !(t.size >= 4 && t[0] == "p" && t[3] == "invited" && t[1] in drop) && t.firstOrNull() != "status" }
        val tags = kept + extra.filter { it !in kept } + if (e.status == EventStatus.CANCELLED) listOf(listOf("status", "cancelled")) else emptyList()
        // the words as they were when the host left them alone (the form trims)
        val words = if (n.description.jsTrim() == was.description.jsTrim()) e.ev.content else n.description
        val out = arrayListOf(Draft(Target.MAIN, kind, words, tags))
        if (g != null && (g.name != n.title.jsTrim() || (!n.cover.isNullOrEmpty() && g.picture != n.cover)))
            out.add(Draft(Target.GROUPS, 9002, tags = listOf(listOf("h", e.groupId), listOf("name", n.title.jsTrim()), listOf("about", g.about)) +
                (if (!n.cover.isNullOrEmpty()) listOf(listOf("picture", n.cover)) else emptyList()) + access(g) + g.tags.map { listOf("t", it) } + g.kept)) // CH-123: every 9002 keeps the t tags
        return out
    }

    /** Who may come into an event's group, as it is: said in every 9002, for the relay takes one without `closed` for an open group and lets anyone in (the lead, 28 Dec 2026). */
    private fun access(g: Group): List<Tag> = when {
        g.isPrivate -> GroupJoin.tags(true, true)
        !g.closed -> listOf(listOf("open"))
        else -> listOf(listOf("closed")) + (if (g.prompt.isNullOrBlank()) emptyList() else listOf(listOf("prompt", g.prompt))) + if (g.vouches > 0) listOf(listOf("vouches", g.vouches.toString())) else emptyList()
    }

    /** Cancel (with a line to the guests) or reopen: a label in the group and a new version. */
    fun setStatus(e: CalEvent, status: EventStatus, reason: String = ""): List<Draft> {
        val tags = e.ev.tags.filter { it.firstOrNull() != "status" && it.firstOrNull() !in KeepTags.ONCE }
        return listOf(
            Draft(Target.GROUPS, 1985, reason.sliceUnits(500), listOf(listOf("h", e.groupId), listOf("L", EventLinks.STATUS_NS), listOf("l", status.key, EventLinks.STATUS_NS), listOf("a", e.coord))),
            Draft(Target.MAIN, e.ev.kind, e.ev.content, if (status == EventStatus.CANCELLED) tags + listOf(listOf("status", "cancelled")) else tags),
        )
    }

    private fun ticketDraft(d: String, coord: String, groupId: String, t: TicketForm, mainRelay: String): Draft {
        val id = t.id ?: Random.hex(3)
        val tags = arrayListOf(listOf("d", "$d:$id"), listOf("a", coord, mainRelay), listOf("h", groupId), listOf("title", t.title.jsTrim().ifEmpty { "Ticket" }), listOf("t", "ticket"), listOf("position", t.position.toString()))
        val summary = t.summary.jsTrim()
        if (summary.isNotEmpty()) tags.add(listOf("summary", summary))
        val q = t.quantity.trim()
        if (q.isNotEmpty() && q.all { it.isDigit() }) tags.add(listOf("quantity", q))
        if (t.closed) { tags.add(listOf("closed")); tags.add(listOf("prompt", t.prompt.jsTrim().ifEmpty { "Why would you like to come?" })) }
        if (t.members) tags.add(listOf("members"))
        return Draft(Target.MAIN, 30402, summary, tags)
    }

    /** The form as a ticket opens in it. */
    fun formOf(t: Ticket): TicketForm = TicketForm(t.id, t.title, t.summary, t.quantity?.toString() ?: "", t.closed, t.prompt, t.members, t.position)

    /** Save a ticket type (no price in v1); a ticket that takes applications closes the event's group. */
    fun saveTicket(e: CalEvent, t: TicketForm, existing: List<Ticket>, g: Group?, mainRelay: String, newId: String = Random.hex(3)): List<Draft> {
        val form = if (t.id == null) t.copy(id = newId) else t
        val now = ticketDraft(e.d, e.coord, e.groupId, form, mainRelay)
        // a ticket that is there keeps what this form doesn't show (its prices, what it needs, tags of a later app)
        val had = existing.firstOrNull { it.id == form.id && !it.implicit }
        val cur = had?.ev
        val out = arrayListOf(if (had == null || cur == null) now else {
            val before = ticketDraft(e.d, e.coord, e.groupId, formOf(had), mainRelay)
            now.copy(content = if (now.content == before.content) cur.content else now.content, tags = KeepTags.of(cur.tags, before.tags, now.tags, many = setOf("a", "t"), together = listOf(listOf("price", "price_at", "vat"))))
        })
        val closing = form.closed || existing.any { it.closed && !it.implicit && it.id != form.id }
        if (g != null && !g.isPrivate && g.closed != closing) // (a private group is always closed)
            out.add(Draft(Target.GROUPS, 9002, tags = listOf(listOf("h", e.groupId), listOf("name", g.name), listOf("about", g.about), listOf(if (closing) "closed" else "open")) + (if (g.picture.isNullOrEmpty()) emptyList() else listOf(listOf("picture", g.picture))) + g.tags.map { listOf("t", it) } + g.kept)) // CH-123
        return out
    }

    fun deleteTicket(t: Ticket): Draft? {
        val x = t.ev ?: return null
        return Draft(Target.MAIN, 5, tags = listOf(listOf("a", "30402:${x.pubkey}:${t.d}"), listOf("e", x.id)))
    }

    /**
     * RSVP. A member's goes on the community relay (NIP-52); a guest's (or one for an event read
     * from the API) on the groups relay in the event's group ([onGroups]).
     */
    fun rsvp(e: CalEvent, status: Rsvp, me: String, ticketD: String? = null, onGroups: Boolean = false, eventPending: Boolean = false): Draft {
        val parts = e.coord.split(":")
        val author = parts.getOrElse(1) { "" }
        val d = parts.getOrElse(2) { "" }
        val tags = ArrayList<Tag>()
        tags.add(listOf("d", sha256Hex("$me:$author:$d").substring(0, 30))); tags.add(listOf("a", e.coord))
        if (!eventPending && !e.remote) tags.add(listOf("e", e.ev.id))
        tags.add(listOf("status", status.key)); tags.add(listOf("p", author))
        if (ticketD != null) tags.add(listOf("ticket", ticketD))
        if (onGroups) tags.add(listOf("h", e.groupId))
        return Draft(if (onGroups) Target.GROUPS else Target.MAIN, 31925, tags = tags)
    }

    /** An application (or a place on the waitlist): kind 9021 in the event's group. */
    fun apply(e: CalEvent, t: Ticket, answer: String, waitlist: Boolean): Draft =
        Draft(Target.GROUPS, 9021, answer.sliceUnits(2000), listOf(listOf("h", e.groupId), listOf("ticket", t.d)) + if (waitlist) listOf(listOf("waitlist")) else emptyList())

    fun withdraw(e: CalEvent): Draft = Draft(Target.GROUPS, 9022, tags = listOf(listOf("h", e.groupId)))

    /** A host approves (the ticket: a 9000 with `ticket`) or declines (9001). */
    fun decide(e: CalEvent, pubkey: String, approve: Boolean, ticketD: String? = null, application: Event? = null, paid: Boolean = false): Draft =
        if (!approve) Draft(Target.GROUPS, 9001, tags = listOf(listOf("h", e.groupId), listOf("p", pubkey)))
        // a priced ticket: the host admitting them says the price is settled (docs/checkin.md)
        else Draft(Target.GROUPS, 9000, tags = listOf(
            listOf("h", e.groupId), listOf("p", pubkey, "member"), listOf("ticket", ticketD ?: "${e.d}:free"), listOf("paid", if (paid) "paid" else "free"), listOf("a", e.coord),
        ) + (if (application != null) listOf(listOf("e", application.id)) else emptyList()))

    /** Make someone a co-host: an admin of the event's group. */
    fun addCoHost(e: CalEvent, pubkey: String): Draft = Draft(Target.GROUPS, 9000, tags = listOf(listOf("h", e.groupId), listOf("p", pubkey, "admin")))
}

/** I asked for a priced ticket and wait for a host to confirm my payment (web Events.tsx). */
fun World.waitingForPayment(e: CalEvent, p: EventPeople = eventPeople(e)): Boolean {
    val app = p.applications.firstOrNull { it.pubkey == me } ?: return false
    return tickets(e).firstOrNull { it.d == app.ticket }?.cost?.priced == true
}

/**
 * "Event website" (SPEC 19.93; Event form canvas evform-new / -fetching / -fetched; web 649c8cf; collective-belfry
 * docs/event-details.md): the event's own site as a `["website", url]` tag, and what the belfry reads from it
 * (`GET <api>/event-details?url=`) to fill in what the form still has empty. Never the Join online link.
 */
object EventDetails {
    /** The `website` tag of a version (https only), else null. */
    fun websiteOf(e: Event): String? = e.tags.firstOrNull { it.size >= 2 && it[0] == "website" && it[1].startsWith("https://") }?.get(1)

    /** Worth asking the belfry about: an https address with a host that has a dot (the web's test). */
    fun askable(url: String): Boolean = Regex("^https://[^\\s/]+\\.\\S+").containsMatchIn(url.trim())

    /** The site as the event screen shows it: no https://, no www., no trailing slash. */
    fun shown(url: String): String = url.removePrefix("https://").removePrefix("www.").trimEnd('/')

    /** The host named in "✓ Filled in from <host>." */
    fun hostOf(url: String): String = try { java.net.URI(url.trim()).host?.removePrefix("www.").orEmpty() } catch (e: Exception) { "" }

    const val HINT = "The event’s own site, if it has one (e.g. a conference site). Paste it and we fill in the rest."
    const val FETCHING = "Fetching event details…"
    fun filledFrom(host: String): String = "✓ Filled in from $host. Check it and change anything."
    const val BAD = "The address should start with https://"

    /**
     * The belfry's answer, as the web reads it (`fetchEventDetails`): strings cut to size, dates as ISO instants, a
     * place as "name, address", a time zone only when it looks like one, a picture only through the belfry's own
     * proxy ([apiOrigin], https). Null when nothing usable came.
     */
    data class Found(
        val url: String, val title: String, val start: Long?, val end: Long?, val allDay: Boolean,
        val tz: String?, val place: String, val image: String?, val description: String,
    )

    fun read(o: kotlinx.serialization.json.JsonObject?, asked: String, apiOrigin: String): Found? {
        if (o == null) return null
        fun s(k: String, n: Int): String = ((o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content ?: "").trim().take(n)
        fun date(k: String): Long? = s(k, 60).ifEmpty { null }?.let { v ->
            try { java.time.OffsetDateTime.parse(v).toEpochSecond() } catch (e: Exception) { try { java.time.Instant.parse(v).epochSecond } catch (e: Exception) { null } }
        }
        val p = o["place"] as? kotlinx.serialization.json.JsonObject
        fun ps(k: String, n: Int): String = ((p?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content ?: "").trim().take(n)
        val place = listOf(ps("name", 200), ps("address", 300)).filter { it.isNotEmpty() }.joinToString(", ")
        val tz = s("timezone", 80).takeIf { Regex("^[A-Za-z_]+(/[A-Za-z0-9_+-]+)*$").matches(it) }
        val image = s("image", 2000).takeIf { i ->
            try { val u = java.net.URI(i); u.scheme == "https" && apiOrigin.isNotEmpty() && "https://" + u.authority == apiOrigin } catch (e: Exception) { false }
        }
        val allDay = (o["all_day"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        val f = Found(s("url", 2000).ifEmpty { asked }, s("title", 200), date("starts_at"), date("ends_at"), allDay, tz, place, image, s("description", 5000))
        return if (f.title.isNotEmpty() || f.start != null || f.place.isNotEmpty() || f.description.isNotEmpty()) f else null
    }

    /** The origin of an API base ("https://api.example.org/api/v1" → "https://api.example.org"). */
    fun originOf(apiBase: String): String = try { java.net.URI(apiBase).let { if (it.scheme == null || it.authority == null) "" else it.scheme + "://" + it.authority } } catch (e: Exception) { "" }

    /** The demo's one site (the web's DETAILS_DEMO). */
    const val DEMO_SITE = "https://riverside-openday.example"
    val DEMO_ANSWER = """{"url":"https://riverside-openday.example","title":"Riverside Open Day 2027","starts_at":"2027-01-28T09:00:00Z","ends_at":"2027-01-28T16:00:00Z","all_day":false,"timezone":"Europe/Brussels","place":{"name":"Community hall","address":"Rue Haute 12"},"description":"Meet the groups of Riverside Commons: workshops, the repair café and soup at noon."}"""
}

