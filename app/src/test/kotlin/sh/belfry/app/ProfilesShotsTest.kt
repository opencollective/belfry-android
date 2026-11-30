package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.people.ProfileActivityScreen
import sh.belfry.app.ui.people.ProfileByNameScreen
import sh.belfry.app.ui.people.ProfileChannelsScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.core.engine.Demo

/**
 * Pictures of the profile (UI-68 / UI-64 / UI-65; Home canvas home/profile-android, profile-qr-android and the iPhone
 * states). Taken by hand: `gh workflow run ci.yml --ref <branch> -f shots='*ProfilesShots*'`.
 */
class ProfilesShotsTest : DemoShots() {
    @Test fun someone() = demoShot("profile2-someone") { ProfileScreen(Demo.tomas.pubkey) }

    @Test fun someoneScrolled() = demoShot("profile2-someone-active-in", act = { compose.onNodeWithTag("profile-active-in").performScrollTo() }) { ProfileScreen(Demo.maya.pubkey) }

    @Test fun mine() = demoShot("profile2-mine") { ProfileScreen(session.me) }

    @Test fun qrLink() = demoScreenShot("profile2-qr-link", act = { compose.onNodeWithTag("profile-qr").performClick() }) { ProfileScreen(Demo.tomas.pubkey) }

    @Test fun qrEmail() = demoScreenShot("profile2-qr-email", act = {
        compose.onNodeWithTag("profile-qr").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("qr-email").performClick()
    }) { ProfileScreen(Demo.tomas.pubkey) }

    @Test fun activityAll() = demoShot("profile2-activity-all") { ProfileActivityScreen(Demo.maya.pubkey) }

    @Test fun channelsAll() = demoShot("profile2-channels-all") { ProfileChannelsScreen(Demo.maya.pubkey) }

    @Test fun myAgent() {
        runBlocking { session.setMyAgent(Demo.pip.pubkey, true) }
        settle()
        demoShot("profile2-my-agent") { ProfileScreen(Demo.pip.pubkey) }
    }

    @Test fun myAgentActions() {
        runBlocking { session.setMyAgent(Demo.pip.pubkey, true) }
        settle()
        demoShot("profile2-my-agent-actions", act = { compose.onNodeWithTag("agent-actions").performScrollTo() }) { ProfileScreen(Demo.pip.pubkey) }
    }

    @Test fun rename() {
        runBlocking { session.setMyAgent(Demo.pip.pubkey, true) }
        settle()
        demoScreenShot("profile2-agent-rename", act = { compose.onNodeWithTag("agent-rename").performScrollTo().performClick() }) { ProfileScreen(Demo.pip.pubkey) }
    }

    @Test fun remove() {
        runBlocking { session.setMyAgent(Demo.pip.pubkey, true) }
        settle()
        demoScreenShot("profile2-agent-remove", act = { compose.onNodeWithTag("agent-remove").performScrollTo().performClick() }) { ProfileScreen(Demo.pip.pubkey) }
    }

    @Test fun noOne() = demoShot("profile2-no-one") { ProfileByNameScreen("nobody") }
}
