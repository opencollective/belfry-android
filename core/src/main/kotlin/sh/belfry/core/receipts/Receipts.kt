package sh.belfry.core.receipts

import sh.belfry.core.outbox.Recipient

// The ticks' rule (open-belfry/server docs/receipts.md, MSG-80…86), pure: a port of the web's
// src/core/receiptscore.ts (open-belfry/chat d64633e), checked by vectors/receipts.json. Change both together.

/** The marks as the vectors name them: clock, one, two, half (first tick blue), blue, failed. */
enum class TickMark(val key: String) { CLOCK("clock"), ONE("one"), TWO("two"), HALF("half"), BLUE("blue"), FAILED("failed") }

/** [read] is either a number of seconds or off. */
sealed interface ReadValue {
    data class At(val at: Long) : ReadValue
    data object Off : ReadValue
}

/** One person's receipt for one group or conversation, the highest values ever seen (§2 "up to"). */
data class Receipt(val delivered: Long, val read: ReadValue, val threads: Map<String, Long> = emptyMap()) {
    val readOff: Boolean get() = read == ReadValue.Off
    val readAt: Long get() = (read as? ReadValue.At)?.at ?: 0
}

/** Where a message of mine is (the vectors' `where`). */
enum class Where { CHANNEL, PEOPLE, PRIVATE_GROUP, NOTE, EMAIL }

/** The relay's answer for my event. */
enum class Sent { QUEUED, OK, FAILED }

/** An e-mail: the belfry's 7679 status and who opened it (8577), by address. */
data class EmailFacts(val status: String? = null, val recipients: List<String> = emptyList(), val opened: List<String> = emptyList())

data class MarkInput(
    val where: Where,
    val sent: Sent,
    val at: Long,
    val threadRoot: String? = null,
    val others: List<String> = emptyList(),
    val agents: Set<String> = emptySet(),
    val reading: Set<String> = emptySet(),
    /** A channel's or group's member count, me included: more than 100 = no receipts. */
    val members: Int? = null,
    /** Receipts by author (only from people of the conversation; others are ignored). */
    val receipts: Map<String, Receipt> = emptyMap(),
    val myReceiptsOff: Boolean = false,
    val email: EmailFacts? = null,
)

object Receipts {
    const val MAX_MEMBERS = 100
    const val KIND_GROUP = 38576
    const val KIND_PRIVATE = 8576
    const val KIND_OPENED = 8577
    const val MAX_THREADS = 20

    private val NUM = Regex("^\\d{1,12}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    fun markFor(m: MarkInput): TickMark {
        if (m.sent == Sent.FAILED) return TickMark.FAILED
        if (m.sent == Sent.QUEUED) return TickMark.CLOCK
        if (m.where == Where.NOTE) return TickMark.ONE
        if (m.where == Where.EMAIL) {
            val e = m.email
            if (e?.status == "failed") return TickMark.FAILED
            if (e?.status != "delivered") return TickMark.ONE
            if (m.myReceiptsOff) return TickMark.TWO
            val to = e.recipients.map { it.lowercase() }
            val opened = e.opened.map { it.lowercase() }.toSet()
            val n = to.count { it in opened }
            return if (to.isNotEmpty() && n == to.size) TickMark.BLUE else if (n > 0) TickMark.HALF else TickMark.TWO
        }
        if ((m.where == Where.CHANNEL || m.where == Where.PRIVATE_GROUP) && (m.members ?: 0) > MAX_MEMBERS) return TickMark.ONE
        val people = counted(m)
        val rs = m.receipts
        val delivered = people.filter { (rs[it]?.delivered ?: 0) >= m.at }
        if (delivered.isEmpty()) return TickMark.ONE
        if (m.myReceiptsOff) return TickMark.TWO
        // "everyone": those who share read receipts; someone never seen counts as not read (§2)
        val everyone = people.filter { rs[it]?.readOff != true }
        if (everyone.isEmpty()) return TickMark.TWO
        val read = everyone.count { readUpTo(rs[it], m.threadRoot) >= m.at }
        return if (read == everyone.size) TickMark.BLUE else if (read > 0) TickMark.HALF else TickMark.TWO
    }

