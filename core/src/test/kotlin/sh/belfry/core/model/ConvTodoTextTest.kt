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
            todo("4", 50, lina, done = true, doneAt = 34_200, history = listOf(ConvTodoStep(lina, "done", 34_200))),
        )
        val h = ConvTodoText.header(todos, me, false)!!
        assertEquals("3", h.text, "the icon and the open count only (Xavier 2026-12-16)")
        assertEquals(true, h.onMe, "blue when one is on me")
        assertEquals("To-dos: 3 open, 1 on you", h.spoken)
        assertEquals(listOf("1", "2", "3", "4"), ConvTodoText.ordered(todos).map { it.id }, "on it, up next, open, done")
        assertEquals("Lina · on it since 10:12", ConvTodoText.line(todos[0], me, false, name, time))
        assertEquals("You · up next", ConvTodoText.line(todos[1], me, false, name, time))
        assertEquals("Nobody yet", ConvTodoText.line(todos[2], me, false, name, time))
        assertEquals("Lina · done 9:30", ConvTodoText.line(todos[3], me, false, name, time))
        assertNull(ConvTodoText.header(emptyList(), me, false), "no line without to-dos")
        assertEquals(false, ConvTodoText.header(todos.filter { it.assignee != me }, me, false)!!.onMe)

        // the column: sections, faces (CH-110: Nobody first, then me, then the others), a face tapped
        assertEquals(listOf("Working on now", "Up next · 1", "Open · 1", "Done today · 1"), ConvTodoText.sections(todos).map { ConvTodoText.sectionTitle(it.first, it.second.size) })
        val faces = ConvTodoText.faces(todos, listOf(me, lina), me)
        assertEquals(listOf(null, me, lina), faces.map { it.who })
        assertEquals(listOf("1", "0/1", "1/2"), faces.map { ConvTodoText.faceCount(it) }, "Nobody: open; done today / all today")
        assertEquals(listOf(null, me), ConvTodoText.faces(emptyList(), listOf(me), me).map { it.who }, "Nobody is always first")
        assertEquals(ConvTodoText.NOBODY_KEY, ConvTodoText.firstPick(todos), "Nobody picked when the list opens")
        assertEquals(null, ConvTodoText.firstPick(todos.filter { it.id != "3" }), "none without somebody: everything (UI-133)")
        assertEquals(null, ConvTodoText.tap(ConvTodoText.NOBODY_KEY, ConvTodoText.NOBODY_KEY), "the picked face again: everything")
        assertEquals(lina, ConvTodoText.tap(ConvTodoText.NOBODY_KEY, lina))
        assertEquals(lina, ConvTodoText.tap(null, lina))
        assertEquals("New to-do in #garden", ConvTodoText.newFor(ConvTodoText.NOBODY_KEY, me, name, "#garden"))
        assertEquals(listOf("1", "4"), ConvTodoText.only(todos, lina).map { it.id })
        assertEquals(listOf("3"), ConvTodoText.only(todos, ConvTodoText.NOBODY_KEY).map { it.id })
        assertEquals("Showing Lina's to-dos · 1 of 2 done", ConvTodoText.showing(lina, ConvTodoText.only(todos, lina), me, name))
        assertEquals("Showing Nobody yet · 1 open", ConvTodoText.showing(ConvTodoText.NOBODY_KEY, ConvTodoText.only(todos, ConvTodoText.NOBODY_KEY), me, name))
        assertEquals("New to-do for Lina", ConvTodoText.newFor(lina, me, name))
        assertEquals("New to-do", ConvTodoText.newFor(null, me, name))
        assertEquals("New to-do", ConvTodoText.newFor(ConvTodoText.NOBODY_KEY, me, name))
        assertEquals(1, ConvTodoText.openOn(todos, lina))
        assertEquals("${ConvTodoText.progress(todos).let { it.all - it.done }} open · " + ConvTodoText.doneToday(ConvTodoText.progress(todos)), ConvTodoText.summary(todos))
        assertEquals("With Lina", ConvTodoText.columnSub(listOf(me, lina), me, false, name, name))
        assertEquals("Lina, Ben and you", ConvTodoText.columnSub(listOf(me, lina, ben), me, false, name, name))
    }

    @Test
    fun theHeaderOfAnAgent() {
        val bot = lina
        val todos = listOf(
            todo("1", 100, bot, history = listOf(ConvTodoStep(bot, "working", 34_800))),
            todo("2", 101, bot, history = listOf(ConvTodoStep(bot, "assign", 101, bot))),
            todo("3", 102, bot, done = true, doneAt = 34_740, history = listOf(ConvTodoStep(bot, "done", 34_740))),
            todo("4", 103, bot),
            todo("5", 104, bot, done = true, doneAt = 34_000, history = listOf(ConvTodoStep(bot, "done", 34_000))),
        )
        val h = ConvTodoText.header(todos, me, true)!!
        assertEquals("2/5", h.text, "CH-105: done today out of today's")
        assertEquals(0.4f, h.progress)
        assertEquals(true, h.working, "orange while it is on one")
        assertEquals("To-dos: 2 of 5 done today", h.spoken)
        assertEquals("2 of 5 done today", ConvTodoText.doneToday(ConvTodoText.progress(todos)))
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
