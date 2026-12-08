package sh.belfry.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import sh.belfry.app.ui.cards.MailAssignSheet
import sh.belfry.app.ui.cards.mayAssignMail
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.SwipeAct
import sh.belfry.app.ui.kit.SwipeRow
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.InboxThread
import sh.belfry.core.model.MailAssignText
import sh.belfry.core.model.MailSwipe

private val ME_BLUE = Color(0xFF2F6FDE)
private val ELSE_INDIGO = Color(0xFF5B4FC9)
private val CLOSE_ORANGE = Color(0xFFD9822B)
private val REOPEN_GREEN = Color(0xFF2E9E5B)

/**
 * An e-mail thread's row with the iPhone's swipes ([MailSwipe]; Xavier 2026-12-08): toward the end Me, further Someone
 * else… (the people list); toward the start Close / Reopen, further Delete (stewards and belfry admins, no question, the
 * row slides out and the lists leave it out while its delete waits: `World.mailDeletes`). Used by the channel feed's
 * thread rows and the E-mails list. [content] gets `busy` while an action is being recorded.
 */
@Composable
fun MailSwipeRow(
    groupId: String,
    t: InboxThread,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String = "mail-swipe",
    content: @Composable (busy: Boolean) -> Unit,
) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val c = Belfry.colors
    var picking by remember { mutableStateOf(false) }
    val mayWrite = world.mayAssignMail(groupId)
    val owner = t.state.assignee
    fun act(a: MailSwipe.Action): SwipeAct = when (a) {
        MailSwipe.Action.ME -> SwipeAct(a.id, a.word, BelfryIcons.User, ME_BLUE, label = if (owner == null) MailAssignText.ASSIGN_ME else MailAssignText.TAKE_OVER) {
            session.send(Actions.assignCard(groupId, t.id, world.me))
        }
        MailSwipe.Action.ELSE -> SwipeAct(a.id, a.word, BelfryIcons.Users, ELSE_INDIGO, label = if (owner == null) MailAssignText.ASSIGN_TO else MailAssignText.REASSIGN) {
            picking = true
        }
        MailSwipe.Action.CLOSE -> SwipeAct(a.id, a.word, BelfryIcons.Close, CLOSE_ORANGE) { session.send(Actions.setCardStatus(groupId, t.id, true)) }
        MailSwipe.Action.REOPEN -> SwipeAct(a.id, a.word, BelfryIcons.Retry, REOPEN_GREEN) { session.send(Actions.setCardStatus(groupId, t.id, false)) }
        MailSwipe.Action.DELETE -> SwipeAct(a.id, a.word, BelfryIcons.Trash, c.danger, leaves = true) { session.deleteMailThread(groupId, t) }
    }
    val leading = MailSwipe.leading(t.state.status, owner, world.me, mayWrite).map(::act)
    val trailing = MailSwipe.trailing(t.state.status, mayWrite, world.canAdmin(groupId)).map(::act)
    SwipeRow(leading, trailing, onOpen, modifier, openLabel = "Open the e-mail", tag = tag, content = content)
    if (picking) MailAssignSheet(groupId, t) { picking = false }
}
