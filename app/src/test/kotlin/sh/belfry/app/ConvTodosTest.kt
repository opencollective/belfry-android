package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onRoot
import sh.belfry.app.ui.people.ConvTodoScreen
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.ConvTodosColumn
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.ConvTodoText

/**
 * To-dos in a people conversation (CH-103; Messages canvas messages/dm-todos-*): the header's line, the list it opens, a
 * new one from the ＋ sheet (assigned with the segments), assigning, done, and the feed's card and lines.
 */
class ConvTodosTest : DemoShots() {
    private val conv get() = "n:" + Demo.lena.pubkey
    private fun dms() = session.dms.value
    private fun shows(text: String) =
        assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())

    /** Xavier 2026-12-17: the to-dos sit after the lock on the name line, so the header is two lines, not three. */
    @Test fun theToDosAreOnTheSecondLine() {
        runBlocking { session.addConvTodo(conv, "Bring the long ladder", to = session.me) }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(conv) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("row-item-conv-todos", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val todos = compose.onNodeWithTag("row-item-conv-todos", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val name = compose.onAllNodesWithText(world.displayName(Demo.lena.pubkey).substringBefore(' '), substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .first { it.boundsInRoot.top < todos.bottom + 200 }.boundsInRoot
        assertTrue("the to-dos ($todos) are under the name ($name)", todos.top >= name.bottom - 1f)
        assertTrue("where the line begins", todos.left <= name.left + 40)
    }

    /** Xavier, 29 Dec 2026: in a conversation with an agent there is no face to tap, so its list shows what it has taken. */
    @Test fun anAgentsListShowsWhatItHasTaken() {
        runBlocking { session.addConvTodo(conv, "Answer the messages", to = Demo.lena.pubkey) }
        settle()
        compose.setContent { BelfryTheme { InDemo {
            ConvTodosColumn(sh.belfry.app.ui.nav.LocalDms.current.convTodos[conv].orEmpty(), listOf(session.me, Demo.lena.pubkey), agent = true, onOpen = {})
        } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Answer the messages", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithTag("conv-todos-nobody-empty").fetchSemanticsNodes().isEmpty())
    }

    @Test fun theHeaderLineOpensTheMenu() {
        runBlocking { session.addConvTodo(conv, "Bring the long ladder", to = session.me) }
        runBlocking { session.addConvTodo(conv, "Buy tea lights") }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(conv) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("To-dos: 2 open, 1 on you").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("To-dos: 2 open, 1 on you").performClick()
        compose.onNodeWithTag("cm-todos").performClick()
        assertEquals(sh.belfry.app.ui.nav.Routes.convPlace(conv, "todos"), nav.went.last())
    }

    @Test fun theListOfAConversation() {
        val id = runBlocking { session.addConvTodo(conv, "Bring the long ladder", to = session.me) }
        runBlocking { session.addConvTodo(conv, "Buy tea lights") }
        settle()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.ConvPlaceScreen(conv, "todos") } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-todos-composer").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conv-todos-sheet").assertExists()
        // CH-110: Nobody picked when the list opens: only the one nobody took
        shows("Nobody yet")
        assertTrue("mine is hidden", compose.onAllNodesWithTag("conv-todo-row-$id").fetchSemanticsNodes().isEmpty())
        // Xavier 2026-12-17: no "Add a to-do…" row pulled down; the composer's ＋ › To-do makes one
        assertTrue("no add row", compose.onAllNodesWithText("Add a to-do", substring = true).fetchSemanticsNodes().isEmpty())
        // CH-110: no "Showing … · Show all" bar; tapping the picked face again shows everything
        shows("0/1")
        assertTrue("no Show all", compose.onAllNodesWithText("Show all").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("conv-todos-face-nobody").performClick()
        compose.onNodeWithTag("conv-todo-row-$id").assertExists()
        // a row opens the to-do screen (todos/todo-screen), not a sheet
        compose.onNodeWithTag("conv-todo-row-$id").performClick()
        assertEquals(sh.belfry.app.ui.nav.Routes.convTodo(conv, id), nav.went.last())
    }

    private fun addMenu() { compose.onNodeWithTag("bar-menu").performClick(); compose.waitForIdle(); compose.onNodeWithTag("cm-add").performClick(); compose.waitForIdle() }

    @Test fun aNewOneFromThePlusSheet() {
        compose.setContent { BelfryTheme { InDemo { ConversationScreen(conv) } } }
        addMenu()
        compose.onNodeWithTag("dm-plus-todo").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("conv-todo-title"))).performTextInput("Book the hall")
        compose.onNodeWithTag("conv-todo-who-" + Demo.lena.pubkey.take(8)).performClick()
        compose.onNodeWithTag("conv-todo-add").performClick()
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv].orEmpty().any { it.title == "Book the hall" && it.assignee == Demo.lena.pubkey } }
        val t = dms().convTodos[conv]!!.single()
        assertEquals("never a message", 0, dms().thread(conv).count { it.text.contains("Book the hall") })
        // my own new to-do is a line in the feed
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-todo-line-" + t.id.take(8) + "-made").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun assignAndMarkDone() {
        val id = runBlocking { session.addConvTodo(conv, "Print the poster") }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConvTodoScreen(conv, id) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-todo-overflow").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conv-todo-overflow").performClick()
        compose.onNodeWithTag("conv-who-to_me").performClick()
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().assignee == session.me }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-who-to_me").fetchSemanticsNodes().isEmpty() }
        // the ring is the tick
        compose.onNodeWithTag("conv-todo-done").performClick()
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().done }
        // CH-113: one feed, the steps by time
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-todo-step-done").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conv-todo-step-made").assertExists()
        compose.onNodeWithTag("conv-todo-step-claim").assertExists()
    }

    /** CH-113: a comment sits among the steps by time; ⋯ Delete on my own to-do. */
    @Test fun oneFeedAndDelete() {
        val id = runBlocking { session.addConvTodo(conv, "Water the plants") }
        settle()
        runBlocking { session.commentConvTodo(conv, id, "Twice a week", emptyList()) }
        settle()
        runBlocking { session.setConvTodoDone(conv, id, true) }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConvTodoScreen(conv, id) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-todo-step-done").fetchSemanticsNodes().isNotEmpty() }
        // all in the one feed (their order by time: core ConvTodoFeedTest; here they may share a second)
        for (tag in listOf("conv-todo-step-made", "conv-todo-comment-row", "conv-todo-step-done"))
            compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("conv-todo-feed")), useUnmergedTree = true).assertExists()
        shows("Twice a week")
        // CH-135: a comment held has its link; it holds the two ids, nobody's key
        compose.onNodeWithTag("conv-todo-comment-row").performTouchInput { longClick() }
        compose.onNodeWithTag("comment-copy-link").performClick()
        compose.waitForIdle()
        val clip = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        val said = dms().convTodos[conv]!!.single { it.id == id }.comments.single().id
        assertEquals(session.community.dmTodoLink(id, said), clip)
        compose.onNodeWithTag("conv-todo-overflow").performClick()
        compose.onNodeWithTag("conv-todo-delete").performClick()
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv].orEmpty().none { it.id == id } }
    }

    /** CH-116: "To-do: <title>" over who · how far; ⋯ assigns to me, then (mine) starts working and puts it back to Nobody. */
    @Test fun theTopBarsChoices() {
        val id = runBlocking { session.addConvTodo(conv, "Sweep the hall") }
        settle()
        compose.setContent { BelfryTheme { InDemo { ConvTodoScreen(conv, id) } } }
        fun choose(tag: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-who-give").fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithTag("conv-todo-overflow").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("conv-todo-overflow").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("conv-who-$tag").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("conv-who-$tag").performClick()
        }
        shows("To-do: Sweep the hall")
        shows(sh.belfry.core.model.TodoWho.NOBODY_YET)
        choose("to_me")
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().assignee == session.me }
        // taken by me = on it already: Stop, then Start again
        choose("stop")
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().history.any { it.what == "idle" } }
        choose("start")
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().history.any { it.what == "working" } }
        choose("nobody")
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single().assignee == null }
    }

    /** CH-111: a conversation's to-do with only a file is titled with its name; the file is sealed on it; a comment can carry one too. */
    @Test fun filesOnAConversationsToDo() {
        started()
        val pdf = sh.belfry.core.engine.NewAttachment("quote.pdf", "application/pdf", ByteArray(2000) { it.toByte() })
        runBlocking { session.addConvTodo(conv, "", files = listOf(pdf)) }
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv].orEmpty().any { it.title == "quote.pdf" && !it.pending } }
        val t = dms().convTodos[conv]!!.single { it.title == "quote.pdf" }
        assertEquals(1, t.media.size)
        assertTrue("sealed", t.media[0].sealed != null)
        runBlocking { session.commentConvTodo(conv, t.id, "", listOf(pdf)) }
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv]!!.single { it.id == t.id }.comments.any { it.media.size == 1 && !it.pending } }
        compose.setContent { BelfryTheme { InDemo { ConvTodoScreen(conv, t.id) } } }
        compose.onNodeWithTag("conv-todo-media").assertExists()
        compose.onNodeWithTag("conv-todo-comment").assertExists()
    }

    /** UI-72: with files, it shows at once from the outbox (its file from this device); Discard drops it and its file. */
    @Test fun aToDoWithFilesShowsAtOnceAndDiscards() {
        val pdf = sh.belfry.core.engine.NewAttachment("quote.pdf", "application/pdf", ByteArray(2000) { it.toByte() })
        val local = runBlocking { session.addConvTodo(conv, "Sign the lease", files = listOf(pdf)) }
        // addConvTodo returns once its pending row is published: it must be there now, or (sent meanwhile) followed by its real id
        fun why() = "outbox: " + session.store.outbox().map { it.localId + "/" + it.kind + "/signed=" + (it.signed != null) } +
            "; sentAs: " + session.sentAs(local) + "; to-dos: " + dms().convTodos[conv].orEmpty().map { it.id.take(8) + "/" + it.title + "/pending=" + it.pending }
        try { compose.waitUntil(5_000) { dms().convTodos[conv].orEmpty().any { it.id == local || it.id == session.sentAs(local) } } }
        catch (e: androidx.compose.ui.test.ComposeTimeoutException) { throw AssertionError("the to-do never showed: " + why(), e) }
        val t = dms().convTodos[conv].orEmpty().firstOrNull { it.id == local }
            ?: return assertEquals("sent before it was looked at: " + why(), 1, dms().convTodos[conv].orEmpty().single { it.id == session.sentAs(local) }.media.size)
        assertTrue("pending", t.pending)
        assertEquals("Sign the lease", t.title)
        assertEquals(1, t.media.size)
        runBlocking { session.discard(local) }
        compose.waitUntil(10_000) { dms().convTodos[conv].orEmpty().none { it.id == local } }
        assertTrue("its item is gone", session.store.outbox().none { it.localId == local })
    }

    /** A screen opened on the pending to-do shows its files, and follows it once it is sent. */
    @Test fun thePendingToDosScreenFollowsIt() {
        started()
        val pdf = sh.belfry.core.engine.NewAttachment("quote.pdf", "application/pdf", ByteArray(2000) { it.toByte() })
        val local = runBlocking { session.addConvTodo(conv, "Sign the lease", files = listOf(pdf)) }
        compose.setContent { BelfryTheme { InDemo { ConvTodoScreen(conv, local) } } }
        compose.onNodeWithTag("conv-todo-media").assertExists()
        compose.waitUntil(10_000) { settle(); dms().convTodos[conv].orEmpty().any { it.title == "Sign the lease" && !it.pending } }
        compose.waitForIdle()
        assertTrue("still shown: " + compose.onRoot(useUnmergedTree = true).printToString(),
            compose.onAllNodesWithTag("conv-todo-media", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("conv-todo-comment").assertExists() // the sent one: the comment box is back
    }
}
