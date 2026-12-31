package sh.belfry.app

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.core.engine.Demo

/**
 * Pictures of to-dos in a conversation (CH-103; by hand, `-f shots='*ConvTodosShots*'`), against Messages canvas
 * messages/dm-todos-header, -pulled, -add-menu, -add.
 */
class ConvTodosShotsTest : DemoShots() {
    private val conv get() = "n:" + Demo.lena.pubkey

    private fun seed() {
        runBlocking {
            session.sendDm(conv, "Yes. I'll add the tea lights too.")
            session.addConvTodo(conv, "Bring the long ladder", to = session.me)
            session.addConvTodo(conv, "Buy tea lights")
            val p = session.addConvTodo(conv, "Print the poster")
            session.setConvTodoDone(conv, p, true)
        }
        settle()
    }

    @Test fun header() { seed(); demoShot("conv-todos-header") { ConversationScreen(conv) } }

    @Test fun pulled() {
        seed()
        demoShot("conv-menu", act = { compose.onNodeWithTag("bar-menu").performClick() }) { ConversationScreen(conv) }
    }

    private fun addMenu() { compose.onNodeWithTag("bar-menu").performClick(); compose.waitForIdle(); compose.onNodeWithTag("cm-add").performClick(); compose.waitForIdle() }

    @Test fun plusMenu() {
        demoScreenShot("conv-todos-add-menu", act = { addMenu() }) { ConversationScreen(conv) }
    }

    @Test fun newTodo() {
        demoScreenShot("conv-todos-add", act = {
            addMenu()
            compose.onNodeWithTag("dm-plus-todo").performClick()
        }) { ConversationScreen(conv) }
    }
    @Test fun conv_todos_list() { seed(); demoShot("conv-todos-list") { sh.belfry.app.ui.people.ConvPlaceScreen(conv, "todos") } }
    @Test fun conv_photos() { seed(); demoShot("conv-photos", act = { compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodesWithTag("dm-picture", useUnmergedTree = true).fetchSemanticsNodes().size >= 3 } }) { sh.belfry.app.ui.people.ConvPlaceScreen(conv, "photos") } }
    @Test fun conv_files() { seed(); demoShot("conv-files") { sh.belfry.app.ui.people.ConvPlaceScreen(conv, "files") } }
}
