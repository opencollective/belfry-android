package sh.belfry.app.ui.panes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as Argb
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.places.Crest
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.app.ui.theme.branded
import sh.belfry.core.crypto.sha256Hex
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A community's own mark (the lead, 2026-12-26): the logo its stewards uploaded, else its theme's (its belfry draws one for
 * everybody: `<api>/wallet/logo.png`, the initial when there is no logo at all). Asked of that community's belfry only, once a
 * week, and kept on the device, so a list of several communities shows them offline and asks nobody anything while it scrolls.
 */
object CommunityMarks {
    private const val WEEK_MS = 7 * 86_400_000L
    private const val RETRY_MS = 10 * 60_000L
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val SIDE = 192
    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build() }
    private val held = ConcurrentHashMap<String, ImageBitmap>()
    private val triedAt = ConcurrentHashMap<String, Long>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Where community mark is: its uploaded logo first, then what its belfry draws. */
    fun sources(logo: String, apiBase: String): List<String> = listOf(logo, apiBase.trimEnd('/') + "/wallet/logo.png").filter { it.startsWith("https://") }

    private fun file(c: Context, key: String) = File(File(c.filesDir, "marks"), "$key.png")
    fun key(sources: List<String>) = sha256Hex(sources.joinToString(" ")).take(32)
    fun now(key: String): ImageBitmap? = held[key]

    /** The mark kept here, asked again when it is a week old; null: none yet (the shield shows). */
    suspend fun load(c: Context, sources: List<String>): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = key(sources)
        locks.getOrPut(key) { Mutex() }.withLock {
            val f = file(c, key)
            if (!held.containsKey(key) && f.exists()) BitmapFactory.decodeFile(f.path)?.let { held[key] = it.asImageBitmap() }
            val t = System.currentTimeMillis()
            val old = !f.exists() || t - f.lastModified() > WEEK_MS
            if (old && t - (triedAt[key] ?: 0L) > RETRY_MS) {
                triedAt[key] = t
                for (u in sources) {
                    val b = try { fetch(u) } catch (e: Exception) { null } ?: continue
                    held[key] = b.asImageBitmap()
                    try {
                        f.parentFile?.mkdirs()
                        val tmp = File(f.path + ".new")
                        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        tmp.renameTo(f)
                    } catch (e: Exception) { /* no room: asked again next time */ }
                    break
                }
            }
            held[key]
        }
    }

    private fun fetch(url: String): Bitmap? = http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
        val body = r.body ?: return null
        if (!r.isSuccessful || !r.header("Content-Type").orEmpty().startsWith("image/")) return null
        val src = body.source()
        src.request(MAX_BYTES + 1)
        if (src.buffer.size > MAX_BYTES) return null
        val bytes = src.buffer.readByteArray()
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= SIDE * 2) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.let(::trimmed)
    }

    /** The empty edge of a mark goes (white or see-through), a little stays: at 12 dp a logo in the middle of a white square is a dot. */
    fun trimmed(b: Bitmap): Bitmap {
        val w = b.width; val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        fun blank(p: Int) = Argb.alpha(p) < 16 || (Argb.red(p) > 245 && Argb.green(p) > 245 && Argb.blue(p) > 245)
        var l = w; var t = h; var r = -1; var d = -1
        for (y in 0 until h) for (x in 0 until w) if (!blank(px[y * w + x])) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > d) d = y }
        if (r < 0) return b
        val side = ((maxOf(r - l, d - t) + 1) * 1.2f).toInt().coerceAtMost(maxOf(w, h))
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        // on white, as its belfry draws it: a dark logo stays readable on the dark theme
        val canvas = android.graphics.Canvas(out).apply { drawColor(Argb.WHITE) }
        val k = SIDE.toFloat() / side
        val m = android.graphics.Matrix().apply { postTranslate(side / 2f - (l + r + 1) / 2f, side / 2f - (t + d + 1) / 2f); postScale(k, k) }
        canvas.drawBitmap(b, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
        return out
    }
}

/** Account A's community, by its mark; until one is here, the shield in that community's own accent. */
@Composable
fun CommunityMark(a: OpenAccount, width: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val may = !LocalInspectionMode.current && LocalNetworkImages.current && !a.session.localOnly
    val community = a.session.community
    val sources = remember(a.session.branding.logo, community.apiBase) { CommunityMarks.sources(a.session.branding.logo, community.apiBase) }
    val key = remember(sources) { CommunityMarks.key(sources) }
    var mark by remember(key) { mutableStateOf(CommunityMarks.now(key)) }
    if (may) LaunchedEffect(key) { CommunityMarks.load(context, sources)?.let { mark = it } }
    val m = mark
    if (m != null) Image(m, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.size(width).clip(RoundedCornerShape(width / 5)).testTag("community-mark"))
    else {
        val own = Belfry.colors.branded(community.brandPrimary, community.brandSecondary, community.brandColors)
        Icon(Crest, contentDescription = null, tint = own.accent, modifier = modifier.size(width).testTag("community-shield"))
    }
}
