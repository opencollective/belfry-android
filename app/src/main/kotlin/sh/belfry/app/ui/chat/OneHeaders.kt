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
import androidx.compose.runtime.mutableIntStateOf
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
import sh.belfry.core.markdown.Markdown
import sh.belfry.core.model.CardStatus
import sh.belfry.core.model.Message
import sh.belfry.core.model.World
import sh.belfry.core.model.mailShown
import sh.belfry.core.model.channelCounts
import sh.belfry.core.push.NotificationSettings
import sh.belfry.core.push.PushLevel

// The one-shape headers' rows (docs/one-shape.md 2, canvas one-shape/anatomy): each item left out
// at zero, a spoken label for each. The header itself is kit's OneHeader.

private fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** A channel's or group's row: (✉ N open · 👤 N on you on a channel that takes e-mails) · 👥 · 📌 · ✓ · 📁 · 📅. */
fun channelRowItems(world: World, groupId: String, now: Long, publicHost: String = world.ctx.domain): List<RowItem> {
    val g = world.group(groupId) ?: return emptyList()
    val n = world.channelCounts(groupId, now)
    val out = ArrayList<RowItem>()
    // CH-100 (channels/header-public): a public channel's line starts with the globe and its short public address,
    // a link to the page (the browser, not the header); members only: unchanged
    if (n.isPublic) {
        val slug = world.webPage(g)?.slug.orEmpty()
        val address = if (slug.isNotEmpty()) "$publicHost/$slug" else null
        out.add(RowItem("public", BelfryIcons.Globe, address ?: "Public", if (address != null) "Public: $address" else "Public", href = address?.let { "https://$it" }))
    }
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
    if (n.pins > 0) out.add(RowItem("pinned", BelfryIcons.Pin, "${n.pins}", count(n.pins, "pinned message")))
    val open = n.todos - n.todosDone
    if (open > 0) out.add(RowItem("todos", MoreIcons.Todo, "$open", count(open, "open to-do")))
    if (n.files > 0) out.add(RowItem("files", Icons.Outlined.Folder, "${n.files}", count(n.files, "file")))
    if (n.events > 0) out.add(RowItem("events", BelfryIcons.Calendar, "${n.events}", count(n.events, "upcoming event")))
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
    val text = Markdown.text(Markdown.inline(world.activitySnippet(root))).replace(THREAD_TITLE_WS, " ").trim()
    return text.ifEmpty { if (root.media.isNotEmpty()) "A photo" else "Thread" }
}

/**
 * The bell at a channel's top right (CH-61 as changed, board channels/bell-android): it opens the "Notify me about #x"
 * sheet (the same as the pull-down's Notifications row) and never toggles by itself. It always draws the stored level
 * (Xavier, 2026-12-07; iOS SPEC 19.73): filled = Everything (`all`), struck through = Nothing (`off`), outline = the rest
 * (when it's for me). The glyph changes, not only its colour (e-ink). The level is read again when the sheet closes.
 */
@Composable
fun ChannelBell(groupId: String, channelName: String, modifier: Modifier = Modifier, initial: NotificationSettings? = null) {
    val c = Belfry.colors
    val session = LocalSession.current
    val context = LocalContext.current
    // UI-72: the settings as last read here at once; asked again behind them
    var level by remember(groupId) { mutableStateOf((initial ?: session.keptNotificationSettings())?.level(groupId)) }
    var open by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(groupId, round) {
        if (round > 0 || initial == null) try { level = session.notificationSettings().level(groupId) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }
    IconButton(
        onClick = { open = true },
        modifier = modifier.testTag("channel-bell").semantics {
            contentDescription = "Notifications for $channelName"
            stateDescription = when (level) { PushLevel.ALL -> "Everything"; PushLevel.OFF -> "Nothing"; else -> "When it's for me" }
        },
    ) {
        Icon(bellIcon(level), contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
    }
    if (open) sh.belfry.app.ui.info.NotifySheet(groupId, onDismiss = { open = false; round++ })
    LaunchedEffect(Unit) { AndroidPush.refreshState(context, session) }
}

/** The channel bell's glyph for a stored level (null = not known yet: outline). */
internal fun bellIcon(level: PushLevel?) = when (level) {
    PushLevel.ALL -> BelfryIcons.BellFilled
    PushLevel.OFF -> BelfryIcons.BellOff
    else -> BelfryIcons.Bell
}
