package sh.belfry.app.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.fold
import sh.belfry.core.model.NewConversation
import sh.belfry.core.dm.DirectMessages
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState

/** Start a conversation: a member (by name or address), a key, or anyone's e-mail address. */
@Composable
fun NewConversationScreen() {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    var to by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val skip = setOfNotNull(world.ctx.groupsKey, world.ctx.bridgeKey, world.ctx.belfryKey)
    val dms = sh.belfry.app.ui.nav.LocalDms.current
    val dir by session.members.directory.collectAsState()
    // the directory refreshed on open (iOS f3b3207); until it answers, what this device knows
    LaunchedEffect(Unit) { try { session.members.refreshDirectory() } catch (e: Exception) { } }
    val lists = NewConversation.lists(world, dms.threads, dir, skip)
    val q = fold(to.trim())
    // Xavier, 2026-12-08: my agents, then the people I wrote with last, then every member (not the first eight)
    val agents = lists.agents.filter { NewConversation.hit(it, q) }
    val recent = if (q.isEmpty()) lists.recent else emptyList()
    val members = lists.members.filter { NewConversation.hit(it, q) }
    // The new screen takes this one's place: back from the conversation goes to the list.
    val open: (String) -> Unit = { conv -> nav.back(); nav.go(Routes.conversation(conv)) }
    val domain = session.community.shownDomain.lowercase()
    // messages/outside-new-message (MSG-95): name@another-domain, a domain or an npub: who it is on Nostr, asked of the
    // belfry (half a second after the last key); name@domain itself still goes on as an e-mail with Next
    val outsideHere = session.outside.here()
    val askable = outsideHere && sh.belfry.core.dm.Outside.looksOutside(q) && !session.community.isOwnDomain(q.substringAfterLast('@'))
    var found by remember { mutableStateOf<Pair<String, Result<sh.belfry.core.net.OutsideLookup>>?>(null) }
    LaunchedEffect(q, askable) {
        if (!askable) { found = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(500)
        found = q to try { Result.success(session.outside.lookup(q)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
    }

    Page("New message") {
        BelfryTextField(
            to, { to = it; error = null }, label = "To", placeholder = if (outsideHere) "A name, an e-mail or a Nostr address" else "A name, name@$domain or an e-mail address", error = error,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
            modifier = Modifier.testTag("new-to"),
            autoFocus = true,
        )
        Spacer(Modifier.height(12.dp))
        BusyButton(
            // name@domain is looked up first (NIP-05): a member anywhere, else an e-mail (iOS 7060d13)
            "Next",
            onClick = {
                var why: String? = null
                val conv = try { session.convFor(to.trim()) } catch (e: ActionException) { null } catch (e: sh.belfry.core.dm.DmException) { why = e.message; null }
                if (conv != null) open(conv) else error = why ?: DirectMessages.NOT_UNDERSTOOD
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = q.isNotEmpty(),
        )
        val f = found?.takeIf { askable && it.first == q }?.second
        f?.getOrNull()?.let { l -> OutsideFound(l) { open((if (l.inside) "n:" else sh.belfry.core.dm.Outside.PREFIX) + l.profile.pubkey) } }
        f?.exceptionOrNull()?.let { e -> Text(e.message ?: sh.belfry.core.dm.Outside.lookupWords(""), fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 12.dp).testTag("new-outside-none")) }
        if (agents.isNotEmpty()) PickList("Your agents", agents, "new-agents", open)
        if (recent.isNotEmpty()) PickList("Recent", recent, "new-recent", open)
        if (members.isNotEmpty()) PickList("Members", members, "new-members", open)

    }
}

@Composable
private fun PickList(title: String, list: List<NewConversation.Pick>, tag: String, open: (String) -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    SectionTitle(title)
    Column(Modifier.testTag(tag)) {
        list.forEach { p ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { open("n:${p.pubkey}") }.padding(vertical = 8.dp).testTag("new-person"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(world.face(p.pubkey), size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    p.line?.let { Text(it, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

/** The person the belfry found for an address (messages/outside-new-message): "On Nostr · their address", or a member here. */
@Composable
private fun OutsideFound(l: sh.belfry.core.net.OutsideLookup, open: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val p = l.profile
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = open).padding(vertical = 8.dp).testTag("new-outside"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (l.inside) Avatar(world.face(p.pubkey), size = 36.dp) else OutsideFace(p.pubkey, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.shown, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = if (l.inside) p.nip05 else sh.belfry.core.dm.Outside.ON_NOSTR + (p.nip05?.let { " · $it" } ?: "")
            line?.let { Text(it, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}
