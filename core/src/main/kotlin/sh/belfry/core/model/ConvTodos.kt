package sh.belfry.core.model

import sh.belfry.core.nostr.Event

/** A comment on a conversation's to-do (a 2103). */
data class ConvComment(
    val author: String, val text: String, val at: Long, val media: List<Media> = emptyList(),
    /** Its rumor's id; while [pending], the outbox item's local id. */
    val id: String = "",
    /** Still in the outbox, its files uploading (UI-72: shown at once, with the clock). */
    val pending: Boolean = false,
)

/** One kept 2101 on a to-do: WHO did WHAT (an action word) at AT, TO = the person an assign / unassign names. */
/** One action on a to-do. PENDING (CH-115): made here and not yet at the belfry (in the outbox, or being delivered). */
data class ConvTodoStep(val who: String, val what: String, val at: Long, val to: String? = null, val pending: Boolean = false)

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
    /** Its own pictures and files (CH-111): a row shows the first picture, the open to-do all of them. */
    val media: List<Media> = emptyList(),
    /** Still in the outbox (a to-do with files, CH-111): its id is the item's local id; shown with the clock, Discard. */
    val pending: Boolean = false,
    /** CH-118 (a channel's): given to everybody; [done] is the viewer's own; [doneBy] who did it for themselves → when. */
    val everybody: Boolean = false,
    val doneBy: Map<String, Long> = emptyMap(),
    /** CH-118: how many it is for (a closed or private group's members), else null. */
    val everybodyOf: Int? = null,
    /** CH-132: while everybody's, who is on their own part → since when; [viewer] = whose part this row shows. */
    val startedBy: Map<String, Long> = emptyMap(),
    val viewer: String? = null,
    /** CH-108: its description, of its newest version. */
    val description: String? = null,
    /** CH-106: each edit (a 1010) that changed something, oldest first. */
    val edits: List<TodoVersionChange> = emptyList(),
    /** Its files' `imeta` tags as they are, for a move (CH-109). */
    val imeta: List<List<String>> = emptyList(),
    val moved: Moved? = null,
    val movedFrom: MovedFrom? = null,
) {
    /**
     * "On it" (the boards' orange ring) since when: open, someone has it, and that person's last claim / working / idle is
     * not idle (as a channel's to-do, `ChannelLine`); null = up next (assigned) or open.
     */
    val onItSince: Long?
        get() {
            if (everybody) return if (done) null else viewer?.let { startedBy[it] }
            if (done || assignee == null) return null
            val last = history.lastOrNull { it.who == assignee && it.what in setOf("claim", "working", "idle") } ?: return null
            if (last.what == "idle") return null
            return history.firstOrNull { it.who == assignee && it.what in setOf("claim", "working") && it.at >= lastTakenAt() }?.at ?: last.at
        }

    /**
     * CH-115: who has it was just changed here and the change has not reached the belfry yet: the row already names the
     * new person (or Nobody), dimmed until it has.
     */
    val whoPending: Boolean get() = history.lastOrNull { it.what in WHO_STEPS }?.pending == true

    /** As K reads it: everybody's has K's own mark (vectors/todo-everybody.json "faces"), any other is as it is. */
    fun seenBy(k: String): ConvTodo = if (!everybody) this else copy(done = k in doneBy, doneAt = doneBy[k], viewer = k)

    private fun lastTakenAt(): Long = history.lastOrNull { (it.what == "assign" && it.to == assignee) || (it.what == "claim" && it.who == assignee) }?.at ?: 0
}

/** One edit: WHO changed what, WHEN: (what, words after the name) per field ([TodoShape.changes]' order). */
data class TodoVersionChange(val who: String, val at: Long, val was: TodoVersion, val now: TodoVersion)

