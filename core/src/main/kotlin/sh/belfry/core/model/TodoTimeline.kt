package sh.belfry.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// A done to-do (CH-87; To-dos canvas todos/done-android; Xavier: "When a todo is done, it shouldn't
// show the ability to reassign, instead, just show the timeline (when was it created / edited /
// assigned / done)"). The screen shows a "Done" card (who did it, the day) where "Who is on it"
// stood, and the to-do's timeline, newest first. Read from the to-do's own events: its kind 2100,
// the 2101 actions (SPEC 19.39 / 19.40) and its author's kind 1010 edits. Every word is here.

/** One step of a to-do's timeline. [to] is who it was given to (an "assign"). */
data class TodoTimelineStep(val id: String, val what: What, val who: String, val at: Long, val to: String? = null) {
    enum class What { MADE, EDITED, ASSIGNED, TAKEN, UNASSIGNED, DONE, REOPENED }
}

object TodoTimeline {
    const val TITLE = "Timeline"
    const val DONE = "Done"
    const val WHAT_WE_NEED = "What we need"
    const val DISCUSSION = "Discussion"
    const val REOPEN = "Reopen"
    const val YOU = "You"

    private val DAY = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.ENGLISH)
    private val CLOCK = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)

    /** "Friday, Nov 27" (the year when not this year's). */
    fun day(at: Long, zone: ZoneId, now: Long): String {
        val t = Instant.ofEpochSecond(at).atZone(zone)
        val year = Instant.ofEpochSecond(now).atZone(zone).year
        return (if (t.year == year) DAY else DAY_YEAR).format(t)
    }

    /** "Friday, Nov 27 at 18:20". */
    fun dayAndTime(at: Long, zone: ZoneId, now: Long): String =
        day(at, zone, now) + " at " + CLOCK.format(Instant.ofEpochSecond(at).atZone(zone))

    /** The done card's line: "Did it on Friday, Nov 27". */
    fun didIt(at: Long, zone: ZoneId, now: Long): String = "Did it on " + day(at, zone, now)

    /** "Done by Chloé Martin", "Assigned to Chloé Martin by Ana Silva" (NAME gives a person's name; me = "you"). */
    fun words(s: TodoTimelineStep, name: (String) -> String): String = when (s.what) {
        TodoTimelineStep.What.MADE -> "Made by " + name(s.who)
        TodoTimelineStep.What.EDITED -> "Edited by " + name(s.who)
        TodoTimelineStep.What.ASSIGNED -> "Assigned to " + name(s.to ?: s.who) + " by " + name(s.who)
        TodoTimelineStep.What.TAKEN -> "Taken by " + name(s.who)
        TodoTimelineStep.What.UNASSIGNED -> "Unassigned by " + name(s.who)
        TodoTimelineStep.What.DONE -> "Done by " + name(s.who)
        TodoTimelineStep.What.REOPENED -> "Reopened by " + name(s.who)
    }

    /**
     * The timeline, newest first, from a to-do's events: TASK (its 2100), ACTIONS (2101s naming it, any
     * order), EDITS (1010s naming it; only its author's count, as for the to-do itself). Only the steps
     * that happened: made, edited, assigned (to someone else), taken (a claim, or an assign to oneself),
     * unassigned (an unassign, or letting go: by who did it; the web's chat 50c7084, canvas To-dos v9),
     * done, reopened, all by their time. Heartbeats and deleting make no step.
     */
    fun of(task: sh.belfry.core.nostr.Event, actions: List<sh.belfry.core.nostr.Event>, edits: List<sh.belfry.core.nostr.Event>): List<TodoTimelineStep> {
        val out = ArrayList<TodoTimelineStep>()
        out.add(TodoTimelineStep(task.id, TodoTimelineStep.What.MADE, task.pubkey, task.createdAt))
        for (e in edits) {
            if (e.kind != World.EDIT_KIND || e.t("e") != task.id || e.pubkey != task.pubkey) continue
            out.add(TodoTimelineStep(e.id, TodoTimelineStep.What.EDITED, e.pubkey, e.createdAt))
        }
        for (e in actions) {
            if (e.kind != 2101 || e.t("e") != task.id) continue
            val step = when (e.t("action")) {
                "claim" -> TodoTimelineStep(e.id, TodoTimelineStep.What.TAKEN, e.pubkey, e.createdAt)
                "assign" -> {
                    val p = e.t("p")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) } ?: continue
                    if (p == e.pubkey) TodoTimelineStep(e.id, TodoTimelineStep.What.TAKEN, e.pubkey, e.createdAt)
                    else TodoTimelineStep(e.id, TodoTimelineStep.What.ASSIGNED, e.pubkey, e.createdAt, to = p)
                }
                "unassign", "unclaim" -> TodoTimelineStep(e.id, TodoTimelineStep.What.UNASSIGNED, e.pubkey, e.createdAt)
                "done" -> TodoTimelineStep(e.id, TodoTimelineStep.What.DONE, e.pubkey, e.createdAt)
                "undone" -> TodoTimelineStep(e.id, TodoTimelineStep.What.REOPENED, e.pubkey, e.createdAt)
                else -> null
            } ?: continue
            out.add(step)
        }
        return out.sortedWith(compareByDescending<TodoTimelineStep> { it.at }.thenByDescending { it.id })
    }
}

/** One line of the timeline as shown: its words and its day and time. */
data class TodoTimelineLine(val id: String, val what: TodoTimelineStep.What, val words: String, val time: String)

/** A to-do's timeline (newest first), from the events here; deleted edits left out. Empty when the to-do is not here. */
fun World.todoTimeline(groupId: String, taskId: String): List<TodoTimelineStep> {
    val task = taskEvent(groupId, taskId) ?: return emptyList()
    val actions = taskEventsOf(groupId).filter { it.kind == 2101 && it.t("e") == taskId && it.id !in deleted }
    val edits = editEvents().filter { it.t("e") == taskId && it.id !in deleted }
    return TodoTimeline.of(task, actions, edits)
}

/** The timeline in words: "Done by Chloé Martin" · "Friday, Nov 27 at 18:20" (me = "you"). */
fun World.todoTimelineLines(groupId: String, taskId: String, now: Long): List<TodoTimelineLine> {
    val zone = ctx.zone
    val name: (String) -> String = { pk -> if (pk == me) "you" else displayName(pk) }
    return todoTimeline(groupId, taskId).map { TodoTimelineLine(it.id, it.what, TodoTimeline.words(it, name), TodoTimeline.dayAndTime(it.at, zone, now)) }
}

/** Who marked it done, and when (its newest "done"), while it is done; else null. */
fun World.todoDoneBy(t: Task): Pair<String, Long>? {
    if (!t.done) return null
    val s = t.history.lastOrNull { it.what == "done" } ?: return null
    return s.who to s.at
}
