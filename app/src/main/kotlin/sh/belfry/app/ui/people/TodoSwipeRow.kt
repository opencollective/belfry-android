package sh.belfry.app.ui.people

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.TodoEverybody
import sh.belfry.core.model.TodoSwipe
import kotlin.math.roundToInt

/** What a to-do row's swipe to the right can do (CH-112); null on a done row. */
class TodoRowSwipe(
    /** Already on me: Me is skipped (todo-column/swipe-mine). */
    val mine: Boolean,
    /** [TodoSwipe.recent]. */
    val recent: List<String>,
    val onMe: suspend () -> Unit,
    val onGive: suspend (String) -> Unit,
    /** Other…: the Give to screen (todo-column/swipe-other-android). */
    val onOther: () -> Unit,
)

/** CH-112 for a channel's to-do, wherever its row is (a place's To-dos, my To-dos): one swipe. RECENT = [rememberRecentGiven]. */
internal fun channelTodoSwipe(
    session: sh.belfry.core.engine.Session, nav: sh.belfry.app.ui.nav.Nav, me: String, groupId: String,
    id: String, assignee: String?, everybody: Boolean, recent: List<String>,
) = TodoRowSwipe(
    mine = assignee == me,
    recent = recent.filter { it != if (everybody) Actions.EVERYBODY else assignee },
    onMe = { session.send(Actions.assignTask(groupId, id, me, me)) },
    onGive = { pk -> session.send(if (pk == Actions.EVERYBODY) Actions.assignEverybody(groupId, id) else Actions.assignTask(groupId, id, pk, me)) },
    onOther = { nav.go(sh.belfry.app.ui.nav.Routes.todoGive(groupId, id)) },
)

/**
 * A to-do row that swipes to the right (CH-112; todo-column/swipe-me-android, -swipe-people-android): released a little = Me
 * (the accent band says it); pulled further, the row stays open on the recent people's faces and Other…; a tap on one gives
 * it to them. A tap on the row while it is open closes it. The same choices as accessibility
 * actions: CONTENT puts the modifier it gets on its clickable row, the node a screen reader stops on (it never stops on this wrapper).
 */
@Composable
fun TodoSwipeRow(swipe: TodoRowSwipe?, tag: String, on: androidx.compose.ui.graphics.Color = Belfry.colors.surface, content: @Composable (Modifier) -> Unit) {
    if (swipe == null) { content(Modifier); return }
    val c = Belfry.colors
    val world = LocalWorld.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // per to-do: a row that takes another's place in the list never opens on that one's faces
    val offset = remember(tag) { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    var open by remember(tag) { mutableStateOf(false) }
    val busy = rememberBusy()
    val faceW = with(density) { 60.dp.toPx() }
    val openPx = ((swipe.recent.size + 1) * faceW + with(density) { 16.dp.toPx() }).coerceAtMost(width * 0.92f)
    val level = if (open) TodoSwipe.Level.PEOPLE else TodoSwipe.level(offset.value, width.toFloat(), swipe.mine)
    fun close() { open = false; scope.launch { offset.animateTo(0f) } }
    fun give(pk: String) { close(); busy.run { swipe.onGive(pk) } }
    val actions = buildList {
        if (!swipe.mine) add(CustomAccessibilityAction("Assign to me") { busy.run { swipe.onMe() }; true })
        for (pk in swipe.recent) add(CustomAccessibilityAction("Give to " + if (pk == Actions.EVERYBODY) "everybody" else world.displayName(pk)) { busy.run { swipe.onGive(pk) }; true })
        add(CustomAccessibilityAction("Give to someone else") { swipe.onOther(); true })
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { width = it.width }.testTag("todo-swipe-$tag")) {
        // behind the row: Me on the accent, or the recent faces and Other…
        if (offset.value > 0f) Row(
            Modifier.matchParentSize().background(if (level == TodoSwipe.Level.ME) c.accent else c.surface2).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (level == TodoSwipe.Level.PEOPLE) {
                for (pk in swipe.recent) Column(
                    Modifier.width(60.dp).fillMaxHeight().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .clickable(enabled = open && !busy.busy) { give(pk) }.testTag("todo-swipe-give-" + if (pk == Actions.EVERYBODY) "everybody" else pk.take(8)),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    if (pk == Actions.EVERYBODY) EverybodyFace(28.dp)
                    else Avatar(pk, world.displayName(pk), picture = world.profiles[pk]?.picture, size = 28.dp)
                    Text(if (pk == Actions.EVERYBODY) TodoEverybody.EVERYBODY else world.shortName(pk), fontSize = 11.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(
                    Modifier.width(60.dp).fillMaxHeight().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .clickable(enabled = open) { close(); swipe.onOther() }.testTag("todo-swipe-other"),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) {
                        Text("…", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.text)
                    }
                    Text(TodoSwipe.OTHER, fontSize = 11.sp, color = c.text, maxLines = 1)
                }
            } else {
                Spacer(Modifier.width(8.dp))
                Text(TodoSwipe.ME, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (level == TodoSwipe.Level.ME) c.onAccent else c.muted)
            }
        }
        Box(
            Modifier.fillMaxWidth().offset { IntOffset(offset.value.roundToInt(), 0) }.background(on)
                .draggable(
                    rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(0f, width.toFloat())) } },
                    Orientation.Horizontal, enabled = !busy.busy,
                    onDragStopped = {
                        when (TodoSwipe.level(offset.value, width.toFloat(), swipe.mine)) {
                            TodoSwipe.Level.ME -> { open = false; offset.animateTo(0f); busy.run { swipe.onMe() } }
                            TodoSwipe.Level.PEOPLE -> { open = true; offset.animateTo(openPx) }
                            TodoSwipe.Level.NONE -> { open = false; offset.animateTo(0f) }
                        }
                    },
                ),
        ) {
            content(Modifier.semantics { customActions = actions })
            // open on the faces: a tap on the row closes it (never opens the to-do by accident)
            if (open) Box(Modifier.matchParentSize().clickable { close() }.testTag("todo-swipe-close"))
        }
    }
}
