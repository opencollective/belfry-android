package sh.belfry.app

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import sh.belfry.app.ui.panes.CommunityLetter
import sh.belfry.app.ui.panes.CommunityMarks

/** A community's mark: its letter and colour without a logo, and that a small logo on a big white square isn't a dot. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34])
class CommunityMarksTest {
    @Test
    fun aCommunityWithoutALogoIsItsLetterOnItsOwnColour() {
        assertEquals("R", CommunityLetter.of("riverside Commons")); assertEquals("É", CommunityLetter.of(" «école»")); assertEquals("?", CommunityLetter.of("—"))
        assertEquals("the same community, the same colour", CommunityLetter.colour("belfry.sh"), CommunityLetter.colour(" Belfry.SH"))
        val six = listOf("belfry.sh", "openbelfry.org", "opensourcevillage.org", "enspiral.eu", "belfry.brussels", "votc.commonshub.dev").map { CommunityLetter.colour(it) }
        assertTrue("communities differ: $six", six.toSet().size >= 3)
    }

    @Test
    fun theWhiteAroundAMarkGoes() {
        val b = Bitmap.createBitmap(660, 660, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        for (x in 230 until 430) for (y in 180 until 480) b.setPixel(x, y, Color.BLUE)
        val t = CommunityMarks.trimmed(b)
        assertEquals(t.width, t.height)
        val blue = (0 until t.height).count { Color.blue(t.getPixel(t.width / 2, it)) > 200 && Color.red(t.getPixel(t.width / 2, it)) < 60 }
        assertTrue("most of the height: $blue of ${t.height}", blue > t.height * 0.75)
        assertEquals("a little white stays around it", Color.WHITE, t.getPixel(2, 2))
        // all white: left alone
        val none = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        assertTrue(CommunityMarks.trimmed(none) === none)
    }
}
