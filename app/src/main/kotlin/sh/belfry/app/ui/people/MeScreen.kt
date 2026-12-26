package sh.belfry.app.ui.people

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.DevMode
import sh.belfry.app.ui.kit.rememberDevMode
import sh.belfry.app.ui.kit.SwitchRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.BuildConfig
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalSignOut
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.signin.openInBrowser
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException

/** The old address until the repository moves to open-belfry/android; switched in the release after the move (the lead, 2026-11-30). */
const val SOURCE_URL = "https://github.com/opencollective/belfry-android"

/** You: your card, your address and key, the devices signed in as you, the app, sign out. */
@Composable
fun MeScreen() {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val status = LocalStatus.current
    val nav = LocalNav.current
    val signOut = LocalSignOut.current
    val context = LocalContext.current
    val me = world.me
    val p = world.profiles[me]
    val guest by session.guest.collectAsState()
    val domain = session.community.shownDomain
    val address = world.myAddress
    val own = session.community.isOwnAddress(address)
    var copied by remember { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    if (copied) LaunchedEffect(Unit) { delay(1500); copied = false }
    // developer mode (web 2026-11-12): for people who administer something here
    val dev = rememberDevMode()
    val devScope = rememberCoroutineScope()
    val adminOfSomething = world.isCommunityAdmin || world.groups.any { me in it.admins }

    Page("You") {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { nav.go(Routes.profile(me)) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(world.face(me), size = 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(p?.name?.takeIf { it.isNotEmpty() } ?: "You", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = address ?: p?.nip05 ?: if (world.amGuest) "Guest" else ""
                if (line.isNotEmpty()) Text(line, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (guest?.saved == false) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.clip(RoundedCornerShape(12.dp))) { SaveAccountCard(session) }
        }
        Spacer(Modifier.height(12.dp))
        ActionGroup {
            ActionRow("Your profile", onClick = { nav.go(Routes.profile(me)) }, icon = BelfryIcons.User, sub = "Name, picture, about, tags, where you are", chevron = true)
            if (own) {
                ActionRow("Username", onClick = { renaming = true }, icon = BelfryIcons.At, sub = "Your address here: $address", value = "Change")
            }
            ActionRow(
                // the key itself is never shown as text (Xavier, 2026-11-18): copied for other apps
                "Your key",
                onClick = { copyText(context, npubOf(me), "Your key"); copied = true },
                icon = BelfryIcons.Copy, sub = "To use this account in another Nostr app",
                value = if (copied) "Copied" else "Copy",
                modifier = Modifier.testTag("me-key"),
            )
        }
        SectionTitle("Community")
        ActionGroup {
            ActionRow("Members", onClick = { nav.go(Routes.MEMBERS) }, icon = BelfryIcons.Users, sub = "Everyone in ${session.community.name}", chevron = true)
            ActionRow("Messages", onClick = { nav.go(Routes.MESSAGES) }, icon = BelfryIcons.Mail, sub = "Direct messages and e-mail", chevron = true)
            ActionRow("Notifications", onClick = { nav.go(Routes.NOTIFICATIONS) }, icon = BelfryIcons.Bell, sub = "On this phone: messages, mentions, announcements", chevron = true, modifier = Modifier.testTag("me-notifications"))
            // canvas v88: wherever this device has sealed conversations (not a guest, a device key)
            // format 3 (SPEC 19.86): Me › Devices is the list of my devices that read my encrypted messages
            val enc3On by session.enc3Device.collectAsState()
            if (session.localOnly || session.sealed != null || enc3On.on) {
                ActionRow("Devices", onClick = { nav.go(Routes.DEVICES) }, icon = BelfryIcons.Phone, sub = "Where you're signed in", chevron = true, modifier = Modifier.testTag("me-devices"))
            }
            // docs/imap.md: only where belfry.json has "imap", members only (board home/mail-client-account)
            if (session.mailClients.here()) {
                ActionRow("Mail client", onClick = { nav.go(Routes.MAIL_CLIENT) }, icon = BelfryIcons.Inbox, sub = "Thunderbird, Apple Mail, Outlook", chevron = true, modifier = Modifier.testTag("me-mail-client"))
            }
            ActionRow("Signed-in devices", onClick = { nav.go(Routes.SESSIONS) }, icon = BelfryIcons.Lock, sub = "The apps and devices signed in as you", chevron = true)
            if (world.isCommunityAdmin) {
                ActionRow("Branding", onClick = { nav.go(Routes.BRANDING) }, icon = BelfryIcons.Image, sub = "Logo, cover image and colours of ${session.community.name}", chevron = true, modifier = Modifier.testTag("me-branding"))
            }
        }
        if (status.queued > 0 || status.failed > 0) {
            SectionTitle("Not sent yet")
            ActionGroup {
                if (status.queued > 0) ActionRow("${status.queued} waiting to be sent", onClick = null, icon = BelfryIcons.Clock, sub = "Saved on this device; they go out when the connection is back.")
                if (status.failed > 0) ActionRow("${status.failed} not sent", onClick = null, icon = BelfryIcons.Retry, sub = "Open the channel to retry or discard them.")
            }
        }
        SectionTitle("App")
        ActionGroup {
            ActionRow("Appearance", onClick = null, value = "Follows the system")
            ActionRow("Privacy", onClick = { nav.go(Routes.PRIVACY) }, icon = BelfryIcons.Shield, sub = "On this phone: whether others see you typing", chevron = true, modifier = Modifier.testTag("me-privacy"))
            ActionRow("Community", onClick = null, icon = BelfryIcons.Globe, value = domain)
            ActionRow("Version", onClick = null, value = BuildConfig.VERSION_NAME + if (status.localOnly) " · demo" else "")
            sh.belfry.app.update.UpdateRows()
            ActionRow("Source code", onClick = { openInBrowser(context, SOURCE_URL) }, icon = BelfryIcons.Link, chevron = true)
            if (adminOfSomething) {
                SwitchRow(
                    "Developer mode", dev.value,
                    { on -> dev.value = on; devScope.launch { DevMode.write(session, on) } },
                    sub = "A channel's Log links each item to its Nostr event", modifier = Modifier.testTag("me-dev"),
                )
            }
        }
        if (status.localOnly) {
            Spacer(Modifier.height(8.dp))
            Hint("Demo: a made-up community on this device. Nothing leaves it.")
        }
        Spacer(Modifier.height(18.dp))
        ActionGroup {
            ActionRow("Sign out", onClick = { leaving = true }, icon = BelfryIcons.Logout, danger = true, modifier = Modifier.testTag("me-signout"))
        }
    }
    // canvas v117: my only device for sealed conversations asks first (the state is refreshed on the way)
    val seal by session.encryption.state.collectAsState()
    LaunchedEffect(leaving) { if (leaving && !session.localOnly) try { session.encryption.refresh() } catch (e: Exception) { } }
    // format 3 (SPEC 19.85, encrypted/signout-only): this device alone on my list, holding keys
    val enc3Dev by session.enc3Device.collectAsState()
    var recordings by remember { mutableStateOf(0) }
    LaunchedEffect(leaving) { if (leaving) recordings = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { sh.belfry.app.rec.Recorder.notPosted(context, session.accountId) } catch (e: Exception) { 0 } } }
    val lost = sh.belfry.core.model.LeavingText.lost(status.queued + status.failed, recordings)
    // the only-device question first; what isn't sent yet is still said after it
    var asked by remember(leaving) { mutableStateOf(false) }
    if (leaving && !asked && enc3Dev.on && enc3Dev.onlyDevice && guest == null) {
        Enc3OnlyDeviceDialog(
            onAdd = { leaving = false; nav.go(Routes.LINK_DEVICE) },
            onAnyway = { if (lost != null) asked = true else { signOut(); leaving = false } },
            onDismiss = { leaving = false },
        )
    } else if (leaving && !asked && !enc3Dev.on && !session.format3Here.collectAsState().value && seal.onlyDevice && guest == null) {
        OnlyDeviceDialog(
            sh.belfry.core.model.SealedText.Leaving.SIGN_OUT,
            onLink = { leaving = false; nav.go(Routes.LINK_DEVICE) },
            onAnyway = { if (lost != null) asked = true else { signOut(); leaving = false } },
            onDismiss = { leaving = false },
        )
    } else if (leaving) {
        ConfirmSheet(
            title = "Sign out?",
            confirmLabel = "Sign out",
            onConfirm = {
                leaving = false
                signOut()
            },
            onDismiss = { leaving = false },
            message = if (lost != null) {
                lost
            } else if (guest?.saved == false) {
                "Your account is not saved: without an e-mail you cannot come back to it. Sign out anyway?"
            } else {
                "This device forgets your messages. They stay on the belfry."
            },
        )
    }
    if (renaming) UsernameSheet(address?.substringBeforeLast('@') ?: "", domain, onClose = { renaming = false })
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
