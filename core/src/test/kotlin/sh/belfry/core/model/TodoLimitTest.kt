package sh.belfry.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** canvas todos/new-todo-limit: a to-do holds 300 characters, never cut silently. */
class TodoLimitTest {
    @Test fun underNearOver() {
        assertNull(TodoLimit.counter("x".repeat(249)))
        assertEquals("250 of 300", TodoLimit.counter("x".repeat(250)))
        assertEquals("300 of 300", TodoLimit.counter("x".repeat(300)))
        assertTrue(TodoLimit.fits("x".repeat(300)))
        assertNull(TodoLimit.error("x".repeat(300)))
        assertNull(TodoLimit.counter("x".repeat(301)))
        assertFalse(TodoLimit.fits("x".repeat(301)))
        assertEquals("1 character too long. A to-do holds 300; put the rest in a comment on it.", TodoLimit.error("x".repeat(301)))
        assertEquals("4 characters too long. A to-do holds 300; put the rest in a comment on it.", TodoLimit.error("x".repeat(304)))
    }

    /** The composer's limit (todo-column/add-count, -add-too-long; the web's TodoComposer at chat 90d1198): a comment holds 2000. */
    @Test fun theComposersLimits() {
        assertNull(TextLimit.TODO.counter("x".repeat(249)))
        assertEquals("250 of 300", TextLimit.TODO.counter("x".repeat(250)))
        assertEquals("4 characters too long. A to-do holds 300; put the rest in a comment on it.", TextLimit.TODO.error("x".repeat(304)))
        assertNull(TextLimit.COMMENT.counter("x".repeat(1949)))
        assertEquals("1950 of 2000", TextLimit.COMMENT.counter("x".repeat(1950)))
        assertNull(TextLimit.COMMENT.error("x".repeat(2000)))
        assertEquals("1 character too long. A comment holds 2000.", TextLimit.COMMENT.error("x".repeat(2001)))
        assertEquals(0, TextLimit.COMMENT.over("  " + "x".repeat(2000) + " "))
    }

    @Test fun spacesAroundDontCountAndEmptyNeverFits() {
        assertFalse(TodoLimit.fits("   "))
        assertTrue(TodoLimit.fits("  " + "x".repeat(300) + "  "))
        assertNull(TodoLimit.overFrom("  " + "x".repeat(300)))
        assertEquals(302, TodoLimit.overFrom("  " + "x".repeat(305)))
    }

    @Test fun nothingIsCutOnTheWire() {
        val long = "x".repeat(320)
        assertEquals(long, Actions.addTask("g", long).content)
    }
}
