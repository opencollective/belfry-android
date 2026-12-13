package sh.belfry.core.outbox

/** How far a step of a send got. */
enum class StepState { DONE, WAITING, NOT_YET, FAILED }

/**
 * One step of the send details: Sent · Arrived at the belfry · Delivered · Read (e-mail: Sent · The belfry got it ·
 * Delivered to Lou's mail · Opened). [right]: its time, "waiting", "not yet", or nothing. [sub]: the one short line
 * under it that says why it waits or failed (never a summary sentence).
 */
data class SendStep(val label: String, val state: StepState, val right: String? = null, val sub: String? = null)

/** A row of People / Recipients: the name and "Read 10:46" / "Delivered 10:40" / "Waiting". */
data class PersonLine(val name: String, val state: String)

/**
 * The details sheet of one message of mine (Messages canvas messages/ticks-sheet-*): the big mark and its title, the
 * "Message to Lina Moreau · Today" line, the steps, a second group only after an error or retries (Attempts, Last attempt,
 * Connection), People, and whether Try again / Discard / Copy details show ([actions]; Try again only with [canRetry]).
 */
data class SendDetails(
    val mark: SendMark,
    val title: String,
    val what: String,
    val steps: List<SendStep>,
    val facts: List<Pair<String, String>> = emptyList(),
    val peopleTitle: String? = null,
    val people: List<PersonLine> = emptyList(),
    val actions: Boolean = false,
    val canRetry: Boolean = false,
)

/**
 * What the details are made of: the mark's facts and what else the app knows. Times are Unix seconds except
 * [lastTryWall] (ms). [error]: the outbox item's error / a direct message's failed words / the last try's words, as
 * they came (scrubbed here: never a key, an address, a link or the message's [text] in the sheet).
 */
data class DetailsFacts(
    val mark: MarkFacts,
    /** "Message to Lina Moreau", "Message in #garden", "E-mail to Lou (lou@…)": [SendDetailsText.what]. */
    val what: String,
    /** "Today", "Yesterday", "26 Nov". */
    val day: String,
    val writtenAt: Long,
    /** When the relay (an e-mail: the belfry) accepted it; null: not known (then [writtenAt]). */
    val arrivedAt: Long? = null,
    val error: String? = null,
    /** The trace's step while it is still being sent ("signing", "uploading 2.2 of 4.8 MB"…); null: not known. */
    val step: String? = null,
    /** Tries that ended without going (the outbox's count or the trace's), and how many of them the person tapped. */
    val tries: Int = 0,
    val byYou: Int = 0,
    val lastTryWall: Long = 0,
    val online: Boolean = true,
    val offlineSince: Long? = null,
    /** "Wi-Fi, good" / "None since 10:42": [SendDetailsText.connection]. */
    val connection: String? = null,
    /** E-mail: the belfry's 7679 status, its words and when it wrote it. */
    val mailStatus: String? = null,
    val mailWords: String? = null,
    val mailAt: Long? = null,
    /** E-mail: out for [MailConfirm.CONFIRM_S] with no answer from the belfry while online: one tick, Try again / Discard offered. */
    val unconfirmed: Boolean = false,
    /** Try again can do something (MSG-82: a message with no send job left that can't be written again: Discard only). */
    val retryable: Boolean = true,
    val text: String = "",
    /** Now (seconds), for "Not picked up yet" two minutes after the belfry took it; null: never said. */
    val now: Long? = null,
)

