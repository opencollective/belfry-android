package sh.belfry.core.outbox

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque

/**
 * A send that is not out yet: since when (ms, [SendTrace]'s clock) and what it is doing now; and the
 * facts "Why" shows (UI-66): when the current (or last) try began ([tryAt], [tryWall]), whether one
 * is running ([trying]), how many tries ended without going out ([tries]; [round]: since the last
 * Try again), whether the screens say "Not sent" now ([gaveUp]), the first and last tries' words.
 * Never any content.
 */
data class SendProgress(
    val since: Long,
    val step: String,
    val tryAt: Long = since,
    val trying: Boolean = true,
    val tries: Int = 0,
    val round: Int = 0,
    val gaveUp: Boolean = false,
    /** The current try uploads a file: it has [SendState.UPLOAD_TRY_MS], longer for a big one. */
    val upload: Boolean = false,
    /** The upload's size in bytes, once its progress said it (0: not known). */
    val uploadBytes: Long = 0,
    /** Wall clock (ms) of the first try and of the current / last one. */
    val firstWall: Long = 0,
    val tryWall: Long = 0,
    /** How the first and the last try that did not go ended (the relay's words, or the error), as they came. */
    val firstSaid: String? = null,
    val lastSaid: String? = null,
    /** When the last try ended (ms, the trace's clock). */
    val endedAt: Long = since,
)

/** The line under a message that is not out yet; [retry]: show Try again · Discard next to it ("Not sent"). */
data class SendLine(val text: String, val retry: Boolean = false)

/**
 * What a send that is not out says (SPEC 19.50, UI-66, canvas messages/send-not-sent and
 * send-waiting-why): "Sending…", from the second try "Sending… · try 2" (and an upload's progress).
 * Every try has [TRY_MS] (30 s, the lead's ruling for the three apps, 2026-11-30; [uploadMs] while a
 * file uploads); past it, or once [GIVE_UP_TRIES] tries ended without going out, the line says
 * "Not sent" with Try again · Discard and stays so until Try again (the outbox goes on trying in the
 * background exactly as before: an item that goes out leaves). Offline: waiting for the connection, never "Not sent".
 * Refused for good: "Not sent".
 */
object SendState {
    const val STILL_MS = 5_000L
    /** A send nothing works on (between tries, or never started) says "Not sent" after this. */
    const val NOT_YET_MS = 30_000L
    /** How long one try has before the line says "Not sent" (the lead, 2026-11-30: 30 s on the three apps). */
    const val TRY_MS = 30_000L
    /** While a file uploads, a try has at least this (iOS 84b7f14: 2 minutes)… */
    const val UPLOAD_TRY_MS = 120_000L
    /** …and longer for a big file: this per MB (100 KB/s, a slow mobile link). */
    const val UPLOAD_MS_PER_MB = 10_000L
    /** After this many tries that did not go (since the last Try again) the line says "Not sent" (canvas: "refused your message, twice"). */
    const val GIVE_UP_TRIES = 2
    /** Two ends closer than this are one try (the wraps of one direct message fail in the same pass). */
    const val SAME_TRY_MS = 1_000L
    const val NOT_SENT = "Not sent"
    const val STEP_PREPARE = "preparing"
    const val STEP_SIGN = "signing"
    const val STEP_UPLOAD = "uploading"
    const val STEP_AGAIN = "trying again"

    /**
     * The words people see for a step (the same on the three apps, the lead 2026-11-21): connecting,
     * encrypting, uploading 2.2 of 4.8 MB, waiting for the server. Never "signer" or "relay": the
     * trace keeps the exact step.
     */
    fun shown(step: String): String = when {
        step == "checking the connection" || step == "connecting" || step == STEP_AGAIN -> "connecting"
        step == STEP_PREPARE -> "encrypting"
        step.startsWith(STEP_UPLOAD) -> step
        else -> "waiting for the server" // signing, waiting for the relay, the API's answer
    }

