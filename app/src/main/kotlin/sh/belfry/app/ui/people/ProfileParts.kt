package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.CopyIconButton
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.QrCode
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.WorkRing
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Nav
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.crypto.Hex
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.Session
import sh.belfry.core.model.ActiveIn
import sh.belfry.core.model.PersonActivity
import sh.belfry.core.model.PersonTodo
import sh.belfry.core.model.PersonTodos
import sh.belfry.core.model.Profiles
import sh.belfry.core.model.World
import sh.belfry.core.model.activeIn
import sh.belfry.core.model.personActivity

// UI-68 / UI-64 / UI-65: the parts of a profile (Home canvas home/profile-android, profile-qr-android; the iPhone's
// profile-activity-ios, -empty, -own, -qr, -qr-email, -activity-all, -channels-all, agent-profile-ios, -rename, -remove).

/** A header chip: outlined (place, tags), or filled (the role) so it reads apart without colour (e-ink). */
@Composable
internal fun HeaderChip(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, filled: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(8.dp)
    val click = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        modifier.heightIn(min = 32.dp).clip(shape)
            .then(if (filled) Modifier.background(c.surface2) else Modifier.border(1.dp, c.line, shape))
            .then(click).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One of the header's buttons (Message · E-mail · QR code): a tonal pill with its icon and word. */
@Composable
internal fun HeaderButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.heightIn(min = 40.dp).clip(CircleShape).background(c.surface).border(1.dp, c.line, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text)
    }
}

/**
 * UI-64: Working on now, On it, Done lately; absent when there are none. A row opens its to-do. CH-105 (todo-column/phone-profile,
 * the canvas's answer (a) 2026-12-16): at most 3 rows, then "All to-dos · 1 of 3 done today ›" = their whole column
 * ([PersonTodosScreen]).
 */
@Composable
internal fun ProfileTodos(pk: String, todos: PersonTodos) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    val all = rememberPersonTodos(pk)
    val shown = remember(all, now / 60) { sh.belfry.core.model.ConvTodoText.shown(all.map { it.todo }, now, world.ctx.zone) }
    if (todos.isEmpty && shown.isEmpty()) return
    SectionTitle(Profiles.TODOS)
    Column(Modifier.testTag("profile-todos")) {
        @Composable
        fun part(label: String, rows: List<PersonTodo>) {
            if (rows.isEmpty()) return
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.muted, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp, start = 4.dp))
            ActionGroup {
                for (r in rows) {
                    ActionRow(
                        r.task.title, onClick = { nav.go(Routes.todo(r.group, r.task.id)) },
                        leading = { TodoMark(r, now) }, sub = Profiles.todoSub(world, r, now), chevron = true,
                        modifier = Modifier.testTag("profile-todo-" + r.task.id),
                    )
                }
            }
        }
        val working = todos.working.take(SUMMARY)
        val onIt = todos.onIt.take(SUMMARY - working.size)
        val done = todos.done.take(SUMMARY - working.size - onIt.size)
        part(Profiles.WORKING_NOW, working)
        part(Profiles.ON_IT, onIt)
        part(Profiles.DONE_LATELY, done)
        Spacer(Modifier.height(8.dp))
        ActionGroup {
            ActionRow(
                sh.belfry.core.model.TodoColumn.ALL, onClick = { nav.go(Routes.personTodos(pk)) },
                value = sh.belfry.core.model.ConvTodoText.doneToday(sh.belfry.core.model.ConvTodoText.progress(shown)), chevron = true,
                modifier = Modifier.testTag("profile-todos-all"),
            )
        }
    }
}

/** The profile's to-do summary: at most this many rows (todo-column/phone-profile). */
private const val SUMMARY = 3

/** Every to-do on PK this account can see: channels and groups I can read, and my DM with them (never Notes). */
@Composable
internal fun rememberPersonTodos(pk: String): List<sh.belfry.core.model.ColumnTodo> {
    val world = LocalWorld.current
    val dms = sh.belfry.app.ui.nav.LocalDms.current
    val conv = if (pk == world.me) emptyList() else dms.convTodos[sh.belfry.core.model.TodoColumn.dmWith(pk)].orEmpty()
    return remember(world, conv, pk) { sh.belfry.core.model.TodoColumn.personRows(world, pk, conv) }
}

/** The to-do's mark: a filled box with a tick (done), the work ring (working now), a dark box (on it). */
@Composable
private fun TodoMark(r: PersonTodo, now: Long) {
    val c = Belfry.colors
    val box = RoundedCornerShape(6.dp)
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        when {
            r.task.done -> Box(Modifier.size(20.dp).clip(box).background(c.accent), contentAlignment = Alignment.Center) { Icon(BelfryIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp)) }
            r.task.isWorking(now) -> WorkRing(r.task.since ?: now, now, size = 22.dp)
            else -> Box(Modifier.size(20.dp).clip(box).border(2.dp, c.text, box))
        }
    }
}

