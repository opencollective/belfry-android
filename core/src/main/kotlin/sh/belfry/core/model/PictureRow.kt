package sh.belfry.core.model

/**
 * MSG-108 (open-belfry/server docs/requirements/messages.md, Xavier 2026-12-15): the pictures of a message stand in ONE
 * row, each in its own shape (no square crop, no grid, no "+N"), all of the same height; the row scrolls sideways when
 * they don't fit. The imeta's `dim` sizes a picture before it has loaded. Everywhere a message has pictures.
 *
 * Sizes are in dp (boards one-shape/channel-pictures, messages/attach-thread, messages/email-pictures; One shape v19,
 * Messages v82, E-mail v33). One picture alone is drawn larger: it fits [ONE_W] × [ONE_H] keeping its shape. The row runs
 * to the screen's edge (or the e-mail card's): the last picture is cut by that edge.
 */
object PictureRow {
    /** The row's height when it holds two pictures or more: a channel, a thread, an e-mail. */
    const val ROW_H = 140f
    /** The same in a conversation with people (messages/attach-thread). */
    const val ROW_H_DM = 150f
    /** One picture alone fits this box. */
    const val ONE_W = 250f
    const val ONE_H = 250f
    /** Between two pictures. */
    const val GAP = 6f
    /** Before its size is known (no `dim`, not loaded yet). */
    const val UNKNOWN = 4f / 3f
    /** A sliver or a panorama is drawn whole inside a box of these bounds (letterboxed, never cut). */
    const val MIN_RATIO = 0.25f
    const val MAX_RATIO = 4f

    /** Width / height from a `dim` (or a decoded picture), null when either side is missing or not positive. */
    fun ratio(w: Int?, h: Int?): Float? = if (w != null && h != null && w > 0 && h > 0) w.toFloat() / h else null

    /** The box of each picture, in dp: (width, height). The height is the same for all; the widths follow the shapes. */
    fun boxes(ratios: List<Float?>, rowH: Float = ROW_H): List<Pair<Float, Float>> {
        val r = ratios.map { (it ?: UNKNOWN).coerceIn(MIN_RATIO, MAX_RATIO) }
        if (r.size == 1) {
            val one = r[0]
            // as wide as it may be, then lowered if it would stand taller than ONE_H
            val w = minOf(ONE_W, ONE_H * one)
            return listOf(w to w / one)
        }
        return r.map { rowH * it to rowH }
    }

    /** What a screen reader says for picture [i] (from 0) of [n]; a tap opens it full size. */
    fun label(i: Int, n: Int): String = if (n <= 1) "Picture" else "Picture ${i + 1} of $n"

    /** What a screen reader says for a row of [n] pictures (two or more). */
    fun rowLabel(n: Int): String = "$n pictures, scroll sideways for more"
}
