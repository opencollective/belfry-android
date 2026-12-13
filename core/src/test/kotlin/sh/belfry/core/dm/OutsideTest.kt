package sh.belfry.core.dm

import sh.belfry.core.mail.MailThreads
import sh.belfry.core.nostr.Event
import sh.belfry.core.read.ReadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Outside messages (docs/outside-messages.md §3, §4; MSG-95…103): who a copy is from, what an answer carries, what shows. */
class OutsideTest {
    private val me = "a".repeat(64)
    private val belfry = "b".repeat(64)
    private val noor = "1".repeat(64)
    private val mallory = "c".repeat(64)

    private fun rumor(by: String, tags: List<List<String>>, kind: Int = 14, at: Long = 100, text: String = "hi") =
        Event("", by, at, kind, tags, text)

    private fun read(r: Event, belfryKey: String? = belfry) = DmReader.fromRumor(r, me, null, "https://blossom.example", emptyList(), belfry = belfryKey)

    @Test fun fromOutsideByTheBelfry() {
        val d = read(rumor(belfry, listOf(listOf("p", me), listOf("outside-from", noor), listOf("outside", "nip04"), listOf("outside-id", "e".repeat(64)))))!!
        assertEquals("x:$noor", d.conv, "their conversation, not the belfry's")
        assertEquals(noor, d.from)
        assertFalse(d.mine)
        assertEquals("e".repeat(64), d.outsideId)
        assertEquals(Outside.NIP04, d.outside)
    }

    @Test fun forgedOutsideFromIsDropped() {
        // anyone but the belfry key claiming to carry someone else's message: nothing shows (§3)
        assertNull(read(rumor(mallory, listOf(listOf("p", me), listOf("outside-from", noor)))))
        assertNull(read(rumor(me, listOf(listOf("p", me), listOf("outside-from", noor)))))
        // a bad key, a file, or a copy that did not come through format 3 (no belfry): dropped too
        assertNull(read(rumor(belfry, listOf(listOf("p", me), listOf("outside-from", "npub1zzz")))))
        assertNull(read(rumor(belfry, listOf(listOf("p", me), listOf("outside-from", noor)), kind = DmFiles.KIND)))
        assertNull(read(rumor(belfry, listOf(listOf("p", me), listOf("outside-from", noor))), belfryKey = null))
    }

    @Test fun theBelfryWithoutOutsideTagsIsTheBelfry() {
        assertEquals(DmReader.convOf(rumor(belfry, listOf(listOf("p", me))), me, null, belfry), MailThreads.nostrConv(belfry, listOf(me), me))
    }

    @Test fun myAnswer() {
        val d = read(rumor(me, listOf(listOf("p", belfry), listOf("outside-to", noor))))!!
        assertEquals("x:$noor", d.conv)
        assertTrue(d.mine)
        assertNull(d.outsideId)
        // someone else's outside-to, or one to myself: dropped
        assertNull(read(rumor(mallory, listOf(listOf("p", me), listOf("outside-to", noor)))))
        assertNull(read(rumor(me, listOf(listOf("p", belfry), listOf("outside-to", me)))))
    }

    @Test fun answerTags() {
        val nip04 = Dm("r", "x:$noor", noor, false, 1, 14, "hi", outsideId = "id1", outside = Outside.NIP04)
        assertEquals(listOf(listOf("p", belfry), listOf("outside-to", noor), listOf("outside", "nip04"), listOf("e", "id1", "", "reply")), Outside.answerTags(belfry, noor, nip04))
        val nip17 = nip04.copy(outside = Outside.NIP17)
        assertEquals(listOf(listOf("p", belfry), listOf("outside-to", noor), listOf("e", "id1", "", "reply")), Outside.answerTags(belfry, noor, nip17))
        // never their key as a p
        assertTrue(Outside.answerTags(belfry, noor, null).none { it[0] == "p" && it[1] == noor })
    }

    @Test fun offShowsNothing() {
        val theirs = Dm("r1", "x:$noor", noor, false, 100, 14, "hi")
        val off = DmSnapshot(listOf(theirs), emptyMap(), ReadState.EMPTY, me)
        assertTrue(off.requests.isEmpty())
        assertTrue(off.threads.none { it.conv == "x:$noor" })
        val on = DmSnapshot(listOf(theirs), emptyMap(), ReadState.EMPTY, me, outside = Outside.View(true))
        assertEquals(listOf("x:$noor"), on.requests.map { it.conv }, "a first message waits in Message requests")
        assertTrue(on.threads.none { it.conv == "x:$noor" })
        assertTrue(on.isRequest("x:$noor"))
    }

    @Test fun acceptedAndBlocked() {
        val theirs = Dm("r1", "x:$noor", noor, false, 100, 14, "hi")
        val accepted = Outside.View(true, mapOf(noor to Outside.Entry(Outside.State.ACCEPTED, 50)))
        val a = DmSnapshot(listOf(theirs), emptyMap(), ReadState.EMPTY, me, outside = accepted)
        assertTrue(a.requests.isEmpty())
        assertTrue(a.threads.any { it.conv == "x:$noor" })
        val blocked = Outside.View(true, mapOf(noor to Outside.Entry(Outside.State.BLOCKED, 50)))
        val b = DmSnapshot(listOf(theirs), emptyMap(), ReadState.EMPTY, me, outside = blocked)
        assertTrue(b.requests.isEmpty())
        assertTrue(b.threads.none { it.conv == "x:$noor" })
        // deleted up to 100: a newer message comes back as a request
        val deleted = Outside.View(true, mapOf(noor to Outside.Entry(Outside.State.DELETED, 150, 100)))
        val newer = theirs.copy(rid = "r2", at = 200)
        val d = DmSnapshot(listOf(theirs, newer), emptyMap(), ReadState.EMPTY, me, outside = deleted)
        assertEquals(listOf("r2"), d.requests.single().let { t -> listOf(t.last.rid) })
    }

    @Test fun pictureOnlyFromTheBelfry() {
        val api = "https://api.belfry.example/api/v1"
        assertEquals("https://api.belfry.example/api/v1/link-preview/image/abc", Outside.picture("https://api.belfry.example/api/v1/link-preview/image/abc", api))
        assertNull(Outside.picture("https://cdn.example/a.png", api))
        assertNull(Outside.picture("http://api.belfry.example/api/v1/link-preview/image/abc", api))
        assertNull(Outside.picture("https://api.belfry.example/api/v1/link-preview/image/abc?u=1", api))
        assertNull(Outside.picture("https://x@api.belfry.example/api/v1/link-preview/image/abc", api))
    }

    @Test fun looksOutside() {
        assertTrue(Outside.looksOutside("noor@harbor.example"))
        assertTrue(Outside.looksOutside("harbor.example"))
        assertFalse(Outside.looksOutside("Noor"))
    }
}
