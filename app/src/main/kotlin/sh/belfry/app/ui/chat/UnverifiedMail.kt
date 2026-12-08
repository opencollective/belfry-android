@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package sh.belfry.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.animation.core.animate
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.World

/** CH-96: the words of "Unverified senders" (Inbound e-mail canvas, email/unverified-*; docs/mail.md "Unverified senders"). */
object UnverifiedText {
    const val TITLE = "Unverified senders"
    const val CHIP = "Unverified"
    const val BOX_TITLE = "Unverified sender"
    const val DELETE = "Delete"
    const val NOT_SPAM = "Not spam"
    const val NONE = "No unverified senders"
    const val NOT_HERE = "This e-mail isn't here"

    /** The list's one line. */
    fun lead(channel: String): String = "The sender's address couldn't be checked, so these aren't in #$channel. Open one to read it or delete it."

    fun why(address: String): String = "The address $address couldn't be checked. It may not be who it says."
}

/** CH-96 (Xavier 2026-12-08): only the channel's stewards and the belfry's admins see unverified senders, nobody else. */
fun World.seesUnverified(groupId: String): Boolean = !amGuest && canAdmin(group(groupId))

/** CH-96: the unverified threads still listed (newest first): not deleted here meanwhile. */
fun World.unverifiedMail(groupId: String, deleting: (String) -> Boolean): List<InboxThread> =
    mailThreads(groupId).unverified.filter { !deleting(it.id) }.asReversed()

/**
 * CH-96, email/unverified-list: a channel's e-mails from senders that couldn't be checked, pushed from its menu's
 * "Unverified senders" row (stewards and belfry admins only). One line on why they are here, then subject and
 * address · time; a row opens the e-mail, swipes toward the end for Not spam and toward the start for Delete (CH-98:
 * at once, no question), and offers both on a long press and as accessibility actions.
 */
