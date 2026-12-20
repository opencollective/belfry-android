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

    /**
     * A 2100 as read everywhere (CH-111, server channels.md bd623322; vectors/todo-files.json): the files from its `imeta`
     * tags, their addresses taken out of the content, trimmed, cut at 300 UTF-16 units; only files = the first file's name.
     * An address with no `imeta` stays in the title.
     */
    fun read(content: String, tags: List<List<String>>): Pair<String, List<Media>> {
        val media = Imeta.media(tags)
        val title = Imeta.textWithout(content, media).jsTrim().sliceUnits(300)
        return (title.ifEmpty { media.firstOrNull()?.name?.jsTrim()?.sliceUnits(300).orEmpty() }) to media
    }
}
