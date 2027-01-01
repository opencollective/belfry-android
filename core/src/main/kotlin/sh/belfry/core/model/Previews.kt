package sh.belfry.core.model

// Activity previews (canvas one-shape/action-previews; docs/one-shape.md 3 "Activity lines"): an
// action about an item (a to-do made / taken / done, an RSVP, an event or meeting set up, a
// proposal opened, a vote) shows in a channel's feed as ONE line that unfolds into a small card of
// the item. Nothing new on the wire: the lines are read from the events the channel already has.
// Inside the item's own conversation the lines stay plain (ThreadScreen's StepLine and the like).

enum class PreviewKind { TODO, EVENT, MEETING, PROPOSAL }

/**
 * One activity line. [key] is unique in the feed (a card message's id for "set up an event" /
 * "opened a proposal", so links to that message still land on it); [ref] is the item: a to-do id,
 * an event's coordinate, a proposal's group id. [verb] reads after the first name ("made a to-do").
 */
data class ActivityPreview(
    val key: String,
    val kind: PreviewKind,
    val who: String,
    val verb: String,
    val ref: String,
    val title: String,
    val at: Long,
    /**
     * The event behind the line (CH-86): a reaction to the line is a kind 7 with `e` = [eventId], `k` = [eventKind],
     * `p` = [signer], as a message's (SPEC 8). Empty when the line has no single event.
     */
    val eventId: String = "",
    val eventKind: Int = 0,
    val signer: String = "",
    /** A "gave" line: who it was given to, a key or [Actions.EVERYBODY]. */
    val to: String? = null,
    /** A comment's first words (CH-139); empty: only a picture. */
    val said: String = "",
)

/** A channel's previews, compared by value ([World.feedKey]: the feed redraws only when one changes). */
data class PreviewList(val list: List<ActivityPreview>)

object Previews {
    const val MADE = "made a to-do"
    const val TOOK = "took"
    const val GAVE = "gave"
    const val DONE = "marked done"
    /** A comment on a to-do (2103; CH-139, Xavier 31 Dec 2026). */
    const val COMMENTED = "commented on a to-do"
    private val SPACES = Regex("\\s+")

    /** A comment's first words: one line, 120 characters at most, cut between two words. */
    fun firstWords(text: String): String = SPACES.replace(text, " ").trim().let { t -> if (t.length <= 120) t else t.take(120).replace(Regex("\\s+\\S*$"), "") + "…" }

    /** What stands after a line's item: nothing, or ": " and what was said. */
    fun after(p: ActivityPreview): String = if (p.said.isEmpty()) "" else ": " + p.said

    /**
     * The line a to-do step makes in the channel (vectors/activity.json, the lead's one rule for the three apps), or null:
     * made, took, gave (to a person, or to everybody: `each` and no `p`), done. Never unassign, working, undone.
     */
    fun todoVerb(s: TaskStep): String? = when (s.what) {
        "created" -> MADE
        "claim" -> TOOK
        // given to oneself is taking it
        "assign" -> if (s.to == s.who) TOOK else if (s.to != null || s.each) GAVE else null
        "done" -> DONE
        else -> null
    }

    /** A line's words after the first name, around the item's title: "gave " + title + " to everybody". */
    data class Words(val before: String, val after: String)

    /** [to]: the receiver's name in a "gave" line ([receiver]). */
    fun words(verb: String, to: String?): Words = when (verb) {
        TOOK -> Words("took ", "")
        GAVE -> Words("gave ", if (to != null) " to $to" else "")
        DONE -> Words("marked ", " done")
        COMMENTED -> Words("commented on ", "")
        else -> Words("$verb: ", "")
    }

    /** The words of a line whose item shows right under it: "gave a to-do to everybody", "is going". */
    fun shortWords(verb: String, to: String?): String = when (verb) {
        TOOK, GAVE, DONE -> words(verb, to).let { it.before + "a to-do" + it.after }
        else -> verb
    }

