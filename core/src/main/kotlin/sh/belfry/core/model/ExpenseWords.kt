package sh.belfry.core.model

import java.text.NumberFormat
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

/**
 * The words and numbers of expenses (docs/expenses.md §1, §7; the web's src/ui/expensewords.ts): amounts in the reader's own way of
 * writing, typed amounts read without guessing.
 */
object ExpenseWords {
    const val MOVES = "Belfry keeps the record; it moves no money."
    const val NOT_BY = "Added by someone who isn’t a steward"

    private fun decimals(unit: String) = Expenses.UNITS[unit] ?: 2
    private fun currency(unit: String): Currency? = try { Currency.getInstance(unit.uppercase()) } catch (e: IllegalArgumentException) { null }
    private fun number(unit: String, f: NumberFormat) = f.apply { minimumFractionDigits = decimals(unit); maximumFractionDigits = decimals(unit) }
    private fun value(n: Long, unit: String) = java.math.BigDecimal.valueOf(n, decimals(unit))

    /** 4250 eur → "€42.50" ("42,50 €" for who reads that way). */
    fun money(n: Long, unit: String, locale: Locale = Locale.getDefault()): String {
        val c = currency(unit) ?: return unit.uppercase() + " " + number(unit, NumberFormat.getNumberInstance(locale)).format(value(n, unit))
        return number(unit, NumberFormat.getCurrencyInstance(locale).apply { currency = c }).format(value(n, unit))
    }
    /** The currency's own sign, or its code when it has no short one (EXP-5). */
    fun sign(unit: String): String = (if (unit == "eur") "€" else currency(unit)?.getSymbol(Locale.US)).orEmpty().takeIf { it.isNotEmpty() && it.length <= 2 } ?: unit.uppercase()
    fun currencyName(unit: String, locale: Locale = Locale.ENGLISH): String = currency(unit)?.getDisplayName(locale) ?: unit.uppercase()
    /** "42.50", as a field shows it, in this reader's decimals. */
    fun plain(n: Long, unit: String, locale: Locale = Locale.getDefault()): String = number(unit, NumberFormat.getNumberInstance(locale)).apply { isGroupingUsed = false }.format(value(n, unit))

    private val TYPED = Regex("([0-9]{1,3}(?:([.,])[0-9]{3})(?:\\2[0-9]{3})*|[0-9]+)(?:([.,])([0-9]*))?")
    /**
     * What somebody typed, in the smallest unit; null when it is not one clear amount. Never a guess: "1.250" of a currency with cents
     * can mean two things, so it is refused (1250 and 1.250,00 are clear).
     */
    fun readAmount(text: String, unit: String): Long? {
        val d = decimals(unit)
        val m = TYPED.matchEntire(text.filterNot { it.isWhitespace() || it == '\'' || it == '’' || it == ' ' || it == ' ' }) ?: return null
        val (whole, group, point, cents) = m.destructured
        if (group.isNotEmpty() && (point == group || (point.isEmpty() && d > 0))) return null
        if (cents.length > d || (point.isNotEmpty() && d == 0)) return null
        val digits = whole.filter { it in '0'..'9' } + cents.padEnd(d, '0')
        return digits.takeIf { it.length <= 18 }?.toLong()?.takeIf { it in 1..999_999_999_999 }
    }
    fun amountHint(unit: String): String = "Write the amount as ${plain(125_000, unit)}"
    /** Left as typed, an amount gets its currency's own decimals; what isn't one stays as it is. */
    fun tidy(text: String, unit: String): String = readAmount(text, unit)?.let { plain(it, unit) } ?: text

    /** What a place's currency starts as: this device's region. */
    fun deviceCurrency(locale: Locale = Locale.getDefault()): String =
        try { Currency.getInstance(locale)?.currencyCode?.lowercase()?.takeIf { it in Expenses.UNITS } } catch (e: Exception) { null } ?: "eur"

