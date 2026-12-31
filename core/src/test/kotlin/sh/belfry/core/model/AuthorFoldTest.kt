package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** MSG-111: the cases of iOS `testAuthorFold` (5e09da1, 5238c95); on Android a long text before the line folds too. */
class AuthorFoldTest {
    @Test fun theLine() {
        assertNull(AuthorFold.split("One line"))
        assertNull(AuthorFold.split("a --- b\nc"), "--- inside a line")
        assertNull(AuthorFold.split("---\nonly after"), "nothing before it")
        assertEquals("Website updated", AuthorFold.split("Website updated\n---\nThe details")?.before)
        assertEquals("The details\n---\nmore", AuthorFold.split("Website updated\n  ---  \r\nThe details\n---\nmore")?.after, "the first one, spaces around")
        assertNull(AuthorFold.split("```\n---\n```"), "in a code block")
        assertEquals("Top\n```\n---\n```", AuthorFold.split("Top\n```\n---\n```\n---\nRest")?.before)
        assertNull(AuthorFold.split("Top\n----\nRest"), "four dashes")
    }

    private fun lines(n: Int, from: Int = 1) = (from until from + n).joinToString("\n") { "line $it" }

    /** MSG-92 as changed on 30 Dec 2026. */
    @Test fun aLongMessage() {
        assertNull(AuthorFold.fold(lines(10)), "ten lines show whole")
        assertNull(AuthorFold.fold("x".repeat(400)))
        AuthorFold.fold(lines(11))!!.let { assertEquals(true, it.cut); assertEquals(lines(11), it.head) }
        assertEquals(true, AuthorFold.fold("x".repeat(401))?.cut)
        // up to the last empty line among the first ten
        assertEquals(lines(3) + "\n\n" + lines(4, 4), AuthorFold.fold(lines(3) + "\n\n" + lines(4, 4) + "\n\n" + lines(9, 8))?.head)
        assertEquals(true, AuthorFold.fold("Hello all,\n\n" + lines(12))?.cut, "a greeting alone is no preview")
        assertEquals(true, AuthorFold.fold("```\na\nb\n\n" + lines(12) + "\n```")?.cut, "not inside a code block")
        assertNull(AuthorFold.fold("https://example.org/" + "a".repeat(500)), "a link counts as what it shows")
        assertNull(AuthorFold.fold("x".repeat(800), 80), "a wider text")
    }

    @Test fun oneShowMoreForAll() {
        val f = AuthorFold.fold(lines(3) + "\n\n" + lines(9) + "\n---\nrest")!!
        assertEquals(lines(3), f.head)
        assertEquals("rest", f.after)
        assertEquals(lines(3) + "\n\n" + lines(9), f.whole)
        assertEquals("Top", AuthorFold.fold("Top\n---\nrest")?.head)
    }

    @Test fun aShortMessageFoldsToo() {
        val s = AuthorFold.of("Website updated\n---\nHome page\nAbout\nContact")
        assertEquals("Website updated", s?.before)
        assertEquals("Home page\nAbout\nContact", s?.after)
    }

    @Test fun aLongTextBeforeTheLineFoldsToo() {
        val long = "x".repeat(601)
        assertEquals(long, AuthorFold.of("$long\n---\nrest")?.before)
        assertEquals("rest", AuthorFold.of((1..14).joinToString("\n") { "line $it" } + "\n---\nrest")?.after)
        assertEquals(long, AuthorFold.shown("$long\n---\nrest"))
        assertEquals("Top", AuthorFold.shown("Top\n---\nrest"))
        assertEquals("No line", AuthorFold.shown("No line"))
    }
}
