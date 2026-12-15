package sh.belfry.app.ui.kit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.belfry.core.model.PictureRow

/**
 * MSG-108 (boards one-shape/channel-pictures, messages/attach-thread, messages/email-pictures): a message's pictures in
 * ONE row, each in its own shape (sizes: core [PictureRow]), [rowH] high; the row runs past its column by [edge] (the
 * padding between the message and the screen's edge, or the e-mail card's), so the last picture is cut by that edge, and
 * scrolls sideways. [ratios] = width / height of each picture, null while unknown. [cell] draws picture i inside the
 * modifier it is given (its box, clipped, labelled "Picture i of N" for screen readers): draw it whole
 * (`ContentScale.Fit`), never cropped, with no description of its own. One picture alone is larger, never wider than the
 * space it has, and stays inside the column.
 */
@Composable
fun PictureRowView(
    ratios: List<Float?>,
    modifier: Modifier = Modifier,
    rowH: Float = PictureRow.ROW_H,
    edge: Dp = 16.dp,
    cell: @Composable (index: Int, box: Modifier) -> Unit,
) {
    if (ratios.isEmpty()) return
    val n = ratios.size
    val boxes = PictureRow.boxes(ratios, rowH)
    if (n == 1) {
        val (w, h) = boxes[0]
        Box(modifier.testTag("picture-row")) {
            Box(Modifier.testTag("picture-row-0")) {
                cell(0, Modifier.widthIn(max = w.dp).fillMaxWidth().aspectRatio(w / h).clip(RoundedCornerShape(16.dp)).semantics { contentDescription = PictureRow.label(0, 1) })
            }
        }
        return
    }
    Row(
        modifier
            .runPast(edge)
            .testTag("picture-row-viewport") // what shows of the row: from the column's start to the edge
            .semantics { contentDescription = PictureRow.rowLabel(n) }
            .horizontalScroll(rememberScrollState())
            .padding(end = edge)
            .testTag("picture-row"),
        horizontalArrangement = Arrangement.spacedBy(PictureRow.GAP.dp),
    ) {
        boxes.forEachIndexed { i, (w, h) ->
            Box(Modifier.testTag("picture-row-$i")) {
                cell(i, Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(12.dp)).semantics { contentDescription = PictureRow.label(i, n) })
            }
        }
    }
}

/** Measured [edge] wider than its column and drawn from the column's start: what passes the column runs to the edge. */
private fun Modifier.runPast(edge: Dp): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val p = measurable.measure(constraints)
        return@layout layout(p.width, p.height) { p.placeRelative(0, 0) }
    }
    val extra = edge.roundToPx()
    val p = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra))
    layout(minOf(p.width, constraints.maxWidth), p.height) { p.placeRelative(0, 0) }
}
