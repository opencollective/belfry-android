package sh.belfry.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.net.Branding
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The backdrop (UI-87; open-belfry/server docs/branding.md §2). */
class BackdropTest {
    private val sha = "a".repeat(64)
    private val sha2 = "b".repeat(64)
    private val by = "c".repeat(64)

    private fun file(s: String = sha, extra: String = "") =
        """{"url": "https://blossom.demo.belfry.sh/$s.jpg", "sha256": "$s", "type": "image/jpeg", "size": 812345, "w": 2400, "h": 1500$extra}"""

    private fun parse(json: String) = Backdrop.parse(parseJsonOrNull(json))

    @Test
    fun theDocsAnswerReadsWithEveryForm() {
        val b = parse(
            """{"kind": "picture", "by": "$by", "at": 1765900000, "veil": 0.45,
               "light": {"wide": ${file(extra = ", \"auto\": false, \"veil\": 0")},
                         "tall": ${file(extra = ", \"auto\": true, \"from\": \"light.wide\", \"veil\": 0")}},
               "dark":  {"wide": ${file(extra = ", \"auto\": true, \"from\": \"light.wide\", \"veil\": 0.45")},
                         "tall": ${file(extra = ", \"auto\": true, \"from\": \"light.wide\", \"veil\": 0.45")}},
               "fallback": null, "page": null}""",
        )
        assertEquals(BackdropKind.PICTURE, b.kind)
        assertEquals(by, b.by)
        assertEquals(1765900000L, b.at)
        assertEquals(4, b.forms.size)
        assertFalse(b.forms.getValue(BackdropSlot.LIGHT_WIDE).auto)
        assertEquals(BackdropSlot.LIGHT_WIDE, b.forms.getValue(BackdropSlot.DARK_TALL).from)
        assertEquals(0.45, b.form(dark = true, tall = true)!!.veil)
        assertEquals(0.0, b.form(dark = false, tall = true)!!.veil)
        assertEquals(2400, b.form(dark = false, tall = false)!!.w)
        assertTrue(b.own)
        assertEquals("Picture · light and dark", b.summary)
    }

