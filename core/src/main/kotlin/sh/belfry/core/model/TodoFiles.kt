package sh.belfry.core.model

/** A to-do's own files (CH-111; To-dos column canvas todo-column/phone-all, -phone-todo). */
object TodoFiles {
    /** A file's tile on a row: its kind in capitals ("PDF"), from its name, else its MIME type; "FILE" when neither says. */
    fun tile(m: Media): String {
        val ext = m.name?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 4 && it.all(Char::isLetterOrDigit) }
            ?: m.url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 4 && it.all(Char::isLetterOrDigit) }
            ?: m.mime.substringAfter('/', "").substringAfterLast('.').substringAfterLast('-').takeIf { it.isNotEmpty() && it.length <= 4 && it.all(Char::isLetterOrDigit) }
        return ext?.uppercase() ?: "FILE"
    }
}
