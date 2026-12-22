package sh.belfry.app.ui.chat

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The ONE full-screen picture viewer (UI-103, board ui/viewer): messages, Files, to-dos, events, direct messages, a profile.
 * ✕ top left, "2 of 4", ⤓ top right ([PictureSave]). A swipe sideways (or an arrow) goes to the next or the one before; pinch
 * and double tap zoom (up to 5×), one finger moves a zoomed photo; a swipe down, a tap, ✕ or back closes it (a tap on a zoomed
 * photo first shows it whole again). Bottom left: who posted it, when, and "Go to the message ›".
 */
@Composable
fun ImageViewer(image: ViewerImage, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ImageViewerContent(image, onClose)
    }
}

/** What the viewer's window holds (tests drive it without the dialog). */
@Composable
fun ImageViewerContent(image: ViewerImage, onClose: () -> Unit) {
    val pictures = image.pictures
    if (pictures.isEmpty()) return
    // how far the photo is being pulled down (px): the black fades with it, like the web's lightbox
    var pull by remember { mutableFloatStateOf(0f) }
    val shade = 1f - (pull / 1200f).coerceIn(0f, 0.6f)
    val pager = rememberPagerState(initialPage = image.index.coerceIn(pictures.indices)) { pictures.size }
    val scope = rememberCoroutineScope()
    val at = pager.currentPage.coerceIn(pictures.indices)
    val shown = pictures[at]
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shade)), contentAlignment = Alignment.Center) {
        HorizontalPager(pager, Modifier.fillMaxSize().testTag("viewer-pager"), beyondViewportPageCount = if (pictures.size > 1) 1 else 0) { i ->
            ZoomablePhoto(onClose, { if (i == at) pull = it }, tag = if (i == at) "viewer-photo" else "viewer-photo-beside") { ViewerPage(pictures[i]) }
        }
        // white on a bright picture must still be seen: the top darkens, as the bottom does
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))).statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(BelfryIcons.Close, "Close", onClose, tint = Color.White, modifier = Modifier.testTag("viewer-close"))
            Text(
                if (pictures.size > 1) "${at + 1} of ${pictures.size}" else "", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("viewer-count"),
            )
            SaveAction(shown.url, shown.bitmap, shown.name, shown.original)
        }
        // the same as a swipe, for who can't (or on a slow e-ink screen won't) swipe
        if (at > 0) Turn("The picture before", back = true, Modifier.align(Alignment.CenterStart).testTag("viewer-before")) { scope.launch { pager.animateScrollToPage(at - 1) } }
        if (at < pictures.size - 1) Turn("The next picture", back = false, Modifier.align(Alignment.CenterEnd).testTag("viewer-next")) { scope.launch { pager.animateScrollToPage(at + 1) } }
        shown.posted?.let { PostedBy(it, onClose, Modifier.align(Alignment.BottomStart)) }
    }
}

/** ‹ or › on a dark disc, seen on any picture (48 dp to touch). */
@Composable
private fun Turn(label: String, back: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.padding(4.dp).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            Icon(BelfryIcons.Chevron, contentDescription = label, tint = Color.White, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (back) 180f else 0f })
        }
    }
}

/** One picture: what is here at once (its small copy), its full file when that is on this device or has to be decrypted. */
@Composable
private fun BoxScope.ViewerPage(p: ViewerPicture) {
    val network = LocalNetworkImages.current
    var full by remember(p) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(p) { mutableStateOf(false) }
    if (p.original != null) LaunchedEffect(p) {
        full = withContext(Dispatchers.Default) {
            try { p.original.invoke()?.let { sh.belfry.app.ui.kit.decodePicture(it, FULL_SIDE) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
        failed = full == null
    }
    val bitmap = full ?: p.bitmap
    when {
        bitmap != null -> Image(bitmap, contentDescription = p.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        p.url != null && p.url.startsWith("https://") && network && (p.original == null || failed) ->
            AsyncImage(model = p.url, contentDescription = p.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        failed -> Text(sh.belfry.app.ui.kit.PICTURE_FAILED, color = Color.White, fontSize = 15.sp)
        p.original != null -> sh.belfry.app.ui.kit.Spinner(size = 24.dp)
        else -> {}
    }
}

/** Bottom left: the face, the name, the day and time, and the way to the original post. */
@Composable
private fun PostedBy(p: Posted, onClose: () -> Unit, modifier: Modifier) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))).navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 12.dp).testTag("viewer-posted"),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(p.who, world.displayName(p.who), picture = world.profiles[p.who]?.picture, size = 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (p.who == world.me) "You" else world.displayName(p.who), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ChatFormat.day(world, p.at, session.now()) + " " + ChatFormat.time(world, p.at), color = Color(0xFFB0B0B8), fontSize = 13.sp)
            Text(
                "Go to ${p.what} ›", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable(role = Role.Button) { onClose(); p.route?.let { nav.go(it) } }.padding(vertical = 10.dp).testTag("viewer-go"),
            )
        }
    }
}

