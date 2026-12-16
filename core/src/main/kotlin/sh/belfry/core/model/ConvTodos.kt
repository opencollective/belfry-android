package sh.belfry.core.model

import sh.belfry.core.nostr.Event

/** A comment on a conversation's to-do (a 2103). */
data class ConvComment(val author: String, val text: String, val at: Long)

/** One kept 2101 on a to-do: WHO did WHAT (an action word) at AT, TO = the person an assign / unassign names. */
data class ConvTodoStep(val who: String, val what: String, val at: Long, val to: String? = null)

/** A to-do of a people conversation (CH-103), as its kept rumors leave it. */
data class ConvTodo(
    val id: String,
    val title: String,
    val author: String,
    val at: Long,
    val done: Boolean = false,
    val assignee: String? = null,
    val comments: List<ConvComment> = emptyList(),
    /** The 2100's `["due", <unix seconds>]` when it has exactly one valid tag. */
    val due: Long? = null,
    /** Every kept action, oldest first (the feed's activity lines). */
    val history: List<ConvTodoStep> = emptyList(),
    /** When it was last marked done (while done). */
    val doneAt: Long? = null,
) {
    /**
     * "On it" (the boards' orange ring) since when: open, someone has it, and that person's last claim / working / idle is
     * not idle (as a channel's to-do, `ChannelLine`); null = up next (assigned) or open.
     */
    val onItSince: Long?
        get() {
            if (done || assignee == null) return null
            val last = history.lastOrNull { it.who == assignee && it.what in setOf("claim", "working", "idle") } ?: return null
            if (last.what == "idle") return null
            return history.firstOrNull { it.who == assignee && it.what in setOf("claim", "working") && it.at >= lastTakenAt() }?.at ?: last.at
        }

    private fun lastTakenAt(): Long = history.lastOrNull { (it.what == "assign" && it.to == assignee) || (it.what == "claim" && it.who == assignee) }?.at ?: 0
}

/** What a conversation's header shows: the open to-dos, of them those someone has, and the done ones. */
data class ConvTodoState(val open: Int, val assigned: Int, val done: Int)

/**
 * To-dos in any private conversation (CH-103; open-belfry/server docs/encrypted.md §30b): the usual 2100 / 2101 / 2103 as
 * RUMORS of a people conversation (format 3: one 8572 copy per person), `p` = every participant, no `h`, no `t`. A port
 * of the web's src/core/convtodos.ts (open-belfry/chat bc6d58d): change both together. Checked by vectors/dm-todos.json.
 * Personal to-dos (Notes to myself, [PersonalTodos]) are the conversation of one.
 */
object ConvTodos {
    const val TODO = 2100
    const val ACTION = 2101
    const val COMMENT = 2103
    val KINDS = setOf(TODO, ACTION, COMMENT)
    val ACTIONS = setOf("claim", "unclaim", "working", "idle", "done", "undone", "assign", "unassign", "delete")
    private val HEX = Regex("^[0-9a-f]{64}$")
    private val DUE = Regex("^[1-9][0-9]{0,11}$")

    private fun vals(r: Event, k: String) = r.tags.filter { it.isNotEmpty() && it[0] == k }.map { it.getOrElse(1) { "" } }
    private fun one(r: Event, k: String) = vals(r, k).singleOrNull()

    /**
     * Why a rumor found in the conversation of PEOPLE (every participant, me included) is dropped, or null to keep it:
     * a to-do kind; no `h`, no `t`; its `p` exactly the conversation's people; its author one of them; a 2101's action
     * known and `e` naming one to-do; assign / unassign: one `to`, a participant. The words are for people; callers
     * compare null or not.
     */
    fun dropWhy(r: Event, people: Collection<String>): String? {
        if (r.kind !in KINDS) return "not a to-do kind"
        if (vals(r, "h").isNotEmpty() || vals(r, "t").isNotEmpty()) return "an h or t tag: a channel's to-do"
        val want = people.toSortedSet()
        val ps = vals(r, "p").toSortedSet()
        if (ps != want) return "its p are not the conversation's people"
        if (r.pubkey !in want) return "its author is not a participant"
        if (r.kind == TODO) return if (r.content.isNotBlank()) null else "no title"
        val e = one(r, "e")
        if (e == null || !HEX.matches(e)) return "no single e"
        if (r.kind == COMMENT) return if (r.content.isNotBlank()) null else "an empty comment"
        val a = one(r, "action")
        if (a == null || a !in ACTIONS) return "an unknown action"
        if (a == "assign" || a == "unassign") {
            val to = vals(r, "to")
            if (to.size != 1) return "assign / unassign without one to"
            if (to[0] !in want) return "to names someone outside the conversation"
        }
        return null
    }

