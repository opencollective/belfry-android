package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import sh.belfry.core.nostr.Event

/** CH-115: a conversation's to-do names the new person at once, dimmed while that step is still being delivered. */
class ConvTodoPendingTest {
    private val me = "a".repeat(64)
    private val lena = "b".repeat(64)
    private val people = listOf(me, lena)

    private fun ev(id: String, at: Long, t: Triple<Int, List<List<String>>, String>) = Event(id, me, at, t.first, t.second, t.third, "")

    @Test fun theNewPersonAtOnceDimUntilDelivered() {
        val todo = ev("t".repeat(64), 100, ConvTodos.create(people, "Print the poster"))
        val give = ev("g".repeat(64), 200, ConvTodos.action(people, todo.id, "assign", lena))
        val on = ConvTodos.of(listOf(todo, give), people, sending = setOf(give.id)).single()
        assertEquals(lena, on.assignee, "already Lena's")
        assertEquals(true, on.whoPending, "dim while being delivered")
        assertEquals(false, ConvTodos.of(listOf(todo, give), people).single().whoPending, "delivered: normal")
        val work = ev("w".repeat(64), 300, ConvTodos.action(people, todo.id, "working"))
        assertEquals(false, ConvTodos.of(listOf(todo, give, work), people, sending = setOf(work.id)).single().whoPending, "working does not change who")
    }
}