    /**
     * The others who count: never reading guests; agents never in a group or channel, but in a people conversation whose
     * other participants are ALL agents (a DM with an agent) the agents count like people (MSG-109, receipts.md §1 at
     * server da0ab86).
     */
    fun counted(m: MarkInput): List<String> {
        val others = m.others.filter { it !in m.reading }.distinct()
        if (m.where == Where.PEOPLE && others.isNotEmpty() && others.all { it in m.agents }) return others
        return others.filter { it !in m.agents }
    }

    /** How far R has read: the thread's entry for a reply under ROOT, else `read`; off or never seen = 0. */
    fun readUpTo(r: Receipt?, root: String?): Long {
        if (r == null || r.readOff) return 0
        return if (root != null) r.threads[root] ?: 0 else r.readAt
    }

    /**
     * Whether a 38576 counts (§2, open-belfry/server 164c5dc): EVERY copy carries `h`, equal to its `d`. The relay accepts
     * one without `h` (it then replaces the good copy and is no longer served by `#h`); readers ignore one whose `h` is
     * missing or differs from its `d`.
     */
    fun groupCopyCounts(tags: List<List<String>>): Boolean {
        val h = tags.firstOrNull { it.size > 1 && it[0] == "h" }?.get(1) ?: return false
        val d = tags.firstOrNull { it.size > 1 && it[0] == "d" }?.get(1) ?: return false
        return h.isNotEmpty() && h == d
    }

    /** The place tags of my 38576 in GROUP_ID: `d` and `h`, always both (§2). */
    fun groupPlaceTags(groupId: String): List<List<String>> = listOf(listOf("d", groupId), listOf("h", groupId))

    /** The values a 38576 / 8576 carries (§2, §3); null when it carries none it could use. */
    fun receiptOf(tags: List<List<String>>): Receipt? {
        fun num(v: String?): Long? = if (v != null && NUM.matches(v)) v.toLong() else null
        val d = num(tags.firstOrNull { it.isNotEmpty() && it[0] == "delivered" }?.getOrNull(1))
        val rv = tags.firstOrNull { it.isNotEmpty() && it[0] == "read" }?.getOrNull(1)
        val read: ReadValue? = if (rv == "off") ReadValue.Off else num(rv)?.let { ReadValue.At(it) }
        val threads = LinkedHashMap<String, Long>()
        for (t in tags) {
            if (t.isEmpty() || t[0] != "thread") continue
            val root = t.getOrNull(1) ?: continue
            val v = num(t.getOrNull(2)) ?: continue
            if (HEX64.matches(root) && threads.size < MAX_THREADS) threads[root] = v
        }
        if (d == null && read == null && threads.isEmpty()) return null
        return Receipt(d ?: 0, read ?: ReadValue.At(0), threads)
    }

    /**
     * Readers keep, per author, the highest values ever seen (§2: two devices can race; a lower value is never a step
     * back). `read: off` from the NEWER copy wins (a setting, not a value).
     */
    fun merge(had: Receipt?, next: Receipt, nextIsNewer: Boolean = true): Receipt {
        if (had == null) return next
        val threads = LinkedHashMap(had.threads)
        for ((k, v) in next.threads) threads[k] = maxOf(threads[k] ?: 0, v)
        val read: ReadValue = when {
            next.read == ReadValue.Off -> if (nextIsNewer) ReadValue.Off else had.read
            had.read == ReadValue.Off -> if (nextIsNewer) next.read else ReadValue.Off
            else -> ReadValue.At(maxOf(had.readAt, next.readAt))
        }
        return Receipt(maxOf(had.delivered, next.delivered), read, threads)
    }

    /** A device writes when a value moves forward, never an equal receipt again (§2, §3). */
    fun movesForward(sent: Receipt?, now: Receipt): Boolean {
        if (sent == null) return now.delivered > 0 || now.readOff || now.readAt > 0 || now.threads.isNotEmpty()
        if (now.delivered > sent.delivered) return true
        if (now.read != sent.read && (now.readOff || sent.readOff || now.readAt > sent.readAt)) return true
        return now.threads.any { (k, v) -> v > (sent.threads[k] ?: 0) }
    }

    /** Only a message from someone else moves my receipt (kind 9 or 1111 not mine): a receipt, a reaction or my own message never does. */
    fun triggers(kind: Int, mine: Boolean): Boolean = !mine && (kind == 9 || kind == 1111)

