package sh.belfry.app.ui.panes

import androidx.compose.foundation.layout.Box
import sh.belfry.core.model.ConflictText
import sh.belfry.core.model.conflicts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.BuildConfig
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.nav.LocalAccounts
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSignOutOf
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.people.Enc3OnlyDeviceDialog
import sh.belfry.app.ui.people.OnlyDeviceDialog
import sh.belfry.app.ui.people.Page
import sh.belfry.app.ui.signin.openInBrowser
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.LeavingText
import sh.belfry.core.model.plainLine

/** The words of Me (the web's hand-over, 29 Dec 2026). */
object MeText {
    const val TITLE = "Me"
    const val LOG_OUT = "Log out"
    const val LOG_OUT_ALL = "Log out from all"
    const val APP_SETTINGS = "App settings"
    const val ADD = "Add a community"
    fun copy(community: String) = "Copy my profile from $community"
    fun default(community: String) = "Your default profile, from $community."
    fun here(community: String) = "Your profile in $community."
}

/** My home base: the community I joined first. Its profile is my default one; another's is never changed by itself (UI-125). */
@Composable
fun homeOf(all: List<OpenAccount>): OpenAccount? {
    val home = LocalAccounts.current.home
    return all.firstOrNull { it.id == home } ?: all.firstOrNull()
}

private fun OpenAccount.name(): String = world.profiles[world.me]?.name.orEmpty()

/** Whose profile can be copied to HERE: my home base's, where mine was never edited. */
@Composable
fun copyFrom(here: OpenAccount, all: List<OpenAccount>): OpenAccount? {
    val home = homeOf(all) ?: return null
    val p = here.world.profiles[here.world.me]
    return home.takeIf { it.id != here.id && !here.guest && it.name().isNotEmpty() && p?.picture.isNullOrEmpty() && here.world.aboutOf(here.world.me).isEmpty() }
}

