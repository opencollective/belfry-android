package sh.belfry.app.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.BuildConfig
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.outbox.SendMark

/** What Copy details names as the app. */
internal val SEND_APP: String get() = "belfry-android " + BuildConfig.VERSION_NAME

/** The marks' colours (Messages canvas messages/ticks-*): grey is the time's own colour, passed in. */
object MarkColors {
    val blueLight = Color(0xFF1D9BF0)
    val blueDark = Color(0xFF4DB2FF)
    val red = Color(0xFFC4291C)
}

/** The board's SVG paths (viewBox 16 × 16 clock, 16 × 12 one tick, 20 × 12 two ticks). */
private object MarkPaths {
    val one: Path by lazy { PathParser().parsePathString("M2 6.6l3.1 3L13.5 1.8").toPath() }
    val twoFirst: Path by lazy { PathParser().parsePathString("M1.2 6.6l3.1 3L12.7 1.8").toPath() }
    val twoSecond: Path by lazy { PathParser().parsePathString("M8.6 9.1l.5.5L17.5 1.8").toPath() }
    val hands: Path by lazy { PathParser().parsePathString("M8 4.6V8l2.4 1.5").toPath() }
}

private fun DrawScope.stroked(path: Path, color: Color, width: Float) =
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))

/**
 * One mark, drawn (MSG-80): the clock, one tick, two ticks (the first or both blue), or the red "!" in its circle.
 * Each has its own shape, so none says it by colour alone (e-ink). GREY: the colour of the time beside it.
 */
@Composable
fun SendMarkGlyph(mark: SendMark, grey: Color, big: Boolean = false, modifier: Modifier = Modifier) {
    val blue = if (Belfry.colors.isDark) MarkColors.blueDark else MarkColors.blueLight
    val h: Dp = if (big) 16.dp else 12.dp
    when (mark) {
        SendMark.FAILED -> Box(
            modifier.size(if (big) 20.dp else 16.dp).clip(CircleShape).background(MarkColors.red),
            contentAlignment = Alignment.Center,
        ) {
            Text("!", fontSize = if (big) 13.sp else 11.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.clearAndSetSemantics { })
        }
        SendMark.CLOCK -> Canvas(modifier.size(if (big) 18.dp else 13.dp)) {
            scale(size.height / 16f, pivot = Offset.Zero) {
                drawCircle(grey, radius = 6.2f, center = Offset(8f, 8f), style = Stroke(width = 1.6f))
                stroked(MarkPaths.hands, grey, 1.6f)
            }
        }
        SendMark.ONE -> Canvas(modifier.size(width = h * 16f / 12f, height = h)) {
            scale(size.height / 12f, pivot = Offset.Zero) { stroked(MarkPaths.one, grey, 1.9f) }
        }
        else -> {
            val first = if (mark == SendMark.TWO_FIRST_BLUE || mark == SendMark.TWO_BLUE) blue else grey
            val second = if (mark == SendMark.TWO_BLUE) blue else grey
            Canvas(modifier.size(width = h * 20f / 12f, height = h)) {
                scale(size.height / 12f, pivot = Offset.Zero) {
                    stroked(MarkPaths.twoFirst, first, 1.9f)
                    stroked(MarkPaths.twoSecond, second, 1.9f)
                }
            }
        }
    }
}

/**
 * The mark after the time under a message of mine: the only thing that opens the send details (never the bubble).
 * A small glyph; Compose widens the touch area of a small clickable to 48 dp without changing the layout, so the
 * time row keeps its height. LABEL is what TalkBack says ("Read by Lina. Show details").
 */
@Composable
fun SendMarkButton(mark: SendMark, label: String, grey: Color, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String = "send-mark") {
    Box(
        modifier.clip(RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClickLabel = "Show details", onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { SendMarkGlyph(mark, grey) }
}

/** Discard on an e-mail that may have gone out (UI-69) asks first, with the warning. */
@Composable
fun MailDiscardConfirm(to: String, onDiscard: suspend () -> Unit, onDismiss: () -> Unit) {
    ConfirmSheet(
        title = "Discard this e-mail?", confirmLabel = "Discard",
        message = "It may already have gone out to $to. Discard only removes it here.",
        onConfirm = { onDiscard(); onDismiss() }, onDismiss = onDismiss, confirmTag = "mail-discard-confirm",
    )
}
