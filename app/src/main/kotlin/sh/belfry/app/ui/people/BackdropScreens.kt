package sh.belfry.app.ui.people

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BackdropPicture
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.BusyState
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.glassColour
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.Backdrop
import sh.belfry.core.model.BackdropDraft
import sh.belfry.core.model.BackdropFile
import sh.belfry.core.model.BackdropKind
import sh.belfry.core.model.BackdropSlot
import sh.belfry.core.model.BackdropText

/**
 * Branding › Backdrop (UI-87; board branding/backdrop-kind): what is behind the chat for everyone, one of six. Belfry's
 * drawing and None are saved at once; the others open their own screen to add the file.
 */
@Composable
fun BackdropScreen() {
    val session = LocalSession.current
    val nav = LocalNav.current
    LocalWorld.current // follows a save
    val now = session.backdrop
    var error by remember { mutableStateOf<String?>(null) }
    Page(BackdropText.TITLE, subtitle = session.community.name) {
        Hint(BackdropText.KIND_LEAD)
        Spacer(Modifier.height(14.dp))
        ActionGroup(Modifier.testTag("backdrop-kinds")) {
            for (k in BackdropKind.entries) {
                val set = k == now.kind
                val mark: @Composable () -> Unit = { if (set) Icon(BelfryIcons.Check, contentDescription = "Set now", tint = Belfry.colors.accent, modifier = Modifier.size(20.dp)) }
                if (k.files) {
                    ActionRow(k.title, { nav.go(Routes.backdropKind(k.wire)) }, sub = k.line, chevron = true, trailing = mark, modifier = Modifier.testTag("backdrop-kind-${k.wire}"))
                } else {
                    BusyRow(
                        k.title,
                        onClick = {
                            error = null
                            if (!set) session.saveBackdrop(BackdropDraft(k), java.util.UUID.randomUUID().toString())
                        },
                        sub = k.line, trailing = mark, modifier = Modifier.testTag("backdrop-kind-${k.wire}"),
                        onError = { error = it.shown("The backdrop could not be saved just now.") },
                    )
                }
            }
        }
        ErrorLine(error)
        Spacer(Modifier.height(10.dp))
        Hint(BackdropText.KIND_FOOT)
        BackdropSetLine(now)
    }
}

/** "16 Dec · Sam Rivera": when and by whom what is set now was set (the steward's name, never the key). */
@Composable
private fun BackdropSetLine(b: Backdrop) {
    val world = LocalWorld.current
    val line = BackdropText.setLine(b.at, b.by?.let { world.displayName(it) }) ?: return
    Hint("Set $line", Modifier.padding(top = 6.dp))
}

/**
 * One kind's screen (boards branding/backdrop-picture, -picture-custom, -video, -live, -saving): add the file, the
 * other forms made from it (each replaceable, back to auto), Preview, Save. Nothing reaches anyone before Save.
 */
