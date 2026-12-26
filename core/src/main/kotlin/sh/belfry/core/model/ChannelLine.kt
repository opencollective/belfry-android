package sh.belfry.core.model

import sh.belfry.core.outbox.Target
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

// Pinned messages, to-dos made from messages, pod shapes, and the ONE line under a channel's
// name with what it summarises (the web's model.pinned / podSides and ui/ChannelLine.tsx).
// Extensions on World: nothing here is cached, the inputs are.

/** NIP-32 namespace of pinned messages (SPEC 19). */
const val PIN_NS = "belfry/pin"

/** Who may pin in a channel: its admins and the community's. */
fun World.mayPin(g: Group?, pubkey: String): Boolean = g != null && (pubkey in g.admins || isBelfryAdmin(pubkey))

/** May I pin here? */
fun World.canPin(groupId: String): Boolean = mayPin(group(groupId), me)

/**
 * A channel's pinned messages, most recently pinned first: kind 1985 in the group with
 * `L belfry/pin`, `l pinned|unpinned`, `e` = the message; only labels by a channel or community
 * admin count and the latest label per message wins.
 */
fun World.pinned(groupId: String): List<Message> = pinnedCache.getOrPut(groupId) {
    val g = group(groupId)
    val state = HashMap<String, Pair<Boolean, Long>>()
    for (e in groupEventsSorted(groupId)) {
        if (e.kind != 1985 || e.tag("L") != PIN_NS || !mayPin(g, e.pubkey)) continue
        val id = e.tag("e") ?: continue
        val l = e.tag("l")
        if (l != "pinned" && l != "unpinned") continue
        val had = state[id]
        if (had == null || had.second <= e.createdAt) state[id] = (l == "pinned") to e.createdAt
    }
    if (state.isEmpty()) emptyList()
    else messages(groupId).filter { state[it.id]?.first == true }.sortedByDescending { state[it.id]!!.second }
}

fun World.isPinned(groupId: String, messageId: String): Boolean = pinned(groupId).any { it.id == messageId }

/** Pin a message as the channel's notice, or unpin it. */
fun Actions.pinMessage(groupId: String, messageId: String, pin: Boolean): Draft =
    Draft(Target.GROUPS, 1985, "", listOf(listOf("h", groupId), listOf("L", PIN_NS), listOf("l", if (pin) "pinned" else "unpinned", PIN_NS), listOf("e", messageId)))

/** A pod's mark: a regular polygon with one side per member, 3 at least; 13 and more draw a circle. */
object PodShapes {
    fun sides(members: Int): Int = members.coerceIn(3, 12)
    fun isCircle(members: Int): Boolean = members > 12
}

/** The to-dos made from messages ("Turn into a to-do"), by the message's id. */
fun World.todosBySource(groupId: String): Map<String, Task> =
    tasks(groupId).filter { it.source != null }.associateBy { it.source!! }

private val WS_CL = Regex("\\s+")
private val PIN_MD = Regex("[*_`>]")
private val PIN_HASH = Regex("(^|\\s)#(?=\\s|$)")

/**
 * The title a message gives its to-do (the three apps the same, 2026-12-22): on one line, channels as "#name", a mention as the
 * plain words "@Sam Rivera" as shown now ("@Somebody" without a name), never a key or an address; never cut here ([TodoLimit]).
 */
fun World.todoTitle(m: Message): String = withNames(m.text).replace(WS_CL, " ").trim()

/** TEXT as plain words, its mentions by name. */
fun World.withNames(text: String): String = References.plain(text, ctx.domain, { npub ->
    "@" + (sh.belfry.core.crypto.Bech32.npubToHex(npub.removePrefix("nostr:"))?.let(::realName).orEmpty().ifEmpty { World.SOMEBODY })
}) { plainName(it) }

/**
 * A to-do holds 300 characters and is never cut silently (canvas todos/new-todo-limit, Xavier's
 * to-do 2026-11-19): from 250 the field says "n of 300"; past 300 the extra is tinted, Add is off
 * and the text stays as typed. Characters = UTF-16 units of the trimmed text, as the web counts.
 */
