package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import sh.belfry.core.model.TodoWho.Choice

class TodoWhoTest {
    private val me = "me"

    @Test fun theChoices() {
        assertEquals(listOf(Choice.TO_ME, Choice.GIVE), TodoWho.choices(null, me, false, false), "nobody on it")
        assertEquals(listOf(Choice.TO_ME, Choice.GIVE), TodoWho.choices("ben", me, true, false), "someone else on it")
        assertEquals(listOf(Choice.START, Choice.MARK_DONE, Choice.GIVE, Choice.NOBODY), TodoWho.choices(me, me, false, false), "mine, not started")
        assertEquals(Choice.STOP, TodoWho.choices(me, me, true, false).first(), "mine, working")
        assertEquals(emptyList(), TodoWho.choices(me, me, true, true), "done")
        assertEquals("Put it back to Nobody", Choice.NOBODY.label)
    }

    @Test fun theLines() {
        assertEquals("Nobody yet", TodoWho.title(null, me) { it })
        assertEquals("You", TodoWho.title(me, me) { it })
        assertEquals("Ben", TodoWho.title("b", me) { "Ben" })
        assertEquals("Open · Garden crew", TodoWho.sub(null, false, false, "Garden crew"))
        assertEquals("Working on it · Garden crew", TodoWho.sub("b", true, false, "Garden crew"))
        assertEquals("Up next · #garden", TodoWho.sub("b", false, false, "#garden"))
        assertEquals("Up next", TodoWho.sub("b", false, false, null))
    }

    /** CH-116: the top bar and its ⋯. */
    @Test fun theTopBarAndItsMenu() {
        assertEquals("To-do: Fix the gate", TodoWho.topTitle("  Fix the gate\nwith the long bolts"))
        assertEquals("Ben · Up next · #garden", TodoWho.topSub("b", me, false, false, "#garden") { "Ben" })
        assertEquals("Nobody yet · Open", TodoWho.topSub(null, me, false, false, null) { it })
        // the board phone-todo: under the title
        assertEquals("Ben Okafor · working on it", TodoWho.whoLine("b", me, true, false) { "Ben Okafor" })
        assertEquals("You · up next", TodoWho.whoLine(me, me, false, false) { it })
        assertEquals("Nobody yet", TodoWho.whoLine(null, me, false, false) { it })
        assertEquals("in Garden crew", TodoWho.inPlace("Garden crew"))
        assertEquals("Due Saturday · in Garden crew", TodoWho.dueAndPlace("Saturday", "Garden crew"))
        assertEquals("in #garden", TodoWho.dueAndPlace(null, "#garden"))
        assertEquals("Everybody · 2 of 4 done", TodoEverybody.line(setOf("a", "b"), "c", 4))
        assertEquals("Everybody · 2 done", TodoEverybody.line(setOf("a", "b"), "c"))
        assertEquals(listOf(Choice.TO_ME, Choice.GIVE), TodoWho.menu(null, me, false, false), "nobody")
        assertEquals(listOf(Choice.TO_ME, Choice.GIVE, Choice.NOBODY), TodoWho.menu("b", me, false, false), "someone else")
        assertEquals(listOf(Choice.STOP, Choice.MARK_DONE, Choice.GIVE, Choice.NOBODY), TodoWho.menu(me, me, true, false), "mine, working")
        assertEquals(listOf(Choice.REOPEN), TodoWho.menu("b", me, false, true), "done, someone else's")
        assertEquals(listOf(Choice.REOPEN, Choice.GIVE, Choice.NOBODY), TodoWho.menu(me, me, false, true), "done, mine")
        assertEquals(listOf(Choice.MARK_DONE, Choice.TO_ME, Choice.GIVE, Choice.NOBODY), TodoWho.menu(null, me, false, false, everybody = true), "everybody's")
        assertEquals("Open it again", Choice.REOPEN.label)
    }
}
