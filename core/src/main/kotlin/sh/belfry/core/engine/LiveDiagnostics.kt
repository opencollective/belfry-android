package sh.belfry.core.engine

import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.SendTrace
import java.util.concurrent.ConcurrentHashMap

/**
 * What About Belfry → Diagnostics says of the live subscriptions, of the format-3 events that arrive and of my notes going
 * out (MSG-105: "a note takes forever"; the lead, 2026-12-14). Only kinds, times and fixed words: never content, keys, ids
 * or anyone's pubkey; a relay's CLOSED reason only by its prefix.
 */
class LiveDiagnostics(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    private class Closed(val reason: String, val atMs: Long)

    private val closed = ConcurrentHashMap<String, Closed>()
    private val reopens = ConcurrentHashMap<String, Int>()
    private val received = ArrayDeque<String>()
    private val notes = ArrayDeque<String>()
    /** A note's 8572 in the outbox (local id) → (written at, seconds; queued at, ms). */
    private val queued = ConcurrentHashMap<String, Pair<Long, Long>>()

    /** The relay ROLE ("main", "groups") ended the live subscription with CLOSED. */
    fun closedLive(role: String, reason: String) { closed[role] = Closed(prefix(reason), nowMs()) }

    /** The live subscription of ROLE was sent again after a CLOSED. */
    fun reopened(role: String) { reopens.merge(role, 1, Int::plus) }

    /** Events stored for the first time: each 8571 / 8572 is one line, with its delay since its created_at. */
    fun received(events: Collection<Event>) {
        val now = nowMs()
        for (e in events) {
            if (e.kind != Enc.KEY && e.kind != Enc.MSG) continue
            val delay = maxOf(0L, now - e.createdAt * 1000)
            add(received, "${what(e)} · written ${clock(e.createdAt * 1000)} · here after ${SendTrace.secs(delay)}")
        }
    }

    /** A note's copy (LOCAL_ID) was queued; WRITTEN_AT = the note's own time (seconds). */
    fun noteQueued(localId: String, writtenAt: Long) { queued[localId] = writtenAt to nowMs() }

    /** The relay said OK to a queued item: a note's copy gets its line. */
    fun sent(localId: String) {
        val (written, at) = queued.remove(localId) ?: return
        val now = nowMs()
        add(notes, "note written ${clock(written * 1000)} · queued after ${SendTrace.secs(maxOf(0L, at - written * 1000))} · relay OK after ${SendTrace.secs(now - at)}")
    }

    /** The lines Diagnostics shows under the connections. */
    fun lines(roles: Collection<String>): List<String> = buildList {
        val now = nowMs()
        for (r in roles) {
            val c = closed[r]
            val n = reopens[r] ?: 0
            add("$r live subscription: " + (if (c == null) "never closed" else "closed ${SendTrace.secs(now - c.atMs)} ago (${c.reason})") + ", reopened $n×")
        }
        add("")
        add("Last received (encrypted)")
        val r = synchronized(received) { received.toList() }
        if (r.isEmpty()) add("none yet") else addAll(r)
        add("")
        add("Last notes sent")
        val s = synchronized(notes) { notes.toList() }
        if (s.isEmpty()) add("none yet") else addAll(s)
    }

    private fun clock(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))

    private fun add(to: ArrayDeque<String>, line: String) = synchronized(to) {
        to.addFirst(line)
        while (to.size > MAX) to.removeLast()
    }

    companion object {
        const val MAX = 10

        /** The reason's machine-readable prefix only ("auth-required", "rate-limited"…), never the relay's prose. */
        fun prefix(reason: String): String = reason.substringBefore(':').trim().take(24).ifEmpty { "no reason" }

        /** What an event is, in fixed words. */
        fun what(e: Event): String {
            val group = e.tags.any { it.isNotEmpty() && it[0] == "h" }
            return when {
                e.kind == Enc.KEY -> if (group) "group envelope" else "envelope"
                group -> "group message"
                Enc.isReceiptCopy(e) -> "receipt"
                e.tags.any { it == Enc.SILENT } -> "my own copy"
                else -> "message"
            }
        }

    }
}
