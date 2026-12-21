package sh.belfry.core.model

/**
 * CH-118 (open-belfry/server docs/requirements/channels.md; vectors/todo-everybody.json, belfry-ios 154bb01): a channel's to-do
 * given to everybody of its place. The reading is `World.readTasks` (Task.everybody / doneBy / openFor / doneForPlace), the
 * writing `Actions.giveTask`; here the words, as iOS's.
 */
object TodoEverybody {
    const val EVERYBODY = "Everybody"
    const val SUB = "Each person does it for themselves"
    const val GAVE = "gave it to everybody"
    const val TOOK_OFF = "took it off everybody"
    const val DID_IT = "did it"

    /** Under the title and in a row: "Everybody · Open", "Everybody · 2 done", "Everybody · Done by you" (iOS whoLine). */
    fun line(doneBy: Set<String>, me: String): String =
        "$EVERYBODY · " + when { me in doneBy -> "Done by you"; doneBy.isEmpty() -> "Open"; else -> "${doneBy.size} done" }
}
