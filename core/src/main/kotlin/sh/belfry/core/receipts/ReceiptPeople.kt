package sh.belfry.core.receipts

import sh.belfry.core.model.World
import sh.belfry.core.model.isAgent
import sh.belfry.core.outbox.Recipient

/**
 * Who counts for the mark of one message of mine, with what the receipts say (receipts.md §1, §2): the other members
 * of the group (or people of the conversation), never reading guests, agents only in a conversation with nobody else
 * ([Receipts.counted], MSG-109); a group of more than 100 has none.
 * BOOK is [sh.belfry.core.engine.ReceiptBook]'s state.
 */
object ReceiptPeople {
    data class Facts(val people: List<Recipient>, val large: Boolean)

    /** My message created at AT in GROUP_ID (a thread reply: ROOT). */
    fun group(world: World, groupId: String, at: Long, root: String?, book: Map<String, Map<String, Seen>>, myOff: Boolean): Facts {
        val g = world.group(groupId) ?: return Facts(emptyList(), false)
        val me = world.me
        if (g.members.size > Receipts.MAX_MEMBERS) return Facts(emptyList(), true)
        val others = g.members.filter { it != me }
        val m = MarkInput(
            Where.CHANNEL, Sent.OK, at, root, others, agents = others.filter { world.isAgent(it) }.toSet(),
            reading = g.reading + world.readingOnly, members = g.members.size, myReceiptsOff = myOff,
        )
        val seen = book["g:$groupId"].orEmpty().filterKeys { it in g.members }
        return Facts(Receipts.recipients(m, seen) { world.displayName(it) }, false)
    }

    /** My message created at AT in people conversation CONV with PEERS (never me). */
    fun conversation(world: World, conv: String, peers: List<String>, at: Long, book: Map<String, Map<String, Seen>>, myOff: Boolean): List<Recipient> {
        val m = MarkInput(Where.PEOPLE, Sent.OK, at, null, peers, agents = peers.filter { world.isAgent(it) }.toSet(), myReceiptsOff = myOff)
        val seen = book["d:$conv"].orEmpty().filterKeys { it in peers }
        return Receipts.recipients(m, seen) { world.displayName(it) }
    }

    /**
     * A note's "recipients" (MSG-106, [NoteReceipts]): my devices that answered it, one per receipt signer at Notes'
     * place (the book keys Notes by device), never the note's WRITER, only devices on my current list ([myDevices];
     * empty = none, null = not filtered); none when the writer is unknown (one tick).
     */
    fun notes(conv: String, at: Long, book: Map<String, Map<String, Seen>>, writer: String?, myDevices: Collection<String>? = null): List<Recipient> {
        if (writer == null) return emptyList()
        return book["d:$conv"].orEmpty().filterKeys { it != writer && (myDevices == null || it in myDevices) }.values.map { s ->
            val r = s.receipt
            Recipient(NOTE_DEVICE,
                deliveredAt = if (r.delivered >= at) s.deliveredBy(at) ?: r.delivered else null,
                readAt = if (r.readAt >= at) s.readBy(at) ?: r.readAt else null)
        }
    }

    /** What a note's other device is called in its details. */
    const val NOTE_DEVICE = "Another device of yours"

    /**
     * An e-mail's recipients from the belfry's reports (receipts.md §4): RCPTS (To and Cc, never mine), delivered when
     * the 7679 says delivered (a "Not delivered to a@b: …" line in its DETAILS fails that one), opened from the 8577s.
     */
    fun email(rcpts: List<Pair<String, String>>, status: String?, details: String?, reportAt: Long?, opened: Map<String, Long>, fallbackAt: Long): List<Recipient> {
        val refused = reasonsIn(details)
        return rcpts.map { (address, name) ->
            val a = address.lowercase()
            val failed = status == "failed" || a in refused
            val delivered = status == "delivered" && !failed
            Recipient(name.ifEmpty { address }, deliveredAt = if (delivered) reportAt ?: fallbackAt else null,
                readAt = if (delivered) opened[a] else null, failed = failed, reason = refused[a]?.takeIf { it.isNotEmpty() })
        }
    }

    private val NOT_DELIVERED = Regex("Not delivered to ([^\\s:]+@[^\\s:]+):", RegexOption.IGNORE_CASE)
    private val NOT_DELIVERED_LINE = Regex("Not delivered to ([^\\s:]+@[^\\s:]+):[ \\t]*([^\\n]*)", RegexOption.IGNORE_CASE)

    /** Each refused address of a 7679's details with the server's words for it ("Not delivered to a@b: 552 mailbox full"). */
    fun reasonsIn(details: String?): Map<String, String> =
        if (details.isNullOrEmpty()) emptyMap()
        else NOT_DELIVERED_LINE.findAll(details).associate { it.groupValues[1].lowercase().trimEnd('.', ',', ';') to it.groupValues[2].trim() }

    /** The addresses a 7679's details say were not delivered ("Not delivered to a@b: …", one per line). */
    fun refusedIn(details: String?): Set<String> =
        if (details.isNullOrEmpty()) emptySet() else NOT_DELIVERED.findAll(details).map { it.groupValues[1].lowercase().trimEnd('.', ',', ';') }.toSet()
}