@Composable
fun BackdropKindScreen(kindWire: String) {
    val kind = BackdropKind.of(kindWire)?.takeIf { it.files } ?: BackdropKind.PICTURE
    val session = LocalSession.current
    val nav = LocalNav.current
    val context = LocalContext.current
    var draft by remember { mutableStateOf(BackdropDraft.of(session.backdrop, kind)) }
    val durations = remember { mutableStateMapOf<String, Long>() }
    val clientId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var error by remember { mutableStateOf<String?>(null) }
    var previewing by remember { mutableStateOf(false) }
    val saving = rememberBusy()
    val uploading = rememberBusy()

    // which form (or the fallback / the page) the next picked file goes to
    var target by remember { mutableStateOf<Target>(Target.Form(BackdropSlot.LIGHT_WIDE)) }

    fun take(uri: Uri?, want: Want) {
        if (uri == null) return
        error = null
        val t = target
        uploading.run(onError = { error = it.shown("The file was not uploaded. Try again.") }) {
            val picked = withContext(Dispatchers.IO) { readPicked(context, uri, want) }
            val f = session.uploadBackdropFile(picked.bytes, picked.name, picked.w, picked.h)
            if (picked.ms > 0) durations[f.sha256] = picked.ms
            var still: BackdropFile? = null
            if (picked.still != null) still = session.uploadBackdropFile(picked.still, "still.jpg", picked.w, picked.h)
            draft = when (t) {
                is Target.Form -> draft.copy(own = draft.own + (t.slot to f), fallback = if (t.slot == BackdropSlot.LIGHT_WIDE && still != null && kind == BackdropKind.VIDEO) still else draft.fallback)
                Target.Fallback -> draft.copy(fallback = f)
                Target.Page -> draft.copy(page = f)
            }
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { take(it, Want.PICTURE) }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { take(it, Want.VIDEO) }
    val pickSvg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { take(it, Want.SVG) }
    val pickPage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { take(it, Want.PAGE) }
    val pick: suspend (Target) -> Unit = { t ->
        target = t
        when {
            t == Target.Page -> pickPage.launch(arrayOf("text/html"))
            t == Target.Fallback -> pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            kind == BackdropKind.SVG -> pickSvg.launch(arrayOf("image/svg+xml"))
            kind == BackdropKind.VIDEO -> pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            else -> pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    if (previewing) {
        BackHandler { previewing = false }
        Page(BackdropText.PREVIEW, subtitle = BackdropText.TITLE, onBack = { previewing = false }) { BackdropPreview(draft) }
        return
    }
    Page(kind.title, subtitle = BackdropText.TITLE) {
        BackdropKindForm(
            draft, durations, uploading, saving, error,
            onPick = pick,
            onRemove = { s -> draft = draft.copy(own = draft.own - s) },
            onPreview = { previewing = true },
            onSave = {
                error = null
                try {
                    session.saveBackdrop(draft, clientId)
                    nav.back()
                } catch (e: ActionException) {
                    error = e.shown("The backdrop could not be saved just now.")
                }
            },
        )
    }
}

internal sealed interface Target {
    data class Form(val slot: BackdropSlot) : Target
    data object Fallback : Target
    data object Page : Target
}

/** The form itself (rendered alone in screenshot tests). */
@Composable
internal fun BackdropKindForm(
    draft: BackdropDraft,
    durations: Map<String, Long>,
    uploading: BusyState,
    saving: BusyState,
    error: String?,
    onPick: suspend (Target) -> Unit,
    onRemove: (BackdropSlot) -> Unit,
    onPreview: () -> Unit,
    onSave: suspend () -> Unit,
) {
    val kind = draft.kind
    val locked = uploading.busy || saving.busy
    when (kind) {
        BackdropKind.PICTURE, BackdropKind.SVG -> {
            Hint(if (kind == BackdropKind.SVG) BackdropText.SVG_LEAD else BackdropText.PICTURE_LEAD)
            Spacer(Modifier.height(14.dp))
            val main = draft.main
            if (main == null) {
                EmptyTile(if (kind == BackdropKind.SVG) BackdropText.ADD_DRAWING else BackdropText.ADD_PICTURE, uploading) { onPick(Target.Form(BackdropSlot.LIGHT_WIDE)) }
            } else {
                MainTile(draft.preview.getValue(main), BackdropText.yours(main), null, locked, uploading, onReplace = { onPick(Target.Form(main)) }, onRemove = { onRemove(main) })
                SectionTitle(BackdropText.MADE)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    for (s in BackdropSlot.entries.filter { it != main }) {
                        FormTile(s, draft.preview.getValue(s), own = draft.own[s] != null, locked, Modifier.weight(1f), onCustomize = { onPick(Target.Form(s)) }, onAuto = { onRemove(s) })
                    }
                }
                Spacer(Modifier.height(10.dp))
                Hint(if (kind == BackdropKind.SVG) BackdropText.SVG_FOOT else BackdropText.PICTURE_FOOT)
                Spacer(Modifier.height(14.dp))
                ActionGroup { ActionRow(BackdropText.PREVIEW, onPreview, sub = BackdropText.PREVIEW_LINE, chevron = true, icon = BelfryIcons.Eye, enabled = !locked, modifier = Modifier.testTag("backdrop-preview")) }
            }
        }
        BackdropKind.VIDEO -> {
            Hint(BackdropText.VIDEO_LEAD)
            Spacer(Modifier.height(14.dp))
            val main = draft.own[BackdropSlot.LIGHT_WIDE]
            if (main == null) {
                EmptyTile(BackdropText.ADD_VIDEO, uploading) { onPick(Target.Form(BackdropSlot.LIGHT_WIDE)) }
            } else {
                val still = draft.fallback
                MainTile(still ?: main, "${BackdropText.YOURS} · ${main.name.ifEmpty { "video" }}", durations[main.sha256]?.let(BackdropText::duration), locked, uploading,
                    onReplace = { onPick(Target.Form(BackdropSlot.LIGHT_WIDE)) }, onRemove = { onRemove(BackdropSlot.LIGHT_WIDE) })
                Spacer(Modifier.height(14.dp))
                val darkOwn = draft.own[BackdropSlot.DARK_WIDE] != null
                ActionGroup {
                    BusyRow(BackdropText.STILL, { onPick(Target.Fallback) }, sub = if (still == null) BackdropText.ADD_PICTURE else BackdropText.STILL_LINE, icon = BelfryIcons.Image, enabled = !locked,
                        trailing = { Text(BackdropText.CHANGE, fontSize = 14.sp, color = Belfry.colors.accent) }, modifier = Modifier.testTag("backdrop-still"))
                    BusyRow(BackdropText.DARK_MODE, { if (darkOwn) onRemove(BackdropSlot.DARK_WIDE) else onPick(Target.Form(BackdropSlot.DARK_WIDE)) },
                        sub = if (darkOwn) BackdropText.DARK_OWN else BackdropText.DARK_SAME, icon = BelfryIcons.Eye, enabled = !locked,
                        trailing = { Text(if (darkOwn) BackdropText.BACK_TO_AUTO else BackdropText.CUSTOMIZE, fontSize = 14.sp, color = Belfry.colors.accent) },
                        modifier = Modifier.testTag("backdrop-dark"))
                }
            }
        }
        BackdropKind.LIVE -> {
            Hint(BackdropText.LIVE_LEAD)
            SectionTitle(BackdropText.PAGE)
            val page = draft.page
            ActionGroup {
                BusyRow(
                    page?.name?.ifEmpty { null } ?: BackdropText.ADD_PAGE, { onPick(Target.Page) }, icon = BelfryIcons.Globe, enabled = !locked,
                    sub = page?.let { "${it.size / 1024} KB" },
                    trailing = { if (page != null) Text(BackdropText.REPLACE, fontSize = 14.sp, color = Belfry.colors.accent) },
                    busy = uploading, modifier = Modifier.testTag("backdrop-page"),
                )
            }
            Spacer(Modifier.height(10.dp))
            for (line in BackdropText.LIVE_GETS) {
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Icon(BelfryIcons.Check, contentDescription = null, tint = Belfry.colors.muted, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(line, fontSize = 14.sp, lineHeight = 19.sp, color = Belfry.colors.text)
                }
            }
            SectionTitle(BackdropText.PHONES)
            val pic = draft.fallback
            if (pic == null) {
                EmptyTile(BackdropText.SHOW_PICTURE, uploading) { onPick(Target.Fallback) }
            } else {
                MainTile(pic, BackdropText.SHOW_PICTURE, null, locked, uploading, replaceWord = BackdropText.CHANGE, onReplace = { onPick(Target.Fallback) }, onRemove = null)
            }
            Hint(BackdropText.SHOW_PICTURE_LINE, Modifier.padding(top = 6.dp))
        }
        else -> Unit
    }
    ErrorLine(error)
    Spacer(Modifier.height(18.dp))
    BusyButton(
        if (saving.busy) BackdropText.SAVING else BackdropText.SAVE, onClick = onSave, busy = saving,
        enabled = draft.ready && !uploading.busy, modifier = Modifier.fillMaxWidth().testTag("backdrop-save"),
    )
}

/** "Add a picture": the big dashed place before there is a file. */
@Composable
private fun EmptyTile(label: String, uploading: BusyState, onPick: suspend () -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(shape).background(c.surface).border(1.dp, c.line, shape), contentAlignment = Alignment.Center) {
        BusyButton(if (uploading.busy) BackdropText.UPLOADING else label, onClick = onPick, kind = ButtonKind.Ghost, small = true, icon = BelfryIcons.Upload, busy = uploading, modifier = Modifier.testTag("backdrop-add"))
    }
}

/** The steward's own file, big: its label on it, Replace / Remove under it. */
@Composable
private fun MainTile(
    f: BackdropFile, label: String, badge: String?, locked: Boolean, uploading: BusyState,
    replaceWord: String = BackdropText.REPLACE, onReplace: suspend () -> Unit, onRemove: (() -> Unit)?,
) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(shape).background(c.surface2).testTag("backdrop-main")) {
        if (!f.video) BackdropPicture(f, Modifier.fillMaxSize())
        Row(Modifier.align(Alignment.BottomStart).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(label)
            if (badge != null) { Spacer(Modifier.width(6.dp)); Chip(badge) }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BusyButton(if (uploading.busy) BackdropText.UPLOADING else replaceWord, onClick = onReplace, kind = ButtonKind.Ghost, small = true, busy = uploading, enabled = !locked || uploading.busy, modifier = Modifier.testTag("backdrop-replace"))
        if (onRemove != null) BusyButton(BackdropText.REMOVE, onClick = { onRemove() }, kind = ButtonKind.Ghost, small = true, enabled = !locked, modifier = Modifier.testTag("backdrop-remove"))
    }
}

/** One form made from the first (Auto) or the steward's own (Yours), with Customize / Back to auto. */
@Composable
private fun FormTile(s: BackdropSlot, f: BackdropFile, own: Boolean, locked: Boolean, modifier: Modifier, onCustomize: suspend () -> Unit, onAuto: () -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.testTag("backdrop-form-${s.wire}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (s.tall) 0.62f else 1.0f).clip(shape).background(c.surface2)) {
            if (!f.video) BackdropPicture(f, Modifier.fillMaxSize())
            if (f.veil > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = f.veil.toFloat())))
            Box(Modifier.align(Alignment.TopStart).padding(6.dp)) { Chip(if (own) BackdropText.YOURS else BackdropText.AUTO) }
        }
        Spacer(Modifier.height(6.dp))
        Text(s.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BusyButton(
            if (own) BackdropText.BACK_TO_AUTO else BackdropText.CUSTOMIZE, onClick = { if (own) onAuto() else onCustomize() },
            kind = ButtonKind.Ghost, small = true, enabled = !locked, modifier = Modifier.padding(top = 4.dp).testTag("backdrop-custom-${s.wire}"),
        )
    }
}

