package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Tag

/**
 * Expenses in a channel, a group or a private conversation (open-belfry/server docs/expenses.md, EXP-…): what counts as a record,
 * which version of it counts, how an amount is split, who is owed what and the payments that settle it. Pure: no store, no network,
 * no clock; the web's `src/core/expenses.ts` line by line, checked by vectors/expenses.json. Amounts are whole numbers in the
 * currency's smallest unit, never decimals.
 */
object Expenses {
    const val RECORD = 2110
    const val EDIT = 1010
    const val COMMENT = 2103
    const val SETTING = 30078
    const val SETTING_D = "belfry:expenses"
    const val TITLE_MAX = 200
    const val PEOPLE_MAX = 100
    const val WEIGHT_MAX = 999
    /** An inner date later than its 8572 by more than this is dropped: dated ahead, it would win over every later edit. */
    const val AHEAD_MAX = 300L

    enum class Type(val key: String, val alt: String) { EXPENSE("expense", "Expense"), INCOME("income", "Income"), TRANSFER("transfer", "Transfer") }
    enum class Split(val key: String) { EQUAL("equal"), PARTS("parts"), AMOUNTS("amounts") }

    /** Somebody's part of an amount. [weight]: only for the editor, never to work a share out again. */
    data class Part(val who: String, val amount: Long, val weight: Int? = null)
    /** An event of a place. [outer]: for one that came inside an 8572, that 8572's own date. */
    class Seen(val e: Event, val outer: Long? = null)
    /** A whole version, as it was sent ([id], [by], [at]). */
    data class Version(
        val id: String, val by: String, val at: Long, val type: Type, val title: String, val amount: Long, val unit: String, val date: String,
        val payers: List<Part>, val shares: List<Part>, val split: Split, val files: List<Tag> = emptyList(), val removed: Boolean = false,
    )
    data class Comment(val id: String, val by: String, val at: Long, val text: String, val files: List<Tag>)
    /** A record: its 2110's [id] whatever its version; every valid version, oldest first; its comments. */
    data class Expense(val id: String, val author: String, val at: Long, val versions: List<Version>, val comments: List<Comment>) { val now: Version get() = versions.last() }
    data class Draft(
        val type: Type, val title: String, val amount: Long, val unit: String, val date: String, val payers: List<Part>, val shares: List<Part>, val split: Split,
        val files: List<Tag> = emptyList(), val removed: Boolean = false,
    )
    data class Payment(val from: String, val to: String, val amount: Long)
    /** Who may add: `stewards` or `everyone`; the place's currency. */
    data class Setting(val on: Boolean, val who: String, val unit: String)

