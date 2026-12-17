package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.core.engine.Demo

/**
 * Pictures of the one To-dos component (CH-105; by hand, `-f shots='*TodoColumnShots*'`), against the To-dos column canvas
 * todo-column/many.
 */
class TodoColumnShotsTest : DemoShots() {
    private val tomas get() = Demo.tomas.pubkey

    @Test fun add() = demoShot("todo-column-add", act = { compose.onNodeWithTag("todos-new").performClick() }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    @Test fun channel() = demoShot("todo-column-channel") { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }
}
