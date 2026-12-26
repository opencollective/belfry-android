package sh.belfry.core.outbox

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a send was, for "Why" (never its content). */
enum class SendWhat(val words: String, val noun: String) {
    MESSAGE("A message", "message"),
    DM("A direct message", "message"),
    FILE("A file", "file"),
    EMAIL("An e-mail reply", "reply"),
}

/**
 * The facts about one send that "Why" tells (UI-66). [error]: the outbox item's error (or a direct
 * message's failed words), as it came. [failed]: refused for good, or the screens say "Not sent"
 * (past its time limit). [progress]: the trace's (null after a restart). [tries]: the outbox's own
 * count when the trace has none. [writtenAt]: when it was written (seconds). [text]: the message's
 * own text, only so that it is never repeated by the relay's words into the details.
 */
data class SendFacts(
    val what: SendWhat,
    val failed: Boolean,
    val error: String? = null,
    val progress: SendProgress? = null,
    val tries: Int = 0,
    val online: Boolean = true,
    val writtenAt: Long? = null,
    /** An HTTP call to the belfry (outbox target `api`): the belfry answers, not the relay. */
    val byBelfry: Boolean = false,
    val text: String = "",
)

/**
 * "Why" (UI-66; canvas messages/send-why-android, send-waiting-why, send-email-why): a title, one
 * sentence, labelled rows (what failed, its words, when, tries; or what it waits for), which actions
 * it offers, and [details] for Copy details: the steps, times and answers, never the message, a
 * name, an address or any key.
 */
