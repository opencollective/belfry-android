package sh.belfry.app.ui.panes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.Channel
import java.util.Locale

/**
 * How the last scroll of each place went, for Diagnostics in the test app (the lead, 2026-12-26: Town on a real device). It counts
 * the screen's own beats that came late while something moved. Numbers only, in memory only: gone with the app, sent nowhere.
 */
class ScrollFrames(private val periodNs: Long) {
    var frames = 0
        private set
    var late = 0
        private set
    var longestNs = 0L
        private set
    private var before = 0L

    /** A frame at AT; MOVED: the list moved since the one before. A pause of the finger isn't a late frame. */
    fun frame(at: Long, moved: Boolean) {
        val gap = at - before
        if (before != 0L && moved) {
            frames++
            if (gap > periodNs * 3 / 2) late++
            if (gap > longestNs) longestNs = gap
        }
        before = at
    }

    fun line(place: String): String = "$place: $late of $frames frames late, longest ${longestNs / 1_000_000} ms"

    companion object {
        private const val QUIET_NS = 200_000_000L
        private val last = LinkedHashMap<String, ScrollFrames>()
        @Synchronized fun keep(place: String, s: ScrollFrames) { if (s.frames >= 5) { last.remove(place); last[place] = s } }
        @Synchronized fun clear() = last.clear()
        /** Diagnostics' lines, the newest scroll last; null: nothing scrolled yet. */
        @Synchronized fun report(hz: Float): String? = if (last.isEmpty()) null else
            "Last scroll per place (screen ${String.format(Locale.ROOT, "%.0f", hz)} Hz)\n" + last.entries.joinToString("\n") { it.value.line(it.key) }

        /** One scroll, from its first movement (MOVED) until nothing moved for a moment. */
        internal suspend fun follow(moved: Channel<Unit>, periodNs: Long): ScrollFrames {
            val s = ScrollFrames(periodNs)
            var at = withFrameNanos { it }
            s.frame(at, false)
            var lastMove = at
            while (at - lastMove < QUIET_NS) {
                at = withFrameNanos { it }
                val m = moved.tryReceive().isSuccess
                if (m) lastMove = at
                s.frame(at, m)
            }
            return s
        }
    }
}

/** Watches every scroll inside. Nothing at all, not even a listener, unless ON (the test app). */
@Composable
internal fun Modifier.watchingScroll(place: String, on: Boolean): Modifier {
    if (!on) return this
    val context = LocalContext.current
    val moved = remember(place) { Channel<Unit>(Channel.CONFLATED) }
    val listener = remember(moved) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) moved.trySend(Unit)
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(moved) {
        val period = (1_000_000_000L / screenHz(context)).toLong()
        while (true) { moved.receive(); ScrollFrames.keep(place, ScrollFrames.follow(moved, period)) }
    }
    return this.nestedScroll(listener)
}

internal fun screenHz(context: android.content.Context): Float =
    (context.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate?.takeIf { it > 1f } ?: 60f
