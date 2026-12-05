package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.enc.EncDeviceText
import sh.belfry.core.engine.MyDeviceText
import sh.belfry.core.net.SessionInfo

/*
 * Format 3, part 6 (SPEC 19.86; Encrypted canvas encrypted/devices, device, devices-agent, agent-access, agent-access-confirm,
 * agent-access-on; the web's WhoCanRead.tsx EncDevicesScreen / AgentAccess / RemoveSheet, f76fec5): Me › Devices on a format-3
 * belfry, One device, my agent's access on its profile. Everything is read from my current list (`Enc3DeviceState.devices`,
 * `readers`): never from what this device did. Names are the devices' own (`/me/sessions`) or the agent's member name, never a
 * key. E-ink: This device / New are words in a frame; the switch's state is also said in words under it.
 */

/** What a trash icon removes: another device of my list (by its own name), or my agent's access. */
internal data class Enc3Removing(val key: String, val name: String?, val agent: Boolean)

/**
 * The one confirmation of every Remove of format 3 (the card, the first screen, Who can read this, Me › Devices, One device):
 * encrypted/card-remove's words for a device; the web's for my agent's access.
 */
@Composable
internal fun Enc3RemoveSheet(r: Enc3Removing, onConfirm: suspend () -> Unit, onDismiss: () -> Unit, confirmTag: String) {
    val agentName = r.name ?: EncDeviceText.AGENT
    ConfirmSheet(
        title = if (r.agent) EncDeviceText.agentRemoveTitle(agentName) else EncDeviceText.removeTitle(r.name),
        confirmLabel = EncDeviceText.REMOVE,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        message = if (r.agent) EncDeviceText.agentRemoveText(agentName) else EncDeviceText.REMOVE_TEXT,
        cancelLabel = EncDeviceText.CANCEL,
        confirmTag = confirmTag,
    )
}

