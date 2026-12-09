@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package sh.belfry.app.ui.kit

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.MailSwipe
import kotlin.math.roundToInt

/** One thing a [SwipeRow] does: its word and icon (shown under the row and in the long-press menu), its colour once chosen. */
class SwipeAct(
    val id: String,
    val word: String,
    val icon: ImageVector,
    val tint: Color,
    /** The row slides out toward where it was pushed (Delete): whoever draws the list leaves it out once it is on its way. */
    val leaves: Boolean = false,
    /** In the long-press menu and for accessibility, when the short swipe word isn't enough ("Assign to me" for "Me"). */
    val label: String = word,
    val run: suspend () -> Unit,
)

/**
 * A list row that swipes sideways like the iPhone's (iOS `SwipeRow`, MailSwipe.swift): one or two stages per side, chosen
 * by how far it went when the finger lifts ([MailSwipe.chosen]; 80 dp, then 190 dp). Under the row: the word and icon of
 * what letting go would do, grey until a stage is reached, then its colour (words first, colour second: e-ink). A haptic
 * tick at each stage. A long press opens every action as a menu and each is an accessibility action, so nothing depends
 * on the gesture (TalkBack, e-ink). A tap is [onOpen]. While an action runs the row is locked and [content] gets `busy`.
 * Tags: [tag] on the row, `<tag>-word` under it, `<tag>-<id>` on each menu item.
 */
@Composable
fun SwipeRow(
    leading: List<SwipeAct>,
    trailing: List<SwipeAct>,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    openLabel: String = "Open",
    tag: String = "swipe-row",
    onError: (Throwable) -> Unit = {},
    content: @Composable (busy: Boolean) -> Unit,
) {
    val c = Belfry.colors
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val busy = rememberBusy()
    val first = with(density) { MailSwipe.FIRST_DP.dp.toPx() }
    val second = with(density) { MailSwipe.SECOND_DP.dp.toPx() }
    var width by remember { mutableFloatStateOf(with(density) { 360.dp.toPx() }) }
    var dx by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val on = !busy.busy
    val all = leading + trailing
    val back: () -> Unit = { scope.launch { animate(dx, 0f) { v, _ -> dx = v } } }
    val act: (SwipeAct) -> Unit = { a ->
        if (a.leaves) {
            // it goes at once (no question, Xavier 2026-12-08) and slides out meanwhile; back if it could not be queued
            scope.launch { animate(dx, if (dx > 0f) width else -width) { v, _ -> dx = v } }
            busy.run({ back(); onError(it) }) { a.run() }
        } else {
            back()
            busy.run(onError) { a.run() }
        }
    }
    val drag = rememberDraggableState { delta ->
        val before = MailSwipe.stage(dx, first, second, leading, trailing)
        val min = if (trailing.isEmpty()) 0f else -width
        val max = if (leading.isEmpty()) 0f else width
        dx = (dx + delta).coerceIn(min, max)
        if (MailSwipe.stage(dx, first, second, leading, trailing).let { it != before && it > 0 }) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    Box(
        modifier.fillMaxWidth().onSizeChanged { if (it.width > 0) width = it.width.toFloat() }.testTag(tag).semantics {
            if (on && all.isNotEmpty()) customActions = all.map { a -> CustomAccessibilityAction(a.label) { act(a); true } }
        },
    ) {
        if (dx != 0f) {
            val toEnd = dx > 0f
            val chosen = MailSwipe.chosen(dx, first, second, leading, trailing)
            val shown = chosen ?: (if (toEnd) leading else trailing).firstOrNull()
            if (shown != null) {
                val ink = if (chosen != null) Color.White else c.text
                Row(
                    Modifier.matchParentSize().background(chosen?.tint ?: c.surface2).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (toEnd) Arrangement.Start else Arrangement.End,
                ) {
                    Icon(shown.icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    // one line always: a narrow strip cuts the word, never wraps it (as iOS)
                    Text(
                        shown.word, fontSize = 15.sp, fontWeight = if (chosen != null) FontWeight.SemiBold else FontWeight.Normal, color = ink,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, modifier = Modifier.testTag("$tag-word"),
                    )
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().offset { IntOffset(dx.roundToInt(), 0) }.background(c.bg)
                .draggable(
                    drag, Orientation.Horizontal, enabled = on && all.isNotEmpty(), reverseDirection = rtl,
                    onDragStopped = {
                        val a = MailSwipe.chosen(dx, first, second, leading, trailing)
                        if (a != null) act(a) else back()
                    },
                )
                .combinedClickable(
                    onClickLabel = openLabel, onClick = onOpen,
                    onLongClickLabel = all.joinToString(", ") { it.label }.ifEmpty { null },
                    onLongClick = if (on && all.isNotEmpty()) ({ menu = true }) else null,
                ),
        ) {
            content(busy.busy)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.bg) {
                for (a in all) DropdownMenuItem(
                    text = { Text(a.label) }, onClick = { menu = false; act(a) },
                    leadingIcon = { Icon(a.icon, null) }, modifier = Modifier.testTag("$tag-${a.id}"),
                )
            }
        }
    }
}
