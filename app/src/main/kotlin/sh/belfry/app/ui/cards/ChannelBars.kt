package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.ConfirmationNumber
import sh.belfry.core.model.eventByLink
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Group

/**
 * Bars under a channel's top bar: the answer by e-mail that is counting down (Undo), and, for a
 * pod I am not in, the join / apply bar. (The channel's events, pods and proposals show in the
 * summary line of the channel header, not here.)
 */
@Composable
fun ChannelBars(groupId: String) {
    val world = LocalWorld.current
    val g = world.group(groupId)
    Column {
        UndoSendHost(groupId)
        // the first open after a printed card (SPEC 19.72): its welcome, once
        sh.belfry.app.ui.printed.CardWelcomeBar(groupId)
        // the join / ask bar is at the bottom, where the composer would be (ChannelScreen; the lead 2026-12-09, groups/steward-outside)
        if (g != null && g.isEvent) EventChatBar(groupId)
        if (sh.belfry.core.model.AppGroups.isAppGroup(groupId)) AppGroupContext(groupId)
    }
}

/**
 * EV-96 (Xavier 2026-12-21; iOS AppGroupContext, ios-round1221 154bb01): what an application's group or a hosts' group is for,
 * at the top of its chat always, from the application's record on this device (EV-94); until it is here, the plain sentence.
 * "View application" (the answers) is for its hosts ([rememberHostApp]).
 */
@Composable
fun AppGroupContext(groupId: String) {
    val world = LocalWorld.current
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val c = Belfry.colors
    val rec = world.ctx.appGroups[groupId]
    val hosts = sh.belfry.core.model.AppGroups.isHosts(groupId)
    val who = if (rec == null || rec.kind != sh.belfry.core.model.AppGroup.Kind.THREAD) ""
        else rec.applicant?.let { a -> world.realName(a).takeIf { it.isNotEmpty() } } ?: rec.person.orEmpty()
    val mine = rec?.applicant != null && rec.applicant == world.me
    val now = LocalSession.current.now()
    val day = rec?.let { world.eventByLink(it.link) ?: world.eventByLink(it.d) }?.let { sh.belfry.core.model.TodoShape.dayLabel(it.start, world.ctx.zone, now) }
    val head = sh.belfry.core.model.AppGroupWords.head(hosts, rec?.title.orEmpty(), who, mine, day)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(c.surface)
            .padding(14.dp).testTag("appgroup-context"),
    ) {
        if (head != null) androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            AppGroupFace(rec, who, hosts)
            Text(head, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f).padding(start = 12.dp).testTag("appgroup-head"))
        }
        val app = rememberHostApp(groupId)
        var answers by androidx.compose.runtime.remember(groupId) { androidx.compose.runtime.mutableStateOf(false) }
        if (app != null) LinkLine(sh.belfry.core.model.Applications.VIEW, "appgroup-application") { answers = true }
        if (answers && app != null) ApplicationSheet(app) { answers = false }
        if (rec != null && rec.link.isNotEmpty()) LinkLine(sh.belfry.core.model.AppGroupWords.VIEW_EVENT, "appgroup-event") { nav.go(sh.belfry.app.ui.nav.Routes.event(rec.link)) }
        Text(sh.belfry.core.model.AppGroupWords.about(hosts, rec?.title.orEmpty(), mine), fontSize = 15.sp, lineHeight = 20.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp).testTag("appgroup-about"))
    }
}

/** The applicant's face with a ticket on it; the hosts' group: the calendar in a disc. */
@Composable
private fun AppGroupFace(rec: sh.belfry.core.model.AppGroup?, who: String, hosts: Boolean) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val icons = androidx.compose.material.icons.Icons.Outlined
    @Composable
    fun Disc(icon: androidx.compose.ui.graphics.vector.ImageVector, size: androidx.compose.ui.unit.Dp, glyph: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) =
        androidx.compose.foundation.layout.Box(modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.material3.Icon(icon, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(glyph))
        }
    if (hosts) { Disc(sh.belfry.app.ui.kit.BelfryIcons.Calendar, 36.dp, 20.dp); return }
    androidx.compose.foundation.layout.Box(Modifier.size(42.dp)) {
        val pk = rec?.applicant
        if (pk != null) sh.belfry.app.ui.kit.Avatar(pk, who.ifEmpty { world.displayName(pk) }, picture = world.profiles[pk]?.picture, size = 36.dp)
        else Disc(sh.belfry.app.ui.kit.BelfryIcons.User, 36.dp, 20.dp)
        Disc(icons.ConfirmationNumber, 20.dp, 12.dp, Modifier.align(androidx.compose.ui.Alignment.BottomEnd))
    }
}

