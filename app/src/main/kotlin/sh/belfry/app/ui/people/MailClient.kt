package sh.belfry.app.ui.people

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.shell.ago
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.World
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.MailClientText as T
import sh.belfry.core.net.MailClientsApi
import sh.belfry.core.net.MailNewPassword
import sh.belfry.core.net.MailPassword
import sh.belfry.core.net.MailServer
import sh.belfry.core.net.MailStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Me › Mail client (Home canvas boards home/mail-client-*; server docs/imap.md; the web's src/ui/MailClient.tsx). Members
 * only, where belfry.json has `imap`. A password is shown ONCE, from this screen's state: never kept on the phone (no
 * store, no outbox, no log), forgotten when its sheet closes. Copied passwords are marked sensitive for the clipboard.
 */

private fun words(e: Throwable): String = (e as? ApiException)?.message ?: MailClientsApi.OTHER

/** "Last used 5 minutes ago" / "Not used yet". */
private fun usedLine(world: World, p: MailPassword, now: Long): String = p.lastUsed?.let { "Last used " + ago(world, it, now) } ?: T.NOT_USED

private fun dayOf(at: Long): String = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()))

/** A folder's group, by its address; null when none here has it. */
private fun folderName(world: World, address: String): String? {
    val local = address.substringBefore('@')
    return world.groups.firstOrNull { world.mailLocal(it) == local }?.name
}

/** Copy; a password is marked sensitive (Android 13+ hides it from the clipboard preview). */
private fun copy(context: Context, text: String, secret: Boolean) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("Belfry", text)
    if (secret && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    cm.setPrimaryClip(clip)
}

@Composable
private fun CopyButton(text: String, what: String, tag: String, secret: Boolean = false) {
    val context = LocalContext.current
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(done) { if (done) { delay(1500); done = false } }
    TextButton(onClick = { copy(context, text, secret); done = true }, modifier = Modifier.testTag(tag).semantics { contentDescription = if (done) "Copied" else "Copy $what" }) {
        Text(if (done) "Copied" else "Copy", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Belfry.colors.accent)
    }
}

@Composable
fun MailClientScreen() {
    val session = LocalSession.current
    val st by session.mailClients.status.collectAsState()
    var err by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableStateOf(0) }
    var naming by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<MailNewPassword?>(null) } // the password, shown once: state only
    var setup by remember { mutableStateOf<String?>(null) } // "made" | "any"
    var offAsk by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<MailPassword?>(null) }
    var last by remember { mutableStateOf(false) }
    LaunchedEffect(again) { try { session.mailClients.refresh(); err = null } catch (e: Exception) { err = words(e) } }
    val forget = { made = null; setup = null }
    Page(T.TITLE) {
        val s = st
        when {
            s == null && err != null -> {
                ErrorLine(err)
                Spacer(Modifier.height(10.dp))
                BusyButton("Try again", onClick = { again++ }, kind = ButtonKind.Ghost)
            }
            s == null -> Hint("Loading…", Modifier.padding(top = 14.dp))
            !s.on -> MailOff(s) { naming = true }
            else -> MailOn(s, onOff = { offAsk = true }, onMake = { naming = true }, onRemove = { removing = it }, onSetup = { setup = "any" })
        }
        if (s != null) ErrorLine(err)
    }
    val s = st ?: return
    if (naming) NameSheet(first = !s.on, onClose = { naming = false }, onMade = { naming = false; made = it })
    made?.let { m ->
        if (setup == null) PasswordSheet(m, onSetup = { setup = "made" }, onClose = forget)
    }
    setup?.let { which -> SetupSheet(s, made?.server ?: s.server, justMade = which == "made" && made != null, title = if (which == "made" && made != null) "Set up ${made!!.name}" else T.SETUP, onClose = forget) }
    if (offAsk) ConfirmSheet(
        T.OFF_TITLE, T.OFF_CONFIRM, onConfirm = { try { session.mailClients.turnOff(); offAsk = false } catch (e: Exception) { offAsk = false; err = words(e) } },
        onDismiss = { offAsk = false }, message = T.OFF_TEXT, confirmTag = "mail-off-confirm",
    )
    removing?.let { p -> RemoveSheet(p, onDone = { removing = null }, onLast = { removing = null; last = true }, onError = { removing = null; err = it }) }
    if (last) LastSheet { last = false }
}