/** Every word of the send details (the same on the three apps; Messages canvas "sending shown with ticks"). */
object SendDetailsText {
    const val SENT = "Sent"
    const val ARRIVED = "Arrived at the belfry"
    const val MAIL_ARRIVED = "The belfry got it"
    const val REFUSED = "Refused by the belfry"
    const val WAITING = "waiting"
    const val NOT_YET = "not yet"
    const val RECEIPTS_OFF = "Read receipts are off"
    const val LARGE = "No receipts in a channel of more than 100 people"
    const val OPENED_CAVEAT = "Mail programs may fetch or block pictures on their own, so this can be wrong"
    /** The Delivered step of an e-mail the relay took, with no report from the belfry 2 minutes later (still one grey tick). */
    const val UNCONFIRMED = "The belfry has not confirmed yet"
    /** receipts.md §2: on the Delivered step, only for someone whose app writes receipts, 2 minutes after the belfry took it. */
    const val NOT_PICKED_UP = "Not picked up yet: the phone may be off or offline"
    const val NOT_PICKED_UP_ROW = "Not picked up yet"
    const val PICKUP_S = 120L
    const val PEOPLE = "People"
    const val RECIPIENTS = "Recipients"
    // Messages v45 (the iPhone's words): "Attempts", "Last attempt", "2 automatic"; a Belfry status row after Connection
    const val TRIES = "Attempts"
    const val LAST_TRY = "Last attempt"
    const val CONNECTION = "Connection"
    const val BELFRY_STATUS = "Belfry status"
    const val CHECK = "Check ›"
    /** The belfry's status page, shown as "<domain>/status" and opened as https://. */
    fun statusPage(domain: String): String = domain.trim().trimEnd('/') + "/status"

    /** The line under the title, before " · Today". */
    fun what(place: SendPlace, name: String): String = when (place) {
        SendPlace.CHANNEL -> "Message in #$name"
        SendPlace.NOTE -> "Note to yourself"
        SendPlace.EMAIL -> "E-mail to $name"
        else -> "Message to $name"
    }

    /** "Wi-Fi, good", "Good", "Connecting", "None since 10:42", "None". */
    fun connection(online: Boolean, connected: Boolean, transport: String?, offlineSince: String?): String = when {
        !online -> if (offlineSince != null) "None since $offlineSince" else "None"
        !connected -> if (transport != null) "$transport, connecting" else "Connecting"
        transport != null -> "$transport, good"
        else -> "Good"
    }

    /** "3 · 2 automatic, 1 by you", "2", "none yet". */
    fun tries(total: Int, byYou: Int): String {
        if (total <= 0) return "none yet"
        val you = byYou.coerceIn(0, total)
        return if (you == 0) "$total" else "$total · ${total - you} automatic, $you by you"
    }

    /**
     * A relay's refusal in fixed words by its prefix ([RelayRefusal]; the lead, 2026-12-10): never the relay's own
     * text, which Copy details alone carries. TEXT is no longer needed (kept for the callers).
     */
    fun refusal(words: String, text: String = ""): String = RelayRefusal.words(words)

    /** What a send still on this phone waits for, in one short line. */
    fun waiting(step: String?, online: Boolean, offlineSince: String?): String? = when {
        !online -> if (offlineSince != null) "No connection since $offlineSince" else "No connection"
        step == null -> null
        step == SendState.STEP_PREPARE -> "Encrypting it on this phone"
        else -> "Waiting for " + SendWhy.waitingFor(step).replaceFirstChar { it.lowercase() }
    }
}

