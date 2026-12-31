package sh.belfry.core.model

import java.time.Instant
import java.time.LocalDate

// What Home, Calendar and Groups read (SPEC 19.31; iOS AppModel+Home.swift): my to-dos across
// channels, the events coming up and their state in words, a guest's last day.

/** A to-do and the channel or group it is in. */
data class TodoRef(val group: String, val task: Task)

/** Calendar's lists (members: mine, invited, discover; guests: public events). */
enum class CalendarList(val title: String) { MINE("My calendar"), INVITED("Invited"), DISCOVER("Discover"), PUBLIC("Public events") }

/** To-dos in the channels and groups I'm in: on me first (by name, then everybody's until I did it: CH-118, CH-126), then open ones nobody took. */
fun World.myTodos(): Pair<List<TodoRef>, List<TodoRef>> {
    val onMe = ArrayList<TodoRef>()
    val open = ArrayList<TodoRef>()
    for (g in groups) {
        if (Charter.hidden(g.id) || !inChannel(g, me)) continue
        for (raw in tasks(g.id)) {
            val t = raw.forMe(me)
            if (t.done) continue
            if (t.assignee == me || t.everybody) onMe.add(TodoRef(g.id, t)) else if (t.assignee == null) open.add(TodoRef(g.id, t))
        }
    }
    return onMe.sortedBy { it.task.everybody } to open
}

/** Since when T is mine: when it was given to me or I took it; everybody's, since it was made. The latest come first (UI-130). */
fun World.mineSince(t: Task): Long = maxOf(t.at, if (t.assignee != me) 0 else t.history.lastOrNull { (it.what == "claim" && it.who == me) || (it.what == "assign" && it.to == me) }?.at ?: 0)

/** To-dos for you's "Done today" (CH-104): the ones on me or ticked off by me, done since my midnight, newest first; everybody's after the others (CH-126). */
fun World.myDoneToday(now: Long): List<TodoRef> {
    val out = ArrayList<TodoRef>()
    for (g in groups) {
        if (Charter.hidden(g.id) || !inChannel(g, me)) continue
        for (raw in tasks(g.id)) {
            val t = raw.forMe(me)
            if (!t.done || !DoneToday.keeps(t.doneAt, now, ctx.zone)) continue
            if (t.everybody || t.assignee == me || t.history.lastOrNull { it.what == "done" }?.who == me) out.add(TodoRef(g.id, t))
        }
    }
    return out.sortedWith(compareBy<TodoRef> { it.task.everybody }.thenByDescending { it.task.doneAt })
}

fun World.isMine(e: CalEvent): Boolean {
    if (me in e.hosts) return true
    return when (myState(e)) {
        MyState.HOST, MyState.TICKET, MyState.MAYBE, MyState.APPLIED, MyState.WAITLIST -> true
        else -> myRsvp(e) == Rsvp.ACCEPTED || myRsvp(e) == Rsvp.TENTATIVE
    }
}

/** A meeting I was asked to and haven't answered. */
fun World.isInvited(e: CalEvent): Boolean = me in e.invited && myRsvp(e) == null && !isMine(e)

/**
 * Who invited me to E and when (Invited's rows, events/cohost-list): the oldest version of it that names me `invited`, by its
 * signer; else the event's own (its maker, its created_at).
 */
fun World.invitedBy(e: CalEvent): Pair<String, Long> {
    val v = e.versions.sortedBy { it.createdAt }.firstOrNull { ev -> ev.tags.any { it.size >= 4 && it[0] == "p" && it[1] == me && it[3] == "invited" } }
    return if (v != null) v.pubkey to v.createdAt else e.creator to e.ev.createdAt
}

/** Calendar's Invited filter: what counts as new until Invited is opened (co-host invitations and event invitations together). */
object InvitedNew {
    fun cohostKey(p: PendingCohost) = "c:" + p.id
    fun eventKey(e: CalEvent) = "e:" + e.coord
    fun keys(cohost: List<PendingCohost>, events: List<CalEvent>): List<String> = cohost.map(::cohostKey) + events.map(::eventKey)
    fun count(cohost: List<PendingCohost>, events: List<CalEvent>, seen: Set<String>): Int = keys(cohost, events).count { it !in seen }
}

/** Events I'm part of (or invited to) in the next 7 days. */
fun World.comingUp(now: Long): List<CalEvent> {
    val until = dayOf(now).atStartOfDay(ctx.zone).toEpochSecond() + 8 * 86400
    return eventsIn(EventsTab.UPCOMING, now).filter { it.start < until && it.status != EventStatus.CANCELLED && (isMine(it) || isInvited(it)) }
}

