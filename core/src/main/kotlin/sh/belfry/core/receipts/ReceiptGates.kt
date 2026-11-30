package sh.belfry.core.receipts

/**
 * The two switches of the receipt writers (receipts.md). Reading every receipt ships now; WRITING waits:
 * - [groupWriter]: the 38576 group writer, off until the web's live check on belfry.sh (receipts.md §8) is passed on by the lead.
 * - [privateWriter]: the 8576 writer (people conversations and private groups), off until the release gate (receipts.md §3).
 * These two are the only things to flip. Tests turn them on and back off.
 */
object ReceiptGates {
    @Volatile @JvmField var groupWriter: Boolean = false
    @Volatile @JvmField var privateWriter: Boolean = false
}

/** The setting's words (Messages canvas messages/ticks-setting; receipts.md §5). */
object ReceiptsText {
    const val LABEL = "Read receipts"
    const val SUB = "People see when you read their messages, and you see when they read yours (blue ticks)."
}
