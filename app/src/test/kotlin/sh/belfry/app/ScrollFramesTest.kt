package sh.belfry.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.panes.ScrollFrames

/** Diagnostics' late frames (the test app): only while something moves, and never a name or a message. */
class ScrollFramesTest {
    @Test
    fun lateIsLateAndAPauseIsNot() {
        val ms = 1_000_000L
        val s = ScrollFrames(16 * ms)
        s.frame(100 * ms, false)
        for (i in 1..8) s.frame((100 + 16L * i) * ms, true)
        s.frame(278 * ms, true) // 50 ms after the last
        s.frame(900 * ms, false) // the finger rested
        s.frame(916 * ms, true)
        assertEquals("Town: 1 of 10 frames late, longest 50 ms", s.line("Town"))
        ScrollFrames.clear()
        assertEquals(null, ScrollFrames.report(60f))
        ScrollFrames.keep("Town", s)
        assertTrue(ScrollFrames.report(60f)!!.endsWith(s.line("Town")))
        ScrollFrames.clear()
    }

    @Test
    fun onlyTheTestApp() = assertFalse(BuildConfig.TEST_APP)
}
