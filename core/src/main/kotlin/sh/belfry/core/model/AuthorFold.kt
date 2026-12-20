package sh.belfry.core.model

/**
 * MSG-111 (Xavier 2026-12-20; SPEC 19.83, iOS 5e09da1, server ab5bda26): a line holding only `---` (spaces around
 * allowed) is where its author folds the message. What is before it shows, then the pictures, then "Show more"; open,
 * the line is a thin rule, then the rest. Always, also the first time and for a short message. Only when the line comes
 * before the place the message would fold anyway (about 600 characters or 12 lines). Not in e-mail bodies.
 */
object AuthorFold {
    data class Split(val before: String, val after: String)

    const val MORE = "Show more"
    const val LESS = "Show less"

    /** The first `---` line outside a code block (between ``` fences); null: none, or nothing before it. */
    fun split(text: String): Split? {
        val lines = text.split("\n")
        var inCode = false
        for ((i, raw) in lines.withIndex()) {
            val l = raw.trim { it == '\r' || (it.isWhitespace() && it != '\n') }
            if (l.startsWith("```")) { inCode = !inCode; continue }
            if (inCode || l != "---") continue
            val before = lines.subList(0, i).joinToString("\n").trim()
            val after = lines.subList(i + 1, lines.size).joinToString("\n").trim()
            return if (before.isEmpty()) null else Split(before, after)
        }
        return null
    }

    /** Longer than a screen's worth: about 600 characters or 12 lines (iOS `SeenLong.isLong`). */
    fun isLong(text: String): Boolean = text.codePointCount(0, text.length) > 600 || text.count { it == '\n' } > 12

    /** Where the author folds [text]: only when that comes before the place it would fold anyway. */
    fun of(text: String): Split? = split(text)?.takeIf { !isLong(it.before) }

    /** What a short view of the message shows (a message link's box): the text before the line. */
    fun shown(text: String): String = of(text)?.before ?: text
}
