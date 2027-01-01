package sh.belfry.app.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import sh.belfry.app.ui.kit.shareText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Chip
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.crypto.Hex
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.People
import sh.belfry.core.model.agentOwner
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.activeIn
import sh.belfry.core.model.personTodos

/**
 * Someone's page, reached by tapping a name or a face anywhere (UI-68 / UI-64 / UI-65; Home canvas home/profile-android):
 * a short header, To-dos, Recent activity, Active in, About; an agent's Rename and Remove at the end. Yours has Edit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(pubkey: String, startEditing: Boolean = false, group: String? = null) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    if (!Hex.isKey(pubkey)) {
        Page("Profile") { EmptyState("This link doesn't point to a person.") }
        return
    }
    val mine = pubkey == world.me
    // guest, agent or member: the belfry's register is asked again when a profile opens
    LaunchedEffect(pubkey) { session.recheckPeople(listOf(pubkey)) }
    var editing by rememberSaveable { mutableStateOf(startEditing) }
    if (mine && editing) {
        EditProfileScreen(onClose = { editing = false })
        return
    }
    val p = world.profiles[pubkey]
    val x = world.extras[pubkey]
    val about = world.aboutOf(pubkey)
    val joins = world.guestJoinsOf(pubkey)
    // a member's own agent (a member while its member is one), or a guest agent that can become mine
    val owner = world.agentOwner(pubkey)
    val guest = joins.firstOrNull()?.takeIf { owner == null }
    val guestAgent = owner == null && joins.any { it.agent }
    val canOwn = guestAgent && !world.isGuest(world.me) && world.agentOwner(world.me) == null && (world.isCommunityAdmin || joins.any { it.by == world.me })
    val canDrop = owner != null && (owner == world.me || world.isCommunityAdmin)
    // my agent (docs/belfry-agents.md §12; boards home/agent-prompt-*): its prompt, asked on each view; null = not run here
    val myAgent = owner != null && owner == world.me && pubkey != world.me
    val prompt = if (myAgent) rememberAgentPrompt(pubkey) else null
    val runHere = prompt?.value is AgentPromptView.Ready
    val admin = world.isBelfryAdmin(pubkey)
    val name = world.realName(pubkey).ifEmpty { world.displayName(pubkey) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var dropping by rememberSaveable { mutableStateOf(false) }
    var agentError by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val nip05 = p?.nip05?.takeIf { it.contains('@') }
    val link = sh.belfry.core.model.ProfileLink.of(nip05, world.ctx.domain)
    var qr by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    // worked out once per snapshot of the world (the whole log is read)
    val todos = androidx.compose.runtime.remember(world, pubkey) { world.personTodos(pubkey, session.now()) }
    val recent = androidx.compose.runtime.remember(world, pubkey, todos) { world.activityWithout(pubkey, todos) }
    val active = androidx.compose.runtime.remember(world, pubkey) { world.activeIn(pubkey) }

    Page(
        if (mine) "You" else world.displayName(pubkey),
        actions = {
            if (mine) {
                BusyButton("Edit", onClick = { editing = true }, kind = ButtonKind.Ghost, small = true, modifier = Modifier.padding(end = 8.dp).testTag("profile-edit"))
            }
        },
    ) {
        // UI-68 (Home canvas home/profile-android): face, name, address; then place, role and tags as chips without
        // labels (an agent: whose it is); Message · E-mail · QR code. Labels show only in Edit.
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            // UI-97: a tap on the picture shows it large (the photo viewer: closes by a tap, ✕, back or a swipe down)
            val face = world.face(pubkey)
            val pic = face.picture?.takeIf { it.startsWith("https://") }
            var big by remember(pubkey) { mutableStateOf(false) }
            sh.belfry.app.ui.kit.Avatar(
                face, size = 88.dp,
                modifier = if (pic == null) Modifier else Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(role = androidx.compose.ui.semantics.Role.Image, onClickLabel = "Show the picture large") { big = true }.testTag("profile-picture"),
            )
            if (big && pic != null) sh.belfry.app.ui.chat.ImageViewer(sh.belfry.app.ui.chat.ViewerImage(pic, null, face.name)) { big = false }
            Spacer(Modifier.height(10.dp))
            Text(name, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (nip05 != null) Text(nip05, fontSize = 15.sp, color = c.muted)
            // a guest (canvas home/profile-guest v68): "Guest in #<channel>", then "invited by <name>"
            // underlined, its own tap target to the inviter's profile; "(not saved)" while unsaved
            if (guest != null) {
                val where = world.group(guest.group)?.takeIf { it.named }?.let { " in #${it.name}" } ?: ""
                Text("Guest$where" + if (guest.unsaved) " (not saved)" else "", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp).testTag("guest-line"))
                val by = guest.by
                if (!by.isNullOrEmpty()) {
                    Text(
                        "invited by " + if (by == world.me) "you" else world.displayName(by), fontSize = 15.sp, color = c.muted,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                        modifier = Modifier.padding(top = 2.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) { nav.go(Routes.profile(by)) }.padding(horizontal = 6.dp, vertical = 6.dp).testTag("guest-invited-by"),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                Modifier.fillMaxWidth().testTag("profile-meta"),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                x?.place?.let { HeaderChip(People.placeLabel(it), icon = BelfryIcons.MapPin, modifier = Modifier.testTag("profile-place")) }
                if (owner != null) {
                    HeaderChip(
                        if (owner == world.me) sh.belfry.core.model.Profiles.YOUR_AGENT else sh.belfry.core.model.Profiles.agentOf(world.displayName(owner)),
                        icon = BelfryIcons.User, filled = true, onClick = { nav.go(Routes.profile(owner)) }, modifier = Modifier.testTag("agent-owner"),
                    )
                } else if (guest?.agent == true) {
                    HeaderChip("Agent", icon = BelfryIcons.User, filled = true)
                } else {
                    RoleChip(pubkey)
                }
                x?.tags?.forEach { HeaderChip("#$it", modifier = Modifier.testTag("profile-tag")) }
            }
            Spacer(Modifier.height(14.dp))
            val context = androidx.compose.ui.platform.LocalContext.current
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // a guest can't get direct messages, and a reading guest can't send one
                // a direct conversation with an agent the belfry runs isn't built (docs/belfry-agents.md §12): no Message
                if (!mine && guest == null && !world.amGuest && !runHere) HeaderButton(BelfryIcons.Thread, "Message", "profile-message") { nav.go(Routes.conversation("n:$pubkey")) }
                if (!mine && guest == null && owner == null && nip05 != null) HeaderButton(BelfryIcons.Mail, "E-mail", "profile-email") {
                    try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:" + nip05)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                }
                if (link != null || nip05 != null) HeaderButton(BelfryIcons.Qr, sh.belfry.core.model.Profiles.QR_CODE, "profile-qr") { qr = true }
            }
        }
        if (myAgent && prompt != null) AgentOwnerCard(pubkey, prompt.value, onRename = { renaming = true })
        // UI-64: the to-dos first; then Recent activity (without those to-dos) and Active in (UI-62, UI-68)
        ProfileTodos(todos)
        // a member's own agents (canvas v93); on my own profile "Add an agent" comes last
        if (owner == null) AgentsSection(pubkey, mine)
        ProfileRecent(pubkey, mine, recent)
        ProfileActiveIn(pubkey, active)
        if (!mine) ProfileCommunities(pubkey)
        // opened from a channel's, group's or event's people: the role there (SPEC 19.29)
        if (group != null) InGroupSection(pubkey, group)
        if (about.isNotEmpty()) {
            SectionTitle(sh.belfry.core.model.Profiles.ABOUT)
            MarkdownText(about, rich = false)
        } else if (mine) {
            Spacer(Modifier.height(14.dp))
            Hint("Say a few words about yourself: tap Edit.")
        }
        if (canOwn) {
            SectionTitle("Agent")
            Hint("It is a guest for 30 days now. As your agent it becomes a member and stays for as long as you are one: it reads every open channel and people can message it. Everyone sees it is yours.")
            Spacer(Modifier.height(10.dp))
            BusyButton(
                "Make it my agent",
                onClick = { agentError = null; try { session.setMyAgent(pubkey, true) } catch (e: ActionException) { agentError = e.shown() } },
                modifier = Modifier.fillMaxWidth().testTag("agent-make-mine"), icon = BelfryIcons.User,
            )
        }
        // format 3 (SPEC 19.86, encrypted/agent-access): only I, its owner, see my agent's access to my private messages
        if (owner != null && owner == world.me) {
            val enc3On by session.enc3Device.collectAsState()
            if (enc3On.on) AgentAccess(pubkey)
        }
        // UI-65: an agent is renamed (its member) and removed (its member, or an admin) here only
        if (canDrop) AgentActions(rename = false, onRename = { renaming = true }, onRemove = { agentError = null; dropping = true })
        ErrorLine(agentError)
    }
    if (qr) ProfileQrSheet(name, link, nip05, onDismiss = { qr = false })
    if (renaming) RenameAgentSheet(pubkey, world.realName(pubkey), onDismiss = { renaming = false })
    if (dropping) {
        ConfirmSheet(
            title = sh.belfry.core.model.Profiles.REMOVE_TITLE,
            confirmLabel = "Remove",
            onConfirm = {
                try {
                    session.setMyAgent(pubkey, false)
                } catch (e: ActionException) {
                    agentError = e.shown()
                }
                dropping = false
            },
            onDismiss = { dropping = false },
            message = sh.belfry.core.model.Profiles.REMOVE_TEXT,
            danger = true,
            confirmTag = "agent-remove-confirm",
        )
    }
    if (confirming) {
        val who = world.displayName(pubkey)
        ConfirmSheet(
            title = if (admin) "Remove $who as an admin of the belfry?" else if (guest != null) "Make $who a member and an admin of the belfry?" else "Make $who an admin of the belfry?",
            confirmLabel = if (admin) "Remove" else "Make admin",
            onConfirm = {
                try {
                    session.setAdmin(pubkey, !admin)
                } catch (e: ActionException) {
                    error = e.shown()
                }
                confirming = false
            },
            onDismiss = { confirming = false },
            message = if (admin) {
                "They keep their membership."
            } else if (guest != null) {
                "They are a guest now. Admins manage members, every channel and the belfry's settings."
            } else {
                "Admins manage members, every channel and the belfry's settings."
            },
            danger = admin,
        )
    }
}
