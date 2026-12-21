package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** UI-98: a bare address shows without its scheme and www., the site's name first, cut at the end. */
class LinksShortTest {
    @Test fun short() {
        assertEquals("example.org", Links.short("https://www.example.org/"))
        assertEquals("example.org/a", Links.short("http://example.org/a"))
        assertEquals("belfry.sh/android", Links.short("https://belfry.sh/android"))
        val long = Links.short("https://www.example.org/a/very/long/path/that/goes/on/and/on")
        assertEquals(Links.SHORT_MAX, long.length)
        assertEquals(true, long.startsWith("example.org/a/very") && long.endsWith("…"))
    }
}
