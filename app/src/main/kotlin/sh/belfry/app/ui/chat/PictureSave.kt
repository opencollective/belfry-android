package sh.belfry.app.ui.chat

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * "Save picture" in the full-screen viewer (Xavier, 2026-12-22): the ORIGINAL file, never the shrunken bitmap on screen, into
 * the phone's Pictures/Belfry (MediaStore, no permission). Android 8 and 9 would need a storage permission for that: there the
 * system asks where to save instead.
 */
object PictureSave {
    const val LABEL = "Save picture"
    const val SAVED = "Picture saved"
    const val FAILED = "Couldn’t save the picture"
    private const val FOLDER = "Belfry"
    private const val MAX = 60L * 1024 * 1024

    /** Its own scope: closing the viewer doesn't stop a save under way. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }

    class Picture(val bytes: ByteArray, val mime: String, val name: String)

    /** The picture on screen: its [original] bytes, else what is at [url], else [bitmap] as a PNG. Null: it can't be had. */
    suspend fun load(context: Context, url: String?, bitmap: ImageBitmap?, name: String?, original: (suspend () -> ByteArray?)?): Picture? =
        withContext(Dispatchers.IO) {
            val bytes = original?.invoke()
                ?: url?.takeIf { it.startsWith("https://") }?.let { cached(context, it) ?: download(it) }
                ?: bitmap?.let { png(it) }
                ?: return@withContext null
            val mime = mime(bytes) ?: return@withContext null
            Picture(bytes, mime, fileName(name ?: url?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('/'), mime))
        }

    /** What the picture loader already keeps of [url]: the file as it was downloaded (works offline). */
    @OptIn(ExperimentalCoilApi::class)
    private fun cached(context: Context, url: String): ByteArray? = try {
        context.imageLoader.diskCache?.openSnapshot(url)?.use { it.data.toFile().readBytes() }?.takeIf { mime(it) != null }
    } catch (e: Exception) {
        null
    }

    private fun download(url: String): ByteArray? =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null || body.contentLength() > MAX) return null
            val src = body.source()
            if (src.request(MAX + 1)) null else src.readByteArray()
        }

    private fun png(b: ImageBitmap): ByteArray =
        ByteArrayOutputStream().also { b.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** The picture's type read from its bytes (never from a name or a header); null: not a picture this phone knows. */
    fun mime(b: ByteArray): String? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        o.outMimeType?.takeIf { it.startsWith("image/") }
    } catch (e: Exception) {
        null
    }

    private val EXT = mapOf(
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp",
        "image/heic" to "heic", "image/heif" to "heif", "image/avif" to "avif", "image/bmp" to "bmp",
    )
    private val KNOWN = Regex("\\.(jpe?g|png|gif|webp|hei[cf]|avif|bmp)$", RegexOption.IGNORE_CASE)

    /** A safe file name with the ending its bytes call for ("Plan.PNG" that is a JPEG → "Plan.jpg"). */
    fun fileName(name: String?, mime: String): String {
        val base = name.orEmpty().replace(KNOWN, "").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim(' ', '.').take(80)
        val ext = EXT[mime] ?: mime.substringAfter('/')
        return base.ifBlank { "Belfry picture" } + "." + ext
    }

    /** Into Pictures/Belfry; a half-written one is removed. */
    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun toGallery(context: Context, p: Picture) = withContext(Dispatchers.IO) {
        val r = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, p.name)
            put(MediaStore.MediaColumns.MIME_TYPE, p.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = r.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw IOException("no place for it")
        try {
            write(context, uri, p)
            r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            r.delete(uri, null, null)
            throw e
        }
    }

    suspend fun write(context: Context, uri: Uri, p: Picture) = withContext(Dispatchers.IO) {
        (context.contentResolver.openOutputStream(uri) ?: throw IOException("can't write there")).use { it.write(p.bytes) }
    }

    fun say(context: Context, words: String) = Toast.makeText(context.applicationContext, words, Toast.LENGTH_SHORT).show()
}
