package sh.belfry.app

import androidx.compose.ui.test.onNodeWithText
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
}
