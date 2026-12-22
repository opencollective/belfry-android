package sh.belfry.core.model

/**
 * CH-118 (open-belfry/server docs/requirements/channels.md; vectors/todo-everybody.json, belfry-ios 154bb01): a channel's to-do
 * given to everybody of its place. The reading is `World.readTasks` (Task.everybody / doneBy / openFor / doneForPlace), the
 * writing `Actions.giveTask`; here the words, as iOS's.
 */
object TodoEverybody {
    const val EVERYBODY = "Everybody"
    const val SUB = "Each person does it for themselves"
    /** Who a channel's activity line says it was given to. */
    const val RECEIVER = "everybody"
    const val GAVE = "gave it to everybody"
    const val TOOK_OFF = "took it off everybody"
    const val DID_IT = "did it"
    const val TOOK_BACK = "took back their done"

    /**
     * Under the title and in a row. In a closed or private group, of its members (TOTAL, its 39002): "Everybody · 2 of 4 done";
     * in an open channel (anyone of the belfry may read it, a total would mislead; the lead 2026-12-21): "Everybody · Open",
     * "Everybody · 2 done", mine counted too (the lead 2026-12-22: the tick already says I did it).
     */
    fun line(doneBy: Set<String>, total: Int? = null): String =
        "$EVERYBODY · " + when {
            total != null -> "${doneBy.size} of $total done"
            doneBy.isEmpty() -> "Open"
            else -> "${doneBy.size} done"
        }

    /** Whom the total counts: a closed or private group's members; null for an open channel or group. */
    fun total(g: Group?): Int? = g?.takeIf { it.closed || it.isPrivate }?.members?.size
}
