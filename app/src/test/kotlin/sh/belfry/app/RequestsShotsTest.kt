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
import sh.belfry.app.ui.people.PendingRequestsScreen
import sh.belfry.app.ui.people.RequestScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.personReq

/** Pictures of the requests boards (UI-78, ONB-84; by hand: `-f shots='*RequestsShots*'`). */
class RequestsShotsTest : DemoShots() {
    private fun waitForRows() = compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("request-row"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    /** home/members-pending-line (ONB-89): Members' one line "N pending requests". */
    @Test fun pendingLine() = demoShot("requests-pending-line", act = {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("requests-pending"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }) { MembersScreen() }

    /** home/members-request-post (ONB-89): Pending requests, the info bubble, rows with ›, the 👍 chip, no buttons. */
    @Test fun list() = demoShot("requests-list", act = { waitForRows() }) { PendingRequestsScreen() }

    /** home/members-request-undo: Lina accepted, in the list with no mark, the Undo bar. */
    @Test fun undo() = demoShot("requests-undo", act = {
        waitForRows()
        runBlocking {
            val p = session.members.requests.value.first { it.id == 13 }
            session.members.decide(world.personReq(p, session.members.membership.value, session.community.name), true)
        }
        compose.waitForIdle()
    }) { PendingRequestsScreen() }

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
    }) { PendingRequestsScreen() }

    /** groups/request-post: a closed channel's request as the same row. */
    @Test fun group() { makeMeStewardOf(Demo.TOOLS); demoShot("requests-group") { ChannelPlaceScreen(Demo.TOOLS, ChannelPlaceKey.MEMBERS) } }

    /** groups/request-thread (ONB-89): a closed group's request opened by one of its members: reactions, a reply, "Reply to Lena". */
    @Test fun groupThread() {
        joinAsMember(Demo.TOOLS)
        val id = world.group(Demo.TOOLS)!!.applications.first().ev.id
        session.demoAddEvents(listOf(
            Demo.kofi.signNow(sh.belfry.core.nostr.EventTemplate(7, "☕", listOf(listOf("h", Demo.TOOLS), listOf("e", id), listOf("p", Demo.lena.pubkey), listOf("k", "9021")), session.now() - 600)),
            Demo.kofi.signNow(sh.belfry.core.nostr.EventTemplate(1111, "The sander is free from Thursday.", listOf(
                listOf("h", Demo.TOOLS), listOf("E", id, "", Demo.lena.pubkey), listOf("K", "9021"), listOf("P", Demo.lena.pubkey),
                listOf("e", id, "", Demo.lena.pubkey), listOf("k", "9021"), listOf("p", Demo.lena.pubkey)), session.now() - 300)),
        ))
        compose.waitForIdle()
        demoShot("requests-group-thread") { RequestScreen("g:${Demo.TOOLS}:${Demo.lena.pubkey}") }
    }

    /** home/members-request-open, stage 2: the request's thread and "Reply to Lina". */
    @Test fun thread() {
        runBlocking { session.members.refreshRequests() }
        demoShot("requests-thread") { RequestScreen("p:13") }
    }
}
