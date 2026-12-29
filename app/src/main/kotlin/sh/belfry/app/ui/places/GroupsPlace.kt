package sh.belfry.app.ui.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.PodIcon
import sh.belfry.app.ui.kit.TimeAndCount
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.peopleIn
import sh.belfry.core.model.Group
import sh.belfry.core.model.World
import sh.belfry.core.model.groupRequestsFor

@Composable
internal fun GroupRow(world: World, g: Group, unread: Int, now: Long, onClick: () -> Unit) {
    val c = Belfry.colors
    val mine = world.me in g.members || world.me in g.admins
    val n = g.members.size
    val state = when {
        mine && world.groupRequestsFor(g).isNotEmpty() -> "${world.groupRequestsFor(g).size} asking to join"
        mine && g.isPrivate -> "private"
        // EV-97: an application's or hosts' group is in its event
        mine && sh.belfry.core.model.AppGroups.isAppGroup(g.id) -> sh.belfry.core.model.AppGroupWords.place(world.ctx.appGroups[g.id])
        mine -> world.group(g.knownParent ?: "")?.let { "in ${it.name}" }
        g.closed -> "by application"
        else -> "open to join"
    }
    // home/groups-chips-apps: the last message and when, for a group I read
    val last = if (mine) remember(world, g.id) { world.messages(g.id).lastOrNull() } else null
    val said = last?.let { m ->
        val words = world.activitySnippet(m)
        if (words.isEmpty()) null else (if (m.pubkey == world.me) "You" else sh.belfry.core.typing.Typing.firstName(world.displayName(m.pubkey))) + ": " + words
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag("group-row-" + g.id), verticalAlignment = Alignment.CenterVertically) {
        PodIcon(n, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            if (sh.belfry.app.ui.kit.rememberNameLoading(g.named)) sh.belfry.app.ui.kit.NameSkeleton(Modifier.padding(vertical = 3.dp))
            else Text(sh.belfry.app.ui.kit.shownLine(g.name), fontSize = 16.sp, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (said != null) Text(said, fontSize = 14.sp, color = if (unread > 0) c.text else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(sh.belfry.core.model.HeadCount.words(world.peopleIn(g)), state).joinToString(" · "), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sh.belfry.app.ui.panes.RowCommunity()
        }
        TimeAndCount(last?.let { sh.belfry.app.ui.chat.ChatFormat.short(world, it.at, now) }, unread, Modifier.align(Alignment.Top), color = c.surface2, onColor = c.text)
    }
}