object TodoLimit {
    const val MAX = 300
    const val NEAR = 250

    fun count(text: String): Int = text.jsTrim().length
    fun fits(text: String): Boolean = count(text) in 1..MAX
    /** "268 of 300", from 250 up to 300; null below or over. */
    fun counter(text: String): String? = count(text).let { if (it in NEAR..MAX) "$it of $MAX" else null }
    /** Over the limit: what the field says under it. */
    fun error(text: String): String? {
        val over = count(text) - MAX
        if (over <= 0) return null
        return "$over character${if (over == 1) "" else "s"} too long. A to-do holds $MAX; put the rest in a comment on it."
    }
    /** Where the extra starts in the text as typed (leading spaces aren't counted); null when it fits. */
    fun overFrom(text: String): Int? {
        if (count(text) <= MAX) return null
        val lead = text.length - text.trimStart { it.isWhitespace() || it == '\uFEFF' || it == '\u00A0' }.length
        return lead + MAX
    }

    /** A comment on a to-do holds 2000 the same way (the web's TodoComposer, chat 90d1198). */
    const val COMMENT_MAX = 2000
}

/**
 * What the composer holds when it writes a to-do or a comment on one (todo-column/add-count, -add-too-long; the web's
 * TodoComposer at chat 90d1198): never cut; "n of MAX" from MAX − 50, past MAX Send is off and a line says by how much.
 */
enum class TextLimit(val max: Int) {
    TODO(TodoLimit.MAX), COMMENT(TodoLimit.COMMENT_MAX);

    fun count(text: String): Int = TodoLimit.count(text)
    fun over(text: String): Int = (count(text) - max).coerceAtLeast(0)
    /** "268 of 300" from MAX − 50 up to MAX; null below or over. */
    fun counter(text: String): String? = count(text).let { if (it in (max - (TodoLimit.MAX - TodoLimit.NEAR))..max) "$it of $max" else null }
    /** Past MAX: the line under the field. */
    fun error(text: String): String? {
        val over = over(text)
        if (over == 0) return null
        val n = if (over == 1) "1 character" else "$over characters"
        return "$n too long. " + if (this == TODO) "A to-do holds $max; put the rest in a comment on it." else "A comment holds $max."
    }
}

/** What a to-do's mark on its message reads. */
fun World.todoChip(t: Task): String = when {
    t.done -> "Done"
    t.everybody -> if (me in t.doneBy) "Done by you" else "To do · " + TodoEverybody.EVERYBODY
    t.assignee != null -> "To do · " + displayName(t.assignee!!)
    else -> "To do"
}

/** Who is on a to-do, as the pull-down says it; with NOW, also whether they are working on it right now and for how long. */
fun World.todoWho(t: Task, now: Long = 0): String {
    if (t.everybody) return TodoEverybody.line(t.doneBy.keys)
    val a = t.assignee ?: return "Nobody on it yet"
    val busy = now > 0 && working(t, now)
    val time = if (busy) " · " + Task.stretch(now - (workingSince(t) ?: now)) else ""
    return if (a == me) (if (busy) "You are working on it$time" else "You are on it")
    else displayName(a) + (if (busy) " is working on it$time" else " is on it")
}

/**
 * Who a to-do of GROUP_ID can be given to (SPEC 19.40): the channel's people and the belfry's
 * members (an open channel is every member's), not reading guests, never the community's groups key;
 * me first, then by name.
 */
fun World.todoAssignees(groupId: String): List<String> {
    val keys = LinkedHashSet<String>()
    group(groupId)?.members?.let(keys::addAll)
    keys.addAll(memberKeys())
    keys.removeAll(readingOnly)
    keys.remove(me)
    // the belfry's groups key (the mail bridge posts as it) is never a person to give a to-do to
    ctx.groupsKey?.let(keys::remove)
    return listOf(me) + keys.sortedBy { displayName(it).lowercase() }
}