@Composable
private fun Chip(text: String) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(glassColour()).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Belfry.colors.text, maxLines = 1)
    }
}

/**
 * Preview (board branding/backdrop-preview): phone and laptop, light and dark, cut the way the chat cuts them; the
 * bottom of each picture stays. A video shows its still here.
 */
@Composable
internal fun BackdropPreview(draft: BackdropDraft) {
    val c = Belfry.colors
    val forms = if (draft.kind == BackdropKind.LIVE) draft.fallback?.let { Backdrop.filled(mapOf(BackdropSlot.LIGHT_WIDE to it)) }.orEmpty() else draft.preview
    fun shown(s: BackdropSlot): BackdropFile? = forms[s]?.let { f -> if (f.video) draft.fallback?.copy(veil = f.veil) else f }
    Hint(BackdropText.PREVIEW_LEAD)
    SectionTitle(BackdropText.PHONE)
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().testTag("backdrop-preview-phones")) {
        for (s in listOf(BackdropSlot.LIGHT_TALL, BackdropSlot.DARK_TALL)) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                MiniScreen(shown(s), s.dark, Modifier.fillMaxWidth().aspectRatio(0.48f), phone = true)
                Spacer(Modifier.height(6.dp))
                Text(s.label, fontSize = 13.sp, color = c.muted)
            }
        }
    }
    SectionTitle(BackdropText.LAPTOP)
    for (s in listOf(BackdropSlot.LIGHT_WIDE, BackdropSlot.DARK_WIDE)) {
        MiniScreen(shown(s), s.dark, Modifier.fillMaxWidth().aspectRatio(1.6f).testTag("backdrop-preview-${s.wire}"), phone = false)
        Spacer(Modifier.height(6.dp))
        Text(s.label, fontSize = 13.sp, color = c.muted, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(12.dp))
    }
}

