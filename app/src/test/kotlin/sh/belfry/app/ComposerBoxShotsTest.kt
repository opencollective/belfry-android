package sh.belfry.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ComposerState
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.Actions

/** Pictures of the boards channels/composer-*, public-line*, actions-waiting*, by hand (`-f shots='*ComposerBoxShots*'`). */
class ComposerBoxShotsTest : DemoShots() {
    private fun write(text: String) {
        compose.onNodeWithTag("composer-field").performClick()
        compose.onNodeWithTag("composer-field").performTextInput(text)
        compose.waitForIdle()
    }

    private fun public(slug: String) {
        runBlocking { session.send(Actions.setWebPage(Demo.HELLO, true, slug, "public")) }
        repeat(200) { if (!world.isPublicChannel(world.group(Demo.HELLO))) { settle(); Thread.sleep(20) } }
    }

    @Test fun empty() = demoShot("box-empty") { ChannelScreen(Demo.GARDEN, onMenu = {}) }
    @Test fun focus() = demoShot("box-focus", act = { write("Can I borrow it from 10? I'll bring it back by noon and leave it by the shed door, the code still works for me from last time") }) { ChannelScreen(Demo.GARDEN, onMenu = {}) }
    @Test fun publicLine() { public("hello"); demoShot("box-public", act = { write("Does anyone have a ladder longer than 6 m?") }) { ChannelScreen(Demo.HELLO, onMenu = {}) } }
    @Test fun publicLong() { public("riverside-commons-front-desk-and-questions"); demoShot("box-public-long", act = { write("Hello") }) { ChannelScreen(Demo.HELLO, onMenu = {}) } }
    @Test fun publicSheet() {
        public("hello")
        demoScreenShot("box-public-sheet", act = {
            write("Hello")
            compose.onNodeWithTag("public-info").performClick()
            compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
        }) { ChannelScreen(Demo.HELLO, onMenu = {}) }
    }
    @Test fun publicThread() {
        public("hello")
        val m = myMessage("Is anyone at the front desk on Friday?", Demo.HELLO)
        demoShot("box-public-thread", act = { write("Leave it by the door, thanks!") }) { ThreadScreen(Demo.HELLO, m.id) }
    }
    @Test fun attach() {
        val composer = ComposerState()
        for (green in listOf(150, 110)) {
            val b = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            Canvas(b).drawColor(Color.rgb(110, green, 80))
            composer.photos.add(Photos.fromBitmap(b, "gutter-$green.jpg"))
        }
        demoShot("box-attach", act = { write("Pictures of the gutter") }) { ChannelScreen(Demo.GARDEN, onMenu = {}, composer = composer) }
    }
    @Test fun waiting() = demoShot("waiting-feed") { ChannelScreen(Demo.WEBSITE, onMenu = {}) }
    @Test fun waitingOpen() = demoShot("waiting-open") { ThreadScreen(Demo.WEBSITE, world.messages(Demo.WEBSITE).last { world.buttons(it).size == 2 }.id) }
    @Test fun waitingSheet() = demoScreenShot("waiting-sheet", act = {
        compose.onNodeWithTag("buttons-who").performClick()
        compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
    }) { ChannelScreen(Demo.REQUESTS, onMenu = {}) }
}
