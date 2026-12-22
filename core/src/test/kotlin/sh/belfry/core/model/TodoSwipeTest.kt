package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** CH-112 (todo-column/swipe-me-android, -swipe-people-android, -swipe-mine). */
class TodoSwipeTest {
    private val me = "aa".repeat(32)
    private val ben = "bb".repeat(32)
    private val lina = "cc".repeat(32)
    private val ana = "dd".repeat(32)
    private val emma = "ee".repeat(32)
    private val noor = "ff".repeat(32)

    @Test fun recentIsNewestFirstOnceNeverMeAtMostFour() {
        val given = listOf(
            TodoSwipe.Given(ben, 10), TodoSwipe.Given(lina, 30), TodoSwipe.Given(me, 40), TodoSwipe.Given(ben, 50),
            TodoSwipe.Given(ana, 20), TodoSwipe.Given(emma, 5), TodoSwipe.Given(noor, 1), TodoSwipe.Given("not a key", 99),
        )
        assertEquals(listOf(ben, lina, ana, emma), TodoSwipe.recent(given, me))
        assertEquals(emptyList(), TodoSwipe.recent(emptyList(), me))
    }

    /** Xavier 2026-12-22: Everybody in its place by time, once, within the same limit; not in a conversation. */
    @Test fun everybodyIsOneOfTheRecent() {
        val all = Actions.EVERYBODY
        val given = listOf(
            TodoSwipe.Given(ben, 10), TodoSwipe.Given(all, 15), TodoSwipe.Given(lina, 30), TodoSwipe.Given(all, 25),
            TodoSwipe.Given(ana, 20), TodoSwipe.Given(emma, 5),
        )
        assertEquals(listOf(lina, all, ana, ben), TodoSwipe.recent(given, me))
        assertEquals(listOf(lina, ana, ben, emma), TodoSwipe.recent(given, me, everybody = false))
        fun ev(n: Int, d: Draft) = sh.belfry.core.nostr.Event(n.toString().padStart(64, '0'), me, n.toLong(), d.kind, d.tags, d.content)
        val w = World(
            listOf(ev(1, Actions.assignTask("garden", "t", ben, me)), ev(2, Actions.assignEverybody("garden", "t")), ev(3, Actions.unassignEverybody("garden", "t"))),
            emptyList(), WorldContext(me = me),
        )
        assertEquals(listOf(all, ben), TodoSwipe.recent(w.todoAssignments(), me))
    }

    /** Given with no connection: the queued 2101 alone makes the to-do everybody's, Everybody a recent choice, and the counts follow. */
    @Test fun aQueuedOneCountsAtOnce() {
        val add = Actions.addTask("garden", "Water the beds")
        val made = sh.belfry.core.nostr.Event("1".padStart(64, '0'), ben, 100, add.kind, add.tags, add.content)
        val give = Actions.assignEverybody("garden", made.id)
        val queued = sh.belfry.core.outbox.OutboxItem("local-1", give.target, give.kind, give.content, give.tags, 200)
        val w = World(listOf(made), listOf(queued), WorldContext(me = me))
        val t = w.tasks("garden").single()
        assertEquals(true, t.everybody && w.isPending("local-1"))
        assertEquals(listOf(Actions.EVERYBODY), TodoSwipe.recent(w.todoAssignments(), me))
        val row = TodoColumn.of(t, me, pending = w::isPending)
        assertEquals(true, row.whoPending, "dimmed until it is there")
        assertEquals("Everybody · Open", ConvTodoText.line(row, me, false, { it }) { "" })
        assertEquals(listOf("0", "0/1", "0/1"), ConvTodoText.faces(listOf(row), listOf(me, ben), me).map { ConvTodoText.faceCount(it) })
    }

    @Test fun theLevels() {
        assertEquals(TodoSwipe.Level.NONE, TodoSwipe.level(10f, 400f, mine = false))
        assertEquals(TodoSwipe.Level.ME, TodoSwipe.level(100f, 400f, mine = false))
        assertEquals(TodoSwipe.Level.PEOPLE, TodoSwipe.level(220f, 400f, mine = false))
        // already on me: Me would do nothing, the first level is the people (-swipe-mine)
        assertEquals(TodoSwipe.Level.PEOPLE, TodoSwipe.level(100f, 400f, mine = true))
        assertEquals(TodoSwipe.Level.NONE, TodoSwipe.level(-50f, 400f, mine = false))
    }

    @Test fun words() {
        assertEquals("Everyone in #garden · 14", TodoSwipe.everyone("#garden", 14))
        assertEquals("Everyone · 3", TodoSwipe.everyone(null, 3))
    }

    /** CH-117: done of given, per person, for this place. */
    @Test fun theTally() {
        val todos = listOf(
            ConvTodo("1", "a", "x", 1, assignee = "lina", done = true), ConvTodo("2", "b", "x", 1, assignee = "lina"),
            ConvTodo("3", "c", "x", 1, assignee = "ben"), ConvTodo("4", "d", "x", 1),
        )
        assertEquals("1 of 2 done", TodoSwipe.tally(todos, "lina"))
        assertEquals("0 of 1 done", TodoSwipe.tally(todos, "ben"))
        assertEquals("0 of 0 done", TodoSwipe.tally(todos, "sam"))
    }
}
