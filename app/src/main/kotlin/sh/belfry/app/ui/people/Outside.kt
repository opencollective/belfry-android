package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.SwipeAct
import sh.belfry.app.ui.kit.SwipeRow
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.DmThread
import sh.belfry.core.dm.Outside
import sh.belfry.core.net.OutsideSwitch

// Outside messages (docs/outside-messages.md; MSG-95…103; Messages canvas v75 boards messages/outside-*): someone on any
// Nostr app, carried by the belfry. Every word is core's `Outside`.

private val ACCEPT = Color(0xFF2E9E4F)
private val REMOVE = Color(0xFFE5352B)

/** The community's name, as the boards say it ("outside Riverside Commons"). */
@Composable
internal fun communityName(): String {
    val world = LocalWorld.current
    val session = LocalSession.current
    return world.ctx.communityName.ifEmpty { session.community.name }
}

/** The face of an outside person: their picture through the belfry's image proxy only, else their first letter. */
@Composable
internal fun OutsideFace(pk: String, size: Dp = 44.dp) {
    val session = LocalSession.current
    session.outside.version.collectAsState().value // a profile that arrives redraws it
    val p = session.outside.profile(pk)
    Avatar(Face(pk, p?.shown ?: Outside.SOMEONE, p?.picture), size = size)
}

/**
 * The through-the-belfry lock (MSG-98, MSG-103): only an icon next to the correspondent's name (an outside person, an
 * e-mail thread), never the end-to-end lock, no extra line, no chip. A tap explains it ([BelfryLockSheet]).
 */
@Composable
internal fun BelfryLockButton(onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = Outside.LOCK_LABEL }.testTag("belfry-lock"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(BelfryIcons.BelfryLock, contentDescription = null, tint = Belfry.colors.text, modifier = Modifier.size(16.dp))
    }
}

/**
 * "Through your belfry": the plain sheet with the approved words (the web's BelfryLockSheet). The path sketch (board
 * messages/outside-lock-sheet) is a draft for Xavier: it comes once he has picked still or animated.
 */
