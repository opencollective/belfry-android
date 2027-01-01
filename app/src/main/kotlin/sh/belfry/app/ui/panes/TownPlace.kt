package sh.belfry.app.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.shell.ChannelRow
import sh.belfry.app.ui.shell.MoreRow
import sh.belfry.app.ui.shell.PlaceCounts
import sh.belfry.app.ui.shell.PlaceRow
import sh.belfry.app.ui.shell.Section
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.MenuFold
import sh.belfry.core.model.PlaceNames
import sh.belfry.core.model.charterGroup
import sh.belfry.core.model.charterToAgree
import sh.belfry.core.model.guestChannels
import sh.belfry.core.model.myArchived
import sh.belfry.core.model.showsCharter
import sh.belfry.core.model.townList
import sh.belfry.core.read.Unread

/** What each place's rows ask of the rest of the app, for "All channels": the chosen community of Town is kept by the home. */
@Composable
fun AllChannelsScreen() {
    val nav = sh.belfry.app.ui.nav.LocalNav.current
    val all = rememberOpenAccounts()
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val chosen = Chosen(all, androidx.compose.runtime.remember { PlaceChoices(context)[sh.belfry.app.ui.shell.ShellState.Place.TOWN] })
    // search (UI-134: not on Today): of one community, asked when there are several
    val members = chosen.shown.filter { !it.guest }
    val doing = rememberDoing(members, null) {}
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("all-channels")) {
        sh.belfry.app.ui.kit.TopBar("All channels", subtitle = chosen.one?.community ?: PanesText.ALL, navigation = { sh.belfry.app.ui.kit.BackButton { nav.back() } }, actions = {
            if (members.isNotEmpty()) sh.belfry.app.ui.kit.IconAction(BelfryIcons.Search, "Search", { doing(Doing("Search") { it.nav.go(Routes.search()) }) }, Modifier.testTag("all-channels-search"))
        })
        ChannelsList(chosen)
    }
}

/** Each community's channels, its Charter, Archived and (stewards) its settings: nothing of the old menu is out of reach. */
@Composable
fun ChannelsList(chosen: Chosen) {
    LazyColumn(Modifier.fillMaxWidth().testTag("town-list")) {
        items(chosen.shown, key = { it.id }) { a -> InAccount(a) { Community(a, chosen.mixed, null) } }
    }
}

@Composable
private fun Community(a: OpenAccount, named: Boolean, counts: PlaceCounts?) {
    val w = a.world
    val now = a.session.now()
    val read by a.session.readState.collectAsState()
    val pins by a.session.pins.collectAsState()
    var all by rememberSaveable(a.id) { mutableStateOf(false) }
    fun unread(id: String) = Unread.channel(w, read, id, now)
    Column(Modifier.fillMaxWidth().testTag("town-of-" + a.id)) {
        Section(if (named) a.community else "Channels", plus = if (a.guest) null else ({ a.nav.go(Routes.ADD_CHANNEL) }), plusLabel = "Add a channel in ${a.community}")
        val list = if (a.guest) w.guestChannels().map { it.id } else w.townList(pins.c, now).let { t -> t.list.filter { w.group(it) != null } }
        val pinned = if (a.guest) emptySet() else w.townList(pins.c, now).pinned.toSet()
        for (id in MenuFold.shown(list, all) { unread(it) > 0 }) {
            val g = w.group(id) ?: continue
            ChannelRow(w, g, false, unread(id), onClick = { a.nav.openChannel(id) }, pinned = id in pinned)
        }
        MenuFold.more(list.size, all)?.let { MoreRow(it, "town-more-" + a.id) { all = !all } }
        if (w.showsCharter() && (w.charterGroup != null || w.isCommunityAdmin) || a.guest)
            PlaceRow(Icons.Outlined.Description, PlaceNames.CHARTER, onClick = { a.nav.go(Routes.CHARTER) }, badge = counts?.toAgree ?: if (a.guest) 0 else w.charterToAgree().size, tag = "town-charter")
        if (w.myArchived().isNotEmpty()) PlaceRow(Icons.Outlined.Archive, PlaceNames.ARCHIVED, onClick = { a.nav.go(Routes.ARCHIVED) }, muted = true, tag = "town-archived")
        if (!a.guest && w.isCommunityAdmin) PlaceRow(Icons.Outlined.Settings, "Settings of the belfry", onClick = { a.nav.go(Routes.BELFRY_SETTINGS) }, muted = true, tag = "town-settings")
        if (a.guest) PlaceRow(BelfryIcons.Users, "Apply to become a member", onClick = { a.nav.go(Routes.APPLY) }, tag = "town-apply")
        Spacer(Modifier.height(16.dp).padding(bottom = 4.dp))
    }
}