@Composable
private fun MailOff(s: MailStatus, onTurnOn: () -> Unit) {
    val c = Belfry.colors
    Text(T.LEAD, fontSize = 17.sp, lineHeight = 23.sp, color = c.text, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
    ActionGroup {
        ActionRow(T.ADDRESS, onClick = null, icon = BelfryIcons.At, sub = s.address)
        ActionRow(T.FOLDERS, onClick = null, icon = BelfryIcons.Inbox, sub = T.FOLDERS_SUB)
        ActionRow(T.SEND, onClick = null, icon = BelfryIcons.Send, sub = T.SEND_SUB)
        ActionRow(T.ONLY_YOU, onClick = null, icon = BelfryIcons.Lock, sub = T.ONLY_YOU_SUB)
    }
    Hint(T.EXTRA, Modifier.padding(top = 10.dp, bottom = 16.dp))
    BusyButton(T.TURN_ON, onClick = { onTurnOn() }, modifier = Modifier.fillMaxWidth().testTag("mail-turn-on"))
}

@Composable
private fun MailOn(s: MailStatus, onOff: () -> Unit, onMake: () -> Unit, onRemove: (MailPassword) -> Unit, onSetup: () -> Unit) {
    val world = LocalWorld.current
    val now = LocalSession.current.now()
    ActionGroup {
        SwitchRow(T.ACCESS, true, { on -> if (!on) onOff() }, sub = T.onSince(s.since?.let(::dayOf)), modifier = Modifier.testTag("mail-switch"))
    }
    SectionTitle(T.IN_MAILBOX)
    ActionGroup {
        ActionRow(T.INBOX, onClick = null, icon = BelfryIcons.Inbox, sub = s.address)
        for (f in s.folders) {
            val n = folderName(world, f)
            ActionRow(n ?: f, onClick = null, icon = BelfryIcons.Hash, sub = if (n != null) f else null)
        }
    }
    SectionTitle(T.PASSWORDS)
    PasswordRows(world, s.passwords, now, onRemove)
    Spacer(Modifier.height(12.dp))
    BusyButton(T.MAKE, onClick = { onMake() }, kind = ButtonKind.Ghost, modifier = Modifier.fillMaxWidth().testTag("mail-make"))
    Hint(T.MAKE_HINT, Modifier.padding(top = 8.dp, bottom = 14.dp))
    ActionGroup {
        ActionRow(T.SETUP, onClick = onSetup, icon = BelfryIcons.Settings, chevron = true, modifier = Modifier.testTag("mail-setup"))
    }
}

@Composable
private fun PasswordRows(world: World, list: List<MailPassword>, now: Long, onRemove: (MailPassword) -> Unit) {
    ActionGroup {
        for (p in list) ActionRow(
            p.name, onClick = null, icon = BelfryIcons.Key, sub = usedLine(world, p, now), modifier = Modifier.testTag("mail-pw-${p.id}"),
            trailing = {
                androidx.compose.material3.IconButton(onClick = { onRemove(p) }, modifier = Modifier.testTag("mail-pw-remove-${p.id}")) {
                    androidx.compose.material3.Icon(BelfryIcons.Trash, contentDescription = T.removeTitle(p.name).removeSuffix("?"), tint = Belfry.colors.danger)
                }
            },
        )
    }
}

@Composable
private fun RemoveSheet(p: MailPassword, onDone: () -> Unit, onLast: () -> Unit, onError: (String) -> Unit) {
    val session = LocalSession.current
    ConfirmSheet(
        T.removeTitle(p.name), T.REMOVE,
        onConfirm = {
            try { session.mailClients.delete(p.id); onDone() } catch (e: Exception) {
                if ((e as? ApiException)?.code == "last_password") onLast() else onError(words(e))
            }
        },
        onDismiss = onDone, message = T.REMOVE_TEXT, confirmTag = "mail-remove-confirm",
    )
}

@Composable
private fun LastSheet(onClose: () -> Unit) {
    BelfrySheet(onDismiss = onClose, title = T.LAST_TITLE) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(T.LAST_TEXT, fontSize = 15.sp, lineHeight = 21.sp, color = Belfry.colors.text)
            Spacer(Modifier.height(16.dp))
            BusyButton("OK", onClick = { onClose() }, modifier = Modifier.fillMaxWidth().testTag("mail-last-ok"))
        }
    }
}

