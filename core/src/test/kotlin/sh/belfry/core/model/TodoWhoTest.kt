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
}
