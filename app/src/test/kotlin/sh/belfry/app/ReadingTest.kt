package sh.belfry.app

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import sh.belfry.app.ui.kit.rememberAtEnd
import sh.belfry.app.ui.kit.rememberReading

/** When a screen counts as read (docs/panes.md rule 11), with its lifecycle as the navigation moves it. */
@RunWith(RobolectricTestRunner::class)
class ReadingTest {
    @get:Rule val compose = createComposeRule()

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val owner = Owner().apply { registry.currentState = Lifecycle.State.STARTED }
    private var here by mutableStateOf(true)
    private var reads = false
    private var gone = 0

    private fun to(s: Lifecycle.State) { compose.runOnIdle { owner.registry.currentState = s }; frames() }
    /** What was changed is seen first: a clock moved before that draws the old state. */
    private fun frames(ms: Long = 100) { compose.waitForIdle(); compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val kept = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (here) kept.SaveableStateProvider("screen") {
                    reads = rememberReading()
                    DisposableEffect(Unit) { onDispose { gone++ } }
                }
            }
        }
        frames()
    }

    @Test
    fun openedReadsAtOnceAndTheAppBackInFrontASecondLater() {
        show()
        assertEquals("still sliding in", false, reads)
        to(Lifecycle.State.RESUMED)
        assertEquals("opened", true, reads)
        to(Lifecycle.State.CREATED)
        assertEquals("the app is away", false, reads)
        to(Lifecycle.State.RESUMED)
        frames(700)
        assertEquals("back, not yet a second", false, reads)
        to(Lifecycle.State.STARTED)
        to(Lifecycle.State.RESUMED)
        frames(700)
        assertEquals("from zero again", false, reads)
        frames(500)
        assertEquals("a whole second", true, reads)
    }

    @Test
    fun uncoveredReadsASecondLater() {
        show()
        to(Lifecycle.State.RESUMED)
        assertEquals("opened", true, reads)
        // another screen over it: it leaves the composition, and comes back when that one closes
        compose.runOnIdle { here = false; reads = false }
        frames()
        assertEquals("it left the composition", 1, gone)
        compose.runOnIdle { here = true }
        frames(700)
        assertEquals("uncovered, not yet a second", false, reads)
        frames(600)
        assertEquals("a whole second", true, reads)
    }

    @Test
    fun atItsEndOnlyWithTheLastRowInView() {
        val list = LazyListState()
        var end = false
        compose.setContent {
            LazyColumn(Modifier.height(200.dp), state = list) { items((1..50).toList()) { Text("row $it", Modifier.height(40.dp)) } }
            end = rememberAtEnd(list).value
        }
        compose.waitForIdle()
        assertEquals("at the top", false, end)
        compose.runOnIdle { runBlocking { list.scrollToItem(50) } }
        compose.waitForIdle()
        assertEquals("at the bottom", true, end)
    }
}
