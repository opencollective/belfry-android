package sh.belfry.core.model

import sh.belfry.core.nostr.Event

/** Expenses of a private conversation (docs/expenses.md §3, §5): its records, its switch, each time it was set (oldest first), what isn't out yet. */
data class ConvExpenses(val records: List<Expenses.Expense>, val setting: Expenses.Setting?, val switches: List<Pair<Event, Expenses.Setting>>, val waiting: Set<String>)

/**
 * Where an account is kept: a channel or [group], or a private conversation (`n:…`, [people] = everybody of it). Who is in it and who
 * may do what (docs/expenses.md §4, §5; the web's src/core/expensebook.ts); the rules themselves are [Expenses]'.
 */
class ExpensePlace(
    val world: World, val id: String, val name: String, val group: Group?, private val people: List<String>?,
    val setting: Expenses.Setting?, /** Removed ones too, newest day first. */ val records: List<Expenses.Expense>, private val sending: Set<String> = emptySet(),
) {
    private val me = world.me
    /** What counts here now. */
    val counted: List<Expenses.Expense> get() = records.filter { !it.now.removed }
    val unit: String get() = setting?.unit ?: records.firstOrNull()?.now?.unit ?: "eur"
    /** There is something to open: they are on, or an account is left from when they were. */
    val any: Boolean get() = setting?.on == true || records.isNotEmpty()
    fun record(id: String): Expenses.Expense? = records.firstOrNull { it.id == id }

    private val open = group != null && !group.isPod && !group.closed && !group.isEvent && !group.isProposal
    /** Somebody of this place: a group's members; in an open channel every member of the belfry (§4). */
    fun isHere(who: String): Boolean = if (group == null) who in people.orEmpty()
        else who in group.members || (open && if (who == me) !world.amGuest else who in world.profiles && !world.isGuest(who))
    /** Everybody of it, agents too, in a private conversation. */
    val everyone: List<String> get() = people ?: group?.members.orEmpty().toList()
    /** The people an expense can name here, me first, then who wrote here most lately. Never an agent (EXP-51). */
    val everybody: List<String> by lazy {
        fun named(l: Collection<String>) = l.sortedBy { world.displayName(it).lowercase() }
        val all = LinkedHashSet<String>().apply {
            add(me)
            if (group == null) addAll(people.orEmpty())
            else { addAll(world.messages(group.id).asReversed().asSequence().map { it.pubkey }.distinct().take(50)); addAll(named(group.members)); if (open) addAll(named(world.profiles.keys)) }
        }
        all.filter { isHere(it) && (it == me || !world.isAgent(it)) }
    }
    /** The faces to tap; [large]: there are others, Find has them, and "everyone" is never meant by itself. */
    val faces: List<String> get() = everybody.take(FACES)
    val large: Boolean get() = open || (group != null && everybody.size > FACES)

    /** One person as the keys that act for them: a key, and its person's when it is an agent's (§5, "One's own repayment"). */
    private fun whose(k: String): Set<String> = setOfNotNull(k, world.agentOwner(k))
    private fun mineOf(x: Expenses.Expense): Set<String> = whose(me) + if (world.agentOwner(x.author) == me) setOf(x.author) else emptySet()
    private val canWrite = group == null || (!group.archived && me !in world.readingOnly && isHere(me))
    /** I run this place (a private conversation has no stewards: everybody of it may). */
    private val steward = group == null || world.runs(group) || (!(group.closed && !group.isEvent) && world.groupRole(group.id, me) == GroupRole.ADMIN)

    /** I may add, change and remove here. */
    val mayAdd: Boolean = canWrite && Expenses.mayAdd(setting, steward)
    /** Settle is offered on this payment: to who pays and who is paid, a steward or not. */
    fun maySettle(p: Expenses.Payment): Boolean = canWrite && Expenses.maySettle(setting, p.from, p.to, whose(me))
    /** Changing X, removing it or putting it back is offered. */
    fun mayChange(x: Expenses.Expense): Boolean = canWrite && Expenses.mayChange(setting, steward, x, mineOf(x))
    fun mayBecome(x: Expenses.Expense, d: Expenses.Draft): Boolean = canWrite && Expenses.mayBecome(setting, steward, x, d, mineOf(x))
    /** I may turn expenses on or off here. */
    fun maySet(offered: Boolean): Boolean = steward && canWrite && (offered || setting?.on == true)

    /**
     * EXP-35: added while only stewards could, by somebody who isn't one (nor the agent of one): it counts, marked, unless it is their
     * own repayment. By the setting that stood when it was added; whoever is a steward now is left alone (known limit: one who was a
     * steward then and isn't now gets the mark).
     */
    fun notBySteward(x: Expenses.Expense): Boolean {
        val g = group ?: return false
        val author = whose(x.author)
        return Expenses.isMarked(world.expensesAt(g.id, x.at), author.any { it in g.admins || it in g.ownStewards || it in world.ctx.communityAdmins }, x, author)
    }

    /** One of mine (a record or a version of one) that isn't out yet, or was refused; null once it is out. */
    fun waits(id: String): String? = if (group == null) WAITING.takeIf { id in sending }
        else world.pending(id)?.let { if (it.status == sh.belfry.core.outbox.OutboxStatus.FAILED) NOT_SENT else WAITING }

    companion object {
        const val FACES = 12
        const val NOT_SENT = "Not sent"
        const val WAITING = "Waiting to be sent"
        /** What stands in the conversation: a record as its card (one removed: a line), each change of it a line; a private one's switch too. */
        fun feed(records: List<Expenses.Expense>, switches: List<Pair<Event, Expenses.Setting>> = emptyList()): List<FeedItem> {
            val out = ArrayList<FeedItem>()
            for (x in records) {
                out += if (x.now.removed) FeedItem.MoneyLine(x, null, x.versions.first()) else FeedItem.Money(x)
                x.versions.zipWithNext { a, b -> if (Expenses.changed(a, b).isNotEmpty()) out += FeedItem.MoneyLine(x, a, b) }
            }
            var was: Expenses.Setting? = null
            for ((e, s) in switches) {
                val before = was
                was = s
                val words = if (s.on != (before?.on == true)) (if (s.on) "turned on expenses" else if (before != null) "turned off expenses" else null)
                    else if (s.on && before != null && s.unit != before.unit) "set the currency of expenses to ${s.unit.uppercase()}" else null
                if (words != null) out += FeedItem.MoneySwitch(e.id, e.pubkey, e.createdAt, words, s.unit)
            }
            return out
        }
        /** An account's place is a conversation (its id), not a channel or group. */
        fun isConv(id: String): Boolean = id.startsWith("n:")
        fun of(w: World, g: Group) = ExpensePlace(w, g.id, g.name, g, null, g.expenses, w.expenses(g.id))
        /** Null: not a conversation with other people. */
        fun of(w: World, conv: String, name: String, x: ConvExpenses?): ExpensePlace? =
            ConvTodos.people(conv, w.me)?.let { ExpensePlace(w, conv, name, null, it, x?.setting, x?.records.orEmpty(), x?.waiting.orEmpty()) }
    }
}

fun World.expensePlace(groupId: String): ExpensePlace? = group(groupId)?.let { ExpensePlace.of(this, it) }
