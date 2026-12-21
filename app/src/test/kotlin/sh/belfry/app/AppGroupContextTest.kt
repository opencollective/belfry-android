package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.AppGroup

/** EV-96: an application's group says what it is for at the top of its chat, from its record (EV-94), with View event. */
class AppGroupContextTest : DemoShots() {
    @Test fun theApplicantsGroupSaysWhatItIsFor() {
        val id = "pod-apply-abcd1234"
        session.demoAppGroups(mapOf(id to AppGroup(AppGroup.Kind.THREAD, "solstice", "solstice-dinner", "Solstice dinner", applicant = Demo.lena.pubkey, person = "Lena")))
        settle()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.ChannelBars(id) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("applied to Solstice dinner", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the applicant is named", compose.onAllNodesWithText("talk privately with the applicant", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("appgroup-event").performClick()
    }
}
