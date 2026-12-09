package sh.belfry.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.people.MembersScreen
import sh.belfry.app.ui.people.RequestScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.personReq

/** Pictures of the requests boards (UI-78, ONB-84; by hand: `-f shots='*RequestsShots*'`). */
class RequestsShotsTest : DemoShots() {
    private fun waitForRows() = compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("requests-title"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    /** home/members-request-post: Waiting for you, rows with ›, the 👍 chip, no buttons. */
    @Test fun list() = demoShot("requests-list", act = { waitForRows() }) { MembersScreen() }

    /** home/members-request-undo: Lina accepted, in the list with no mark, the Undo bar. */
    @Test fun undo() = demoShot("requests-undo", act = {
        waitForRows()
        runBlocking {
            val p = session.members.requests.value.first { it.id == 13 }
            session.members.decide(world.personReq(p, session.members.membership.value, session.community.name), true)
        }
        compose.waitForIdle()
    }) { MembersScreen() }

    /** home/members-request-open. */
    @Test fun opened() {
        runBlocking { session.members.refreshRequests() }
        demoShot("requests-open") { RequestScreen("p:13") }
    }

    /** home/members-vouch-who. */
    @Test fun vouchWho() = demoScreenShot("requests-vouch-who", act = {
        waitForRows()
        compose.onAllNodes(hasTestTag("vouch-chip") and hasText("👍 1"), useUnmergedTree = true).onFirst().performTouchInput { longClick() }
        compose.waitForIdle()
    }) { MembersScreen() }

    /** groups/request-post: a closed channel's request as the same row. */
    @Test fun group() { makeMeStewardOf(Demo.TOOLS); demoShot("requests-group") { ChannelPlaceScreen(Demo.TOOLS, ChannelPlaceKey.MEMBERS) } }

    /** home/members-request-open, stage 2: the request's thread and "Reply to Lina". */
    @Test fun thread() {
        runBlocking { session.members.refreshRequests() }
        demoShot("requests-thread") { RequestScreen("p:13") }
    }
}
