package sh.belfry.app

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import sh.belfry.app.ui.panes.CommunityColours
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
        // openbelfry.org and belfry.brussels start from the same colour and are both a B: the one added later gives way, for good
        val kept = LinkedHashMap<String, Pair<String, Int>>()
        for (d in listOf("openbelfry.org", "belfry.brussels", "belfry.sh")) kept[d] = "B" to CommunityLetter.pick(d, "B", kept)
        assertEquals(CommunityLetter.first("openbelfry.org"), CommunityLetter.first("belfry.brussels"))
        assertEquals(CommunityLetter.first("openbelfry.org"), kept["openbelfry.org"]!!.second)
        assertEquals("three B, three colours: $kept", 3, kept.values.map { it.second }.toSet().size)
        assertEquals("another letter may have the same colour", CommunityLetter.first("belfry.brussels"), CommunityLetter.pick("belfry.brussels", "X", kept))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        CommunityColours.see(app, listOf("one.example" to "Oak"))
        val was = CommunityColours.of("one.example")
        CommunityColours.see(app, listOf("two.example" to "Oslo", "one.example" to "Renamed"))
        assertEquals("never changes by itself", was, CommunityColours.of("one.example"))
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
