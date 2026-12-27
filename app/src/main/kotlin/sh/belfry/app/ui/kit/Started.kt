package sh.belfry.app.ui.kit

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import sh.belfry.core.read.OnShow
import sh.belfry.core.read.PaneShow

/** True while the screen is visible, also while it slides in or out (its lifecycle at least STARTED). */
@Composable
fun rememberStarted(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return state.isAtLeast(Lifecycle.State.STARTED)
}

/** True while the screen stands still with nothing over it and the app is in front (RESUMED): not while it slides, nor while a back gesture only peeks at it. */
@Composable
fun rememberInFront(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return state.isAtLeast(Lifecycle.State.RESUMED)
}

/**
 * True while what this screen shows counts as read ([PaneShow], docs/panes.md rule 11): at once when the person opened it, a
 * second after it was uncovered or the app came back. A covered screen leaves the composition, so what is saved with it says
 * that it was opened before.
 */
@Composable
fun rememberReading(): Boolean {
    val front = rememberInFront()
    var opening by rememberSaveable { mutableStateOf(true) }
    val pane = remember { PaneShow() }
    var reading by remember { mutableStateOf(false) }
    LaunchedEffect(front) {
        // counted from the moment it shows: PaneShow starts from zero whenever it didn't
        reading = pane.look(0, front, opening)
        if (!front) return@LaunchedEffect
        opening = false
        if (!reading) { delay(OnShow.STAY_MS); reading = pane.look(OnShow.STAY_MS, true) }
    }
    return front && reading
}

/** The list's last row is in view. */
@Composable
fun rememberAtEnd(list: LazyListState): State<Boolean> = remember(list) {
    derivedStateOf { list.layoutInfo.let { i -> i.totalItemsCount > 0 && i.visibleItemsInfo.lastOrNull()?.index == i.totalItemsCount - 1 } }
}
