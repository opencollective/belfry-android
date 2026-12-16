package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.MailClientScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.net.MailClientText

/** Me › Mail client (docs/imap.md; boards home/mail-client-*), demo mode: the demo's belfry answers on the device. */
class MailClientTest : DemoShots() {
    private fun show() {
        compose.setContent { BelfryTheme { InDemo { MailClientScreen() } } }
        compose.waitForIdle()
    }

    private fun type(tag: String, text: String) = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextInput(text)

    /** Off → Turn on → name → the password shown once → setup details → Done: the password is gone from the screen. */
    @Test fun turnOnShowsThePasswordOnce() {
        show()
        compose.onNodeWithText(MailClientText.LEAD, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mail-turn-on").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("iPhone Mail", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("mail-make-button").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("mail-password").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(MailClientText.SHOWN_ONCE, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mail-set-up").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("mail-setup-done").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(MailClientText.JUST_MADE, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mail-setup-done").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("mail-setup-done").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("mail-password").assertDoesNotExist()
        assertTrue("on after the first password", session.mailClients.status.value?.on == true)
        compose.onNodeWithTag("mail-switch").assertExists()
        compose.onNodeWithText("iPhone Mail", useUnmergedTree = true).assertExists()
    }

    /** A second password needs one already in use: a wrong one turns the field red with the web's words. */
    @Test fun aWrongUnlockIsSaidUnderTheField() {
        runBlocking { session.mailClients.turnOn("Thunderbird on laptop") }
        show()
        compose.onNodeWithTag("mail-make").performClick()
        compose.waitForIdle()
        type("mail-name", "Outlook at work")
        type("mail-unlock", "not-the-password")
        compose.onNodeWithTag("mail-make-button").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("That password doesn’t open your mailbox", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, session.mailClients.status.value?.passwords?.size)
    }

    /** Removing the last password says to turn it off instead; nothing is removed. */
    @Test fun theLastPasswordStays() {
        runBlocking { session.mailClients.turnOn("iPhone Mail") }
        show()
        val id = session.mailClients.status.value!!.passwords.single().id
        compose.onNodeWithTag("mail-pw-remove-$id").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mail-remove-confirm").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("mail-last-ok").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(MailClientText.LAST_TEXT, useUnmergedTree = true).assertExists()
        assertEquals(1, session.mailClients.status.value?.passwords?.size)
    }

    /** Turn off asks first, then the mailbox is gone. */
    @Test fun turnOffAsksFirst() {
        runBlocking { session.mailClients.turnOn("iPhone Mail") }
        show()
        compose.onNodeWithTag("mail-switch").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(MailClientText.OFF_TITLE, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mail-off-confirm").performClick()
        compose.waitUntil(5_000) { session.mailClients.status.value?.on == false }
        assertFalse(session.mailClients.status.value!!.on)
    }
}