    private val HEX = Regex("[0-9a-f]{64}")
    private val AMOUNT = Regex("[1-9][0-9]{0,11}")
    private val WEIGHT = Regex("[1-9][0-9]{0,2}")
    private val DAY = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})")
    private val FILE = Regex("url https://\\S+")

    /** ISO 4217 codes (lower case, as NIP-60's `unit`) by their number of decimals. */
    val UNITS: Map<String, Int> = mapOf(
        2 to "aed afn all amd aoa ars aud awg azn bam bbd bdt bmd bnd bob brl bsd btn bwp byn bzd cad cdf chf cny cop crc cup cve czk dkk dop dzd egp ern etb eur fjd fkp gbp gel ghs gip gmd gtq gyd hkd hnl htg huf idr ils inr irr jmd kes kgs khr kpw kyd kzt lak lbp lkr lrd lsl mad mdl mga mkd mmk mnt mop mru mur mvr mwk mxn myr mzn nad ngn nio nok npr nzd pab pen pgk php pkr pln qar ron rsd rub sar sbd scr sdg sek sgd shp sle sos srd ssp stn svc syp szl thb tjs tmt top try ttd twd tzs uah usd uyu uzs ved ves wst xcd xcg yer zar zmw zwg",
        0 to "bif clp djf gnf isk jpy kmf krw pyg rwf ugx vnd vuv xaf xof xpf",
        3 to "bhd iqd jod kwd lyd omr tnd",
    ).flatMap { (d, l) -> l.split(' ').map { it to d } }.toMap()

    private fun vals(e: Event, k: String): List<Tag> = e.tags.filter { it.isNotEmpty() && it[0] == k }
    private fun one(e: Event, k: String): String? = vals(e, k).singleOrNull()?.getOrNull(1)
    private fun files(e: Event): List<Tag> = vals(e, "imeta").filter { t -> t.drop(1).any { FILE.matches(it) } }

    /** A 2110, or a 1010 that carries a whole version of one (a 1010 also edits messages and to-dos). */
    fun isRecord(e: Event): Boolean = e.kind == RECORD || (e.kind == EDIT && vals(e, "payer").isNotEmpty() && vals(e, "share").isNotEmpty())

    /** What every metadata write says again: the setting that stands. One this app can't read (a newer app's) stays as it is. */
    fun keptWith(kept: List<Tag>, setting: Tag?): List<Tag> =
        if (setting == null || kept.any { it[0] == "expenses" && settingTag(it) == null }) kept else kept.filter { it[0] != "expenses" } + listOf(setting)

    /** A record, a version of one, or a comment on one. */
    fun concerns(e: Event): Boolean = isRecord(e) || (e.kind == COMMENT && one(e, "k") == RECORD.toString())

    /** Of a private conversation's account: the same, or its switch (30078). */
    fun ofConv(e: Event): Boolean = concerns(e) || (e.kind == SETTING && one(e, "d") == SETTING_D)

    /** A real calendar day, YYYY-MM-DD. */
    fun isDay(s: String?): Boolean {
        val m = DAY.matchEntire(s ?: return false) ?: return false
        val (y, mo, d) = m.destructured.toList().map { it.toInt() }
        if (y < 1900 || mo !in 1..12 || d < 1) return false
        val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
        return d <= intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[mo - 1]
    }

    private fun parts(e: Event, k: String): List<Part>? {
        val l = vals(e, k)
        if (l.isEmpty() || l.size > PEOPLE_MAX || !l.all { HEX.matches(it.getOrNull(1).orEmpty()) && AMOUNT.matches(it.getOrNull(2).orEmpty()) }) return null
        if (l.distinctBy { it[1] }.size != l.size) return null
        return l.map { Part(it[1], it[2].toLong(), it.getOrNull(3)?.takeIf(WEIGHT::matches)?.toInt()) }
    }

    /** Is it one of this place? PEOPLE: a private conversation's; null in a channel or group, where the relay lets only its people write. */
    private fun inPlace(s: Seen, people: Collection<String>?): Boolean {
        val e = s.e
        if (s.outer != null && e.createdAt > s.outer + AHEAD_MAX) return false
        if (people == null) return vals(e, "h").size == 1
        return vals(e, "h").isEmpty() && vals(e, "p").mapTo(HashSet()) { it.getOrNull(1).orEmpty() } == people.toSet() && e.pubkey in people
    }

    /** The version a 2110 or a 1010 carries; null: it doesn't count (never repaired). */
    fun readVersion(s: Seen, people: Collection<String>?): Version? {
        val e = s.e
        if (!inPlace(s, people)) return null
        val type = Type.entries.firstOrNull { it.key == one(e, "type") } ?: return null
        val amount = one(e, "amount")?.takeIf(AMOUNT::matches)?.toLong() ?: return null
        val unit = one(e, "unit")?.takeIf { it in UNITS } ?: return null
        val date = one(e, "date")?.takeIf(::isDay) ?: return null
        val payers = parts(e, "payer") ?: return null
        val shares = parts(e, "share") ?: return null
        if (payers.sumOf { it.amount } != amount || shares.sumOf { it.amount } != amount) return null
        if (type == Type.TRANSFER && (payers.size != 1 || shares.size != 1 || payers[0].who == shares[0].who)) return null
        if (people != null && !(payers + shares).all { it.who in people }) return null
        // the way it was split only reopens the editor: one that isn't whole reads as amounts, the money still counts
        val split = when (one(e, "split")) { "equal" -> Split.EQUAL; "parts" -> if (shares.all { it.weight != null }) Split.PARTS else Split.AMOUNTS; else -> Split.AMOUNTS }
        return Version(
            e.id, e.pubkey, e.createdAt, type, e.content.trim().take(TITLE_MAX), amount, unit, date, payers.map { it.copy(weight = null) },
            if (split == Split.PARTS) shares else shares.map { it.copy(weight = null) }, split, files(e).take(4), one(e, "removed") == "1",
        )
    }

    /** Oldest first by date; the same second: the lowest id last, so that it counts (NIP-01's rule). */
    private val OLDER = Comparator<Version> { a, b -> if (a.at != b.at) a.at.compareTo(b.at) else b.id.compareTo(a.id) }

    /**
     * The place's records from its events, in any order (several times the same one too), newest day first. A removed record is there
     * too, marked. An edit or a comment that names no record here is another thing's.
     */
    fun of(events: List<Seen>, people: Collection<String>?): List<Expense> {
        val all = events.distinctBy { it.e.id }
        class Making(val first: Version, val author: String, val versions: ArrayList<Version> = ArrayList(), val comments: ArrayList<Comment> = ArrayList())
        val out = LinkedHashMap<String, Making>()
        // a new record is never born removed
        for (s in all) if (s.e.kind == RECORD) readVersion(s, people)?.let { out[s.e.id] = Making(it.copy(removed = false), s.e.pubkey) }
        for (s in all) {
            if (s.e.kind != EDIT && s.e.kind != COMMENT) continue
            val x = out[one(s.e, "e") ?: continue] ?: continue
            if (s.e.kind == EDIT) readVersion(s, people)?.takeIf { it.at >= x.first.at }?.let(x.versions::add)
            else if (inPlace(s, people)) {
                val c = Comment(s.e.id, s.e.pubkey, s.e.createdAt, s.e.content.trim().take(2000), files(s.e))
                if (c.text.isNotEmpty() || c.files.isNotEmpty()) x.comments.add(c)
            }
        }
        // the 2110 is always the first version, whatever an edit's date or id
        return out.map { (id, x) -> Expense(id, x.author, x.first.at, listOf(x.first) + x.versions.sortedWith(OLDER), x.comments.sortedWith(compareBy({ it.at }, { it.id }))) }
            .sortedWith(compareByDescending<Expense> { it.now.date }.thenByDescending { it.at }.thenBy { it.id })
    }

    // ---- splitting (the editor's) ----

    /**
     * AMOUNT over people by weight: each rounded down, the cents left over one each to the largest remainders; equal remainders: FIRST
     * (who paid; for an income who received it), then ascending key. Null: nobody, a wrong weight, or somebody would get nothing.
     */
    fun splitParts(amount: Long, who: List<Pair<String, Int>>, first: String): List<Part>? {
        if (!AMOUNT.matches(amount.toString()) || who.isEmpty() || who.size > PEOPLE_MAX || who.distinctBy { it.first }.size != who.size) return null
        if (!who.all { it.second in 1..WEIGHT_MAX }) return null
        val total = who.sumOf { it.second.toLong() }
        val amounts = who.associate { (k, w) -> k to amount * w / total }.toMutableMap()
        val left = (amount - amounts.values.sum()).toInt()
        for ((k, _) in who.sortedWith(compareByDescending<Pair<String, Int>> { amount * it.second % total }.thenByDescending { it.first == first }.thenBy { it.first }).take(left)) amounts[k] = amounts.getValue(k) + 1
        return if (amounts.values.all { it > 0 }) who.map { (k, w) -> Part(k, amounts.getValue(k), w) } else null
    }
    fun splitEqually(amount: Long, who: List<String>, first: String): List<Part>? = splitParts(amount, who.map { it to 1 }, first)

    // ---- balances ----

    /** What a version changes for each person: positive = is owed, negative = owes. */
    fun effect(v: Version): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        if (v.removed) return out
        val sign = if (v.type == Type.INCOME) -1 else 1
        for (p in v.payers) out[p.who] = (out[p.who] ?: 0) + sign * p.amount
        for (s in v.shares) out[s.who] = (out[s.who] ?: 0) - sign * s.amount
        return out
    }

    /** Each currency apart: who is owed (+) or owes (−); people at zero are left out. */
    fun balances(list: List<Expense>): Map<String, Map<String, Long>> {
        val all = java.util.TreeMap<String, java.util.TreeMap<String, Long>>()
        for (x in list) for ((who, n) in effect(x.now)) all.getOrPut(x.now.unit) { java.util.TreeMap() }.merge(who, n, Long::plus)
        return all.mapValues { (_, b) -> b.filterValues { it != 0L } }.filterValues { it.isNotEmpty() }
    }

    /**
     * The payments that bring one currency's balances to zero: the one who owes most pays the one who is owed most, again and again;
     * equal amounts: ascending key.
     */
    fun settle(b: Map<String, Long>): List<Payment> {
        val left = HashMap(b)
        val out = ArrayList<Payment>()
        while (true) {
            val from = left.filterValues { it < 0 }.minWithOrNull(compareBy({ it.value }, { it.key }))?.key ?: break
            val to = left.filterValues { it > 0 }.minWithOrNull(compareBy({ -it.value }, { it.key }))?.key ?: break
            val n = minOf(-left.getValue(from), left.getValue(to))
            out.add(Payment(from, to, n))
            left[from] = left.getValue(from) + n
            left[to] = left.getValue(to) - n
        }
        return out
    }

    // ---- writing ----

    /** "42.50": for a record's `alt`, never for a screen. */
    fun amountText(n: Long, unit: String): String {
        val d = UNITS[unit] ?: 2
        val s = n.toString().padStart(d + 1, '0')
        return if (d == 0) s else s.dropLast(d) + "." + s.takeLast(d)
    }

    /** The tags of a whole version, without the place's own (`h`, or `p`). For an edit, put `["e", <the 2110's id>]` first. */
    fun versionTags(x: Draft): List<Tag> = listOf(listOf("type", x.type.key), listOf("amount", x.amount.toString()), listOf("unit", x.unit), listOf("date", x.date)) +
        x.payers.map { listOf("payer", it.who, it.amount.toString()) } +
        x.shares.map { listOf("share", it.who, it.amount.toString()) + when (x.split) { Split.EQUAL -> listOf("1"); Split.PARTS -> listOf((it.weight ?: 1).toString()); Split.AMOUNTS -> emptyList() } } +
        listOf(listOf("split", x.split.key), listOf("alt", "${x.type.alt} of ${x.unit.uppercase()} ${amountText(x.amount, x.unit)}" + if (x.title.isBlank()) "" else ": " + x.title.trim())) +
        x.files + if (x.removed) listOf(listOf("removed", "1")) else emptyList()

    /** Its title, else its kind: where nobody's name can be said. */
    fun shortName(v: Version): String = v.title.trim().ifEmpty { ExpenseWords.kind(v.type) }

    fun draftOf(v: Version) = Draft(v.type, v.title, v.amount, v.unit, v.date, v.payers, v.shares, v.split, v.files)

    /** The date an edit is sent with: now, and always after the version it changes (in the same second it could lose). */
    fun editAt(now: Long, x: Expense): Long = maxOf(now, x.now.at + 1)

    /** What changed between two versions, for the history. */
    fun changed(a: Version, b: Version): List<String> {
        fun flat(l: List<Part>) = l.map { it.who to it.amount }.toSet()
        return listOfNotNull(
            if (a.removed == b.removed) null else if (b.removed) "removed" else "restored",
            "type".takeIf { a.type != b.type }, "title".takeIf { a.title != b.title }, "amount".takeIf { a.amount != b.amount || a.unit != b.unit },
            "date".takeIf { a.date != b.date }, "payers".takeIf { flat(a.payers) != flat(b.payers) }, "shares".takeIf { flat(a.shares) != flat(b.shares) }, "files".takeIf { a.files != b.files },
        )
    }

    /** Whether the copy of a conversation's expense event to RECIPIENT is silent (no push): only somebody else who is in a new record is told. */
    fun copyIsSilent(e: Event, recipient: String): Boolean =
        e.kind != RECORD || recipient == e.pubkey || (vals(e, "payer") + vals(e, "share")).none { it.getOrNull(1) == recipient }

    // ---- the setting ----

    /** An `["expenses", "stewards" | "everyone" | "off", <unit>]` tag, or null when it is not a valid one. */
    fun settingTag(t: Tag?): Setting? {
        if (t == null || t.getOrNull(0) != "expenses" || t.getOrNull(2) !in UNITS) return null
        return when (t[1]) { "stewards", "everyone" -> Setting(true, t[1], t[2]); "off" -> Setting(false, "stewards", t[2]); else -> null }
    }

    /**
     * A place's setting: the newest event that carries a valid tag (a group: its 9007, 9002 and 39000; a private conversation: its
     * 30078 rumors, by any of its people, never "stewards"). Null = never set, so off.
     */
    fun settingOf(events: List<Seen>, people: Collection<String>?): Setting? = events.mapNotNull { s ->
        val e = s.e
        val set = vals(e, "expenses").singleOrNull()?.let(::settingTag) ?: return@mapNotNull null
        val counts = (s.outer == null || e.createdAt <= s.outer + AHEAD_MAX) &&
            if (people == null) e.kind == 9007 || e.kind == 9002 || e.kind == 39000
            else e.kind == SETTING && one(e, "d") == SETTING_D && inPlace(s, people) && (!set.on || set.who == "everyone")
        if (counts) e to set else null
    }.minWithOrNull(compareBy({ -it.first.createdAt }, { it.first.id }))?.second

    /** Whether somebody of the place is offered to add, change and remove. An agent may what its person may. */
    fun mayAdd(s: Setting?, steward: Boolean): Boolean = s?.on == true && (s.who == "everyone" || steward)

    // Where only stewards add: one's own repayment (§5). WHO is one person as the keys that act for them: their own, and an agent's
    // together with its person's.
    private fun ownRepayment(type: Type, payers: List<Part>, shares: List<Part>, who: Collection<String>) = type == Type.TRANSFER && (payers + shares).any { it.who in who }
    /** As it was added and as it is now, so that a transfer changed into something else isn't one. */
    private fun staysOwn(x: Expense, who: Collection<String>) = listOf(x.versions.first(), x.now).all { ownRepayment(it.type, it.payers, it.shares, who) }
    /** Whether "Settle" is offered on a payment: to who pays and who is paid, a steward or not. */
    fun maySettle(s: Setting?, from: String, to: String, who: Collection<String>): Boolean = s?.on == true && (from in who || to in who)
    /**
     * Whether changing X, removing it or putting it back is offered: to whoever may add; else only for the repayment one recorded
     * oneself, and one that is removed only when one removed it oneself.
     */
    fun mayChange(s: Setting?, steward: Boolean, x: Expense, who: Collection<String>): Boolean =
        mayAdd(s, steward) || (s?.on == true && x.author in who && staysOwn(x, who) && (!x.now.removed || x.now.by in who))
    /** What a change may make of X: anything for whoever may add; one's own repayment stays one between the same two people, whoever paid. */
    fun mayBecome(s: Setting?, steward: Boolean, x: Expense, d: Draft, who: Collection<String>): Boolean =
        mayAdd(s, steward) || (mayChange(s, steward, x, who) && d.type == Type.TRANSFER && (d.payers + d.shares).map { it.who }.sorted() == (x.now.payers + x.now.shares).map { it.who }.sorted())
    /** Whether X is marked "Added by someone who isn't a steward". AT: the setting that stood when it was added; STEWARD and WHO: its author. */
    fun isMarked(at: Setting?, steward: Boolean, x: Expense, who: Collection<String>): Boolean = at?.on == true && !mayAdd(at, steward) && !staysOwn(x, who)
}
