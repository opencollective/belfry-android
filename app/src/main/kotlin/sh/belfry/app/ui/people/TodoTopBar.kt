package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.TodoWho

/** One line of an open to-do's ⋯ (CH-116). WORK runs with the menu locked; GO (a new screen) instead runs at once. */
class TodoMenuItem(
    val label: String, val icon: ImageVector, val tag: String, val danger: Boolean = false,
    val go: (() -> Unit)? = null, val work: (suspend () -> Unit)? = null,
)

/** The ⋯ lines of TodoWho.menu's CHOICES, by their tags (PREFIX + tag), each doing what [act] says. */
fun todoMenuItems(choices: List<TodoWho.Choice>, prefix: String, give: () -> Unit, act: suspend (TodoWho.Choice) -> Unit): List<TodoMenuItem> =
    choices.map { ch ->
        val icon = when (ch) {
            TodoWho.Choice.MARK_DONE -> BelfryIcons.Check
            TodoWho.Choice.GIVE -> BelfryIcons.Users
            TodoWho.Choice.REOPEN -> BelfryIcons.Retry
            TodoWho.Choice.NOBODY -> BelfryIcons.Close
            else -> BelfryIcons.User
        }
        if (ch == TodoWho.Choice.GIVE) TodoMenuItem(ch.label, icon, prefix + ch.tag, go = give)
        else TodoMenuItem(ch.label, icon, prefix + ch.tag, work = { act(ch) })
    }

/**
 * An open to-do's top bar (CH-116; board todo-column/phone-todo): ‹, "To-do: <beginning of the title>" left aligned, ⋯ on the right
 * with every action. Who is on it is NOT here: `TodoWhoLine` under the whole title. Nothing opens from a tap on the title.
 */
@Composable
fun TodoTopBar(
    title: String, items: List<TodoMenuItem>, onBack: () -> Unit,
    tag: String, menuTag: String, onFailed: (Throwable) -> Unit,
) {
    val c = Belfry.colors
    var open by remember { mutableStateOf(false) }
    val busy = rememberBusy()
    Row(
        Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
        Box(Modifier.weight(1f).padding(start = 4.dp).testTag(tag)) {
            Text(
                TodoWho.topTitle(title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }.testTag("$tag-title"),
            )
        }
        if (items.isNotEmpty()) Box {
            IconButton(onClick = { open = true }, enabled = !busy.busy, modifier = Modifier.testTag(menuTag)) {
                if (busy.busy) Spinner(size = 18.dp) else Icon(BelfryIcons.More, contentDescription = "More", tint = c.text)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.bg) {
                for (it in items) DropdownMenuItem(
                    text = { Text(it.label, color = if (it.danger) c.danger else c.text) },
                    onClick = {
                        open = false
                        it.go?.invoke()
                        it.work?.let { w -> busy.run(onFailed) { w() } }
                    },
                    leadingIcon = { Icon(it.icon, null, tint = if (it.danger) c.danger else c.text) },
                    modifier = Modifier.testTag(it.tag),
                )
            }
        }
    }
}

/**
 * Who is on it, under the open to-do's whole title (board todo-column/phone-todo): their face (dashed for nobody) and
 * "Ben Okafor · working on it"; dimmed while a change of who is on its way (CH-115). Tags `<tag>-sub` / `<tag>-sub-pending`.
 */
@Composable
fun TodoWhoLine(
    who: String?, words: String, pending: Boolean, tag: String, under: String? = null, everybody: Boolean = false,
    /** A tap on UNDER (its due date) changes the date: its author only. */
    onUnder: (() -> Unit)? = null, underTag: String = "$tag-place",
) {
    val c = Belfry.colors
    val world = sh.belfry.app.ui.nav.LocalWorld.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = if (pending) Modifier.alpha(0.45f).semantics(mergeDescendants = true) { stateDescription = "Sending" }.testTag("$tag-sub-pending")
                else Modifier.semantics(mergeDescendants = true) {}.testTag("$tag-sub"),
        ) {
            when {
                everybody -> Icon(BelfryIcons.Users, null, tint = c.text, modifier = Modifier.size(20.dp))
                who == null -> DashedFace(20.dp)
                else -> sh.belfry.app.ui.kit.Avatar(who, world.displayName(who), size = 20.dp)
            }
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            Text(words, fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (under != null) Text(
            under, fontSize = 14.sp, color = c.muted,
            modifier = Modifier.padding(top = 2.dp)
                .then(if (onUnder != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Change the due date", onClick = onUnder) else Modifier)
                .testTag(underTag),
        )
    }
}
