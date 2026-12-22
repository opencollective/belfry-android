package sh.belfry.core.model

import sh.belfry.core.crypto.Hex

/**
 * Swiping a to-do row to the right (CH-112, Xavier 2026-12-20; To-dos column canvas todo-column/swipe-me-android,
 * -swipe-people-android, -swipe-other-android, -swipe-mine): the first level is Me; pulled further, the people to-dos were
 * given to recently (at most four, most recent first) and always Other…, which opens everyone. "Recently" is worked out on
 * this device from the assignments it holds (2101 `assign` with `p`, a conversation's too), queued ones included. Everybody
 * ([Actions.EVERYBODY], `assign` with `["each","1"]` and no `p`) is one of them, like a person (Xavier 2026-12-22): in a
 * channel only. Already on me: Me is skipped.
 */
object TodoSwipe {
    const val ME = "Me"
    const val OTHER = "Other…"
    const val GIVE_TO = "Give to"
    const val RECENTLY = "Recently"
    const val SEARCH = "Search people"
    const val RECENT_MAX = 4

    /** Past this share of the row's width, released: Me. */
    const val ME_AT = 0.22f
    /** Past this share: the people and Other… stay open on the row. */
    const val PEOPLE_AT = 0.5f

    /** One assignment seen here: given TO at AT (Unix seconds). */
    data class Given(val to: String, val at: Long)

    /** Whom to-dos were given to recently: newest first, each once, never me, at most [RECENT_MAX]; EVERYBODY: with Everybody. */
    fun recent(given: Collection<Given>, me: String, everybody: Boolean = true): List<String> =
        given.filter { if (it.to == Actions.EVERYBODY) everybody else it.to != me && Hex.isKey(it.to) }.sortedByDescending { it.at }.map { it.to }.distinct().take(RECENT_MAX)

    /** What a release at OFFSET of a row WIDTH wide does; [mine]: already on me, the first level is the people. */
    enum class Level { NONE, ME, PEOPLE }

    fun level(offset: Float, width: Float, mine: Boolean): Level {
        if (width <= 0f || offset <= 0f) return Level.NONE
        val f = offset / width
        return when {
            f >= PEOPLE_AT || (mine && f >= ME_AT) -> Level.PEOPLE
            f >= ME_AT -> Level.ME
            else -> Level.NONE
        }
    }

    /** "Everyone in #garden · 14" (a group: its name). */
    /** CH-117: the Give to list's first row: the to-do on nobody. */
    const val UNASSIGNED = "Unassigned"

    /**
     * CH-117: under each person of the Give to list, "<done> of <assigned> done": the to-dos of this place given to them and how
     * many of those they finished (worked out on the device from what it holds).
     */
    fun tally(todos: List<ConvTodo>, who: String): String {
        val theirs = todos.filter { it.assignee == who }
        return "${theirs.count { it.done }} of ${theirs.size} done"
    }

    fun everyone(place: String?, n: Int): String = (if (place.isNullOrBlank()) "Everyone" else "Everyone in $place") + " · $n"
}

/** Every assignment of a channel's to-do this device holds (2101 `assign` with a `p`, or everybody's), for [TodoSwipe.recent]. */
fun World.todoAssignments(): List<TodoSwipe.Given> =
    ofKind(2101).mapNotNull { e ->
        if (e.t("action") != "assign") null
        else (e.t("p") ?: Actions.EVERYBODY.takeIf { e.t("each") == "1" })?.let { TodoSwipe.Given(it, e.createdAt) }
    }
