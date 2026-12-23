package sh.belfry.core.model

/**
 * CH-113 (boards todo-column/todo-who, -todo-who-mine): the open to-do's top bar says who is on it (their face and name, a
 * dashed face for nobody) and how far it is, with its place ("Working on it · Garden crew", "Up next · …", "Open · …"); a tap
 * opens the choices. Every rule and word here; the wire stays SPEC 19.39 / 19.40 (`Actions.assignTask` / `unassignTask`,
 * `taskAction` working / idle / done).
 */
object TodoWho {
    /** Steps that say whether someone is on it now: the last one decides ([World.working]). */
    internal val SAID = setOf("working", "idle", "claim", "unclaim", "assign", "unassign", "done", "undone")

    /** CH-132: what counts for one person alone while a to-do is everybody's. */
    internal val OWN = setOf("working", "idle", "done", "undone")

    const val STARTED = "started it"
    /** CH-132: a pause on everybody's. */
    const val PAUSED = "paused it"
    const val STOPPED = "stopped working on it"

    /**
     * The feed's words for WHAT = `working` / `idle` when WAS is what that person said last here and GAP the seconds since: one
     * line when they start and one when they stop, never one per heartbeat (an agent's comes every 2 minutes). Null: no line.
     */
    fun workWords(what: String, was: String?, gap: Long, agent: Boolean): String? = when (what) {
        "working" -> if (was == "working" && (!agent || gap < Task.BEAT_FRESH)) null else STARTED
        "idle" -> if (was == "working") STOPPED else null
        else -> null
    }

    const val NOBODY_YET = "Nobody yet"
    const val YOU = "You"
    const val OPEN = "Open"
    const val WORKING = "Working on it"
    const val UP_NEXT = "Up next"
    const val DONE = "Done"
    const val CHOOSE = "Choose who is on it"
    /** CH-130: my next steps, as buttons on the screen. */
    const val START = "Start"
    const val PAUSE = "Pause"
    const val RESUME = "Resume"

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

    /**
     * Who is on it and how far, in the open to-do's top bar (Xavier 2026-12-22; it was under the title):
     * "Ben Okafor · working on it", "You · up next", "Lena · done", "Nobody yet".
     */
    fun whoLine(who: String?, me: String, working: Boolean, done: Boolean, name: (String) -> String): String {
        if (who == null) return if (done) DONE else NOBODY_YET
        val state = when { done -> "done"; working -> "working on it"; else -> "up next" }
        return title(who, me, name) + " · " + state
    }

    /** Where it is, under the who line: "in Garden crew", "in #garden". */
    fun inPlace(place: String?): String? = place?.takeIf { it.isNotBlank() }?.let { "in $it" }

    /** The top bar's second line (Xavier, 2026-12-22): who · how far (WHO, a [whoLine]), then where: "Nobody yet · in #garden". */
    fun barLine(who: String, place: String?): String = listOfNotNull(who, inPlace(place)).joinToString(" · ")

    /**
     * CH-130, what follows who in the top bar's second line: "due Fri 25 Dec · in #garden", "done · in #garden". DUE: its day in
     * words; WHERE: "in #garden", "with Lina".
     */
    fun after(due: String?, done: Boolean, where: String?): String =
        listOfNotNull(if (done) "done" else due?.let { "due $it" }, where).joinToString(" · ")

    /** CH-116 before the board moved it: who · how far (· where): "Lena · Up next", "Nobody yet · Open". */
    fun topSub(who: String?, me: String, working: Boolean, done: Boolean, place: String?, name: (String) -> String): String =
        title(who, me, name) + " · " + sub(who, working, done, place)

    /**
     * CH-116: the top bar's ⋯, top to bottom (Delete, its author's, comes after), as iOS TodoWhoRows (ios-round1221 154bb01).
     * Done (an everybody's: done by me) → Open it again; open and mine → Start / Stop working on it, Mark as done; an
     * everybody's (CH-132: my own part) → the same. Then, unless done and someone else's: Assign to me (not mine), Give to someone…, and Put it
     * back to Nobody when someone (or everybody) has it.
     */
    fun menu(who: String?, me: String, working: Boolean, done: Boolean, everybody: Boolean = false): List<Choice> {
        val mine = who == me
        val out = ArrayList<Choice>()
        if (done) out.add(Choice.REOPEN)
        else {
            if (mine || everybody) out.add(if (working) Choice.STOP else Choice.START)
            if (mine || everybody) out.add(Choice.MARK_DONE)
        }
        if (!done || mine || everybody) {
            if (!mine) out.add(Choice.TO_ME)
            out.add(Choice.GIVE)
            if (who != null || everybody) out.add(Choice.NOBODY)
        }
        return out
    }

    /** What the sheet offers, top to bottom; none on a done to-do. */
    fun choices(who: String?, me: String, working: Boolean, done: Boolean): List<Choice> = when {
        done -> emptyList()
        who == me -> listOf(if (working) Choice.STOP else Choice.START, Choice.MARK_DONE, Choice.GIVE, Choice.NOBODY)
        else -> listOf(Choice.TO_ME, Choice.GIVE)
    }
}

/**
 * T is being worked on now (the web's TodoColumn `working`): its person started it and hasn't stopped. An agent also has to
 * say so every few minutes ([Task.isWorking]); a person who tapped Start stays on it until Pause, Done or a new assignee.
 */
fun World.working(t: Task, now: Long): Boolean {
    // CH-132: everybody's is worked on by whoever looks at it (me, or whose list it is), never by "somebody"
    if (t.everybody) {
        val pk = t.seenFor ?: me
        return t.startedBy(pk) && (!isAgent(pk) || now - t.own.getValue(pk).at < Task.BEAT_FRESH)
    }
    val who = t.assignee ?: return false
    if (t.done) return false
    if (isAgent(who)) return t.isWorking(now)
    return t.history.lastOrNull { it.what in TodoWho.SAID }?.let { it.what == "working" && it.who == who } == true
}

/** Since when, while [working]. */
fun World.workingSince(t: Task): Long? = if (t.everybody) t.own[t.seenFor ?: me]?.takeIf { it.what == "working" }?.since else t.since ?: t.history.lastOrNull { it.what == "working" && it.who == t.assignee }?.at
