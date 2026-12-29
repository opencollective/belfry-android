package sh.belfry.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.belfry.app.ui.signin.AddText
import sh.belfry.app.ui.signin.FindStep
import sh.belfry.app.ui.signin.UserNameStep
import sh.belfry.app.ui.signin.addressIn
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.net.Community

/** A community in two steps (the web's hand-over, 29 Dec 2026): its words, and what can be typed. */
class StartWordsTest : DemoShots() {
    private val riverside = Community.defaults("riverside.example").copy(name = "Riverside Commons")
    private fun gone(text: String) = assertEquals(text, 0, compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size)

    @Test fun theFirstCommunity() {
        compose.setContent { BelfryTheme { FindStep("", {}, null, null, first = true, onContinue = {}, onFound = {}, onScan = {}) } }
        for (t in listOf(AddText.HERO, AddText.INTRO, AddText.SCAN, AddText.TRUST, AddText.LATER)) compose.onNodeWithText(t).assertExists()
        gone("browser"); gone("belfry.sh")
    }

    @Test fun oneMore() {
        compose.setContent { BelfryTheme { FindStep("", {}, null, null, first = false, onContinue = {}, onFound = {}, onScan = {}, onBack = {}) } }
        compose.onNodeWithText(AddText.WHICH).assertExists()
        gone(AddText.HERO); gone(AddText.LATER); gone("Try the demo")
    }

    @Test fun whatIsAnAddress() {
        assertEquals("riverside.example" to "", addressIn(" https://Riverside.example/ "))
        assertEquals("riverside.example" to "sam", addressIn("Sam@riverside.example"))
        assertNull(addressIn("sam"))
        assertNull(addressIn(""))
    }

    @Test fun theUsername() {
        val asked = ArrayList<String>(); var none by mutableStateOf(false)
        compose.setContent { BelfryTheme { UserNameStep(riverside, "", onBack = {}, onNone = { none = true }) { asked.add(it) } } }
        fun type(t: String) { compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("who-username"))).performTextReplacement(t); compose.onNodeWithTag("who-continue").performScrollTo().performClick(); compose.waitForIdle() }
        type("sam rivera")
        compose.onNodeWithText(AddText.bad("riverside.example")).assertExists()
        type("Sam")
        type("sam@riverside.example")
        assertEquals("the whole address there is fine too", listOf("sam", "sam"), asked)
        compose.onNodeWithTag("who-none").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(true, none)
    }
}
