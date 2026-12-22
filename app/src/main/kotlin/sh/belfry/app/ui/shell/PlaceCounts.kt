package sh.belfry.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.core.model.Charter
import sh.belfry.core.model.charterToAgree
import sh.belfry.core.model.groupRequestCount
import sh.belfry.core.model.myTodos
import sh.belfry.core.model.myPods
import sh.belfry.core.model.townList
import sh.belfry.core.read.Unread

/** What waits for me, as the places' badges count it (iOS AppModel+Home: homeCount, townUnread). */
data class PlaceCounts(
    val requests: Int,
    val toAgree: Int,
    val mentions: Int,
    val dms: Int,
    val todosOnMe: Int,
    /** Town channels with something unread (before Navigation v2; kept for the guest drawer). */
    val town: Int,
    /** Conversations with new messages (Messages in the bar and the menu). */
    val dmConvs: Int = 0,
    /** How many of my groups have something new (Groups in the bar; CH-124: groups, not messages). */
    val groups: Int = 0,
    /** New messages in the channels of my Town list (pinned and recent). */
    val channels: Int = 0,
    /** Invitations (co-host and event) not shown on Calendar's Invited yet: the bar's dot, the menu's number (events/cohost-cal-*). */
    val invitedNew: Int = 0,
) {
    /** ☰'s badge (nav2/drawer): what is new across the menu's rows (channels, conversations); groups are on the bar (CH-124); not Today or Mentions. */
    val menu: Int get() = channels + dmConvs

    /** The dot on Home: something waits for me (nothing for a guest). */
    fun home(guest: Boolean): Int = if (guest) 0 else requests + mentions + dms + todosOnMe + toAgree
}

/** The counts, from the snapshot and the stored copies; the request lists are refreshed in the background. */
@Composable
fun rememberPlaceCounts(): PlaceCounts {
    val world = LocalWorld.current
    val session = LocalSession.current
    val dms = LocalDms.current
    val read by session.readState.collectAsState()
    val people by session.members.requests.collectAsState()
    val agents by session.members.agentRequests.collectAsState()
    LaunchedEffect(session) { try { session.members.refreshRequests() } catch (e: Exception) { } }
    val now = session.now()
    val pins by session.pins.collectAsState()
    val nowMin = now / 60
    val invitedNew = sh.belfry.app.ui.cards.rememberInvitedNew()
    val list = androidx.compose.runtime.remember(world, pins, now / 3600) { world.townList(pins.c, now) }
    return androidx.compose.runtime.remember(world, dms, read, people, agents, list, nowMin, invitedNew) {
        val unreadCache = HashMap<String, Int>()
        fun unread(id: String): Int = unreadCache.getOrPut(id) { Unread.channel(world, read, id, now) }
        val town = world.groups.count { it.type == sh.belfry.core.model.ChannelType.CHANNEL && !Charter.hidden(it.id) && unread(it.id) > 0 }
        PlaceCounts(
            requests = if (world.amGuest) 0 else people.size + agents.size + world.groupRequestCount(),
            toAgree = if (world.amGuest) 0 else world.charterToAgree().size,
            mentions = world.mentionsOfMe(99).count { Unread.mentionIsNew(read, it, now) },
            dms = dms.unreadTotal,
            todosOnMe = world.myTodos().first.size,
            town = town,
            dmConvs = dms.threads.count { it.unread > 0 },
            groups = world.myPods().count { unread(it.id) > 0 },
            channels = list.list.sumOf { unread(it) },
            invitedNew = if (world.amGuest) 0 else invitedNew,
        )
    }
}
