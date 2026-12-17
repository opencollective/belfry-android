package sh.belfry.app.ui.belfry

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.shareText
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.shell.LocalShell
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.signin.openInBrowser
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.BelfryHome
import sh.belfry.core.model.HomeText
import sh.belfry.core.model.memberKeys

/**
 * The belfry's homepage in the app (UI-88; docs/branding.md §3; board branding/belfry-home-phone): opened by the community's name
 * at the top of the Town drawer. The kept copy shows at once and the belfry's answer replaces it (UI-72). A steward gets Settings ·
 * Console and ✎ by the name and description (both edit in Branding); a member Invite people · Share.
 */
@Composable
fun BelfryHomeScreen() {
    val session = LocalSession.current
    val world = LocalWorld.current
    val nav = LocalNav.current
    val shell = LocalShell.current
    val online = LocalStatus.current.online
    val context = LocalContext.current
    val c = Belfry.colors
    var home by remember { mutableStateOf(session.keptBelfryHome()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(online) {
        try {
            home = session.belfryHome()
            error = null
        } catch (e: ActionException) {
            error = e.message ?: HomeText.FAILED
        } catch (e: Exception) {
            error = HomeText.FAILED
        }
    }
    var inviting by remember { mutableStateOf(false) }
    val h = home
    val brand = session.branding
    val pictures = LocalNetworkImages.current
    val steward = h?.steward ?: world.isCommunityAdmin
    val name = h?.name ?: world.ctx.communityName.ifEmpty { session.community.name }
    val domain = h?.domain?.ifEmpty { null } ?: session.community.domain
    val members = h?.stats?.members ?: world.memberKeys().size

    Box(Modifier.fillMaxSize().background(c.surface).testTag("belfry-home")) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            // the cover (none: the belfry's own surface, no pencil town on Android)
            val cover = (h?.cover ?: brand.cover.ifEmpty { null })?.takeIf { pictures }
            Box(Modifier.fillMaxWidth().height(170.dp).background(c.bg)) {
                if (cover != null) coil.compose.AsyncImage(model = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            // the logo over the cover's edge
            val logo = (h?.logo ?: brand.logo.ifEmpty { null })?.takeIf { pictures }
            Box(
                Modifier.padding(start = 18.dp).offset(y = (-40).dp).size(76.dp).clip(RoundedCornerShape(18.dp))
                    .border(4.dp, c.surface, RoundedCornerShape(18.dp)).background(c.text),
                contentAlignment = Alignment.Center,
            ) {
                if (logo != null) coil.compose.AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(14.dp)))
                else Text(name.take(1).uppercase(), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = c.bg)
            }
            Column(Modifier.offset(y = (-40).dp).padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.weight(1f, fill = false).testTag("home-name"))
                    if (steward) EditMark("Edit the name") { nav.go(Routes.BRANDING) }
                }
                Text(HomeText.address(domain, members), fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp).testTag("home-address"))
                val about = h?.description.orEmpty()
                if (about.isNotEmpty() || steward) {
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                        Text(about, fontSize = 16.sp, lineHeight = 22.sp, color = c.text, modifier = Modifier.weight(1f, fill = false))
                        if (steward) EditMark("Edit the description") { nav.go(Routes.BRANDING) }
                    }
                }
            }
            Column(Modifier.offset(y = (-40).dp).padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (steward) {
                        Pill(HomeText.SETTINGS, Icons.Outlined.Settings, "home-settings", Modifier.weight(1f)) { nav.go(Routes.BELFRY_SETTINGS) }
                        val console = h?.console
                        Pill(HomeText.CONSOLE, Icons.AutoMirrored.Outlined.OpenInNew, "home-console", Modifier.weight(1f), iconAfter = true, enabled = console != null) {
                            if (console != null) openInBrowser(context, console)
                        }
                    } else {
                        Pill(HomeText.INVITE, BelfryIcons.Plus, "home-invite", Modifier.weight(1f)) { inviting = true }
                        Pill(HomeText.SHARE, Icons.Outlined.Share, "home-share", Modifier.weight(1f)) {
                            shareText(context, h?.chatLink ?: "https://chat.$domain/", name)
                        }
                    }
                }
                // members · active · groups
                if (h != null) {
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Stat(h.stats.members, "members", Modifier.weight(1f))
                        h.stats.activeMonth?.let { Stat(it, "active", Modifier.weight(1f)) }
                        h.stats.groups?.let { Stat(it, "groups", Modifier.weight(1f)) }
                    }
                }
                if (h != null && h.mostActive.isNotEmpty()) {
                    SectionTitle(HomeText.MOST_ACTIVE.uppercase(), Modifier.padding(horizontal = 4.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.bg).padding(horizontal = 14.dp, vertical = 12.dp).testTag("home-faces")
                            .semantics(mergeDescendants = true) { contentDescription = HomeText.faces(h.mostActive.map { it.name }) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        h.mostActive.forEachIndexed { i, f ->
                            Box(Modifier.offset(x = (-6 * i).dp).clip(CircleShape).border(2.dp, c.bg, CircleShape).clickable(role = Role.Button) { nav.go(Routes.profile(f.pubkey)) }) {
                                Avatar(f.pubkey, f.name, picture = f.picture?.takeIf { pictures }, size = 40.dp)
                            }
                        }
                        Spacer(Modifier.width((16 - 6 * (h.mostActive.size - 1)).coerceAtLeast(4).dp))
                        Text(HomeText.faces(h.mostActive.map { it.name }), fontSize = 14.sp, color = c.text)
                    }
                }
                // groups and channels
                val pods = world.groups.filter { it.isPod && !it.isPrivate }.map { it.name }
                val chans = world.groups.filter { it.type == sh.belfry.core.model.ChannelType.CHANNEL && !it.isPrivate && !it.closed }.map { "#" + it.name }
                SectionTitle(HomeText.GROUPS_AND_CHANNELS.uppercase(), Modifier.padding(horizontal = 4.dp))
                ActionGroup {
                    ActionRow(
                        HomeText.count(h?.stats?.groups ?: pods.size, "group"), { shell?.place = ShellState.Place.GROUPS; nav.back() },
                        icon = Icons.Outlined.Groups, sub = HomeText.some(pods).ifEmpty { null }, chevron = true, modifier = Modifier.testTag("home-groups"),
                    )
                    ActionRow(
                        HomeText.count(h?.stats?.channels ?: chans.size, "channel"), { nav.go(Routes.ADD_CHANNEL) },
                        icon = Icons.Outlined.Tag, sub = HomeText.some(chans).ifEmpty { null }, chevron = true, modifier = Modifier.testTag("home-channels"),
                    )
                }
                if (h != null) {
                    SectionTitle(HomeText.LATEST.uppercase(), Modifier.padding(horizontal = 4.dp))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.bg).testTag("home-updates")) {
                        if (h.updates.isEmpty()) Text(HomeText.NO_UPDATES, fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                        h.updates.forEachIndexed { i, u ->
                            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                            val open = u.id?.let { id -> { nav.go(Routes.chat(u.channel, id)) } }
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(HomeText.updateLine(u, session.now()), fontSize = 12.sp, color = c.muted)
                                Text(u.text, fontSize = 15.sp, lineHeight = 20.sp, color = c.text, maxLines = 4)
                            }
                        }
                    }
                }
                if (error != null && h == null) {
                    Text(error!!, fontSize = 14.sp, lineHeight = 19.sp, color = c.danger, modifier = Modifier.padding(top = 16.dp, start = 4.dp).testTag("home-error"))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        // back, over the cover
        Box(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = 8.dp, top = 8.dp).clip(CircleShape).background(c.surface.copy(alpha = 0.85f))) {
            IconAction(BelfryIcons.Back, "Back", { nav.back() }, modifier = Modifier.testTag("home-back"))
        }
    }
    if (inviting) sh.belfry.app.ui.info.InviteToCommunitySheet(onDismiss = { inviting = false })
}

@Composable
private fun EditMark(label: String, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(
        Modifier.padding(start = 8.dp).size(48.dp).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.bg).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Edit, contentDescription = null, tint = c.text, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun Pill(text: String, icon: ImageVector, tag: String, modifier: Modifier, iconAfter: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.bg).border(1.dp, c.line, RoundedCornerShape(22.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (enabled) c.text else c.muted
        if (!iconAfter) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp).padding(end = 0.dp))
        if (!iconAfter) Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        if (iconAfter) Spacer(Modifier.width(6.dp))
        if (iconAfter) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun Stat(n: Int, label: String, modifier: Modifier) {
    val c = Belfry.colors
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(c.bg).padding(horizontal = 12.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
        Text(n.toString(), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.text)
        Text(label, fontSize = 12.sp, color = c.muted)
    }
}
