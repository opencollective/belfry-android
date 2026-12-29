package sh.belfry.app.ui.people

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.DevMode
import sh.belfry.app.ui.kit.rememberDevMode
import sh.belfry.app.ui.kit.SwitchRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException

/** The old address until the repository moves to open-belfry/android; switched in the release after the move (the lead, 2026-11-30). */
const val SOURCE_URL = "https://github.com/opencollective/belfry-android"

/** My settings in one community. The rest is on Me ([sh.belfry.app.ui.panes.MePlace]). */
@Composable
fun MySettingsScreen() {
    val world = LocalWorld.current
    val session = LocalSession.current
    val status = LocalStatus.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val guest by session.guest.collectAsState()
    val address = world.myAddress
    var copied by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    if (copied) LaunchedEffect(Unit) { delay(1500); copied = false }
    // developer mode (web 2026-11-12): for people who administer something here
    val dev = rememberDevMode()
    val devScope = rememberCoroutineScope()

    Page("Settings") {
        if (guest?.saved == false) {
            Column(Modifier.clip(RoundedCornerShape(12.dp))) { SaveAccountCard(session) }
            Spacer(Modifier.height(12.dp))
        }
        ActionGroup {
            ActionRow("Notifications", onClick = { nav.go(Routes.NOTIFICATIONS) }, icon = BelfryIcons.Bell, sub = "On this device: messages, mentions, announcements", chevron = true, modifier = Modifier.testTag("me-notifications"))
            ActionRow("Privacy", onClick = { nav.go(Routes.PRIVACY) }, icon = BelfryIcons.Shield, sub = "What this device tells others", chevron = true, modifier = Modifier.testTag("me-privacy"))
            if (session.community.isOwnAddress(address)) {
                ActionRow("Username", onClick = { renaming = true }, icon = BelfryIcons.At, sub = "Your address here: $address", value = "Change")
            }
            // docs/imap.md: only where belfry.json has "imap", members only (board home/mail-client-account)
            if (session.mailClients.here()) {
                ActionRow("Mail client", onClick = { nav.go(Routes.MAIL_CLIENT) }, icon = BelfryIcons.Inbox, sub = "Thunderbird, Apple Mail, Outlook", chevron = true, modifier = Modifier.testTag("me-mail-client"))
            }
            if (world.isCommunityAdmin) {
                ActionRow("Branding", onClick = { nav.go(Routes.BRANDING) }, icon = BelfryIcons.Image, sub = "Logo, cover image and colours of ${session.community.name}", chevron = true, modifier = Modifier.testTag("me-branding"))
            }
        }
        SectionTitle("Connections")
        ActionGroup {
            ActionRow("Signed-in devices", onClick = { nav.go(Routes.SESSIONS) }, icon = BelfryIcons.Lock, sub = "The apps and devices signed in as you", chevron = true)
            if (sh.belfry.app.ui.shell.myLoginLink() != null) ActionRow("Link a phone or tablet", onClick = { nav.go(Routes.LINK_DEVICE) }, icon = BelfryIcons.Qr, sub = "Scan a QR code there to log in as $address", chevron = true, modifier = Modifier.testTag("account-link-device"))
            // Sign in to another app (SPEC 19.47): a guest sees it too (scanning says guests can't yet)
            ActionRow("Sign in to another app", onClick = { nav.go(Routes.REMOTE_APP_SCAN) }, icon = BelfryIcons.Qr, sub = "Scan the code an app shows to sign in with your Belfry account", chevron = true, modifier = Modifier.testTag("account-remote-sign-in"))
            val apps by session.remoteApps.apps.collectAsState()
            if (!world.amGuest) LaunchedEffect(Unit) { try { session.remoteApps.refresh() } catch (e: Exception) { } }
            val n = apps?.size ?: 0
            if (n > 0) ActionRow("Connected apps", onClick = { nav.go(Routes.REMOTE_APPS) }, icon = BelfryIcons.Globe, value = n.toString(), chevron = true, modifier = Modifier.testTag("account-remote-apps"))
            ActionRow(
                // the key itself is never shown as text (Xavier, 2026-11-18): copied for other apps
                "Your key", onClick = { copyText(context, npubOf(world.me), "Your key"); copied = true }, icon = BelfryIcons.Copy, sub = "To use this account in another Nostr app",
                value = if (copied) "Copied" else "Copy", modifier = Modifier.testTag("me-key"),
            )
            if (world.isCommunityAdmin || world.groups.any { world.me in it.admins }) SwitchRow(
                "Developer mode", dev.value, { on -> dev.value = on; devScope.launch { DevMode.write(session, on) } },
                sub = "A channel's Log links each item to its Nostr event", modifier = Modifier.testTag("me-dev"),
            )
        }
        if (status.queued > 0 || status.failed > 0) {
            SectionTitle("Not sent yet")
            ActionGroup {
                if (status.queued > 0) ActionRow("${status.queued} waiting to be sent", onClick = null, icon = BelfryIcons.Clock, sub = "Saved on this device; they go out when the connection is back.")
                if (status.failed > 0) ActionRow("${status.failed} not sent", onClick = null, icon = BelfryIcons.Retry, sub = "Open the channel to retry or discard them.")
            }
        }
        if (status.localOnly) {
            Spacer(Modifier.height(8.dp))
            Hint("Demo: a made-up community on this device. Nothing leaves it.")
        }
    }
    if (renaming) UsernameSheet(address?.substringBeforeLast('@') ?: "", session.community.shownDomain, onClose = { renaming = false })
}

/** Change your address here (`<username>@<domain>`). */
@Composable
private fun UsernameSheet(current: String, domain: String, onClose: () -> Unit) {
    val session = LocalSession.current
    var user by rememberSaveable { mutableStateOf(current) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    BelfrySheet(onDismiss = onClose, title = "Your username") {
        BelfryTextField(
            user, { v -> user = v.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }.take(30); error = null },
            label = "Your address here",
            error = error,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            trailing = { Text("@$domain", fontSize = 15.sp, color = Belfry.colors.muted, maxLines = 1) },
            autoFocus = true,
        )
        UsernameRefused()
        Spacer(Modifier.height(14.dp))
        BusyButton(
            "Save",
            onClick = {
                try {
                    if (user != current) session.claimUsername(user)
                    onClose()
                } catch (e: ActionException) {
                    error = e.shown()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = user.length >= 2,
        )
    }
}
