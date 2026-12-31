package sh.belfry.app.ui.people

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.copyText
import sh.belfry.core.crypto.Hex

/** A to-do's comment held (CH-135): Copy text, Copy link. [link]: its address by its id; none while it is still in the outbox ([id] is a local one then). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun commentMenu(id: String, text: String, link: (String) -> String): Modifier {
    val context = LocalContext.current
    var open by remember(id) { mutableStateOf(false) }
    val to = if (Hex.isKey(id)) link(id) else null
    if (text.isEmpty() && to == null) return Modifier
    if (open) BelfrySheet(onDismiss = { open = false }) {
        ActionGroup {
            if (text.isNotEmpty()) ActionRow("Copy text", onClick = { copyText(context, text); open = false }, icon = BelfryIcons.Copy)
            if (to != null) ActionRow("Copy link", onClick = { copyText(context, to); open = false }, icon = BelfryIcons.Link, modifier = Modifier.testTag("comment-copy-link"))
        }
    }
    return Modifier.combinedClickable(onClickLabel = null, onLongClickLabel = "Comment actions", onLongClick = { open = true }, onClick = {})
}
