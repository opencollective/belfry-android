package sh.belfry.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * A profile's to-dos, recent activity and the channels a person is active in (UI-62 / UI-64 / UI-68,
 * Home canvas home/profile-android, profile-activity-ios; a port of the iPhone's PersonActivity.swift
 * at 23c6745). Built only from what this device already holds, so it never shows what the viewer
 * can't read: never a direct message (none are in the World's log), never a group the viewer can't
 * read (a closed or private one they're not in), never a deleted message. The person is
 * [World.realAuthor] (a printed card's claimer for the groups key's lines).
 */
data class PersonActivity(
    val id: String,
    val at: Long,
    val what: What,
    /** The group it happened in ("" = none). */
    val group: String,
    /** What a tap opens: a message's id (a reply: its root), an event's coordinate, a to-do's id. */
    val target: String?,
) {
    sealed interface What {
        /** A message or a reply in a group: its first line. */
        data class Wrote(val text: String, val reply: Boolean) : What
        data class CreatedEvent(val title: String) : What
        data class Answered(val rsvp: Rsvp, val title: String) : What
        data class CreatedTodo(val title: String) : What
        data class CompletedTodo(val title: String) : What
        data object CreatedGroup : What
    }
}

/** One of a profile's to-dos (UI-64), in the group it belongs to. */
data class PersonTodo(val group: String, val task: Task)

/** Working on now (a fresh heartbeat), on it (claimed or given), done lately (14 days, at most 5). */
data class PersonTodos(val working: List<PersonTodo> = emptyList(), val onIt: List<PersonTodo> = emptyList(), val done: List<PersonTodo> = emptyList()) {
    val isEmpty: Boolean get() = working.isEmpty() && onIt.isEmpty() && done.isEmpty()
    /** The to-dos shown here: Recent activity leaves their lines out. */
    val ids: Set<String> get() = (working + onIt + done).map { it.task.id }.toSet()
}

/** A channel the person is active in, with their latest activity there. */
data class ActiveIn(val group: String, val at: Long)

object Profiles {
    /** UI-68: 5 of each on the profile, then "View all". */
    const val SHOWN = 5
    const val DONE_LATELY_DAYS = 14
    const val DONE_LATELY_MAX = 5

    const val TODOS = "To-dos"
    const val WORKING_NOW = "Working on now"
    const val ON_IT = "On it"
    const val DONE_LATELY = "Done lately"
    const val RECENT = "Recent activity"
    const val ACTIVE_IN = "Active in"
    const val ABOUT = "About"
    fun viewAll(n: Int): String = "View all $n"
    fun activityTitle(name: String, mine: Boolean): String = if (mine) "Your activity" else "${first(name)}'s activity"
    fun channelsTitle(name: String, mine: Boolean): String = if (mine) "You are active in" else "${first(name)} is active in"
    const val NO_ACTIVITY = "Nothing here yet."
    private fun first(name: String): String = name.trim().substringBefore(' ').ifEmpty { name }

    // agents (UI-65; boards home/agent-profile-ios, -rename, -remove)
    const val YOUR_AGENT = "Your agent"
    fun agentOf(owner: String): String = "Agent of $owner"
    const val RENAME = "Rename"
    const val NAME = "Name"
    const val RENAME_HINT = "1 to 60 characters. What everyone sees for your agent here. Its description is its own: it writes it itself."
    const val NAME_LIMIT = "A name is 1 to 60 characters."
    const val REMOVE_AGENT = "Remove this agent…"
    const val REMOVE_TITLE = "Remove this agent?"
    const val REMOVE_TEXT = "It is taken out of every channel. This can't be undone."
    const val NO_DESCRIPTION = "No description yet"

    /** 1 to 60 characters once trimmed (UTF-16 units, as the belfry counts), no control characters. */
    fun nameOk(name: String): Boolean {
        val n = name.trim()
        return n.length in 1..60 && n.none { Character.isISOControl(it) || it in BIDI }
    }
    private val BIDI = setOf('‪', '‫', '‬', '‭', '‮', '⁦', '⁧', '⁨', '⁩')

    // the QR code sheet (UI-68; boards home/profile-qr-android, profile-qr-ios, profile-qr-email-ios)
    const val QR_CODE = "QR code"
    const val PROFILE_LINK = "Profile link"
    const val EMAIL = "E-mail"
    const val LINK_FOOT = "Opens this profile in the belfry's chat. Anyone with the link sees what the profile shows to them."
    const val EMAIL_FOOT = "Scanning it starts an e-mail to this address."

    // a profile link opened (UI-68)
    const val NO_ONE = "No one with that name here"
    fun noOne(username: String): String = "Nobody on this belfry goes by “$username”."
    const val LOOKUP_FAILED = "The belfry did not answer just now. Check your connection and try again."

    /** What a row of Recent activity says. ME: the profile is mine ("Going to", not "Is going to"). */
    fun line(w: World, a: PersonActivity, me: Boolean): String = when (val x = a.what) {
        is PersonActivity.What.Wrote -> oneLine(w, x.text)
        is PersonActivity.What.CreatedEvent -> "Created the event ${x.title}"
        is PersonActivity.What.Answered -> when (x.rsvp) {
            Rsvp.ACCEPTED -> (if (me) "Going to " else "Is going to ") + x.title
            Rsvp.TENTATIVE -> "Might go to " + x.title
            Rsvp.DECLINED -> "Can't go to " + x.title
        }
        is PersonActivity.What.CreatedTodo -> "Made a to-do: ${x.title}"
        is PersonActivity.What.CompletedTodo -> "Marked done: ${x.title}"
        PersonActivity.What.CreatedGroup -> "Created " + where(w, a.group)
    }

    /** Its second line: where · when (a group made: when only). */
    fun sub(w: World, a: PersonActivity, now: Long): String {
        val time = whenText(a.at, now, w.ctx.zone)
        if (a.what == PersonActivity.What.CreatedGroup || a.group.isEmpty()) return time
        return where(w, a.group) + " · " + time
    }

    /** "#garden" for a channel, its name for a group, an event's chat or a proposal's. */
    fun where(w: World, group: String): String {
        val g = w.group(group) ?: return "a group"
        if (!g.named) return "a group"
        return if (g.isPod || g.isEvent || g.isProposal) g.name else "#" + g.name
    }

    /**
     * A message's first line as the channel list's: no Markdown marks, mentions and references by
     * name (never an id as text), a link as its site only (an address can carry a key).
     */
    private val MD_DOUBLE = Regex("\\*\\*|__|~~|`")
    private val MD_STAR = Regex("(?<![\\w*])\\*(?=\\S)([^*\\n]+?)(?<=\\S)\\*(?![\\w*])")
    private val MD_UNDER = Regex("(?<![\\w_])_(?=\\S)([^_\\n]+?)(?<=\\S)_(?![\\w_])")
    private val NOSTR_URI = Regex("nostr:[a-z0-9]+")
    private val HTTP_URL = Regex("https?://([^/\\s]+)\\S*")
    private val WS_ACT = Regex("\\s+")

    fun oneLine(w: World, text: String): String {
        var t = w.plainRefs(text, "")
        t = t.replace(MD_DOUBLE, "")
        // single-mark emphasis (*very*, _very_): the word stays, the marks go
        t = t.replace(MD_STAR, "$1")
        t = t.replace(MD_UNDER, "$1")
        t = t.replace(NOSTR_URI, "")
        t = t.replace(HTTP_URL, "$1")
        t = t.replace(WS_ACT, " ").trim()
        return t.ifEmpty { "Shared a link" }
    }

    /** "Just now", "12 min ago", "2 h ago" today, "Yesterday", then "26 Nov" ("26 Nov 2025" another year). */
    fun whenText(at: Long, now: Long, zone: ZoneId): String {
        val d = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val s = now - at
        return when {
            d == today -> when {
                s < 60 -> "Just now"
                s < 3600 -> "${s / 60} min ago"
                else -> "${s / 3600} h ago"
            }
            d == today.minusDays(1) -> "Yesterday"
            d.year == today.year -> DAY.format(d)
            else -> DAY_YEAR.format(d)
        }
    }

    /** "since 47 min", "since 3 h", "since Tuesday" (this week), "since 20 Nov". */
    fun sinceText(at: Long, now: Long, zone: ZoneId): String {
        val d = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val s = (now - at).coerceAtLeast(0)
        return "since " + when {
            d == today && s < 3600 -> "${maxOf(1, s / 60)} min"
            d == today -> "${s / 3600} h"
            d == today.minusDays(1) -> "yesterday"
            d.isAfter(today.minusDays(7)) -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            d.year == today.year -> DAY.format(d)
            else -> DAY_YEAR.format(d)
        }
    }

    /** A to-do row's second line: where, then working on it · minutes / since when / when done. */
    fun todoSub(w: World, r: PersonTodo, now: Long): String {
        val t = r.task
        val where = where(w, r.group)
        return when {
            t.done -> where + (t.doneAt?.let { " · " + whenText(it, now, w.ctx.zone) } ?: "")
            w.working(t, now) -> "$where · working on it" + (w.workingSince(t)?.let { " · " + Task.stretch(now - it) } ?: "")
            else -> where + (onItSince(t)?.let { " · " + sinceText(it, now, w.ctx.zone) } ?: "")
        }
    }

    /** When the current assignee took it or was given it. */
    fun onItSince(t: Task): Long? = t.history.lastOrNull { it.what == "claim" || it.what == "assign" }?.at

    /** "Today", "Yesterday", "Earlier" (the full list's day groups, board profile-activity-all-ios). */
    fun dayGroup(at: Long, now: Long, zone: ZoneId): String {
        val d = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        return when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> "Earlier" }
    }

    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
}

