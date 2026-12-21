package sh.belfry.app

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.ProfileActivityScreen
import sh.belfry.app.ui.people.ProfileByNameScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Profiles
import sh.belfry.core.model.agentOwner
import sh.belfry.core.model.personActivity
import sh.belfry.core.model.personTodos

/** A profile (UI-68 / UI-64 / UI-65; Home canvas home/profile-android, profile-qr-android), driven in the demo. */
class ProfilesTest : DemoShots() {
    private fun open(pk: String) = compose.setContent { BelfryTheme { InDemo { ProfileScreen(pk) } } }

    @Test
    fun aHeaderWithoutLabelsThenToDosFirst() {
        val tomas = Demo.tomas.pubkey
        assertTrue("Tomás works on the greenhouse door", world.personTodos(tomas, session.now()).working.isNotEmpty())
        open(tomas)
        compose.onNodeWithTag("profile-place").assertExists()
        compose.onNodeWithTag("role-row").assertExists()
        assertTrue(compose.onAllNodesWithTag("profile-tag").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("profile-message").assertExists()
        compose.onNodeWithTag("profile-email").assertExists()
        compose.onNodeWithTag("profile-qr").assertExists()
        compose.onNodeWithTag("profile-share").assertDoesNotExist()
        compose.onNodeWithTag("profile-todos").assertExists()
        assertTrue(compose.onAllNodesWithText(Profiles.WORKING_NOW).fetchSemanticsNodes().isNotEmpty())
        // no Role, Tags or Place sections, no "Channels in common"
        for (gone in listOf("Role", "Tags", "Place", "Channels in common")) {
            assertTrue(gone, compose.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun myOwnProfileHasOnlyTheQrCode() {
        open(session.me)
        compose.onNodeWithTag("profile-qr").assertExists()
        compose.onNodeWithTag("profile-message").assertDoesNotExist()
        compose.onNodeWithTag("profile-email").assertDoesNotExist()
        compose.onNodeWithTag("profile-edit").assertExists()
    }

    @Test
    fun theQrCodeSwitchesBetweenTheProfileLinkAndTheAddress() {
        open(Demo.tomas.pubkey)
        compose.onNodeWithTag("profile-qr").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("qr-text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("qr-text").assertTextEquals("https://chat.${Demo.DOMAIN}/u/tomas")
        compose.onNodeWithTag("qr-email").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("qr-text").assertTextEquals("tomas@${Demo.DOMAIN}")
        assertTrue(compose.onAllNodesWithText(Profiles.EMAIL_FOOT).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun recentActivityShowsFiveThenViewAll() {
        val maya = Demo.maya.pubkey
        val todos = world.personTodos(maya, session.now())
        val all = world.personActivity(maya, skip = todos.ids)
        assertTrue("Maya did more than 5 things: ${all.size}", all.size > Profiles.SHOWN)
        open(maya)
        assertEquals(Profiles.SHOWN, compose.onAllNodes(hasTestTag("activity-row") and hasAnyAncestor(hasTestTag("profile-recent"))).fetchSemanticsNodes().size)
        compose.onNodeWithTag("activity-all").performScrollTo().performClick()
        assertEquals(Routes.profileActivity(maya), nav.went.last())
    }

    @Test
    fun theFullListHasEverything() {
        val maya = Demo.maya.pubkey
        compose.setContent { BelfryTheme { InDemo { ProfileActivityScreen(maya) } } }
        assertEquals(world.personActivity(maya).size, compose.onAllNodesWithTag("activity-row").fetchSemanticsNodes().size)
    }

    @Test
    fun nothingFromAGroupIAmNotIn() {
        // the Private group I'm not in never shows; its events are not even in the World
        val all = Demo.run { listOf(maya, tomas, lena, joris, aroha, sam, ines, kofi) }.flatMap { world.personActivity(it.pubkey) }
        assertTrue(all.none { it.group == Demo.POD_SECRET })
    }

    @Test
    fun myAgentIsRenamedOnItsProfile() {
        val pip = Demo.pip.pubkey
        runBlocking { session.setMyAgent(pip, true) }
        settle()
        open(pip)
        compose.onNodeWithTag("agent-owner").assertExists()
        assertTrue(compose.onAllNodesWithText(Profiles.YOUR_AGENT).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("agent-rename").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("rename-sheet").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("agent-name"))).performTextReplacement("Lou")
        compose.onNodeWithTag("rename-save").performClick()
        compose.waitUntil(5_000) { world.realName(pip) == "Lou" }
        assertEquals("Lou", session.community.agentNames[pip])
    }

    @Test
    fun myAgentIsRemovedAfterAsking() {
        val pip = Demo.pip.pubkey
        runBlocking { session.setMyAgent(pip, true) }
        settle()
        open(pip)
        compose.onNodeWithTag("agent-remove").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(Profiles.REMOVE_TITLE).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(session.me, world.agentOwner(pip))
        compose.onNodeWithTag("agent-remove-confirm").performClick()
        compose.waitUntil(5_000) { world.agentOwner(pip) == null }
        assertNull(world.agentOwner(pip))
    }

    @Test
    fun someoneElsesAgentHasNoRename() {
        // Wren is Kofi's; I am an admin of the demo: Remove, never Rename
        open(Demo.wren.pubkey)
        compose.onNodeWithTag("agent-remove").assertExists()
        compose.onNodeWithTag("agent-rename").assertDoesNotExist()
    }

    @Test
    fun aProfileLinkFindsThePersonByUsername() {
        compose.setContent { BelfryTheme { InDemo { ProfileByNameScreen("tomas") } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("profile-qr").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("no-one-here").assertDoesNotExist()
    }

    @Test
    fun aProfileLinkToNobodySaysSo() {
        compose.setContent { BelfryTheme { InDemo { ProfileByNameScreen("nobody") } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("no-one-here").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText(Profiles.NO_ONE).fetchSemanticsNodes().isNotEmpty())
    }

    /** UI-97: a tap on a profile's picture shows it large (a profile with no picture has nothing to tap: `pic == null`). */
    @Test fun thePictureOpensLarge() {
        runBlocking { session.send(sh.belfry.core.model.Actions.saveProfile(kotlinx.serialization.json.JsonObject(emptyMap()), "Me", "", picture = "https://example.org/me.jpg")) }
        settle()
        open(session.me)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("profile-picture").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("profile-picture").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer-photo").fetchSemanticsNodes().isNotEmpty() }
    }
}
