package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Tag

/*
 * CH-109: a to-do moved to another place (server docs/requirements/channels.md; vectors/todo-move.json; a port of the web's
 * src/core/convtodos.ts and todomove.ts: change them together). No new kind. NEW place: a 2100 with ["moved-from", <place>,
 * <first id>], then who is on it and done as 2101s tagged ["moved","1"] (they count, without a line). OLD place: a 2101
 * `moved` with ["moved-to", <place>, <new id>]; from then on it is read-only there and in no list.
 */

/** Moved away from here. PLACE: `h:<id>`, or "" when it isn't said; ID: the new 2100's, "" with it. */
data class Moved(val by: String, val at: Long, val place: String, val id: String) {
    /** The group it went to, when it is said. */
    val group: String? get() = place.takeIf { it.startsWith("h:") }?.drop(2)
}

/** It came from another place: `h:<id>`, `private`, or "" (a personal to-do); FIRST: the to-do's first id. */
data class MovedFrom(val place: String, val first: String)

/** Where a to-do lives. */
sealed interface TodoPlace {
    data object Me : TodoPlace
    data class Conv(val conv: String) : TodoPlace
    data class Group(val id: String) : TodoPlace
}

object TodoMove {
    const val MOVED = "moved"
    private val PLACE = Regex("^h:[A-Za-z0-9_-]{1,100}$")
    private val HEX = Regex("^[0-9a-f]{64}$")

    /** The tag for what the mover carries over: it counts, and makes no line. */
    val CARRIED: Tag = listOf(MOVED, "1")

    private fun one(tags: List<Tag>, name: String): Pair<String, String>? =
        tags.filter { it.firstOrNull() == name }.singleOrNull()?.takeIf { it.size >= 3 }?.let { it[1] to it[2] }

    /** The old place's one valid `moved-to`: (place, new id), both or neither said. */
    fun to(tags: List<Tag>): Pair<String, String>? =
        one(tags, "moved-to")?.takeIf { (p, id) -> (p.isEmpty() && id.isEmpty()) || (PLACE.matches(p) && HEX.matches(id)) }

    /** The new place's one valid `moved-from`; anything else is an ordinary to-do. */
    fun from(tags: List<Tag>): MovedFrom? =
        one(tags, "moved-from")?.takeIf { (p, id) -> (p.isEmpty() || p == "private" || PLACE.matches(p)) && HEX.matches(id) }?.let { MovedFrom(it.first, it.second) }

    fun carried(tags: List<Tag>): Boolean = tags.any { it.size >= 2 && it[0] == MOVED && it[1] == "1" }

    /** A kind of place as the wire needs it. NAMED: a channel or group every member may know (neither private nor closed). */
    data class Place(val group: String? = null, val named: Boolean = false, val personal: Boolean = false)

    /** What is moved: the to-do's latest version. IMETA: its files' tags as they are. */
    data class What(val id: String, val title: String, val due: Long?, val description: String?, val imeta: List<Tag>, val assignee: String?, val done: Boolean, val movedFrom: MovedFrom?, val everybody: Boolean = false)

    /** What carries over after the new 2100: `assign` (WHO: a key, or [Actions.EVERYBODY]), then `done`. */
    data class Step(val action: String, val who: String? = null)

    /** TAGS: the new 2100's, without its place's own (h + t, or p). */
    data class Parts(val first: String, val title: String, val tags: List<Tag>, val state: List<Step>, private val oldId: String, private val place: String) {
        /** The old place's 2101, once the new 2100's id is known. */
        fun old(newId: String): List<Tag> = listOf(listOf("e", oldId), listOf("action", MOVED), listOf("moved-to", place, if (place.isEmpty()) "" else newId))
    }

    fun parts(t: What, from: Place, to: Place, mayRead: (String) -> Boolean): Parts {
        val first = t.movedFrom?.first ?: t.id
        val was = if (from.named && from.group != null) "h:" + from.group else if (from.personal) "" else "private"
        val about = t.description?.jsTrim()?.sliceUnits(OneShape.MAX_DESCRIPTION).orEmpty()
        val tags = listOfNotNull(t.due?.let { listOf("due", it.toString()) }, about.takeIf { it.isNotEmpty() }?.let { listOf("description", it) }) +
            t.imeta + listOf(listOf("moved-from", was, first))
        // everybody's stays everybody's in a channel or group (the lead, 2026-12-23), open for each: others signed their own marks
        val who = if (t.everybody) Actions.EVERYBODY.takeIf { to.group != null } else t.assignee?.takeIf(mayRead)
        val state = listOfNotNull(who?.let { Step("assign", it) }, if (t.done && !t.everybody) Step("done") else null)
        return Parts(first, t.title.jsTrim().sliceUnits(300), tags, state, t.id, if (to.named && to.group != null) "h:" + to.group else "")
    }

