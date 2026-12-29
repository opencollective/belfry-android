package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.CompositionLocalProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.nav.AccountsUi
import sh.belfry.app.ui.nav.LocalAccounts
import sh.belfry.app.ui.nav.LocalSignOutOf
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.panes.MePlace
import sh.belfry.app.ui.panes.MeText
import sh.belfry.app.ui.theme.BelfryTheme

/** Me over all communities, and in one. */
class MePlaceTest : TwoCommunities() {
    private val out = ArrayList<String>()
    private fun show(start: String? = null) {
        compose.setContent {
            BelfryTheme {
                CompositionLocalProvider(
                    LocalAccounts provides AccountsUi(home = session.accountId, signOutAll = { out.add("all") }, add = { out.add("add") }),
                    LocalSignOutOf provides { s -> out.add(s.accountId); null },
                ) { InBoth { MePlace(start) } }
            }
        }
        compose.waitForIdle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); compose.waitForIdle() }

    @Test fun myDefaultProfileAndMyCommunities() {
        show()
        compose.onNodeWithText(MeText.default(RIVERSIDE)).assertExists()
        tap("me-add")
        assertEquals(listOf("add"), out)
        tap("me-edit")
        assertEquals(session.accountId to Routes.editProfile(), went.last())
        tap("me-in-" + other.accountId)
        compose.onNodeWithText(MeText.here(HILLTOP)).assertExists()
        tap("me-settings")
        assertEquals("the settings of that community", other.accountId to Routes.ME, went.last())
        assertTrue("of one community only", compose.onAllNodesWithTag("me-app").fetchSemanticsNodes().isEmpty())
    }

    @Test fun outOfOneOnly() {
        show(other.accountId)
        tap("me-signout")
        compose.onNodeWithText("Log out of $HILLTOP?").assertExists()
        compose.onNodeWithTag("me-out").performClick()
        compose.waitUntil(5_000) { out.isNotEmpty() }
        assertEquals(listOf(other.accountId), out)
    }

    @Test fun outOfAll() {
        show()
        tap("me-signout")
        compose.onNodeWithText("Log out from all communities?").assertExists()
        compose.onNodeWithTag("me-out").performClick()
        compose.waitUntil(5_000) { out.isNotEmpty() }
        assertEquals(listOf("all"), out)
    }
}
