package sh.belfry.app.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.AuthorFold

/** The folded messages that were opened (MSG-111, MSG-92): shared by the text and its button, and by every screen. */
object AuthorFolds {
    private val open = mutableStateMapOf<String, Boolean>()
    fun isOpen(id: String): Boolean = open[id] == true
    fun toggle(id: String) { if (isOpen(id)) open.remove(id) else open[id] = true }
}

/** How many characters a line of a message holds here (the web's count: 40 on a phone, more where the text is wider), fewer with larger letters. */
@Composable
private fun lineWidth(): Int {
    val w = LocalConfiguration.current.screenWidthDp
    val n = if (w < 900) maxOf(40, (w - 75) / 8) else minOf(90, w / 22)
    return (n / LocalDensity.current.fontScale.coerceAtLeast(1f)).toInt()
}

/**
 * A message's text, folded at its author's `---` line (MSG-111) or because it is long (MSG-92): [part] draws a piece of it; open, all
 * of it, with a thin rule where the line is. One that isn't folded is drawn by [whole]. The button is [AuthorFoldButton], after the pictures.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AuthorFoldText(id: String, text: String, part: @Composable (String) -> Unit, whole: @Composable () -> Unit) {
    val width = lineWidth()
    val f = remember(text, width) { AuthorFold.fold(text, width) }
    if (f == null) { whole(); return }
    val open = AuthorFolds.isOpen(id)
    // closed again: its beginning is on the screen, not what came long after it
    val top = remember { BringIntoViewRequester() }
    var was by remember(id) { mutableStateOf(open) }
    LaunchedEffect(open) { if (was && !open) top.bringIntoView(); was = open }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(top).testTag("author-fold")) {
        if (open || !f.cut) part(if (open) f.whole else f.head)
        else Box(Modifier.heightIn(max = with(LocalDensity.current) { (AuthorFold.CUT * 21).sp.toDp() }).clipToBounds().fadedEnd().testTag("fold-cut")) {
            Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) { part(f.head) }
        }
        if (open && f.after.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Belfry.colors.line).testTag("author-fold-rule"))
            part(f.after)
        }
    }
}

/** The last line fades: the text goes on. */
private fun Modifier.fadedEnd() = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    val h = 28.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - h, endY = size.height), topLeft = Offset(0f, size.height - h), size = Size(size.width, h), blendMode = BlendMode.DstIn)
}

/** "Show more" / "Show less" of a folded message; nothing for one that shows whole. */
@Composable
fun AuthorFoldButton(id: String, text: String) {
    val width = lineWidth()
    if (remember(text, width) { AuthorFold.fold(text, width) } == null) return
    val open = AuthorFolds.isOpen(id)
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { AuthorFolds.toggle(id) }
            .heightIn(min = 36.dp).padding(vertical = 6.dp).testTag(if (open) "show-less" else "show-more"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(if (open) AuthorFold.LESS else AuthorFold.MORE, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text)
    }
}