@Composable
fun UnverifiedScreen(groupId: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val name = world.group(groupId)?.name.orEmpty()
    val list = if (world.seesUnverified(groupId)) world.unverifiedMail(groupId) { session.deletingMail(it) } else emptyList()
    Column(Modifier.fillMaxSize().background(c.bg).testTag("place-unverified")) {
        TopBar(UnverifiedText.TITLE, subtitle = "#$name", navigation = { BackButton { nav.back() } })
        if (list.isEmpty()) {
            EmptyState(UnverifiedText.NONE, icon = BelfryIcons.Mail)
            return@Column
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item {
                Text(
                    UnverifiedText.lead(name), fontSize = 14.sp, lineHeight = 20.sp, color = c.muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("unverified-lead"),
                )
                Hairline()
            }
            items(list, key = { it.id }) { t ->
                UnverifiedSwipeRow(
                    onOpen = { nav.go(Routes.thread(groupId, t.id)) },
                    onNotSpam = { session.acceptMailSender(groupId, t) },
                    onDelete = { session.deleteMailThread(groupId, t) },
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
                        // CH-99: an unverified sender gets the grey generic avatar
                        sh.belfry.app.ui.people.SenderFace(t.address, t.name, t.senderVerified, size = 40.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp, end = 16.dp).testTag("unverified-row")) {
                            Text(t.subject.ifEmpty { "(no subject)" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${t.address} · ${ChatFormat.short(world, t.last, session.now())}", fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Hairline(Modifier.padding(start = 16.dp))
            }
        }
    }
}

/**
 * CH-96, email/unverified-thread: an unverified sender's e-mail, opened (stewards and belfry admins; anyone else sees it
 * isn't here). The orange "Unverified sender" box, the e-mail itself, then Not spam and Delete, each at once from the
 * outbox. No reply, no conversation.
 */
@Composable
fun UnverifiedMailScreen(groupId: String, t: InboxThread, onClose: (() -> Unit)? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val close: () -> Unit = { if (onClose != null) onClose() else nav.back() }
    if (!world.seesUnverified(groupId)) {
        Column(Modifier.fillMaxSize().background(c.bg).testTag("unverified-not-here")) {
            TopBar("", navigation = { BackButton(close) })
            EmptyState(UnverifiedText.NOT_HERE, icon = BelfryIcons.Mail)
        }
        return
    }
    var full by remember { mutableStateOf<sh.belfry.core.model.MailItem?>(null) }
    val refused = session.mailDeleteRefused(t.id)
    val busy = rememberBusy() // the two buttons lock together
    Column(Modifier.fillMaxSize().background(c.bg).testTag("unverified-thread")) {
        TopBar(
            t.subject.ifEmpty { "(no subject)" }, subtitle = t.address,
            navigation = { BackButton(close) },
            titleMark = { Chip(UnverifiedText.CHIP) },
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item { WhyBox(t.address) }
            items(t.mails, key = { it.m.id }) { m ->
                sh.belfry.app.ui.cards.MailCard(m, whole = true, canMail = false, onReply = {}, onFull = { full = m })
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                    Row {
                        BusyButton(
                            UnverifiedText.NOT_SPAM, onClick = { session.acceptMailSender(groupId, t) }, busy = busy, kind = ButtonKind.Ghost,
                            icon = BelfryIcons.Check, modifier = Modifier.weight(1f).testTag("unverified-not-spam"),
                        )
                        Spacer(Modifier.width(12.dp))
                        BusyButton(
                            UnverifiedText.DELETE, onClick = { session.deleteMailThread(groupId, t); close() }, busy = busy, kind = ButtonKind.Danger,
                            icon = BelfryIcons.Trash, modifier = Modifier.weight(1f).testTag("unverified-delete"),
                        )
                    }
                    // UI-77: the error line under its buttons, its room kept
                    Text(refused.orEmpty(), fontSize = 13.sp, lineHeight = 18.sp, color = c.danger, minLines = 1, modifier = Modifier.padding(top = 6.dp).testTag("unverified-error"))
                }
            }
        }
    }
    full?.let { m -> m.original?.let { sh.belfry.app.ui.cards.FullMailSheet(m.subject, it) { full = null } } }
}

/** Which way a row of the list was pulled: a little toward the end = Not spam, a full swipe toward the start = Delete. */
enum class UnverifiedPull { NONE, NOT_SPAM, DELETE }

/** [spamAt]: how far toward the end gives Not spam; [deleteAt]: how far toward the start gives Delete (half the row). */
fun unverifiedPull(dx: Float, spamAt: Float, deleteAt: Float): UnverifiedPull = when {
    dx >= spamAt -> UnverifiedPull.NOT_SPAM
    dx <= -deleteAt -> UnverifiedPull.DELETE
    else -> UnverifiedPull.NONE
}

/** The canvas's green of Not spam (email/unverified-swipe-right). */
private val NOT_SPAM_GREEN = androidx.compose.ui.graphics.Color(0xFF2E9E5B)

/** A list row of "Unverified senders": the two swipes, a long-press menu and accessibility actions with the same two. */
@Composable
private fun UnverifiedSwipeRow(onOpen: () -> Unit, onNotSpam: suspend () -> Unit, onDelete: suspend () -> Unit, content: @Composable () -> Unit) {
    val c = Belfry.colors
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val busy = rememberBusy()
    val at = with(density) { 96.dp.toPx() }
    val max = with(density) { 160.dp.toPx() }
    var width by remember { mutableFloatStateOf(with(density) { 360.dp.toPx() }) }
    val deleteAt = width / 2
    var dx by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val pull = unverifiedPull(dx, at, deleteAt)
    val on = !busy.busy
    val notSpam: () -> Unit = { busy.run { onNotSpam() } }
    val delete: () -> Unit = { busy.run { onDelete() } }
    val drag = rememberDraggableState { delta ->
        val before = unverifiedPull(dx, at, deleteAt)
        dx = (dx + delta).coerceIn(-width, max)
        if (unverifiedPull(dx, at, deleteAt) != before) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    Box(
        Modifier.fillMaxWidth().onSizeChanged { if (it.width > 0) width = it.width.toFloat() }.testTag("unverified-swipe").semantics {
            if (on) customActions = listOf(
                CustomAccessibilityAction(UnverifiedText.NOT_SPAM) { notSpam(); true },
                CustomAccessibilityAction(UnverifiedText.DELETE) { delete(); true },
            )
        },
    ) {
        // behind the row: the word the pull would do, green / red once it would (words first, colour second: e-ink)
        if (dx != 0f) {
            val right = dx > 0f
            val ready = pull != UnverifiedPull.NONE
            Row(
                Modifier.matchParentSize().background(if (!ready) c.surface else if (right) NOT_SPAM_GREEN else c.danger).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (right) Arrangement.Start else Arrangement.End,
            ) {
                val ink = if (ready) androidx.compose.ui.graphics.Color.White else c.text
                Icon(if (right) BelfryIcons.Check else BelfryIcons.Trash, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (right) UnverifiedText.NOT_SPAM else UnverifiedText.DELETE, fontSize = 15.sp,
                    fontWeight = if (ready) FontWeight.SemiBold else FontWeight.Normal, color = ink,
                    modifier = Modifier.testTag("unverified-swipe-word"),
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().offset { IntOffset(dx.roundToInt(), 0) }.background(c.bg)
                .draggable(
                    drag, Orientation.Horizontal, enabled = on, reverseDirection = rtl,
                    onDragStopped = {
                        when (unverifiedPull(dx, at, deleteAt)) {
                            UnverifiedPull.NOT_SPAM -> { notSpam(); scope.launch { animate(dx, 0f) { v, _ -> dx = v } } }
                            // it goes at once (CH-98: no question) and the row slides out meanwhile
                            UnverifiedPull.DELETE -> { delete(); scope.launch { animate(dx, -width) { v, _ -> dx = v } } }
                            UnverifiedPull.NONE -> scope.launch { animate(dx, 0f) { v, _ -> dx = v } }
                        }
                    },
                )
                .combinedClickable(
                    onClickLabel = "Open the e-mail", onClick = onOpen,
                    onLongClickLabel = UnverifiedText.NOT_SPAM + ", " + UnverifiedText.DELETE, onLongClick = if (on) ({ menu = true }) else null,
                ),
        ) {
            content()
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.bg) {
                DropdownMenuItem(text = { Text(UnverifiedText.NOT_SPAM) }, onClick = { menu = false; notSpam() }, leadingIcon = { Icon(BelfryIcons.Check, null) }, modifier = Modifier.testTag("unverified-menu-not-spam"))
                DropdownMenuItem(text = { Text(UnverifiedText.DELETE) }, onClick = { menu = false; delete() }, leadingIcon = { Icon(BelfryIcons.Trash, null) }, modifier = Modifier.testTag("unverified-menu-delete"))
            }
        }
    }
}

/** The orange box: why this e-mail is here (words as well as colour: e-ink). */
@Composable
private fun WhyBox(address: String) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().clip(shape)
            .background(c.orange.copy(alpha = if (c.isDark) 0.18f else 0.12f)).border(1.dp, c.orange, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag("unverified-why"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(BelfryIcons.Mail, contentDescription = null, tint = c.orange, modifier = Modifier.size(20.dp).padding(top = 1.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(UnverifiedText.BOX_TITLE, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Spacer(Modifier.height(2.dp))
            Text(UnverifiedText.why(address), fontSize = 14.sp, lineHeight = 20.sp, color = c.text)
        }
    }
}

@Composable
private fun Chip(text: String) {
    val c = Belfry.colors
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.orange,
        modifier = Modifier.padding(start = 8.dp).border(1.dp, c.orange, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
