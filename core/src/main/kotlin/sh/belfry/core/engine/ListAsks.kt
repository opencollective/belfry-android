package sh.belfry.core.engine

/**
 * When this phone asks for somebody's device lists because something of theirs waits for them (docs/encrypted.md §28; the
 * same rule as iOS's `ListAsks`). At once the first time; one read answers for everything that waits at that moment, of
 * every author in it. A device on no list never makes the phone ask without end: the reads for one author come further
 * and further apart until their list changes, and all reads together keep a distance, whoever sends how much.
 *
 * Times are a clock that never jumps, in ms. Not safe for threads by itself: [Enc3] holds its lock.
 */
class ListAsks {
    private class Read(val last: Long, val times: Int, val newest: String?)
    private class Due(val at: Long, val newest: String?)
    private val reads = HashMap<String, Read>()
    private val due = LinkedHashMap<String, Due>()
    private val batches = ArrayDeque<Long>()

    /** Something of ACCOUNT waits. NEWEST: the id of their newest list held here. */
    fun want(account: String, newest: String?, now: Long) {
        val d = due[account]
        if (d == null && due.size >= MOST_WAITING) return
        var at = now
        reads[account]?.let { r ->
            if (r.newest != newest || now - r.last > FORGET_MS) reads.remove(account) // their list changed: at once again
            else at = maxOf(now, r.last + GAPS_MS[minOf(r.times, GAPS_MS.size) - 1])
        }
        due[account] = Due(minOf(at, d?.at ?: at), newest)
    }

    /** The relay did not answer for ACCOUNTS. */
    fun failed(accounts: Collection<String>, now: Long) {
        for (a in accounts) due[a] = Due(maxOf(now + FAILED_MS, due[a]?.at ?: 0), reads[a]?.newest)
    }

    /** Nothing waits for ACCOUNT any more. */
    fun drop(account: String) { due.remove(account) }

    private fun nextBatchAt(): Long = if (batches.size < BURST) Long.MIN_VALUE else batches.first() + BURST * APART_MS

    /** The accounts to read now, in one question; they count as read from now on. */
    fun next(now: Long): List<String> {
        if (now < nextBatchAt()) return emptyList()
        val list = due.filterValues { it.at <= now }.keys.take(AT_ONCE)
        if (list.isEmpty()) return emptyList()
        batches.addLast(now)
        while (batches.size > BURST) batches.removeFirst()
        for (a in list) reads[a] = Read(now, (reads[a]?.times ?: 0) + 1, due.remove(a)?.newest)
        if (reads.size > MOST_KEPT) reads.values.removeAll { now - it.last >= FORGET_MS }
        return list
    }

    /** When [next] has something; null when nothing waits. */
    fun nextAt(): Long? = due.values.minOfOrNull { it.at }?.let { maxOf(it, nextBatchAt()) }

    companion object {
        /** After the first, second, third… read of an author's lists that changed nothing. */
        val GAPS_MS = longArrayOf(10_000, 30_000, 120_000, 600_000)
        const val FAILED_MS = 30_000L
        const val FORGET_MS = 3_600_000L
        const val AT_ONCE = 200
        const val MOST_WAITING = 2000
        const val MOST_KEPT = 5000
        /** A few reads may follow each other at once; after that they stay a second apart on average. */
        const val BURST = 5
        const val APART_MS = 1_000L
    }
}