object SendDetailsBuilder {
    /**
     * The details of one message of mine. TIME: a time of day for seconds ("10:42 AM"); SECONDS: with the seconds
     * for a wall-clock ms ("10:43:40").
     */
    fun of(f: DetailsFacts, time: (Long) -> String, seconds: (Long) -> String): SendDetails {
        val mark = SendMarks.of(f.mark)
        val m = f.mark
        val mail = m.place == SendPlace.EMAIL
        val outside = m.place == SendPlace.OUTSIDE
        val steps = ArrayList<SendStep>()
        steps.add(SendStep(SendDetailsText.SENT, StepState.DONE, time(f.writtenAt)))
        val offline = f.offlineSince?.let(time)
        // a mail the belfry accepted is "at the belfry" even when its delivery failed later
        val arrived = mark != SendMark.CLOCK && !(mark == SendMark.FAILED && !((mail || outside) && f.arrivedAt != null && f.error == null))
        val arrivedLabel = if (mail) SendDetailsText.MAIL_ARRIVED else SendDetailsText.ARRIVED
        when {
            mark == SendMark.CLOCK -> steps.add(SendStep(arrivedLabel, StepState.WAITING, SendDetailsText.WAITING, SendDetailsText.waiting(f.step, f.online, offline)))
            !arrived -> steps.add(failedArrival(f, arrivedLabel, offline, time))
            else -> steps.add(SendStep(arrivedLabel, StepState.DONE, time(f.arrivedAt ?: f.writtenAt)))
        }
        val failedHere = mark == SendMark.FAILED
        if (m.place != SendPlace.NOTE) {
            if (mail) mailSteps(f, arrived, failedHere, steps, time)
            else if (outside) outsideSteps(f, arrived, failedHere, steps, time)
            else receiptSteps(f, arrived, failedHere, steps, time)
        }

        val total = maxOf(f.tries, 0)
        // the lead (receipts.md, 439d45b): an unconfirmed e-mail stays at one tick, with Try again (the same events) and Discard
        val unconfirmed = m.place == SendPlace.EMAIL && f.unconfirmed && mark == SendMark.ONE
        val actions = mark == SendMark.FAILED || (mark == SendMark.CLOCK && total > 0) || unconfirmed
        val facts = ArrayList<Pair<String, String>>()
        // an outside answer the belfry reported failed: the step says why; nothing was tried here (Discard only)
        val reported = outside && f.mailStatus == REPORT_FAILED && arrived
        if (actions && !reported) {
            facts.add(SendDetailsText.TRIES to SendDetailsText.tries(total, f.byYou))
            if (f.lastTryWall > 0) {
                val e = f.error
                val how = when {
                    e == null -> if (mark == SendMark.CLOCK) "running" else "no answer in time"
                    refused(e) -> "refused"
                    else -> SendWhy.short(e, f.text)
                }
                facts.add(SendDetailsText.LAST_TRY to seconds(f.lastTryWall) + " · " + how)
            }
            // Connection only for a message not at the belfry yet (the clock, or failed before the relay took it)
            if (!arrived) f.connection?.let { facts.add(SendDetailsText.CONNECTION to it) }
        }

        // People only once it is at the belfry (the boards: never on the clock or a failed message, where everyone
        // would read "Waiting" and push Try again / Discard out of sight)
        val several = m.people.size > 1 && mark != SendMark.CLOCK && mark != SendMark.FAILED
        val late = f.now != null && mark != SendMark.CLOCK && mark != SendMark.FAILED && f.now - (f.arrivedAt ?: f.writtenAt) >= SendDetailsText.PICKUP_S
        val people = if (several) personLines(m, mail, time, late) else emptyList()
        return SendDetails(
            mark = mark, title = SendMarks.title(mark, m), what = f.what + " · " + f.day, steps = steps, facts = facts,
            peopleTitle = if (several) (if (mail) SendDetailsText.RECIPIENTS else SendDetailsText.PEOPLE) else null, people = people,
            actions = actions, canRetry = actions && f.retryable,
        )
    }

    /** A refusal for good (not a lost connection, the signer, a duplicate or an upload). */
    fun refused(e: String): Boolean = !Outbox.connectionDown(e) && !Outbox.signerDown(e) && Outbox.classify(e) != ErrorClass.DUPLICATE &&
        !e.startsWith("upload failed")

    private fun failedArrival(f: DetailsFacts, label: String, offline: String?, time: (Long) -> String): SendStep {
        val e = f.error?.takeIf { it.isNotEmpty() }
        val at = if (f.lastTryWall > 0) time(f.lastTryWall / 1000) else null
        if (e != null && refused(e)) {
            return SendStep(SendDetailsText.REFUSED, StepState.FAILED, at, SendDetailsText.refusal(e, f.text))
        }
        val sub = when {
            e == null && !f.online -> if (offline != null) "No connection since $offline" else "No connection"
            e == null -> "No answer within ${SendState.span(SendState.TRY_MS)}"
            Outbox.signerDown(e) -> "Your signer did not answer"
            e == "connection closed" -> "The connection was lost"
            Outbox.connectionDown(e) -> "The belfry did not answer in time"
            e.startsWith("upload failed") -> "The file could not be uploaded"
            else -> SendDetailsText.refusal(e, f.text)
        }
        return SendStep(label, StepState.FAILED, at, sub)
    }

