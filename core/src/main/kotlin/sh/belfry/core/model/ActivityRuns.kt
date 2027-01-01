package sh.belfry.core.model

import sh.belfry.core.crypto.Bech32

// Activity runs and reactions on activity lines (CH-85 / CH-86; Channels canvas v30: channels/activity-folded,
// -expanded, -react, -react-hold, -react-folded). Nothing new on the wire for the runs: they are drawn from the
// channel's activity lines (Previews.kt). A reaction to a line is a message reaction (SPEC 8) whose `e` is the
// line's event ([ActivityPreview.eventId]) and `k` its kind.

object ActivityRuns {
    /** A run folds from four lines; one, two or three stay plain lines (the design lead, 2026-11-30). */
    const val FOLD_FROM = 4

    /** The same kind of line by the same person: "Emma marked … done" four times, "Dev's agent made a to-do" 27 times. */
    fun similar(a: ActivityPreview, b: ActivityPreview): Boolean = a.who == b.who && a.kind == b.kind && a.verb == b.verb

    /**
     * ROWS with every run of [from] or more similar activity lines in a row (nothing between them, the same day) as
     * one [FeedItem.Run] at its first line's place, and as many joins in a row, by anyone, as one [FeedItem.Joins]. A
     * private group's lines (who can read from here) never fold: each says something of its own. Shorter runs and everything else are left as they are.
     */
    fun fold(rows: List<FeedRow>, from: Int = FOLD_FROM): List<FeedRow> {
        val out = ArrayList<FeedRow>(rows.size)
        var i = 0
        while (i < rows.size) {
            val first = rows[i].item
            if (first !is FeedItem.Preview && !isJoin(first)) { out.add(rows[i]); i++; continue }
            var j = i + 1
            while (j < rows.size && !rows[j].newDay && sameRun(first, rows[j].item)) j++
            if (j - i >= from) {
                val run = rows.subList(i, j).map { it.item }
                out.add(FeedRow(if (first is FeedItem.Preview) FeedItem.Run(run.map { (it as FeedItem.Preview).p }) else FeedItem.Joins(run), rows[i].newDay, false))
            }
            else for (k in i until j) out.add(rows[k])
            i = j
        }
        return out
    }

    /** ROWS in groups: [from] or more in a row that are [same] stay together, every other one alone (Town's lines). */
    fun <T> groups(rows: List<T>, from: Int = FOLD_FROM, same: (T, T) -> Boolean): List<List<T>> {
        val out = ArrayList<List<T>>()
        var i = 0
        while (i < rows.size) {
            var j = i + 1
            while (j < rows.size && same(rows[i], rows[j])) j++
            if (j - i >= from) out.add(rows.subList(i, j)) else for (k in i until j) out.add(listOf(rows[k]))
            i = j
        }
        return out
    }

    private fun isJoin(i: FeedItem): Boolean = i is FeedItem.Join || i is FeedItem.BelfryJoined

    private fun sameRun(a: FeedItem, b: FeedItem): Boolean =
        if (a is FeedItem.Preview) b is FeedItem.Preview && similar(a.p, b.p) else isJoin(a) && isJoin(b)

    /**
     * A folded run of joins (UI-128): "5 people", then " joined"; "1 person and 5 agents" " joined · yours". An agent is never counted
     * as a person, and whose they are is said once it is known for all of them.
     */
    fun joined(world: World, run: FeedItem.Joins): Pair<String, String> {
        val who = run.rows.mapNotNull { r -> when (r) { is FeedItem.Join -> r.j.pubkey to world.agentJoined(r.j); is FeedItem.BelfryJoined -> r.j.pubkey to (r.j.agent || world.isAgent(r.j.pubkey)); else -> null } }
        val agents = who.filter { it.second }.map { it.first }.distinct()
        val n = who.count { !it.second }
        val counts = listOfNotNull(HeadCount.words(n).takeIf { n > 0 || agents.isEmpty() }, HeadCount.agents(agents.size).takeIf { agents.isNotEmpty() }).joinToString(" and ")
        val whose = whoseAll(world, run.rows)
        return counts to " joined" + if (whose.isEmpty()) "" else " · $whose"
    }

    private fun whoseAll(world: World, rows: List<FeedItem>): String {
        val of = rows.mapNotNull { r ->
            when (r) {
                is FeedItem.Join -> if (world.agentJoined(r.j)) world.joinOwner(r.j) ?: return "" else null
                is FeedItem.BelfryJoined -> if (r.j.agent || world.isAgent(r.j.pubkey)) world.agentOwner(r.j.pubkey) ?: return "" else null
                else -> null
            }
        }.distinct().sortedBy { it != world.me }.map { if (it == world.me) "yours" else world.displayName(it) + "’s" }
        return when { of.size > 3 -> "of ${of.size} people"; of.size > 1 -> of.dropLast(1).joinToString(", ") + " and " + of.last(); else -> of.firstOrNull() ?: "" }
    }

