package sh.belfry.app

import androidx.compose.runtime.remember
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.app.ui.chat.MediaList
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Media
import sh.belfry.core.model.PictureRow

/** MSG-108: a message's pictures in one row, each in its own shape, the same height, no grid and no "+N". */
class PictureRowTest : DemoShots() {
    private fun pic(n: String, w: Int?, h: Int?) = Media("https://files.example.test/$n.png", "image/png", "$n.png", w, h)

    @Test fun fourPicturesStandInOneRowInTheirOwnShapes() {
        // a "Website updated" note with four screenshots: wide, tall, 4:3, and one with no dim
        val media = listOf(pic("a", 1600, 900), pic("b", 900, 1600), pic("c", 1200, 900), pic("d", null, null), Media("https://files.example.test/r.pdf", "application/pdf", "Route.pdf"))
        compose.setContent { BelfryTheme { InDemo { MediaList(media, remember { ChatState(Demo.GARDEN) }) } } }
        compose.waitForIdle()
        compose.onNodeWithTag("picture-row").assertExists()
        val boxes = (0..3).map { compose.onNodeWithTag("picture-row-$it", useUnmergedTree = true).getUnclippedBoundsInRoot() }
        for (b in boxes) assertEquals("one height for the row", PictureRow.ROW_H, (b.bottom - b.top).value, 0.6f)
        val widths = boxes.map { (it.right - it.left).value }
        assertEquals("16:9 keeps its shape", PictureRow.ROW_H * 16 / 9, widths[0], 0.6f)
        assertEquals("9:16 keeps its shape", PictureRow.ROW_H * 9 / 16, widths[1], 0.6f)
        assertEquals("4:3", PictureRow.ROW_H * 4 / 3, widths[2], 0.6f)
        assertEquals("no dim: 4:3 until it has loaded", PictureRow.ROW_H * 4 / 3, widths[3], 0.6f)
        // side by side, left to right, in one line (the row scrolls past the screen's edge)
        for (i in 1..3) {
            assertEquals("same top", boxes[0].top.value, boxes[i].top.value, 0.6f)
            assertTrue("after the one before", boxes[i].left >= boxes[i - 1].right)
        }
        assertTrue("past a phone's width: it scrolls sideways", widths.sum() > 400f)
        // for screen readers: the row says what it is, each picture where it stands
        compose.onNodeWithContentDescription("4 pictures, scroll sideways for more").assertExists()
        compose.onNodeWithContentDescription("Picture 3 of 4").assertExists()
        assertTrue("no +N tile", compose.onAllNodesWithText("+1").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("picture-row").assertExists()
        assertTrue("the PDF stays a file row", compose.onAllNodesWithText("Route.pdf").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun onePictureIsLargerAndWhole() {
        compose.setContent { BelfryTheme { InDemo { MediaList(listOf(pic("tall", 600, 1200)), remember { ChatState(Demo.GARDEN) }) } } }
        compose.waitForIdle()
        val b = compose.onNodeWithTag("picture-row-0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("1:2 fits 250 high", PictureRow.ONE_H, (b.bottom - b.top).value, 0.6f)
        assertEquals(PictureRow.ONE_H / 2, (b.right - b.left).value, 0.6f)
        assertTrue(b.bottom - b.top > 0.dp)
        compose.onNodeWithContentDescription("Picture").assertExists()
    }

    @Test fun theRowRunsToTheScreensEdge() {
        // a column 16 dp short of the screen's edge, as a channel message's
        compose.setContent {
            BelfryTheme {
                InDemo {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().padding(end = 16.dp).testTag("column")) {
                        MediaList(listOf(pic("a", 1600, 900), pic("b", 1600, 900), pic("c", 1600, 900)), remember { ChatState(Demo.GARDEN) })
                    }
                }
            }
        }
        compose.waitForIdle()
        val column = compose.onNodeWithTag("column").getUnclippedBoundsInRoot()
        val shown = compose.onNodeWithTag("picture-row-viewport", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("starts with the column", column.left.value, shown.left.value, 0.6f)
        assertEquals("runs past the column to the screen's edge", (column.right + 16.dp).value, shown.right.value, 0.6f)
        val second = compose.onNodeWithTag("picture-row-1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the second picture is cut by that edge", second.left < shown.right && second.right > shown.right)
    }
}
