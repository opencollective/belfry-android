package sh.belfry.app.ui.kit

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.ImageViewer
import sh.belfry.app.ui.chat.ViewerImage
import sh.belfry.app.ui.theme.Belfry

/** The file row's words for a picture that can't be loaded or decrypted (canvas v179). */
const val PICTURE_FAILED = "Picture · couldn't be opened"

/** A picture decoded for the screen (at most [side] px on its long edge), or null when it isn't one. */
fun decodePicture(bytes: ByteArray, side: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
} catch (e: Throwable) { null }

/**
 * Pictures attached to a message, shown in it (Xavier, 2026-11-22; MSG-108, 2026-12-15): in ONE row, each in its own
 * shape ([PictureRowView]; one alone is larger); a tap opens the zoom viewer. [load] gives every picture's bytes at once
 * (null for one that can't be loaded or decrypted): those, and any that don't decode, are drawn by [fallback] (the file
 * row) under the pictures. [key] says when to load again. [names] label the viewer.
 */
@Composable
fun InlinePictures(key: Any, count: Int, names: List<String?>, load: suspend () -> List<ByteArray?>, fallback: @Composable (Int) -> Unit) {
    if (count <= 0) return
    // null: loading; else one bitmap or null (fall back) per picture
    var got by remember(key) { mutableStateOf<List<ImageBitmap?>?>(null) }
    LaunchedEffect(key) {
        got = withContext(Dispatchers.Default) {
            val bytes = try { load() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            List(count) { i -> bytes.getOrNull(i)?.let { decodePicture(it, if (count == 1) 1080 else 540) } }
        }
    }
    val c = Belfry.colors
    val list = got
    val posted = sh.belfry.app.ui.chat.LocalPosted.current
    var open by remember(key) { mutableStateOf<Int?>(null) }
    Column(Modifier.testTag("inline-pictures"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (list == null) {
            // their shapes aren't known before they are read: one placeholder of the row's height
            PictureRowView(listOf(null), rowH = sh.belfry.core.model.PictureRow.ROW_H_DM, edge = 12.dp) { _, box -> Box(box.background(c.surface), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) } }
            return@Column
        }
        val shown = list.indices.filter { list[it] != null }
        open?.let { at ->
            ImageViewer(ViewerImage(shown.map { i -> sh.belfry.app.ui.chat.ViewerPicture(null, list[i], names.getOrNull(i), { load().getOrNull(i) }, posted) }, at)) { open = null }
        }
        PictureRowView(shown.map { val b = list[it]!!; sh.belfry.core.model.PictureRow.ratio(b.width, b.height) }, rowH = sh.belfry.core.model.PictureRow.ROW_H_DM, edge = 12.dp) { i, box ->
            InlineCell(list[shown[i]]!!, box) { open = i }
        }
        for (i in list.indices) if (list[i] == null) fallback(i)
    }
}

@Composable
private fun InlineCell(bmp: ImageBitmap, box: Modifier, onOpen: () -> Unit) {
    Image(
        bmp, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = box.background(Belfry.colors.surface).clickable(role = Role.Button, onClickLabel = "Open the picture", onClick = onOpen).testTag("inline-picture"),
    )
}