    /**
     * The conversation's to-dos from its rumors (any order): kept rumors only, in date order (the same second: by id).
     * Any participant adds, claims, assigns and updates; unclaim / unassign clear the assignee only when it is that
     * person; only the author deletes. Oldest first.
     */
    fun of(rumors: Collection<Event>, people: Collection<String>): List<ConvTodo> {
        val kept = rumors.filter { dropWhy(it, people) == null }.sortedWith(compareBy<Event> { it.createdAt }.thenBy { it.id })
        val todos = LinkedHashMap<String, ConvTodo>()
        for (r in kept) {
            if (r.kind == TODO) {
                if (r.id in todos) continue
                val d = one(r, "due")?.takeIf { DUE.matches(it) }?.toLong()
                todos[r.id] = ConvTodo(r.id, r.content.trim().take(300), r.pubkey, r.createdAt, due = d)
                continue
            }
            val id = one(r, "e")!!
            val t = todos[id] ?: continue
            if (r.kind == COMMENT) { todos[id] = t.copy(comments = t.comments + ConvComment(r.pubkey, r.content.take(2000), r.createdAt)); continue }
            val to = one(r, "to")
            val what = one(r, "action")!!
            val step = ConvTodoStep(r.pubkey, what, r.createdAt, to)
            todos[id] = when (what) {
                "claim" -> t.copy(assignee = r.pubkey)
                "unclaim" -> if (t.assignee == r.pubkey) t.copy(assignee = null) else t
                "assign" -> t.copy(assignee = to)
                "unassign" -> if (t.assignee == to) t.copy(assignee = null) else t
                "done" -> t.copy(done = true, doneAt = r.createdAt)
                "undone" -> t.copy(done = false, doneAt = null)
                "delete" -> if (r.pubkey == t.author) { todos.remove(id); continue } else t
                else -> t // working / idle: only "on it"
            }.let { it.copy(history = it.history + step) }
        }
        return todos.values.toList()
    }

    /** The header's numbers: open, of them assigned, done. */
    fun state(todos: List<ConvTodo>): ConvTodoState {
        val open = todos.filter { !it.done }
        return ConvTodoState(open.size, open.count { it.assignee != null }, todos.size - open.size)
    }

    /**
     * §30b: each person's copy is silent (no push), except the copy to the person an assignment gives the to-do to, when
     * that is not its sender (they are told).
     */
    fun silentCopy(r: Event, recipient: String): Boolean {
        if (r.kind == ACTION && one(r, "action") == "assign" && one(r, "to") == recipient && recipient != r.pubkey) return false
        return true
    }

    /** The tags of a to-do rumor in the conversation of PEOPLE: `p` = every participant (sorted), then MORE. */
    fun tags(people: Collection<String>, more: List<List<String>> = emptyList()): List<List<String>> =
        people.toSortedSet().map { listOf("p", it) } + more

    /** Writers: (kind, tags, content) of a new to-do, an action, a comment in the conversation of PEOPLE. */
    fun create(people: Collection<String>, title: String, due: Long? = null): Triple<Int, List<List<String>>, String> =
        Triple(TODO, tags(people, if (due != null) listOf(listOf("due", due.toString())) else emptyList()), title.trim())