@Composable
internal fun BelfryLockSheet(sub: String, lines: List<String>, onClose: () -> Unit) {
    val c = Belfry.colors
    BelfrySheet(onDismiss = onClose) {
        Column(Modifier.fillMaxWidth().testTag("belfry-lock-sheet"), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(BelfryIcons.BelfryLock, contentDescription = null, tint = c.text, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(10.dp))
            Text(Outside.LOCK_TITLE, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(sub, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            for (l in lines) Text(l, fontSize = 15.sp, lineHeight = 21.sp, color = c.text, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
            Spacer(Modifier.height(6.dp))
            BusyButton("OK", onClick = { onClose() }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The lock of an outside conversation with NAME. */
@Composable
internal fun OutsideLockSheet(name: String, onClose: () -> Unit) = BelfryLockSheet(Outside.lockNostrSub(name), Outside.LOCK_NOSTR, onClose)

/** The lock of an e-mail thread with NAME at ADDRESS; TEAM: a channel's shared inbox (its comments stay inside). */
@Composable
internal fun MailLockSheet(name: String, address: String?, team: Boolean = false, onClose: () -> Unit) =
    BelfryLockSheet(Outside.lockMailSub(name, address), Outside.LOCK_MAIL + (if (team) listOf(Outside.LOCK_MAIL_TEAM) else emptyList()), onClose)

/** messages/outside-requests-row: at the top of Messages while requests wait. */
@Composable
internal fun MessageRequestsRow(list: List<DmThread>) {
    if (list.isEmpty()) return
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val nav = LocalNav.current
    val first = dms.convName(list[0].conv, world)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.go(Routes.MESSAGE_REQUESTS) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("outside-requests-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutsideFace(Outside.key(list[0].conv))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(Outside.REQUESTS, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1)
            Text(Outside.requestsRow(first, list.size, communityName()), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        CountBadge(list.size, color = c.orange, onColor = c.bg)
    }
}

/** messages/outside-requests: swipe right Accept, left Delete or Block (a long press gives all three, and TalkBack). */
@Composable
fun MessageRequestsScreen() {
    val c = Belfry.colors
    val dms = LocalDms.current
    val nav = LocalNav.current
    val list = dms.requests
    Column(Modifier.fillMaxSize().background(c.bg).testTag("outside-requests")) {
        TopBar(Outside.REQUESTS, subtitle = Outside.requestsFrom(communityName()), navigation = { BackButton { nav.back() } })
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            if (list.isEmpty()) item(key = "<none>") { Text(Outside.NO_REQUESTS, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(16.dp).testTag("outside-requests-none")) }
            for (t in list) item(key = t.conv) { OutsideRequestRow(t) }
            if (list.isNotEmpty()) item(key = "<hint>") { Hint(Outside.REQUESTS_HINT, Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun OutsideRequestRow(t: DmThread) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val pk = Outside.key(t.conv)
    val name = dms.convName(t.conv, world)
    var blocking by remember(t.conv) { mutableStateOf(false) }
    var error by remember(t.conv) { mutableStateOf<String?>(null) }
    val leading = listOf(SwipeAct("accept", Outside.ACCEPT, BelfryIcons.Check, ACCEPT, leaves = true, label = "${Outside.ACCEPT} $name") { session.outside.decide(pk, Outside.State.ACCEPTED) })
    val trailing = listOf(
        SwipeAct("delete", Outside.DELETE, BelfryIcons.Trash, REMOVE, leaves = true, label = "${Outside.DELETE} $name") { session.outside.decide(pk, Outside.State.DELETED, t.last.at) },
        SwipeAct("block", Outside.BLOCK, BelfryIcons.Close, REMOVE, label = "${Outside.BLOCK} $name") { blocking = true },
    )
    Column(Modifier.fillMaxWidth()) {
        SwipeRow(leading, trailing, onOpen = { nav.go(Routes.conversation(t.conv)) }, openLabel = "Open", tag = "outside-request-${pk.take(8)}", onError = { error = it.message }) { _ ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("outside-request"), verticalAlignment = Alignment.CenterVertically) {
                OutsideFace(pk, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val nip05 = session.outside.profile(pk)?.nip05
                    Text((nip05 ?: Outside.ON_NOSTR) + " · " + ChatFormat.short(world, t.last.at, session.now()), fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.last.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(), fontSize = 14.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(horizontal = 16.dp)) }
        Hairline(Modifier.padding(start = 16.dp))
    }
    if (blocking) BlockOutsideSheet(pk, name) { blocking = false }
}

/** messages/outside-block-confirm: their messages are hidden on my devices; they aren't told (v1: don't promise more). */
@Composable
internal fun BlockOutsideSheet(pk: String, name: String, onDone: () -> Unit) {
    val session = LocalSession.current
    ConfirmSheet(
        Outside.blockTitle(name), Outside.BLOCK, onConfirm = { session.outside.decide(pk, Outside.State.BLOCKED); onDone() }, onDismiss = onDone,
        message = Outside.blockText(name), confirmTag = "outside-block-confirm",
    )
}

/** messages/outside-request-open: in place of the composer while nobody here answered: Accept · Delete · Block. */
@Composable
internal fun OutsideRequestBar(conv: String, newest: Long) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val dms = LocalDms.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val pk = Outside.key(conv)
    val name = dms.convName(conv, world)
    val first = name.trim().substringBefore(' ').ifEmpty { name }
    var blocking by remember(conv) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("outside-request-bar")) {
        Text(Outside.requestBar(first, communityName()), fontSize = 14.sp, lineHeight = 19.sp, color = c.muted)
        Spacer(Modifier.height(12.dp))
        Row {
            BusyButton(Outside.ACCEPT, onClick = { session.outside.decide(pk, Outside.State.ACCEPTED) }, modifier = Modifier.weight(1f).testTag("outside-accept"))
            Spacer(Modifier.width(8.dp))
            BusyButton(Outside.DELETE, onClick = { session.outside.decide(pk, Outside.State.DELETED, newest); nav.back() }, modifier = Modifier.weight(1f).testTag("outside-delete"), kind = ButtonKind.Ghost)
            Spacer(Modifier.width(8.dp))
            BusyButton(Outside.BLOCK, onClick = { blocking = true }, modifier = Modifier.weight(1f).testTag("outside-block"), kind = ButtonKind.Danger)
        }
    }
    if (blocking) BlockOutsideSheet(pk, name) { blocking = false }
}

/** messages/outside-privacy: Me › Privacy, only where the belfry has outside messages on (the switch is the belfry's). */
@Composable
internal fun OutsidePrivacy() {
    val session = LocalSession.current
    if (!session.outside.here()) return
    val community = communityName()
    val scope = rememberCoroutineScope()
    var s by remember { mutableStateOf<OutsideSwitch?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { s = session.outside.readSwitch() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = Outside.PRIVACY_CANT_READ } }
    val now = s
    if (now == null && error == null) return
    if (now != null && !now.available) return
    SectionTitle(Outside.privacyTitle(community))
    if (now != null) {
        ActionGroup {
            SwitchRow(
                Outside.privacySwitch(community), now.on,
                { v -> saving = true; error = null; scope.launch { try { s = session.outside.setSwitch(v) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Not done: try again." } finally { saving = false } } },
                busy = saving, modifier = Modifier.testTag("privacy-outside"),
            )
        }
        if (now.address.isNotEmpty()) Hint(Outside.privacyHint(now.address), Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp))
    }
    error?.let { Text(it, fontSize = 14.sp, color = Belfry.colors.danger, modifier = Modifier.padding(top = 8.dp, start = 4.dp).testTag("privacy-outside-error")) }
}
