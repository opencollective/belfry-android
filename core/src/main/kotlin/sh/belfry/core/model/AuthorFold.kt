package sh.belfry.core.model

/**
 * MSG-111 (Xavier 2026-12-20; SPEC 19.83, iOS 5e09da1, server ab5bda26): a line holding only `---` (spaces around
 * allowed) is where its author folds the message. What is before it shows, then the pictures, then "Show more"; open,
 * the line is a thin rule, then the rest. Always, also the first time, short or long. Not in e-mail bodies.
 * A long message (MSG-92, Xavier 2026-12-30: "max 6-10 lines") is shortened too: [fold], a port of the web's `lib/fold.ts`.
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

    /** Where the author folds [text], whatever the length of what is before the line. */
    fun of(text: String): Split? = split(text)

    /** A message as it shows folded: [head], and what comes [after] its `---` (""). [cut]: nowhere to break, the screen cuts [head] after [CUT] lines. [whole]: all before the `---`. */
    data class Fold(val head: String, val after: String, val whole: String, val cut: Boolean)

    const val MAX = 10
    const val CUT = 8
    private val LONG_LINK = Regex("https?://\\S{34,}")

    /** How [text] folds where a line holds [width] characters; null: all of it shows. One "Show more" opens everything. */
    fun fold(text: String, width: Int = 40): Fold? {
        val s = split(text)
        val before = s?.before ?: text
        val lines = before.trim().split("\n")
        var code = false
        var rows = 0
        var at = 0
        for ((i, l) in lines.withIndex()) {
            if (l.trimStart().startsWith("```")) code = !code
            else if (!code && l.isBlank() && rows in 2..MAX) at = i // not after a greeting alone
            rows += maxOf(1, (l.trimEnd().replace(LONG_LINK, "x".repeat(34)).length + width - 1) / width)
        }
        if (rows <= MAX) return s?.let { Fold(it.before, it.after, it.before, false) }
        return Fold(if (at > 0) lines.subList(0, at).joinToString("\n").trimEnd() else before, s?.after.orEmpty(), before, at == 0)
    }

    /** What a short view of the message shows (a message link's box): the text before the line. */
    fun shown(text: String): String = of(text)?.before ?: text
}