    @Test
    fun halfABackdropIsBelfrysDrawing() {
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "picture"}"""))
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "video", "light": {"wide": ${file()}}}"""), "a video without its still")
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "live", "light": {"wide": ${file()}}, "fallback": ${file()}}"""), "a live page without its page")
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "sparkles"}"""))
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "picture", "light": {"wide": {"url": "http://x/a.jpg", "sha256": "$sha"}}}"""), "https only")
        assertEquals(Backdrop.DRAWING, parse("""{"kind": "picture", "light": {"wide": {"url": "https://x/a.jpg", "sha256": "nope"}}}"""))
        assertEquals(Backdrop.DRAWING, parse("null"))
        val none = parse("""{"kind": "none", "by": "$by", "at": 5}""")
        assertEquals(BackdropKind.NONE, none.kind)
        assertNull(none.form(dark = false, tall = true), "None draws a plain background")
        assertTrue(none.own, "None still means no pencil town (§2.7)")
        assertFalse(Backdrop.DRAWING.own)
    }

    @Test
    fun missingFormsComeInTheDocsOrder() {
        val wide = BackdropFile("https://x/w.jpg", sha)
        val darkTall = BackdropFile("https://x/dt.jpg", sha2)
        val f = Backdrop.filled(mapOf(BackdropSlot.LIGHT_WIDE to wide, BackdropSlot.DARK_TALL to darkTall))
        // light.tall: the same mode's other form first
        assertEquals(sha, f.getValue(BackdropSlot.LIGHT_TALL).sha256)
        assertEquals(BackdropSlot.LIGHT_WIDE, f.getValue(BackdropSlot.LIGHT_TALL).from)
        // dark.wide: the same mode's other form (dark.tall) before the other mode's same form
        assertEquals(sha2, f.getValue(BackdropSlot.DARK_WIDE).sha256)
        assertEquals(0.0, f.getValue(BackdropSlot.DARK_WIDE).veil, "a dark file is never dimmed again")
        assertFalse(f.getValue(BackdropSlot.DARK_TALL).auto)
        // only light: dark ones dimmed
        val only = Backdrop.filled(mapOf(BackdropSlot.LIGHT_WIDE to wide))
        assertEquals(Backdrop.DARK_VEIL, only.getValue(BackdropSlot.DARK_TALL).veil)
        assertTrue(only.getValue(BackdropSlot.DARK_TALL).auto)
        // a dark file used in light mode: never lightened
        val dark = Backdrop.filled(mapOf(BackdropSlot.DARK_WIDE to darkTall))
        assertEquals(0.0, dark.getValue(BackdropSlot.LIGHT_WIDE).veil)
    }

    @Test
    fun aVideoShowsItsStillWithLessMotion() {
        val b = parse(
            """{"kind": "video", "light": {"wide": {"url": "https://x/v.mp4", "sha256": "$sha", "type": "video/mp4"}},
               "fallback": ${file(sha2)}}""",
        )
        assertEquals(BackdropKind.VIDEO, b.kind)
        assertTrue(b.form(dark = false, tall = true)!!.video)
        assertEquals(sha2, b.still(dark = false, tall = true)!!.sha256)
        assertEquals(Backdrop.DARK_VEIL, b.still(dark = true, tall = true)!!.veil, "the still is dimmed like the video")
    }

    @Test
    fun aLivePageIsItsPictureOnPhones() {
        val b = parse(
            """{"kind": "live", "light": {"wide": ${file(sha2)}}, "fallback": ${file(sha2)},
               "page": {"url": "https://belfry.demo.belfry.sh/api/v1/backdrop/page/$sha.html", "sha256": "$sha", "type": "text/html", "size": 900, "name": "valley-live.html"}}""",
        )
        assertEquals(BackdropKind.LIVE, b.kind)
        assertEquals("valley-live.html", b.page!!.name)
        assertEquals(sha2, b.form(dark = false, tall = true)!!.sha256, "phones draw the fallback picture, never the page")
    }

    @Test
    fun theSaveBodyIsTheWholeStateBySha() {
        val wide = BackdropFile("https://x/w.jpg", sha)
        val body = BackdropDraft(BackdropKind.PICTURE, mapOf(BackdropSlot.LIGHT_WIDE to wide)).body("cid-1")
        assertEquals("picture", body.s("kind"))
        assertEquals(sha, body["light"].obj()!!["wide"].obj()!!.s("sha256"))
        assertEquals(JsonNull, body["light"].obj()!!["tall"], "absent = auto, sent as null")
        assertEquals(JsonNull, body["dark"].obj()!!["wide"])
        assertEquals(JsonNull, body["fallback"])
        assertEquals("cid-1", body.s("client_id"))
        assertEquals(setOf("sha256"), body["light"].obj()!!["wide"].obj()!!.keys, "a file is only {sha256}")

        val none = BackdropDraft(BackdropKind.NONE).body(null)
        assertEquals(JsonObject(mapOf("kind" to JsonPrimitive("none"))), none, "drawing / none need nothing else")

        val page = BackdropFile("https://x/p.html", sha2, "text/html", name = "valley-live.html")
        val live = BackdropDraft(BackdropKind.LIVE, fallback = wide, page = page).body(null)
        assertEquals(JsonNull, live["light"].obj()!!["wide"], "live: the four forms are the fallback picture")
        assertEquals(sha, live["fallback"].obj()!!.s("sha256"))
        assertEquals("valley-live.html", live["page"].obj()!!.s("name"))
    }

    @Test
    fun saveIsOfferedOnceTheKindHasWhatItNeeds() {
        val f = BackdropFile("https://x/w.jpg", sha)
        assertTrue(BackdropDraft(BackdropKind.NONE).ready)
        assertFalse(BackdropDraft(BackdropKind.PICTURE).ready)
        assertTrue(BackdropDraft(BackdropKind.PICTURE, mapOf(BackdropSlot.LIGHT_WIDE to f)).ready)
        assertFalse(BackdropDraft(BackdropKind.VIDEO, mapOf(BackdropSlot.LIGHT_WIDE to f)).ready, "a video needs its still")
        assertTrue(BackdropDraft(BackdropKind.VIDEO, mapOf(BackdropSlot.LIGHT_WIDE to f), fallback = f).ready)
        assertFalse(BackdropDraft(BackdropKind.LIVE, fallback = f).ready)
        assertTrue(BackdropDraft(BackdropKind.LIVE, fallback = f, page = f).ready)
    }

    @Test
    fun theDraftOfWhatIsSetKeepsOnlyTheStewardsOwnFiles() {
        val b = parse("""{"kind": "picture", "light": {"wide": ${file()}}}""")
        val d = BackdropDraft.of(b)
        assertEquals(setOf(BackdropSlot.LIGHT_WIDE), d.own.keys)
        assertEquals(BackdropSlot.LIGHT_WIDE, d.main)
        assertEquals(4, d.preview.size)
        assertTrue(BackdropDraft.of(b, BackdropKind.VIDEO).own.isEmpty(), "another kind starts empty")
    }

    @Test
    fun typesAreReadFromTheFirstBytes() {
        assertEquals("image/jpeg", BackdropText.sniff(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0)))
        assertEquals("image/png", BackdropText.sniff(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d)))
        assertEquals("image/webp", BackdropText.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("video/mp4", BackdropText.sniff("\u0000\u0000\u0000\u0018ftypmp42".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("video/webm", BackdropText.sniff(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte(), 0)))
        assertEquals("image/svg+xml", BackdropText.sniff("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray()))
        assertEquals("text/html", BackdropText.sniff("<!DOCTYPE html><html></html>".toByteArray()))
        assertNull(BackdropText.sniff("hello".toByteArray()))
        assertEquals("0:24", BackdropText.duration(24_000))
        assertEquals("16 Dec · Sam Rivera", BackdropText.setLine(1765900000, "Sam Rivera"))
    }

    @Test
    fun belfryJsonCarriesItAndAnOlderAnswerKeepsIt() {
        val doc = parseJsonOrNull("""{"name": "Riverside", "branding": {"primary": "#2b402e", "backdrop": {"kind": "picture", "light": {"wide": ${file()}}}}}""") as JsonObject
        val c = Community.parse("demo.belfry.sh", doc)
        assertEquals(BackdropKind.PICTURE, c.brandBackdrop.kind)
        // kept offline and read back
        assertEquals(BackdropKind.PICTURE, Community.fromJsonString(c.toJsonString())!!.brandBackdrop.kind)
        // a branding answer that says nothing of the backdrop keeps it
        assertEquals(BackdropKind.PICTURE, c.withBranding(Branding(primary = "#2b402e")).brandBackdrop.kind)
    }
}
