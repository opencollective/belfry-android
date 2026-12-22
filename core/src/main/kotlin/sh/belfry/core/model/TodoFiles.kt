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

    /** What is attached: how many pictures, and the other files by kind ("PDF" to 2). */
    data class Counts(val pictures: Int, val files: List<Pair<String, Int>>) {
        val fileCount: Int get() = files.sumOf { it.second }
        /** "1 PDF", "2 MP3"; "4 files" when there are more than two kinds; null without files. */
        val fileText: String? get() = if (files.isEmpty()) null else if (files.size > 2) "$fileCount files" else files.joinToString(" · ") { "${it.second} ${it.first}" }
        val none: Boolean get() = pictures == 0 && files.isEmpty()
    }
    fun counts(media: List<Media>): Counts {
        val (pics, others) = media.partition { it.isImage }
        return Counts(pics.size, others.groupingBy { tile(it) }.eachCount().toList())
    }

    /** "a picture", "3 pictures and a file" (the web's words). */
    fun words(media: List<Media>): String {
        val p = media.count { it.isImage }; val f = media.size - p
        return listOfNotNull(
            if (p == 0) null else if (p == 1) "a picture" else "$p pictures", if (f == 0) null else if (f == 1) "a file" else "$f files",
        ).joinToString(" and ")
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
