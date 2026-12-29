package sh.belfry.app.ui.signin

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.theme.Belfry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The globe of the first screen (UI-122; the web's src/multi/globe.ts, its numbers and its map as they are): the view pulls back from
 * Europe to the whole ball once, belfries rise and link up, then messages run along the lines (Xavier, 29 Dec 2026: "I liked the globe
 * moving. It's just that the perspective was off when it was moving"). Every picture is a ball seen by a camera that flies away from
 * it. Still for who turned animations off. The coasts: Natural Earth 1:110m (public domain).
 */
@Composable
fun Globe(modifier: Modifier = Modifier) {
    val resolver = LocalContext.current.contentResolver
    val still = remember { android.provider.Settings.Global.getFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var t by remember { mutableFloatStateOf(if (still) END else 0f) }
    if (!still) LaunchedEffect(Unit) {
        var last = 0L
        try {
            while (true) withInfiniteAnimationFrameMillis { now ->
                // (once it stands only messages move: half the pictures are enough; back from another app it goes on where it was)
                if (last == 0L) last = now
                else if (t <= WAIT + MOVE || now - last >= 30) { t += min(now - last, 100L); last = now }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { t = max(t, WAIT + MOVE + 4000f); throw e } // (a test's clock takes no endless animation: the whole ball)
    }
    val c = Belfry.colors
    val dark = c.isDark
    val look = remember(dark, c.text) { Look(c.text, Color(if (dark) 0xFF2C2C2E else 0xFFEDEDF0), Color(if (dark) 0xFF48484A else 0xFFC7C7CC), Color(if (dark) 0xFF2C2C2E else 0xFFE5E5EA), Color(if (dark) 0xFF3A3A3C else 0xFFD1D1D6)) }
    Canvas(modifier.aspectRatio(1f)) { ball(t, look, still) }
}

private class Look(val ink: Color, val land: Color, val coast: Color, val grid: Color, val edge: Color)

private const val END = 100_000f
private const val WAIT = 300f
private const val MOVE = 2800f
private const val STEPS = 16
private const val RAD = PI.toFloat() / 180
private fun clamp(x: Float) = x.coerceIn(0f, 1f)
private fun ease(x: Float) = x * x * x * (x * (x * 6 - 15) + 10)

/** A point of the ball: x to the right, y up, z towards Greenwich. */
private class V(val x: Float, val y: Float, val z: Float)
private fun at(lat: Float, lon: Float) = V(cos(lat * RAD) * sin(lon * RAD), sin(lat * RAD), cos(lat * RAD) * cos(lon * RAD))

/** Each coast a ring of points; [cut]: it follows the 180th meridian there, where the map is cut and no coast is. */
private class Ring(val at: List<V>, val cut: BooleanArray)
private val COASTS: List<Ring> by lazy {
    val s = java.util.Base64.getDecoder().decode(LAND)
    var i = 0
    fun num(): Int { var n = 0; var by = 0; do { val b = s[i++].toInt() and 255; n = n or ((b and 127) shl by); by += 7 } while (b > 127); return (n ushr 1) xor -(n and 1) }
    buildList {
        while (i < s.size) {
            val n = num(); var x = 0; var y = 0
            val cut = BooleanArray(n)
            add(Ring(List(n) { k -> x += num(); y += num(); cut[k] = abs(x) == 1440; at(y / 8f, x / 8f) }, cut))
        }
    }
}

/** Belfries, made up: the first 17, in Europe, stand there from the start; then Canada, then every other shore. */
private val TOWNS: List<V> by lazy { floatArrayOf(50.9f, 4.4f, 48.9f, 2.4f, 38.7f, -9.1f, 59.3f, 18.1f, 41.9f, 12.5f, 53.3f, -6.3f, 48.2f, 16.4f, 52.4f, 4.9f, 38.0f, 23.7f, 41.4f, 2.2f, 52.5f, 13.4f, 51.5f, -0.1f, 52.2f, 21.0f, 47.4f, 8.5f, 40.4f, -3.7f, 55.7f, 12.6f, 50.1f, 14.4f, 47.6f, -52.7f, 44.7f, -63.6f, 46.8f, -71.2f, 45.5f, -73.6f, 45.4f, -75.7f, 43.7f, -79.4f, 49.9f, -97.1f, 51.1f, -114.1f, 49.3f, -123.1f, 64.2f, -21.9f, 33.6f, -7.6f, 41.0f, 29.0f, 30.0f, 31.2f, 14.7f, -17.5f, 6.5f, 3.4f, 40.7f, -74.0f, 41.9f, -87.6f, 37.8f, -122.4f, 30.3f, -97.7f, 19.4f, -99.1f, 23.1f, -82.4f, 4.7f, -74.1f, -12.0f, -77.0f, -23.6f, -46.6f, -8.1f, -34.9f, -4.4f, 15.3f, -1.3f, 36.8f, 50.5f, 30.5f, 60.2f, 24.9f, 36.8f, 10.2f, 5.6f, -0.2f).toList().chunked(2).map { (a, b) -> at(a, b) } }
private fun rises(i: Int): Float = if (i < 17) -9999f else if (i < 26) 1100f + (i - 17) * 160 else 1930f + (i - 26) * 98

/** A line is a bow over the ground, the shortest way round; a message runs along it every 2.2 s. */
private class Link(val on: List<V>, val start: Float, val ms: Float, val phase: Float)
private val LINKS: List<Link> by lazy {
    LINKED.split(' ').mapIndexed { i, s ->
        val (n, m) = s.split('-').map { it.toInt() }
        val a = TOWNS[m]; val b = TOWNS[n]
        val angle = acos((a.x * b.x + a.y * b.y + a.z * b.z).coerceIn(-1f, 1f)); val k = sin(angle)
        Link(List(STEPS + 1) { j ->
            val q = j / STEPS.toFloat(); val p = sin((1 - q) * angle) / k; val o = sin(q * angle) / k; val h = 1 + angle * .045f * sin(q * PI.toFloat())
            V((a.x * p + b.x * o) * h, (a.y * p + b.y * o) * h, (a.z * p + b.z * o) * h)
        }, max(rises(n), rises(m)) + 210, 350 + angle * 350, i * .381966f % 1)
    }
}
/** The lines of the map, every 30 degrees. */
private val GRID: List<List<V>> by lazy { listOf(-30f, 0f, 30f, 60f).map { lat -> List(91) { at(lat, it * 4f) } } + List(12) { k -> List(38) { at(-74f + it * 4, k * 30f) } } }
private val TOWER: Path by lazy { PathParser().parsePathString("M-7 0V-15H-9V-20H-6V-18H-3V-20H3V-18H6V-20H9V-15H7V0Z M-2.5 0V-6A2.5 2.5 0 0 1 2.5 -6V0Z M-5 -20L0 -31L5 -20Z M-0.8 -31V-37H6V-33H0.8V-31Z").toPath().apply { fillType = PathFillType.EvenOdd } }

/** The picture at T ms. How high the camera is, in radii of the ball: from .1 over 50 N 8 E to 3.5 over 47 N 38 W. */
private fun DrawScope.ball(t: Float, look: Look, still: Boolean) {
    // up evenly to the eye (each moment by the same factor), and over the ocean once it is high enough for that to be calm
    val p = ease(clamp((t - WAIT) / MOVE)); val d = 1 + .1f * 35f.pow(p); val turn = p * p; val m = size.width / 2; val r = size.width * .475f
    val lat = (50 - 3 * turn) * RAD; val lon = (8 - 46 * turn) * RAD
    val sa = sin(lat); val ca = cos(lat); val so = sin(lon); val co = cos(lon); val f = r * sqrt(d * d - 1); val rim = 1 / d
    // right, up, towards the camera; what is nearer than RIM is on the side we see
    fun seen(v: V): V { val a = v.x * co - v.z * so; val b = v.x * so + v.z * co; return V(a, v.y * ca - b * sa, v.y * sa + b * ca) }
    fun put(v: V): Offset { val k = f / (d - v.z); return Offset(m + v.x * k, m - v.y * k) }
    fun Path.line(pts: List<V>, ground: Boolean) {
        var pen = false
        for (w in pts) {
            val v = seen(w); val q = put(v)
            // (a bow over the ground still shows beside the ball)
            if (v.z < rim && (ground || (q.x - m) * (q.x - m) + (q.y - m) * (q.y - m) < r * r)) pen = false
            else { if (pen) lineTo(q.x, q.y) else moveTo(q.x, q.y); pen = true }
        }
    }
    val px = 1.dp.toPx()
    drawPath(Path().apply { for (l in GRID) line(l, true) }, look.grid, style = Stroke(px, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * px, 6 * px))))

    // land that goes on behind the ball follows its edge there
    val land = Path().apply { fillType = PathFillType.EvenOdd }
    val coast = Path()
    val rect = Rect(m - r, m - r, m + r, m + r)
    for (ring in COASTS) {
        val l = ring.at.map(::seen)
        if (l.none { it.z >= rim }) continue
        var was = Float.NaN; var open = false
        for (i in 0..l.size) {
            val v = l[i % l.size]; val hid = v.z < rim
            val angle = atan2(-v.y, v.x)
            val q = if (hid) Offset(m + cos(angle) * r, m + sin(angle) * r) else put(v)
            val by = if (hid && !was.isNaN()) atan2(sin(angle - was), cos(angle - was)) else 0f
            if (i == 0) land.moveTo(q.x, q.y) else if (abs(by) > .05f) land.arcTo(rect, was / RAD, by / RAD, false) else land.lineTo(q.x, q.y)
            was = if (hid) angle else Float.NaN
            if (hid) open = false else { if (open && !(ring.cut[i % l.size] && ring.cut[i - 1])) coast.lineTo(q.x, q.y) else coast.moveTo(q.x, q.y); open = true }
        }
        land.close()
    }
    drawPath(land, look.land)
    drawPath(coast, look.coast, style = Stroke(px, join = StrokeJoin.Round))
    drawCircle(look.edge, r, Offset(m, m), style = Stroke(1.5f * px))

    // the lines, then what runs along them
    val u = size.width / 576
    drawPath(Path().apply { for (l in LINKS) { val s = clamp((t - l.start) / l.ms); if (s > 0) line(l.on.subList(0, 1 + ceil(s * STEPS).toInt()), false) } }, look.ink, alpha = if (still) .5f else .3f, style = Stroke(max(.5f * px, 1.2f * u)))
    if (!still) drawPath(Path().apply {
        for (l in LINKS) {
            if (t < l.start + l.ms) continue
            val h = (t / 2200 + l.phase) % 1 * 1.16f
            line(listOf(.16f, .107f, .053f, 0f).map { back ->
                val x = clamp(h - back) * STEPS; val i = min(STEPS - 1, x.toInt()); val a = l.on[i]; val b = l.on[i + 1]; val q = x - i
                V(a.x + (b.x - a.x) * q, a.y + (b.y - a.y) * q, a.z + (b.z - a.z) * q)
            }, false)
        }
    }, look.ink, alpha = .75f, style = Stroke(max(px, 2.6f * u), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // the belfries: as tall at every height; smaller where the ground turns away
    TOWNS.forEachIndexed { i, w ->
        val s = (t - rises(i)) / 450; val v = seen(w); val near = clamp((v.z - rim) / (1 - rim) * 5)
        if (s <= 0 || near == 0f) return@forEachIndexed
        val pop = if (s >= 1) 1f else if (s < .5f) s * 2.7f else 1.35f - (s - .5f) * .7f
        val q = put(v); val k = u * .5f * near * pop; val ring = (t - rises(i)) / 1100
        withTransform({ translate(q.x, q.y); scale(k, k, Offset.Zero) }) { drawPath(TOWER, look.ink); drawCircle(look.ink, 3.4f, Offset.Zero) }
        if (ring < 1 && i > 16) drawCircle(look.ink, u * 6.5f * (.2f + ring * 2.4f), q, alpha = .7f * (1 - ring), style = Stroke(px))
    }
}

private const val LINKED = "1-0 7-0 11-0 13-0 16-0 9-1 11-1 13-1 14-2 17-2 15-3 6-4 8-4 9-4 13-4 11-5 17-5 8-6 13-6 16-6 10-7 11-7 15-7 13-9 14-9 12-10 15-10 16-10 16-12 16-13 18-17 19-18 20-19 21-20 22-21 23-22 24-23 25-24 27-2 26-3 45-3 46-4 26-5 28-6 28-8 29-8 46-9 44-12 26-17 32-18 32-20 32-21 32-22 33-22 33-23 34-24 34-25 30-27 31-27 44-28 43-29 41-30 47-30 42-31 47-31 37-32 35-33 35-34 36-35 37-35 37-36 38-37 39-38 40-39 41-40 43-42"
/** In eighths of a degree, only what these views show. */
private const val LAND =
    "YKAG1wEEEwQHAQcBAwUKAwUECwEFAwMBDQURBxUJHQUVBRMNAQ0HBwQNBgMIAA4FDgEMAgoIBAAECAwCDAMGAwoAEAQIBAoIAggCBgQGAAoIDgoECAEIBgEKCgAKBggEBwQFEpQKZA0DBwwBGAYaDA" +
        "kGCQgRAQ8OzQeiAQ0BAwIGBAAGCAIEABCZCKQCAwMLAAcAAQYCAg4ACAEUzQmeAgUBBwIJBgIECAACAAwBCAMCA0aJCb4CDgECAg4ACAMEAAQFCAIABQgABgUFBQUCBwAFAAEBBQEBBAUBBQkDAgEE" +
        "CQQHAQkCBQMJBgIEDgEMAAYCBQgABgkCAgRS+QnsAgYFDgIGAw4JCgUEAAoDAAMMAAwHAQMLAQkACwIVAQoIBQQJAgUEAwoHAQ8GAwIVBAMCBgQPAgsJBQABAwcBBwIIBgQGCAIIBAwCBAIOAQwADt" +
        "cJ/AIDAAMIBQYCCgYBBgsK3QmqAw8DAQYIAgoADM8JqgMBCwMCAAgFBgACEqoEugQLBQIDDwUHAgMGCAAEBAoAFPwCvAQIBQwADAAAAwgCAQMVAQAEEwIU+AHkBAULAgUBBwsGBwIXCAQIEgEQAhKU" +
        "AZQFCAsBFQUCBwUFBAAUAwoKAUjQEdIEBQsCBwcLEwcbABcRCQYADBsDEwcRABALCRkLBwUGBBAJBAcKEAYIChAIDAogBhADEhwKBRgQCAYKFAESBgoSAggVAA0NDwyYAaIFAwsHBAMKBAYKBh7+Ec" +
        "IFDAEMBgIRFwMNDxcKBw8RAAEQBgwSAAQWBgwSDxD5B+gFCgEQAgcHBQATBgMGBgQO2weSBgcAFQQNCAYCFAMQBx63D4gGBwEZCAUEDQYBBg8CBwgCBBIDCAEQAQYDCAcQB0CBB6oGCQ0KBgoDBQMQ" +
        "AwYCEAMDCwoEAgkGCQcNBQAJAgIOAwIRDQkADAgPBBEAHQABBAoGBwQOChAaCggOBggAAwMUyxDgBhACAxEODQcABwgFCAcEAwgCBCr6EawGEBsXBAkVEA8ACwsKCQsDDAIQARIEDAAWBw4AFhAIBQ" +
        "gGAgQJBg8ADxZrxAYbCRcEDhAJEBYMDAgOABIJCQkECwrMAfoGCQ0RCgEGGAYQjxOSBw8FBwQBCA4GCAIKAQgDVi+qBxEREgQQAQMLDQ0QARATDAEIEQYHEgEBCQcFCAcPBxMAGwMHBAkHDQILBQcC" +
        "GBIOAhkEAwYQBAcKAgoYAQIKCQoTAgMEBggDBAkHABAHCAYSDAwMAQzZFL4HCQEJBAkEEAIOAQ7zCeIHBQcHAgMEAAIIBAYADJ0K7AcTCQkAAwYMBhYAFLsV/AcKAQoCDgUOAQsDCwQFAg0AAwAm0Q" +
        "qaCAIFCAIKAxIFEgMCBwoADAMNBRcECQgPBxUJBQoVAQ4IAg4GDibnAagIAwsSCRMLLQsNARUCKwYQBiMIHgQBBCEEDAoYAhgJGggUAxoIEL0JsggRAAMICAgOAgwDAAUBAS7vFaoICgMDCiwBIA0P" +
        "BxkAAA8HAw0ACwYVBAMIDwIRAQcGBAYTAwgHCQUAQCgLKg8U+QvSCAkFFQQLABUGDgYKBhIDCgMEAQjAFu4IEQEBBhQGDqsW7ggTAAAKAgAOABYDAAG6DqcL2AgADxQMFAkFCxAJEgoKDgISFgEYAR" +
        "YHAAcLBwwHAQcfCxUBDwQFBw0LBQcRCRUBDQUACREBEw0REQULABEWAwgNCAsWAh4FEAUKBxQDEgcaABIBAQ0EDwwRGA0MBAgQBxoLCBoIEgwKCgEMCQwTDBISBQ4FGgwCGgMSAQwGEAUUCQQFHAEA" +
        "CwYTDgMMBxYIEBIKCA4NFBUSEQUJFAkOBxoDCgUIDQwBBgUCEQsFCwUZAxMNGwEhAhcADwANCxMFFxURDQ4CGhQiDhgCDgcPCQYRBAsWBxoCEBIACwwFEwkjCQ8FEQsLAgAOHAwZABEBAgUPBQ8FEQ" +
        "UJCQEBAAcGCQYAAAYEAwEDCQEHAAsBBQEJAA0FGAQEAxUDCQAAAgMDBAEBCQsLAQQDAAMEAgcEAwIFBQUJCwQKBwgBDAEFAgkJAgwFAA0EAQIFAg8JCw8DCQkHAAcFAwUPCQkHBwcBCwILBg0ICQAH" +
        "CBEBCQAFAwkDAQcCAwYFBAcOBwwBBgQKAwoNDAUEDwcBAAcICQQRAQ0CCwAHAwQDAAUCAwEBBQIFAQsACwgNAQsECQANAw0LDwcHBQMHAAkABwQFBQ0DCwAVAQUCCQYHAgsMCwQHBgcQAwgHDgQMAg" +
        "wECgIKBgQKAA4EBAoEEgQOAAoABAEBBwcJAwkEAQMHAwsDBAEAAAECAAADAQcAAQAFAAEBBwEDAwABBQQBAgIEAQIABAIEAAIBAgIIAQYABgICAgYAAgEGAAICCAECAAQDBgMGAQQDAQEAAwIFAwMB" +
        "BQAHAAMABwEAAQcCAwMDAgMCAQQJBgUIBQYFAQMIAAQDCAIIBAoEBAQKAQgBCAEEAwYFCAAMDAgCAAQCDgoICgAAAg4ADAgGBAgGBgAEAwMFAAMJAQYFAAcHCQYLCAAEDAUGAAwUBgEIBAQGCQwACg" +
        "kABRAAEAIKBQwBCAQABBQCFAANBQYFDAEMBwQLCAAGAwoFCgkABwYBCgUGBRIDAgQOABADBgEMAxALBAcEAgQJChsIAQALCwsGBRwBAA8MChQFHAcICQMJFAYeBxgAGA0UEQwDDgAGBQYTAgkFGQcJ" +
        "FRUJEQsNAwAFCwIdAxkBCQUFARUPEwMPCwcDCREAFwULBREFEQsNDwELAgcBDwMHCwkRGw0LCQcHDwkHBQkRCQsECQENCAsBBwoBBxQNAQsKBQAHDxMXCR8BEQAEBwMLBAcJBQ8BDwYFBQINDAUIBg" +
        "QJDQMLCQMPAwcNAAsHBQsQCxADBQ0RCQsRDQUFBwQPDAkHAg0ABwMNBQEPBQARBhMKEwoDCgQKBwoBHAgOEAwXBg4OBhoSBQgiCQQFEwkCBhgGHAYMAxABEggAChoKGgYYARgEDAEUChQCHgYiBCQA" +
        "GgMWDwoBBh8QGxILCgUMAgYNFA8eDSAHCAMKCwwLBgYGBxAEDA4KCAwDBgUFCQYEBAEQBAIECgYKAQYKBAoGAQYGAAAIBAYIAgYKBggFBAQIAxACBAEOBQgFBAEIBAYDAAMGBwQFAQMDBQMDAQEBCA" +
        "kDAQEBBwABCgMDAwIDBgUAAwIHAAABAQIHBAMCAgQAAgMEBQQFAgEEAwQCBQMDAwYDAAEEAAYCBAUCBAQDBAcGAwYFBgcGAgQCAwACAQQDAgEDCQAFAgUEBwAFBAcCCQAHBAcGERIHBg0EBwELBQcB" +
        "CwQLBA8ICwIRBgsIAwQJAg8EBQgRCgcKAwYGAgEGBAQABAUIAQYDCA0QDwwHCg0IAwQECgcCCQgDDAcCCQgHCAAEBwwFDAAGCwgFAQcEAQUCBwILBAUMCwQBAgECBQIABAkEAwQFCgcGDQQHBAUCCQ" +
        "gABgcGBQADBwMBAAMICwoJCAcEAAwBCAcGCwYBAQMECQQHCgYABgYCCAsKCQQFCgUMBwwFDgEICwoFAgEECQIFBA0CAwIBCA8QCxYABAcGCw4BDAcKBAwBDgMMBhAEHAMWAw4DBgAEGAUIDQQEAQwF" +
        "DgEAHRALBhsICQ4CChMGAQwTDAAICQYNBgMOEwwJEA0CGQARBCEQDwQbBhUBHQgTBhEDBAkJAREBDQURAwEKCBAQBAMEEwcLCxUJDAcPCw8FDwUDBRkHAwcTBQkADwMPBQ0DGQUDBBIGEAYSCBICCA" +
        "YYCgIEDAYEDAgIEwMDAgcFCwgDAwUIDwcJAAAKAgYJBhUDCwgLBAAKCwYGCg4IBggMAgoDDggMAAwEAwgHAgwGCQARAwMBCwIXABUCBwgTCBYIJAgOAAEHIgANChMGCQgPBhUGCAgeABQIBAgQCBAC" +
        "HgYOABgIGAMMBQgCGgAAAxgDEAIiAx4BDgEUAhgDEgEeAxoHEAEOCBQEGAEYCBoECgcMBAQICgEcDRYKAgsUBAYEEgEYBSYFFgEQABYHFQccASwADAQSCRIIEQYMBhICDgAMAxAHEgIcBxoCFgAACg" +
        "4EGAUADwoODgAGEA8IEwgCEhIKFgEQBRYRDQdYoQ6SCQcHIgYYBxIIDgUMDwoICxAOAhABEgcKDQQLHAccBwEFGQEKBQMFHQIbBBEAHQUvARUBBwgVBA0BEw4MAhgCFgAWAh8EIQEVAAcGJAYXABsE" +
        "DAwMCCoKCocNlgkNCRkMBgIWABTFCZIJAgMRAA8AEQEDABEKAAYIACQBkAHnCpIJDAkODigGHA8BCyAGDgYkBxYHAgUeAhAJKAUOBQ4PGwUkCRoDGA8YAAMLGxETBhkQEwEBBxAJFgcGAwwPBQsTBi" +
        "cMFg0QCQQFKwghCBMIBgQXChcGAAMtAQsGCgoeAiACAwQECBYQAwgFBhkGHwYKBA8KDQINBAcDGwE7BB8EGQINBhAIFQAFEA4OEAYoBBzFDJ4JFAMcAgQDDQcYBwMNGQUPAgkGJwwABiABDwoO+hGU" +
        "CRcAIQIBAA4GFAIYBRTTC4wJDwsRAAkQAAYICBAEIgAeAxcNIIcP9ggpBwcIIwgEBg4MDAoNCjYEFgMqAQ4DEgUTAycLEwkM7BKyCREFGQAdBgQGHgEO2QuwCQcFFwATBAoIFgQOBRCSEroJDQs5AB" +
        "kDHwoIDBYCKgAYpwzMCQwHAAcFCxkBEQIAChkAAQwSARgGFgAqww3ECQYFEAIQAAIHCQc1AScHFwABBiIGRwEXBBYQEAQsBRwJHAAVDg4GEgEymAfsCAcBNQIDCBsEAQgQBAAIHg4NAiYOAwgkCDQK" +
        "NgQcBB4EDAcLAzcHLwcxDxcNGQ8EDTbpC9IJEAUgAA4DAwUSAwwDFAAYARoEIAAaABIFAgcJAxcBEwItAx8AGQIpBgUIAQgPCCECEQQGBhTDDtoJAQsLBQ0AHQcZARUEHAwgChgAnBSwDdAJBAcOBD" +
        "AAJAcMBQMHEQUpBwsFFAEYAw4ECAkIBBoCMgEEB0QBAAwiAxoCGgkGCQcFFAsYBxASGgcaBCADDAQaAQsOFgiQAQkOCSoLQAIgAQ4FAQsUBRQEHAAgAR4CHA0UBA0KCAgyAyIALgcWBQA/EwcVAhAH" +
        "CA0IAwIFAwUdBCsLDwEXCRUJBQcXDCkNBQYPBRUCAwkTDwAFFAMDFw0ABQ0GBRsHBREXAwMPFw8FDAUWCSQIFg4KAAgaAhwWHBAcDA4WEwAJDScRDRQnBScZDAkjAxcBAgwZAhMHLwQzBTMdPSUaAQ" +
        "gJDgMKCBIAGBEADQsPARMHFxcXAwsVERURCQkVCQkACQgVCwEDBQAFAwUFAgsHAwMBBQMJAwcDAAUBAQYDCgUOEwQJABEFBw8DCwUNAQEIAgwFEgwCCw4FBAEDBQEABAMCAwIEBgQCAQQECAACCQIH" +
        "BBUDCwcRAwoIAwYMCgcKDQURCwkJDwAHBwgLDgEABQ4FEgwOBQoAAgkVAwcHDwcHCxIHBg8KDQoLAAsJBQQHCgMBDQULBwELEQsTDxMVDRUNEQEJBQUEBwcVBxEBAw8JAQMMBAYVBgcDEwsNDwMLDA" +
        "8QEw4JCg0IHQEbDQkRCQ0NEw0FCgYKCwoNAgUIBxAPCAsAAgwNAAERBxUFDQILCgAGDwQNCAcKAQgHBAEKCQYJAgsBBQAFAgkGAwYNAAULAA0MEwwBCAcMAwwDCAAMAQgFBgMIBwgHCAEJAwoCCgQO" +
        "AAwEDgUIAhIFCAUUARQHDAkHEQkJAAcEBBQBEA0SAgYHAgsMAwoBCAEGBwoNAAIFBQcFAgEBBQIFAAEDCQATAwALBwkXCQ8TCwkPCQAHBwMPAwUBBQsEEwANBQ8AGQcBBwsGAw8FAwkHAw0OBxYFEA" +
        "UIBxADFAEKDxYFHgMWABIDEBcJCQIVFAgGAwYTDgkEBQoLDB0BGQAVAR0EEQQRAgUUBwILAQ8HEwQPDg8ECRALFAcBCQYFBwkCAgcAAwQLBgsIAwQFCgUCBwEDAgUEAwIFAgMADAQIBAIGBQAHAwkE" +
        "BQIAAAMOAgwACgAMCgwMCggEBgIBAQUBAQINCAkIBQwBCgEGCQYFBAEAAwMHAwUFAwULBwIBAwMHAgkAAQcACQUBBwMDCQAFAwAFBwMHAAkDBwELAwEFAQUPBxcFDwsFAAMACQUJAw0AAwEDAwMAAQ" +
        "MHAAUBCQADCgAIAQYDCgMIAgAACAICAQgBBgMGAQYHBgcMAw4LCgcECQ4BDAIKCRIHBgcCBQoCBAUIAwQFDAkMBwwHAQIKAgYCBgECAwUDCwMHAwMDBgcGCxgAAQYPCg8MGQYHBAkQEQMBAAkUDQID" +
        "Bg8DAQIRBhEGAwgFChEEDwoHFA0KCQgHBgUIAwQFAQUHAwYDBgMCBQgFCAAOBBICDgQIAgYCCgAEAAgECAAIBgYAAAMBCQAHAQUFDwURCRUNFQ0RERUPDRcPDwsREQMJAQELBwMFBQEBCQUFAQsFAw" +
        "cTAAkMBQADAwkAAwEHBgkIDwYDAgUBDwINAhkCBwMJBQsJCQ8FEQcRDwUDCQkHAwALBgsECQADBAABDwEFBAMBBQcFCwUTBwUFAAUEAQAHAwsBCwMHCwcBAQcHAwcJCxEPCQkLBxEFBwABBQkEBwMP" +
        "BAkBBQARBQsBCQUHAQUGBQAHCAABAQQACgUKBgQADAkOBw4LFAsMBQwDEAMMBRgAFAEIBQYHDgcUAwoNDgAOAQoCDgYOAAYGEAQGCgoECAIMAQgDBgMKAwoAAgYGBRABDAcKAgIDBgMMCxAPEAsOCR" +
        "ACBgIEBAwEDAMCBhICDgUKBQIDCAMCAAQPBQUCBQMNAAcKBQwJCgsADQANAQ0DFwcJBQ0DDQQFAAsCCQATAQkDDwUDAAMADwgNDA0ICwoDAgkGCQgBBgEMBQoHBgMCAwQBBgEEAwIHCAcAAwQCBAUC" +
        "AAQDDAIIBQwHBggCBgwECAAIBAgCEAEQAQgCCAMICQYCBgAIBgQGCAEGBgwKCgQCBAoCCAQKDAYKEAgGDgIODAgEDAwDFAgOAgoKChAIDAYKEAYKCgAKBRAAEAMIAA4KEgIKBhAGGgIcAggBDgYSAA" +
        "YDCgISBgwBAQcOBgIDBwcABQYDAw0JBwQJCAAEBwYBEgUIAgwBFgcIDQ4DFgUSBwgEBggBDAQIDAgKAhYDBgUGAQQBEAEEAxYAEAMQBQYBDAQIBg4ADAEEBwQGDAMMAAgEBAQAAgQIBAwCBAYMCAwB" +
        "DAQIBQYGBgkACwILBxcBCwgRAAMFCQEPCBEACRAJCgYMCQgSDhoCBgweARQKEgQaABwJGAUSAg4BEggECAMKCQYHAgUEFQ4RBg0KDAIODgkGGAYABA0BDQEJAw0BDQUACQgDEAIBBREBFQkHBAIGDw" +
        "YCAhAGBQQXBAEGDQEFCQsLAAMHAQMABREHBwUJBgkCBQ4FAwMRAAUDDQkFCAAEBwAJAhEFCgcHAQcABwgDAwQJCAUFAwgHCAMACQ0EBAcJAQYNCQANCAUMAQoFCAcKAQQBAgACCQYACAAKAgYBAgMC" +
        "AwQFBA8GCQYNBA0MBAIHBgAGCQIDBwUGAAYCAAQCDQILBQAHAQMGBw4HCA0SCwwABAMDAw4FDAMOBwIDAwUHCA0EBQsKBQEHBQAHDQcBAgYCCAQEBQgFCAUCAwgLAgUICwALCA0KCwgDEAcCDQYHAQ" +
        "cHBwANCR8EFQMBCQAJDQkVAwAFCQcFDQYHCQcBCQ0BCQ0TAA8ACQMFBQcABQYDCg8CBQMHAgcBAgwBCgUCAwYACggGAAYECgAGAwYABgAMBQYWDBQBFgAQAw4CGgEICgIgDxILCBcGAQoWBBoDAxIO" +
        "BSYMBA4OAg4ECAQOGBYGDAAEBAwABAMKCAEGAQoFCAAQAgQEBg4ABgYOBAEHAwUCAwgBAwUDAgsLBAcCBRADAAUQBAgEEgUIBQoEGggUBhADAgEOAQQIFgYDDAIMCAoOBg4LDAAEDAAKBQEJBgAIFA" +
        "YUAhIBEAASCA8IHQEbBRkBCQgNBgIQBw4IChAKJBAKBAEGFQgbAw0LAgkZCx0NCxUMCw4HDREPAwUbCQ0TAgcNEQAFDg0UCxYJCh8RFQMVCAUQAyYOCioOIBAeFiYeGg4sFCQGGgAYDB4AHAIyCRMF" +
        "EgkQBhoJLAE8EwwFAgsRBxkDRwwLARwLAhcUAwwDAggJBgoGKAkMBAkMJhAOARADCAoLCggKCwosBQoHFQEACQ4FGAQECiIIOA4MAQ8HFAEMBh4AFgYUCRIMEQgIBjAFFgM6EQoIDwgABBMCBgYHDg" +
        "AEHA4MEAwCKgMCBw0NCgMECwEVEAkFCR8VEgMIBhAEBAgOCAcKBgoPAgMIDBATDhwKAwwIAAgJBQ0SAwcMHAYgAh4JDQ4BEBwEJgEkAg0KEgoUAB4IKgIGBCoCDAMkCh4BBAgQBiYIHAUVA2aSBpQF" +
        "CAkIAQQDCwEDCwEFBQEABwYLDgMMBxYBGgQABAEKAhILBAQMCQACDhADDgYLCAMKDQMACwUKAAQECAMEEQYHDgcEAQYQAQIMDAIOAQQQAwoPAQsEEwUNAwcJDwEPDxAPAQkSEwzdC9gJBQAdAAMGIA" +
        "AKAwzhDdwJHQUXBgwEGAIWAQ6MA94JIwUbAgoECQYiBAYFDNkN6gkTAxkAAAIQBggBEP0L4AkVAQ0EBQYBBhQACgEUBRS/DOYJBgcZAhsGIQAOBBEEAQYgASoFDJIN5AlZBRwWDgIMASgHIqQC/Ak0" +
        "CycFBwsNAwcNEwAhCg4GFwQdDgsMKgYKBRYABgYYABaYA4YKHgUXBy0BLQQDBBUAEQgyBBYDEAQcsgaIChUBDQABAxEBEQQKBCMCHgIaAAIDCgQOAhgBFMAM7gkjASsEGQYNDBUEKgokBB4HJA8o7w" +
        "r6CRIDFQUbCxsAIQIRBgIGDAQdABEGCQYMCAoEEgIHBCYAFAcaAxwBgAHHCLIKKgEkARwDAAMnByUBDQMiACUJGQMZDSEBCQMvABYBCwMOBw8FFwMHBRUDAgMcAAADKQkpBi8DFwIdAgEIHgIHDAoC" +
        "KgcVChkEDgYcBAQGFQYFCCoADgEYBiMCNwEbBg0GEQQDBhgEFAAeAhgGFAASAwwIFAIeAjAACAAuAiQBhgKxA7gKZAsdBTsBVQAIAzgCMAUgBgwFDwkoBk4GMAEIBz8JCQMxAyQAEQsNCQIREgkXAB" +
        "kFHAcEDQ8BFA0jABQFBQUVAxcAFAkCBx8IBwMUAxYJBg0bAQsGEwgECREHKgEWACkNKwstBREADwUXESEJCQAVAxUDDQkACwkJGQ0ICwcLBw8VARcOHwAPCAkQGxQHCgEOFRAGDAsGEBIYBgYGBAwR" +
        "AwcDDwERBgEKBgoQACADGwoNBA8BDQQSEAkGCwoTEhMGAAYpCiEAKwAlAREGGwoqBiAAQwQjBgIGPAg6CAYGKQYOBjYMGAIFBiYEMAQyABIFKgomBRYBIgUlCgIGNgo4ARQGOAI="
