package sh.belfry.app

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.places.MyTodosScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.Notes
import sh.belfry.core.model.PersonalTodos

/**
 * Personal to-dos (CH-102; boards todos/my-todos-justme, branding/wide-today-justme, wide-notes-justme): a "Just me"
 * to-do lives in Notes to myself, shows first under "On you" with "Just me" where the channel goes, and as a card in
 * Notes; the new to-do sheet offers Just me first and chooses it.
 */
class PersonalTodosTest : DemoShots() {
    private fun dms() = session.dms.value
    private fun shows(text: String) =
        assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())

    private fun add(title: String): String = runBlocking { session.addPersonalTodo(title) }.also { settle() }

    @Test fun onYouWithJustMe() {
        val id = add("Renew the passport")
        compose.setContent { BelfryTheme { InDemo { MyTodosScreen() } } }
        compose.onNodeWithTag("personal-row-$id").assertExists()
        shows("Renew the passport")
        shows(PersonalTodos.JUST_ME)
        // the ring ticks it off: kept as done, and (CH-104) under "Done today" until midnight
        compose.onNodeWithTag("personal-tick-$id").performClick()
        compose.waitUntil(10_000) { settle(); dms().personalTodos.single { it.id == id }.done }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(sh.belfry.core.model.DoneToday.TITLE).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("personal-row-$id").assertExists()
    }

    @Test fun aCardInNotes() {
        val id = add("Renew the passport")
        runBlocking { session.commentPersonalTodo(id, "The photo booth at the station takes cards") }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(Notes.conv(session.me)) } } }
        compose.onNodeWithTag("personal-card-$id").assertExists()
        shows(PersonalTodos.CARD_LINE)
        shows("The photo booth at the station takes cards")
    }

}