/** An application's or hosts' group, where this app only reads for now ([sh.belfry.core.model.AppGroups.WRITES]). */
fun answersOnWeb(groupId: String): Boolean = !sh.belfry.core.model.AppGroups.WRITES && sh.belfry.core.model.AppGroups.isAppGroup(groupId)

/** Where the message box would be: "Answer in the web chat for now" and Open, the thread at chat.<domain>. */
@Composable
fun AnswerOnWebBar(groupId: String) {
    val c = Belfry.colors
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        ApplicationDecideBar(groupId)
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag("answer-on-web"),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(sh.belfry.core.model.AppGroupWords.ANSWER_ON_WEB, fontSize = 15.sp, color = c.text, modifier = Modifier.weight(1f))
            BusyButton(sh.belfry.core.model.AppGroupWords.OPEN, onClick = { sh.belfry.app.ui.signin.openWebPage(context, session.community.channelLink(groupId)) }, kind = if (session.hostApplications) sh.belfry.app.ui.kit.ButtonKind.Ghost else sh.belfry.app.ui.kit.ButtonKind.Primary, small = true, modifier = Modifier.testTag("answer-on-web-open"))
        }
    }
}

/** CH-129: a link of an application's or hosts' group: a line of its own, a › at its end, never two on a line. */
@Composable
private fun LinkLine(words: String, tag: String, onClick: () -> Unit) {
    val c = Belfry.colors
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(vertical = 10.dp).testTag(tag),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(words, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.accent, modifier = Modifier.weight(1f))
        androidx.compose.material3.Icon(sh.belfry.app.ui.kit.BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

/**
 * Not in this group: join it (open); a closed group or channel: ask to join / to follow, answering its question. Drawn at the
 * bottom of the channel, where the composer would be: one wide button (the lead 2026-12-09; Home canvas groups/steward-outside),
 * or once asked the line that says so.
 */
@Composable
fun JoinBar(g: Group) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val applied = g.applications.any { it.pubkey == world.me }
    val kind = if (g.isPod) "group" else "channel"
    var asking by remember(g.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag("join-bar")) {
        when {
            !g.closed -> BusyButton("Join", onClick = { session.send(Actions.join(g.id)) }, modifier = Modifier.fillMaxWidth())
            applied -> Text("Pending · The $kind’s stewards will answer.", Modifier.fillMaxWidth(), fontSize = 15.sp, lineHeight = 20.sp,
                color = Belfry.colors.text, textAlign = TextAlign.Center)
            else -> BusyButton(sh.belfry.core.model.Followers.askButton(g), onClick = { asking = true },
                modifier = Modifier.fillMaxWidth().testTag("ask-to-join"))
        }
    }
    if (asking) ApplySheet(g) { asking = false }
}

/** A closed group or channel asks its question; the answer goes with the request to join (a 9021). */
@Composable
internal fun ApplySheet(g: Group, onDismiss: () -> Unit) {
    val session = LocalSession.current
    var answer by remember(g.id) { mutableStateOf("") }
    BelfrySheet(onDismiss = onDismiss, title = sh.belfry.core.model.Followers.askTitle(g)) {
        ApplyBody(g, answer, { answer = it }) {
            session.send(Actions.join(g.id, answer.trim()))
            onDismiss()
        }
    }
}

/** The ask sheet's body (tests render it on its own). */
@Composable
internal fun ApplyBody(g: Group, answer: String, onAnswer: (String) -> Unit, onSend: suspend () -> Unit) {
    Column(Modifier.padding(bottom = 16.dp)) {
        Text(g.prompt?.takeIf { it.isNotBlank() } ?: Actions.DEFAULT_PROMPT, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = Belfry.colors.text)
        Gap(10)
        BelfryTextField(answer, onAnswer, Modifier.fillMaxWidth().testTag("apply-answer"), placeholder = "Your answer", singleLine = false, minLines = 4, maxLines = 8, autoFocus = true)
        Gap(12)
        BusyButton("Send my request", onClick = onSend, modifier = Modifier.fillMaxWidth().testTag("apply-send"), enabled = answer.isNotBlank())
        Gap(10)
        Muted("The ${if (g.isPod) "group" else "channel"}’s stewards see your answer and let you in, or not.")
    }
}
