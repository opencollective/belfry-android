package sh.belfry.app.ui.kit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import sh.belfry.core.model.PictureRow

/**
 * MSG-108: a message's pictures in ONE row, each in its own shape (sizes: core [PictureRow]); the row scrolls sideways when
 * they don't fit. [ratios] = width / height of each picture, null while unknown. [cell] draws picture i inside the
 * modifier it is given (its box, clipped): draw it whole (`ContentScale.Fit`), never cropped. One picture alone is larger
 * and never wider than the space it has.
 */
@Composable
fun PictureRowView(ratios: List<Float?>, modifier: Modifier = Modifier, cell: @Composable (index: Int, box: Modifier) -> Unit) {
    if (ratios.isEmpty()) return
    val boxes = PictureRow.boxes(ratios)
    if (boxes.size == 1) {
        val (w, h) = boxes[0]
        Box(modifier.testTag("picture-row")) {
            Box(Modifier.testTag("picture-row-0")) { cell(0, Modifier.widthIn(max = w.dp).fillMaxWidth().aspectRatio(w / h).clip(RoundedCornerShape(12.dp))) }
        }
        return
    }
    Row(
        modifier.horizontalScroll(rememberScrollState()).testTag("picture-row"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        boxes.forEachIndexed { i, (w, h) ->
            Box(Modifier.testTag("picture-row-$i")) { cell(i, Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(10.dp))) }
        }
    }
}