/** Me, over all my communities, or in the one chosen under the title ([start]: opened at one). */
@Composable
fun MePlace(start: String? = null) {
    val c = Belfry.colors
    val all = rememberOpenAccounts()
    val nav = LocalNav.current
    val accounts = LocalAccounts.current
    var one by rememberSaveable { mutableStateOf(start) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val home = homeOf(all) ?: return
    val here = all.firstOrNull { it.id == one }
    val shown = here ?: home
    // ‹ from a community chosen here: back to all of them; opened at one: out
    val back = { if (here != null && one != start) one = null else nav.back() }
    BackHandler(enabled = here != null && one != start) { one = null }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        PlaceHeader(MeText.TITLE, Chosen(all, one), { one = it }, emptyMap(), alone = null, navigation = { BackButton { back() } })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(24.dp))
            InAccount(shown) {
                val w = shown.world
                Box {
                    Avatar(w.face(w.me), size = 76.dp)
                    sh.belfry.app.ui.people.ConflictMark(modifier = Modifier.align(Alignment.TopEnd))
                }
                Spacer(Modifier.height(14.dp))
                Text(shown.name().ifEmpty { "You" }, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
                val about = w.plainLine(w.aboutOf(w.me)) // (its Markdown is for the profile)
                if (about.isNotEmpty()) Text(about, fontSize = 16.sp, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(12.dp))
                BusyButton("Edit", onClick = { shown.nav.go(Routes.editProfile()) }, small = true, kind = ButtonKind.Ghost, modifier = Modifier.testTag("me-edit"))
            }
            if (all.size > 1) Text(
                if (shown.id == home.id) MeText.default(home.community) else MeText.here(shown.community),
                fontSize = 14.sp, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp),
            )
            if (here != null) copyFrom(here, all)?.let { from ->
                Text(
                    MeText.copy(from.community), fontSize = 15.sp, color = c.text, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp).clickable(role = Role.Button) { here.nav.go(Routes.editProfile(copy = true)) }.padding(8.dp).testTag("me-copy"),
                )
            }
            Spacer(Modifier.height(20.dp))
            // a change of mine that waits for my choice, and in which community (a tap: its ! on my picture there says both)
            val clashes = all.filter { it.world.conflicts().isNotEmpty() }
            if (clashes.isNotEmpty()) {
                var opened by remember { mutableStateOf<String?>(null) }
                ActionGroup {
                    for (a in clashes) ActionRow(ConflictText.ROW, onClick = { opened = a.id }, sub = ConflictText.row(a.community), leading = { CommunityMark(a, 34.dp) },
                        trailing = { sh.belfry.app.ui.chat.SendMarkGlyph(sh.belfry.core.outbox.SendMark.FAILED, c.muted, big = true) }, modifier = Modifier.testTag("me-clash-" + a.id))
                }
                clashes.firstOrNull { it.id == opened }?.let { a -> InAccount(a) { a.world.conflicts().firstOrNull()?.let { o -> sh.belfry.app.ui.people.ConflictSheet(o.localId) { opened = null } } } }
                Spacer(Modifier.height(20.dp))
            }
            if (here != null) ActionGroup {
                ActionRow("Devices", onClick = { here.nav.go(Routes.DEVICES) }, chevron = true, modifier = Modifier.testTag("me-devices"))
                ActionRow("Settings", onClick = { here.nav.go(Routes.ME) }, sub = "Notifications, privacy and more in ${here.community}", chevron = true, modifier = Modifier.testTag("me-settings"))
            } else {
                ActionGroup {
                    ActionRow("Devices", onClick = { if (all.size == 1) all[0].nav.go(Routes.DEVICES) else nav.go(Routes.ALL_DEVICES) }, chevron = true, modifier = Modifier.testTag("me-devices"))
                }
                SectionTitle("Communities")
                ActionGroup {
                    for (a in all) ActionRow(
                        a.community, onClick = { one = a.id }, chevron = true, leading = { CommunityMark(a, 34.dp) }, modifier = Modifier.testTag("me-in-" + a.id),
                        sub = a.name().ifEmpty { "You" } + if (a.id == home.id && all.size > 1) " · your default profile" else "",
                    )
                    for (a in accounts.others.filter { it.isClosed }) BusyRow(
                        a.community.ifEmpty { a.domain }, onClick = { accounts.switchTo(a.id) }, sub = "Signed out", icon = BelfryIcons.Lock, modifier = Modifier.testTag("me-closed-" + a.id),
                    )
                    accounts.pendingAt?.let { d ->
                        ActionRow(d.domain, onClick = { accounts.openPending() }, icon = BelfryIcons.Clock, sub = when (d.answer) {
                            sh.belfry.core.model.WayIn.Peek.IN -> "You're in"
                            sh.belfry.core.model.WayIn.Peek.DECLINED -> "Your request has an answer"
                            else -> "Your request is pending"
                        }, chevron = true, modifier = Modifier.testTag("account-pending"))
                    }
                    ActionRow(MeText.ADD, onClick = { accounts.add() }, icon = BelfryIcons.Plus, modifier = Modifier.testTag("me-add"))
                }
                Spacer(Modifier.height(20.dp))
                ActionGroup {
                    ActionRow(MeText.APP_SETTINGS, onClick = { nav.go(Routes.APP_SETTINGS) }, icon = BelfryIcons.Settings, chevron = true, modifier = Modifier.testTag("me-app"))
                }
            }
            Text(
                if (here != null) MeText.LOG_OUT else MeText.LOG_OUT_ALL, fontSize = 16.sp, color = c.text,
                modifier = Modifier.padding(vertical = 20.dp).clickable(role = Role.Button) { leaving = true }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("me-signout"),
            )
        }
    }
    if (leaving) {
        val only = here ?: all.singleOrNull()
        if (only != null) InAccount(only) { LogOutOfOne(only) { leaving = false } }
        else LogOutOfAll(all) { leaving = false }
    }
}

/** What leaves this device for good with A, in a sentence; null: nothing. */
@Composable
private fun lostWith(a: OpenAccount): String? {
    val context = LocalContext.current
    var recordings by remember(a.id) { mutableStateOf(0) }
    LaunchedEffect(a.id) { recordings = withContext(Dispatchers.IO) { try { sh.belfry.app.rec.Recorder.notPosted(context, a.id) } catch (e: Exception) { 0 } } }
    return LeavingText.lost(a.status.queued + a.status.failed, recordings)?.replace("Sign out anyway?", "Log out anyway?")
}