/** A small empty channel over the form, as the chat draws it (phone) or the backdrop alone (laptop). */
@Composable
private fun MiniScreen(f: BackdropFile?, dark: Boolean, modifier: Modifier, phone: Boolean) {
    val shape = RoundedCornerShape(if (phone) 18.dp else 10.dp)
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF111111)
    val sub = if (dark) Color(0xFFC7C7CC) else Color(0xFF3A3A3C)
    val glass = if (dark) Color(0xFF1C1C1E).copy(alpha = 0.75f) else Color.White.copy(alpha = 0.78f)
    Box(modifier.clip(shape).background(if (dark) Color(0xFF000000) else Color(0xFFF2F2F7)).border(1.dp, Belfry.colors.line, shape)) {
        if (f != null) {
            BackdropPicture(f, Modifier.fillMaxSize())
            if (f.veil > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = f.veil.toFloat())))
        }
        if (phone) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().background((if (dark) Color(0xFF121214) else Color.White).copy(alpha = 0.82f)).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text("#garden", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ink, fontFamily = FontFamily.Default)
                }
                Column(
                    Modifier.padding(horizontal = 14.dp, vertical = 22.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(glass).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("No messages yet", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ink)
                    Text("Say hello to the garden.", fontSize = 8.sp, color = sub)
                }
            }
        }
    }
}

