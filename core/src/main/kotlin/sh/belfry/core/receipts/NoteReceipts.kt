package sh.belfry.core.receipts

/**
 * Notes to myself (MSG-106, receipts.md §3; vectors/receipt-copies.json "notes", belfry-ios fbd71aa): my other devices
 * answer a note with an 8576 whose one p = me, in format 3 only. Receipts count PER DEVICE, keyed by the signer of the
 * receipt's seal. The device that sealed the note ([sentBy]) never counts, and with no known sentBy the mark stays at
 * one tick. Only devices on my CURRENT list count ([myDevices]; empty = none, null = not filtered). At least one
 * device is enough: delivered at or after the note = two ticks, read at or after it = blue. The Read receipts setting
 * does not apply.
 */
object NoteReceipts {
    /** The mark of my note sent at AT ([sent]), from [receipts] by device. */
    fun mark(sent: Sent, at: Long, receipts: Map<String, Receipt>, sentBy: String?, myDevices: Collection<String>? = null): TickMark {
        if (sent == Sent.FAILED) return TickMark.FAILED
        if (sent == Sent.QUEUED) return TickMark.CLOCK
        if (sentBy == null) return TickMark.ONE
        val others = receipts.filterKeys { it != sentBy && (myDevices == null || it in myDevices) }.values
        return when {
            others.any { r -> (r.read as? ReadValue.At)?.at?.let { it >= at } == true } -> TickMark.BLUE
            others.any { it.delivered >= at } -> TickMark.TWO
            else -> TickMark.ONE
        }
    }

    /** A note as a receipt sees it: when it was written and the device that sealed it (null: not known). */
    data class Note(val at: Long, val device: String?)

    /**
     * What MY_DEVICE answers in Notes ("send" in the vectors; the lead 2026-12-14): delivered = the newest note from my
     * OTHER devices; read = the newest of those at or before [shown], this device's own mark of what it put on screen
     * (never the synced read state). Its own notes and notes of no known device are never answered: null = no receipt.
     */
    fun answer(notes: List<Note>, myDevice: String, shown: Long): Receipt? {
        val theirs = notes.filter { it.device != null && it.device != myDevice }
        val delivered = theirs.maxOfOrNull { it.at } ?: return null
        return Receipt(delivered, ReadValue.At(theirs.filter { it.at <= shown }.maxOfOrNull { it.at } ?: 0L))
    }

    /** A receipt rumor of Notes: written by me, its p tags exactly me, no group. */
    fun isNotesReceipt(author: String, tags: List<List<String>>, me: String): Boolean =
        author == me && tags.none { it.firstOrNull() == "h" } && tags.filter { it.firstOrNull() == "p" }.map { it.getOrNull(1) } == listOf(me)
}
