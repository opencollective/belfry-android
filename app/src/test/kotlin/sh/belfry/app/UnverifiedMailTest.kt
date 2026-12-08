package sh.belfry.app

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ChatState
import sh.belfry.app.ui.chat.EmailsScreen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.chat.UnverifiedScreen
import sh.belfry.app.ui.chat.UnverifiedText
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.FeedItem

/** CH-96: "Unverified senders" (Inbound e-mail canvas email/unverified-*), in demo mode (#hello: I'm one of its stewards). */
class UnverifiedMailTest : DemoShots() {
    private val hello = Demo.HELLO
    private val prize = "You have won a garden voucher"
    private val account = "Action needed: confirm your account"

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    @Test fun outOfTheFeedAndTheEmails() {
        val mt = world.mailThreads(hello)
        assertEquals(listOf(prize, account), mt.unverified.map { it.subject })
        val inFeed = world.feed(hello).filterIsInstance<FeedItem.MailThread>().map { it.t.subject }
        assertFalse(prize in inFeed || account in inFeed)
        show { EmailsScreen(hello) }
        assertTrue(compose.onAllNodesWithText(prize).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText(account).fetchSemanticsNodes().isEmpty())
    }

    @Test fun theMenuRowWithItsCount() {
        val chat = ChatState(hello).apply { lineOpen = true }
        show { ChannelScreen(hello, onMenu = {}, chat = chat) }
        compose.onNodeWithTag("pd-unverified").performScrollTo()
        compose.onNodeWithTag("pd-unverified").assert(hasText(UnverifiedText.TITLE)).assert(hasText("2"))
        compose.onNodeWithTag("pd-unverified").performClick()
        assertEquals(Routes.channelPlace(hello, ChannelPlaceKey.UNVERIFIED), nav.went.last())
    }

    @Test fun noRowWhereNothingIsUnverified() {
        val chat = ChatState(Demo.GENERAL).apply { lineOpen = true }
        show { ChannelScreen(Demo.GENERAL, onMenu = {}, chat = chat) }
        assertTrue(compose.onAllNodesWithTag("pd-unverified").fetchSemanticsNodes().isEmpty())
    }

    @Test fun theList() {
        show { UnverifiedScreen(hello) }
        compose.onNodeWithText(UnverifiedText.lead("hello", mayDelete = true)).assertExists()
        assertEquals(2, compose.onAllNodesWithTag("unverified-row").fetchSemanticsNodes().size)
        compose.onNodeWithText(account).assertExists()
        compose.onNodeWithText("billing@paypa1-secure.example", substring = true).assertExists()
        compose.onNodeWithText(account).performClick()
        val t = world.mailThreads(hello).unverified.first { it.subject == account }
        assertEquals(Routes.thread(hello, t.id), nav.went.last())
    }

    @Test fun openedNoReplyOnlyDelete() {
        val t = world.mailThreads(hello).unverified.first { it.subject == account }
        show { ThreadScreen(hello, t.id) }
        compose.onNodeWithTag("unverified-thread").assertExists()
        compose.onNodeWithText(UnverifiedText.why("billing@paypa1-secure.example")).assertExists()
        assertTrue(compose.onAllNodesWithTag("reply-all").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("mail-who").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("unverified-delete").performScrollTo().assertExists()
    }

    @Test fun deleteGoesToTheBelfry() {
        started()
        val t = world.mailThreads(hello).unverified.first { it.subject == prize }
        show { ThreadScreen(hello, t.id) }
        compose.onNodeWithTag("unverified-delete").performScrollTo().performClick()
        compose.onNodeWithText(UnverifiedText.askTitle()).assertExists()
        compose.onNodeWithTag("unverified-delete-go").performClick()
        // the demo plays the belfry: its 9005 removes the thread
        compose.waitUntil(10_000) { world.mailThreads(hello).unverified.none { it.id == t.id } }
        assertEquals(listOf(account), world.mailThreads(hello).unverified.map { it.subject })
    }

    @Test fun deleteCallBody() {
        val t = world.mailThreads(hello).unverified.first { it.subject == prize }
        kotlinx.coroutines.runBlocking { session.deleteMailThread(hello, t) }
        val item = world.outboxItems.single { it.path == "/message-delete" }
        val body = Json.parseToJsonElement(item.body!!).jsonObject
        assertEquals(hello, body["channel"]!!.jsonPrimitive.content)
        assertEquals(t.id, body["id"]!!.jsonPrimitive.content)
        assertEquals("true", body["thread"]!!.jsonPrimitive.content)
        assertTrue(body["also"] == null || body["also"]!!.jsonArray.isEmpty())
        assertTrue(session.deletingMail(t.id))
        // gone from the list (and the row's count) at once
        show { UnverifiedScreen(hello) }
        assertEquals(1, compose.onAllNodesWithTag("unverified-row").fetchSemanticsNodes().size)
    }
}