    private fun pictograph(c: Int) = c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF || c in 0x25A0..0x25FF
    /** A title's own emoji at its start, and the rest. */
    fun leadEmoji(title: String): Pair<String, String> {
        val cp = title.codePoints().toArray()
        fun flag(i: Int) = i < cp.size && cp[i] in 0x1F1E6..0x1F1FF
        var n = 0
        if (flag(0) && flag(1)) n = 2
        else if (cp.isNotEmpty() && pictograph(cp[0])) {
            n = 1
            while (n < cp.size) n += if (cp[n] == 0xFE0F || cp[n] in 0x1F3FB..0x1F3FF) 1 else if (cp[n] == 0x200D && n + 1 < cp.size && pictograph(cp[n + 1])) 2 else break
        }
        return String(cp, 0, n) to String(cp, n, cp.size - n).let { if (n > 0) it.trimStart() else it }
    }

    fun kind(t: Expenses.Type): String = when (t) { Expenses.Type.EXPENSE -> "Expense"; Expenses.Type.INCOME -> "Income"; Expenses.Type.TRANSFER -> "Transaction" }
    fun split(s: Expenses.Split): String = when (s) { Expenses.Split.EQUAL -> "Equally"; Expenses.Split.PARTS -> "In parts"; Expenses.Split.AMOUNTS -> "In amounts" }

    /** What a version changed, in words: "the amount", "the date and the split". */
    fun changes(a: Expenses.Version, b: Expenses.Version): String {
        val words = mapOf("type" to "what kind it is", "title" to "its title", "date" to "the date", "payers" to "who paid", "shares" to "the split", "files" to "the receipt")
        // another amount always means other parts: the amount is the news
        val amount = a.amount != b.amount || a.unit != b.unit
        val l = Expenses.changed(a, b).filter { !amount || (it != "payers" && it != "shares") }.mapNotNull(words::get)
        return if (l.size > 1) l.dropLast(1).joinToString(", ") + " and " + l.last() else l.firstOrNull().orEmpty()
    }
    /** The same in a record's history: "changed the amount: €42.00 → €45.00, and its title". */
    fun history(a: Expenses.Version, b: Expenses.Version): String {
        val c = Expenses.changed(a, b)
        if (c.isEmpty()) return ""
        if ("removed" in c) return "removed it"
        val rest = changes(a, b)
        val amount = if ("amount" in c) "changed the amount: ${money(a.amount, a.unit)} → ${money(b.amount, b.unit)}" else ""
        val said = if (amount.isNotEmpty()) amount + (if (rest.isEmpty()) "" else ", and $rest") else if (rest.isEmpty()) "" else "changed $rest"
        return if ("restored" in c) "put it back" + (if (said.isEmpty()) "" else ", and $said") else said
    }

    /** What a place's settings show, before they are saved. */
    fun settingNow(g: Group): Expenses.Setting = g.expenses.let { Expenses.Setting(it?.on == true, if (it?.on == true) it.who else "stewards", it?.unit ?: deviceCurrency()) }
    fun same(a: Expenses.Setting, b: Expenses.Setting): Boolean = a.on == b.on && (!a.on || (a.who == b.who && a.unit == b.unit))
}

// ---- names ----

/** "You" for me, else the first name. */
fun World.expenseWho(k: String): String = if (k == me) "You" else sh.belfry.core.typing.Typing.firstName(displayName(k))
private fun World.lower(k: String) = if (k == me) "you" else expenseWho(k)
/** The same, "(left)" beside somebody who isn't in the place any more (EXP-21). */
fun World.expenseWhoIn(g: Group, k: String): String = expenseWho(k) + if (isInExpenses(g, k)) "" else " (left)"
fun World.expenseUnit(groupId: String): String = group(groupId)?.expenses?.unit ?: expenses(groupId).firstOrNull()?.now?.unit ?: "eur"

/** What a record is called: its title without the emoji; none: who paid whom, or its kind (§1). */
fun World.expenseName(v: Expenses.Version): String =
    ExpenseWords.leadEmoji(v.title).second.trim().ifEmpty { if (v.type == Expenses.Type.TRANSFER) "${expenseWho(v.payers[0].who)} paid ${lower(v.shares[0].who)}" else ExpenseWords.kind(v.type) }

