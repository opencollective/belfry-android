package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.CreateMeetingScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** EV-98: one switch, "Video call"; its link is proposed (Jitsi) in a field the person can change; only an https link is taken. */
class MeetingVideoTest : DemoShots() {
    @Test fun theLinkCanBeReplaced() {
        compose.setContent { BelfryTheme { InDemo { CreateMeetingScreen(Demo.GARDEN) } } }
        assertTrue("off: no link", compose.onAllNodesWithTag("meet-video-field").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("meet-video").performScrollTo().performClick()
        compose.waitForIdle()
        val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("meet-video-field")))
        field.performTextReplacement("zoom.us/j/123")
        compose.waitForIdle()
        assertTrue("the hint", compose.onAllNodesWithText("A video link starts with https://").fetchSemanticsNodes().isNotEmpty())
        field.performTextReplacement("https://zoom.us/j/123")
        compose.waitForIdle()
        assertTrue("taken", compose.onAllNodesWithText("A video link starts with https://").fetchSemanticsNodes().isEmpty())
        // off and on again: the link typed is still there
        compose.onNodeWithTag("meet-video").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag("meet-video-field").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("meet-video").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue("kept", compose.onAllNodesWithText("https://zoom.us/j/123").fetchSemanticsNodes().isNotEmpty())
    }
}
