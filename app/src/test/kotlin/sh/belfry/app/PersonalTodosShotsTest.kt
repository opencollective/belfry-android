package sh.belfry.app

import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.places.MyTodosScreen
import sh.belfry.core.model.Notes

/**
 * Pictures of personal to-dos (CH-102; by hand, `-f shots='*PersonalTodosShots*'`): todos/my-todos-justme (To-dos with a
 * "Just me" row first under On you) and the card in Notes to myself (branding/wide-notes-justme).
 */
class PersonalTodosShotsTest : DemoShots() {
    private fun seed() {
        runBlocking {
            session.sendDm(Notes.conv(session.me), "Passport photos: the booth at the station")
            val id = session.addPersonalTodo("Renew the passport")
            session.commentPersonalTodo(id, "The photo booth at the station takes cards")
        }
        settle()
    }

    @Test fun myTodosJustMe() { seed(); demoShot("personal-todos-justme") { MyTodosScreen() } }

    @Test fun notesCard() { seed(); demoShot("personal-todos-notes-card") { ConversationScreen(Notes.conv(session.me)) } }
}
