package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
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
        // six more channels of mine, each with a message (a channel is in my list once I wrote there)
        started()
        runBlocking {
            repeat(6) { i ->
                val id = session.createChannel("fold-$i", "")
                session.send(sh.belfry.core.model.Actions.postMessage(id, "Hello $i"))
            }
        }
        compose.waitUntil(10_000) { settle(); world.townList(session.pins.value.c, session.now()).list.size > MenuFold.LIMIT }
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