/** One of Calendar's lists. PUBLIC_REMOTE: the belfry's public events a guest can't read from the relay. */
/** [since]: what was over by then is left out (now; an earlier day: what was on then too, EV-121). */
fun World.calendarList(list: CalendarList, now: Long, publicRemote: List<CalEvent> = emptyList(), since: Long = now): List<CalEvent> {
    val all = eventsIn(EventsTab.UPCOMING, since).filter { it.status != EventStatus.CANCELLED || isMine(it) }
    return when (list) {
        CalendarList.MINE -> all.filter { isMine(it) }
        CalendarList.INVITED -> all.filter { isInvited(it) }
        CalendarList.DISCOVER -> all.filter { !isMine(it) && !isInvited(it) }
        CalendarList.PUBLIC -> {
            val mineIds = groups.filter { me in it.members || me in it.reading }.map { it.id }.toSet()
            val local = all.filter { e -> e.visibility == Visibility.PUBLIC || e.channels.any { it in mineIds } }
            val known = local.map { it.coord }.toSet()
            (local + publicRemote.filter { it.coord !in known && !isPast(it, since) && it.status != EventStatus.CANCELLED }).sortedBy { it.start }
        }
    }
}

/** An event's state in words (no buttons on rows): "you host · check-in today", "going", "invited · not answered yet". */
fun World.eventStatus(e: CalEvent, now: Long): String {
    if (e.status == EventStatus.CANCELLED) return "cancelled"
    val today = dayOf(e.start) == dayOf(now)
    if (me in e.hosts) return if (today && e.isNew && !e.meeting) "you host · check-in today" else "you host"
    when (myState(e)) {
        MyState.TICKET -> return "going"
        MyState.MAYBE -> return "maybe"
        MyState.APPLIED -> return "applied"
        MyState.WAITLIST -> return "on the waitlist"
        MyState.CANT -> return "can't go"
        MyState.DECLINED -> return "not this time"
        else -> {}
    }
    myRsvp(e)?.let { return it.label.lowercase() }
    if (isInvited(e)) return "invited · not answered yet"
    if (e.visibility == Visibility.PUBLIC) return "open to all"
    val going = e.goingKeys.size
    return if (going > 0) "$going going" else "not answered yet"
}

/** A guest's last day (the `guest` tag of the newest 9000 that let me in), null if unknown. */
fun World.guestUntil(): LocalDate? {
    val s = all.filter { it.kind == 9000 && it.t("p") == me && (it.t("guest") ?: "").length == 10 }.maxWithOrNull(World.BY_TIME)?.t("guest") ?: return null
    return try { LocalDate.parse(s) } catch (e: Exception) { null }
}

/** Under Town's title, for the guest alone (never a member, never a badge for others): "Guest · 7 days left", "Guest · last day"; the end not known: "Guest". */
fun World.guestLine(now: Long): String? = if (!amGuest) null else guestWords(guestUntil()?.let { java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochSecond(now).atZone(ctx.zone).toLocalDate(), it) })

/** [days] until the last day; null or past: only "Guest". */
fun guestWords(days: Long?): String = PlaceNames.GUEST + when { days == null || days < 0 -> ""; days == 0L -> " · last day"; days == 1L -> " · 1 day left"; else -> " · $days days left" }

/** The channels a guest was let into. */
fun World.guestChannels(): List<Group> = groups.filter { (me in it.members || me in it.reading) && !it.isEvent && !Charter.hidden(it.id) }

/** Members of the belfry (the Townsquare's people, guests and agents left out). */
fun World.memberKeys(): Set<String> = (group("general")?.members ?: emptySet()).filter { !isGuest(it) && !isAgent(it) && it !in removedSilent }.toSet()

/**
 * A new member's first minutes (web welcomeDue): shown once on a device that saw the account's
 * guest become a member, when a charter exists and the person never ticked an agreement, not to an
 * agent or a steward.
 */
fun World.welcomeDue(sawGuest: Boolean): Boolean =
    sawGuest && !maybeGuest && !isAgent(me) && !isCommunityAdmin && charter().isNotEmpty() && !everTickedCharter()

/**
 * CH-120 (as iOS TownDrawer, Xavier 2026-12-20 "the list was too long"): a menu section shows its first [LIMIT] rows, those with
 * something new and the open one first, then "Show more"; opened, all of them in their order and "Show fewer".
 */
object MenuFold {
    const val LIMIT = 5
    const val MORE = "Show more"
    const val FEWER = "Show fewer"

    /** The rows shown of IDS (in their order); HOT = new or open. ALL: opened. */
    fun <T> shown(ids: List<T>, all: Boolean, hot: (T) -> Boolean): List<T> {
        if (all || ids.size <= LIMIT) return ids
        val keep = (ids.filter(hot) + ids.filterNot(hot)).take(LIMIT).toSet()
        return ids.filter { it in keep }
    }

    /** What the row under the section says: null = none (all fit). */
    fun more(total: Int, all: Boolean): String? = if (total <= LIMIT) null else if (all) FEWER else MORE
}