    private fun receiptSteps(f: DetailsFacts, arrived: Boolean, failed: Boolean, steps: MutableList<SendStep>, time: (Long) -> String) {
        val m = f.mark
        if (m.large) {
            steps.add(SendStep("Delivered", StepState.NOT_YET, null, SendDetailsText.LARGE))
            return
        }
        val one = m.people.singleOrNull()?.takeIf { m.place != SendPlace.CHANNEL }?.let { SendMarks.firstName(it.name) }
        val n = m.people.size
        val delivered = m.people.filter { it.deliveredAt != null }
        val dLabel = when {
            one != null -> "Delivered to $one"
            delivered.isNotEmpty() -> "Delivered to ${delivered.size} of $n"
            else -> "Delivered"
        }
        val dState = when {
            delivered.isNotEmpty() -> StepState.DONE
            arrived -> StepState.WAITING
            else -> StepState.NOT_YET
        }
        val dRight = when (dState) {
            StepState.DONE -> time(delivered.maxOf { it.deliveredAt!! })
            StepState.WAITING -> SendDetailsText.WAITING
            else -> null
        }
        val late = f.now != null && arrived && f.now - (f.arrivedAt ?: f.writtenAt) >= SendDetailsText.PICKUP_S
        // "Not picked up yet" (Messages canvas v29, as built on the web, chat 9bb62c2): nobody has it 2 minutes after the belfry
        // took it, and someone waited for has sent receipts before; one person, a group or a channel alike
        val dSub = if (dState == StepState.WAITING && late && delivered.isEmpty() && m.people.any { it.writes }) SendDetailsText.NOT_PICKED_UP else null
        steps.add(SendStep(dLabel, dState, dRight, dSub))
        if (failed) return // the board: after a failure, the step after it and no further
        if (!m.receiptsOn) {
            steps.add(SendStep("Read", StepState.NOT_YET, null, SendDetailsText.RECEIPTS_OFF))
            return
        }
        val counted = m.people.filter { !it.receiptsOff }
        val read = counted.filter { it.readAt != null }
        val rLabel = when {
            one != null -> "Read by $one"
            read.isNotEmpty() -> "Read by ${read.size} of ${counted.size}"
            else -> "Read"
        }
        val rState = if (read.isNotEmpty()) StepState.DONE else StepState.NOT_YET
        val rRight = when {
            read.isNotEmpty() -> time(read.maxOf { it.readAt!! })
            delivered.isNotEmpty() -> SendDetailsText.NOT_YET
            else -> null
        }
        steps.add(SendStep(rLabel, rState, rRight))
    }

