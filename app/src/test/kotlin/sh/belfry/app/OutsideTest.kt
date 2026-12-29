package sh.belfry.app

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.MessageRequestsScreen
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.panes.NewMessageScreen
import sh.belfry.app.ui.people.PrivacyScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.dm.Outside
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.OutsideService

/** Outside messages (docs/outside-messages.md; Messages canvas v75 messages/outside-*), demo mode. */
class OutsideTest : DemoShots() {
    private val noor = OutsideService.NOOR
    private val conv = "x:$noor"

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    /** Off (no outside block in belfry.json): their messages show nowhere, no requests row, no Privacy section. */
    @Test fun offShowsNothing() {
        session.demoOutside(noor, "Hello from outside")
        assertTrue(session.dms.value.requests.isEmpty())
        assertTrue(session.dms.value.threads.none { it.conv == conv })
        show { MessagesScreen() }
        compose.onNodeWithTag("outside-requests-row").assertDoesNotExist()
        compose.onNodeWithText("Hello from outside", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** A forged outside-from (by anyone but the belfry key) never shows, on or off. */
    @Test fun forgeryNeverShows() {
        session.demoOutsideOn()
        session.demoOutside(noor, "I am Noor, honest", by = Demo.maya.pubkey)
        assertTrue(session.dms.value.items.none { it.text == "I am Noor, honest" })
        assertTrue(session.dms.value.requests.isEmpty())
    }

    /** On: a first message waits in Message requests, under its sender's name, not among the conversations. */
    @Test fun firstMessageIsARequest() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello from the harbor")
        assertEquals(listOf(conv), session.dms.value.requests.map { it.conv })
        assertTrue(session.dms.value.threads.none { it.conv == conv })
        show { MessagesScreen() }
        compose.onNodeWithTag("outside-requests-row").assertExists()
        compose.onNodeWithText("Message requests", useUnmergedTree = true).assertExists()
        // the belfry's own name is never shown as the author
        compose.onNodeWithText("Hello from the harbor", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Accept in the open request: the bar goes, the composer comes, and it joins the conversations. */
    @Test fun acceptFromTheRequest() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello from the harbor")
        show { ConversationScreen(conv) }
        compose.onNodeWithTag("outside-request-bar").assertExists()
        compose.onNodeWithText("Hello from the harbor", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("belfry-lock").assertExists()
        compose.onNodeWithTag("outside-accept").performClick()
        compose.waitUntil(5_000) { session.dms.value.requests.isEmpty() }
        // the screen redraws from the snapshot a moment later: wait for the bar itself (a flake on run 49366105999)
        waitOrSay("the bar gone", { "requests ${session.dms.value.requests.map { it.conv }}, decided ${session.outsidePeople.value[noor]?.s}" }) {
            compose.onAllNodesWithTag("outside-request-bar").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("outside-request-bar").assertDoesNotExist()
        assertTrue(session.dms.value.threads.any { it.conv == conv })
        assertEquals(Outside.State.ACCEPTED, session.outsidePeople.value[noor]?.s)
    }

    /** Block: asked first with the board's words; then gone everywhere. */
    @Test fun blockAsksThenHides() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello from the harbor")
        show { ConversationScreen(conv) }
        compose.onNodeWithTag("outside-block").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("You won’t see messages from Noor Haddad. They aren’t told.", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("outside-block-confirm").performClick()
        compose.waitUntil(5_000) { session.outsidePeople.value[noor]?.s == Outside.State.BLOCKED }
        // the conversation list is worked out again after the setting: wait for it, not only for the setting
        compose.waitUntil(5_000) { session.dms.value.requests.isEmpty() }
        assertTrue(session.dms.value.requests.isEmpty())
        assertTrue(session.dms.value.threads.none { it.conv == conv })
    }

    /** The lock: the plain sheet with the approved words. */
    @Test fun lockSheet() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello")
        runBlockingDecide()
        show { ConversationScreen(conv) }
        compose.onNodeWithTag("belfry-lock").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("lock-sheet-outside").assertExists()
        compose.onNodeWithText("Holds your Nostr key.", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("lock-stop-hot").assertExists()
        compose.onNodeWithText(Outside.LOCK_TITLE, useUnmergedTree = true).assertExists()
    }

    /** My answer goes to the belfry key with outside-to, never their key as a p; NIP-04 only to a NIP-04 sender. */
    @Test fun answerGoesThroughTheBelfry() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello", nip04 = true, id = "f".repeat(64))
        runBlockingDecide()
        kotlinx.coroutines.runBlocking { session.sendDm(conv, "Hi Noor") }
        val mine = session.dms.value.items.first { it.mine && it.conv == conv }
        assertEquals("Hi Noor", mine.text)
        assertEquals(Outside.NIP04, mine.outside)
        assertFalse(session.dms.value.isRequest(conv))
    }

    /** A failed answer: red ! and the fixed words of its code. */
    @Test fun failedAnswerSaysWhy() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hello")
        runBlockingDecide()
        kotlinx.coroutines.runBlocking { session.sendDm(conv, "Hi Noor") }
        val mine = session.dms.value.items.first { it.mine && it.conv == conv }
        session.demoOutsideReport(mine.rid, "failed", "no_relays")
        assertEquals(sh.belfry.core.dm.Report.FAILED, session.dms.value.report(mine.rid)?.status)
        assertEquals("They have no relay to send to.", Outside.failWords("no_relays"))
        assertEquals("Not sent.", Outside.failWords("something new"))
    }

    /** New message: an address the belfry knows shows as "On Nostr" with its address. */
    @Test fun newMessageFindsOnNostr() {
        session.demoOutsideOn()
        show { NewMessageScreen() }
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("new-to"))).performTextInput("noor@harbor.example")
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("new-outside").assertExists(); true }.getOrDefault(false) }
        compose.onNodeWithText("On Nostr · noor@harbor.example", useUnmergedTree = true).assertExists()
    }

    /** Privacy: the belfry's switch, only where outside messages are on. */
    @Test fun privacySwitchOnlyWhenOn() {
        show { PrivacyScreen() }
        compose.onNodeWithTag("privacy-outside").assertDoesNotExist()
    }

    @Test fun privacySwitchWhenOn() {
        session.demoOutsideOn()
        show { PrivacyScreen() }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("privacy-outside").assertExists(); true }.getOrDefault(false) }
    }

    private fun runBlockingDecide() = kotlinx.coroutines.runBlocking { session.outside.decide(noor, Outside.State.ACCEPTED) }
}