private fun World.names(l: List<String>) = if (l.size <= 2) l.joinToString(" and ") { expenseWho(it) } else "${expenseWho(l[0])} and ${l.size - 1} others"
/** "Ana paid", "Received by Ana", "Transaction". */
fun World.expensePaid(v: Expenses.Version): String = when (v.type) {
    Expenses.Type.TRANSFER -> "Transaction"
    Expenses.Type.INCOME -> "Received by " + if (v.payers.size == 1) lower(v.payers[0].who) else names(v.payers.map { it.who })
    Expenses.Type.EXPENSE -> names(v.payers.map { it.who }) + " paid"
}
/** Who a record was for: "everyone", "both", "Ana", "3 people". */
fun World.expenseFor(g: Group, v: Expenses.Version): String {
    val l = v.shares.map { it.who }
    val here = expenseFaces(g)
    if (!here.more && l.toSet() == here.faces.toSet()) return if (l.size == 2) "both" else "everyone"
    return if (l.size == 1) lower(l[0]) else "${l.size} people"
}
/** A card's second line, without its time: "You paid for everyone", "Ana paid for 3 people · added by Ben". */
fun World.expenseCardLine(g: Group, x: Expenses.Expense): String {
    val v = x.now
    val paid = if (v.payers.size > 1) "${v.payers.size} people" else expenseWho(v.payers[0].who)
    val words = if (v.type == Expenses.Type.TRANSFER) ExpenseWords.kind(v.type) else "$paid ${if (v.type == Expenses.Type.INCOME) "received it" else "paid"} for ${expenseFor(g, v)}"
    return words + if (v.payers.any { it.who == x.author }) "" else " · added by ${lower(x.author)}"
}

/** What it means for me: "you owe €14.16", "you lent €12.00", "you get €15.00", "not you". [owed]: null = neither. */
data class ExpensePart(val text: String, val owed: Boolean?)
fun World.expensePart(v: Expenses.Version): ExpensePart {
    if ((v.payers + v.shares).none { it.who == me }) return ExpensePart("not you", null)
    val n = Expenses.effect(v.copy(removed = false))[me] ?: 0
    return when {
        v.type == Expenses.Type.TRANSFER -> ExpensePart(if (n > 0) "you paid" else "you received", null)
        n == 0L -> ExpensePart("nothing to settle", null)
        n < 0 -> ExpensePart("you owe ${ExpenseWords.money(-n, v.unit)}", false)
        else -> ExpensePart("${if (v.type == Expenses.Type.INCOME) "you get" else "you lent"} ${ExpenseWords.money(n, v.unit)}", true)
    }
}
/** What a transaction is called when nobody typed: real names, as everybody reads it; "" while one of the two has none. */
fun World.paidBack(from: String, to: String): String {
    val a = realName(from); val b = realName(to)
    return if (from == to || a.isBlank() || b.isBlank()) "" else sh.belfry.core.typing.Typing.firstName(a).let { "$it paid ${sh.belfry.core.typing.Typing.firstName(b)} back" }
}

/** The faces to tap: me, then who writes here most lately; [more]: there are others, Find has them. */
data class ExpenseFaces(val faces: List<String>, val more: Boolean)
fun World.expenseFaces(g: Group): ExpenseFaces = expensePeople(g).let { ExpenseFaces(it.take(12), it.size > 12 || (!g.isPod && !g.closed && !g.isEvent && !g.isProposal)) }

// ---- what is being typed ----

