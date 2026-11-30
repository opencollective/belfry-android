@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package sh.belfry.app.ui.kit

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.matchParentSize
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.theme.Belfry
import kotlin.math.roundToInt

/** How far a list row is pulled toward the end: nothing, far enough for "me", far enough for the people list. */
enum class AssignPull { NONE, ME, ELSE }

/** The pull past [meAt] (dp) gives "me", past [elseAt] the people list. Pure, for tests. */
fun assignPull(dx: Float, meAt: Float, elseAt: Float): AssignPull = when {
    dx >= elseAt -> AssignPull.ELSE
    dx >= meAt -> AssignPull.ME
    else -> AssignPull.NONE
}

/**
 * A list row that assigns like a to-do (canvas one-shape/mail-assign-swipe-me, -swipe-else), in
 * Android's idiom: drag the row toward the end — a little shows "Me" (let go: it is on me, in one
 * gesture), further shows "Someone else…" (let go: [onElse] opens the people list). A long press
 * opens the same two choices as a menu, and both are accessibility actions, so nothing depends on
 * the gesture (e-ink, TalkBack). A tap is [onOpen]. While [onMe] runs the row is locked and
 * [content] gets `assigning = true` to say so in words.
 */
@Composable
fun AssignSwipeRow(
    enabled: Boolean,
    onOpen: () -> Unit,
    onMe: suspend () -> Unit,
    onElse: () -> Unit,
    modifier: Modifier = Modifier,
    meWord: String = "Me",
    elseWord: String = "Someone else…",
    menuMe: String = "Assign to me",
    menuElse: String = "Assign to…",
    openLabel: String = "Open",
    tag: String = "assign-swipe",
    onError: (Throwable) -> Unit = {},
    content: @Composable (assigning: Boolean) -> Unit,
) {
    val c = Belfry.colors
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val busy = rememberBusy()
    val meAt = with(density) { 72.dp.toPx() }
    val elseAt = with(density) { 168.dp.toPx() }
    val maxAt = with(density) { 220.dp.toPx() }
    var dx by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val pull = assignPull(dx, meAt, elseAt)
    val on = enabled && !busy.busy
    val me: () -> Unit = { busy.run(onError) { onMe() } }

    val drag = rememberDraggableState { delta ->
        val before = assignPull(dx, meAt, elseAt)
        dx = (dx + delta).coerceIn(0f, maxAt)
        if (assignPull(dx, meAt, elseAt) != before) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    Box(
        modifier.fillMaxWidth().testTag(tag).semantics {
            if (on) customActions = listOf(
                CustomAccessibilityAction(menuMe) { me(); true },
                CustomAccessibilityAction(menuElse) { onElse(); true },
            )
        },
    ) {
        // behind the row: the word the pull would do (words first, colour second)
        if (dx > 0f) {
            Row(
                Modifier.matchParentSize().background(if (pull == AssignPull.NONE) c.surface else c.surface2).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (pull == AssignPull.ELSE) BelfryIcons.Users else BelfryIcons.User, contentDescription = null, tint = c.text, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (pull == AssignPull.ELSE) elseWord else meWord, fontSize = 15.sp,
                    fontWeight = if (pull == AssignPull.NONE) FontWeight.Normal else FontWeight.SemiBold, color = c.text,
                    modifier = Modifier.testTag("$tag-word"),
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().offset { IntOffset(dx.roundToInt(), 0) }.background(c.bg)
                .draggable(
                    drag, Orientation.Horizontal, enabled = on, reverseDirection = rtl,
                    onDragStopped = {
                        when (assignPull(dx, meAt, elseAt)) {
                            AssignPull.ELSE -> onElse()
                            AssignPull.ME -> me()
                            AssignPull.NONE -> {}
                        }
                        scope.launch { animate(dx, 0f) { v, _ -> dx = v } }
                    },
                )
                .combinedClickable(onClickLabel = openLabel, onClick = onOpen, onLongClickLabel = menuMe + ", " + menuElse, onLongClick = if (on) ({ menu = true }) else null),
        ) {
            content(busy.busy)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.bg) {
                DropdownMenuItem(text = { Text(menuMe) }, onClick = { menu = false; me() }, leadingIcon = { Icon(BelfryIcons.User, null) }, modifier = Modifier.testTag("$tag-me"))
                DropdownMenuItem(text = { Text(menuElse) }, onClick = { menu = false; onElse() }, leadingIcon = { Icon(BelfryIcons.Users, null) }, modifier = Modifier.testTag("$tag-else"))
            }
        }
    }
}
