package sh.belfry.core.model

import sh.belfry.core.nostr.Event

// E-mails in a shared inbox assigned like to-dos (CH-92; canvas one-shape/mail-assign-list, -thread,
// -thread-taken, -picker, -swipe-me, -swipe-else). Nothing new on the wire: who has a thread is the
// latest `belfry/inbox` label `assigned` (kind 1985, `e` = the thread's root, `p` = who has it, no
// `p` = nobody), written by `Actions.assignCard` (SPEC 19.6 / 19.33). There is no Claim button any
// more: Assign to me / Assign to…, Take it over / Reassign…, Unassign; a list row swipes.

/** Who has a thread, since when, and who gave it to them (the latest `assigned` label). */
data class MailHolder(
    /** Who has it; null = nobody. */
    val who: String?,
    /** When the latest `assigned` label was made; null = never assigned. */
    val since: Long?,
    /** Who wrote that label (the real author: a card claimer's `by` counts). */
    val by: String?,
)

/** Every word of the assignment (the boards' English). */
object MailAssignText {
    const val WHO_HAS_IT = "Who has it"
    const val NOBODY = "Nobody has it yet"
    const val NOBODY_SHORT = "Nobody yet"
    const val NOBODY_HINT = "Take it, or ask someone"
    const val YOU_HAVE_IT = "You have it"
    const val ASSIGN_ME = "Assign to me"
    const val ASSIGN_TO = "Assign to…"
    const val TAKE_OVER = "Take it over"
    const val REASSIGN = "Reassign…"
    const val UNASSIGN = "Unassign"
    const val ASSIGNING = "Assigning…"
    const val PICKER_TITLE = "Assign to"
    const val ME = "Me"
    const val AGENT = "Agent"
    const val HAS_IT_NOW = "Has it now"
    /** The swipe on a list row: a little = me, further = the people list. */
    const val SWIPE_ME = "Me"
    const val SWIPE_ELSE = "Someone else…"
    const val FAILED = "That did not work. Try again."

    /** A list row's line: "You have it", "Ana Silva has it", "Nobody has it yet". */
    fun rowLine(holder: String?, me: String, name: (String) -> String): String = when (holder) {
        null -> NOBODY
        me -> YOU_HAVE_IT
        else -> name(holder) + " has it"
    }

    /** Under the holder's name: "Has it since 9:20 AM · assigned by Lina" (nothing about who when they took it themselves). */
    fun sinceLine(h: MailHolder, me: String, time: (Long) -> String, name: (String) -> String): String? {
        val who = h.who ?: return null
        val at = h.since?.let { "Has it since " + time(it) } ?: return null
        val by = h.by ?: return at
        if (by == who) return at
        return "$at · assigned by " + if (by == me) "you" else name(by)
    }

    /** The people list's search field: "Search people in #contact". */
    fun searchHint(channel: String?): String = if (channel.isNullOrEmpty()) "Search people" else "Search people in #$channel"

    /** "Has 1 e-mail here" / "Has 2 e-mails here"; null for none. */
    fun countLine(n: Int): String? = when {
        n <= 0 -> null
        n == 1 -> "Has 1 e-mail here"
        else -> "Has $n e-mails here"
    }

    /** An `assigned` label as the thread's activity line, after the author's name: "assigned it to Ana", "took it", "unassigned it". */
    fun labelWords(by: String, p: String?, me: String, name: (String) -> String): String = when {
        p == null -> "unassigned it"
        p == by -> "took it"
        else -> "assigned it to " + if (p == me) "you" else name(p)
    }
}

object MailAssign {
    /** The `belfry/inbox` value of a label, or null. */
    fun labelOf(e: Event): String? = e.tags.firstOrNull { it.size >= 3 && it[0] == "l" && it[2] == World.INBOX_NS }?.get(1)

    /** The latest `assigned` label of [labels] by time, then id (the order `MailInbox.state` walks). */
    fun latest(labels: List<Event>): Event? =
        labels.filter { labelOf(it) == "assigned" }.maxWithOrNull(compareBy<Event> { it.createdAt }.thenBy { it.id })

    /** Who a label gives the thread to (null = nobody). */
    fun holderOf(label: Event): String? = label.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)?.takeIf { it.isNotEmpty() }

    /**
     * [people] narrowed by [query] (any word of the name, case and accents as typed: a plain
     * case-insensitive substring), keeping their order. Me stays when the query is in "me" too.
     */
    fun search(people: List<String>, query: String, me: String, name: (String) -> String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return people
        return people.filter { pk ->
            name(pk).contains(q, ignoreCase = true) || (pk == me && MailAssignText.ME.contains(q, ignoreCase = true))
        }
    }
}

/** Who has [t] now, since when, by whom. */
fun World.mailHolder(t: InboxThread): MailHolder {
    val l = MailAssign.latest(t.labels) ?: return MailHolder(t.state.assignee, null, null)
    // the state's walk and the latest label agree on who; the label adds when and by whom
    return MailHolder(t.state.assignee, l.createdAt, realAuthor(l))
}

/**
 * Who an e-mail of [groupId] can go to: me first, then the channel's people and agents (as for to-dos),
 * never the belfry's groups key (the bridge posts the e-mails with it, so it counts among the channel's people).
 */
fun World.mailAssignees(groupId: String): List<String> = todoAssignees(groupId).filter { it != ctx.groupsKey }

/** How many threads of [groupId] that are not closed [pubkey] has. */
fun World.mailsOn(groupId: String, pubkey: String): Int =
    mailThreads(groupId).shown.count { it.state.assignee == pubkey && it.state.status != CardStatus.CLOSED }
