package sh.belfry.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Reaction
import sh.belfry.core.model.WhoReacted

/**
 * The one row of reaction chips (messages and activity lines; the lead, 2026-11-30: "one component"). A tap toggles
 * mine ([onToggle]); holding a chip opens who reacted on that emoji's tab (MSG-23); ☺+ opens the picker ([onAdd], null:
 * none). [chipTag] tags each chip, so each screen's tests find theirs.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun ReactionChips(
    reactions: List<Reaction>, chipTag: String, onToggle: suspend (Reaction) -> Unit, onAdd: (() -> Unit)?, modifier: Modifier = Modifier,
    /** The button that adds one stands also where nobody reacted yet (Town). */
    always: Boolean = false,
) {
    val c = Belfry.colors
    var held by remember { mutableStateOf<String?>(null) }
    held?.let { e -> WhoReactedSheet(reactions.map { WhoReacted.of(it) }, e, onDismiss = { held = null }) }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (r in reactions) {
            val busy = rememberBusy()
            val mine = r.mine != null
            val shape = RoundedCornerShape(99.dp)
            Row(
                Modifier
                    .clip(shape)
                    .background(if (mine) c.surface2 else c.surface)
                    .border(1.dp, if (mine) c.text else c.line, shape)
                    .combinedClickable(
                        enabled = !busy.busy, role = Role.Button, onClickLabel = "React with ${r.emoji}",
                        onLongClickLabel = "See who reacted", onLongClick = { held = r.emoji },
                    ) { busy.run { onToggle(r) } }
                    .testTag(chipTag)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(r.emoji, fontSize = 14.sp)
                Spacer(Modifier.width(5.dp))
                Text(r.who.size.toString(), fontSize = 13.sp, fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal, color = c.text)
            }
        }
        if ((always || reactions.isNotEmpty()) && onAdd != null) {
            val shape = RoundedCornerShape(99.dp)
            Box(
                Modifier.clip(shape).border(1.dp, c.line, shape).clickable(role = Role.Button, onClickLabel = "Add a reaction", onClick = onAdd).padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(BelfryIcons.SmilePlus, contentDescription = "Add a reaction", tint = c.muted, modifier = Modifier.size(17.dp))
            }
        }
    }
}