/** An expense as somebody types it. A transaction's [title] left empty follows who paid whom ([paidBack]). */
data class ExpenseForm(
    val type: Expenses.Type, val payer: String, val people: List<String>, val date: String, val title: String = "", val amount: String = "", val to: String = "",
    val split: Expenses.Split = Expenses.Split.EQUAL, val weights: Map<String, Int> = emptyMap(), val amounts: Map<String, String> = emptyMap(),
) {
    val transfer get() = type == Expenses.Type.TRANSFER

    /** The amount, each one's part, what is still to place, and whether somebody ticked has none. */
    class Work(val amount: Long?, val shares: List<Expenses.Part>?, val left: Long, val blank: Boolean) {
        val ok get() = amount != null && !shares.isNullOrEmpty() && left == 0L && !blank
    }
    fun work(unit: String): Work {
        val n = ExpenseWords.readAmount(amount, unit)
        val typed = people.map { Expenses.Part(it, ExpenseWords.readAmount(amounts[it].orEmpty(), unit) ?: 0) }
        val byAmount = split == Expenses.Split.AMOUNTS && !transfer
        val shares = when {
            n == null -> null
            transfer -> if (to.isNotEmpty() && to != payer) listOf(Expenses.Part(to, n)) else null
            split == Expenses.Split.EQUAL -> Expenses.splitEqually(n, people, payer)
            split == Expenses.Split.PARTS -> Expenses.splitParts(n, people.map { it to (weights[it] ?: 1) }, payer)
            else -> typed
        }
        return Work(n, shares, if (n != null && byAmount) n - typed.sumOf { it.amount } else 0, byAmount && typed.any { it.amount == 0L })
    }
    /** Nobody is picked yet. [large]: a place too large for "everyone", where only whoever paid is no split yet. */
    fun asks(large: Boolean): Boolean = if (transfer) to.isEmpty() || to == payer else people.isEmpty() || (large && people == listOf(payer))
    fun toggled(k: String): ExpenseForm = copy(people = if (k in people) people - k else people + k)
    /** Split another way: in amounts, it starts from what each had. */
    fun splitBy(s: Expenses.Split, unit: String): ExpenseForm =
        copy(split = s, amounts = if (s == Expenses.Split.AMOUNTS && split != s) work(unit).shares?.associate { it.who to ExpenseWords.plain(it.amount, unit) } ?: amounts else amounts)
    /** Another kind: of two people, a transaction is to the other one. */
    fun ofType(t: Expenses.Type, here: ExpenseFaces): ExpenseForm =
        copy(type = t, to = if (t == Expenses.Type.TRANSFER && to.isEmpty() && here.faces.size == 2) here.faces.firstOrNull { it != payer }.orEmpty() else to)

    /** Kept on this device while it isn't sent ([FormDrafts]). The people's own parts aren't (a known limit: they start afresh). */
    fun fields(): Array<Pair<String, String>> = arrayOf("type" to type.key, "payer" to payer, "people" to people.joinToString(" "), "date" to date, "title" to title, "amount" to amount, "to" to to)
    /** What was kept, over this fresh one; a day later its date would be wrong: then it starts afresh. */
    fun restored(kept: Map<String, String>): ExpenseForm = if (kept["date"] != date) this else copy(
        type = Expenses.Type.entries.firstOrNull { it.key == kept["type"] } ?: type, payer = kept["payer"] ?: payer, title = kept["title"] ?: title, amount = kept["amount"] ?: amount, to = kept["to"] ?: to,
        people = kept["people"]?.split(' ')?.filter { it.isNotEmpty() } ?: people,
    )

    companion object {
        /** First record it: I paid, for everyone. A large place never means "everyone" by itself: it asks. */
        fun fresh(w: World, g: Group, type: Expenses.Type, today: String): ExpenseForm =
            w.expenseFaces(g).let { ExpenseForm(type, w.me, if (it.more) listOf(w.me) else it.faces, today).ofType(type, it) }

        fun of(v: Expenses.Version): ExpenseForm = ExpenseForm(
            v.type, v.payers[0].who, v.shares.map { it.who }, v.date, v.title, ExpenseWords.plain(v.amount, v.unit), if (v.type == Expenses.Type.TRANSFER) v.shares[0].who else "",
            if (v.type == Expenses.Type.TRANSFER) Expenses.Split.EQUAL else v.split, v.shares.associate { it.who to (it.weight ?: 1) }, v.shares.associate { it.who to ExpenseWords.plain(it.amount, v.unit) },
        )
    }

    /** The whole version to send, or null while something is missing. [payers]: several paid (another app's record), kept as they are. */
    fun draft(w: World, unit: String, payers: List<Expenses.Part>? = null, files: List<sh.belfry.core.nostr.Tag> = emptyList()): Expenses.Draft? {
        val x = work(unit)
        val n = x.amount
        if (!x.ok || n == null || !Expenses.isDay(date) || (payers != null && payers.sumOf { it.amount } != n)) return null
        val words = title.replace(Regex("\\s+"), " ").trim().ifEmpty { if (transfer) w.paidBack(payer, to) else "" }
        return Expenses.Draft(type, words.take(Expenses.TITLE_MAX), n, unit, date, payers ?: listOf(Expenses.Part(payer, n)), x.shares!!, if (transfer) Expenses.Split.AMOUNTS else split, files)
    }
}

/** "Today", "Yesterday", "Tue 29 Dec" (the year when it isn't this one). */
fun expenseDay(date: String, today: LocalDate): String {
    val d = LocalDate.parse(date)
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE d MMM" else "EEE d MMM yyyy", Locale.ENGLISH))
    }
}
