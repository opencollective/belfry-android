package sh.belfry.app.ui.kit

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A tap anywhere here, also on something that takes it itself (a message, a link: it still does); a scroll is none. For a feed: a tap
 * in it puts the keyboard away (Xavier, 29 Dec 2026). Not around a text field: it would lose the keyboard at its own tap.
 */
@Composable
fun Modifier.onTapThrough(onTap: () -> Unit): Modifier {
    val now by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (waitForUpOrCancellation(PointerEventPass.Initial) != null) now()
        }
    }
}