    fun action(people: Collection<String>, id: String, action: String, to: String? = null): Triple<Int, List<List<String>>, String> {
        require(action in ACTIONS)
        return Triple(ACTION, tags(people, listOf(listOf("e", id), listOf("action", action)) + (if (to != null) listOf(listOf("to", to)) else emptyList())), "")
    }

    fun comment(people: Collection<String>, id: String, text: String): Triple<Int, List<List<String>>, String> =
        Triple(COMMENT, tags(people, listOf(listOf("e", id))), text.trim())

    /** Who a people conversation `n:<others>` is, me included (none for Notes, e-mail or outside conversations). */
    fun people(conv: String, me: String): List<String>? {
        if (!conv.startsWith("n:")) return null
        val others = conv.drop(2).split(",").filter { it.isNotEmpty() && it != me }
        if (others.isEmpty()) return null
        return (others + me).sorted()
    }
}

/** The ring a conversation to-do shows (Messages canvas messages/dm-todos-*): on it, up next (someone has it), open, done. */
enum class ConvTodoRing { ON_IT, UP_NEXT, OPEN, DONE }

/**
 * Every word and order of the to-dos in a conversation (Messages canvas messages/dm-todos-*, note n-dm-todos; the lead's
 * go 2026-12-16). NAME gives a person's short name; TIME a time of day ("10:12"); AGENT = every other person is an agent.
 */
object ConvTodoText {
    const val TITLE = "To-dos"
    const val ADD = "Add a to-do"
    const val NEW = "New to-do"
    const val ADDING = "Adding…"
    const val WHO = "Who's on it"
    const val ME = "Me"
    const val NOBODY = "Nobody"
    const val NOBODY_SUB = "Anyone of you can take it"
    const val ASSIGN = "Assign to"
    const val ASSIGNING = "Assigning…"
    const val PLUS_SUB = "Something one of you will do"
    const val TITLE_HINT = "What needs doing?"
    const val MARK_DONE = "Mark done"
    const val REOPEN = "Reopen"
    const val DELETE = "Delete"
    const val COMMENT_HINT = "Add a comment"
    const val NOW = "NOW"
    /** The ＋ sheet's to-do row and the segments: up to 4 choices (Nobody included), else the Assign to list. */
    const val MAX_SEGMENTS = 4
    /** Seconds after making it within which the maker's own claim makes no second feed line. */
    const val TAKEN_AS_MADE = 60L

    fun ring(t: ConvTodo): ConvTodoRing = when {
        t.done -> ConvTodoRing.DONE
        t.onItSince != null -> ConvTodoRing.ON_IT
        t.assignee != null -> ConvTodoRing.UP_NEXT
        else -> ConvTodoRing.OPEN
    }

    /** The list's order: on it, up next, open (oldest first in each), then done (newest first). */
    fun ordered(todos: List<ConvTodo>): List<ConvTodo> {
        val open = todos.filter { !it.done }.sortedWith(compareBy<ConvTodo> { ring(it).ordinal }.thenBy { it.at })
        return open + todos.filter { it.done }.sortedByDescending { it.doneAt ?: it.at }
    }

    /** What the lists show (CH-104): the open ones and the ones done since the viewer's midnight; the feed and a to-do's own sheet keep the rest. */
    fun shown(todos: List<ConvTodo>, now: Long, zone: java.time.ZoneId): List<ConvTodo> =
        todos.filter { !it.done || DoneToday.keeps(it.doneAt, now, zone) }

    /** The header line: the lead part (blue when something is on me; an agent's in orange) and the rest, or null without to-dos. */
    data class Header(val lead: String, val onMe: Boolean, val agent: Boolean, val rest: String?)

