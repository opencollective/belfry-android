package sh.belfry.app.ui.people

import sh.belfry.app.ui.kit.onTapThrough
import sh.belfry.app.ui.kit.OnePulled
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.chat.MenuRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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

/** One line of an open to-do's menu (CH-116). WORK runs with the menu locked; GO (a new screen) instead runs at once. */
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
 * An open to-do's top bar (CH-116, CH-130): ‹, "To-do: <beginning of the title>" over WHO · AFTER (when it is due · where it is; no
 * face: the tick is the only disc on the screen), ⌄ on the right: the menu under the bar with every action, as on the other screens (Xavier, 29 Dec 2026). Short of room, the title is cut, then WHO,
 * last AFTER. WHO is dimmed while a change of who is on its way (CH-115). Tags `<tag>-sub` / `<tag>-sub-pending` / `<tag>-after`.
 */
@Composable
fun ColumnScope.TodoTopBar(
    title: String, who: String, after: String, pending: Boolean, items: List<TodoMenuItem>, onBack: () -> Unit,
    tag: String, menuTag: String, onFailed: (Throwable) -> Unit,
    /** WHO in less room: "Everybody" for "Everybody · 2 of 4 done" (the count goes first). */
    whoShort: String? = null,
    /** The rest of the screen: the menu slides down over it. */
    content: @Composable () -> Unit,
) {
    val keyboard = androidx.compose.ui.platform.LocalFocusManager.current
    val c = Belfry.colors
    var open by remember { mutableStateOf(false) }
    val busy = rememberBusy()
    Row(
        Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
        Column(Modifier.weight(1f).onTapThrough { if (items.isNotEmpty()) open = !open }.padding(start = 4.dp, top = 6.dp, bottom = 6.dp).testTag(tag)) {
            Text(
                TodoWho.topTitle(sh.belfry.app.ui.kit.shownLine(title)), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }.testTag("$tag-title"),
            )
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val style = androidx.compose.material3.LocalTextStyle.current.copy(fontSize = 13.sp)
            androidx.compose.foundation.layout.BoxWithConstraints { val room = constraints.maxWidth
            val shown = if (whoShort == null || remember(who, after, room, style) { measurer.measure("$who · $after", style, softWrap = false).size.width } <= room) who else whoShort
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    shown, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                        .then(if (pending) Modifier.alpha(0.45f).semantics { stateDescription = "Sending" }.testTag("$tag-sub-pending") else Modifier.testTag("$tag-sub")),
                )
                // at most two thirds of the line, so a long place never pushes the name out
                if (after.isNotEmpty()) Text(" · $after", fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 230.dp).testTag("$tag-after"))
            } }
        }
        if (items.isNotEmpty()) {
            if (busy.busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) }
            else IconAction(if (open) BelfryIcons.ChevronUp else BelfryIcons.ChevronDown, if (open) "Close the menu" else "Open the menu", { open = !open }, Modifier.testTag(menuTag))
        }
    }
    Hairline()
    LaunchedEffect(open) { if (open) keyboard.clearFocus() }
    androidx.activity.compose.BackHandler(enabled = open) { open = false }
    Box(Modifier.weight(1f).fillMaxWidth().onTapThrough { keyboard.clearFocus() }) {
        content()
        OnePulled(open && items.isNotEmpty(), onClose = { open = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (it in items) MenuRow(it.icon, it.label, tag = it.tag, danger = it.danger) {
                    open = false
                    it.go?.invoke()
                    it.work?.let { w -> busy.run(onFailed) { w() } }
                }
            }
        }
    }
}
