package sh.belfry.app.ui.chat

import sh.belfry.core.model.readOnlyClosed
import sh.belfry.core.model.needsJoinBar
import sh.belfry.core.model.stewardOutside
import sh.belfry.core.model.runs
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.shownLine
import sh.belfry.app.ui.people.groupLocked
import sh.belfry.core.model.groupRequestsFor
import sh.belfry.core.model.reads
import sh.belfry.core.model.whoReadsText
import sh.belfry.core.push.PushLevel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.PodShape
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.channelCounts
import sh.belfry.core.model.mailShown
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.expensePlace

/**
 * What comes down from a channel's or group's bar (CH-133; the web's ChannelMenu.tsx, docs/panes.md): its description, where it
 * belongs, who can read it, then the rows in the web's order. Each opens its own screen; one with nothing behind it isn't there, but
 * Search, To-dos, Notifications, the people and the Activity log always are. Inviting somebody is the ＋ there (UI-129).
 */
@Composable
fun ChannelMenu(groupId: String, now: Long, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = sh.belfry.app.ui.nav.LocalSession.current
    val g = world.group(groupId) ?: return
    val n = world.channelCounts(groupId, now)
    // UI-99: a screen pushed from the menu leaves it open; back returns to the channel, same place, menu still open
    val go: (String) -> Unit = { nav.go(it) }
    val place: (String) -> Unit = { go(Routes.channelPlace(groupId, it)) }
    var sheet by remember { mutableStateOf("") }
    val outside = world.stewardOutside(g)
    val guest = world.amGuest
    val settings by session.notificationsNow.collectAsState()
    androidx.compose.runtime.LaunchedEffect(groupId) { try { session.notificationSettings() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }
    Column(modifier.fillMaxWidth().background(c.bg).verticalScroll(rememberScrollState()).testTag("pull-down")) {
        if (g.about.isNotBlank()) {
            MarkdownText(g.about.trim(), fontSize = 16.sp, maxLines = 4, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("pull-about"))
            Hairline()
        }
        val parent = if (g.isPod || g.isProposal) g.knownParent?.let { world.group(it) }?.takeIf { it.named } else null
        if (parent != null) {
            val how = if (!g.isPod) "" else if (g.isPrivate) " · private" else if (g.closed) " · by request" else " · open"
            MenuRow(null, (if (g.isProposal) "Proposal in " else "Group in ") + shownLine(parent.name) + how, tag = "pd-parent", pod = g.isPod) { nav.openChannel(parent.id) }
        }
        // who can read it: a row as the others, its lock in their icon column; never an e-mail address (it lives in Settings)
        if (!g.isEvent && !g.isProposal) {
            if (session.groupLocked(groupId)) {
                val reads = world.reads(g.members)
                MenuRow(
                    when (reads) { sh.belfry.core.model.Reads.Unknown -> BelfryIcons.Users; is sh.belfry.core.model.Reads.Belfry -> BelfryIcons.Lock; else -> BelfryIcons.DoubleLock },
                    when (reads) { sh.belfry.core.model.Reads.Unknown -> "Who can read this"; is sh.belfry.core.model.Reads.Belfry -> "Your belfry can read this"; else -> "Only the people here can read this" },
                    tag = "pd-who",
                ) { sheet = "lock" }
            } else {
                val who = world.whoReadsText(g)
                MenuRow(if (world.isPublicChannel(g)) BelfryIcons.Globe else if (g.isPrivate) BelfryIcons.Lock else BelfryIcons.Users, who.title, sub = who.address, tag = "pd-who") { sheet = "who" }
            }
        }
        // a channel that takes e-mails: its e-mails first (one-shape/inbox-open), a list like the to-dos
        if (world.isInbox(g)) {
            val open = world.mailShown(groupId).count { it.state.status == sh.belfry.core.model.CardStatus.OPEN }
            MenuRow(Icons.Outlined.MailOutline, "E-mails", if (open > 0) "$open open" else "None open", "pd-emails") { place(ChannelPlaceKey.EMAILS) }
        }
        fun count(x: Int) = if (x > 0) "$x" else null
        if (!outside) MenuRow(BelfryIcons.Search, "Search", tag = "pd-search") { go(Routes.search(groupId)) }
        if (!outside) MenuRow(MoreIcons.Todo, "To-dos", count(n.todos - n.todosDone), "pd-todos") { place(ChannelPlaceKey.TODOS) }
        if (!outside) world.expensePlace(groupId)?.takeIf { it.any }?.let { p -> MenuRow(MoreIcons.receipt(p.unit), "Expenses", count(p.counted.size), "pd-expenses") { go(Routes.expenses(groupId)) } }
        if (n.pins > 0) MenuRow(Icons.Outlined.PushPin, "Pinned", count(n.pins), "pd-pinned") { place(ChannelPlaceKey.PINNED) }
        // pictures and files are one screen (CH-127)
        // also with nothing in it, for who may write: photos are added there
        val writes = !guest && !outside && !g.archived && !world.isLocked(groupId) && !world.needsJoinBar(g) && !world.readOnlyClosed(g)
        if (n.photos + n.files > 0 || writes) MenuRow(Icons.Outlined.Folder, "Files", count(n.photos + n.files), "pd-files") { if (n.photos > 0 || n.files == 0) place(ChannelPlaceKey.PHOTOS) else go(Routes.files(groupId)) }
        if (!g.isEvent && n.events > 0) MenuRow(BelfryIcons.Calendar, "Events", count(n.events), "pd-events") { go(Routes.events(groupId)) }
        if (!g.isEvent && !g.isProposal && n.groups > 0) MenuRow(null, "Groups", count(n.groups), "pd-groups", pod = true) { place(ChannelPlaceKey.GROUPS) }
        if (!g.isEvent && !g.isProposal && n.proposals > 0) MenuRow(BelfryIcons.Proposal, "To decide", count(n.proposals), "pd-decide") { place(ChannelPlaceKey.DECIDE) }
        if (n.topics > 0) MenuRow(BelfryIcons.Hash, "Topics", count(n.topics), "pd-topics") { go(Routes.topics(groupId)) }
        // CH-96: e-mails whose sender couldn't be checked; only the channel's stewards and belfry admins, gone at zero
        if (world.seesUnverified(groupId)) {
            val unverified = world.unverifiedMail(groupId) { session.deletingMail(it) }.size
            if (unverified > 0) MenuRow(Icons.Outlined.MailOutline, UnverifiedText.TITLE, "$unverified", "pd-unverified") { place(ChannelPlaceKey.UNVERIFIED) }
        }
        AddHere.of(groupId)?.let { add -> MenuRow(BelfryIcons.Plus, "Add…", tag = "pd-add") { add() } }
        // the one row that opens a sheet (round 6): the channel stays behind it
        if (!guest && !outside && !world.isLocked(groupId)) {
            val level = settings?.level(groupId)
            MenuRow(bellIcon(level), "Notifications", when (level) { null -> null; PushLevel.ALL -> "Everything"; PushLevel.OFF -> "Nothing"; else -> "For me" }, "pd-notifications") { sheet = "notify" }
        }
        // a channel's people are its followers (SPEC 19.78); a group's its members
        val asking = if (g.isPod && world.runs(g)) world.groupRequestsFor(g).size else 0
        MenuRow(BelfryIcons.Users, sh.belfry.core.model.Followers.title(g, otherwise = "Members"), if (asking > 0) "$asking asking to join" else count(n.members), "pd-members") {
            // UI-131: everyone of the community is in its Town square
            if (groupId == "general" && !guest) go(Routes.MEMBERS) else place(ChannelPlaceKey.MEMBERS)
        }
        MenuRow(Icons.Outlined.History, "Activity log", tag = "pd-log") { place(ChannelPlaceKey.LOG) }
        // every member (Navigation v2, nav2/channel-pin): Pin for me and Notify me of everything; who runs it also the rest
        if (!outside && (world.runs(g) || !guest)) MenuRow(Icons.Outlined.Settings, "Settings", tag = "pd-settings") { place(ChannelPlaceKey.SETTINGS) }
        StewardOutsideSection(g, place)
        if (g.isPod && world.me in g.members && !g.archived && !sh.belfry.core.model.AppGroups.isAppGroup(g.id))
            MenuRow(BelfryIcons.Logout, "Leave ${shownLine(g.name)}…", tag = "pd-leave", danger = true) { sheet = "leave" }
    }
    val close = { sheet = "" }
    when (sheet) {
        "notify" -> sh.belfry.app.ui.info.NotifySheet(groupId, onDismiss = close)
        "lock" -> sh.belfry.app.ui.people.GroupLockSheet(groupId, close)
        "who" -> world.whoReadsText(g).let { w ->
            BelfrySheet(onDismiss = close, title = "Who can read this", modifier = Modifier.testTag("who-reads")) {
                Text(w.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                for (l in w.lines) Text(l, fontSize = 15.sp, lineHeight = 21.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
        "leave" -> ConfirmSheet(
            "Leave ${g.name}?", "Leave", onConfirm = { session.send(sh.belfry.core.model.Actions.leave(g.id)); sheet = "" }, onDismiss = close, cancelLabel = "Stay", confirmTag = "leave-yes",
            message = if (g.isPrivate) "To come back, somebody has to invite you again." else if (g.closed) "To come back you will have to apply again." else "You can join again whenever you like.",
        )
    }
}

@Composable
internal fun MenuRow(icon: ImageVector?, title: String, value: String? = null, tag: String, pod: Boolean = false, sub: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 12.dp, top = 13.dp, bottom = 13.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pod) PodShape(6, size = 22.dp, color = c.muted) else if (icon != null) Icon(icon, contentDescription = null, tint = if (danger) c.danger else c.muted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, color = if (danger) c.danger else c.text)
            if (sub != null) Text(sub, fontSize = 14.sp, lineHeight = 19.sp, color = c.muted)
        }
        if (value != null) Text(value, fontSize = 16.sp, color = c.muted, modifier = Modifier.padding(start = 8.dp))
        if (!danger) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.faint)
    }
    Hairline()
}
