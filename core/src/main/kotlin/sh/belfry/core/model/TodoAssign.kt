package sh.belfry.core.model

// Giving a to-do to someone, as people see it (IOS-31; To-dos canvas v6: todos/todo-screen-iphone,
// -assigned, list-swipe-iphone, -me, -else, -picker). The wire format is SPEC 19.39 / 19.40
// (`Actions.assignTask` / `unassignTask`): nothing new here, only the words and the rules of the
// screens, so the app and its tests read them from one place.

object TodoAssign {
    const val WHO = "Who is on it"
    const val NOBODY = "Nobody on it yet"
    const val NOBODY_SUB = "Take it, or ask someone"
    const val TO_ME = "Assign to me"
    const val TO_SOMEONE = "Assign to…"
    const val TAKE_OVER = "Take it over"
    const val REASSIGN = "Reassign…"
    const val EDIT = "Edit the to-do"
    const val EDIT_NOTE = "Everyone sees who changed what, and every earlier version."
    const val DELETE = "Delete the to-do"
    const val PICKER_TITLE = "Assign to"
    const val ASSIGNING = "Assigning…"
    const val ON_IT_NOW = "On it now"
    const val YOU = "You"
    const val MORE = "More"
    const val ME = "Me"
    const val AGENT = "Agent"
    const val NO_MATCH = "Nobody here by that name."
    /** The list's swipe to the right: a little = me, further = the people list. */
    const val SWIPE_ME = "Me"
    const val SWIPE_ELSE = "Someone else…"
    const val FAILED = "That did not work. Try again."

    /** Past this share of the row's width a swipe to the right is "Me"… */
    const val SWIPE_ME_AT = 0.25f
    /** …and past this one it is "Someone else…" (the people list). */
    const val SWIPE_ELSE_AT = 0.6f

    fun unassign(mine: Boolean, name: String): String = if (mine) "Unassign me" else "Unassign $name"
    fun search(channel: String?): String = if (!channel.isNullOrBlank()) "Search people in #$channel" else "Search people"
    fun onTodos(n: Int): String = if (n == 1) "On 1 to-do here" else "On $n to-dos here"

    /** The screen's two buttons (or one, or none), left to right. */
    enum class Button { TO_ME, TO_SOMEONE, TAKE_OVER, REASSIGN }

    fun label(b: Button): String = when (b) {
        Button.TO_ME -> TO_ME
        Button.TO_SOMEONE -> TO_SOMEONE
        Button.TAKE_OVER -> TAKE_OVER
        Button.REASSIGN -> REASSIGN
    }

    /**
     * Nobody on it: Assign to me · Assign to…; someone else: Take it over · Reassign…; me:
     * Reassign… alone (letting go is Unassign me in ⋯); done: none.
     */
    fun buttons(assignee: String?, me: String, done: Boolean): List<Button> = when {
        done -> emptyList()
        assignee == null -> listOf(Button.TO_ME, Button.TO_SOMEONE)
        assignee == me -> listOf(Button.REASSIGN)
        else -> listOf(Button.TAKE_OVER, Button.REASSIGN)
    }

    /** What a swipe to the right that ends at OFFSET of a row WIDTH wide does. */
    enum class Swipe { NONE, ME, ELSE }

    fun swipe(offset: Float, width: Float): Swipe = when {
        width <= 0f || offset < width * SWIPE_ME_AT -> Swipe.NONE
        offset < width * SWIPE_ELSE_AT -> Swipe.ME
        else -> Swipe.ELSE
    }
}

/**
 * Under the name of who is on it: "On it since Tue 24 Nov · assigned by Ana" (by "you" when I gave
 * it); without "assigned by" when they took it themselves. Null when nobody is on it or the step
 * that put them there is not known.
 */
fun World.todoOnItLine(t: Task, now: Long): String? {
    val a = t.assignee ?: return null
    val step = t.history.lastOrNull { it.what == "claim" || it.what == "assign" } ?: return null
    val since = "On it since " + TodoShape.dayLabel(step.at, ctx.zone, now)
    return if (step.what == "assign" && step.who != a) since + " · assigned by " + (if (step.who == me) "you" else displayName(step.who)) else since
}

/** The people list's line under a name: "Agent", "On 2 to-dos here" (open ones of this channel), or null. */
fun World.todoPersonLine(groupId: String, pubkey: String): String? {
    if (isAgent(pubkey)) return TodoAssign.AGENT
    val n = tasks(groupId).count { !it.done && it.assignee == pubkey }
    return if (n > 0) TodoAssign.onTodos(n) else null
}

/** The people list (`todoAssignees`: me first, then by name) narrowed by QUERY (in the name; "me" finds me). */
fun World.todoPeople(groupId: String, query: String): List<String> {
    val q = query.trim().lowercase()
    val all = todoAssignees(groupId)
    if (q.isEmpty()) return all
    return all.filter { pk -> displayName(pk).lowercase().contains(q) || (pk == me && TodoAssign.ME.lowercase().startsWith(q)) }
}
