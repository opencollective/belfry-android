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

/** CH-127: the Files page: Images or Files, no All; a drop box link is made under Add photos (Xavier, 31 Dec 2026), no list of earlier ones. */
class FilesPageTest : DemoShots() {
    @Test fun chipsAndMenu() {
        compose.setContent { BelfryTheme { InDemo { FilesScreen(Demo.GENERAL) } } }
        compose.onNodeWithTag("files-chip-images").assertIsSelected()
        assertTrue("no All", compose.onAllNodesWithTag("files-chip-all").fetchSemanticsNodes().isEmpty())
        assertTrue("no drop box row in the list", compose.onAllNodesWithTag("drop-new").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("files-add-photos").assertExists()
        compose.onNodeWithTag("files-drop-new").assertExists()
        compose.onNodeWithTag("files-chip-files").performClick()
        compose.waitForIdle()
        assertTrue("Files: no picture grid", compose.onAllNodesWithTag("files-grid").fetchSemanticsNodes().isEmpty())
        assertTrue("only with the pictures", compose.onAllNodesWithTag("files-drop-new").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("files-drop-links").fetchSemanticsNodes().isEmpty())
    }
}