/** A group this viewer may read: not a closed or private one they are not in. "" (no group) is fine. */
fun World.readableForActivity(h: String): Boolean {
    if (h.isEmpty()) return true
    val g = group(h) ?: return false
    return !(g.closed || g.isPrivate) || me in g.members
}

/**
 * PK's activity, newest first, at most LIMIT (null: all). SKIP: to-dos shown in the profile's
 * To-dos section (UI-64): their lines are left out.
 */
fun World.personActivity(pk: String, limit: Int? = null, skip: Set<String> = emptySet()): List<PersonActivity> {
    val out = ArrayList<PersonActivity>()
    val gone = deleted
    val readable = groups.filter { !Charter.hidden(it.id) && readableForActivity(it.id) }
    for (g in readable) {
        // messages (their text as edited) and replies
        for (m in messages(g.id)) {
            if (m.author != pk || m.text.isBlank() || m.id in gone) continue
            out.add(PersonActivity(m.id, m.at, PersonActivity.What.Wrote(firstLine(m.text), false), g.id, m.id))
        }
        for (e in groupEventsSorted(g.id)) {
            if (e.kind != 1111 || e.id in gone || e.content.isBlank() || realAuthor(e) != pk) continue
            val root = e.t("E")?.takeIf { it.isNotEmpty() }
            out.add(PersonActivity(e.id, e.createdAt, PersonActivity.What.Wrote(firstLine(e.content), true), g.id, root ?: e.id))
        }
        // to-dos made and marked done
        val titles = HashMap<String, String>()
        val steps = taskEventsOf(g.id).filter { it.id !in gone }
        // a to-do its author deleted (2101 `delete`) has no lines either
        val authors = steps.filter { it.kind == 2100 }.associate { it.id to it.pubkey }
        val ended = steps.filter { it.kind == 2101 && it.t("action") == "delete" && authors[it.t("e")] == it.pubkey }.mapNotNull { it.t("e") }.toSet()
        for (e in steps) {
            if (e.kind == 2100) {
                if (e.id in ended) continue
                titles[e.id] = e.content.trim()
                if (realAuthor(e) == pk && e.id !in skip && e.content.isNotBlank()) {
                    out.add(PersonActivity(e.id, e.createdAt, PersonActivity.What.CreatedTodo(e.content.trim().sliceUnits(140)), g.id, e.id))
                }
            } else if (e.kind == 2101 && e.t("action") == "done" && realAuthor(e) == pk) {
                val t = e.t("e") ?: continue
                if (t in skip) continue
                val title = titles[t] ?: continue
                out.add(PersonActivity(e.id, e.createdAt, PersonActivity.What.CompletedTodo(title.sliceUnits(140)), g.id, t))
            }
        }
        // groups started (not the town's own channels made by the belfry)
        if (g.creator == pk) out.add(PersonActivity("group:" + g.id, g.createdAt, PersonActivity.What.CreatedGroup, g.id, null))
    }
    // events made, and answered
    for (ev in calendar) {
        if (ev.remote || !readableForActivity(ev.groupId)) continue
        if (ev.creator == pk) out.add(PersonActivity(ev.ev.id, ev.ev.createdAt, PersonActivity.What.CreatedEvent(ev.title), ev.groupId, ev.coord))
        val r = ev.rsvpEvents[pk]
        val st = ev.rsvps[pk]
        if (r != null && st != null) out.add(PersonActivity(r.id, r.createdAt, PersonActivity.What.Answered(st, ev.title), ev.groupId, ev.coord))
    }
    val sorted = out.distinctBy { it.id }.sortedWith(compareByDescending<PersonActivity> { it.at }.thenBy { it.id })
    return if (limit == null) sorted else sorted.take(limit)
}

