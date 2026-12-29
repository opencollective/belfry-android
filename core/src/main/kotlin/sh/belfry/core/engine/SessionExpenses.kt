package sh.belfry.core.engine

import sh.belfry.core.model.Draft
import sh.belfry.core.model.ExpensePlace
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.Mentions
import sh.belfry.core.outbox.Target

/*
 * Writing expenses (docs/expenses.md §2, §3, §5): through the outbox, on this device at once. One that isn't out yet
 * has no id others could know, so it can only be taken back; changing it waits until it is out (a known limit, said to the person).
 */

const val EXPENSE_BEING_SENT = "This one is still being sent. Try again when it is out."
private const val AHEAD = "It was last changed on a device whose clock is ahead. Try again in a few minutes."

/** What changes the thing dated LAST has to be dated after it, and never more than 300 s ahead of when it is sent (§2). */
private fun Session.notAhead(last: Long) { if (last + 1 > now() + Expenses.AHEAD_MAX - 20) throw ActionException("ahead", AHEAD) }

/** PLACE: a channel or group, or a private conversation (`n:…`). */
private fun Session.convExpenses(place: String) = dms.value.expenses[place]

suspend fun Session.addExpense(place: String, d: Expenses.Draft, files: List<NewAttachment> = emptyList()) {
    if (ExpensePlace.isConv(place)) { sendConvMoney(place, Expenses.RECORD, d.title, Expenses.versionTags(d), files); return }
    send(Draft(Target.GROUPS, Expenses.RECORD, d.title.trim(), listOf(listOf("h", place)) + Expenses.versionTags(d)), files)
}

/** The whole new version D of X (a removal and a restore too). */
suspend fun Session.changeExpense(place: String, x: Expenses.Expense, d: Expenses.Draft, files: List<NewAttachment> = emptyList()) {
    val version = listOf(listOf("e", x.id), listOf("k", Expenses.RECORD.toString())) + Expenses.versionTags(d)
    if (ExpensePlace.isConv(place)) {
        // one with photos still in the outbox has no id others could know; once written it has, sent or not
        if (outboxItem(x.id) != null) { if (d.removed) discard(x.id) else throw ActionException("being_sent", EXPENSE_BEING_SENT); return }
        notAhead(x.now.at)
        sendConvMoney(place, Expenses.EDIT, d.title, version, files)
        return
    }
    val waiting = world.value.pending(x.id)
    if (waiting != null) {
        if (d.removed && waiting.tries == 0 && waiting.signedOnce == null) { discard(x.id); return }
        throw ActionException("being_sent", EXPENSE_BEING_SENT)
    }
    notAhead(x.now.at)
    send(Draft(Target.GROUPS, Expenses.EDIT, d.title.trim(), listOf(listOf("h", place)) + version, notBefore = Expenses.editAt(now(), x)), files)
}

suspend fun Session.removeExpense(place: String, x: Expenses.Expense) = changeExpense(place, x, Expenses.draftOf(x.now).copy(removed = true))
suspend fun Session.restoreExpense(place: String, x: Expenses.Expense) = changeExpense(place, x, Expenses.draftOf(x.now))

/** A comment, as on a to-do (CH-101). */
suspend fun Session.commentExpense(place: String, x: Expenses.Expense, text: String, files: List<NewAttachment> = emptyList(), picked: List<Pair<String, String>> = emptyList()) {
    if (world.value.pending(x.id) != null || outboxItem(x.id) != null) throw ActionException("being_sent", EXPENSE_BEING_SENT)
    val t = Mentions.substitute(text, picked).trim().take(2000)
    val on = listOf(listOf("e", x.id), listOf("k", Expenses.RECORD.toString()))
    if (ExpensePlace.isConv(place)) sendConvMoney(place, Expenses.COMMENT, t, on, files)
    else send(Draft(Target.GROUPS, Expenses.COMMENT, t, listOf(listOf("h", place)) + on + Mentions.tags(t)), files)
}

/** WHO: `stewards`, `everyone` or `off`. A private conversation's switch counts at once, for everybody there. */
suspend fun Session.setExpenses(place: String, who: String, unit: String) {
    if (ExpensePlace.isConv(place)) {
        notAhead(convExpenses(place)?.switches?.lastOrNull()?.first?.createdAt ?: 0)
        sendConvMoney(place, Expenses.SETTING, "", listOf(listOf("d", Expenses.SETTING_D), listOf("expenses", if (who == "off") "off" else "everyone", unit)), emptyList())
        return
    }
    members.saveGroupMeta(world.value.group(place) ?: return, expenses = listOf("expenses", who, unit))
}
