package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.shell.ChannelDrawer
import sh.belfry.app.ui.shell.DrawerActions
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.MenuFold
import sh.belfry.core.model.townList

/** CH-120: the menu shows a section's first five, then Show more; Show fewer folds it again. */
class MenuFoldTest : DemoShots() {
    @Test fun fiveThenShowMore() {
        val s = ShellState(Demo.GENERAL).apply { place = ShellState.Place.TOWN }
        compose.setContent { BelfryTheme { InDemo { ChannelDrawer(s, DrawerActions({}, {}, {}, {})) } } }
        // the demo has more than five channels (the menu scrolls to the row: a lazy list draws only what is on screen)
        assertTrue(world.townList(session.pins.value.c, session.now()).list.size > MenuFold.LIMIT)
        val tag = "drawer-channels-more"
        compose.onNodeWithTag("town-drawer").performScrollToNode(hasTestTag(tag))
        assertTrue(compose.onAllNodesWithText(MenuFold.MORE).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("town-drawer").performScrollToNode(hasTestTag(tag))
        assertTrue("opened: Show fewer", compose.onAllNodesWithText(MenuFold.FEWER).fetchSemanticsNodes().isNotEmpty())
    }
}
