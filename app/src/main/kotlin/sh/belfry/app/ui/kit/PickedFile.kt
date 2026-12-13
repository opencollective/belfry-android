package sh.belfry.app.ui.kit

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/** A file picked from the device: its display name, MIME type and bytes. */
class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

/**
 * Reads a picked document's bytes, display name and MIME type off the main thread.
 * Returns null when the file is larger than [maxBytes] (without reading past the limit).
 */
suspend fun readPickedFile(context: Context, uri: Uri, maxBytes: Int): PickedFile? = withContext(Dispatchers.IO) {
    val r = context.contentResolver
    var name = "file"
    var size = -1L
    r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
        if (cur.moveToFirst()) {
            cur.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i -> cur.getString(i)?.let { name = it } }
            cur.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cur.isNull(it) }?.let { i -> size = cur.getLong(i) }
        }
    }
    if (size > maxBytes) return@withContext null
    val bytes = r.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > maxBytes) return@withContext null
        }
        out.toByteArray()
    } ?: throw IOException("unreadable")
    PickedFile(name, r.getType(uri) ?: "application/octet-stream", bytes)
}