    /** "everybody", "you", or the person's name as [name] says it. */
    fun receiver(p: ActivityPreview, me: String, name: (String) -> String): String? = when (p.to) {
        null -> null
        Actions.EVERYBODY -> TodoEverybody.RECEIVER
        me -> "you"
        else -> name(p.to)
    }

    /** An answer's line in the channel; "can't go" makes none (vectors/activity.json): it shows on the event itself. */
    fun rsvpVerb(r: Rsvp): String? = when (r) {
        Rsvp.ACCEPTED -> "is going"
        Rsvp.TENTATIVE -> "might go"
        Rsvp.DECLINED -> null
    }

    /** A card message that becomes a preview (its event / proposal is known): which kind and item. */
    fun cardItem(world: World, m: Message): Pair<PreviewKind, String>? = when (val s = m.special) {
        is Special.EventCard -> world.calEvent(s.coord)?.let { (if (it.meeting) PreviewKind.MEETING else PreviewKind.EVENT) to it.coord }
        is Special.ProposalCard -> world.proposalFor(s.groupId)?.let { PreviewKind.PROPOSAL to it.groupId }
        else -> null
    }
}

/** The previews of channel [groupId], oldest first (cached per snapshot). */
fun World.previews(groupId: String): PreviewList =
    previewCache.getOrPut(groupId) { PreviewList(readPreviews(groupId)) }

private fun World.readPreviews(groupId: String): List<ActivityPreview> {
    val out = ArrayList<ActivityPreview>()
    // to-dos: made, taken, given, done: each step its own line, never merged (vectors/activity.json)
    // (CH-109: one moved away keeps the lines it made here)
    for (t in tasks(groupId) + movedTasks(groupId)) {
        for ((i, s) in t.history.sortedBy { it.at }.withIndex()) {
            val verb = Previews.todoVerb(s) ?: continue
            val to = if (verb == Previews.GAVE) s.to ?: Actions.EVERYBODY else null
            out.add(ActivityPreview("pv:${t.id}:$i", PreviewKind.TODO, s.who, verb, t.id, activityTitle(t.title), s.at, s.id, s.kind, s.who, to))
        }
        for (x in t.comments) {
            val files = Imeta.media(taskEventsOf(groupId).firstOrNull { it.id == x.id }?.tags.orEmpty())
            out.add(ActivityPreview("pv:c:${x.id}", PreviewKind.TODO, x.author, Previews.COMMENTED, t.id, activityTitle(t.title), x.at, x.id, 2103, x.author, said = commentWords(Imeta.textWithout(x.text, files))))
        }
    }
    // events and proposals announced here by a card: the card itself, then the RSVPs and votes
    for (m in messages(groupId)) {
        val (kind, ref) = Previews.cardItem(this, m) ?: continue
        val title = when (kind) {
            PreviewKind.PROPOSAL -> proposalFor(ref)?.title
            else -> calEvent(ref)?.title
        } ?: continue
        val verb = when (kind) {
            PreviewKind.MEETING -> "set up a meeting"
            PreviewKind.PROPOSAL -> "opened a proposal"
            else -> "set up an event"
        }
        out.add(ActivityPreview(m.id, kind, m.pubkey, verb, ref, activityTitle(title), m.at, m.id, m.ev.kind, m.pubkey))
    }
    // the event's own chat draws its answers as plain lines (FeedItem.Answer), never as previews
    val ownEvent = calEventFor(groupId)?.coord
    for (e in calendar) {
        if (e.coord == ownEvent) continue
        if (groupId !in e.channels && !(e.meeting && e.madeIn == groupId)) continue
        val kind = if (e.meeting) PreviewKind.MEETING else PreviewKind.EVENT
        for ((pk, r) in e.rsvps) {
            val ev = e.rsvpEvents[pk] ?: continue
            val verb = Previews.rsvpVerb(r) ?: continue
            out.add(ActivityPreview("pv:rsvp:${ev.id}", kind, pk, verb, e.coord, activityTitle(e.title), ev.createdAt, ev.id, ev.kind, ev.pubkey))
        }
    }
    for (p in proposalsIn(groupId)) {
        // each voter's latest answer, at its time (what they voted is not said in the line)
        val latest = HashMap<String, sh.belfry.core.nostr.Event>()
        for (e in groupEventsSorted(p.groupId)) if (e.kind == 1018) latest[e.pubkey] = e
        for ((pk, ev) in latest) out.add(ActivityPreview("pv:vote:${ev.id}", PreviewKind.PROPOSAL, pk, "voted", p.groupId, activityTitle(p.title), ev.createdAt, ev.id, ev.kind, ev.pubkey))
    }
    return out.sortedWith(compareBy<ActivityPreview> { it.at }.thenBy { it.key })
}