    /** "uploading 2.2 of 4.8 MB" */
    fun uploading(sent: Long, total: Long): String = "$STEP_UPLOAD ${mb(sent)} of ${mb(total)} MB"

    private fun mb(n: Long): String = String.format(java.util.Locale.ROOT, "%.1f", n / 1_000_000.0)

    /** The time limit of P's current try. */
    fun limitMs(p: SendProgress): Long = if (p.upload) uploadMs(p.uploadBytes) else TRY_MS

    /** An upload's time limit by its size (BYTES; 0 = not known): 2 minutes at least, 10 s per MB. */
    fun uploadMs(bytes: Long): Long = maxOf(UPLOAD_TRY_MS, (bytes + 999_999) / 1_000_000 * UPLOAD_MS_PER_MB)

    private val UPLOAD_TOTAL = Regex("of ([0-9]+(?:\\.[0-9]+)?) MB")

    /** The size an upload's step words name ("uploading 2.2 of 48.0 MB" → 48 000 000), or 0. */
    fun uploadTotal(step: String): Long = UPLOAD_TOTAL.find(step)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1_000_000).toLong() } ?: 0

    /** "30 seconds", "2 minutes", "2 min 30 s". */
    fun span(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 120 -> "$s seconds"
            s % 60 == 0L -> "${s / 60} minutes"
            else -> "${s / 60} min ${s % 60} s"
        }
    }

    /** P is past its time: its try ran longer than its limit, or nothing has worked on it for [NOT_YET_MS]. */
    fun overdue(p: SendProgress, nowMs: Long): Boolean =
        if (p.trying) nowMs - p.tryAt >= limitMs(p) else nowMs - p.endedAt >= NOT_YET_MS

    /** The screens say "Not sent" for P now (sticky until Try again: [SendTrace.restart]). */
    fun notSent(p: SendProgress?, nowMs: Long): Boolean = p != null && (p.gaveUp || overdue(p, nowMs))

    /**
     * TRIES: the outbox item's own count (0 for a direct message). IDLE_SINCE: since when the screen
     * shows this send with no progress at all (nothing in the outbox works on it: held behind
     * another one); after [NOT_YET_MS] it says "Not sent" too, never "Sending…" for ever.
     */
    fun line(failed: Boolean, tries: Int, p: SendProgress?, nowMs: Long, online: Boolean, idleSince: Long? = null): SendLine {
        if (failed) return SendLine(NOT_SENT, retry = true)
        // offline is not a failure (Messages v16): never "Not sent" for that, whatever the time
        if (!online) return SendLine("Waiting for the connection…")
        if (p?.gaveUp == true) return SendLine(NOT_SENT, retry = true)
        // tried before and not going now (after a restart, the demo's held one): it waits for the connection
        if (p == null) {
            if (tries > 0) return SendLine("Waiting for the connection…")
            if (idleSince != null && nowMs - idleSince >= NOT_YET_MS) return SendLine(NOT_SENT, retry = true)
            return SendLine("Sending…")
        }
        if (overdue(p, nowMs)) return SendLine(NOT_SENT, retry = true)
        val n = maxOf(p.tries, tries) + 1
        val up = if (p.step.startsWith(STEP_UPLOAD) && p.step != STEP_UPLOAD) " · " + p.step else ""
        return SendLine((if (n >= 2) "Sending… · try $n" else "Sending…") + up)
    }

    /** In how many ms [line] says something else without any news (null: never). */
    fun nextChangeMs(p: SendProgress?, nowMs: Long, idleSince: Long? = null): Long? {
        if (p == null) return idleSince?.let { NOT_YET_MS - (nowMs - it) }?.takeIf { it > 0 }
        if (p.gaveUp) return null
        val left = if (p.trying) limitMs(p) - (nowMs - p.tryAt) else NOT_YET_MS - (nowMs - p.endedAt)
        return left.takeIf { it > 0 }
    }
}

/**
 * Each send's timing (SPEC 19.50): the steps it went through and how long each took, the last
 * [KEEP] attempts, for About Belfry → Diagnostics. Never any content: what kind of thing it was,
 * the step names, durations and the outcome's class.
 */
