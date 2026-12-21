package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CH-105: a channel's to-do in the one To-dos column, and the column's words for a channel and for one person. */
class TodoColumnTest {
    private val lina = "a".repeat(64)
    private val ben = "b".repeat(64)

    private fun task(assignee: String?, vararg steps: TaskStep, done: Boolean = false, doneAt: Long? = null) = Task(
        "t1", "Mend the door", ben, assignee, done, false, listOf(TaskComment(lina, "On it", 150)),
        history = listOf(TaskStep(100, ben, "created")) + steps, at = 100, doneAt = doneAt,
    )

    @Test fun aClaimedOneIsOnIt() {
        val t = TodoColumn.of(task(lina, TaskStep(200, lina, "claim")))
        assertEquals(ConvTodoRing.ON_IT, ConvTodoText.ring(t), "claimed = on it")
        assertEquals(200L, t.onItSince, "since the claim")
        assertEquals(1, t.comments.size, "comments kept")
        assertEquals(listOf("claim"), t.history.map { it.what }, "created is not a step of the column")
    }

    @Test fun aGivenOneIsUpNextUntilTheyTakeIt() {
        val t = TodoColumn.of(task(lina, TaskStep(200, ben, "assign")))
        assertEquals(ConvTodoRing.UP_NEXT, ConvTodoText.ring(t), "given, not taken = up next")
        assertNull(t.onItSince, "not on it")
        val taken = TodoColumn.of(task(lina, TaskStep(200, ben, "assign"), TaskStep(300, lina, "working")))
        assertEquals(ConvTodoRing.ON_IT, ConvTodoText.ring(taken), "working = on it")
    }

    /** CH-115: the new person at once; dim while the step that gave it is still in the outbox, a later step does not count. */
    @Test fun whoIsDimWhileItsStepIsOnItsWay() {
        val t = task(lina, TaskStep(200, ben, "assign", "s1"))
        assertEquals(true, TodoColumn.of(t) { it == "s1" }.whoPending, "assign queued")
        assertEquals(false, TodoColumn.of(t) { false }.whoPending, "assign sent")
        val working = task(lina, TaskStep(200, ben, "assign", "s1"), TaskStep(300, lina, "working", "s2"))
        assertEquals(false, TodoColumn.of(working) { it == "s2" }.whoPending, "only steps that change who count")
        assertEquals(lina, TodoColumn.of(t) { true }.assignee, "already the new person")
    }

    @Test fun aDoneOneKeepsWhen() {
        val t = TodoColumn.of(task(lina, TaskStep(200, lina, "done"), done = true, doneAt = 200))
        assertEquals(ConvTodoRing.DONE, ConvTodoText.ring(t), "done")
        assertEquals("#garden · done 09:30", TodoColumn.oneRowLine(t, "#garden") { "09:30" }, "where · done time")
    }

    @Test fun theWords() {
        val a = ConvTodo("1", "x", ben, 1, assignee = lina)
        val b = ConvTodo("2", "y", ben, 1, assignee = ben)
        val c = ConvTodo("3", "z", ben, 1)
        assertEquals("#garden", TodoColumn.channelSub("#garden", listOf(c)), "nobody has one")
        assertEquals("#garden · 1 person with to-dos", TodoColumn.channelSub("#garden", listOf(a, c)), "one")
        assertEquals("#garden · 2 people with to-dos", TodoColumn.channelSub("#garden", listOf(a, b, c)), "two")
        assertEquals("1 of 3 done today · only what you can see", TodoColumn.oneLine(ConvTodoText.Progress(1, 3)), "under the face")
        assertEquals("Add a to-do for Lina…", TodoColumn.addFor("Lina"), "add")
        assertEquals("Garden crew", TodoColumn.oneRowLine(ConvTodo("4", "w", ben, 1, assignee = lina), "Garden crew") { "" }, "up next: only where")
        assertEquals("n:$lina", TodoColumn.dmWith(lina), "my DM with them")
    }
}
