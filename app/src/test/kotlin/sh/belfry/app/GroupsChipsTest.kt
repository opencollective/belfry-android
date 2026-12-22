package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.places.GroupsPlace
import sh.belfry.app.ui.theme.BelfryTheme

/** Board home/groups-chips: All · the tags in use; one chip at a time narrows the list. */
class GroupsChipsTest : DemoShots() {
    @Test fun aTagNarrowsTheList() {
        compose.setContent { BelfryTheme { InDemo { GroupsPlace() } } }
        fun shown(name: String) = compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
        assertTrue("All lists both", shown("Reading circle") && shown("Finance"))
        compose.onNodeWithTag("groups-tag-books").performClick()
        compose.waitForIdle()
        assertTrue("#books: Reading circle only", shown("Reading circle") && !shown("Finance"))
        compose.onNodeWithTag("groups-all").performClick()
        compose.waitForIdle()
        assertTrue("All again", shown("Finance"))
    }
}
