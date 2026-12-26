package sh.belfry.core.model

/**
 * Latest activity (UI-94, UI-111; the web's core/activity.ts personActs / personActRows): what people did in the channels and
 * groups I can read, newest first. Messages, replies, and the activity lines (a to-do made, taken, given, done; going, maybe;
 * voted). Never a private conversation, nothing of the belfry's own tests, nothing its own keys write. It says what was done and
 * where, not what was written.
 */
data class LatestAct(
    val id: String, val at: Long, val group: String, val who: String, val verb: Verb, val opens: Opens,
    /** A given to-do's receiver: a key or [Actions.EVERYBODY]. */
    val to: String? = null,
) {
    enum class Verb { POSTED, REPLIED, MADE, TOOK, GAVE, DONE, GOING, MAYBE, VOTED }

    /** What it is about, and what a tap opens. */
    sealed interface Opens {
        data class Message(val group: String, val id: String) : Opens
        data class Thread(val group: String, val root: String) : Opens
        data class Todo(val group: String, val id: String) : Opens
        data class Event(val coord: String) : Opens
        /** A proposal's chat, or a whole channel. */
        data class Place(val group: String) : Opens
    }
}

/** One or more actions in a row: same person, verb and place, within an hour of the newest. Newest first. */
data class LatestRow(val items: List<LatestAct>) {
    val first get() = items.first()
    /** Their one thing when they are all about it, else the place. */
    val opens: LatestAct.Opens get() = if (items.all { it.opens == first.opens }) first.opens else LatestAct.Opens.Place(first.group)
}

object Latest {
    const val TITLE = "Latest activity"
    const val ROWS = 5
    private const val LOOKED_AT = 300
    private const val RUN = 3600L

    /** Where the belfry tests itself: by id, never by name. */
    fun isTests(h: String): Boolean = h == "tests" || h.startsWith("pod-tests-")

    fun rows(acts: List<LatestAct>, n: Int = ROWS): List<LatestRow> {
        val rows = ArrayList<ArrayList<LatestAct>>()
        for (a in acts) {
            val top = rows.lastOrNull()?.first()
            if (top != null && top.who == a.who && top.verb == a.verb && top.group == a.group && top.at - a.at <= RUN) { rows.last().add(a); continue }
            if (rows.size == n) break
            rows.add(arrayListOf(a))
        }
        return rows.map { LatestRow(it) }
    }

    /** What stands after the name: "replied", "added 7 to-dos". RECEIVER: a given to-do's person, as "you" or a first name. */
    fun words(r: LatestRow, receiver: String?): String {
        val n = r.items.size
        return if (n == 1) when (r.first.verb) {
            LatestAct.Verb.POSTED -> "posted"
            LatestAct.Verb.REPLIED -> "replied"
            LatestAct.Verb.MADE -> "added"
            LatestAct.Verb.TOOK -> "took"
            LatestAct.Verb.GAVE -> if (r.first.to == Actions.EVERYBODY) "assigned it to everybody" else "assigned ${receiver ?: "someone"}"
            LatestAct.Verb.DONE -> "completed"
            LatestAct.Verb.GOING -> "is going"
            LatestAct.Verb.MAYBE -> "might go"
            LatestAct.Verb.VOTED -> "voted"
        } else when (r.first.verb) {
            LatestAct.Verb.POSTED -> "sent $n messages"
            LatestAct.Verb.REPLIED -> "replied $n times"
            LatestAct.Verb.MADE -> "added $n to-dos"
            LatestAct.Verb.TOOK -> "took $n to-dos"
            LatestAct.Verb.GAVE -> "assigned $n to-dos"
            LatestAct.Verb.DONE -> "completed $n to-dos"
            LatestAct.Verb.GOING -> "is going to $n events"
            LatestAct.Verb.MAYBE -> "might go to $n events"
            LatestAct.Verb.VOTED -> "voted on $n proposals"
        }
    }

    /** The line under it: "thread in #garden", or "in #garden" for several. */
    fun place(r: LatestRow, where: String): String {
        if (r.items.size > 1) return "in $where"
        val kind = when (r.first.verb) {
            LatestAct.Verb.POSTED -> "message"
            LatestAct.Verb.REPLIED -> "thread"
            LatestAct.Verb.GOING, LatestAct.Verb.MAYBE -> "event"
            LatestAct.Verb.VOTED -> "proposal"
            else -> "to-do"
        }
        return "$kind in $where"
    }

    /** Everyone's newest actions in W, newest first. Whole-log work: not on the main thread. */
    fun of(w: World, limit: Int = LOOKED_AT): List<LatestAct> {
        val own = setOfNotNull(w.ctx.belfryKey, w.ctx.groupsKey, w.ctx.groupsRelayKey, w.ctx.bridgeKey)
        val gone = w.deleted
        val out = ArrayList<LatestAct>()
        for (g in w.groups) {
            if (Charter.hidden(g.id) || isTests(g.id) || !w.readableForActivity(g.id)) continue
            val h = g.id
            for (m in w.messages(h).asReversed().asSequence().filter { it.author !in own && it.id !in gone && it.text.isNotBlank() && it.ev.tag("pod") == null }.take(limit))
                out.add(LatestAct(m.id, m.at, h, m.author, LatestAct.Verb.POSTED, LatestAct.Opens.Message(h, m.id)))
            val todos = w.taskEventsOf(h).asSequence().filter { it.kind == 2100 }.mapTo(HashSet()) { it.id }
            for (e in w.groupEventsSorted(h).asReversed().asSequence().filter { it.kind == 1111 && it.id !in gone && it.content.isNotBlank() }.take(limit)) {
                val who = w.realAuthor(e)
                if (who in own) continue
                val root = e.tag("E")?.takeIf { it.isNotEmpty() }
                out.add(LatestAct(e.id, e.createdAt, h, who, LatestAct.Verb.REPLIED, when {
                    root == null -> LatestAct.Opens.Message(h, e.id)
                    root in todos -> LatestAct.Opens.Todo(h, root)
                    else -> LatestAct.Opens.Thread(h, root)
                }))
            }
            for (p in w.previews(h).list.asReversed().asSequence().filter { it.who !in own && it.eventId !in gone }.take(limit)) {
                val verb = when {
                    p.kind == PreviewKind.TODO -> when (p.verb) {
                        Previews.MADE -> LatestAct.Verb.MADE
                        Previews.TOOK -> LatestAct.Verb.TOOK
                        Previews.GAVE -> LatestAct.Verb.GAVE
                        Previews.DONE -> LatestAct.Verb.DONE
                        else -> null
                    }
                    p.eventKind == 1018 -> LatestAct.Verb.VOTED
                    p.eventKind == 9 -> null // the card's own message: counted as one above
                    p.verb == Previews.rsvpVerb(Rsvp.ACCEPTED) -> LatestAct.Verb.GOING
                    p.verb == Previews.rsvpVerb(Rsvp.TENTATIVE) -> LatestAct.Verb.MAYBE
                    else -> null
                } ?: continue
                val opens = when (p.kind) {
                    PreviewKind.TODO -> LatestAct.Opens.Todo(h, p.ref)
                    PreviewKind.PROPOSAL -> LatestAct.Opens.Place(p.ref)
                    else -> LatestAct.Opens.Event(p.ref)
                }
                out.add(LatestAct(p.eventId, p.at, h, p.who, verb, opens, p.to))
            }
        }
        return out.sortedWith(compareByDescending<LatestAct> { it.at }.thenBy { it.id }).distinctBy { it.id }.take(limit)
    }
}
