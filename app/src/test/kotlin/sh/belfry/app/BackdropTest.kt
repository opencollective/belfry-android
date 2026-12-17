package sh.belfry.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.people.BackdropKindScreen
import sh.belfry.app.ui.people.BackdropScreen
import sh.belfry.app.ui.people.BrandingScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.BackdropDraft
import sh.belfry.core.model.BackdropKind
import sh.belfry.core.model.BackdropSlot
import sh.belfry.core.model.BackdropText

/** The backdrop (UI-87; boards branding/backdrop-phone, -row, -kind, -picture, -preview), in the demo. */
class BackdropTest : DemoShots() {
    private fun tagged(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun count(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun emptyChannel(): String {
        val id = runBlocking { session.createChannel("garden", "Seeds, rotas and the shed") }
        settle()
        return id
    }

    @Test
    fun anEmptyChannelShowsTheBackdropOnGlass() {
        BackdropFixture.picture(session)
        val id = emptyChannel()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(id, onMenu = {}) } } }
        compose.waitUntil(5_000) { tagged("backdrop-picture") }
        assertTrue("the empty words on a frosted card", tagged("backdrop-empty"))
    }

    @Test
    fun aChannelWithMessagesHasNone() {
        BackdropFixture.picture(session)
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GENERAL, onMenu = {}) } } }
        compose.waitForIdle()
        assertFalse(tagged("backdrop"))
    }

    @Test
    fun belfrysDrawingDrawsNothingOnAndroid() {
        val id = emptyChannel()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(id, onMenu = {}) } } }
        compose.waitForIdle()
        assertFalse("no backdrop set: the plain screen", tagged("backdrop"))
        assertFalse(tagged("backdrop-empty"))
    }

    @Test
    fun brandingHasTheBackdropRow() {
        BackdropFixture.picture(session)
        compose.setContent { BelfryTheme { InDemo { BrandingScreen() } } }
        compose.onNodeWithTag("brand-backdrop").performScrollTo()
        assertTrue(shows("Picture · light and dark"))
        compose.onNodeWithTag("brand-backdrop").performClick()
        assertEquals("backdrop", nav.went.last())
    }

    @Test
    fun noneIsSavedAtOnce() {
        BackdropFixture.picture(session)
        compose.setContent { BelfryTheme { InDemo { BackdropScreen() } } }
        assertTrue(shows(BackdropText.KIND_LEAD))
        for (k in BackdropKind.entries) assertTrue(k.title, shows(k.title))
        compose.onNodeWithTag("backdrop-kind-none").performClick()
        compose.waitUntil(5_000) { session.backdrop.kind == BackdropKind.NONE }
        assertEquals("by me", session.me, session.backdrop.by)
        compose.onNodeWithTag("backdrop-kind-picture").performClick()
        assertEquals("a kind with files opens its own screen", "backdrop/picture", nav.went.last())
    }

    @Test
    fun aPictureMakesTheOtherThree() {
        BackdropFixture.picture(session)
        compose.setContent { BelfryTheme { InDemo { BackdropKindScreen("picture") } } }
        assertTrue(shows(BackdropText.yours(BackdropSlot.LIGHT_WIDE)))
        assertEquals("the three made from it", 3, count(BackdropText.AUTO))
        assertEquals(3, count(BackdropText.CUSTOMIZE))
        assertTrue(shows(BackdropText.PICTURE_FOOT))
        compose.onNodeWithTag("backdrop-save").performScrollTo().assertIsEnabled()
        // Preview: phone and laptop, light and dark
        compose.onNodeWithTag("backdrop-preview").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(shows(BackdropText.PREVIEW_LEAD))
        for (s in BackdropSlot.entries) assertTrue(s.label, shows(s.label))
    }

    @Test
    fun removingThePictureLeavesNothingToSave() {
        BackdropFixture.picture(session)
        compose.setContent { BelfryTheme { InDemo { BackdropKindScreen("picture") } } }
        compose.onNodeWithTag("backdrop-remove").performClick()
        compose.waitForIdle()
        assertTrue(shows(BackdropText.ADD_PICTURE))
        compose.onNodeWithTag("backdrop-save").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun savingKeepsTheStewardsOwnDarkPicture() {
        val (wide, tall) = BackdropFixture.files(session)
        runBlocking { session.saveBackdrop(BackdropDraft(BackdropKind.PICTURE, mapOf(BackdropSlot.LIGHT_WIDE to wide, BackdropSlot.DARK_TALL to tall)), "t") }
        val b = session.backdrop
        assertFalse(b.forms.getValue(BackdropSlot.DARK_TALL).auto)
        assertTrue(b.forms.getValue(BackdropSlot.LIGHT_TALL).auto)
        compose.setContent { BelfryTheme { InDemo { BackdropKindScreen("picture") } } }
        assertTrue("its tile says Yours, with Back to auto", shows(BackdropText.BACK_TO_AUTO))
        assertEquals(2, count(BackdropText.AUTO))
    }

    @Test
    fun aLivePageAsksForItsPictureForPhones() {
        compose.setContent { BelfryTheme { InDemo { BackdropKindScreen("live") } } }
        assertTrue(shows(BackdropText.LIVE_LEAD))
        for (l in BackdropText.LIVE_GETS) assertTrue(l, shows(l))
        assertTrue(shows(BackdropText.PHONES))
        compose.onNodeWithTag("backdrop-save").performScrollTo().assertIsNotEnabled()
    }
}

/** The board's valley, wide and tall, saved as the demo's backdrop (files kept on the device, as the demo does). */
object BackdropFixture {
    private fun bytes(name: String): ByteArray = BackdropFixture::class.java.getResourceAsStream("/backdrop/$name")!!.use { it.readBytes() }

    fun files(session: sh.belfry.core.engine.Session) = runBlocking {
        session.uploadBackdropFile(bytes("valley-wide.webp"), "valley-wide.webp", 1600, 1000) to
            session.uploadBackdropFile(bytes("valley-tall.webp"), "valley-tall.webp", 800, 1400)
    }

    /** One wide picture; Belfry makes the rest. */
    fun picture(session: sh.belfry.core.engine.Session) {
        val (wide, _) = files(session)
        runBlocking { session.saveBackdrop(BackdropDraft(BackdropKind.PICTURE, mapOf(BackdropSlot.LIGHT_WIDE to wide)), "fixture") }
    }

    /** Wide for laptops, tall for phones: as the board draws it. */
    fun both(session: sh.belfry.core.engine.Session) {
        val (wide, tall) = files(session)
        runBlocking { session.saveBackdrop(BackdropDraft(BackdropKind.PICTURE, mapOf(BackdropSlot.LIGHT_WIDE to wide, BackdropSlot.LIGHT_TALL to tall)), "fixture") }
    }
}
