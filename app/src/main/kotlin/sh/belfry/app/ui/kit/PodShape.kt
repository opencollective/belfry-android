package sh.belfry.app.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.PodShapes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A pod's mark: a regular polygon with one side per member (a triangle at least), a circle from
 * 13 members. The same drawing as the web's `PodShape` (24-unit box, radius 9.5, point up).
 */
@Composable
fun PodShape(members: Int, modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Belfry.colors.muted) {
    val label = "$members ${if (members == 1) "member" else "members"}"
    Canvas(modifier.size(size).semantics { contentDescription = label }) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 2f * u, join = StrokeJoin.Round, cap = StrokeCap.Round)
        if (PodShapes.isCircle(members)) {
            drawCircle(color, radius = 9f * u, center = Offset(12f * u, 12f * u), style = stroke)
        } else {
            val n = PodShapes.sides(members)
            val cy = if (n == 3) 13.5f else 12f
            val path = Path()
            for (k in 0 until n) {
                val a = -PI / 2 + 2 * PI * k / n
                val x = (12f + 9.5f * cos(a).toFloat()) * u
                val y = (cy + 9.5f * sin(a).toFloat()) * u
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color, style = stroke)
        }
    }
}

/** The group's shape in the same framed box as [ChannelIcon] (drawer rows, lists). */
@Composable
fun PodIcon(members: Int, modifier: Modifier = Modifier, size: Dp = 32.dp) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) { PodShape(members, size = size * 0.72f) }
}

/** Line icons the first set lacked. */
object MoreIcons {
    private fun icon(name: String, vararg d: String): ImageVector {
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (p in d) {
            b.addPath(
                pathData = addPathNodes(p), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    /** A card that turns over: its front, and its back on the other side of the axis (the web's Plus.tsx). */
    val Flip: ImageVector by lazy {
        val b = ImageVector.Builder(name = "flip", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for ((d, full) in listOf("M8.5 5H5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h3.5z" to true, "M12 2.5v19" to false, "M15.5 5h.8M19.2 5a2 2 0 0 1 1.8 2v.5M21 11v2M21 16.5v.5a2 2 0 0 1-1.8 2M16.3 19h-.8" to false)) b.addPath(
            pathData = addPathNodes(d), fill = if (full) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        b.build()
    }
    /** The five places, as the web draws them (its ui/icons.tsx). */
    val Home by lazy { icon("home", "M4 11 12 4l8 7v9h-5v-6H9v6H4z") }
    val Calendar by lazy { icon("calendar", "M5.5 5h13a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z", "M3.5 10h17M8 3v4M16 3v4") }
    val Messages by lazy { icon("messages", "M4 5h16v11H9l-5 4z") }
    val Hexagon by lazy { icon("hexagon", "M12 3l7.8 4.5v9L12 21l-7.8-4.5v-9z") }
    val Town by lazy { icon("town", "M9 21V8l3-4 3 4v13M4 21v-7l5-3M20 21v-7l-5-3M3 21h18M11 12h2M11 16h2") }
    /** A to-do: a ticked box. */
    val Todo by lazy { icon("todo", "M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z", "M8.5 12.5l2.5 2.5 4.5-5.5") }
    /** A receipt with a torn lower edge, the currency's sign in it (EXP-5): €, $ and £; else two lines. */
    fun receipt(unit: String): ImageVector = when (sh.belfry.core.model.ExpenseWords.sign(unit)) { "€" -> receiptEuro; "$" -> receiptDollar; "£" -> receiptPound; else -> receiptPlain }
    private const val PAPER = "M5.5 2.8h13v18.4l-2.17-1.6-2.16 1.6-2.17-1.6-2.17 1.6-2.16-1.6-2.17 1.6Z"
    private val receiptEuro by lazy { icon("receipt-eur", PAPER, "M14.6 8.2a3.3 3.3 0 1 0 0 5.2M8.4 10.1h4M8.4 11.6h4") }
    private val receiptDollar by lazy { icon("receipt-usd", PAPER, "M14 8.8c-.6-1.2-4-1.4-4 .5 0 2 4.1 1 4.1 3.1 0 1.9-3.6 1.7-4.2.4M12 6.8v8") }
    private val receiptPound by lazy { icon("receipt-gbp", PAPER, "M14.2 8.2c-.7-1.4-3.4-1.1-3.3 1 .1 1.7.5 3.3-1 4.6h4.4M9.5 11h3.6") }
    private val receiptPlain by lazy { icon("receipt", PAPER, "M9 8.5h6M9 12h6") }
    /** Somebody paid somebody: two arrows. */
    val Swap by lazy { icon("swap", "M4 8.5h15M15.5 5l3.5 3.5-3.5 3.5", "M20 15.5H5M8.5 12L5 15.5 8.5 19") }
    val Camera by lazy { icon("camera", "M4 8h3l1.5-2.5h7L17 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1Z", "M12 10a3.2 3.2 0 1 0 0 6.4 3.2 3.2 0 0 0 0-6.4Z") }
    /** A microphone (audio recording). */
    val Clip by lazy { icon("clip", "M20 11.5 12.3 19.2a5 5 0 0 1-7.1-7.1L13 4.3a3.3 3.3 0 0 1 4.7 4.7l-7.6 7.6a1.7 1.7 0 0 1-2.4-2.4l7-7") }
    val Mic by lazy { icon("mic", "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3Z", "M6 11a6 6 0 0 0 12 0M12 17v4M9 21h6") }
    /** An agent: a little robot head (one-shape/townsquare-join). */
    val Bot by lazy { icon("bot", "M8 8h8a3 3 0 0 1 3 3v5a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3v-5a3 3 0 0 1 3-3Z", "M12 4v4M9 13h.01M15 13h.01M3 13v2M21 13v2") }
    /** A document (a file in a direct message). */
    val File by lazy { icon("file", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8l-5-5Z", "M14 3v5h5") }
}
