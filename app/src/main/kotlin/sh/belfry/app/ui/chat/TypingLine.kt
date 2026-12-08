package sh.belfry.app.ui.chat

import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.kit.RowItem
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace

/** Room left under every feed's last row for the typing line, so it never covers a message (nor moves the feed). */
val TYPING_ROOM = 28.dp

/**
 * boards messages/writing-channel, writing-dm (Messages v32; was canvas v110 messages/typing-*): where
 * the message will appear, under the last one and above the composer, the writers' pictures
 * (overlapping, three at most; none in a person's conversation: [faces] false) and a bubble with three
 * moving dots. The words ("Lina is writing…") are the header's; here they are only spoken. It takes no
 * room of its own: it is drawn over the feed's bottom [TYPING_ROOM], which the feeds always leave
 * empty, so nothing moves or hides. [lastMessageAt] = the created_at of a person's latest message in
 * this place (their message ends their writing).
 */
@Composable
fun TypingLine(place: TypingPlace, faces: Boolean = true, lastMessageAt: (String) -> Long) {
    val session = LocalSession.current
    val world = LocalWorld.current
    val state by session.typing.collectAsState()
    val who = state.who(place, lastMessageAt)
    if (who.isEmpty()) return
    val h = TYPING_ROOM
    Box(
        Modifier
            .fillMaxWidth()
            .layout { m, c ->
                val p = m.measure(c.copy(minHeight = 0, maxHeight = h.roundToPx()))
                layout(p.width, 0) { p.place(0, -p.height) } // no height of its own: over the feed's bottom
            },
    ) {
        TypingRow(who.map { world.face(it) }, faces = faces)
    }
}

/** Who writes in [place] now ([lastMessageAt] as [TypingLine]'s), in the order they started: for a header's line. */
@Composable
fun writersIn(place: TypingPlace?, lastMessageAt: (String) -> Long): List<String> {
    val session = LocalSession.current
    val state by session.typing.collectAsState()
    return if (place == null) emptyList() else state.who(place, lastMessageAt)
}

/** The row itself (also the screenshot tests'): the pictures, then the dots in a bubble; the words are spoken. */
@Composable
fun TypingRow(who: List<Face>, modifier: Modifier = Modifier, faces: Boolean = true) {
    val c = Belfry.colors
    val text = Typing.writing(who.map { it.name }) ?: return
    Row(
        modifier
            .fillMaxWidth()
            .height(TYPING_ROOM)
            .background(c.bg)
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) { contentDescription = text; liveRegion = LiveRegionMode.Polite }
            .testTag("typing-line"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (faces) {
            val shown = who.take(3)
            Box(Modifier.testTag("typing-faces")) {
                // the pictures' initials are not read: the row's words say who
                Box(Modifier.clearAndSetSemantics { }) {
                    shown.forEachIndexed { i, f ->
                        Box(Modifier.padding(start = (i * 15).dp).clip(CircleShape).background(c.bg).padding(1.5.dp)) {
                            Avatar(f, size = 22.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        Box(
            Modifier.height(22.dp).clip(CircleShape).background(c.surface).border(1.dp, c.line, CircleShape).padding(horizontal = 10.dp).testTag("typing-bubble"),
            contentAlignment = Alignment.Center,
        ) { TypingDots(c.muted) }
    }
}

/**
 * A header's second line while someone writes (boards messages/writing-*): in the lead's blue and
 * semi-bold (e-ink: the weight carries it), in place of the counts.
 */
fun writingItems(line: String): List<RowItem> = listOf(RowItem("lead", null, line, line, lead = true))

/** Three dots lit in turn over 1.2 s; still when the system's animations are off (Remove animations). */
@Composable
fun TypingDots(color: Color) {
    val context = LocalContext.current
    val still = remember {
        try { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } catch (e: Exception) { false }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (still) {
            repeat(3) { Box(Modifier.size(5.dp).clip(CircleShape).alpha(0.7f).background(color)) }
        } else {
            val t = rememberInfiniteTransition(label = "typing")
            repeat(3) { i ->
                val a by t.animateFloat(
                    initialValue = 0.35f, targetValue = 0.35f,
                    animationSpec = infiniteRepeatable(
                        keyframes {
                            durationMillis = 1200
                            0.35f at 0
                            0.35f at i * 200
                            1f at i * 200 + 360
                            0.35f at i * 200 + 720
                        },
                        RepeatMode.Restart,
                    ),
                    label = "dot$i",
                )
                Box(Modifier.offset(y = (-2 * (a - 0.35f) / 0.65f).dp).size(5.dp).clip(CircleShape).alpha(a).background(color))
            }
        }
    }
}

/** While on screen, the groups relay sends [groupId]'s typing events. */
@Composable
fun WatchTyping(groupId: String) {
    val session = LocalSession.current
    androidx.compose.runtime.DisposableEffect(session, groupId) {
        val w = session.watchTyping(groupId)
        onDispose { w.close() }
    }
}

/** A channel's line: typing events without `e`; its group's typing events are asked for while it shows. */
@Composable
fun ChannelTyping(groupId: String) {
    val world = LocalWorld.current
    WatchTyping(groupId)
    val messages = world.messages(groupId)
    val last = remember(messages) { HashMap<String, Long>().also { m -> for (x in messages) if (x.at > (m[x.pubkey] ?: 0L)) m[x.pubkey] = x.at } }
    TypingLine(TypingPlace.channel(groupId)) { last[it] ?: 0L }
}

/** Who writes in channel [groupId] (no thread), for its header's line (board messages/writing-channel). */
@Composable
fun channelWriters(groupId: String): List<String> {
    val world = LocalWorld.current
    val messages = world.messages(groupId)
    val last = remember(messages) { HashMap<String, Long>().also { m -> for (x in messages) if (x.at > (m[x.pubkey] ?: 0L)) m[x.pubkey] = x.at } }
    return writersIn(TypingPlace.channel(groupId)) { last[it] ?: 0L }
}
