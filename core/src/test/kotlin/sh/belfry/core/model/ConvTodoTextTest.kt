package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CH-103's words and order (Messages canvas messages/dm-todos-*). */
class ConvTodoTextTest {
    private val me = "a".repeat(64)
    private val lina = "b".repeat(64)
    private val ben = "c".repeat(64)
    private val name = { k: String -> if (k == lina) "Lina" else "Ben" }
    private val time = { at: Long -> "%d:%02d".format(at / 3600 % 24, at / 60 % 60) }

    private fun todo(id: String, at: Long, assignee: String? = null, done: Boolean = false, history: List<ConvTodoStep> = emptyList(), doneAt: Long? = null) =
        ConvTodo(id, "T$id", lina, at, done, assignee, history = history, doneAt = doneAt)

    @Test
    fun theHeaderOfADm() {
        val todos = listOf(
            todo("1", 100, lina, history = listOf(ConvTodoStep(lina, "claim", 36_720))),
            todo("2", 200, me, history = listOf(ConvTodoStep(lina, "assign", 300, me))),
            todo("3", 300),
            todo("4", 50, done = true, doneAt = 34_200, history = listOf(ConvTodoStep(lina, "done", 34_200))),
        )
        val h = ConvTodoText.header(todos, me, false, name)!!
        assertEquals("3 open · 1 on you", h.lead)
        assertEquals(true, h.onMe)
        assertEquals("Lina on 1 · 1 done", h.rest)
        assertEquals(listOf("1", "2", "3", "4"), ConvTodoText.ordered(todos).map { it.id }, "on it, up next, open, done")
        assertEquals("Lina · on it since 10:12", ConvTodoText.line(todos[0], me, false, name, time))
        assertEquals("You · up next", ConvTodoText.line(todos[1], me, false, name, time))
        assertEquals("Nobody yet", ConvTodoText.line(todos[2], me, false, name, time))
        assertEquals("Lina · done 9:30", ConvTodoText.line(todos[3], me, false, name, time))
        assertNull(ConvTodoText.header(emptyList(), me, false, name), "no line without to-dos")
    }

    @Test
    fun theHeaderOfAnAgent() {
        val bot = lina
        val todos = listOf(
            todo("1", 100, bot, history = listOf(ConvTodoStep(bot, "working", 34_800))),
            todo("2", 101, bot, history = listOf(ConvTodoStep(bot, "assign", 101, bot))),
            todo("3", 102, done = true, doneAt = 34_740, history = listOf(ConvTodoStep(bot, "done", 34_740))),
        )
        val h = ConvTodoText.header(todos, me, true, name)!!
        assertEquals("Working on 1 of 3", h.lead)
        assertEquals("1 done", h.rest)
        assertEquals("Working on it now · since 9:40", ConvTodoText.line(todos[0], me, true, name, time))
        assertEquals("Done 9:39", ConvTodoText.line(todos[2], me, true, name, time))
    }

    @Test
    fun feedLines() {
        val t = todo("1", 100, lina, done = true, doneAt = 300, history = listOf(ConvTodoStep(lina, "claim", 200), ConvTodoStep(lina, "working", 250), ConvTodoStep(lina, "done", 300)))
        val lines = ConvTodoText.feed(listOf(t))
        assertEquals(listOf(ConvTodoText.FeedLine.Kind.MADE, ConvTodoText.FeedLine.Kind.ON, ConvTodoText.FeedLine.Kind.DONE), lines.map { it.kind }, "a heartbeat makes no second line")
        assertEquals("Lina is on Book the hall", ConvTodoText.words(lines[1], "Book the hall", me, name))
        assertEquals("Lina marked Print the poster done", ConvTodoText.words(lines[2], "Print the poster", me, name))
    }

    @Test
    fun takingItAsYouMakeItIsOneLine() {
        val t = ConvTodo("9", "Bring the ladder", me, 100, false, me, history = listOf(ConvTodoStep(me, "claim", 101)))
        assertEquals(listOf(ConvTodoText.FeedLine.Kind.MADE), ConvTodoText.feed(listOf(t)).map { it.kind }, "made and taken at once")
        val later = t.copy(history = listOf(ConvTodoStep(me, "claim", 400)))
        assertEquals(2, ConvTodoText.feed(listOf(later)).size, "taken later is its own line")
    }

    @Test
    fun aDueDateIsShown() {
        val t = ConvTodo("8", "Book the hall", lina, 100, false, null, due = 1_796_461_200L)
        val z = java.time.ZoneOffset.UTC
        assertEquals("Nobody yet · due Sat 5 Dec 2026, 9 AM", ConvTodoText.lineWithDue(t, "Nobody yet", z, 1_700_000_000L))
        assertEquals("Done", ConvTodoText.lineWithDue(t.copy(done = true), "Done", z, 1_700_000_000L), "not once done")
    }
}
