package sh.belfry.app.ui.chat

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import sh.belfry.app.push.AndroidPush
import sh.belfry.app.push.PushState
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.RowItem
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.people.rememberTurnOnNotifications
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.CardStatus
import sh.belfry.core.model.Message
import sh.belfry.core.model.World
import sh.belfry.core.model.mailShown
import sh.belfry.core.model.agentsIn
import sh.belfry.core.model.channelCounts
import sh.belfry.core.push.PushLevel

// The one-shape headers' rows (docs/one-shape.md 2, canvas one-shape/anatomy): each item left out
// at zero, a spoken label for each. The header itself is kit's OneHeader.

private fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** A channel's or group's second line (UI-127): a globe when it is public (MOD-7, CH-100), people, agents, open to-dos; on a channel that takes e-mails its open ones first. */
fun channelRowItems(world: World, groupId: String, now: Long): List<RowItem> {
    val g = world.group(groupId) ?: return emptyList()
    val n = world.channelCounts(groupId, now)
    val out = ArrayList<RowItem>()
    if (n.isPublic) out.add(RowItem("public", BelfryIcons.Globe, "", "Public"))
    if (world.isInbox(g)) {
        val threads = world.mailShown(groupId).filter { it.state.status == CardStatus.OPEN }
        val mine = threads.count { it.state.assignee == world.me }
        if (threads.isNotEmpty()) {
            out.add(RowItem("lead", BelfryIcons.Mail, "${threads.size} open", count(threads.size, "open e-mail"), lead = true))
            // "on you" leaves first when the row is full (the owner's place in the drop order)
            if (mine > 0) out.add(RowItem("owner", BelfryIcons.User, "$mine on you", "$mine on you", lead = true))
        }
    }
    if (n.members > 0) out.add(RowItem("people", BelfryIcons.Users, "${n.members}", count(n.members, "person", "people")))
    val agents = world.agentsIn(g)
    if (agents > 0) out.add(RowItem("agents", MoreIcons.Bot, "$agents", count(agents, "agent")))
    val open = n.todos - n.todosDone
    if (open > 0) out.add(RowItem("todos", MoreIcons.Todo, "$open", count(open, "open to-do")))
    g.expenses?.takeIf { it.on }?.let { s ->
        val money = world.expenses(groupId).count { !it.now.removed }
        if (money > 0) out.add(RowItem("expenses", MoreIcons.receipt(s.unit), "$money", count(money, "expense")))
    }
    return out
}

/** A direct conversation's row: ✓ · 📁 · 🖼, no people count (to-dos in DMs come with the next build). */
fun dmRowItems(todos: Int, files: Int, photos: Int): List<RowItem> = listOfNotNull(
    if (todos > 0) RowItem("todos", MoreIcons.Todo, "$todos", count(todos, "open to-do")) else null,
    if (files > 0) RowItem("files", Icons.Outlined.Folder, "$files", count(files, "file")) else null,
    if (photos > 0) RowItem("photos", BelfryIcons.Image, "$photos", count(photos, "photo")) else null,
)

/** A message thread's row: 👥 who took part · 💬 replies. */
fun threadRowItems(people: Int, replies: Int): List<RowItem> = listOfNotNull(
    if (people > 0) RowItem("people", BelfryIcons.Users, "$people", count(people, "person", "people")) else null,
    if (replies > 0) RowItem("comments", BelfryIcons.Thread, "$replies", count(replies, "reply", "replies")) else null,
)

private val THREAD_TITLE_WS = Regex("\\s+")

/** A thread's title: the beginning of its first message, on one line (thread names: not in this version). */
fun threadTitle(world: World, root: Message?): String {
    root ?: return "Thread"
    val text = world.activitySnippet(root).replace(THREAD_TITLE_WS, " ").trim()
    return text.ifEmpty { if (root.media.isNotEmpty()) "A photo" else "Thread" }
}

/** The Notifications row's glyph for a stored level (Xavier, 2026-12-07): filled = Everything, struck through = Nothing, outline = the rest or not known yet. */
internal fun bellIcon(level: PushLevel?) = when (level) {
    PushLevel.ALL -> BelfryIcons.BellFilled
    PushLevel.OFF -> BelfryIcons.BellOff
    else -> BelfryIcons.Bell
}
