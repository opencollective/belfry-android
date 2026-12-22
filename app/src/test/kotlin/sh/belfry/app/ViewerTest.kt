package sh.belfry.app

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ImageViewerContent
import sh.belfry.app.ui.chat.Posted
import sh.belfry.app.ui.chat.ViewerImage
import sh.belfry.app.ui.chat.ViewerPicture
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

private fun picture(color: Int): android.graphics.Bitmap =
    android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }

/** UI-103: the one viewer says who posted each picture and leads to it. */
class ViewerTest : DemoShots() {
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun whoWhenAndTheWayToThePost() {
        val ms = world.messages(Demo.GARDEN).filter { it.pubkey != session.me }.distinctBy { it.pubkey }.take(2)
        assertEquals(2, ms.size)
        var closed = 0
        val image = ViewerImage(ms.map { m -> ViewerPicture(null, picture(0xFF6B4F3A.toInt()).asImageBitmap(), null, null, Posted(m.pubkey, m.at, Routes.thread(Demo.GARDEN, m.id))) }, 1)
        compose.setContent { BelfryTheme { InDemo { ImageViewerContent(image) { closed++ } } } }
        assertTrue(shows("2 of 2") && shows(world.displayName(ms[1].pubkey)))
        assertTrue("the last has no next", compose.onAllNodesWithTag("viewer-next").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("viewer-before").performClick()
        compose.waitUntil(5_000) { shows("1 of 2") && shows(world.displayName(ms[0].pubkey)) }
        compose.onNodeWithTag("viewer-go").performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
        assertEquals(Routes.thread(Demo.GARDEN, ms[0].id), nav.went.last())
    }
}

/** The picture of it (only with -Pshots). */
class Answers22ViewerShotsTest : DemoShots() {
    @Test fun viewer() {
        val m = world.messages(Demo.GARDEN).first { it.pubkey != session.me }
        val by = Posted(m.pubkey, m.at, Routes.thread(Demo.GARDEN, m.id))
        demoShot("viewer") { ImageViewerContent(ViewerImage(List(4) { ViewerPicture(null, picture(0xFF6B8F71.toInt()).asImageBitmap(), null, null, by) }, 1)) { } }
    }
}