private enum class Want { PICTURE, VIDEO, SVG, PAGE }

private class Picked(val bytes: ByteArray, val name: String, val w: Int = 0, val h: Int = 0, val ms: Long = 0, val still: ByteArray? = null)

/** Reads a picked file and checks it before any upload (docs/branding.md §2.1; the belfry checks again). */
private suspend fun readPicked(context: Context, uri: Uri, want: Want): Picked {
    val name = displayName(context, uri) ?: when (want) { Want.VIDEO -> "video.mp4"; Want.SVG -> "drawing.svg"; Want.PAGE -> "page.html"; else -> "picture.jpg" }
    val cap = when (want) { Want.PICTURE -> 40L * 1024 * 1024; Want.VIDEO -> BackdropText.VIDEO_MAX; Want.SVG -> BackdropText.SVG_MAX; Want.PAGE -> BackdropText.PAGE_MAX }
    val raw = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) throw ActionException("too_large", BackdropText.TOO_BIG)
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: throw ActionException("read", "This file could not be read.")
    val type = BackdropText.sniff(raw)
    return when (want) {
        Want.PICTURE -> {
            // a picture the belfry would refuse (HEIC, over 5 MB) is made a JPEG of at most 2400 px here
            val ok = type in setOf("image/jpeg", "image/png", "image/webp") && raw.size <= BackdropText.PICTURE_MAX
            val bytes = if (ok) raw else Photos.loadJpeg(context, uri, 2400) ?: throw ActionException("wrong_type", BackdropText.WRONG_TYPE)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            Picked(bytes, if (ok) name else name.substringBeforeLast('.') + ".jpg", bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0))
        }
        Want.SVG -> if (type == "image/svg+xml") Picked(raw, name) else throw ActionException("wrong_type", BackdropText.WRONG_TYPE)
        Want.PAGE -> if (type == "text/html") Picked(raw, name) else throw ActionException("wrong_type", BackdropText.WRONG_TYPE)
        Want.VIDEO -> {
            if (type != "video/mp4" && type != "video/webm") throw ActionException("wrong_type", BackdropText.WRONG_TYPE)
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                if (ms > BackdropText.VIDEO_MAX_MS) throw ActionException("too_long", BackdropText.TOO_LONG)
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                // the still: the first second, for less motion and low power
                val still = r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { bmp ->
                    java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                }
                Picked(raw, name, w, h, ms, still)
            } finally {
                try { r.release() } catch (e: Exception) { }
            }
        }
    }
}

private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.take(120) else null
    }
} catch (e: Exception) { null }