    private fun mailSteps(f: DetailsFacts, arrived: Boolean, failed: Boolean, steps: MutableList<SendStep>, time: (Long) -> String) {
        val m = f.mark
        val one = m.people.singleOrNull()?.let { SendMarks.firstName(it.name) }
        val n = m.people.size
        val delivered = m.people.count { it.deliveredAt != null }
        val words = f.mailWords?.takeIf { it.isNotBlank() }?.let { SendWhy.scrub(it, f.text) }
        val at = f.mailAt?.let(time)
        val reportFailed = f.mailStatus == REPORT_FAILED && arrived
        val step = when {
            reportFailed -> SendStep(
                if (one != null) "Refused by $one's mail" else "Refused by their mail", StepState.FAILED, at,
                // plain words first, the server's in parentheses (canvas ticks-sheet-email-failed)
                SmtpWords.plain(one ?: "", m.people.singleOrNull()?.reason ?: f.mailWords, f.text),
            )
            // the reason sits under its step: Delivered keeps its label, greyed, no time
            f.unconfirmed && arrived && delivered == 0 -> SendStep(if (one != null) "Delivered to $one's mail" else "Delivered", StepState.NOT_YET, null, SendDetailsText.UNCONFIRMED)
            delivered > 0 -> SendStep(if (one != null) "Delivered to $one's mail" else "Delivered to $delivered of $n", StepState.DONE, at ?: time(f.arrivedAt ?: f.writtenAt))
            f.mailStatus == REPORT_DELAYED && arrived -> SendStep(if (one != null) "Delivered to $one's mail" else "Delivered", StepState.WAITING, SendDetailsText.WAITING,
                words ?: "Delayed: the mail server tries again")
            arrived -> SendStep(if (one != null) "Delivered to $one's mail" else "Delivered", StepState.WAITING, SendDetailsText.WAITING)
            else -> SendStep(if (one != null) "Delivered to $one's mail" else "Delivered", StepState.NOT_YET)
        }
        steps.add(step)
        if (failed) return
        if (!m.receiptsOn) {
            steps.add(SendStep("Opened", StepState.NOT_YET, null, SendDetailsText.RECEIPTS_OFF))
            return
        }
        val opened = m.people.filter { it.readAt != null }
        val label = when {
            one != null -> "Opened by $one"
            opened.isNotEmpty() -> "Opened by ${opened.size} of $n"
            else -> "Opened"
        }
        steps.add(
            SendStep(
                label, if (opened.isNotEmpty()) StepState.DONE else StepState.NOT_YET,
                if (opened.isNotEmpty()) time(opened.maxOf { it.readAt!! }) else if (delivered > 0) SendDetailsText.NOT_YET else null,
                if (delivered > 0) SendDetailsText.OPENED_CAVEAT else null,
            ),
        )
    }

    /**
     * An answer to someone outside (boards messages/outside-mark-sheet, -failed): Sent to their relays (the belfry's 7679;
     * failed = its code in fixed words), then Read, never known: no read receipts go outside.
     */
    private fun outsideSteps(f: DetailsFacts, arrived: Boolean, failed: Boolean, steps: MutableList<SendStep>, time: (Long) -> String) {
        val at = f.mailAt?.let(time)
        val step = when {
            f.mailStatus == REPORT_FAILED && arrived -> SendStep(sh.belfry.core.dm.Outside.failWords(f.mailWords), StepState.FAILED, at)
            f.mailStatus == REPORT_DELIVERED -> SendStep(sh.belfry.core.dm.Outside.SENT_TO_RELAYS, StepState.DONE, at ?: time(f.arrivedAt ?: f.writtenAt))
            arrived -> SendStep(sh.belfry.core.dm.Outside.SENT_TO_RELAYS, StepState.WAITING, SendDetailsText.WAITING)
            else -> SendStep(sh.belfry.core.dm.Outside.SENT_TO_RELAYS, StepState.NOT_YET)
        }
        steps.add(step)
        if (failed) return
        steps.add(SendStep("Read", StepState.NOT_YET, null, sh.belfry.core.dm.Outside.NO_RECEIPTS))
    }

    /** People / Recipients: read (opened) first, then delivered, then the others. */
    private fun personLines(m: MarkFacts, mail: Boolean, time: (Long) -> String, late: Boolean = false): List<PersonLine> =
        m.people.sortedWith(compareBy({ if (it.readAt != null && m.receiptsOn) 0 else if (it.deliveredAt != null) 1 else 2 }, { it.readAt ?: it.deliveredAt ?: Long.MAX_VALUE }))
            .map { p ->
                PersonLine(
                    p.name,
                    when {
                        p.failed -> if (mail && p.reason != null) SmtpWords.plain(SendMarks.firstName(p.name), p.reason) else "Refused"
                        p.readAt != null && m.receiptsOn -> (if (mail) "Opened " else "Read ") + time(p.readAt)
                        p.deliveredAt != null -> "Delivered " + time(p.deliveredAt)
                        late && p.writes && !mail -> SendDetailsText.NOT_PICKED_UP_ROW
                        else -> "Waiting"
                    },
                )
            }

    /** The belfry's report words (kind 7679), as in [sh.belfry.core.dm.Report]. */
    const val REPORT_FAILED = "failed"
    const val REPORT_DELAYED = "delayed"
    const val REPORT_DELIVERED = "delivered"
}
