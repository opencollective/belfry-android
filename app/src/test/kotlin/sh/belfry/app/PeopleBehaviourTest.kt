package sh.belfry.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.isAgent
import androidx.compose.ui.test.onAllNodesWithTag
import sh.belfry.core.push.PushOpen
import sh.belfry.core.push.PushLevel
import sh.belfry.core.push.NotificationSettings
import sh.belfry.app.ui.people.PushLevelRows
import sh.belfry.app.ui.people.NotificationsScreen
import sh.belfry.app.push.PushState
import sh.belfry.app.push.AndroidPush
import kotlinx.coroutines.CompletableDeferred
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.agentOwner

/** The owner's rules on the people screens, checked by driving them (demo mode). */
class PeopleBehaviourTest : DemoShots() {
    @Test
    fun aDirectMessageIsSentOnceOnADoubleTap() {
        started()
        val conv = "n:" + Demo.maya.pubkey
        val text = "Saturday works, I have the key."
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(conv) } } }
        compose.onNodeWithTag("composer-field").performTextInput(text)
        val send = compose.onNodeWithTag("composer-send")
        send.performClick()
        send.performClick()
        send.performClick()
        compose.waitUntil(10_000) { session.dms.value.thread(conv).any { it.text == text } }
        // Give a second send the time to show up, if there was one.
        repeat(20) {
            settle()
            Thread.sleep(25)
        }
        compose.waitForIdle()
        assertEquals("the message was sent more than once", 1, session.dms.value.thread(conv).count { it.text == text })
    }

    /** A steward makes a member a Steward from the role chip in the header (UI-68), after a confirmation (SPEC 19.31). */
    @Test
    fun aStewardChangesAMembersRoleAfterAConfirmation() {
        val maya = (world.group(Demo.GENERAL)?.members ?: emptySet()).first { it != session.me && !world.isBelfryAdmin(it) && world.realName(it).isNotEmpty() && !world.isGuest(it) && !world.isAgent(it) }
        assertFalse(world.isBelfryAdmin(maya))
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(maya) } } }
        compose.onNodeWithTag("role-row").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("role-pick-admin").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Make Steward").fetchSemanticsNodes().isNotEmpty() }
        assertFalse(world.isBelfryAdmin(maya))
        compose.onNodeWithText("Make Steward").performClick()
        compose.waitUntil(5_000) { world.isBelfryAdmin(maya) }
    }

    @Test
    fun aGuestAgentBecomesMineAndIsRemovedAfterAConfirmation() {
        val scout = Demo.scout.pubkey
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(scout) } } }
        compose.onNodeWithTag("agent-make-mine").performScrollTo().performClick()
        compose.waitUntil(5_000) { world.agentOwner(scout) == session.me }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Your agent").fetchSemanticsNodes().isNotEmpty() }
        // removing asks first, in the app (UI-65: only here, on its profile)
        compose.onNodeWithTag("agent-remove").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Remove this agent?").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(session.me, world.agentOwner(scout))
        compose.onNodeWithTag("agent-remove-confirm").performClick()
        compose.waitUntil(5_000) { world.agentOwner(scout) == null }
    }

    @Test
    fun aMembersAgentSaysWhose() {
        compose.setContent { BelfryTheme { InDemo { ProfileScreen(Demo.wren.pubkey) } } }
        compose.onNodeWithTag("agent-owner").assertIsDisplayed()
        compose.onNodeWithText("Agent of Kofi Mensah").assertIsDisplayed()
    }

    @Test
    fun aNotificationSwitchLocksAndSendsOnce() {
        val gate = CompletableDeferred<Unit>()
        val sent = ArrayList<String>()
        var now = NotificationSettings()
        compose.setContent {
            BelfryTheme {
                InDemo {
                    NotificationsScreen(
                        load = { now },
                        save = { set -> sent.add(set.toString()); gate.await(); now = now.merged(set); now },
                        state = PushState.ON,
                    )
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("push-switch-dms").fetchSemanticsNodes().isNotEmpty() }
        val dms = compose.onNodeWithTag("push-switch-dms")
        dms.performClick()
        dms.performClick()
        compose.onNodeWithTag("push-switch-mentions").performClick()
        compose.waitForIdle()
        dms.assertIsNotEnabled()
        gate.complete(Unit)
        compose.waitUntil(5_000) { !now.dms }
        compose.waitForIdle()
        // one request for the double tap on Direct messages, one for Mentions
        assertEquals(listOf("""{"dms":false}""", """{"mentions":false}"""), sent)
    }

    @Test
    fun aChannelsPushLevelIsSentOnce() {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        compose.setContent {
            BelfryTheme { InDemo { PushLevelRows(PushLevel.DEFAULT, onPick = { calls++; gate.await() }) } }
        }
        compose.onNodeWithTag("push-level-all").performClick()
        compose.onNodeWithTag("push-level-off").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("push-level-mentions").assertIsNotEnabled()
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(1, calls)
    }

    @Test
    fun aTapOnANotificationOnlyOpensWhatItNames() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        fun intent(vararg extras: Pair<String, String>) = android.content.Intent(ctx, MainActivity::class.java).apply {
            action = AndroidPush.ACTION_OPEN
            extras.forEach { (k, v) -> putExtra(k, v) }
        }
        val ev = "e".repeat(64)
        assertEquals(PushOpen.Channel("general", ev), AndroidPush.openOf(intent("kind" to "channel", "channel" to "general", "message" to ev)))
        assertEquals(PushOpen.Channel("general", null), AndroidPush.openOf(intent("kind" to "channel", "channel" to "general", "message" to "<b>x</b>")))
        assertEquals(PushOpen.Home, AndroidPush.openOf(intent("kind" to "channel", "channel" to "../../etc")))
        assertEquals(PushOpen.Dms, AndroidPush.openOf(intent("kind" to "dms")))
        assertEquals(PushOpen.Thread("general", ev), AndroidPush.openOf(intent("kind" to "thread", "channel" to "general", "message" to ev)))
        assertEquals(PushOpen.Channel("general", null), AndroidPush.openOf(intent("kind" to "thread", "channel" to "general")))
        // an invitation (cohost_invite, event_invite): the event by its link, never anything else
        assertEquals(PushOpen.Event("garden-day"), AndroidPush.openOf(intent("kind" to "event", "link" to "garden-day")))
        assertEquals(PushOpen.Event("k3x9qa"), AndroidPush.openOf(intent("kind" to "event", "link" to "k3x9qa")))
        assertEquals(PushOpen.Home, AndroidPush.openOf(intent("kind" to "event", "link" to "../c/general")))
        assertEquals(PushOpen.Home, AndroidPush.openOf(intent("kind" to "event")))
        assertEquals(null, AndroidPush.openOf(android.content.Intent(android.content.Intent.ACTION_VIEW)))
    }
}
