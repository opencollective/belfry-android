package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import kotlinx.coroutines.runBlocking
import org.junit.Test
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CohostInvite

/** Pictures of the co-host invitation boards (Events canvas v20 events/cohost-cal-many, -list*; by hand: `-f shots='*CohostShots*'`). */
class CohostShotsTest : DemoShots() {
    private val names = listOf("Lina Moreau", "Ben Okafor", "Ana Silva", "Dev Patel")

    private fun invite(vararg ds: String) {
        ds.forEachIndexed { i, d -> session.events.demoCohostInvites[d] = CohostInvite("ci_$i", names[i % names.size], session.now() - 3600L * (i + 2)) }
        runBlocking { session.events.refreshCohostInvites() }
    }

    private fun waitFor(tag: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun openInvited() { compose.onNodeWithTag("calendar-tab-1").performClick(); waitFor("invited-list") }

    /** events/cohost-cal-many: no line; Invited's number. */
    @Test fun calMany() { invite(Demo.SWAP_D, Demo.REPAIR_D, Demo.PLAN_D, Demo.CALL_D); demoShot("cohost-cal-many", act = { waitFor("calendar-invited-new") }) { sh.belfry.app.ui.panes.PanesScreen(sh.belfry.app.ui.shell.ShellState().also { it.place = sh.belfry.app.ui.shell.ShellState.Place.CALENDAR }, sh.belfry.app.ui.panes.PlaceChoices(null)) } }

    /** events/cohost-list: To co-host, then the event invitations. */
    @Test fun list() { invite(Demo.SWAP_D, Demo.REPAIR_D, Demo.PLAN_D, Demo.CALL_D); demoShot("cohost-list", act = { openInvited(); waitFor("cohost-row-${Demo.SWAP_D}") }) { sh.belfry.app.ui.panes.PanesScreen(sh.belfry.app.ui.shell.ShellState().also { it.place = sh.belfry.app.ui.shell.ShellState.Place.CALENDAR }, sh.belfry.app.ui.panes.PlaceChoices(null)) } }

    /** events/cohost-list-undo: after a swipe, the row gone and the Undo bar. */
    @Test fun undo() {
        invite(Demo.SWAP_D, Demo.REPAIR_D, Demo.PLAN_D, Demo.CALL_D)
        demoShot("cohost-list-undo", act = {
            openInvited()
            waitFor("cohost-row-${Demo.SWAP_D}")
            session.events.holdCohost(session.events.cohostInvites.value.first { it.d == Demo.SWAP_D }, true)
            waitFor("cohost-undo-bar")
        }) { sh.belfry.app.ui.panes.PanesScreen(sh.belfry.app.ui.shell.ShellState().also { it.place = sh.belfry.app.ui.shell.ShellState.Place.CALENDAR }, sh.belfry.app.ui.panes.PlaceChoices(null)) }
    }
}
