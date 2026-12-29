package sh.belfry.app.ui.places

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.theme.Belfry

/** A belfry's mark: its logo (https, when pictures load), else the default crest in the text colour. */
@Composable
fun BelfryMarkView(logo: String?, width: Dp) {
    val pictures = !LocalInspectionMode.current && LocalNetworkImages.current
    val url = logo?.takeIf { it.startsWith("https://") && pictures }
    val height = width * (34f / 30f)
    if (url != null) {
        coil.compose.AsyncImage(
            model = url, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.size(width, height).clip(RoundedCornerShape(4.dp)),
        )
    } else {
        Icon(Crest, contentDescription = null, tint = Belfry.colors.text, modifier = Modifier.size(width, height))
    }
}

/** The default crest of the boards (a shield with a door), 30 × 34. */
private val Crest: ImageVector by lazy {
    ImageVector.Builder(name = "crest", defaultWidth = 30.dp, defaultHeight = 34.dp, viewportWidth = 30f, viewportHeight = 34f)
        .addPath(addPathNodes("M2 2h26v16c0 8-7 13-13 15C9 31 2 26 2 18zM10 9v12h10V9z"), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.Black))
        .addPath(addPathNodes("M13 21v-5h4v5z"), fill = SolidColor(Color.Black))
        .build()
}
