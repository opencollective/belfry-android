package sh.belfry.app.ui.kit

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Backdrop
import sh.belfry.core.model.BackdropFile

/**
 * Drawn over the community's backdrop (UI-87, boards branding/backdrop-phone*): headers and bars sit on frosted
 * glass, not on the page's own colour.
 */
val LocalOverBackdrop = staticCompositionLocalOf { false }

/** The page colour a header or bar uses: frosted over a backdrop (the board's .82), else the page's own. */
@Composable
fun barColour(): Color = Belfry.colors.bg.let { if (LocalOverBackdrop.current) it.copy(alpha = 0.82f) else it }

/** The frosted card text sits on over a backdrop (the board's .emp: white .78, dark .75). */
@Composable
fun glassColour(): Color = Belfry.colors.let { c -> if (c.isDark) Color(0xFF1C1C1E).copy(alpha = 0.75f) else Color.White.copy(alpha = 0.78f) }

/**
 * Less motion (Android's Remove animations) or the battery saver: a video's still shows instead (docs/branding.md §2.5).
 */
@Composable
fun rememberLessMotion(): Boolean {
    val context = LocalContext.current
    return remember { lessMotion(context) }
}

fun lessMotion(context: Context): Boolean {
    val still = try { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } catch (e: Exception) { false }
    val saver = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    return still || saver
}

/**
 * The backdrop for this mode and shape (a phone: TALL; a tablet held wide: wide), cut to cover and anchored at the
 * bottom middle ("Tall ones keep the bottom and the middle"), with its veil. Nothing for Belfry's drawing (Android
 * draws no pencil town) or None (the page's plain colour). A live page is never run here: its picture shows.
 */
@Composable
fun BackdropView(b: Backdrop, modifier: Modifier = Modifier, tall: Boolean = true, dark: Boolean = Belfry.colors.isDark) {
    val still = rememberLessMotion()
    val f = (if (still) b.still(dark, tall) else b.form(dark, tall)) ?: return
    Box(modifier.clipToBounds().testTag("backdrop")) {
        if (f.video) BackdropVideo(f, Modifier.fillMaxSize()) else BackdropPicture(f, Modifier.fillMaxSize())
        if (f.veil > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = f.veil.toFloat())))
    }
}

/** One backdrop picture (JPEG, PNG, WebP or SVG; an SVG only ever as a picture, §2.5), cut to cover, bottom middle. */
@Composable
fun BackdropPicture(f: BackdropFile, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val network = LocalNetworkImages.current
    val context = LocalContext.current
    if (f.url.startsWith(Session.LOCAL_BLOB)) {
        // the demo keeps its files on the device
        var bitmap by remember(f.url) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(f.url) { bitmap = withContext(Dispatchers.Default) { session.localBlob(f.url)?.let { ImageBitmapCache.decodeSampled(it, 2400) } } }
        bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter, modifier = modifier.testTag("backdrop-picture")) }
    } else if (network) {
        val request = remember(f.url, f.type) {
            ImageRequest.Builder(context).data(f.url).apply { if (f.type == "image/svg+xml") decoderFactory(SvgDecoder.Factory()) }.build()
        }
        AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter, modifier = modifier.testTag("backdrop-picture"))
    }
}

/** A backdrop video: muted, looping, never asking for audio focus; cut to cover, bottom middle. */
@Composable
private fun BackdropVideo(f: BackdropFile, modifier: Modifier) {
    if (!f.url.startsWith("https://") || f.url.startsWith(Session.LOCAL_BLOB) || !LocalNetworkImages.current) return
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val size = if (f.w > 0 && f.h > 0) {
            val scale = maxOf(constraints.maxWidth.toFloat() / f.w, constraints.maxHeight.toFloat() / f.h)
            with(density) { androidx.compose.ui.unit.DpSize((f.w * scale).toDp(), (f.h * scale).toDp()) }
        } else null
        val inner = if (size != null) Modifier.wrapContentSize(Alignment.BottomCenter, unbounded = true).requiredSize(size) else Modifier.fillMaxSize()
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
                    setOnPreparedListener { mp -> mp.isLooping = true; mp.setVolume(0f, 0f); start() }
                    setOnErrorListener { _, _, _ -> true }
                    setVideoURI(Uri.parse(f.url))
                }
            },
            onRelease = { it.stopPlayback() },
            modifier = inner.testTag("backdrop-video"),
        )
    }
}