    // ---- words (the web's TodoMove.tsx) ----

    const val MENU = "Move to…"
    const val TITLE = "Move to"
    const val SEARCH = "Search conversations and channels"
    const val NOW_IN = "Now in"
    const val ME_SUB = "A personal to-do, only you see it"
    const val MOVING = "Moving…"
    const val NOTE = "It stays the same to-do: who is on it, its files and due date come along. Its comments stay here; new ones go to the new place."
    /** At the foot of the old place, where the comment box was. */
    const val FOOT = "Moved: no new comments here."
    const val HERE_NOTE = "Its earlier comments stay where they were."
    const val ALREADY_THERE = "It is already there."
    const val ALREADY_MOVED = "This to-do was moved already."
    const val ON_ITS_WAY = "This to-do is already on its way."
    const val GONE = "This to-do isn't here any more."

    fun ask(place: String): String = "Move to $place?"
    fun leaves(place: String): String = "This to-do will leave this encrypted conversation. People in $place will be able to read it."
    fun nothing(query: String): String = "Nothing matches “${query.trim()}”."
    fun moving(place: String): String = "Moving to $place…"
    fun couldNot(place: String): String = "Couldn't move it to $place"

    /** The old place's line: "Moved to #garden by Lina", or "Moved by Lina" when where isn't said (or isn't known here). */
    fun movedLine(place: String?, by: String): String = if (place != null) "Moved to $place by $by" else "Moved by $by"

    /** The new place's first line, after the name. MINE: I moved it. PLACE: the old one's name when it is said and known. */
    fun here(from: MovedFrom, place: String?, mine: Boolean): String = "moved this here from " +
        if (from.place.isEmpty()) (if (mine) "your own to-dos" else "their own to-dos") else place ?: "a private conversation"

    /** Leaving an encrypted place for one with other readers asks first; to myself never. */
    fun asks(from: TodoPlace, fromPrivate: Boolean, to: TodoPlace): Boolean =
        to != TodoPlace.Me && to != from && (from !is TodoPlace.Group || fromPrivate)
}

/** PLACE as the wire names it. */
fun World.movePlace(p: TodoPlace): TodoMove.Place = when (p) {
    TodoPlace.Me -> TodoMove.Place(personal = true)
    is TodoPlace.Conv -> TodoMove.Place()
    is TodoPlace.Group -> group(p.id).let { g -> TodoMove.Place(p.id, named = g != null && !g.isPrivate && !g.closed) }
}

/** A channel's or group's name as a to-do's bar says it: "#garden", "Garden crew"; null when it isn't known here. */
fun World.movePlaceName(groupId: String?): String? = groupId?.let { group(it) }?.takeIf { it.named }?.let { if (it.isPod || it.closed) it.name else "#" + it.name }

/** The channels and the groups I can move a to-do to (I write there), each by name. */
fun World.moveTargets(): Pair<List<Group>, List<Group>> {
    if (isGuest(me)) return emptyList<Group>() to emptyList()
    val mine = groups.filter { me in it.members && !it.archived && !it.pending && !it.isEvent && !it.isProposal && !Charter.hidden(it.id) && !it.id.startsWith("pod-apply-") && !it.id.startsWith("pod-hosts-") }
        .sortedBy { it.name.lowercase() }
    return mine.partition { !it.isPod && !it.closed }
}

/** Channel to-do ID wherever it stands: living here, or moved away from here (read-only). */
fun World.taskOrMoved(groupId: String, id: String): Task? = tasks(groupId).firstOrNull { it.id == id } ?: movedTasks(groupId).firstOrNull { it.id == id }

/** What moving channel to-do T sends: its newest version, its files' tags as they are. */
fun World.moveWhat(groupId: String, t: Task): TodoMove.What {
    val now: Event? = taskCurrent(groupId, t.id)
    return TodoMove.What(t.id, t.title, t.due, t.description, now?.tags?.filter { it.firstOrNull() == "imeta" }.orEmpty(), t.assignee, t.done, t.movedFrom, t.everybody)
}
