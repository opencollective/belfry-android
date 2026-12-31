package sh.belfry.app.ui.places

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.chat.glyph
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.icon
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.myArchived

/** My to-dos of the account in front ([sh.belfry.app.ui.panes.TodosList]). */
@Composable
fun MyTodosScreen() {
    val nav = LocalNav.current
    val a = sh.belfry.app.ui.panes.OpenAccount(sh.belfry.app.ui.nav.LocalSession.current, LocalWorld.current, sh.belfry.app.ui.nav.LocalDms.current, sh.belfry.app.ui.nav.LocalStatus.current, nav)
    sh.belfry.app.ui.panes.TodosList(listOf(a), mixed = false) { nav.back() }
}

/** The archived channels and groups I can open (SPEC 19.30); a tap opens one read only. */
@Composable
fun ArchivedScreen() {
    val world = LocalWorld.current
    val nav = LocalNav.current
    val list = world.myArchived()
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("archived")) {
        TopBar("Archived", navigation = { BackButton { nav.back() } })
        if (list.isEmpty()) {
            EmptyState("Nothing archived", icon = Icons.Outlined.Archive)
            return@Column
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item(key = "<list>") {
                Spacer(Modifier.height(6.dp))
                PlaceCard {
                    list.forEachIndexed { i, g ->
                        if (i > 0) RowDivider()
                        NavRow(g.glyph(world).icon(), g.name, "Archived · read only", { nav.go(Routes.chat(g.id)) })
                    }
                }
            }
        }
    }
}