data class SendWhy(
    val title: String,
    val summary: String,
    val rows: List<Pair<String, String>>,
    /** Try again is offered (a failed send; never while it is still sending). */
    val canRetry: Boolean,
    /** Said next to Discard (an e-mail that may have gone out, UI-69). */
    val warning: String? = null,
    /** Copy details' text. */
    val details: String,
) {
    companion object {
        const val FOOTNOTE = "For a bug report: the steps, times and answers. Never your message or any key."
        const val EMAIL_TITLE_UNCONFIRMED = "The belfry did not confirm"
        const val EMAIL_WAITING = "Sent to the belfry, waiting for its answer"

        /** Why for a channel message, a direct message or a file (NOW_MS: the trace's clock; WALL_MS: the wall clock). */
        fun of(f: SendFacts, nowMs: Long, wallMs: Long, zone: ZoneId, app: String): SendWhy {
            val p = f.progress
            val tries = maxOf(p?.tries ?: 0, f.tries)
            val limitMs = if (p != null) SendState.limitMs(p) else SendState.TRY_MS
            val limitS = limitMs / 1000
            if (!f.failed && p != null && !SendState.notSent(p, nowMs)) {
                // still sending: what it waits for and when it gives up (canvas send-waiting-why)
                val elapsed = ((nowMs - p.tryAt) / 1000).coerceIn(0, limitS)
                val byWall = p.tryWall + SendState.limitMs(p)
                val waitingFor = waitingFor(p.step, f.online)
                val who = when {
                    !f.online -> "This phone is offline."
                    p.step.startsWith(SendState.STEP_UPLOAD) -> "The file is still uploading."
                    p.step == SendState.STEP_SIGN -> "Your signer hasn't answered yet."
                    p.step == SendState.STEP_PREPARE -> "It is still being encrypted on this phone."
                    else -> "The relay hasn't answered yet."
                }
                val rows = ArrayList<Pair<String, String>>()
                rows.add("Waiting for" to waitingFor)
                if (p.tries > 0 && p.firstWall > 0) rows.add("First try" to day(p.firstWall, wallMs, zone) + (p.firstSaid?.let { " · " + short(it, f.text) } ?: ""))
                if (p.trying && p.tryWall > 0) rows.add("This try" to "Started ${clock(p.tryWall, zone, seconds = true)} · " +
                    if (limitS < 120) "$elapsed of $limitS seconds" else "${elapsed}s of ${SendState.span(limitMs)}")
                val summary = if (f.online && p.trying) "$who If it doesn't by ${clock(byWall, zone)}, this reads “Not sent”." else who
                return SendWhy("Still sending", summary, rows, canRetry = false, details = details(f, "Still sending", rows, tries, wallMs, zone, app))
            }
            // not sent: what failed, its words, when, how many tries (canvas send-why-android)
            val e = f.error?.takeIf { it.isNotEmpty() } ?: p?.lastSaid?.takeIf { it.isNotEmpty() }
            val refused = e != null && !Outbox.connectionDown(e) && !Outbox.signerDown(e) && Outbox.classify(e) != ErrorClass.DUPLICATE &&
                !e.startsWith("upload failed")
            val signedOut = e == sh.belfry.core.enc.EncDeviceText.NOT_SENT // held back when this phone signed in again (§16.6)
            val step = when {
                signedOut -> "This phone was signed out before it went"
                e == null && !f.online -> "No connection"
                e == null -> "No answer in time"
                Outbox.signerDown(e) -> "Your signer did not answer"
                Outbox.connectionDown(e) -> if (e == "connection closed") "The connection was lost" else "The relay did not answer in time"
                e.startsWith("upload failed") -> "The file could not be uploaded"
                f.byBelfry -> "The belfry refused it"
                else -> "The relay refused it"
            }
            val words = e?.let { scrub(it, f.text) } ?: if (f.online) "no answer within ${SendState.span(limitMs)}" else null
            val times = when (tries) { 0, 1 -> ""; 2 -> ", twice"; else -> ", $tries times" }
            val who = if (f.byBelfry) "The belfry" else "The relay"
            val summary = when {
                signedOut -> "It was written more than a day before you signed in again. Try again sends it."
                refused -> "$who refused your ${f.what.noun}$times. Nothing went out."
                e == null && !f.online -> "This phone is offline. It is kept here: Try again sends it."
                else -> "${step}$times. It is kept here: Try again sends it."
            }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("What failed" to step)
            if (words != null) rows.add("Its words" to words)
            whenWords(p, f.writtenAt, wallMs, zone)?.let { rows.add("When" to it) }
            rows.add("Attempts" to if (tries > 0) "$tries, each given ${SendState.span(limitMs)}" else "none yet")
            return SendWhy(SendState.NOT_SENT, summary, rows, canRetry = true, details = details(f, SendState.NOT_SENT, rows, tries, wallMs, zone, app))
        }

        /**
         * Why for an e-mail reply the belfry has not confirmed (UI-69; canvas send-email-why):
         * SENT_AT (seconds) when its events went out, TRIES how often, TO who it may have gone to
         * (shown in the warning only, never in the details), DELIVERY_FAILED: the belfry's report said
         * it could not send it, with its WORDS.
         */
        fun email(sentAt: Long?, tries: Int, to: String, confirmed: Boolean, deliveryFailed: String?, nowS: Long, zone: ZoneId, app: String): SendWhy {
            val wallMs = nowS * 1000
            val warning = "It may already have gone out to $to. Discard only removes it here."
            val sent = sentAt?.let { day(it * 1000, wallMs, zone) }
            val f = SendFacts(SendWhat.EMAIL, failed = true)
            if (deliveryFailed != null) {
                val rows = listOfNotNull("What failed" to "The belfry could not send the e-mail", ("Its words" to scrub(deliveryFailed, "")).takeIf { deliveryFailed.isNotEmpty() },
                    sent?.let { "When" to it }, "Attempts" to "${maxOf(tries, 1)}")
                return SendWhy("Not delivered", "Your reply reached the belfry, but it could not send the e-mail.", rows, canRetry = false,
                    warning = "Discard only removes it here.", details = details(f, "Not delivered", rows, tries, wallMs, zone, app))
            }
            if (!confirmed && sentAt != null && nowS - sentAt < MailConfirm.CONFIRM_S) {
                val rows = listOfNotNull("Waiting for" to "The belfry to say it sent the e-mail", sent?.let { "Sent" to it })
                val by = clock((sentAt + MailConfirm.CONFIRM_S) * 1000, zone)
                return SendWhy("Waiting for the belfry", "Your reply reached the belfry. If it doesn't confirm by $by, this reads “$EMAIL_TITLE_UNCONFIRMED”.", rows,
                    canRetry = false, warning = warning, details = details(f, "Waiting for the belfry", rows, tries, wallMs, zone, app))
            }
            val rows = listOfNotNull("What failed" to "The belfry did not answer in time", "Its words" to "no answer within ${SendState.span(MailConfirm.CONFIRM_S * 1000)}",
                sent?.let { "When" to it }, "Attempts" to "${maxOf(tries, 1)}")
            return SendWhy(EMAIL_TITLE_UNCONFIRMED, "Your reply reached the belfry, but it didn't say that it sent the e-mail.", rows, canRetry = true,
                warning = warning, details = details(f, EMAIL_TITLE_UNCONFIRMED, rows, tries, wallMs, zone, app))
        }

        /** What a send at STEP waits for, in plain words. */
        fun waitingFor(step: String, online: Boolean = true): String = when {
            !online -> "The connection"
            step == "checking the connection" || step == "connecting" || step == SendState.STEP_AGAIN -> "The connection to the belfry"
            step == SendState.STEP_PREPARE -> "Encrypting it on this phone"
            step == SendState.STEP_SIGN -> "Your signer to answer"
            step.startsWith(SendState.STEP_UPLOAD) -> if (step == SendState.STEP_UPLOAD) "The upload" else "The upload: " + step.removePrefix(SendState.STEP_UPLOAD).trim()
            else -> "The relay to answer"
        }

        /** How a try ended, in a few words ("no connection", "no answer in time", the relay's words). */
        fun short(said: String, text: String = ""): String = when {
            said == "connection closed" || said.startsWith("timeout: no connection") || said.contains("not connected") -> "no connection"
            Outbox.signerDown(said) -> "the signer did not answer"
            said.startsWith("timeout") -> "no answer in time"
            RelayRefusal.fromRelay(said) -> RelayRefusal.words(said).replaceFirstChar { it.lowercase() }
            else -> scrub(said, text).take(60)
        }

        private val HEX = Regex("\\b[0-9a-fA-F]{32,}\\b")
        private val BECH = Regex("\\b(nsec|npub|nprofile|nevent|naddr|note|ncryptsec)1[0-9a-z]{6,}\\b", RegexOption.IGNORE_CASE)
        private val BUNKER = Regex("\\b(bunker|nostrconnect)://\\S+", RegexOption.IGNORE_CASE)
        private val ADDRESS = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        private val URL = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

        /**
         * WORDS without anything that must never be copied: keys, ids, signatures (any 32+ hex
         * characters), bech32 keys, bunker links, e-mail addresses, links, and TEXT (the message)
         * if the relay repeated it. At most 200 characters.
         */
        fun scrub(words: String, text: String): String {
            var w = words
            if (text.isNotBlank()) {
                w = w.replace(text, "<message>")
                for (line in text.lines().map { it.trim() }.filter { it.length >= 8 }) w = w.replace(line, "<message>")
            }
            w = BUNKER.replace(w, "<link>")
            w = URL.replace(w, "<link>")
            w = BECH.replace(w, "<key>")
            w = HEX.replace(w, "<id>")
            w = ADDRESS.replace(w, "<address>")
            return w.replace(Regex("\\s+"), " ").trim().take(200)
        }

        private fun whenWords(p: SendProgress?, writtenAt: Long?, wallMs: Long, zone: ZoneId): String? {
            if (p != null && p.firstWall > 0) {
                val first = day(p.firstWall, wallMs, zone)
                val last = p.tryWall
                if (p.tries <= 1 || last <= 0 || clock(last, zone) == clock(p.firstWall, zone)) return first
                return "$first and ${clock(last, zone)}"
            }
            return writtenAt?.let { "Written " + day(it * 1000, wallMs, zone) }
        }

        /** "Today 10:42", "Yesterday 10:42", "26 Nov 10:42". */
        fun day(ms: Long, nowMs: Long, zone: ZoneId): String {
            val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val t = clock(ms, zone)
            return when (d) {
                today -> "Today $t"
                today.minusDays(1) -> "Yesterday $t"
                else -> DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(d) + " $t"
            }
        }

        fun clock(ms: Long, zone: ZoneId, seconds: Boolean = false): String =
            DateTimeFormatter.ofPattern(if (seconds) "HH:mm:ss" else "HH:mm").format(Instant.ofEpochMilli(ms).atZone(zone))

        private fun details(f: SendFacts, state: String, rows: List<Pair<String, String>>, tries: Int, wallMs: Long, zone: ZoneId, app: String): String {
            val full = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")
            fun at(ms: Long) = full.format(Instant.ofEpochMilli(ms).atZone(zone))
            val lines = ArrayList<String>()
            lines.add("Belfry: a send that did not go")
            lines.add("What: ${f.what.words}")
            lines.add("State: $state")
            for ((k, v) in rows) lines.add("$k: " + scrub(v, f.text))
            val p = f.progress
            if (p != null) {
                lines.add("Step: ${p.step.substringBefore(" of ")}")
                lines.add("Tries: ${maxOf(p.tries, tries)} (since Try again: ${p.round}), limit ${SendState.limitMs(p) / 1000} s")
                if (p.firstWall > 0) lines.add("First try: " + at(p.firstWall) + (p.firstSaid?.let { " → " + scrub(it, f.text) } ?: ""))
                if (p.tryWall > 0) lines.add("Last attempt: " + at(p.tryWall) + (p.lastSaid?.let { " → " + scrub(it, f.text) } ?: ""))
            } else lines.add("Tries: $tries")
            f.error?.let { lines.add("Error: " + scrub(it, f.text)) }
            lines.add("Connection: " + if (f.online) "online" else "offline")
            lines.add("Now: " + at(wallMs))
            lines.add("App: $app")
            return lines.joinToString("\n")
        }
    }
}

/**
 * An e-mail reply between "out" and the belfry's answer (UI-69; canvas send-email-waiting /
 * send-email-failed): once its events are accepted by the relay, "Sent to the belfry, waiting for
 * its answer" until the belfry's report (kind 7679); with no answer [CONFIRM_S] after it went out,
 * "The belfry did not confirm" with Try again (the SAME events again) / Discard.
 */
object MailConfirm {
    /** The lead, 2026-11-30 (the three apps): "The belfry did not confirm" only after 2 minutes with no report. */
    const val CONFIRM_S = 120L

    enum class State { WAITING, UNCONFIRMED }

    /** SENT_AT (seconds; null: not out yet), CONFIRMED: the belfry answered; null: nothing to say here. */
    fun state(sentAt: Long?, confirmed: Boolean, nowS: Long): State? = when {
        confirmed || sentAt == null -> null
        nowS - sentAt < CONFIRM_S -> State.WAITING
        else -> State.UNCONFIRMED
    }

    fun words(s: State): String = when (s) {
        State.WAITING -> SendWhy.EMAIL_WAITING
        State.UNCONFIRMED -> SendWhy.EMAIL_TITLE_UNCONFIRMED
    }
}
