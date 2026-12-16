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
