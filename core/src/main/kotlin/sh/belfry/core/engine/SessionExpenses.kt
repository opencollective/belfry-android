package sh.belfry.core.engine

import sh.belfry.core.model.Draft
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.Mentions
import sh.belfry.core.outbox.Target

/*
 * Writing expenses of a channel or group (docs/expenses.md §2, §5): through the outbox, on this device at once. One that isn't out yet
 * has no id others could know, so it can only be taken back; changing it waits until it is out (a known limit, said to the person).
 */

const val EXPENSE_BEING_SENT = "This one is still being sent. Try again when it is out."
private const val AHEAD = "It was last changed on a device whose clock is ahead. Try again in a few minutes."

/** What changes the thing dated LAST has to be dated after it, and never more than 300 s ahead of when it is sent (§2). */
private fun Session.notAhead(last: Long) { if (last + 1 > now() + Expenses.AHEAD_MAX - 20) throw ActionException("ahead", AHEAD) }

suspend fun Session.addExpense(groupId: String, d: Expenses.Draft, files: List<NewAttachment> = emptyList()): String =
    send(Draft(Target.GROUPS, Expenses.RECORD, d.title.trim(), listOf(listOf("h", groupId)) + Expenses.versionTags(d)), files)

/** The whole new version D of X (a removal and a restore too). */
suspend fun Session.changeExpense(groupId: String, x: Expenses.Expense, d: Expenses.Draft, files: List<NewAttachment> = emptyList()) {
    val waiting = world.value.pending(x.id)
    if (waiting != null) {
        if (d.removed && waiting.tries == 0 && waiting.signedOnce == null) { discard(x.id); return }
        throw ActionException("being_sent", EXPENSE_BEING_SENT)
    }
    notAhead(x.now.at)
    val tags = listOf(listOf("h", groupId), listOf("e", x.id), listOf("k", Expenses.RECORD.toString())) + Expenses.versionTags(d)
    send(Draft(Target.GROUPS, Expenses.EDIT, d.title.trim(), tags, notBefore = Expenses.editAt(now(), x)), files)
}

suspend fun Session.removeExpense(groupId: String, x: Expenses.Expense) = changeExpense(groupId, x, Expenses.draftOf(x.now).copy(removed = true))
suspend fun Session.restoreExpense(groupId: String, x: Expenses.Expense) = changeExpense(groupId, x, Expenses.draftOf(x.now))

/** A comment, as on a to-do (CH-101). */
suspend fun Session.commentExpense(groupId: String, x: Expenses.Expense, text: String, files: List<NewAttachment> = emptyList(), picked: List<Pair<String, String>> = emptyList()) {
    if (world.value.pending(x.id) != null) throw ActionException("being_sent", EXPENSE_BEING_SENT)
    val t = Mentions.substitute(text, picked).trim().take(2000)
    send(Draft(Target.GROUPS, Expenses.COMMENT, t, listOf(listOf("h", groupId), listOf("e", x.id), listOf("k", Expenses.RECORD.toString())) + Mentions.tags(t)), files)
}

/** WHO: `stewards`, `everyone` or `off`. */
suspend fun Session.setExpenses(groupId: String, who: String, unit: String) {
    val g = world.value.group(groupId) ?: return
    members.saveGroupMeta(g, expenses = listOf("expenses", who, unit))
}