class SendTrace(private val nowMs: () -> Long, private val wallMs: () -> Long = System::currentTimeMillis, private val zone: ZoneId = ZoneId.systemDefault()) {
    private class Run(val label: String, val startedAt: Long, val wallAt: Long) {
        val parts = ArrayList<String>()
        var step: String? = null
        var stepAt: Long = startedAt
    }

    private val lock = Any()
    private val runs = HashMap<String, Run>()
    private val lines = ArrayDeque<String>()
    private val _progress = MutableStateFlow<Map<String, SendProgress>>(emptyMap())
    /** Sends refused for good, as the trace last saw them (Why's when and tries). */
    private val ended = LinkedHashMap<String, SendProgress>()

    /** How many times the person tapped Try again on a send (the details sheet's "1 by you"), by message. */
    private val byYou = HashMap<String, Int>()

    /** Sends not out yet, by message (a direct message's id, else the outbox item's local id). */
    val progress: StateFlow<Map<String, SendProgress>> = _progress

    /** ID is now at STEP (started now if it was not going). LABEL says what it is ("DM", "message"…). */
    fun step(id: String, label: String, step: String) = synchronized(lock) {
        val now = nowMs()
        val fresh = id !in runs
        val r = runs.getOrPut(id) { Run(label, now, wallMs()) }
        // the upload's progress: the same step goes on, only its words change (shown at most every 0.1 MB)
        if (step.startsWith(SendState.STEP_UPLOAD) && r.step?.startsWith(SendState.STEP_UPLOAD) == true) {
            val p = _progress.value[id]
            if (p != null && p.step != step) _progress.value = _progress.value + (id to p.copy(step = step, uploadBytes = maxOf(p.uploadBytes, SendState.uploadTotal(step))))
            return@synchronized
        }
        close(r, now)
        r.step = step
        r.stepAt = now
        val p = _progress.value
        val old = p[id]
        val up = step.startsWith(SendState.STEP_UPLOAD)
        val next = when {
            old == null -> SendProgress(now, step, tryAt = now, upload = up, uploadBytes = SendState.uploadTotal(step), firstWall = r.wallAt, tryWall = r.wallAt)
            fresh -> old.copy(step = step, tryAt = now, trying = true, upload = up, uploadBytes = maxOf(old.uploadBytes, SendState.uploadTotal(step)), tryWall = r.wallAt) // a new try
            else -> old.copy(step = step, upload = old.upload || up, uploadBytes = maxOf(old.uploadBytes, SendState.uploadTotal(step)))
        }
        _progress.value = p + (id to next)
    }