/** The actions that change who has a to-do (CH-115). */
val WHO_STEPS = setOf("assign", "unassign", "claim", "unclaim")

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
    /** A new version of a to-do (CH-106), by anyone of the conversation. */
    const val EDIT = 1010
    val KINDS = setOf(TODO, ACTION, COMMENT, EDIT)
    val ACTIONS = setOf("claim", "unclaim", "working", "idle", "done", "undone", "assign", "unassign", "delete", TodoMove.MOVED)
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
        // CH-111: no words is fine when it carries a file
        if (r.kind == TODO) return if (r.content.isNotBlank() || ConvTodoFiles.read(r.tags).isNotEmpty()) null else "no title"
        val e = one(r, "e")
        if (e == null || !HEX.matches(e)) return "no single e"
        if (r.kind == COMMENT) return if (r.content.isNotBlank() || ConvTodoFiles.read(r.tags).isNotEmpty()) null else "an empty comment"
        if (r.kind == EDIT) return if (r.content.isNotBlank() || ConvTodoFiles.read(r.tags).isNotEmpty()) null else "an edit without a title"
        val a = one(r, "action")
        if (a == null || a !in ACTIONS) return "an unknown action"
        if (a == TodoMove.MOVED && TodoMove.to(r.tags) == null) return "moved without one valid moved-to"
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
    fun of(rumors: Collection<Event>, people: Collection<String>, pending: Set<String> = emptySet(), sending: Set<String> = emptySet()): List<ConvTodo> {
        val kept = rumors.filter { dropWhy(it, people) == null }.sortedWith(compareBy<Event> { it.createdAt }.thenBy { it.id })
        val todos = LinkedHashMap<String, ConvTodo>()
        for (r in kept) {
            if (r.kind == TODO) {
                if (r.id in todos) continue
                val d = one(r, "due")?.takeIf { DUE.matches(it) }?.toLong()
                val files = ConvTodoFiles.read(r.tags)
                todos[r.id] = ConvTodo(r.id, ConvTodoFiles.title(r.content, files), r.pubkey, r.createdAt, due = d, media = files, pending = r.id in pending,
                    description = OneShape.description(r.tags), imeta = imeta(r), movedFrom = TodoMove.from(r.tags))
                continue
            }
            val id = one(r, "e")!!
            val t = todos[id] ?: continue
            // CH-109: once moved, nothing dated after the move counts here (the same second still does)
            if (t.moved != null && r.createdAt > t.moved.at) continue
            if (r.kind == EDIT) {
                val files = ConvTodoFiles.read(r.tags)
                val now = t.copy(
                    title = ConvTodoFiles.title(r.content, files), due = one(r, "due")?.takeIf { DUE.matches(it) }?.toLong(),
                    description = OneShape.description(r.tags), media = files, imeta = imeta(r),
                )
                val was = version(t, t.id, t.author, t.at); val next = version(now, r.id, r.pubkey, r.createdAt)
                val same = was.title == next.title && was.due == next.due && was.description == next.description && t.imeta == now.imeta
                todos[id] = if (same) now else now.copy(edits = t.edits + TodoVersionChange(r.pubkey, r.createdAt, was, next))
                continue
            }
            if (r.kind == COMMENT) {
                val files = ConvTodoFiles.read(r.tags)
                todos[id] = t.copy(comments = t.comments + ConvComment(r.pubkey, ConvTodoFiles.text(r.content, files), r.createdAt, files, r.id, r.id in pending))
                continue
            }
            val to = one(r, "to")
            val what = one(r, "action")!!
            if (what == TodoMove.MOVED) {
                if (t.moved == null) TodoMove.to(r.tags)?.let { (place, to2) -> todos[id] = t.copy(moved = Moved(r.pubkey, r.createdAt, place, to2)) }
                continue
            }
            val step = ConvTodoStep(r.pubkey, what, r.createdAt, to, r.id in sending)
            todos[id] = when (what) {
                "claim" -> t.copy(assignee = r.pubkey)
                "unclaim" -> if (t.assignee == r.pubkey) t.copy(assignee = null) else t
                "assign" -> t.copy(assignee = to)
                "unassign" -> if (t.assignee == to) t.copy(assignee = null) else t
                "done" -> t.copy(done = true, doneAt = r.createdAt)
                "undone" -> t.copy(done = false, doneAt = null)
                "delete" -> if (r.pubkey == t.author) { todos.remove(id); continue } else t
                else -> t // working / idle: only "on it"
            }.let { if (TodoMove.carried(r.tags)) it else it.copy(history = it.history + step) } // carried over by a move: counts, no line
        }
        return todos.values.toList()
    }

    private fun imeta(r: Event): List<List<String>> = r.tags.filter { it.firstOrNull() == "imeta" && ConvTodoFiles.read(listOf(it)).isNotEmpty() }.take(ConvTodoFiles.MAX)

    private fun version(t: ConvTodo, id: String, who: String, at: Long) = TodoVersion(id, who, at, t.title, t.description, t.due, t.media)

    /** What moving T sends: its newest version. */
    fun moveWhat(t: ConvTodo): TodoMove.What = TodoMove.What(t.id, t.title, t.due, t.description, t.imeta, t.assignee, t.done, t.movedFrom)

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
    fun create(people: Collection<String>, title: String, due: Long? = null, files: List<List<String>> = emptyList()): Triple<Int, List<List<String>>, String> =
        Triple(TODO, tags(people, (if (due != null) listOf(listOf("due", due.toString())) else emptyList()) + files), title.trim())

    fun action(people: Collection<String>, id: String, action: String, to: String? = null): Triple<Int, List<List<String>>, String> {
        require(action in ACTIONS)
        return Triple(ACTION, tags(people, listOf(listOf("e", id), listOf("action", action)) + (if (to != null) listOf(listOf("to", to)) else emptyList())), "")
    }

    fun comment(people: Collection<String>, id: String, text: String, files: List<List<String>> = emptyList()): Triple<Int, List<List<String>>, String> =
        Triple(COMMENT, tags(people, listOf(listOf("e", id)) + files), text.trim())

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
    /** The to-do screen's title (todos/todo-screen) and what it says once the to-do is gone. */
    const val TODO_TITLE = "To-do"
    const val GONE = "This to-do was deleted."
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
        // everybody's waits for each of them; Open is only nobody's (CH-126, the lead 2026-12-22)
        t.assignee != null || t.everybody -> ConvTodoRing.UP_NEXT
        else -> ConvTodoRing.OPEN
    }

    /** The list's order: on it, up next, open (oldest first in each), then done (newest first). */
    fun ordered(todos: List<ConvTodo>): List<ConvTodo> {
        val open = todos.filter { !it.done }.sortedWith(compareBy<ConvTodo> { ring(it).ordinal }.thenBy { it.at })
        return open + todos.filter { it.done }.sortedByDescending { it.doneAt ?: it.at }
    }

    /** What the lists show (CH-104): the open ones and the ones done since the viewer's midnight; the feed and a to-do's own sheet keep the rest. */
    fun shown(todos: List<ConvTodo>, now: Long, zone: java.time.ZoneId): List<ConvTodo> =
        todos.filter { keeps(it, now, zone) }

    fun keeps(t: ConvTodo, now: Long, zone: java.time.ZoneId): Boolean = !t.done || DoneToday.keeps(t.doneAt, now, zone)

    /**
     * The header's item (Messages canvas, Xavier 2026-12-16: "just the todo icon and number of open ones"): the to-do icon and
     * the open count, blue when one is on me; an agent's conversation: its live ring and "2/5", done today of all today
     * (CH-105), orange while it is on one. Null without to-dos in the list ([shown]).
     */
    data class Header(val text: String, val onMe: Boolean, val agent: Boolean, val working: Boolean, val progress: Float?, val spoken: String)

    fun header(shown: List<ConvTodo>, me: String, agent: Boolean): Header? {
        if (shown.isEmpty()) return null
        val open = shown.filter { !it.done }
        if (agent) {
            val p = progress(shown)
            return Header("${p.done}/${p.all}", false, true, open.any { it.onItSince != null }, p.fraction, "To-dos: ${p.done} of ${p.all} done today")
        }
        val onMe = open.count { it.assignee == me }
        return Header("${open.size}", onMe > 0, false, false, null, "To-dos: ${open.size} open" + if (onMe > 0) ", $onMe on you" else "")
    }

    /** CH-105: "3/11" = done today out of all of today's (the open ones and the ones done today); the ring fills with it. */
    data class Progress(val done: Int, val all: Int) { val fraction: Float get() = if (all == 0) 0f else done.toFloat() / all }

    fun progress(shown: List<ConvTodo>): Progress = Progress(shown.count { it.done }, shown.size)

    /** Open to-dos on [who] (a group header's blue badge on their face; none for 0). */
    fun openOn(shown: List<ConvTodo>, who: String): Int = shown.count { !it.done && it.assignee == who }

    /**
     * The column's faces (CH-110, Xavier 2026-12-20): Nobody first, then me, then the other people (most open first). Nobody
     * is picked when the list opens ([FIRST_PICK]); tapping the picked face again unpicks it and shows everything.
     */
    data class Face(val who: String?, val progress: Progress, val open: Int)

    /** The key of Nobody's face in a filter. */
    const val NOBODY_KEY = ""

    /** Who has T by name, or had it (a claim, an assign): their face stays when it goes to everybody (CH-126). */
    fun named(t: ConvTodo): List<String> = listOfNotNull(t.assignee) + t.history.mapNotNull {
        when (it.what) { "claim" -> it.who; "assign" -> it.to; else -> null }
    }

    /** ALL: also the ones the viewer did before today (another may still have them to do); KEEP: which show today, as [shown]. */
    fun faces(shown: List<ConvTodo>, people: List<String>, me: String, all: List<ConvTodo> = shown, keep: (ConvTodo) -> Boolean = { true }): List<Face> {
        fun face(k: String) = only(all, k).filter(keep).let { l -> Face(k, progress(l), l.count { !it.done }) }
        val others = (people + shown.flatMap(::named)).distinct().filter { it != me }.map(::face)
            .sortedWith(compareByDescending<Face> { it.open }.thenByDescending { it.progress.all })
        val nobody = shown.count { !it.done && it.assignee == null && !it.everybody }
        return listOf(Face(null, Progress(0, nobody), nobody), face(me)) + others
    }

    /** What the list shows when it opens (CH-110): Nobody's. */
    const val FIRST_PICK = NOBODY_KEY

    /** A face tapped (CH-110): the picked one again unpicks it (everything shows), any other picks it. */
    fun tap(picked: String?, key: String): String? = if (picked == key) null else key

    /** Nobody picked and every to-do has someone on it (the web's words). */
    const val NOBODY_EMPTY = "Every to-do here has someone on it."


    /** A face tapped: only that person's to-dos ([NOBODY_KEY]: the open ones nobody took), as THEY have them (the lead 2026-12-22), the ones [faces] counts. */
    fun only(shown: List<ConvTodo>, key: String?): List<ConvTodo> = when (key) {
        null -> shown
        NOBODY_KEY -> shown.filter { !it.done && it.assignee == null && !it.everybody }
        // CH-118: everybody's is in each person's list, open or done by their own mark
        else -> shown.filter { it.assignee == key || it.everybody }.map { it.seenBy(key) }
    }

    /** The column's sections, in order, each only when it has rows. */
    enum class Section(val title: String) { NOW("Working on now"), NEXT("Up next"), OPEN("Open"), DONE("Done today") }

    /** WHO: the face picked; CH-126: in one person's list, the ones given to them by name first, then everybody's, in each section. */
    fun sections(list: List<ConvTodo>, who: String? = null): List<Pair<Section, List<ConvTodo>>> = ordered(list).let { l -> if (who.isNullOrEmpty()) l else l.sortedBy { it.everybody } }.groupBy {
        when (ring(it)) { ConvTodoRing.ON_IT -> Section.NOW; ConvTodoRing.UP_NEXT -> Section.NEXT; ConvTodoRing.OPEN -> Section.OPEN; ConvTodoRing.DONE -> Section.DONE }
    }.toList().sortedBy { it.first.ordinal }

    fun sectionTitle(s: Section, n: Int): String = if (s == Section.NOW) s.title else "${s.title} · $n"

    /** Under "To-dos": "With Lina Moreau", "Lina, Ben and you", an agent's name. */
    fun columnSub(people: List<String>, me: String, agent: Boolean, name: (String) -> String, fullName: (String) -> String): String {
        val others = people.filter { it != me }
        return when {
            agent -> others.joinToString(", ") { fullName(it) }
            others.size == 1 -> "With " + fullName(others[0])
            else -> others.joinToString(", ") { name(it) } + " and you"
        }
    }

    const val SHOW_ALL = "Show all"
    const val ADD_ROW = "Add a to-do…"
    const val EMPTY = "No to-dos yet"
    const val EMPTY_SUB = "Add one here, or from + in the conversation."

    /** The composer's placeholder on a To-dos screen (todo-column/add, -add-person; Xavier 2026-12-17): a face tapped says who it goes on. */
    fun newFor(key: String?, me: String, name: (String) -> String, place: String? = null): String = when (key) {
        null, NOBODY_KEY -> if (place != null) "New to-do in $place" else NEW
        me -> "New to-do for you"
        else -> "New to-do for ${name(key)}"
    }


    /** The line above a filtered list: "Showing Ben's to-dos · 1 of 3 done", "Showing your to-dos · …", "Showing Nobody yet · 2 open". */
    fun showing(key: String, list: List<ConvTodo>, me: String, name: (String) -> String): String = when (key) {
        NOBODY_KEY -> "Showing Nobody yet · ${list.size} open"
        else -> "Showing " + (if (key == me) "your" else name(key) + "'s") + " to-dos · ${list.count { it.done }} of ${list.size} done"
    }

    /** An agent's line under its face in the column: "2 of 5 done today". */
    fun doneToday(p: Progress): String = "${p.done} of ${p.all} done today"

    /** The line under "To-dos" (Xavier 2026-12-17, todo-column/many, -phone-group): "8 open · 3 of 11 done today"; no ring beside it. */
    fun summary(shown: List<ConvTodo>): String {
        val p = progress(shown)
        return "${p.all - p.done} open · " + doneToday(p)
    }

    /** Under a face: "1/3"; Nobody: its open count. */
    fun faceCount(f: Face): String = if (f.who == null) "${f.open}" else "${f.progress.done}/${f.progress.all}"

    /** A row's second line: who · state ("Lina · on it since 10:12", "You · up next", "Nobody yet", "Lina · done 9:30"). */
    fun line(t: ConvTodo, me: String, agent: Boolean, name: (String) -> String, time: (Long) -> String): String {
        if (t.everybody) return TodoEverybody.line(t.doneBy.keys, t.everybodyOf)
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

/**
 * CH-113 (Xavier 2026-12-20, board todo-column/phone-todo, iOS 25cb5e2): the open to-do is ONE feed, its steps (made,
 * took, gave, done…) and its comments by time. The words are a channel to-do's (`todoLines`); heartbeats make no line, starting and stopping do.
 */
object ConvTodoFeed {
    sealed interface Item { val at: Long; val key: String }
    data class Step(val who: String, val what: String, val words: String, override val at: Long, override val key: String) : Item
    data class Comment(val comment: ConvComment, override val key: String) : Item { override val at: Long get() = comment.at }

    /** A step's words after the person's name; null when it makes no line (delete). [of] leaves out the heartbeats. */
    fun words(s: ConvTodoStep, me: String, name: (String) -> String): String? = when (s.what) {
        "claim" -> "took it"
        "unclaim" -> "let go of it"
        "assign" -> s.to?.let { if (it == me) "gave it to you" else "gave it to ${name(it)}" }
        "unassign" -> s.to?.let { if (it == me) "took you off it" else "took ${name(it)} off it" }
        "done" -> "marked it done"
        "undone" -> "reopened it"
        "working" -> TodoWho.STARTED
        "idle" -> TodoWho.STOPPED
        else -> null
    }

    /** Oldest first: "made this to-do", then its steps and comments as they came (a tie keeps that order). */
    /** PLACE: a channel's or group's name by its id (for "moved this here from #garden"); EDITED: an edit's words, one per field. */
    fun of(
        t: ConvTodo, me: String, name: (String) -> String, place: (String) -> String? = { null },
        edited: (TodoVersionChange) -> List<Pair<String, String>> = { emptyList() },
    ): List<Item> {
        val out = ArrayList<Item>()
        val from = t.movedFrom
        if (from != null) out.add(Step(t.author, "moved-here", TodoMove.here(from, from.place.takeIf { it.startsWith("h:") }?.drop(2)?.let(place), t.author == me), t.at, "made"))
        else out.add(Step(t.author, "made", "made this to-do", t.at, "made"))
        t.edits.forEachIndexed { i, e -> for ((what, words) in edited(e)) out.add(Step(e.who, what, words, e.at, "e$i-$what")) }
        // here a claim is being on it already: the next `idle` stops it
        val said = HashMap<String, Pair<String, Long>>()
        t.history.forEachIndexed { i, s ->
            val was = said[s.who]
            if (s.what == "working" || s.what == "idle" || s.what == "done" || s.what == "claim") said[s.who] = (if (s.what == "claim") "working" else s.what) to s.at
            if (s.what == "working" && was?.first == "working" && s.at - was.second < Task.BEAT_FRESH) return@forEachIndexed
            if (s.what == "idle" && was?.first != "working") return@forEachIndexed
            words(s, me, name)?.let { out.add(Step(s.who, s.what, it, s.at, "s$i")) }
        }
        t.comments.forEachIndexed { i, c -> out.add(Comment(c, c.id.ifEmpty { "c$i" })) }
        return out.withIndex().sortedWith(compareBy<IndexedValue<Item>> { it.value.at }.thenBy { it.index }).map { it.value }
    }
}
