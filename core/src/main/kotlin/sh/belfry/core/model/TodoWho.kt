package sh.belfry.core.model

/**
 * CH-113 (boards todo-column/todo-who, -todo-who-mine): the open to-do's top bar says who is on it (their face and name, a
 * dashed face for nobody) and how far it is, with its place ("Working on it · Garden crew", "Up next · …", "Open · …"); a tap
 * opens the choices. Every rule and word here; the wire stays SPEC 19.39 / 19.40 (`Actions.assignTask` / `unassignTask`,
 * `taskAction` working / idle / done).
 */
object TodoWho {
    const val NOBODY_YET = "Nobody yet"
    const val YOU = "You"
    const val OPEN = "Open"
    const val WORKING = "Working on it"
    const val UP_NEXT = "Up next"
    const val DONE = "Done"
    const val CHOOSE = "Choose who is on it"

    enum class Choice(val label: String, val tag: String) {
        TO_ME("Assign to me", "to_me"),
        START("Start working on it", "start"),
        STOP("Stop working on it", "stop"),
        MARK_DONE("Mark as done", "done"),
        GIVE("Give to someone…", "give"),
        /** "Take off me" (the lead 2026-12-20) in the board's words. */
        NOBODY("Put it back to Nobody", "nobody"),
        REOPEN("Open it again", "reopen"),
    }

    /** The name line. */
    fun title(who: String?, me: String, name: (String) -> String): String = when (who) { null -> NOBODY_YET; me -> YOU; else -> name(who) }

    /** The line under it: how far, then the place. */
    fun sub(who: String?, working: Boolean, done: Boolean, place: String?): String {
        val state = when { done -> DONE; who == null -> OPEN; working -> WORKING; else -> UP_NEXT }
        return listOfNotNull(state, place?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    /** CH-116: the open to-do's top bar, "To-do: <beginning of the title>" (its first line; the bar cuts the rest). */
    fun topTitle(title: String): String = "To-do: " + title.trim().lineSequence().first().trim()

    /** CH-116: the top bar's second line, who · how far (· where): "Lena · Up next", "Nobody yet · Open". */
    fun topSub(who: String?, me: String, working: Boolean, done: Boolean, place: String?, name: (String) -> String): String =
        title(who, me, name) + " · " + sub(who, working, done, place)

    /**
     * CH-116: the top bar's ⋯, top to bottom (Delete, its author's, comes after): done → Open it again; on me → Start / Stop
     * working on it, Mark as done, Give to someone…, Put it back to Nobody; on someone else → Assign to me, Give to someone…,
     * Put it back to Nobody, Mark as done; on nobody → Assign to me, Give to someone…, Mark as done.
     */
    fun menu(who: String?, me: String, working: Boolean, done: Boolean): List<Choice> = when {
        done -> listOf(Choice.REOPEN)
        who == me -> listOf(if (working) Choice.STOP else Choice.START, Choice.MARK_DONE, Choice.GIVE, Choice.NOBODY)
        who != null -> listOf(Choice.TO_ME, Choice.GIVE, Choice.NOBODY, Choice.MARK_DONE)
        else -> listOf(Choice.TO_ME, Choice.GIVE, Choice.MARK_DONE)
    }

    /** What the sheet offers, top to bottom; none on a done to-do. */
    fun choices(who: String?, me: String, working: Boolean, done: Boolean): List<Choice> = when {
        done -> emptyList()
        who == me -> listOf(if (working) Choice.STOP else Choice.START, Choice.MARK_DONE, Choice.GIVE, Choice.NOBODY)
        else -> listOf(Choice.TO_ME, Choice.GIVE)
    }
}
