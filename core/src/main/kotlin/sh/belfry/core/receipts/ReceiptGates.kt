package sh.belfry.core.receipts

/**
 * The two switches of the receipt writers (receipts.md). Reading every receipt ships; writing:
 * - [groupWriter]: the 38576 group writer. ON since 2026-11-30: the lead passed on the live check on the groups relay
 *   (receipts.md §8, open-belfry/server 164c5dc). A guest's write was never tested live (a failure there is silent by contract).
 * - [privateWriter]: the 8576 writer (people conversations and private groups). ON since 2026-12-04: the gate of
 *   receipts.md §3 lifted on Xavier's word (relayed by the lead); checked against iPhone's vectors/receipt-copies.json.
 * These two are the only things to flip. Tests that change one put it back as it ships.
 */
object ReceiptGates {
    @Volatile @JvmField var groupWriter: Boolean = true
    @Volatile @JvmField var privateWriter: Boolean = true
    /** My read marks (kind 30078, for my other devices): off = kept on this device; those of the others are still read. */
    @Volatile @JvmField var readMarks: Boolean = true
    /** A test app: nothing it shows as read leaves the device, to nobody. */
    fun nothingRead() { groupWriter = false; privateWriter = false; readMarks = false }
}

/** The setting's words (Messages canvas messages/ticks-setting; receipts.md §5). */
object ReceiptsText {
    const val LABEL = "Read receipts"
    const val SUB = "People see when you read their messages, and you see when they read yours (blue ticks)."
}