/** My sessions (names, last active), read when the screen opens and after each removal. */
@Composable
private fun rememberMySessions(round: Int): List<SessionInfo>? {
    val session = LocalSession.current
    // null until the belfry answers (UI-67: the rows show a placeholder bar, never a name guessed meanwhile)
    var rows by remember { mutableStateOf(session.enc3View?.keptSessions()) }
    LaunchedEffect(round) {
        val v = session.enc3View
        try { (if (v == null) emptyList() else v.sessions())?.let { rows = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        try { session.enc3Names() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }
    return rows
}


/**
 * Me › Devices on a format-3 belfry (encrypted/devices, devices-agent): every device on my current list (the list says
 * which exist; `/me/sessions` names them and says when each was last active), This device first and marked in words, then
 * the newest; my agent when it reads (a reader on my list). A trash icon on every other row asks first; This device has
 * none (signing out is Me's). Rows are [MyDeviceRow] (UI-67): they open nothing (Encrypted v42; One device superseded).
 */
@Composable
fun Enc3DevicesScreen() {
    val session = LocalSession.current
    val world = LocalWorld.current
    val st by rememberEnc3Device()
    var round by remember { mutableIntStateOf(0) }
    val sessions = rememberMySessions(round)
    val known = sessions != null
    val byKey = MyDeviceText.byClientKey(sessions.orEmpty())
    var removing by remember { mutableStateOf<Enc3Removing?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val now = session.now()
    val zone = world.ctx.zone
    val here = st.here
    val list = st.devices.sortedWith(compareBy<String> { if (it == here) 0 else 1 }.thenByDescending { st.added[it] ?: 0L })
    Page(EncDeviceText.DEVICES) {
        Hint(EncDeviceText.DEVICES_TEXT, Modifier.padding(bottom = 10.dp))
        ActionGroup(Modifier.testTag("enc3-devices")) {
            for (k in list) {
                val s = byKey[k]
                val isHere = k == here
                MyDeviceRow(
                    session = s, known = known, here = isHere,
                    tag = if (isHere) "enc3-device-here" else "enc3-device-row",
                    onRemove = { error = null; done = null; removing = Enc3Removing(k, MyDeviceText.name(s, known), false) },
                )
            }
            for (a in st.readers) {
                val name = world.displayName(a)
                MyAgentRow(
                    name = name, sub = EncDeviceText.agentLine(st.added[a], now, zone),
                    tag = "enc3-device-agent",
                    onRemove = { error = null; done = null; removing = Enc3Removing(a, name, true) }, removeLabel = EncDeviceText.agentRemoveTitle(name).removeSuffix("?"),
                )
            }
            if (st.devices.isEmpty()) WhoRow(title = null, sub = EncDeviceText.NOT_SET_UP, tag = "enc3-devices-not-set-up")
        }
        if (st.devices.size > 1) Hint(EncDeviceText.DEVICES_FOOT, Modifier.padding(top = 10.dp))
        if (st.readers.isNotEmpty()) Hint(EncDeviceText.AGENT_FOOT, Modifier.padding(top = 4.dp))
        done?.let {
            Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = Belfry.colors.text,
                modifier = Modifier.padding(top = 10.dp).testTag("enc3-devices-done").semantics { liveRegion = LiveRegionMode.Polite })
        }
        ErrorLine(error)
    }
    removing?.let { r ->
        Enc3RemoveSheet(r, onConfirm = {
            try {
                session.enc3RemoveListed(r.key, r.agent)
                done = if (r.agent) EncDeviceText.agentOff(r.name ?: EncDeviceText.AGENT) else EncDeviceText.removed(r.name)
                round++
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.shown(EncDeviceText.FAILED) }
            removing = null
        }, onDismiss = { removing = null }, confirmTag = "enc3-devices-remove-confirm")
    }
}

/**
 * One device (encrypted/device): its own name, Added, Last active, Earlier messages (Shared / Not shared: was its card
 * answered "shared"), then Remove this device (asks first; revoke with `by` = this device). This device: no Remove.
 */
@Composable
fun Enc3OneDeviceScreen(key: String) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    val st by rememberEnc3Device()
    val sessions = rememberMySessions(0)
    val s = sessions?.let { MyDeviceText.byClientKey(it)[key] }
    val name = MyDeviceText.name(s, sessions != null).orEmpty()
    val here = key == st.here
    val now = session.now()
    val zone = world.ctx.zone
    val h24 = rememberH24()
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Page(name) {
        ActionGroup(Modifier.testTag("enc3-one-device")) {
            ActionRow(EncDeviceText.ADDED, onClick = null, value = st.added[key]?.let { EncDeviceText.time(it, now, zone, h24) } ?: "—")
            ActionRow(EncDeviceText.LAST_ACTIVE, onClick = null, value = EncDeviceText.isoSeconds(s?.lastActivity)?.let { EncDeviceText.dayWord(it, now, zone) } ?: "—")
            if (!here) ActionRow(EncDeviceText.EARLIER, onClick = null, value = if (key in st.sharedWith) EncDeviceText.SHARED else EncDeviceText.NOT_SHARED, modifier = Modifier.testTag("enc3-one-earlier"))
        }
        Spacer(Modifier.height(18.dp))
        if (here) Hint(EncDeviceText.HERE_NOTE, Modifier.testTag("enc3-one-here"))
        else {
            ActionGroup {
                ActionRow(EncDeviceText.REMOVE_DEVICE, onClick = { error = null; removing = true }, icon = BelfryIcons.Trash, danger = true, modifier = Modifier.testTag("enc3-one-remove"))
            }
            Hint(EncDeviceText.ONE_REMOVE_TEXT, Modifier.padding(top = 8.dp))
        }
        ErrorLine(error)
    }
    if (removing) Enc3RemoveSheet(Enc3Removing(key, name.ifEmpty { null }, false), onConfirm = {
        try {
            session.enc3RemoveListed(key, false)
            removing = false
            nav.back()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.shown(EncDeviceText.FAILED); removing = false }
    }, onDismiss = { removing = false }, confirmTag = "enc3-one-remove-confirm")
}

/**
 * On my own agent's profile, format 3 only (encrypted/agent-access, -confirm, -on): "Give access to my private messages and
 * private groups", off by default. On is what my list says (a `reader` entry for this agent); after a call, "Waiting for the
 * belfry…" until the list agrees. Turning it on asks first, then `POST /agents {pubkey, reads: true}`; off asks first (the
 * agent's Remove words), then `reads: false`.
 */
@Composable
internal fun AgentAccess(agent: String) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val st by rememberEnc3Device()
    val listed = agent in st.readers
    var pending by remember(agent) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(listed, pending) { if (pending == listed) pending = null }
    var asking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val name = world.displayName(agent)
    SectionTitle(EncDeviceText.ACCESS_SECTION)
    ActionGroup {
        SwitchRow(
            EncDeviceText.ACCESS, pending ?: listed,
            { on -> error = null; if (on) asking = true else removing = true },
            sub = when { pending != null -> EncDeviceText.ACCESS_WAIT; listed -> EncDeviceText.accessOn(name); else -> EncDeviceText.ACCESS_OFF },
            enabled = pending == null, icon = BelfryIcons.Lock, modifier = Modifier.testTag("enc3-agent-access"),
        )
    }
    ErrorLine(error)
    if (asking) ConfirmSheet(
        title = EncDeviceText.giveTitle(name), confirmLabel = EncDeviceText.GIVE,
        onConfirm = {
            try { session.enc3AgentReads(agent, true); pending = true }
            catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.shown(EncDeviceText.FAILED) }
            asking = false
        },
        onDismiss = { asking = false }, message = EncDeviceText.GIVE_TEXT, danger = false, cancelLabel = EncDeviceText.CANCEL, confirmTag = "enc3-give-access",
    )
    if (removing) Enc3RemoveSheet(Enc3Removing(agent, name, true), onConfirm = {
        try { session.enc3AgentReads(agent, false); pending = false }
        catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.shown(EncDeviceText.FAILED) }
        removing = false
    }, onDismiss = { removing = false }, confirmTag = "enc3-access-off-confirm")
}
