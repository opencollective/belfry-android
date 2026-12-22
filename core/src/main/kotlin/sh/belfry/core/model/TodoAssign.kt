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
    const val ASSIGNING = "Assigning…"
    const val ON_IT_NOW = "On it now"
    const val YOU = "You"
    const val MORE = "More"
    const val ME = "Me"
    const val AGENT = "Agent"
    const val NO_MATCH = "Nobody here by that name."
    const val FAILED = "That did not work. Try again."

    fun unassign(mine: Boolean, name: String): String = if (mine) "Unassign me" else "Unassign $name"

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

/** The people list (`todoAssignees`: me first, then by name) narrowed by QUERY (in the name; "me" finds me). */
fun World.todoPeople(groupId: String, query: String): List<String> {
    val q = query.trim().lowercase()
    val all = todoAssignees(groupId)
    if (q.isEmpty()) return all
    return all.filter { pk -> displayName(pk).lowercase().contains(q) || (pk == me && TodoAssign.ME.lowercase().startsWith(q)) }
}
