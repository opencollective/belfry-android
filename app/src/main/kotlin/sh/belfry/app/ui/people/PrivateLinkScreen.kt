package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.model.References

/** Where a link into a private conversation leads here, null: not on this phone (CH-135). Personal to-dos are in Notes to myself. */
internal fun privateRoute(dms: DmSnapshot, what: String, id: String): String? = if (what == "todo")
    dms.convTodos.entries.firstOrNull { (_, l) -> l.any { it.id == id } }?.let { Routes.convTodo(it.key, id) }
        ?: dms.personalTodos.firstOrNull { it.id == id }?.let { Routes.conversation(dms.notesConv) }
else dms.items.firstOrNull { it.rid == id }?.let { d -> d.root?.let { Routes.dmThread(d.conv, it) } ?: Routes.conversationAt(d.conv, id) }

/** A link into a private conversation, opened: the message or to-do when it is here (also when it comes while this is open), else the same words for everybody. */
@Composable
fun PrivateLinkScreen(what: String, id: String) {
    val nav = LocalNav.current
    val to = privateRoute(LocalDms.current, what, id)
    LaunchedEffect(to) { if (to != null) { nav.back(); nav.go(to) } }
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("private-link")) {
        TopBar("Private conversation", navigation = { BackButton { nav.back() } })
        if (to == null) EmptyState("Not here", text = References.PRIVATE_NOT_HERE, icon = BelfryIcons.Lock)
    }
}
