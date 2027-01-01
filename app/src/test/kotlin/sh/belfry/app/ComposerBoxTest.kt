package sh.belfry.app

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.NewAttachment
import sh.belfry.core.model.Actions

/** UI-100 (channels/composer-*): the tall box, everything inside; PRIV-54 (channels/public-line*): "Public on …" while writing. */
class ComposerBoxTest : DemoShots() {
    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun box(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun public() {
        runBlocking { session.send(Actions.setWebPage(Demo.HELLO, true, "hello", "public")) }
        repeat(200) { if (world.isPublicChannel(world.group(Demo.HELLO))) return; settle(); Thread.sleep(20) }
        assertTrue("public", world.isPublicChannel(world.group(Demo.HELLO)))
    }

    private fun button(label: String) = compose.onNodeWithTag("composer-send").assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasContentDescription(label)) or androidx.compose.ui.test.hasContentDescription(label)).assertIsEnabled()

    /** UI-138: one button at the right, in one place and of one size; the field keeps its width and its focus. */
    @Test fun theMicrophoneBecomesSendAndNothingMoves() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GARDEN, onBack = {}) } } }
        compose.waitForIdle()
        val idle = box("composer-box"); val at = box("composer-send"); val field = box("composer-field")
        button("Record a voice message")
        compose.onNodeWithTag("composer-field").performClick()
        compose.waitForIdle()
        assertEquals(at, box("composer-send")); assertEquals(field, box("composer-field")); assertEquals(idle, box("composer-box"))
        compose.onNodeWithTag("composer-field").performTextInput("The hose is back")
        compose.waitForIdle()
        button("Send")
        compose.onNodeWithTag("composer-field").assertIsFocused()
        assertEquals(at, box("composer-send")); assertEquals(field, box("composer-field"))
        assertEquals("members only: no line", 0, count("public-line"))
    }

    /** With something attached it is Send (replaces 29 Dec 2026's microphone beside a picture). */
    @Test fun anAttachmentMakesItSend() {
        val composer = sh.belfry.app.ui.chat.ComposerState()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GARDEN, composer = composer) } } }
        compose.runOnIdle {
            val b = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
            composer.photos.add(sh.belfry.app.ui.chat.PickedPhoto(NewAttachment("a.jpg", "image/jpeg", ByteArray(4), 4, 4), b.asImageBitmap()))
        }
        compose.waitForIdle()
        button("Send")
        compose.runOnIdle { composer.photos.clear() }
        compose.waitForIdle()
        button("Record a voice message")
        compose.onNodeWithTag("composer-send").performClick()
        compose.waitForIdle()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Audio recording")).fetchSemanticsNodes().let { assertTrue("the recorder opens", it.isNotEmpty()) }
    }

    /** Where no voice message can go it is Send alone, never off: with nothing written it puts the cursor in the field. */
    @Test fun whereNoVoiceCanGoItIsSend() {
        var sent = 0
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.chat.Composer(sh.belfry.app.ui.chat.rememberComposerState("x"), "Reply by e-mail", onSend = { _, _, _, _ -> sent++ }) } } }
        button("Send")
        compose.onNodeWithTag("composer-send").performClick()
        compose.waitForIdle()
        assertEquals(0, sent)
        compose.onNodeWithTag("composer-field").assertIsFocused()
    }

    @Test fun aPublicChannelSaysSoWhileWriting() {
        public()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.HELLO, onBack = {}) } } }
        compose.waitForIdle()
        assertEquals("not before the box is written in", 0, count("public-line"))
        compose.onNodeWithTag("composer-field").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Public on ${Demo.DOMAIN}/hello").assertExists()
        compose.onNodeWithTag("public-info").performClick()
        compose.waitUntil(5_000) { count("public-sheet") == 1 }
        compose.onNodeWithText("Anyone on the web can read what you write in", substring = true).assertExists()
        compose.onNodeWithTag("public-ok").performClick()
        compose.waitUntil(5_000) { count("public-sheet") == 0 }
    }

    @Test fun itsThreadsToo() {
        public()
        val m = myMessage("Is anyone at the front desk?", Demo.HELLO)
        compose.setContent { BelfryTheme { InDemo { ThreadScreen(Demo.HELLO, m.id) } } }
        compose.waitForIdle()
        compose.onNodeWithTag("composer-field").performClick()
        compose.waitForIdle()
        assertEquals(1, count("public-line"))
    }
}
