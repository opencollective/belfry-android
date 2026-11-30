package sh.belfry.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.WhoReacted

/**
 * Who reacted (MSG-23; canvas channels/react-sheet, react-dm-single): opened by holding a reaction
 * chip, on the tab of the emoji held. Several emojis = "Reactions" and a tab per emoji ("👍 · 4");
 * one emoji = just "❤️ · 2". Then one row per person, newest first, me as "You", with when
 * ([WhoReacted.ago]). No Done: a swipe down or back closes it. The selected tab is bold and
 * underlined (e-ink: never colour alone).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhoReactedSheet(sets: List<WhoReacted.Set>, held: String, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val now = LocalSession.current.now()
    var tab by rememberSaveable(held) { mutableIntStateOf(WhoReacted.startIndex(sets, held)) }
    if (sets.isEmpty()) return
    val shown = sets[tab.coerceIn(0, sets.size - 1)]
    BelfrySheet(onDismiss = onDismiss, modifier = Modifier.testTag("who-reacted"), title = if (sets.size > 1) "Reactions" else null) {
        if (sets.size > 1) {
            PrimaryScrollableTabRow(selectedTabIndex = tab.coerceIn(0, sets.size - 1), containerColor = c.bg, contentColor = c.text, edgePadding = 0.dp) {
                sets.forEachIndexed { i, s ->
                    val on = s === shown
                    Tab(
                        selected = on, onClick = { tab = i },
                        text = { Text(s.label, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) },
                        selectedContentColor = c.text, unselectedContentColor = c.muted,
                        modifier = Modifier.testTag("who-tab").semantics { contentDescription = "${s.emoji}, ${s.count}" },
                    )
                }
            }
        } else {
            Text(shown.label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.testTag("who-single"))
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth()) {
            for (p in shown.people) {
                val name = if (p.pubkey == world.me) "You" else world.displayName(p.pubkey)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("who-row"), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(world.face(p.pubkey), size = 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (p.at > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(WhoReacted.ago(p.at, now, world.ctx.zone), fontSize = 13.sp, color = c.muted)
                    }
                }
            }
        }
    }
}