/** Out of A alone; this device alone reads its encrypted messages: that is asked first, and what isn't sent yet is still said after it. */
@Composable
private fun LogOutOfOne(a: OpenAccount, onDone: () -> Unit) {
    val session = a.session
    val signOutOf = LocalSignOutOf.current
    val guest by session.guest.collectAsState()
    val seal by session.encryption.state.collectAsState()
    val enc3 by session.enc3Device.collectAsState()
    val format3 by session.format3Here.collectAsState()
    LaunchedEffect(Unit) { if (!session.localOnly) try { session.encryption.refresh() } catch (e: Exception) { } }
    val lost = lostWith(a)
    var asked by remember { mutableStateOf(false) }
    val anyway: suspend () -> Unit = { if (lost != null) asked = true else { signOutOf(session); onDone() } }
    val link = { onDone(); a.nav.go(Routes.LINK_DEVICE) }
    if (!asked && enc3.on && enc3.onlyDevice && guest == null) Enc3OnlyDeviceDialog(onAdd = link, onAnyway = anyway, onDismiss = onDone)
    else if (!asked && !enc3.on && !format3 && seal.onlyDevice && guest == null) OnlyDeviceDialog(sh.belfry.core.model.SealedText.Leaving.SIGN_OUT, onLink = link, onAnyway = anyway, onDismiss = onDone)
    else ConfirmSheet(
        title = "Log out of ${a.community}?", confirmLabel = MeText.LOG_OUT, onConfirm = { signOutOf(session); onDone() }, onDismiss = onDone,
        message = lost ?: if (guest?.saved == false) "Your account is not saved: without an e-mail you cannot come back to it."
            else "This device forgets your messages. They stay on the belfry.",
        confirmTag = "me-out",
    )
}

/** Out of every community: one question, which says what would be lost in which. */
@Composable
private fun LogOutOfAll(all: List<OpenAccount>, onDone: () -> Unit) {
    val accounts = LocalAccounts.current
    val lines = ArrayList<String>()
    for (a in all) androidx.compose.runtime.key(a.id) {
        lostWith(a)?.let { lines.add("${a.community}: " + it.removeSuffix(" Log out anyway?")) }
        val enc3 by a.session.enc3Device.collectAsState()
        val seal by a.session.encryption.state.collectAsState()
        if (!a.guest && (if (enc3.on) enc3.onlyDevice else seal.onlyDevice)) lines.add("${a.community}: this is your only device that can read your encrypted messages.")
        val guest by a.session.guest.collectAsState()
        if (guest?.saved == false) lines.add("${a.community}: your account is not saved: without an e-mail you cannot come back to it.")
    }
    ConfirmSheet(
        title = "Log out from all communities?", confirmLabel = MeText.LOG_OUT, onConfirm = { accounts.signOutAll(); onDone() }, onDismiss = onDone,
        message = (listOf("Everything this device keeps of them goes.") + lines).joinToString("\n\n"),
        confirmTag = "me-out",
    )
}

/** Which community's devices: each has its own list. */
@Composable
fun AllDevicesScreen() = Page("Devices") {
    Text("Each community has its own list of your devices.", fontSize = 14.sp, color = Belfry.colors.muted, modifier = Modifier.padding(bottom = 12.dp))
    ActionGroup {
        for (a in rememberOpenAccounts()) ActionRow(a.community, onClick = { a.nav.go(Routes.DEVICES) }, chevron = true, leading = { CommunityMark(a, 34.dp) }, modifier = Modifier.testTag("devices-in-" + a.id))
    }
}

/** The app itself: its version, a newer one, what helps when something is wrong. */
@Composable
fun AppSettingsScreen() = Page(MeText.APP_SETTINGS) {
    val context = LocalContext.current
    ActionGroup {
        ActionRow("Version", onClick = null, icon = BelfryIcons.Settings, value = BuildConfig.VERSION_NAME, modifier = Modifier.testTag("app-version"))
        sh.belfry.app.update.UpdateRows()
        ActionRow("Appearance", onClick = null, value = "Follows the system")
        ActionRow("Source code", onClick = { openInBrowser(context, sh.belfry.app.ui.people.SOURCE_URL) }, icon = BelfryIcons.Link, chevron = true)
    }
    Spacer(Modifier.height(16.dp))
    sh.belfry.app.ui.shell.Diagnostics()
}