/** Name the mail client (a later one also types a password already in use: it unlocks the mailbox, docs/imap.md §2). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameSheet(first: Boolean, onClose: () -> Unit, onMade: (MailNewPassword) -> Unit) {
    val session = LocalSession.current
    var name by remember { mutableStateOf("") }
    var unlock by remember { mutableStateOf("") } // state only; gone with the sheet
    var err by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    val ok = name.trim().isNotEmpty() && name.trim().length <= 60 && (first || unlock.trim().isNotEmpty())
    BelfrySheet(onDismiss = onClose, title = T.NEW) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(T.NEW_LEAD, fontSize = 15.sp, lineHeight = 21.sp, color = Belfry.colors.text)
            Spacer(Modifier.height(12.dp))
            BelfryTextField(name, { name = it.take(60) }, label = T.NAME, placeholder = T.SUGGEST[0], autoFocus = true, modifier = Modifier.testTag("mail-name"))
            FlowRow(Modifier.padding(top = 8.dp)) {
                for (sug in T.SUGGEST) FilterChip(selected = name == sug, onClick = { name = sug }, label = { Text(sug) }, modifier = Modifier.padding(end = 8.dp))
            }
            if (!first) {
                Spacer(Modifier.height(8.dp))
                BelfryTextField(
                    unlock, { unlock = it; wrong = false }, label = T.UNLOCK, modifier = Modifier.testTag("mail-unlock"),
                    error = if (wrong) err else null, hint = if (wrong) null else T.UNLOCK_HINT,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
            }
            if (!wrong) ErrorLine(err)
            Spacer(Modifier.height(16.dp))
            BusyButton(
                T.MAKE, enabled = ok, modifier = Modifier.fillMaxWidth().testTag("mail-make-button"),
                onClick = {
                    err = null; wrong = false
                    try { onMade(if (first) session.mailClients.turnOn(name) else session.mailClients.create(name, unlock)) } catch (e: Exception) {
                        err = words(e); wrong = (e as? ApiException)?.code == "wrong_unlock"
                    }
                },
            )
        }
    }
}

/** The password, shown once (board home/mail-client-password). */
@Composable
private fun PasswordSheet(m: MailNewPassword, onSetup: () -> Unit, onClose: () -> Unit) {
    val c = Belfry.colors
    BelfrySheet(onDismiss = onClose, title = m.name) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(T.SHOWN_ONCE, fontSize = 15.sp, lineHeight = 21.sp, color = c.text)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.surface).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.password, fontFamily = FontFamily.Monospace, fontSize = 17.sp, color = c.text, modifier = Modifier.weight(1f).testTag("mail-password"))
                CopyButton(m.password, "the password", "mail-password-copy", secret = true)
            }
            Hint(T.KEEP_HINT, Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(16.dp))
            BusyButton(T.SET_UP, onClick = { onSetup() }, modifier = Modifier.fillMaxWidth().testTag("mail-set-up"))
        }
    }
}

/** The setup details (board home/mail-client-setup): what to type in the mail client's manual set-up. */
@Composable
private fun SetupSheet(s: MailStatus, server: MailServer?, justMade: Boolean, title: String, onClose: () -> Unit) {
    val world = LocalWorld.current
    val host = server?.host.orEmpty()
    val user = server?.username?.ifEmpty { null } ?: s.username.ifEmpty { s.address }
    val smtp = server?.smtp.orEmpty()
    BelfrySheet(onDismiss = onClose, title = title) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(T.SETUP_LEAD, fontSize = 15.sp, lineHeight = 21.sp, color = Belfry.colors.text)
            Spacer(Modifier.height(12.dp))
            ActionGroup {
                world.realName(world.me).takeIf { it.isNotEmpty() }?.let { ActionRow(it, onClick = null, sub = "Name") }
                ActionRow(s.address, onClick = null, sub = "E-mail address", trailing = { CopyButton(s.address, "the e-mail address", "mail-copy-address") })
                ActionRow(user, onClick = null, sub = "User name", trailing = { CopyButton(user, "the user name", "mail-copy-user") })
                ActionRow(if (justMade) T.JUST_MADE else T.ANY_PASSWORD, onClick = null, sub = "Password")
                ActionRow(host, onClick = null, sub = "Getting mail (IMAP) · Port ${server?.imapPort ?: 993} · ${MailServer.security(server?.imapSecurity ?: "tls")}",
                    trailing = { CopyButton(host, "the IMAP server", "mail-copy-imap") })
                ActionRow(host, onClick = null,
                    sub = "Sending mail (SMTP) · " + if (smtp.isEmpty()) "Port 465 · SSL/TLS, or 587 · STARTTLS" else smtp.joinToString(", or ") { "Port ${it.first} · ${MailServer.security(it.second)}" },
                    trailing = { CopyButton(host, "the SMTP server", "mail-copy-smtp") })
            }
            Hint(T.FIND_REST, Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(16.dp))
            BusyButton(T.DONE, onClick = { onClose() }, modifier = Modifier.fillMaxWidth().testTag("mail-setup-done"))
        }
    }
}

/** Me › Devices: the mail-client passwords under the devices (board home/mail-client-devices). Nothing when off. */
@Composable
fun MailPasswordsSection() {
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    if (!session.mailClients.here()) return
    val st by session.mailClients.status.collectAsState()
    var removing by remember { mutableStateOf<MailPassword?>(null) }
    var last by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { try { session.mailClients.refresh() } catch (e: Exception) { } }
    val s = st
    if (s == null || !s.on || s.passwords.isEmpty()) return
    SectionTitle(T.DEVICES_TITLE)
    PasswordRows(world, s.passwords, session.now()) { removing = it }
    Hint(T.DEVICES_HINT, Modifier.padding(top = 8.dp))
    ActionGroup(Modifier.padding(top = 10.dp)) { ActionRow(T.TITLE, onClick = { nav.go(Routes.MAIL_CLIENT) }, icon = BelfryIcons.Mail, chevron = true, modifier = Modifier.testTag("mail-devices-open")) }
    ErrorLine(err)
    removing?.let { p -> RemoveSheet(p, onDone = { removing = null }, onLast = { removing = null; last = true }, onError = { removing = null; err = it }) }
    if (last) LastSheet { last = false }
}
