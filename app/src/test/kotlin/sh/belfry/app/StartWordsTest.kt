package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.signin.FindContent
import sh.belfry.app.ui.signin.SignInContent
import sh.belfry.app.ui.theme.BelfryTheme

/**
 * ONB-90 / ONB-91 (Xavier, 2026-12-14): the start screen says "Open Belfry" / "Connect with your community"; Add an
 * account has his title, text and "Scan a QR code" row; no example address names belfry.sh or any real belfry.
 */
class StartWordsTest : DemoShots() {
    @Test fun theStartScreenSaysOpenBelfry() {
        compose.setContent { BelfryTheme { SignInContent("", {}, null, false, false, {}, {}, {}, onScan = {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Open Belfry").assertExists()
        compose.onNodeWithText("Connect with your community").assertExists()
        compose.onNodeWithText("Scan a QR code").assertExists()
        compose.onNodeWithText("Scan a QR code to join a community or connect an existing account").assertExists()
        compose.onNodeWithText("username@yourcommunity.tld").assertExists()
        assertEquals("no old words", 0, compose.onAllNodesWithText("Your community's own chat").fetchSemanticsNodes().size)
        assertEquals("no old row", 0, compose.onAllNodesWithText("Scan an invitation").fetchSemanticsNodes().size)
    }

    @Test fun addAnAccountHasXaviersWords() {
        compose.setContent { BelfryTheme { SignInContent("", {}, null, false, false, {}, {}, {}, onScan = {}, onBack = {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Add an account").assertExists()
        compose.onNodeWithText(
            "Scan the QR code to add your account or enter your address in your community or invitation link. " +
                "A 6-digit code will be sent to the email associated with your account."
        ).assertExists()
        compose.onNodeWithText("Scan a QR code").assertExists()
        compose.onNodeWithText("Scan a QR code to join a community or connect an existing account").assertExists()
        // onboarding/add-account: its field and button, no logo, no demo
        compose.onNodeWithText("Address or invitation link").assertExists()
        compose.onNodeWithText("Send me a code").assertExists()
        assertEquals("no logo", 0, compose.onAllNodesWithText("Open Belfry").fetchSemanticsNodes().size)
        assertEquals("no demo", 0, compose.onAllNodesWithText("Try the demo").fetchSemanticsNodes().size)
    }

    @Test fun findingABelfryNamesNoRealOne() {
        compose.setContent { BelfryTheme { FindContent("", {}, null, {}, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("yourcommunity.tld").assertExists()
        compose.onNodeWithText("Scan a QR code").assertExists()
        assertEquals("no belfry.sh", 0, compose.onAllNodesWithText("belfry.sh", substring = true).fetchSemanticsNodes().size)
    }
}
