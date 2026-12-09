package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.signin.ApplyThreadView
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.WayIn

/** The person asking replies in their request's thread (docs/join-requests.md §4): one client_id per reply, the same on a retry. */
class ApplyThreadTest : Shots() {

    private val thread = WayIn.ApplyThread("t", listOf(WayIn.ApplyComment("c1", "Ana Silva", "Could you fix the kiln?", 1_796_800_000, false)), listOf("👍" to 2))

    private fun field() = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("apply-reply-field")))

    @Test fun aRefusedReplyKeepsItsTextAndItsIdThenGoes() {
        val sent = ArrayList<Pair<String, String>>()
        var refuse = true
        compose.setContent { BelfryTheme { ApplyThreadView(thread) { text, id -> sent.add(text to id); if (refuse) WayIn.NOT_SENT else null } } }
        compose.onNodeWithText("1 reply").assertExists()
        compose.onNodeWithText("Ana Silva").assertExists()
        compose.onNodeWithText("👍 2", useUnmergedTree = true).assertExists()
        field().performTextInput("Gladly!")
        compose.onNodeWithTag("apply-reply-send").performClick()
        compose.waitUntil(5_000) { sent.size == 1 }
        compose.onNodeWithTag("apply-reply-error").assertExists()
        refuse = false
        compose.onNodeWithTag("apply-reply-send").performClick()
        compose.waitUntil(5_000) { sent.size == 2 }
        assertEquals("Gladly!", sent[1].first)
        assertEquals(sent[0].second, sent[1].second) // the same client_id on a retry
    }
}
