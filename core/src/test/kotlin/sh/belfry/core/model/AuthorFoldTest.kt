package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** MSG-111: the cases of iOS `testAuthorFold` (5e09da1, 5238c95), and the long-before rule. */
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

    @Test fun aShortMessageFoldsToo() {
        val s = AuthorFold.of("Website updated\n---\nHome page\nAbout\nContact")
        assertEquals("Website updated", s?.before)
        assertEquals("Home page\nAbout\nContact", s?.after)
    }

    @Test fun notWhenWhatIsBeforeIsLong() {
        val long = "x".repeat(601)
        assertNull(AuthorFold.of("$long\n---\nrest"))
        assertNull(AuthorFold.of((1..14).joinToString("\n") { "line $it" } + "\n---\nrest"))
        assertEquals("rest", AuthorFold.of((1..13).joinToString("\n") { "line $it" } + "\n---\nrest")?.after)
        assertEquals(long + "\n---\nrest", AuthorFold.shown("$long\n---\nrest"))
        assertEquals("Top", AuthorFold.shown("Top\n---\nrest"))
    }
}
