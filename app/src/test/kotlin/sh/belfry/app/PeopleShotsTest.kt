package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.MySettingsScreen
import sh.belfry.app.ui.people.MembersScreen
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.people.NewConversationScreen
import sh.belfry.app.ui.people.NotificationsScreen
import sh.belfry.app.ui.people.PushLevelRows
import sh.belfry.app.push.PushState
import sh.belfry.core.push.NotificationSettings
import sh.belfry.core.push.PushLevel
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.people.SaveAccountLine
import sh.belfry.app.ui.people.SessionsContent
import sh.belfry.app.ui.people.SessionsScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.net.SessionInfo

/** Profiles, Me, sessions, members, messages and e-mail in demo mode. */
class PeopleShotsTest : DemoShots() {
    /** Me → Branding (admins): the form with a colour of each kind picked. */
    @Test fun branding() = demoShot("branding") {
        Column(Modifier.padding(16.dp)) {
            sh.belfry.app.ui.people.BrandingForm(
                sh.belfry.core.net.Branding("https://example.org/logo.png", "", "#2563eb", "#f59e0b"), {}, null, true,
                sh.belfry.app.ui.kit.rememberBusy(), sh.belfry.app.ui.kit.rememberBusy(), {}, {}, {},
            )
        }
    }

    @Test fun profileOther() = demoShot("profile-other") { ProfileScreen(Demo.maya.pubkey) }

    @Test fun profileMine() = demoShot("profile-me") { ProfileScreen(session.me) }

    @Test fun profileEdit() = demoShot("profile-edit") { ProfileScreen(session.me, startEditing = true) }

    /** A guest who has not saved their account: chips, and the admin switch off with the reason. */
    @Test fun profileGuest() {
        demoShot("profile-guest") { ProfileScreen(Demo.marcel.pubkey) }
        // canvas v67 / v68: "Guest in #…" then "invited by …" as its own tap target; UI-68: QR code instead of Share, and a guest without an address has neither (never a key)
        compose.onNodeWithTag("guest-line").assertExists()
        compose.onNodeWithTag("guest-invited-by").assertExists()
        compose.onNodeWithTag("profile-message").assertDoesNotExist()
        compose.onNodeWithTag("profile-email").assertDoesNotExist()
        compose.onNodeWithTag("profile-qr").assertDoesNotExist()
    }

    @Test fun profileAgent() = demoShot("profile-agent") { ProfileScreen(Demo.scout.pubkey) }

    /** Promoted to member: no longer called a guest. */
    @Test fun profilePromoted() = demoShot("profile-promoted") { ProfileScreen(Demo.nora.pubkey) }

    @Test fun me() = demoShot("my-settings") { MySettingsScreen() }

    /** Me → Notifications: permission missing (the "Turn on notifications" row), some levels set. */
    @Test fun notifications() = demoShot("notifications") {
        NotificationsScreen(
            load = { NotificationSettings(pins = false, channels = mapOf(Demo.GENERAL to PushLevel.ALL, Demo.RANDOM to PushLevel.OFF)) },
            state = PushState.NEEDS_PERMISSION,
        )
    }

    @Test fun notificationsOn() = demoShot("notifications-on") { NotificationsScreen(load = { NotificationSettings() }, state = PushState.ON) }

    /** A channel's push level, as the sheet and the bell show it. */
    @Test fun notificationsLevel() = demoShot("notifications-level") { Column(Modifier.padding(16.dp)) { PushLevelRows(PushLevel.MENTIONS, onPick = {}) } }

    @Test fun sessionsDemo() = demoShot("sessions-demo") { SessionsScreen() }

    @Test fun sessions() = demoShot("sessions") {
        val rows = listOf(
            SessionInfo("Belfry for Android", "Pixel 8", "sh.belfry.app://connect", "a".repeat(64), "2026-11-02T09:12:00Z", "2026-11-10T08:01:00Z"),
            SessionInfo("Chat", "Firefox on Linux", "https://chat.commons.example", "b".repeat(64), "2026-10-14T17:40:00Z", "2026-11-09T21:15:00Z"),
            SessionInfo("Chat", "Safari on iPhone", "https://chat.commons.example", "c".repeat(64), "2026-09-01T07:30:00Z", null),
        )
        SessionsContent(session.me, false, Demo.NAME, rows, null, isThis = { it.bunkerPubkey.startsWith("a") }, onReload = {}, onEnd = {})
    }

    @Test fun members() = demoShot("members") { MembersScreen() }

    @Test fun messages() = demoShot("messages") { MessagesScreen() }

    @Test fun newConversation() = demoShot("new-conversation") { NewConversationScreen() }

    @Test fun conversation() = demoShot("conversation") { ConversationScreen("n:" + Demo.maya.pubkey) }

    @Test fun conversationGroup() = demoShot("conversation-group") {
        ConversationScreen(MailThreads.nostrConv(Demo.tomas.pubkey, listOf(Demo.lena.pubkey, session.me), session.me))
    }

    @Test fun conversationMail() = demoShot("conversation-mail") {
        ConversationScreen(MailThreads.mailThreadOf("ana@example.org", "Visiting next week"))
    }

    /** canvas v179 messages/email-pictures: Ana's photo in the message after the text, the PDF as a row under it. */
    @Test fun conversationMailPicture() {
        demoShot("conversation-mail-picture", act = { compose.waitUntil(10_000) { compose.onAllNodesWithTag("inline-picture").fetchSemanticsNodes().isNotEmpty() }; compose.waitForIdle() }) {
            ConversationScreen(MailThreads.mailThreadOf("ana@example.org", "Visiting next week"))
        }
        compose.onNodeWithTag("inline-picture").assertExists()
        compose.onNodeWithText("How to find us.pdf").assertExists()
    }

    @Test fun conversationMailUnverified() = demoShot("conversation-mail-unverified") {
        ConversationScreen(MailThreads.mailThreadOf("permits@cityhall.example", "Street party permit"))
    }

    @Test fun conversationNewMail() = demoShot("conversation-new-mail") { ConversationScreen("m:ana@example.org") }

    /** The guest's "save your account" bar, step by step. */
    @Test fun saveAccount() = shot("save-account") {
        Column(Modifier.padding(top = 40.dp)) {
            SaveAccountLine("Save your account: add your e-mail to come back from any device.", "Save", {}, onHide = {})
            Spacer(Modifier.height(24.dp))
            SaveAccountLine("Saved. Sign in with marcel@example.org on any device.", "OK", {}, onHide = null)
        }
    }
}
