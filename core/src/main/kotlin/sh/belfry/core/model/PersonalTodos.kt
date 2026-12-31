package sh.belfry.core.model

import sh.belfry.core.nostr.Event

/** A comment on a personal to-do (a 2103 rumor in Notes to myself). */
data class PersonalComment(val id: String, val text: String, val at: Long)

/** A personal to-do (CH-102): the usual 2100, carried as a rumor in Notes to myself. */
data class PersonalTodo(
    val id: String,
    val title: String,
    val at: Long,
    val done: Boolean,
    val doneAt: Long?,
    val assignee: String?,
    val comments: List<PersonalComment>,
    /** Unix seconds (`["due", …]`, as a channel's). */
    val due: Long? = null,
)

/**
 * Personal to-dos (CH-102; open-belfry/server docs/encrypted.md §30; vectors/personal-todos.json from open-belfry/chat).
 * No new kind and no new place: a 2100 (its title), 2101 (`e` = the 2100, `action` claim | unclaim | done | undone |
 * delete) and 2103 (`e` = the 2100, a comment) carried as RUMORS in Notes to myself, the same copy as a note there.
 * Their only `p` is mine; no `h`, no `t`. A reader keeps one only when its pubkey is mine, it has no `h`, and it has no
 * `p` other than mine; anything else is dropped. Never a message line, never unread.
 */
object PersonalTodos {
    const val TODO = 2100
    const val ACTION = 2101
    const val COMMENT = 2103
    val KINDS = setOf(TODO, ACTION, COMMENT, ConvTodos.EDIT)

    /** Where a channel's name goes (To-dos, the place picker). */
    const val JUST_ME = "Just me"
    /** The card's second line in Notes to myself. */
    const val CARD_LINE = "Just me · To-do"
    /** Under the new to-do's field when Just me is chosen (Branding v21, branding/wide-today-justme). */
    const val HINT = "Enter adds it for Just me. Only you see it."
    /** Its accessibility label in the place picker. */
    const val PICK_SUB = "Only you see it"

    /** A rumor of these kinds from Notes to myself that counts: mine, no `h`, no `p` other than mine. */
    fun keeps(r: Event, me: String): Boolean =
        me.isNotEmpty() && r.kind in KINDS && r.pubkey == me &&
            r.tags.none { it.isNotEmpty() && it[0] == "h" } &&
            r.tags.none { it.size >= 2 && it[0] == "p" && it[1] != me }

    /** The tags and content of a new to-do TITLE (kind [TODO]). */
    fun create(me: String, title: String, due: Long? = null): Triple<Int, List<List<String>>, String> =
        Triple(TODO, listOf(listOf("p", me)) + (if (due != null) listOf(listOf("due", due.toString())) else emptyList()), title)

    /** An action on to-do ID (kind [ACTION]): claim | unclaim | done | undone | delete. */
    fun action(me: String, id: String, action: String): Triple<Int, List<List<String>>, String> =
        Triple(ACTION, listOf(listOf("p", me), listOf("e", id), listOf("action", action)), "")

    /** A comment TEXT on to-do ID (kind [COMMENT]). */
    fun comment(me: String, id: String, text: String): Triple<Int, List<List<String>>, String> =
        Triple(COMMENT, listOf(listOf("p", me), listOf("e", id)), text)

    /** The to-dos RUMORS make, oldest first; the newest action decides (a tie: the lower id first, as the channel's). */
    fun of(rumors: Collection<Event>, me: String): List<PersonalTodo> {
        val kept = rumors.filter { keeps(it, me) }.sortedWith(compareBy<Event> { it.createdAt }.thenBy { it.id })
        val todos = LinkedHashMap<String, PersonalTodo>()
        for (r in kept) if (r.kind == TODO) todos[r.id] = PersonalTodo(r.id, r.content, r.createdAt, false, null, null, emptyList(), r.tag("due")?.toLongOrNull()?.takeIf { it > 0 })
        val gone = HashSet<String>()
        for (r in kept) {
            if (r.kind == TODO) continue
            val target = r.tag("e") ?: continue
            val t = todos[target] ?: continue
            if (r.kind == ConvTodos.EDIT) { if (r.content.isNotBlank()) todos[target] = t.copy(title = TodoFiles.read(r.content, r.tags).first); continue }
            if (r.kind == COMMENT) { todos[target] = t.copy(comments = t.comments + PersonalComment(r.id, r.content, r.createdAt)); continue }
            todos[target] = when (r.tag("action")) {
                "claim" -> t.copy(assignee = me)
                // a to-do of mine moved here says who had it (CH-109); only I read it
                "assign" -> if (r.tag("to") == me) t.copy(assignee = me) else t
                "unclaim" -> t.copy(assignee = null)
                "done" -> t.copy(done = true, doneAt = r.createdAt)
                "undone" -> t.copy(done = false, doneAt = null)
                // moved to another place: it lives there now (CH-109)
                TodoMove.MOVED -> { if (TodoMove.to(r.tags) != null) gone.add(target); t }
                "delete" -> { gone.add(target); t }
                else -> t
            }
        }
        return todos.values.filter { it.id !in gone }
    }
}
