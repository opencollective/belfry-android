package sh.belfry.app

import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Test
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.setExpenses

/** The round plus' cards frame by frame (UI-141, UI-142, UI-143), above the room a keyboard takes. By hand: -f shots='*PlusCardsShotsTest*'. */
class PlusCardsShotsTest : TwoCommunities() {
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun show(p: Place) {
        kotlinx.coroutines.runBlocking { session.setExpenses(Demo.POD_OPEN, "everyone", "eur") }
        repeat(20) { settle(); Thread.sleep(25) }
        val shell = ShellState().also { it.place = p }; val c = PlaceChoices(null)
        compose.setContent { BelfryTheme { InBoth { PanesScreen(shell, c) } } }
        compose.waitForIdle()
        tap("plus")
    }
    /** No keyboard is there in these tests: each window is told of one. */
    private fun keyboard(high: Int) {
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().forEach { n ->
            val v = (n.root as ViewRootForTest).view
            compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(v, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, high)).setVisible(WindowInsetsCompat.Type.ime(), high > 0).build()) }
        }
        compose.waitForIdle()
    }
    private fun film(name: String, tag: String, frames: Int) {
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(tag).performClick()
        repeat(frames) { i -> compose.mainClock.advanceTimeByFrame(); if (i % 2 == 0) captureScreenRoboImage("${Shots.DIR}/$name-${(i / 2).toString().padStart(2, '0')}.png") }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test fun switching() {
        show(Place.HOME); keyboard(700)
        var n = 0
        for (k in listOf("event", "expense", "message", "todo")) { film("cards-${n}a-spread", "plus-kind", 20); film("cards-${n}b-$k", "plus-kind-$k", 24); n++ }
    }
    @Test fun turning() {
        show(Place.CALENDAR); tap("plus-by-hand")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("plus-text"))).performTextInput("Garden day"); compose.waitForIdle()
        film("turn-0", "plus-settings", 40)
        film("turn-1", "plus-flip-back", 40)
    }
    @Test fun hour() {
        show(Place.CALENDAR); tap("plus-by-hand"); tap("plus-settings")
        captureScreenRoboImage("${Shots.DIR}/event-back.png")
        tap("plus-settings-done"); tap("plus-time")
        captureScreenRoboImage("${Shots.DIR}/hour-event.png")
    }
}
