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
        assertEquals(34, Links.SHORT_MAX)
        assertEquals("example.org/a/very/long/path/that/…", long)
        assertEquals(Links.SHORT_MAX + 1, long.length)
        assertEquals(true, long.startsWith("example.org/a/very") && long.endsWith("…"))
    }

    /** A preview's address has the site's key in it: nobody is shown a key; opening and copying use the whole address. */
    @Test
    fun noKeyIsShown() {
        val npub = "npub16ldw" + "q".repeat(54); val hex = "ab".repeat(32)
        assertEquals("preview.belfry.example/p/…", Links.short("https://preview.belfry.example/p/$npub"))
        assertEquals("preview.belfry.example/p/…/about", Links.short("https://preview.belfry.example/p/$npub/about"))
        assertEquals("….sites.example/x", Links.short("https://$npub.sites.example/x"))
        assertEquals("example.org/m/…", Links.short("https://www.example.org/m/$hex"))
        assertEquals("example.org/npub-guide", Links.short("https://example.org/npub-guide"))
    }
}
