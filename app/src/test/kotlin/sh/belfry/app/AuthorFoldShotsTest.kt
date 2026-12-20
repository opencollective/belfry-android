package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.core.engine.Demo

/** MSG-111: a message folds at its author's `---` line, short or not; Show more after the pictures opens it on a thin rule. */
class AuthorFoldShotsTest : DemoShots() {
    private val text = "Website updated\n---\nHome page: new photos\nAbout: the opening hours\nContact: the new phone number"

    // in the message (the thread's header also starts with its words, on one line)
    private fun shown(t: String) = compose.onAllNodes(hasText(t, substring = true) and hasAnyAncestor(hasTestTag("author-fold")), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun has(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun folded() {
        val m = myMessage(text, Demo.GARDEN)
        demoShot("author-fold") { sh.belfry.app.ui.chat.ThreadScreen(Demo.GARDEN, m.id) }
        assertTrue("before the line", shown("Website updated"))
        assertTrue("the rest folded", !shown("Home page: new photos"))
        // the header is named by what is before the line too (World.activitySnippet)
        assertTrue("not in the header", compose.onAllNodes(hasText("Home page", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue("no rule", !has("author-fold-rule"))
        compose.onNodeWithTag("show-more").assertExists()
    }

    @Test fun open() {
        val m = myMessage(text, Demo.GARDEN)
        demoShot("author-fold-open", act = { compose.onNodeWithTag("show-more").performClick() }) { sh.belfry.app.ui.chat.ThreadScreen(Demo.GARDEN, m.id) }
        assertTrue("the rest", shown("Home page: new photos"))
        assertTrue("the rule", has("author-fold-rule"))
        compose.onNodeWithTag("show-less").performClick()
        compose.waitForIdle()
        assertTrue("folded again", !shown("Home page: new photos"))
    }

    /** No line of its own: no fold, no button. */
    @Test fun noLineNoButton() {
        val m = myMessage("Just one line --- with dashes", Demo.GARDEN)
        demoShot("author-fold-none") { sh.belfry.app.ui.chat.ThreadScreen(Demo.GARDEN, m.id) }
        assertTrue(!has("show-more") && !has("author-fold"))
    }
}