private fun activityIcon(a: PersonActivity): ImageVector = when (val w = a.what) {
    is PersonActivity.What.Wrote -> if (w.reply) BelfryIcons.Reply else BelfryIcons.Thread
    is PersonActivity.What.CreatedEvent -> BelfryIcons.Calendar
    is PersonActivity.What.Answered -> BelfryIcons.Calendar
    is PersonActivity.What.CreatedTodo -> BelfryIcons.Plus
    is PersonActivity.What.CompletedTodo -> BelfryIcons.Check
    PersonActivity.What.CreatedGroup -> BelfryIcons.Users
}

/** What a tap on an activity opens: the message in its channel, the event, the to-do, the group. */
internal fun openActivity(nav: Nav, a: PersonActivity) {
    when (a.what) {
        is PersonActivity.What.CreatedEvent, is PersonActivity.What.Answered -> a.target?.let { nav.go(Routes.event(it)) }
        is PersonActivity.What.CreatedTodo, is PersonActivity.What.CompletedTodo -> a.target?.let { nav.go(Routes.todo(a.group, it)) }
        is PersonActivity.What.Wrote -> if (a.group.isNotEmpty()) nav.openChannel(a.group, a.target)
        PersonActivity.What.CreatedGroup -> if (a.group.isNotEmpty()) nav.openChannel(a.group)
    }
}

@Composable
internal fun ActivityRows(rows: List<PersonActivity>, mine: Boolean) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    for (a in rows) {
        ActionRow(
            Profiles.line(world, a, mine), onClick = { openActivity(nav, a) }, icon = activityIcon(a), sub = Profiles.sub(world, a, now),
            modifier = Modifier.testTag("activity-row"),
        )
    }
}

/** "View all n": a row in the accent's weight (bold, with a chevron), never colour alone. */
@Composable
internal fun ViewAllRow(n: Int, tag: String, onClick: () -> Unit) {
    ActionRow(Profiles.viewAll(n), onClick = onClick, chevron = true, modifier = Modifier.testTag(tag), trailing = null)
}

/** UI-62 / UI-68: Recent activity (5 + View all), absent when there is none. */
@Composable
internal fun ProfileRecent(pubkey: String, mine: Boolean, all: List<PersonActivity>) {
    if (all.isEmpty()) return
    val nav = LocalNav.current
    SectionTitle(Profiles.RECENT)
    ActionGroup(Modifier.testTag("profile-recent")) {
        ActivityRows(all.take(Profiles.SHOWN), mine)
        if (all.size > Profiles.SHOWN) ViewAllRow(all.size, "activity-all") { nav.go(Routes.profileActivity(pubkey)) }
    }
}

@Composable
internal fun ActiveInRows(rows: List<ActiveIn>, chevron: Boolean) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val now by rememberNow()
    for (r in rows) {
        val g = world.group(r.group) ?: continue
        ActionRow(
            g.name, onClick = { nav.openChannel(g.id) }, icon = g.glyph().icon(), value = Profiles.whenText(r.at, now, world.ctx.zone), chevron = chevron,
            modifier = Modifier.testTag("active-in-row"),
        )
    }
}

/** UI-68: Active in (5 + View all), absent when there is none. */
@Composable
internal fun ProfileActiveIn(pubkey: String, all: List<ActiveIn>) {
    if (all.isEmpty()) return
    val nav = LocalNav.current
    SectionTitle(Profiles.ACTIVE_IN)
    ActionGroup(Modifier.testTag("profile-active-in")) {
        ActiveInRows(all.take(Profiles.SHOWN), chevron = false)
        if (all.size > Profiles.SHOWN) ViewAllRow(all.size, "channels-all") { nav.go(Routes.profileChannels(pubkey)) }
    }
}

/** View all under Recent activity: everything, newest first, by day (Today · Yesterday · Earlier). */
@Composable
fun ProfileActivityScreen(pubkey: String) {
    val world = LocalWorld.current
    val now by rememberNow()
    val mine = pubkey == world.me
    val all = if (Hex.isKey(pubkey)) world.personActivity(pubkey) else emptyList()
    Page(Profiles.activityTitle(world.displayName(pubkey), mine)) {
        if (all.isEmpty()) { EmptyState(Profiles.NO_ACTIVITY); return@Page }
        for ((day, rows) in all.groupBy { Profiles.dayGroup(it.at, now, world.ctx.zone) }) {
            SectionTitle(day)
            ActionGroup { ActivityRows(rows, mine) }
        }
    }
}

/** View all under Active in: every channel, most recent first. */
@Composable
fun ProfileChannelsScreen(pubkey: String) {
    val world = LocalWorld.current
    val mine = pubkey == world.me
    val all = if (Hex.isKey(pubkey)) world.activeIn(pubkey) else emptyList()
    Page(Profiles.channelsTitle(world.displayName(pubkey), mine)) {
        if (all.isEmpty()) { EmptyState(Profiles.NO_ACTIVITY); return@Page }
        ActionGroup(Modifier.testTag("channels-all-list")) { ActiveInRows(all, chevron = true) }
    }
}

/**
 * A profile link opened (UI-68): the person found by username on this belfry (the profiles here, else NIP-05), shown
 * here in place; "No one with that name here" when the belfry says nobody; Try again when it did not answer.
 */
