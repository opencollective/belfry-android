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

/** CH-122: the Files page: chips All · Images · Files; "New drop box link" in the ⋯, no row for it. */
class FilesPageTest : DemoShots() {
    @Test fun chipsAndMenu() {
        compose.setContent { BelfryTheme { InDemo { FilesScreen(Demo.GENERAL) } } }
        compose.onNodeWithTag("files-chip-all").assertIsSelected()
        assertTrue("no drop box row in the list", compose.onAllNodesWithTag("drop-new").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("files-chip-files").performClick()
        compose.waitForIdle()
        assertTrue("Files: no picture grid", compose.onAllNodesWithTag("files-grid").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("files-more").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("files-drop-new").assertExists()
    }
}