    /** Does LINE answer to ID: its feed key (a card message's id) or its event (a link copied from its menu). */
    fun names(line: ActivityPreview, id: String): Boolean = line.key == id || (line.eventId.isNotEmpty() && line.eventId == id)

    /** Where ID is in ROWS: a row's key, an activity line's event, or a line inside a run; -1 when nowhere. */
    fun indexOf(rows: List<FeedRow>, id: String): Int = rows.indexOfFirst { r ->
        when (val it = r.item) {
            is FeedItem.Preview -> names(it.p, id)
            is FeedItem.Run -> r.item.key == id || it.lines.any { l -> names(l, id) }
            is FeedItem.Joins -> it.key == id || it.rows.any { j -> j.key == id }
            else -> it.key == id
        }
    }

    /** The run in ROWS that holds ID (to open it before showing the line), else null. */
    fun runOf(rows: List<FeedRow>, id: String): FeedItem.Run? =
        rows.firstNotNullOfOrNull { (it.item as? FeedItem.Run)?.takeIf { r -> r.lines.any { l -> names(l, id) } } }

    /**
     * The folded line's words after the first name: "made 27 to-dos", "marked 4 to-dos done" (the board's), "is going
     * to 4 events". [mine]: the line is mine ("You are going to …").
     */
    fun phrase(run: List<ActivityPreview>, mine: Boolean = false): String {
        val n = run.size
        val p = run.first()
        val noun = when (p.kind) {
            PreviewKind.TODO -> "to-dos"
            PreviewKind.EVENT -> "events"
            PreviewKind.MEETING -> "meetings"
            PreviewKind.PROPOSAL -> "proposals"
        }
        return when (p.verb) {
            Previews.MADE -> "made $n to-dos"
            Previews.TOOK -> "took $n to-dos"
            // to whom does not split a run: people and everybody alike
            Previews.GAVE -> "gave $n to-dos to others"
            Previews.DONE -> "marked $n to-dos done"
            Previews.COMMENTED -> "commented $n times on to-dos"
            "set up an event", "set up a meeting" -> "set up $n $noun"
            "opened a proposal" -> "opened $n proposals"
            "voted" -> "voted on $n proposals"
            "is going" -> (if (mine) "are going" else "is going") + " to $n $noun"
            "might go" -> "might go to $n $noun"
            else -> "${p.verb}: $n $noun"
        }
    }

    /** A folded run's chips: its lines' reactions added up per emoji, most first (ties: first seen); read-only. */
    data class Sum(val emoji: String, val count: Int, val mine: Boolean)

    fun sum(lists: List<List<Reaction>>): List<Sum> {
        val count = LinkedHashMap<String, Int>()
        val mine = HashSet<String>()
        for (l in lists) for (r in l) {
            count[r.emoji] = (count[r.emoji] ?: 0) + r.who.size
            if (r.mine != null) mine.add(r.emoji)
        }
        return count.entries.sortedByDescending { it.value }.map { Sum(it.key, it.value, it.key in mine) }
    }
}

/** What an activity line may show of a title (iOS parity: never `nostr:…` or a bare address as text). */
object ActivityText {
    private val MARKS = Regex("\\*\\*|__|~~|`")
    private val NOSTR = Regex("nostr:[a-z0-9]+")
    private val URL = Regex("https?://(?:www\\.)?([^/\\s?#]+)\\S*", RegexOption.IGNORE_CASE)
    private val SCHEME = Regex("https?://", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")

    /** When nothing is left (a title that was only a reference). */
    const val EMPTY = "a link"

    /**
     * TEXT with its references already named (mentions, channels): a reference it can't name is left out, a link
     * shows as its site ("https://www.example.org/x?y" → "example.org"), on one line.
     */
    fun clean(text: String): String {
        var t = MARKS.replace(text, "")
        t = NOSTR.replace(t, "")
        t = URL.replace(t) { it.groupValues[1] }
        t = SCHEME.replace(t, "")
        t = SPACES.replace(t, " ").trim()
        return t.ifEmpty { EMPTY }
    }
}

/** A title as an activity line shows it: mentions by name, references named, links as their site ([ActivityText]). */
fun World.activityTitle(raw: String): String {
    val named = References.plain(raw, ctx.domain, { m -> Bech32.npubToHex(m.removePrefix("nostr:"))?.let { "@" + displayName(it) } ?: "" }) { plainName(it) }
    return shownLine(ActivityText.clean(named))
}
