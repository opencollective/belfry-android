package sh.belfry.app

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.info.FilesScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** CH-127: the Files page: Images or Files, no All; ⋯ makes a drop box link, no list of earlier ones. */
class FilesPageTest : DemoShots() {
    @Test fun chipsAndMenu() {
        compose.setContent { BelfryTheme { InDemo { FilesScreen(Demo.GENERAL) } } }
        compose.onNodeWithTag("files-chip-images").assertIsSelected()
        assertTrue("no All", compose.onAllNodesWithTag("files-chip-all").fetchSemanticsNodes().isEmpty())
        assertTrue("no drop box row in the list", compose.onAllNodesWithTag("drop-new").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("files-chip-files").performClick()
        compose.waitForIdle()
        assertTrue("Files: no picture grid", compose.onAllNodesWithTag("files-grid").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("files-more").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("files-drop-new").assertExists()
        assertTrue(compose.onAllNodesWithTag("files-drop-links").fetchSemanticsNodes().isEmpty())
    }
}
