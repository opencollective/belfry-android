package sh.belfry.app.ui.kit

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.OneShape

/**
 * One item of a header's icon row (docs/one-shape.md 2): a one-colour icon and a short text
 * ("3", "From Lou", "Thu 4 Dec · 7 PM"). [key] is its kind for the drop order
 * ([OneShape.DROP_ORDER]: owner, files, todos, photos, comments, pinned; "lead" and "people" stay);
 * [spoken] is the full label for screen readers ("3 open to-dos"). Leave an item out at zero.
 */
data class RowItem(
    val key: String,
    val icon: ImageVector?,
    val text: String,
    val spoken: String,
    val lead: Boolean = false,
    /** In the text colour, medium weight (a to-do's assignee); otherwise the row's grey. */
    val strong: Boolean = false,
    /** Its own colour, also in semi-bold (an event's "✓ Going": green); null = the row's colour or the lead's. */
    val tint: Color? = null,
    /** A link (a public channel's address, CH-100): opens in the browser, not the header; cut with "…", never dropped. */
    val href: String? = null,
    /** A ring filling with it (0..1) in place of the icon: an agent's to-dos done today of today's (CH-105). */
    val progress: Float? = null,
)

/** The lead item's colour: blue on both themes, also set in semi-bold (e-ink: weight carries it, not hue). */
@Composable
fun leadColor(): Color = if (Belfry.colors.isDark) Color(0xFF7CB4FF) else Color(0xFF1D5FD1)

/**
 * The header's second line: items in one row that never clips. When they don't fit, items leave by
 * [OneShape.fitRow]'s order; the rest keep their places.
 */
@Composable
fun IconRow(items: List<RowItem>, modifier: Modifier = Modifier, color: Color = Belfry.colors.muted) {
    if (items.isEmpty()) return
    val gapPx = 10
    val lead = leadColor()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Layout(
        modifier = modifier.testTag("icon-row"),
        content = {
            for (it in items) {
                val tint = it.tint ?: if (it.lead) lead else if (it.strong) Belfry.colors.text else color
                val link = it.href
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.testTag("row-item-${it.key}")
                        .then(if (link != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open the public page") { uri.openUri(link) } else Modifier)
                        .then(if (link != null) Modifier.semantics(mergeDescendants = true) { contentDescription = it.spoken } else Modifier.clearAndSetSemantics { contentDescription = it.spoken }),
                ) {
                    val p = it.progress
                    if (p != null) {
                        ProgressRing(p, tint, 14.dp)
                        if (it.text.isNotEmpty()) Spacer(Modifier.width(4.dp))
                    } else if (it.icon != null) {
                        Icon(it.icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                        if (it.text.isNotEmpty()) Spacer(Modifier.width(3.dp))
                    }
                    if (it.text.isNotEmpty()) Text(
                        it.text, color = tint, fontSize = 13.sp, maxLines = 1, overflow = if (link != null || it.key == "community") TextOverflow.Ellipsis else TextOverflow.Clip,
                        textDecoration = if (link != null) androidx.compose.ui.text.style.TextDecoration.Underline else null,
                        fontWeight = if (it.lead || it.tint != null) FontWeight.SemiBold else if (it.strong) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val gap = (gapPx * density).toInt()
        val free = constraints.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity)
        // a link (the public address) takes at most 60% of the row and is cut with "…" (CH-100)
        val linkMax = if (constraints.hasBoundedWidth) (constraints.maxWidth * 0.6f).toInt() else androidx.compose.ui.unit.Constraints.Infinity
        val placeables = measurables.mapIndexed { i, m -> m.measure(if (items[i].href != null || items[i].key == "community") free.copy(maxWidth = linkMax) else free) }
        val indexed = placeables.indices.toList()
        val budget = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val kept = OneShape.fitRow(indexed, { items[it].key }, { placeables[it].width }, gap, budget).toMutableList()
        // beyond the shared order (a kind it doesn't name, like a channel's 📅): the last such item
        // leaves next, so nothing is ever drawn past the row's end; lead and people still stay
        fun total() = kept.sumOf { placeables[it].width } + gap * (kept.size - 1).coerceAtLeast(0)
        while (total() > budget) {
            val i = kept.indexOfLast { items[it].key != "lead" && items[it].key != "people" && items[it].key != "public" && items[it].key != "community" }
            if (i < 0) break
            kept.removeAt(i)
        }
        val height = kept.maxOfOrNull { placeables[it].height } ?: 0
        val width = (kept.sumOf { placeables[it].width } + gap * (kept.size - 1).coerceAtLeast(0)).coerceAtMost(budget)
        // as wide as asked when asked to fill (items start at the left edge, never centred)
        layout(width.coerceAtLeast(constraints.minWidth), height) {
            var x = 0
            for (i in kept) {
                val p = placeables[i]
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width + gap
            }
        }
    }
}

/** A ring filling clockwise from the top with [fraction] over a faint track (to-do progress, CH-105). */
@Composable
fun ProgressRing(fraction: Float, color: Color, size: androidx.compose.ui.unit.Dp, track: Color = Belfry.colors.line, stroke: androidx.compose.ui.unit.Dp = 2.dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val box = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
        val at = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
        drawArc(track, 0f, 360f, false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        if (fraction > 0f) drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}