/** Everything the line and its pull-down show about a channel. */
class ChannelFacts(
    val group: Group?,
    val pods: List<Group>,
    /** Open proposals of this channel (draft, feedback, voting). */
    val proposals: List<Proposal>,
    val events: List<CalEvent>,
    val pins: List<Message>,
    /** To-dos not done yet. */
    val todos: List<Task>,
    /** All of the channel's to-dos and how many are done (the line's "done/all"). */
    val todosAll: Int = todos.size,
    val todosDone: Int = 0,
    /** Every to-do of the channel, done ones included (the pull-down pulled all the way shows the latest 20). */
    val allTasks: List<Task> = todos,
    val active: List<Active>,
    /** The proposal this channel is the chat of. */
    val own: Proposal?,
    /** Its members (web 2026-11-12: the line counts them, the pull-down shows their faces). */
    val members: List<String> = emptyList(),
    /** Every picture posted here, newest first, each address once; and how many other files (videos left out). */
    val photos: List<Media> = emptyList(),
    val files: Int = 0,
)

private val OPEN_STATUS = setOf(ProposalStatus.DRAFT, ProposalStatus.FEEDBACK, ProposalStatus.VOTING)

fun World.needsMyVote(p: Proposal): Boolean = p.votingNow && p.poll?.votes?.get(me) == null

fun World.channelFacts(groupId: String, now: Long): ChannelFacts = channelFactsCache.getOrPut(groupId to now) {
    val g = group(groupId)
    val subs = subgroupsByParent[groupId] ?: emptyList()
    val media = files(groupId).distinctBy { it.url }
    val photos = media.filter { it.isImage }
    val allT = tasks(groupId)
    var doneCount = 0
    val openTasks = ArrayList<Task>(allT.size)
    for (t in allT) if (t.done) doneCount++ else openTasks.add(t)
    ChannelFacts(
        members = g?.members?.toList() ?: emptyList(),
        photos = photos,
        files = media.size - photos.size - media.count { it.mime.startsWith("video/") },
        group = g,
        pods = pods(groupId),
        proposals = subs.filter { it.isProposal }.mapNotNull { proposalFor(it.id) }.filter { it.status in OPEN_STATUS },
        events = upcoming(groupId, now),
        pins = pinned(groupId),
        todos = openTasks,
        todosAll = allT.size,
        allTasks = allT,
        todosDone = doneCount,
        active = recentlyActive(groupId, now),
        own = if (g?.isProposal == true) proposalFor(groupId) else null,
    )
}

enum class LineIcon { PEOPLE, TOPIC, PROPOSAL, POD, EVENT, PIN, TODO }

/** What tapping the line's pill does. */
sealed interface LineAction {
    data object ShowAll : LineAction
    /** Open the pull-down (the vote is in it). */
    data object Open : LineAction
    /** The people asking to join: the channel's members. */
    data object Review : LineAction
    data class OpenProposal(val groupId: String) : LineAction
    data class OpenEvent(val coord: String) : LineAction
    /** The channel's to-dos. */
    data object Todos : LineAction
}

/** [of]: a fraction (the to-dos: done of all, like the web's "13/17"). */
data class LineCount(val kind: String, val n: Int, val plus: Boolean, val label: String, val of: Int? = null)

/**
 * The one line under a channel's name: [bold] then [text], an optional [pill] (a question when
 * [ask], with what it does in [action]; else my answer), small [counts] at the right.
 */
data class ChannelLine(
    val icon: LineIcon,
    val bold: String,
    val text: String,
    val pill: String? = null,
    val ask: Boolean = false,
    val action: LineAction? = null,
    /** Nothing asks for attention: shown muted. */
    val quiet: Boolean = false,
    val counts: List<LineCount> = emptyList(),
    /** [bold] on its own line, [text] under it (the to-dos' line). */
    val twoLines: Boolean = false,
    /** Members of the pod, when the icon is its shape. */
    val podMembers: Int = 0,
)

private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** "Today" or "Thu 12 Nov". */
fun World.lineDay(at: Long, now: Long): String =
    if (dayOf(at) == dayOf(now)) "Today" else DAY_FMT.format(dayOf(at))

