package sh.belfry.core.model

/*
 * Who is in a channel's or group's account and who may do what in it (docs/expenses.md §4, §5; the web's src/core/expensebook.ts).
 * The rules themselves are [Expenses]'; this says who is a steward here, and who acts for whom.
 */

private fun openChannel(g: Group) = !g.isPod && !g.closed && !g.isEvent && !g.isProposal

/** Somebody of this place: a group's members; in an open channel every member of the belfry (§4). */
fun World.isInExpenses(g: Group, who: String): Boolean =
    who in g.members || (openChannel(g) && if (who == me) !amGuest else who in profiles && !isGuest(who))

/** The people an expense can name here, me first, then who wrote here most lately. Never an agent (EXP-51). */
fun World.expensePeople(g: Group): List<String> {
    val wrote = messages(g.id).asReversed().asSequence().map { it.pubkey }.distinct().take(50).toList()
    val all = LinkedHashSet<String>().apply { add(me); addAll(wrote); addAll(g.members.sortedBy { displayName(it).lowercase() }); if (openChannel(g)) addAll(profiles.keys.sortedBy { displayName(it).lowercase() }) }
    return all.filter { isInExpenses(g, it) && (it == me || !isAgent(it)) }
}

/** One person as the keys that act for them: a key, and its person's when it is an agent's (§5, "One's own repayment"). */
private fun World.whose(k: String): Set<String> = setOfNotNull(k, agentOwner(k))
private fun World.mineOf(x: Expenses.Expense): Set<String> = whose(me) + if (agentOwner(x.author) == me) setOf(x.author) else emptySet()

private fun World.canWriteExpenses(g: Group): Boolean = !g.archived && me !in readingOnly && isInExpenses(g, me)
/** I run this place. */
private fun World.runsExpenses(g: Group): Boolean = runs(g) || (!(g.closed && !g.isEvent) && groupRole(g.id, me) == GroupRole.ADMIN)

/** I may add, change and remove here. */
fun World.mayAddExpense(g: Group): Boolean = canWriteExpenses(g) && Expenses.mayAdd(g.expenses, runsExpenses(g))
/** Settle is offered on this payment: to who pays and who is paid, a steward or not. */
fun World.maySettleExpense(g: Group, p: Expenses.Payment): Boolean = canWriteExpenses(g) && Expenses.maySettle(g.expenses, p.from, p.to, whose(me))
/** Changing X, removing it or putting it back is offered. */
fun World.mayChangeExpense(g: Group, x: Expenses.Expense): Boolean = canWriteExpenses(g) && Expenses.mayChange(g.expenses, runsExpenses(g), x, mineOf(x))
fun World.mayBecomeExpense(g: Group, x: Expenses.Expense, d: Expenses.Draft): Boolean = canWriteExpenses(g) && Expenses.mayBecome(g.expenses, runsExpenses(g), x, d, mineOf(x))
/** I may turn expenses on or off here. */
fun World.maySetExpenses(g: Group, offered: Boolean): Boolean = runsExpenses(g) && !g.archived && (offered || g.expenses?.on == true)

/**
 * EXP-35: added while only stewards could, by somebody who isn't one (nor the agent of one): it counts, marked, unless it is their
 * own repayment. By the setting that stood when it was added; whoever is a steward now is left alone (known limit: one who was a
 * steward then and isn't now gets the mark).
 */
fun World.expenseNotBySteward(g: Group, x: Expenses.Expense): Boolean {
    val then = expensesAt(g.id, x.at)
    val author = whose(x.author)
    return Expenses.isMarked(then, author.any { it in g.admins || it in g.ownStewards || it in ctx.communityAdmins }, x, author)
}

/** What counts here now. */
fun World.countedExpenses(groupId: String): List<Expenses.Expense> = expenses(groupId).filter { !it.now.removed }