@Composable
fun ProfileByNameScreen(username: String, find: (suspend (String) -> Session.Username)? = null) {
    val session = LocalSession.current
    var answer by remember(username) { mutableStateOf<Session.Username?>(null) }
    var tries by remember(username) { mutableStateOf(0) }
    LaunchedEffect(username, tries) {
        answer = null
        answer = try { if (find != null) find(username) else session.findUsername(username) } catch (e: Exception) { Session.Username.NoAnswer }
    }
    when (val a = answer) {
        is Session.Username.Found -> ProfileScreen(a.pubkey)
        Session.Username.NoOne -> Page("Profile") { EmptyState(Profiles.NO_ONE, text = Profiles.noOne(username), icon = BelfryIcons.User, modifier = Modifier.testTag("no-one-here")) }
        Session.Username.NoAnswer -> Page("Profile") {
            EmptyState(Profiles.NO_ONE, text = Profiles.LOOKUP_FAILED, icon = BelfryIcons.User, modifier = Modifier.testTag("lookup-failed"), action = {
                BusyButton("Try again", onClick = { tries++ }, kind = ButtonKind.Ghost, small = true)
            })
        }
        null -> Page("Profile") { Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { Spinner(size = 24.dp) } }
    }
}

/**
 * The QR code button's sheet (UI-68; board home/profile-qr-android): Profile link | E-mail (Material segmented buttons:
 * the chosen one has its tick), the QR code on white, the text on one line with a copy icon, a line on what it does.
 * LINK or ADDRESS may be missing (an address on another domain has no profile link here): then no switch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileQrSheet(name: String, link: String?, address: String?, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val choices = listOfNotNull(link?.let { Profiles.PROFILE_LINK }, address?.let { Profiles.EMAIL })
    var pick by rememberSaveable { mutableStateOf(0) }
    val email = choices.getOrNull(pick) == Profiles.EMAIL
    val text = if (email) address ?: "" else link ?: ""
    val code = if (email) "mailto:$text" else text
    BelfrySheet(onDismiss = onDismiss, title = name, modifier = Modifier.testTag("profile-qr-sheet")) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (choices.size > 1) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("qr-switch")) {
                    choices.forEachIndexed { i, label ->
                        SegmentedButton(
                            selected = i == pick, onClick = { pick = i }, shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = c.surface2, activeContentColor = c.text, activeBorderColor = c.text,
                                inactiveContainerColor = c.bg, inactiveContentColor = c.text, inactiveBorderColor = c.line,
                            ),
                            modifier = Modifier.testTag("qr-" + if (label == Profiles.EMAIL) "email" else "link"),
                        ) { Text(label, fontSize = 14.sp, fontWeight = if (i == pick) FontWeight.SemiBold else FontWeight.Normal) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            sh.belfry.app.ui.kit.QrAddressBlock(
                code = code,
                shownText = text,
                copyValue = text,
                copyTitle = name,
                footer = if (email) Profiles.EMAIL_FOOT else Profiles.LINK_FOOT,
                textTag = "qr-text",
                copyLabel = if (email) "Copy the address" else "Copy the link",
            )
        }
    }
}

/** UI-65 (board home/agent-profile-ios-rename): the agent's name only; Save locks and shows progress, an error stays. */
@Composable
internal fun RenameAgentSheet(pubkey: String, current: String, onDismiss: () -> Unit) {
    val session = LocalSession.current
    var name by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    BelfrySheet(onDismiss = onDismiss, title = Profiles.RENAME, modifier = Modifier.testTag("rename-sheet")) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BelfryTextField(name, { name = it.take(80); error = null }, Modifier.fillMaxWidth().testTag("agent-name"), label = Profiles.NAME, hint = Profiles.RENAME_HINT, autoFocus = true)
            ErrorLine(error, Modifier.testTag("rename-error"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BusyButton("Cancel", onClick = { onDismiss() }, modifier = Modifier.weight(1f), kind = ButtonKind.Ghost)
                BusyButton(
                    "Save",
                    onClick = {
                        try { session.renameAgent(pubkey, name); onDismiss() } catch (e: ActionException) { error = e.shown() }
                    },
                    enabled = Profiles.nameOk(name) && name.trim() != current,
                    modifier = Modifier.weight(1f).testTag("rename-save"),
                )
            }
        }
    }
}

/** The agent's own actions at the end of its profile (UI-65): Rename (its member), Remove this agent… (its member, an admin). */
@Composable
internal fun AgentActions(rename: Boolean, onRename: () -> Unit, onRemove: () -> Unit) {
    Spacer(Modifier.height(16.dp))
    ActionGroup(Modifier.testTag("agent-actions")) {
        if (rename) ActionRow(Profiles.RENAME, onClick = onRename, icon = BelfryIcons.Edit, chevron = true, modifier = Modifier.testTag("agent-rename"))
        ActionRow(Profiles.REMOVE_AGENT, onClick = onRemove, icon = BelfryIcons.Trash, danger = true, modifier = Modifier.testTag("agent-remove"))
    }
}

internal fun World.activityWithout(pubkey: String, todos: PersonTodos): List<PersonActivity> = personActivity(pubkey, skip = todos.ids)