fun World.lineTime(at: Long): String = TIME_FMT.format(Instant.ofEpochSecond(at).atZone(ctx.zone))

private fun World.dayAt(e: CalEvent, now: Long): String = lineDay(e.start, now) + if (e.allDay) "" else " " + lineTime(e.start)

private fun membersWord(n: Int) = "$n ${if (n == 1) "member" else "members"}"
private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

/** A pinned message as one plain line. */
fun World.pinLine(m: Message): String =
    plainRefs(m.text.ifEmpty { if (m.media.isNotEmpty()) "A photo or file" else "" })
        .replace(PIN_MD, "").replace(PIN_HASH, "$1").split('\n').first()

/**
 * The line, picked in this order: the topic the feed is filtered on; (a proposal's chat: its
 * state); what needs me (people asking to join a pod I administer, a vote I have not cast, an
 * event within 7 days I have not answered); a pinned message I did not hide; the next event; an
 * open proposal; (a pod: its members); else how many members it has.
 */
fun World.channelLine(groupId: String, now: Long, topic: String? = null, hiddenPins: Set<String> = emptySet()): ChannelLine {
    val f = channelFacts(groupId, now)
    val g = f.group
    var shown = ""
    // a channel's people are its followers (SPEC 19.78); anything else keeps members
    var line = ChannelLine(LineIcon.PEOPLE, "", Followers.peopleCount(g, f.members.size), quiet = true)

    val pin = f.pins.firstOrNull { it.id !in hiddenPins }
    val next = f.events.firstOrNull()
    val unanswered = f.events.firstOrNull { stateLabel(it) == null && it.status != EventStatus.CANCELLED }
    val toVote = f.proposals.firstOrNull { needsMyVote(it) }

    if (topic != null) {
        return ChannelLine(LineIcon.TOPIC, "Showing ", (if (topic == Topics.ANNOUNCE) "announcements" else "#$topic") + " only", "Show all", true, LineAction.ShowAll)
    } else if (g?.isProposal == true) {
        val p = f.own
        if (p != null) {
            val mine = p.poll?.votes?.get(me)
            line = if (p.votingNow) {
                ChannelLine(LineIcon.PROPOSAL, "Voting", " · ${p.tally["yes"] ?: 0} yes · ${p.tally["no"] ?: 0} no", if (mine != null) cap(mine) else "Vote", mine == null, if (mine == null) LineAction.Open else null)
            } else {
                ChannelLine(LineIcon.PROPOSAL, cap(p.status.key), " · version ${p.version} · by ${displayName(p.author)}")
            }
        }
    } else if (g != null && g.isPod && canAdmin(g) && g.applications.isNotEmpty()) {
        val k = g.applications.size
        line = ChannelLine(LineIcon.POD, "$k ${if (k == 1) "person asks" else "people ask"} to join", " · " + membersWord(g.members.size), "Review", true, LineAction.Review, podMembers = g.members.size)
    } else if (toVote != null) {
        line = ChannelLine(LineIcon.PROPOSAL, toVote.title, "", "Vote", true, LineAction.OpenProposal(toVote.groupId)); shown = "proposal"
    } else if (unanswered != null && unanswered.start - now < 7 * 86400) {
        line = ChannelLine(LineIcon.EVENT, dayAt(unanswered, now), " · " + unanswered.title, "RSVP", true, LineAction.OpenEvent(unanswered.coord)); shown = "event"
    } else if (pin != null) {
        line = ChannelLine(LineIcon.PIN, "", pinLine(pin))
    } else if (next != null) {
        val mine = stateLabel(next)
        line = ChannelLine(LineIcon.EVENT, dayAt(next, now), " · " + next.title, mine ?: "RSVP", mine == null, LineAction.OpenEvent(next.coord)); shown = "event"
    } else if (f.proposals.isNotEmpty()) {
        line = ChannelLine(LineIcon.PROPOSAL, f.proposals[0].title, " · " + f.proposals[0].status.key); shown = "proposal"
    } else if (g?.isPod == true) {
        line = ChannelLine(LineIcon.POD, "", membersWord(g.members.size) + " · " + if (g.closed) "by application" else "open to join", quiet = true, podMembers = g.members.size)
    }
    val counts = listOf(
        LineCount("events", f.events.size - if (shown == "event") 1 else 0, shown == "event", "more events"),
        LineCount("proposals", f.proposals.size - if (shown == "proposal") 1 else 0, shown == "proposal", "more open proposals"),
        LineCount("pods", f.pods.size, false, "pods"),
        LineCount("photos", f.photos.size, false, "photos"),
        LineCount("todos", f.todosDone, false, "to-dos done of ${f.todosAll}", of = f.todosAll),
    ).filter { it.n > 0 || (it.of ?: 0) > 0 }
    return line.copy(counts = counts)
}

