package sh.belfry.app

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen

/**
 * Pictures of Channels canvas v30's activity boards (CH-85 / CH-86) in the demo's #garden, by hand:
 * `gh workflow run ci.yml --ref <branch> -f shots='*ActivityRunsShots*'`.
 */
class ActivityRunsShotsTest : DemoShots() {
    private val TOMAS = "Tomás marked 4 to-dos done"
    private val MAYA = "Maya made 4 to-dos"

    /** channels/activity-folded + -react-folded: two runs folded, the second with its lines' reactions added up; a plain line with its own. */
    @Test fun folded() {
        ActivityRunsFixture.add(session)
        demoShot("activity-folded") { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    /** channels/activity-expanded: Maya's run open, each to-do under it. */
    @Test fun expanded() {
        ActivityRunsFixture.add(session)
        demoShot("activity-expanded", act = { compose.onNodeWithText(MAYA).performClick() }) { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    /** channels/activity-react-folded, opened: each line with its own chips. */
    @Test fun reactOpen() {
        ActivityRunsFixture.add(session)
        demoShot("activity-react-open", act = { compose.onNodeWithText(TOMAS).performClick() }) { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    /** channels/activity-react-hold: holding a plain line. */
    @Test fun hold() {
        ActivityRunsFixture.add(session)
        demoScreenShot("activity-react-hold", act = {
            compose.onNodeWithText("Aroha made a to-do: Sharpen the big shears").performTouchInput { longClick() }
            compose.waitForIdle()
            Thread.sleep(300)
            compose.waitForIdle()
        }) { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    /** Given to everybody (open: it waits for me) and to a person. */
    @Test fun gave() {
        ActivityRunsFixture.gave(session)
        demoShot("activity-gave") { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    @Test fun gaveFolded() {
        ActivityRunsFixture.gave(session)
        demoShot("activity-gave-folded", act = { compose.onNodeWithText("Maya gave a to-do to everybody").performClick() }) { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    /** Five joins folded, then opened. */
    @Test fun joins() {
        ActivityRunsFixture.joined(session)
        demoShot("activity-joins") { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }

    @Test fun joinsOpen() {
        ActivityRunsFixture.joined(session)
        demoShot("activity-joins-open", act = { compose.onNodeWithText("5 people joined").performClick() }) { ChannelScreen(ActivityRunsFixture.G, onMenu = {}) }
    }
}
