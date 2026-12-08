package sh.belfry.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.Role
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

/** CH-96: the words of "Unverified senders" (Inbound e-mail canvas, email/unverified-*). */
object UnverifiedText {
    const val TITLE = "Unverified senders"
    const val CHIP = "Unverified"
    const val BOX_TITLE = "Unverified sender"
    const val DELETE = "Delete"
    const val NONE = "No unverified senders"

    /** The list's one line; "or delete it" only for those who may delete. */
    fun lead(channel: String, mayDelete: Boolean): String =
        "The sender's address couldn't be checked, so these aren't in #$channel. " + if (mayDelete) "Open one to read it or delete it." else "Open one to read it."

    fun why(address: String): String = "The address $address couldn't be checked. It may not be who it says."

    fun askTitle(): String = "Delete this e-mail?"
    fun askText(channel: String): String = "It's deleted for everyone in #$channel."
}

/** CH-96: the unverified threads still listed (newest first): not deleted here meanwhile. */
fun World.unverifiedMail(groupId: String, deleting: (String) -> Boolean): List<InboxThread> =
    mailThreads(groupId).unverified.filter { !deleting(it.id) }.asReversed()

/**
 * CH-96, email/unverified-list: a channel's e-mails from senders that couldn't be checked, pushed from its menu's
 * "Unverified senders" row. One line on why they are here, then subject and address · time; a row opens the e-mail.
 */
@Composable
fun UnverifiedScreen(groupId: String) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val g = world.group(groupId)
    val name = g?.name.orEmpty()
    val list = world.unverifiedMail(groupId) { session.deletingMail(it) }
    Column(Modifier.fillMaxSize().background(c.bg).testTag("place-unverified")) {
        TopBar(UnverifiedText.TITLE, subtitle = "#$name", navigation = { BackButton { nav.back() } })
        if (list.isEmpty()) {
            EmptyState(UnverifiedText.NONE, icon = BelfryIcons.Mail)
            return@Column
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item {
                Text(
                    UnverifiedText.lead(name, world.canAdmin(g)), fontSize = 14.sp, lineHeight = 20.sp, color = c.muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("unverified-lead"),
                )
                Hairline()
            }
            items(list, key = { it.id }) { t ->
                Column(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open the e-mail") { nav.go(Routes.thread(groupId, t.id)) }
                        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("unverified-row"),
                ) {
                    Text(t.subject.ifEmpty { "(no subject)" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${t.address} · ${ChatFormat.short(world, t.last, session.now())}", fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Hairline(Modifier.padding(start = 16.dp))
            }
        }
    }
}

/**
 * CH-96, email/unverified-thread: an unverified sender's e-mail, opened. The orange "Unverified sender" box, the e-mail
 * itself, and Delete for the channel's stewards and belfry admins (asks first, for everyone). No reply, no conversation.
 */
@Composable
fun UnverifiedMailScreen(groupId: String, t: InboxThread, onClose: (() -> Unit)? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val g = world.group(groupId)
    val mayDelete = world.canAdmin(g) && !world.amGuest
    var asking by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf<sh.belfry.core.model.MailItem?>(null) }
    val refused = session.mailDeleteRefused(t.id)
    Column(Modifier.fillMaxSize().background(c.bg).testTag("unverified-thread")) {
        TopBar(
            t.subject.ifEmpty { "(no subject)" }, subtitle = t.address,
            navigation = { BackButton { if (onClose != null) onClose() else nav.back() } },
            titleMark = { Chip(UnverifiedText.CHIP) },
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item { WhyBox(t.address) }
            items(t.mails, key = { it.m.id }) { m ->
                sh.belfry.app.ui.cards.MailCard(m, whole = true, canMail = false, onReply = {}, onFull = { full = m })
            }
            if (mayDelete) item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                    BusyButton(UnverifiedText.DELETE, onClick = { asking = true }, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("unverified-delete"))
                    // UI-77: the error line under its button, its room kept
                    Text(refused.orEmpty(), fontSize = 13.sp, lineHeight = 18.sp, color = c.danger, minLines = 1, modifier = Modifier.padding(top = 6.dp).testTag("unverified-error"))
                }
            }
        }
    }
    full?.let { m -> m.original?.let { sh.belfry.app.ui.cards.FullMailSheet(m.subject, it) { full = null } } }
    if (asking) {
        val busy = rememberBusy()
        AlertDialog(
            onDismissRequest = { if (!busy.busy) asking = false },
            title = { Text(UnverifiedText.askTitle()) },
            text = { Text(UnverifiedText.askText(g?.name.orEmpty()), fontSize = 15.sp, lineHeight = 21.sp, color = c.text) },
            confirmButton = {
                BusyButton(UnverifiedText.DELETE, onClick = {
                    session.deleteMailThread(groupId, t)
                    asking = false
                    if (onClose != null) onClose() else nav.back()
                }, busy = busy, small = true, kind = ButtonKind.Danger, modifier = Modifier.testTag("unverified-delete-go"))
            },
            dismissButton = { BusyButton("Cancel", onClick = { asking = false }, busy = busy, small = true, kind = ButtonKind.Ghost) },
            containerColor = c.bg,
        )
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