/** The groups PK is active in (any activity of [personActivity]), most recent first. */
fun World.activeIn(pk: String): List<ActiveIn> {
    val last = LinkedHashMap<String, Long>()
    for (a in personActivity(pk)) if (a.group.isNotEmpty() && group(a.group) != null && a.group !in last) last[a.group] = a.at
    return last.map { (g, at) -> ActiveIn(g, at) }
}

/** UI-64: PK's to-dos in the groups the viewer can read; everybody's too where PK is, open until PK did it (CH-118; as iOS), after the ones given to PK by name (CH-126). */
fun World.personTodos(pk: String, now: Long): PersonTodos {
    val working = ArrayList<PersonTodo>()
    val onIt = ArrayList<PersonTodo>()
    val done = ArrayList<PersonTodo>()
    val since = now - Profiles.DONE_LATELY_DAYS * 86400L
    for (g in groups) {
        if (Charter.hidden(g.id) || !readableForActivity(g.id)) continue
        val ticked = HashSet<String>()
        for (e in taskEventsOf(g.id)) if (e.kind == 2101 && e.t("action") == "done" && realAuthor(e) == pk) e.t("e")?.let(ticked::add)
        val here = inChannel(g, pk)
        for (raw in tasks(g.id)) {
            val t = raw.forMe(pk)
            val theirs = t.assignee == pk || (t.everybody && here)
            if (!t.done && theirs) {
                if (working(t, now)) working.add(PersonTodo(g.id, t)) else onIt.add(PersonTodo(g.id, t))
            } else if (t.done && (t.doneAt ?: 0) >= since && (theirs || t.id in ticked)) {
                done.add(PersonTodo(g.id, t))
            }
        }
    }
    return PersonTodos(
        working.sortedWith(compareBy<PersonTodo> { it.task.everybody }.thenByDescending { it.task.beat ?: 0 }),
        onIt.sortedWith(compareBy<PersonTodo> { it.task.everybody }.thenByDescending { Profiles.onItSince(it.task) ?: it.task.at }.thenBy { it.task.id }),
        done.sortedWith(compareBy<PersonTodo> { it.task.everybody }.thenByDescending { it.task.doneAt ?: 0 }).take(Profiles.DONE_LATELY_MAX),
    )
}

private fun firstLine(text: String): String = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.sliceUnits(140) ?: ""