    fun header(todos: List<ConvTodo>, me: String, agent: Boolean, name: (String) -> String): Header? {
        if (todos.isEmpty()) return null
        val s = ConvTodos.state(todos)
        val open = todos.filter { !it.done }
        if (agent) {
            val now = open.count { it.onItSince != null }
            val lead = if (now > 0) "Working on $now of ${todos.size}" else "${s.open} open"
            return Header(lead, false, now > 0, if (s.done > 0) "${s.done} done" else null)
        }
        val onMe = open.count { it.assignee == me }
        val lead = "${s.open} open" + if (onMe > 0) " · $onMe on you" else ""
        val others = open.mapNotNull { it.assignee }.filter { it != me }.groupingBy { it }.eachCount()
            .entries.sortedBy { name(it.key) }.map { "${name(it.key)} on ${it.value}" }
        val rest = (others + (if (s.done > 0) listOf("${s.done} done") else emptyList())).joinToString(" · ").ifEmpty { null }
        return Header(lead, onMe > 0, false, rest)
    }

    /** A row's second line: who · state ("Lina · on it since 10:12", "You · up next", "Nobody yet", "Lina · done 9:30"). */
    fun line(t: ConvTodo, me: String, agent: Boolean, name: (String) -> String, time: (Long) -> String): String {
        val who = t.assignee?.let { if (it == me) "You" else name(it) }
        return when (ring(t)) {
            ConvTodoRing.DONE -> {
                val doneBy = t.history.lastOrNull { it.what == "done" }?.who
                val at = t.doneAt?.let { " " + time(it) } ?: ""
                if (agent || doneBy == null) "Done$at" else "${if (doneBy == me) "You" else name(doneBy)} · done$at"
            }
            ConvTodoRing.ON_IT -> if (agent && t.assignee != me) "Working on it now · since ${time(t.onItSince!!)}" else "$who · on it since ${time(t.onItSince!!)}"
            ConvTodoRing.UP_NEXT -> "$who · up next"
            ConvTodoRing.OPEN -> "Nobody yet"
        }
    }

    /** The line with an open to-do's due date read from its 2100 ("… · due Sat 28 Nov, 9 AM"); never written here yet (the lead 2026-12-16). */
    fun lineWithDue(t: ConvTodo, line: String, zone: java.time.ZoneId, now: Long): String =
        if (t.due == null || t.done) line else line + " · due " + TodoShape.dueLabel(t.due, zone, now)

    /** The bold part of a row's line that is coloured (the boards' orange "on it"), or null. */
    fun accent(t: ConvTodo, me: String, agent: Boolean): String? = if (ring(t) != ConvTodoRing.ON_IT) null else if (agent && t.assignee != me) "Working on it now" else "on it"

    /** "On 1 to-do here" under a person in the Assign to list. */
    fun onHere(n: Int): String = if (n == 1) "On 1 to-do here" else "On $n to-dos here"

    /** One feed line per step worth a line (made: a card; then "is on", "marked … done"), oldest first. */
    data class FeedLine(val todo: String, val who: String, val at: Long, val kind: Kind) { enum class Kind { MADE, ON, DONE } }

    fun feed(todos: List<ConvTodo>): List<FeedLine> {
        val out = ArrayList<FeedLine>()
        for (t in todos) {
            out += FeedLine(t.id, t.author, t.at, FeedLine.Kind.MADE)
            var onBy: String? = null
            for (s in t.history) when (s.what) {
                "claim", "working" -> if (onBy != s.who) {
                    onBy = s.who
                    // the maker taking it as they make it ("Who's on it: Me") is the one "made a to-do" line
                    if (!(s.who == t.author && s.at - t.at <= TAKEN_AS_MADE)) out += FeedLine(t.id, s.who, s.at, FeedLine.Kind.ON)
                }
                "assign", "unassign", "unclaim", "idle" -> onBy = null
                "done" -> { onBy = null; out += FeedLine(t.id, s.who, s.at, FeedLine.Kind.DONE) }
            }
        }
        return out.sortedBy { it.at }
    }

    fun words(l: FeedLine, title: String, me: String, name: (String) -> String): String {
        val who = if (l.who == me) "You" else name(l.who)
        return when (l.kind) {
            FeedLine.Kind.MADE -> "$who made a to-do: $title"
            FeedLine.Kind.ON -> "$who ${if (l.who == me) "are" else "is"} on $title"
            FeedLine.Kind.DONE -> "$who marked $title done"
        }
    }
}