/**
 * The line under the channel's header only while something asks for attention (iOS 2026-11-17,
 * web ChannelLine.tsx at r3): a topic filter, a proposal's own vote, people asking to join a group
 * I run, a vote I haven't cast, an event I haven't answered within 7 days, a pinned message I
 * haven't hidden, then open to-dos on me, then open to-dos nobody took. Anything else: null (no
 * line; the counts are in the header's subtitle). No counts on it.
 */
fun World.attentionLine(groupId: String, now: Long, topic: String? = null, hiddenPins: Set<String> = emptySet()): ChannelLine? {
    val f = channelFacts(groupId, now)
    val g = f.group
    if (topic != null) {
        return ChannelLine(LineIcon.TOPIC, "Showing ", (if (topic == Topics.ANNOUNCE) "announcements" else "#$topic") + " only", "Show all", true, LineAction.ShowAll)
    }
    val own = f.own
    if (g?.isProposal == true && own != null && own.votingNow && own.poll?.votes?.get(me) == null) {
        return ChannelLine(LineIcon.PROPOSAL, "Voting", " · ${own.tally["yes"] ?: 0} yes · ${own.tally["no"] ?: 0} no", "Vote", true, LineAction.Open)
    }
    if (g != null && g.isPod && canAdmin(g) && g.applications.isNotEmpty()) {
        val k = g.applications.size
        return ChannelLine(LineIcon.POD, "$k ${if (k == 1) "person asks" else "people ask"} to join", " · " + membersWord(g.members.size), "Review", true, LineAction.Review, podMembers = g.members.size)
    }
    f.proposals.firstOrNull { needsMyVote(it) }?.let { p ->
        return ChannelLine(LineIcon.PROPOSAL, p.title, "", "Vote", true, LineAction.OpenProposal(p.groupId))
    }
    val e = f.events.firstOrNull { stateLabel(it) == null && it.status != EventStatus.CANCELLED }
    if (e != null && e.start - now < 7 * 86400) {
        return ChannelLine(LineIcon.EVENT, dayAt(e, now), " · " + e.title, "RSVP", true, LineAction.OpenEvent(e.coord))
    }
    f.pins.firstOrNull { it.id !in hiddenPins }?.let { pin -> return ChannelLine(LineIcon.PIN, "", pinLine(pin)) }
    // "6 to-dos" over "3 unclaimed, 2 in progress, 1 closed today" (canvas channels/header-todos, Xavier's to-do 8ec8c3b5)
    todoParts(groupId, now)?.let { p -> return ChannelLine(LineIcon.TODO, p.total, p.parts, action = LineAction.Todos, twoLines = true) }
    return null
}

/** Open, claimed, and its claimer's latest claim / working / idle step isn't "idle". */
val Task.inProgress: Boolean
    get() = !done && assignee != null && history.lastOrNull { it.who == assignee && it.what in setOf("claim", "working", "idle") }.let { it != null && it.what != "idle" }

/**
 * Assigned by someone else, not started (no claim / working by the assignee yet). "Up next" is a
 * part of its own only once Xavier confirms assign = up next (canvas channels/header-todos, v35,
 * DRAFT): until then [UP_NEXT_PART] is off and such a to-do counts as unclaimed.
 */