/** A full picture is decoded to at most this many pixels on its long edge. */
private const val FULL_SIDE = 2560

/** ⤓: saves the picture on screen; off while it is being saved. */
@Composable
private fun SaveAction(url: String?, bitmap: ImageBitmap?, name: String?, original: (suspend () -> ByteArray?)?) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    // Android 8 and 9: the system asks where to put it
    var asked by remember { mutableStateOf<PictureSave.Picture?>(null) }
    val place = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
        val p = asked
        asked = null
        if (uri != null) PictureSave.scope.launch {
            val ok = p != null && try { PictureSave.write(context, uri, p); true } catch (e: Exception) { false }
            PictureSave.say(context, if (ok) PictureSave.SAVED else PictureSave.FAILED)
        }
    }
    IconAction(BelfryIcons.Download, PictureSave.LABEL, {
        if (!busy) {
            busy = true
            PictureSave.scope.launch {
                try {
                    val p = PictureSave.load(context, url, bitmap, name, original)
                    when {
                        p == null -> PictureSave.say(context, PictureSave.FAILED)
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> { PictureSave.toGallery(context, p); PictureSave.say(context, PictureSave.SAVED) }
                        else -> { asked = p; place.launch(p.name) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PictureSave.say(context, PictureSave.FAILED)
                } finally {
                    busy = false
                }
            }
        }
    }, modifier = Modifier.testTag("viewer-save"), tint = Color.White, enabled = !busy)
}

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * One photo with its gestures. Two fingers zoom; one finger moves a zoomed photo, or pulls a
 * whole one down ([onPull] says how far, in px; past 120 dp it closes). A sideways drag on a
 * whole photo is left alone, so the pager under it turns the page.
 */
@Composable
private fun ZoomablePhoto(onClose: () -> Unit, onPull: (Float) -> Unit, tag: String, content: @Composable BoxScope.() -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var pull by remember { mutableFloatStateOf(0f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val close by rememberUpdatedState(onClose)
    val pulled by rememberUpdatedState(onPull)

    fun clamp(o: Offset, s: Float): Offset {
        val mx = size.width * (s - 1f) / 2f
        val my = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .testTag(tag)
            .semantics { stateDescription = if (scale > 1f) "Zoomed in" else "Whole" }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else close() },
                    onDoubleTap = { at ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            // zoom in on the spot that was tapped
                            scale = DOUBLE_TAP_ZOOM
                            offset = clamp(Offset((size.width / 2f - at.x) * (DOUBLE_TAP_ZOOM - 1f), (size.height / 2f - at.y) * (DOUBLE_TAP_ZOOM - 1f)), DOUBLE_TAP_ZOOM)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val closeAt = 120.dp.toPx()
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    // 0: not decided yet, 1: pulling down, 2: not ours (zooming, or a sideways swipe)
                    var axis = 0
                    var moved = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers > 1 || scale > 1f) {
                            val s = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                            scale = s
                            offset = clamp(offset + event.calculatePan(), s)
                            if (axis == 1) { pull = 0f; pulled(0f) }
                            axis = 2
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (axis != 2) {
                            val change = event.changes.firstOrNull()
                            if (change == null || (axis == 0 && change.isConsumed)) {
                                axis = 2
                            } else {
                                moved += change.positionChange()
                                if (axis == 0 && moved.getDistance() > slop) axis = if (moved.y > 0f && abs(moved.y) > abs(moved.x)) 1 else 2
                                if (axis == 1) {
                                    pull = moved.y.coerceAtLeast(0f)
                                    pulled(pull)
                                    change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (axis == 1) {
                        val far = pull > closeAt
                        pull = 0f
                        pulled(0f)
                        if (far) close()
                    }
                    if (scale < 1.05f) { scale = 1f; offset = Offset.Zero }
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y + pull
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}
