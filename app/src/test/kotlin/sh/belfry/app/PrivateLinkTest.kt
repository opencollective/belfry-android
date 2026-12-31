package sh.belfry.app

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.PrivateLinkScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.References

/** CH-135: a link into a private conversation opens the message where it is; anywhere else the same words for everybody. */
class PrivateLinkTest : DemoShots() {
    @Test fun itLeadsToTheMessage() {
        val d = session.dms.value.items.first { it.kind == 14 && it.root == null }
        compose.setContent { BelfryTheme { InDemo { PrivateLinkScreen("m", d.rid) } } }
        compose.waitForIdle()
        assertEquals(Routes.conversationAt(d.conv, d.rid), nav.went.last())
    }

    @Test fun notHere() {
        val before = nav.went.size
        compose.setContent { BelfryTheme { InDemo { PrivateLinkScreen("m", "c".repeat(64)) } } }
        compose.waitForIdle()
        compose.onNodeWithText(References.PRIVATE_NOT_HERE).assertExists()
        assertEquals("nowhere", before, nav.went.size)
    }

    /** By hand: -f shots='*PrivateLinkTest.shot*'. A held comment, and what somebody outside reads. */
    @Test fun shotComment() {
        val g = sh.belfry.core.engine.Demo.GARDEN
        val t = world.tasks(g).first()
        kotlinx.coroutines.runBlocking { session.commentTask(g, t.id, "The gate stays open until six", emptyList(), emptyList()) }
        demoScreenShot("comment-menu", act = {
            compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodesWithTag("todo-comment-row").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("todo-comment-row").onLast().performTouchInput { longClick() }
        }) { sh.belfry.app.ui.info.TodoScreen(g, t.id) }
    }

    @Test fun shotNotHere() = demoShot("private-link") { PrivateLinkScreen("m", "c".repeat(64)) }
}
