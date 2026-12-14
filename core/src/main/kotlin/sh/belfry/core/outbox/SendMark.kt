package sh.belfry.core.outbox

/**
 * The one mark after the time under a message of mine (MSG-80…MSG-89; receipts.md §1; Messages canvas
 * "sending shown with ticks"). No words: a clock, one tick, two ticks (the first or both blue), or a red !.
 * The shapes differ, so a mark never says it by colour alone (e-ink).
 */
enum class SendMark {
    /** Not accepted by the belfry's relay yet: in the outbox, sending. */
    CLOCK,
    /** The belfry has it (the relay answered OK). */
    ONE,
    /** Delivered to at least one other person (for now: an e-mail whose report says delivered). */
    TWO,
    /** Some have read it (an e-mail: opened), not all. */
    TWO_FIRST_BLUE,
    /** Everyone has read it (an e-mail: every recipient opened it). */
    TWO_BLUE,
    /** Not sent (UI-66: a refusal, or past its time; an e-mail the belfry reported failed; never one only unconfirmed). */
    FAILED;

    /** The message stays faded while it shows this mark. */
    val faded: Boolean get() = this == CLOCK || this == FAILED
}

/** Where a message of mine is: it decides the words of the details and how far the mark can go. */
enum class SendPlace {
    /** A direct message to one person. */
    DM,
    /** A private conversation of several people. */
    GROUP,
    /** A channel or group on the groups relay. */
    CHANNEL,
    /** Notes to myself: only the clock, one tick or !. */
    NOTE,
    /** An e-mail (a direct e-mail, or a reply sent as a shared inbox). */
    EMAIL,
    /**
     * An answer to someone outside (docs/outside-messages.md §4; boards messages/outside-mark-sheet, -failed): one tick =
     * the belfry has it, two = a relay outside took it (its 7679), never read (no receipts go outside), ! = failed.
     */
    OUTSIDE,
}

/**
 * One other person of the conversation as this device knows them (seconds; null = not known). For an
 * e-mail, a recipient: [deliveredAt] from the belfry's report, [readAt] when they opened it, [failed]
 * when their mail refused it. [receiptsOff]: they share no read receipts (left out of "everyone").
 */
data class Recipient(
    val name: String,
    val deliveredAt: Long? = null,
    val readAt: Long? = null,
    val failed: Boolean = false,
    val receiptsOff: Boolean = false,
    /** Their app has written receipts here before (receipts.md §2: only then "Not picked up yet"). */
    val writes: Boolean = false,
    /** An e-mail recipient whose mail refused it: the server's words for them (a 7679 "Not delivered to a@b: …" line). */
    val reason: String? = null,
)

/** What the mark of one message of mine is computed from: facts the app already has. */
data class MarkFacts(
    val place: SendPlace,
    /** Not accepted by the relay yet (in the outbox, sending, held). */
    val waiting: Boolean = false,
    /**
     * The screens say "Not sent" (UI-66), a direct message refused for good, an e-mail reported failed. Never an e-mail the
     * belfry has not confirmed yet: the relay took it, so it stays at one tick (the lead, receipts.md 439d45b).
     */
    val failed: Boolean = false,
    /** The other people (an e-mail: its recipients), never me, never agents or reading guests. */
    val people: List<Recipient> = emptyList(),
    /** My read receipts are on (receipts.md §5; Me › Privacy, step 3): off, my messages stop at two grey ticks. */
    val receiptsOn: Boolean = true,
    /** A channel of more than 100 people: no receipts there, one tick at most. */
    val large: Boolean = false,
)

object SendMarks {
    /** More people than this in a channel: no receipts (receipts.md §2). */
    const val LARGE = 100

    fun of(f: MarkFacts): SendMark {
        if (f.failed) return SendMark.FAILED
        if (f.waiting) return SendMark.CLOCK
        if (f.large) return SendMark.ONE
        // Notes (MSG-106): my other devices; two grey = one has it, blue = one showed it; the setting never applies
        if (f.place == SendPlace.NOTE) return when {
            f.people.any { it.readAt != null } -> SendMark.TWO_BLUE
            f.people.any { it.deliveredAt != null } -> SendMark.TWO
            else -> SendMark.ONE
        }
        if (f.people.none { it.deliveredAt != null }) return SendMark.ONE
        if (!f.receiptsOn) return SendMark.TWO
        // "everyone" = the others who share read receipts; nobody shares: two grey ticks
        val counted = f.people.filter { !it.receiptsOff }
        val read = counted.count { it.readAt != null }
        return when {
            read == 0 -> SendMark.TWO
            read >= counted.size -> SendMark.TWO_BLUE
            else -> SendMark.TWO_FIRST_BLUE
        }
    }

    /** "Lina Moreau" → "Lina"; an address stays whole. */
    fun firstName(name: String): String = if (name.contains('@')) name else name.trim().substringBefore(' ').ifEmpty { name }

    /** What TalkBack says for the mark ("Read by Lina. Show details"). */
    fun label(mark: SendMark, f: MarkFacts): String = title(mark, f).let { t ->
        if (f.place == SendPlace.NOTE) return when (mark) {
            SendMark.TWO -> NOTE_DELIVERED
            SendMark.TWO_BLUE -> NOTE_SHOWN
            else -> t
        } + ". Show details"
        val one = f.people.singleOrNull()?.let { firstName(it.name) }
        val mail = f.place == SendPlace.EMAIL
        when (mark) {
            SendMark.TWO -> if (f.place == SendPlace.OUTSIDE) t else if (one != null && f.place != SendPlace.CHANNEL) "Delivered to $one" else t
            SendMark.TWO_BLUE -> if (one != null && f.place != SendPlace.CHANNEL) (if (mail) "Opened by $one" else "Read by $one") else if (mail) "Opened by everyone" else "Read by everyone"
            else -> t
        } + ". Show details"
    }

    /** A note's marks, said (MSG-106). */
    const val NOTE_DELIVERED = "On another device of yours"
    const val NOTE_SHOWN = "Shown on another device of yours"

    /** One tick on an e-mail (its steps' wording: "The belfry got it"). */
    const val MAIL_ONE = "The belfry got it"

    /** The details sheet's title for MARK: Not sent / Not sent yet / At the belfry (an e-mail: The belfry got it) / Delivered / Read / "Read by 1 of 3" / Opened… */
    fun title(mark: SendMark, f: MarkFacts): String {
        val mail = f.place == SendPlace.EMAIL
        val counted = f.people.filter { !it.receiptsOff }
        return when (mark) {
            SendMark.FAILED -> "Not sent"
            SendMark.CLOCK -> "Not sent yet"
            SendMark.ONE -> if (mail) MAIL_ONE else "At the belfry"
            SendMark.TWO -> if (f.place == SendPlace.OUTSIDE) sh.belfry.core.dm.Outside.SENT_TO_RELAYS else "Delivered"
            SendMark.TWO_FIRST_BLUE -> (if (mail) "Opened by " else "Read by ") + "${counted.count { it.readAt != null }} of ${counted.size}"
            SendMark.TWO_BLUE -> if (mail) "Opened" else "Read"
        }
    }
}