val Task.upNext: Boolean
    get() = !done && assignee != null && !inProgress // assigned and not started, or claimed and idle again (the lead: idle = back to up next)

const val UP_NEXT_PART = false

/** A channel's to-dos in parts: the total = the sum; a part at 0 is left out; all at 0 = null. */
data class TodoParts(val unclaimed: Int, val inProgress: Int, val closedToday: Int, val upNext: Int = 0) {
    val count: Int get() = unclaimed + upNext + inProgress + closedToday
    val total: String get() = if (count == 1) "1 to-do" else "$count to-dos"
    val parts: String get() = listOfNotNull(
        unclaimed.takeIf { it > 0 }?.let { "$it unclaimed" },
        upNext.takeIf { it > 0 }?.let { "$it up next" },
        inProgress.takeIf { it > 0 }?.let { "$it in progress" },
        closedToday.takeIf { it > 0 }?.let { "$it closed today" },
    ).joinToString(", ")
}

/**
 * Unclaimed = open and nobody on it; in progress = open, claimed, and the claimer's latest
 * claim / working / idle step isn't idle (agents send idle on 2101); closed today = done since the
 * viewer's midnight (its last "done" step). Null when all three are 0.
 */
fun World.todoParts(groupId: String, now: Long): TodoParts? {
    val midnight = java.time.Instant.ofEpochSecond(now).atZone(ctx.zone).toLocalDate().atStartOfDay(ctx.zone).toEpochSecond()
    val all = tasks(groupId)
    val p = TodoParts(
        unclaimed = all.count { !it.done && !it.everybody && (it.assignee == null || (it.upNext && !UP_NEXT_PART)) },
        upNext = if (UP_NEXT_PART) all.count { it.upNext } else 0,
        inProgress = all.count { it.inProgress },
        closedToday = all.count { t -> t.done && (t.history.lastOrNull { it.what == "done" }?.at ?: 0) >= midnight },
    )
    return p.takeIf { it.count > 0 }
}

/** The counts of a channel's header subtitle and its pull-down rows (iOS ChannelCounts). */
data class ChannelCounts(
    val active: Int,
    val photos: Int,
    val groups: Int,
    val pins: Int,
    val events: Int,
    val proposals: Int,
    val todos: Int,
    val todosDone: Int,
    val files: Int,
    val topics: Int,
    val members: Int,
    val isPublic: Boolean,
)

fun World.channelCounts(groupId: String, now: Long): ChannelCounts {
    val all = files(groupId)
    val t = tasks(groupId)
    val pinnedT = pinnedTopics(groupId).filter { it != Topics.ANNOUNCE }
    val used = messages(groupId).flatMap { it.topics }.filter { it != Topics.ANNOUNCE }
    return ChannelCounts(
        active = recentlyActive(groupId, now).size,
        photos = all.count { it.isImage },
        groups = pods(groupId).size,
        pins = pinned(groupId).size,
        events = upcoming(groupId, now).size,
        proposals = proposalsIn(groupId).count { it.status in OPEN_STATUS },
        todos = t.size,
        todosDone = t.count { it.done },
        files = all.count { !it.isImage } + dropLinks(groupId, now).size,
        topics = (pinnedT + used).toSet().size + (if (hasAnnouncements(groupId)) 1 else 0),
        members = group(groupId)?.let { peopleIn(it) } ?: 0,
        isPublic = isPublicChannel(group(groupId)),
    )
}

/**
 * Does the channel's pull-down show ROW (like the iPhone, 2026-11-17)? Rows with nothing in them
 * are left out: `pinned`, `events` (coming up), `decide`, `todos`, `photos`, `files`, `groups`,
 * `topics`. Members, Notifications, Log and Settings always show (any other key: true).
 */
fun ChannelCounts.showsRow(row: String): Boolean = when (row) {
    "pinned" -> pins > 0
    "events" -> events > 0
    "decide" -> proposals > 0
    "todos" -> todos > 0
    "photos" -> photos > 0
    "files" -> files > 0
    "groups" -> groups > 0
    "topics" -> topics > 0
    else -> true
}
