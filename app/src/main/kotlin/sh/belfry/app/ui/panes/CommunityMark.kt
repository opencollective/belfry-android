package sh.belfry.app.ui.panes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as Argb
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.kit.AVATAR_COLORS
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.app.ui.theme.branded
import sh.belfry.core.crypto.sha256Hex
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The logo a community's stewards uploaded (belfry.json `branding.logo`), kept on the device: asked once a week, so a list of
 * several communities shows them offline and asks nobody anything while it scrolls. A community without one: [CommunityMark]
 * draws its letter, nothing is loaded.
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

    private fun file(c: Context, key: String) = File(File(c.filesDir, "marks"), "$key.png")
    fun key(logo: String) = sha256Hex(logo).take(32)
    fun now(key: String): ImageBitmap? = held[key]

    /** The mark kept here, asked again when it is a week old; null: none yet (the letter shows). */
    suspend fun load(c: Context, logo: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = key(logo)
        locks.getOrPut(key) { Mutex() }.withLock {
            val f = file(c, key)
            if (!held.containsKey(key) && f.exists()) BitmapFactory.decodeFile(f.path)?.let { held[key] = it.asImageBitmap() }
            val t = System.currentTimeMillis()
            val old = !f.exists() || t - f.lastModified() > WEEK_MS
            if (old && t - (triedAt[key] ?: 0L) > RETRY_MS) {
                triedAt[key] = t
                val b = try { fetch(logo) } catch (e: Exception) { null }
                if (b != null) {
                    held[key] = b.asImageBitmap()
                    try {
                        f.parentFile?.mkdirs()
                        val tmp = File(f.path + ".new")
                        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        tmp.renameTo(f)
                    } catch (e: Exception) { /* no room: asked again next time */ }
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

/** The letter a community without a logo goes by, and its colour (the lead, 2026-12-26). */
object CommunityLetter {
    fun of(name: String): String = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    /** One of the colours people without a picture have, by the domain: the one a community starts from. */
    fun first(domain: String): Int = (sha256Hex(domain.trim().lowercase()).take(6).toIntOrNull(16) ?: 0) % AVATAR_COLORS.size
    fun colour(domain: String): Color = AVATAR_COLORS[first(domain)]

    /**
     * The colour of [domain] on this phone (the lead, 2026-12-26): its own first one, or the next free one when another of my
     * communities with the same letter ([kept]: domain → letter and colour, those here before) has it. All seven taken: its own.
     */
    fun pick(domain: String, letter: String, kept: Map<String, Pair<String, Int>>): Int {
        val taken = kept.filter { it.key != domain && it.value.first == letter }.map { it.value.second }.toSet()
        val from = first(domain)
        return (0 until AVATAR_COLORS.size).map { (from + it) % AVATAR_COLORS.size }.firstOrNull { it !in taken } ?: from
    }
}

/** The colour each of my communities got, kept on this device: once given it never changes by itself. */
object CommunityColours {
    private const val PREFS = "community-colours"
    private var kept: MutableMap<String, Pair<String, Int>>? = null

    /** [communities]: domain and name, in the order they were added here. */
    @Synchronized
    fun see(c: Context, communities: List<Pair<String, String>>) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val map = kept ?: p.all.entries.mapNotNull { (k, v) ->
            val x = (v as? String)?.split(" ") ?: return@mapNotNull null
            x.getOrNull(1)?.toIntOrNull()?.takeIf { it in AVATAR_COLORS.indices }?.let { k to (x[0] to it) }
        }.toMap(HashMap()).also { kept = it }
        for ((d, name) in communities) {
            val domain = d.trim().lowercase()
            if (domain in map || name.isBlank()) continue
            val letter = CommunityLetter.of(name)
            val colour = CommunityLetter.pick(domain, letter, map)
            map[domain] = letter to colour
            p.edit().putString(domain, "$letter $colour").apply()
        }
    }

    @Synchronized fun of(domain: String): Color? = kept?.get(domain.trim().lowercase())?.let { AVATAR_COLORS[it.second] }
}

/** Account A's community: its logo, else its name's first letter on its accent (or on a colour of its domain). Never a shield. */
@Composable
fun CommunityMark(a: OpenAccount, width: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val may = !LocalInspectionMode.current && LocalNetworkImages.current && !a.session.localOnly
    val community = a.session.community
    val logo = a.session.branding.logo
    var mark by remember(logo) { mutableStateOf(if (logo.isEmpty()) null else CommunityMarks.now(CommunityMarks.key(logo))) }
    if (may && logo.startsWith("https://")) LaunchedEffect(logo) { CommunityMarks.load(context, logo)?.let { mark = it } }
    val m = mark
    val shape = RoundedCornerShape(width / 5)
    if (m != null) { Image(m, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.size(width).clip(shape).testTag("community-mark")); return }
    val own = if (community.brandColors != null || !community.brandPrimary.isNullOrEmpty()) Belfry.colors.branded(community.brandPrimary, community.brandSecondary, community.brandColors) else null
    // two demo accounts share one made-up domain: there the name tells them apart
    val ground = own?.accent ?: if (a.session.localOnly) CommunityLetter.colour(a.community) else remember(community.domain, a.community) {
        CommunityColours.see(context, listOf(community.domain to a.community)); CommunityColours.of(community.domain) ?: CommunityLetter.colour(community.domain)
    }
    val size = with(LocalDensity.current) { (width * 0.62f).toSp() }
    Box(modifier.size(width).clip(shape).background(ground).clearAndSetSemantics { }.testTag("community-letter"), contentAlignment = Alignment.Center) {
        Text(CommunityLetter.of(a.community), fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold, color = own?.onAccent ?: Color(0xFF1A231D), maxLines = 1)
    }
}
