package sh.belfry.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Followers
import sh.belfry.core.model.Message
import sh.belfry.core.model.Special
import sh.belfry.core.model.World
import sh.belfry.core.outbox.DetailsFacts
import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.SendDetails
import sh.belfry.core.outbox.SendDetailsBuilder
import sh.belfry.core.outbox.SendDetailsText
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendMarks
import sh.belfry.core.outbox.SendPlace
import sh.belfry.core.outbox.SendWhy

/**
 * The mark of my message M in channel / group GROUP_ID (MSG-80; receipts.md §2): the clock while its outbox item
 * waits, the red ! once UI-66 says "Not sent" (refused, or past its time; never offline), else one tick (no group
 * receipts yet; a channel of more than 100 people stops there for good). Null: not mine, or a card (no mark).
 */
@Composable
internal fun rememberChannelMark(groupId: String, m: Message, pending: OutboxItem?): MarkFacts? {
    val world = LocalWorld.current
    if (m.pubkey != world.me) return null
    if (pending == null && m.special != Special.None) return null
    val line = if (pending != null && pending.status != OutboxStatus.FAILED) rememberSendLine(pending.localId, pending.tries) else null
    val session = LocalSession.current
    val book by session.receiptBook.collectAsState()
    val receiptsOn by session.readReceipts.collectAsState()
    val rootId = World.rootOf(m.ev)
    val scoped = book["g:$groupId"]
    // receipts.md §2: the members' 38576 (a private group's 8576), "up to"; a reply follows its thread's entry
    val got = remember(groupId, m.id, scoped, receiptsOn, world) {
        sh.belfry.core.receipts.ReceiptPeople.group(world, groupId, m.at, rootId, book, myOff = !receiptsOn)
    }
    return MarkFacts(
        SendPlace.CHANNEL, waiting = pending != null, failed = pending?.status == OutboxStatus.FAILED || line?.retry == true,
        people = got.people, receiptsOn = receiptsOn, large = got.large,
    )
}

/** "Message in #garden" (a channel), "Message to Ladder crew" (a group). */
internal fun channelWhat(world: World, groupId: String): String {
    val g = world.group(groupId)
    val name = g?.name?.takeIf { it.isNotEmpty() } ?: groupId
    return if (Followers.followsIt(g)) SendDetailsText.what(SendPlace.CHANNEL, name) else "Message to $name"
}

/** The details of my channel message M (LOCAL_ID: its outbox item while it has one; null once it is gone). */
internal fun channelDetails(session: Session, world: World, groupId: String, m: Message, localId: String?, facts: MarkFacts, online: Boolean, connection: String): SendDetails? {
    val item = localId?.let { id -> session.store.getOutbox(id) }
    if (localId != null && item == null) return null // out (or discarded): its row shows the new mark
    val p = localId?.let { session.sendProgress(it) }
    val mark = SendMarks.of(facts)
    val f = DetailsFacts(
        mark = facts, what = channelWhat(world, groupId), day = ChatFormat.day(world, m.at, session.now()), writtenAt = m.at,
        arrivedAt = if (item == null) m.at else null,
        error = item?.error ?: if (mark == SendMark.FAILED) p?.lastSaid else null,
        step = p?.step, tries = maxOf(p?.tries ?: 0, item?.tries ?: 0), byYou = localId?.let { session.triesByYou(it) } ?: 0,
        lastTryWall = p?.tryWall ?: 0, online = online, offlineSince = session.offlineSince, connection = connection, text = m.text,
        now = session.now(),
    )
    return SendDetailsBuilder.of(f, { ChatFormat.time(world, it) }, { SendWhy.clock(it, world.ctx.zone, seconds = true) })
}

/** The mark button after the time of my channel message, and the details it opens (Try again = the same event again). */
@Composable
internal fun ChannelSendMark(groupId: String, m: Message, pending: OutboxItem?, facts: MarkFacts, grey: Color, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val online = LocalStatus.current.online
    val connection = connectionWords()
    val now by rememberUpdatedState(facts)
    var open by remember(m.id) { mutableStateOf(false) }
    val mark = SendMarks.of(facts)
    SendMarkButton(mark, SendMarks.label(mark, facts), grey, onClick = { open = true }, modifier = modifier, tag = "send-mark-" + m.id)
    if (open) {
        val localId = pending?.localId
        val tryAgain: suspend () -> Unit = { if (localId != null) session.tryAgain(localId) }
        val discard: suspend () -> Unit = { if (localId != null) session.discard(localId) }
        SendDetailsSheet(
            make = { channelDetails(session, world, groupId, m, localId, now, online, connection) },
            onTryAgain = if (localId != null) tryAgain else null,
            onDiscard = if (localId != null) discard else null,
            details = { localId?.let { session.sendWhy(it, SEND_APP)?.details } },
            onDismiss = { open = false },
        )
    }
}

/** While on screen, the groups relay sends [groupId]'s receipts (receipts.md §2; with the channels whose recent message of mine isn't blue yet). */
@Composable
fun WatchReceipts(groupId: String) {
    val session = LocalSession.current
    androidx.compose.runtime.DisposableEffect(session, groupId) {
        val w = session.watchReceipts(groupId)
        onDispose { w.close() }
    }
}
