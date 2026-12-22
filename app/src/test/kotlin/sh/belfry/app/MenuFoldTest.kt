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
import sh.belfry.core.model.myPods
import sh.belfry.core.model.townList

/** CH-120: the menu shows a section's first five, then Show more; Show fewer folds it again. */
class MenuFoldTest : DemoShots() {
    /** CH-124: no group in the menu, its badge without them; the bar's Groups counts the groups with something new, not their messages. */
    @Test fun noGroupInTheMenu() {
        val mine = world.myPods()
        assertTrue("the demo has groups of mine", mine.isNotEmpty())
        var counts: sh.belfry.app.ui.shell.PlaceCounts? = null
        val s = ShellState(Demo.GENERAL).apply { place = ShellState.Place.TOWN }
        compose.setContent { BelfryTheme { InDemo {
            counts = sh.belfry.app.ui.shell.rememberPlaceCounts()
            ChannelDrawer(s, DrawerActions({}, {}, {}, {}), wide = true)
        } } }
        compose.waitForIdle()
        compose.onNodeWithTag("town-drawer").performScrollToNode(hasTestTag("drawer-members"))
        compose.onNodeWithTag("town-drawer").performScrollToNode(hasTestTag("drawer-groups"))
        for (g in mine) assertTrue(g.name, compose.onAllNodesWithTag("drawer-row-" + g.id).fetchSemanticsNodes().isEmpty())
        assertTrue("no Groups section", compose.onAllNodesWithTag("drawer-groups-plus").fetchSemanticsNodes().isEmpty())
        val read = session.readState.value
        val fresh = mine.map { sh.belfry.core.read.Unread.channel(world, read, it.id, session.now()) }.filter { it > 0 }
        org.junit.Assert.assertEquals(fresh.size, counts!!.groups)
        org.junit.Assert.assertEquals(counts!!.channels + counts!!.dmConvs, counts!!.menu)
    }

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