    /**
     * ID's attempt ended (OUTCOME: "OK", "refused", "retry: <reason class>"); LEFT: it still waits (shown, its time goes on).
     * SAID: the relay's words or the error, as they came (kept for "Why", never shown in the diagnostics' lines).
     */
    fun end(id: String, outcome: String, left: Boolean, said: String? = null) = synchronized(lock) {
        val now = nowMs()
        val r = runs.remove(id)
        if (r != null) {
            close(r, now)
            val at = DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(r.wallAt).atZone(zone))
            push("$at ${r.label} · " + (r.parts + "→ $outcome ${secs(now - r.startedAt)}").joinToString(" · "))
        }
        val p = _progress.value
        val cur = p[id]
        if (cur != null && outcome == "refused") {
            ended[id] = counted(cur, now, said) // refused for good: what Why tells
            while (ended.size > KEEP_ENDED) ended.remove(ended.keys.first())
        }
        _progress.value = when {
            !left -> p - id
            cur == null -> p
            outcome.startsWith("retry") -> p + (id to counted(cur, now, said).copy(step = SendState.STEP_AGAIN))
            else -> p + (id to cur.copy(trying = false, endedAt = now))
        }
    }

    /** CUR after a try that did not go (SAID: how it ended), at NOW. */
    private fun counted(cur: SendProgress, now: Long, said: String?): SendProgress {
        val same = cur.tries > 0 && now - cur.endedAt < SendState.SAME_TRY_MS
        val over = cur.trying && now - cur.tryAt >= SendState.limitMs(cur)
        val tries = if (same) cur.tries else cur.tries + 1
        val round = if (same) cur.round else cur.round + 1
        return cur.copy(
            trying = false, tries = tries, round = round, endedAt = now,
            gaveUp = cur.gaveUp || over || round >= SendState.GIVE_UP_TRIES,
            firstSaid = if (cur.tries == 0) said else cur.firstSaid, lastSaid = said ?: cur.lastSaid,
        )
    }

    /** What the trace knew of ID when it was refused for good (for "Why"; this run of the app only). */
    fun last(id: String): SendProgress? = synchronized(lock) { _progress.value[id] ?: ended[id] }

    /** The person tapped Try again on ID. */
    fun tappedTryAgain(id: String) = synchronized(lock) { byYou[id] = (byYou[id] ?: 0) + 1 }

    /** How many times the person tapped Try again on ID (this run of the app). */
    fun triesByYou(id: String): Int = synchronized(lock) { byYou[id] ?: 0 }

    /** Send FROM is now known as TO (a file's local id → its rumor's id): its run and its time go on. */
    fun rename(from: String, to: String) = synchronized(lock) {
        runs.remove(from)?.let { runs[to] = it }
        byYou.remove(from)?.let { byYou[to] = it }
        ended.remove(from)?.let { ended[to] = it }
        val p = _progress.value
        p[from]?.let { _progress.value = (p - from) + (to to it) }
    }

    /** Forgets ID (out, discarded). */
    fun forget(id: String) = synchronized(lock) {
        runs.remove(id)
        byYou.remove(id)
        ended.remove(id)
        if (id in _progress.value) _progress.value = _progress.value - id
    }

    /** Keeps only the sends in IDS (what is left in the outbox). */
    fun keepOnly(ids: Set<String>) = synchronized(lock) {
        ended.keys.retainAll(ids)
        byYou.keys.retainAll(ids)
        val p = _progress.value
        if (p.keys.any { it !in ids }) _progress.value = p.filterKeys { it in ids }
    }

    /**
     * Everything that waits starts counting again (Try again, back online): a fresh limit, "Not sent"
     * cleared, the tries since the last Try again back to 0 (the total and the first try's facts kept).
     */
    fun restart() = synchronized(lock) {
        val now = nowMs()
        _progress.value = _progress.value.mapValues { it.value.copy(since = now, tryAt = now, endedAt = now, round = 0, gaveUp = false) }
    }

    /** A line of its own (a slow signer request, a dropped socket). */
    fun note(text: String) = synchronized(lock) {
        val at = DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(wallMs()).atZone(zone))
        push("$at $text")
    }

    /** The last [KEEP] lines, oldest first. */
    fun lines(): List<String> = synchronized(lock) { lines.toList() }

    private fun close(r: Run, now: Long) {
        r.step?.let { r.parts.add((if (it.startsWith(SendState.STEP_UPLOAD)) SendState.STEP_UPLOAD else it) + " " + secs(now - r.stepAt)) }
        r.step = null
    }

    private fun push(line: String) {
        lines.addLast(line)
        while (lines.size > KEEP) lines.removeFirst()
    }

    companion object {
        const val KEEP = 20
        const val KEEP_ENDED = 50

        fun secs(ms: Long): String = String.format(java.util.Locale.ROOT, "%.1fs", ms / 1000.0)

        /** What kind of thing an outbox item is, for the trace (never its content). */
        fun label(item: OutboxItem): String = when {
            item.dm != null -> "DM"
            item.target == Target.API -> "API ${item.path ?: ""}".trim()
            item.kind == 30078 -> "read state"
            item.kind == 9 || item.kind == 11 || item.kind == 1111 -> "message"
            item.kind == 7 -> "reaction"
            else -> "kind ${item.kind}"
        }
    }
}