/** A comment's words in a line: people and channels by name, no marks. */
private fun World.commentWords(text: String): String = text.trim().let { t ->
    if (t.isEmpty()) "" else Previews.firstWords(shownLine(sh.belfry.core.markdown.Markdown.plain(References.plain(t, ctx.domain, { "@…" }) { plainName(it) }, person = ::knownName)))
}

/** Does the item of [p] wait for me: a to-do on me, an event I haven't answered, a vote I haven't cast. */
fun World.previewNeedsMe(groupId: String, p: ActivityPreview, now: Long): Boolean = when (p.kind) {
    PreviewKind.TODO -> tasks(groupId).firstOrNull { it.id == p.ref }?.let { (it.assignee == me || it.everybody) && !it.doneFor(me) } == true
    PreviewKind.EVENT, PreviewKind.MEETING -> calEvent(p.ref)?.let { e ->
        e.status != EventStatus.CANCELLED && !isPast(e, now) && e.rsvps[me] == null && me !in e.hosts &&
            (!e.meeting || me in e.invited)
    } == true
    PreviewKind.PROPOSAL -> proposalFor(p.ref)?.let { needsMyVote(it) } == true
}

/**
 * Which previews start open: of the items that need me, only the newest line about each (a
 * busy event's twenty RSVPs don't all unfold).
 */
fun World.previewsOpenByDefault(groupId: String, list: List<ActivityPreview>, now: Long): Set<String> {
    val newest = HashMap<String, ActivityPreview>()
    for (p in list) newest[p.kind.name + ":" + p.ref] = p
    return newest.values.filter { previewNeedsMe(groupId, it, now) }.map { it.key }.toSet()
}

/** A to-do's due date (docs/one-shape.md 3: `["due", unix]` on its kind 2100), else null. */
fun World.taskDue(groupId: String, taskId: String): Long? =
    groupEventsSorted(groupId).firstOrNull { it.id == taskId && it.kind == 2100 }?.let { OneShape.due(it.tags) }

/**
 * The channel's feed with its activity previews woven in (no topic: previews show only in the
 * whole feed). A card message whose event or proposal is known becomes its preview.
 */
fun World.feedRowsWithPreviews(groupId: String, topic: String? = null, openThreads: Set<String> = emptySet(), extra: List<FeedItem> = emptyList()): List<FeedRow> {
    if (topic != null) return feedRows(groupId, topic, openThreads)
    val pv = previews(groupId).list
    if (pv.isEmpty() && extra.isEmpty()) return feedRows(groupId, topic, openThreads)
    val cards = pv.mapTo(HashSet()) { it.key }
    // EXTRA: lines the session adds (a private group's joined / removed / can-read lines, SPEC 19.88)
    val items = feed(groupId, topic).filter { !(it is FeedItem.Msg && it.m.id in cards) } + pv.map { FeedItem.Preview(it) } + extra
    val sorted = items.withIndex().sortedWith(
        compareBy<IndexedValue<FeedItem>> { it.value.at }.thenBy { if (it.value is FeedItem.Msg) 0 else 1 }.thenBy { it.index },
    ).map { it.value }
    return rowsOf(groupId, sorted, openThreads)
}