    /** "a,b,c": a set of people as one key. */
    fun peopleKey(people: Collection<String>): String = people.toSortedSet().joinToString(",")

    /**
     * §3: a private receipt belongs to the conversation whose people are exactly its p tags plus its author; it never
     * creates one. Returns that conversation's key ("a,b,c" sorted) or null.
     */
    fun conversation(pTags: List<String>, author: String, known: List<Collection<String>>): String? {
        val want = peopleKey(pTags + author)
        return if (known.any { peopleKey(it) == want }) want else null
    }

    /** §3 (c8b006a): a copy that can't be opened yet is hidden only when its outer event carries BOTH ["silent","1"] and ["receipt","1"]. */
    fun hideWaitingCopy(outerTags: List<List<String>>): Boolean =
        outerTags.any { it.size == 2 && it[0] == "silent" && it[1] == "1" } && outerTags.any { it.size == 2 && it[0] == "receipt" && it[1] == "1" }

    /** The tags of a receipt I send ("delivered", "read" or "off", threads), after the conversation's own tags. */
    fun tags(r: Receipt): List<List<String>> =
        listOf(listOf("delivered", r.delivered.toString()), listOf("read", if (r.readOff) "off" else r.readAt.toString())) +
            r.threads.entries.sortedByDescending { it.value }.take(MAX_THREADS).map { listOf("thread", it.key, it.value.toString()) }

    /**
     * The step-1 sheet's people from receipts (receipts.md §1): one [Recipient] per counted person (agents as [counted] says, reading
     * guests left out), delivered / read when their receipt covers AT (a reply: its thread's entry), at the time this
     * device first saw it ([Seen.deliveredBy] / [Seen.readBy]); off = left out of "everyone".
     */
    fun recipients(m: MarkInput, seen: Map<String, Seen>, name: (String) -> String): List<Recipient> = counted(m).map { p ->
        val s = seen[p]
        val r = s?.receipt ?: m.receipts[p]
        val delivered = r != null && r.delivered >= m.at
        val read = delivered && !m.myReceiptsOff && readUpTo(r, m.threadRoot) >= m.at
        Recipient(
            name(p),
            deliveredAt = if (delivered) s?.deliveredBy(m.at) ?: m.at else null,
            readAt = if (read) s?.readBy(m.at, m.threadRoot) ?: m.at else null,
            receiptsOff = r?.readOff == true,
            writes = s != null,
        )
    }
}

/**
 * What this device saw of one author's receipts in one place: the merged values, and when each value was first
 * reached (the copy's created_at), so the sheet can say "Read 10:46" for a message (receipts are "up to"). Steps
 * are kept capped, oldest dropped.
 */
data class Seen(
    val receipt: Receipt,
    val newestAt: Long,
    val deliveredSteps: List<Pair<Long, Long>> = emptyList(),
    val readSteps: List<Pair<Long, Long>> = emptyList(),
    val threadSteps: Map<String, List<Pair<Long, Long>>> = emptyMap(),
) {
    /** When their `delivered` first reached AT (a copy's created_at). */
    fun deliveredBy(at: Long): Long? = deliveredSteps.firstOrNull { it.first >= at }?.second
    fun readBy(at: Long, root: String? = null): Long? = (if (root != null) threadSteps[root].orEmpty() else readSteps).firstOrNull { it.first >= at }?.second

    /** This seen merged with a copy R created at CREATED. */
    fun with(r: Receipt, created: Long): Seen {
        val merged = Receipts.merge(receipt, r, created >= newestAt)
        fun step(steps: List<Pair<Long, Long>>, v: Long): List<Pair<Long, Long>> =
            if (v > (steps.lastOrNull()?.first ?: 0)) (steps + (v to created)).takeLast(MAX_STEPS) else steps
        val threads = LinkedHashMap(threadSteps)
        for ((k, v) in r.threads) threads[k] = step(threads[k].orEmpty(), v)
        while (threads.size > Receipts.MAX_THREADS * 2) threads.remove(threads.keys.first())
        return Seen(merged, maxOf(newestAt, created), step(deliveredSteps, r.delivered), step(readSteps, r.readAt), threads)
    }

    companion object {
        const val MAX_STEPS = 40
        fun first(r: Receipt, created: Long): Seen = Seen(Receipt(0, ReadValue.At(0)), 0).with(r, created).copy(receipt = r, newestAt = created)
    }
}
