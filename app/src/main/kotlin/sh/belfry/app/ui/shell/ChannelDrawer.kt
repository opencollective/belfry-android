package sh.belfry.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.CountBadge
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Group
import sh.belfry.core.model.World

@Composable
internal fun Section(title: String, plus: (() -> Unit)? = null, plusLabel: String = "New channel in $title", tag: String? = null) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp, color = c.muted, modifier = Modifier.weight(1f))
        if (plus != null) IconAction(BelfryIcons.Plus, plusLabel, plus, tint = c.muted, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
        else Spacer(Modifier.height(48.dp))
    }
}

/** CH-120: "Show more" / "Show fewer" under a section (iOS's ⋯ row). */
@Composable
internal fun MoreRow(words: String, tag: String, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).testTag(tag).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(BelfryIcons.More, contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(words, fontSize = 15.sp, color = c.muted)
    }
}

@Composable
internal fun PlaceRow(icon: ImageVector, title: String, onClick: () -> Unit, on: Boolean = false, badge: Int = 0, muted: Boolean = false, tag: String? = null, quietBadge: Boolean = false) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().background(if (on) c.surface else c.bg).clickable(role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { if (badge > 0) contentDescription = "$title, $badge new" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (muted) c.muted else c.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        // new things: bold and a count (never colour alone: e-ink)
        Text(title, fontSize = 16.sp, fontWeight = if (on || (quietBadge && badge > 0)) FontWeight.SemiBold else FontWeight.Normal, color = if (muted) c.muted else c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (badge > 0) { if (quietBadge) CountBadge(badge, color = c.surface2, onColor = c.text) else CountBadge(badge) }
    }
}

@Composable
internal fun ChannelRow(world: World, g: Group, on: Boolean, unread: Int, onClick: () -> Unit, moving: Boolean = false, pinned: Boolean = false) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().background(if (on || moving) c.surface else c.bg).clickable(role = Role.Button, onClick = onClick)
            .testTag("drawer-row-" + g.id).padding(horizontal = 16.dp, vertical = 10.dp).semantics { if (unread > 0) contentDescription = "${g.name}, $unread new" + if (pinned) ", pinned" else "" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(g.glyph(world).icon(), contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        // unread (SPEC 19.27): the name stands out and a quiet count follows
        // a name not arrived: a grey bar for a few seconds, then the kind's word (SPEC 19.39)
        if (sh.belfry.app.ui.kit.rememberNameLoading(g.named)) Box(Modifier.weight(1f)) { sh.belfry.app.ui.kit.NameSkeleton() }
        else Text(sh.belfry.app.ui.kit.shownLine(g.name), fontSize = 16.sp, fontWeight = if (on || unread > 0) FontWeight.SemiBold else FontWeight.Normal, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (pinned) {
            Icon(BelfryIcons.Pin, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 6.dp).size(16.dp))
        }
        if (moving) Icon(Icons.Outlined.DragHandle, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
        else if (unread > 0) { Spacer(Modifier.width(6.dp)); CountBadge(unread, color = c.surface2, onColor = c.text) }
    }
}
