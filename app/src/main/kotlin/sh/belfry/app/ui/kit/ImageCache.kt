package sh.belfry.app.ui.kit

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Process-wide in-memory cache of decoded local / decrypted / link-preview bitmaps (~16 MB),
 * avoiding repeated `BitmapFactory.decodeByteArray` passes while scrolling `LazyColumn`s.
 */
object ImageBitmapCache {
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun clear() = cache.evictAll()

    fun put(key: String, bitmap: ImageBitmap): ImageBitmap {
        cache.put(key, bitmap)
        return bitmap
    }

    /** Decodes [bytes], downsampling with `inSampleSize` so neither side exceeds [maxSide] when larger. */
    fun decodeSampled(bytes: ByteArray, maxSide: Int = 1600): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w > 0 && h > 0 && maxSide > 0) {
            while ((w / sample) > maxSide * 2 || (h / sample) > maxSide * 2) sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    } catch (e: Exception) {
        null
    }

    fun getOrDecode(key: String, bytes: ByteArray, maxSide: Int = 1600): ImageBitmap? =
        get(key) ?: decodeSampled(bytes, maxSide)?.also { put(key, it) }
}
