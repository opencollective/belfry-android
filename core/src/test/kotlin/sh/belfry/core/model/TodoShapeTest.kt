package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.Target
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The to-do in one shape: the due date (read, set, cleared by the author's 1010) and its conversation's words. */
class TodoShapeTest {
    private val ana = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val g = "garden"
    private var n = 0
    private val t0 = Instant.parse("2026-11-22T08:00:00Z").epochSecond
    /** Sat 28 Nov 2026, 9 AM UTC */
    private val sat9 = Instant.parse("2026-11-28T09:00:00Z").epochSecond

    private fun world(events: List<Event>, me: String = ana) =
        World(events, emptyList(), WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC")), null)

    private fun signed(d: Draft, who: String, at: Long): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), who, at, d.kind, d.tags, d.content)
    }

    private fun profile(who: String, name: String) = Event("f".repeat(63) + who[0], who, t0 - 100, 0, emptyList(), "{\"name\":\"$name\"}")

    private val made = signed(Actions.addTask(g, "Bring the extension cable", from = "9".repeat(64)), ana, t0)
    private fun task(events: List<Event>, me: String = ana) = world(listOf(made) + events, me).tasks(g).single()

    @Test fun dueLabels() {
        val utc = ZoneId.of("UTC")
        assertEquals("Sat 28 Nov, 9 AM", TodoShape.dueLabel(sat9, utc, t0))
        assertEquals("Sat 28 Nov, 9:30 PM", TodoShape.dueLabel(sat9 + 12 * 3600 + 1800, utc, t0))
        assertEquals("Sat 28 Nov, 12 PM", TodoShape.dueLabel(sat9 + 3 * 3600, utc, t0))
        assertEquals("Fri 1 Jan 2027, 12 AM", TodoShape.dueLabel(Instant.parse("2027-01-01T00:00:00Z").epochSecond, utc, t0))
        assertEquals("Sat 28 Nov", TodoShape.dayLabel(sat9, utc, t0))
    }

    @Test fun setKeepsEveryOtherTagAndClears() {
        val set = Actions.setTaskDue(made, "Bring the extension cable", sat9)
        assertEquals(1010, set.kind)
        assertEquals("Bring the extension cable", set.content)
        // the 2100's tags (t, h, q) are all there, then e, k and the due
        for (tag in made.tags) assertTrue(tag in set.tags, "kept $tag")
        assertEquals(listOf("e", made.id), set.tags.first { it[0] == "e" })
        assertEquals(listOf("k", "2100"), set.tags.first { it[0] == "k" })
        assertEquals(listOf("due", sat9.toString()), set.tags.first { it[0] == "due" })
        // a 2100 that already had a due: the old one is replaced, never doubled
        val withDue = signed(Draft(sh.belfry.core.outbox.Target.GROUPS, 2100, "X", made.tags + listOf(listOf("due", "123"))), ana, t0)
        assertEquals(1, Actions.setTaskDue(withDue, "X", sat9).tags.count { it[0] == "due" })
        val clear = Actions.setTaskDue(made, "Bring the extension cable", null)
        assertFalse(clear.tags.any { it[0] == "due" })
    }

    @Test fun dueReadFromTheNewestEditByAnyone() {
        assertNull(task(emptyList()).due)
        val e1 = signed(Actions.setTaskDue(made, made.content, sat9), ana, t0 + 10)
        assertEquals(sat9, task(listOf(e1)).due)
        // CH-106: anyone's edit counts
        val bobs = signed(Actions.setTaskDue(made, made.content, sat9 + 3600), bob, t0 + 20)
        assertEquals(sat9 + 3600, task(listOf(e1, bobs)).due)
        // a newer edit without a due clears it
        val e2 = signed(Actions.setTaskDue(made, made.content, null), ana, t0 + 30)
        assertNull(task(listOf(e1, bobs, e2)).due)
        // order of arrival does not matter: newest created_at wins
        assertNull(task(listOf(e2, e1)).due)
        // a due on the 2100 itself
        val direct = signed(Draft(sh.belfry.core.outbox.Target.GROUPS, 2100, "Y", listOf(listOf("t", World.listIdFor(g)), listOf("h", g), listOf("due", sat9.toString()))), ana, t0)
        assertEquals(sat9, world(listOf(direct)).tasks(g).single().due)
    }

    @Test fun doneAt() {
        val done = signed(Actions.taskAction(g, made.id, "done"), bob, t0 + 50)
        assertEquals(t0 + 50, task(listOf(done)).doneAt)
        val reopened = signed(Actions.taskAction(g, made.id, "undone"), bob, t0 + 60)
        assertNull(task(listOf(done, reopened)).doneAt)
    }

    /** CH-101: a to-do comment carries mentions and files exactly as a kind 9; an older one without tags still reads. */
    @Test fun commentCarriesMentionsAndFiles() {
        val npub = sh.belfry.core.crypto.Bech32.npub(bob)
        val d = Actions.commentTask(g, made.id, "Ask nostr:$npub please")
        assertEquals(2103, d.kind)
        assertTrue(listOf("e", made.id) in d.tags)
        assertTrue(listOf("p", bob) in d.tags, "one p per person mentioned")
        assertEquals(2000, Actions.commentTask(g, made.id, "x".repeat(2500)).content.length)
        // as the outbox sends it with a picture: the imeta, and its URL in the text
        val url = "https://files.belfry.example/abc.jpg"
        val withFile = d.copy(content = d.content + "\n" + url, tags = d.tags + listOf(listOf("imeta", "url $url", "m image/jpeg", "size 10", "dim 640x480", "alt a.jpg")))
        val old = signed(Draft(Target.GROUPS, 2103, "Plain old comment", listOf(listOf("e", made.id), listOf("t", World.listIdFor(g)), listOf("h", g))), ana, t0 + 40)
        val w = world(listOf(made, signed(withFile, ana, t0 + 30), old))
        val comments = w.todoLines(g, made.id, t0).filter { it.what == "comment" }
        assertEquals(2, comments.size)
        assertEquals("Ask nostr:$npub please", comments[0].comment, "the file's URL is not in the words")
        assertEquals(listOf(url), comments[0].media.map { it.url })
        assertEquals(640, comments[0].media[0].w)
        assertEquals("Plain old comment", comments[1].comment)
        assertTrue(comments[1].media.isEmpty())
    }

    /**
     * CH-101 (the lead 2026-12-14): a 2103 written by the web (chat 87a5615: e, t, h, then mentionTags = p, then the file's
     * imeta with its URL in the text) reads here; and ours reads by the web's rules (model.ts parseMedia: imeta url / m /
     * alt / dim, the text without the files' URLs, trimmed; mentions = the p tags and nostr:npub in the text).
     */
    @Test fun aWebCommentReadsHereAndOursByTheWebsRules() {
        val npub = sh.belfry.core.crypto.Bech32.npub(bob)
        val url = "https://files.belfry.example/5f1d.png"
        val web = Event("e".repeat(64), ana, t0 + 30, 2103,
            listOf(listOf("e", made.id), listOf("t", World.listIdFor(g)), listOf("h", g), listOf("p", bob),
                listOf("imeta", "url $url", "m image/png", "x " + "a".repeat(64), "size 1234", "dim 480x360", "alt shelf.png")),
            "Thanks nostr:$npub\n$url")
        val here = world(listOf(made, web)).todoLines(g, made.id, t0).single { it.what == "comment" }
        assertEquals("Thanks nostr:$npub", here.comment)
        assertEquals(Media(url, "image/png", "shelf.png", 480, 360), here.media.single())
        // ours, as the outbox sends it, read by the web's rules
        val d = Actions.commentTask(g, made.id, "Thanks nostr:$npub")
        val ours = signed(d.copy(content = d.content + "\n" + url, tags = d.tags + listOf(listOf("imeta", "url $url", "m image/png", "size 1234", "x " + "a".repeat(64), "dim 480x360", "alt shelf.png"))), ana, t0 + 40)
        fun webParse(e: Event): Triple<String, List<Map<String, String>>, List<String>> {
            val media = e.tags.filter { it.firstOrNull() == "imeta" && "purpose preview" !in it }.map { t -> t.drop(1).associate { p -> p.substringBefore(' ') to p.substringAfter(' ') } }.filter { it["url"]?.startsWith("https:") == true }
            var text = e.content
            for (m in media) text = text.split(m.getValue("url")).joinToString("")
            return Triple(text.trim(), media, e.tags.filter { it.firstOrNull() == "p" }.map { it[1] })
        }
        val (text, media, ps) = webParse(ours)
        assertEquals("Thanks nostr:$npub", text)
        assertEquals(url, media.single()["url"]); assertEquals("image/png", media.single()["m"]); assertEquals("480x360", media.single()["dim"])
        assertEquals(listOf(bob), ps, "one p per person mentioned")
        assertEquals(listOf("e", made.id), ours.tags.first(), "the to-do first, as the web writes it")
        assertEquals(webParse(web).first, text, "both read the same words")
    }

    @Test fun conversationWords() {
        val evs = listOf(
            profile(ana, "Ana Silva"), profile(bob, "Sam Rivera"), made,
            signed(Actions.setTaskDue(made, made.content, sat9), ana, t0 + 10),
            signed(Actions.assignTask(g, made.id, bob, ana), ana, t0 + 20),
            signed(Actions.commentTask(g, made.id, "Found it, it's by the door."), bob, t0 + 30),
            signed(Actions.taskAction(g, made.id, "working"), bob, t0 + 35),
            signed(Actions.taskAction(g, made.id, "done"), bob, t0 + 40),
            signed(Actions.taskAction(g, made.id, "undone"), ana, t0 + 50),
            signed(Actions.setTaskDue(made, made.content, null), ana, t0 + 60),
        )
        val w = world(evs, me = "c".repeat(64))
        val lines = w.todoLines(g, made.id, t0).map { (w.displayName(it.who) + " " + (it.words ?: ": " + it.comment)) }
        assertEquals(
            listOf(
                "Ana Silva made this to-do",
                "Ana Silva set the due date to Sat 28 Nov, 9 AM",
                "Ana Silva gave it to Sam Rivera",
                "Sam Rivera : Found it, it's by the door.",
                "Sam Rivera started it",
                "Sam Rivera marked it done",
                "Ana Silva reopened it",
                "Ana Silva cleared the due date",
            ),
            lines,
        )
        // seen by Sam: "gave it to you"
        assertEquals("gave it to you", world(evs, me = bob).todoLines(g, made.id, t0)[2].words)
    }

    @Test fun logLine() {
        val e = signed(Actions.setTaskDue(made, made.content, sat9), ana, t0 + 10)
        assertEquals("edited a to-do", ChannelLog.item(e, emptyMap()) { "x" }?.text)
    }

    /** CH-106: anyone edits it; the newest version shows, what isn't changed is kept, every version can be seen and is in the feed. */
    @Test fun anyoneEditsAndEveryVersionStays() {
        val img = listOf("imeta", "url https://files.example.org/9f2c.jpg", "m image/jpeg", "alt gate.jpg")
        val first = signed(Draft(sh.belfry.core.outbox.Target.GROUPS, 2100, "Fix the gate\nhttps://files.example.org/9f2c.jpg", Actions.addTask(g, "x").tags + listOf(img)), ana, t0)
        val e1 = signed(Actions.editTask(first, first, "Fix the gate", sat9, "The left hinge."), bob, t0 + 10)
        val w1 = world(listOf(first, e1))
        val e2 = signed(Actions.editTask(first, w1.taskCurrent(g, first.id)!!, "Fix the garden gate", sat9, "The left hinge."), ana, t0 + 20)
        assertEquals(1, e2.tags.count { it[0] == "e" }); assertEquals(1, e2.tags.count { it[0] == "k" })
        val w = world(listOf(first, e2, e1))
        val t = w.tasks(g).single()
        assertEquals("Fix the garden gate", t.title)
        assertEquals("The left hinge.", t.description)
        assertEquals(sat9, t.due)
        assertEquals(listOf("https://files.example.org/9f2c.jpg"), t.media.map { it.url })
        assertEquals(listOf("Fix the gate", "Fix the gate", "Fix the garden gate"), w.todoVersions(g, t.id).map { it.title })
        assertEquals(
            listOf("made this to-do", "changed the description", "set the due date to Sat 28 Nov, 9 AM", "renamed it"),
            w.todoLines(g, t.id, t0).map { it.words },
        )
        assertEquals(listOf(ana, bob, bob, ana), w.todoLines(g, t.id, t0).map { it.who })
        // an edit sent from another place changes nothing
        val foreign = signed(Draft(sh.belfry.core.outbox.Target.GROUPS, 1010, "Taken over", listOf(listOf("h", "elsewhere"), listOf("e", t.id), listOf("k", "2100"))), bob, t0 + 30)
        assertEquals("Fix the garden gate", world(listOf(first, e1, e2, foreign)).tasks(g).single().title)
    }

    /** CH-118: everybody's says who did it and when, also after it was given to one person. */
    @Test fun everybodysDonesInTheFeed() {
        val evs = listOf(
            made, signed(Actions.assignEverybody(g, made.id), ana, t0 + 10),
            signed(Actions.taskAction(g, made.id, "done"), bob, t0 + 20), signed(Actions.taskAction(g, made.id, "undone"), bob, t0 + 30),
            signed(Actions.taskAction(g, made.id, "done"), ana, t0 + 40), signed(Actions.assignTask(g, made.id, bob, ana), ana, t0 + 50),
            signed(Actions.taskAction(g, made.id, "done"), bob, t0 + 60),
        )
        val words = world(evs, me = "c".repeat(64)).todoLines(g, made.id, t0).map { it.words }
        assertEquals(listOf(TodoEverybody.GAVE, TodoEverybody.DID_IT, TodoEverybody.TOOK_BACK, TodoEverybody.DID_IT), words.subList(1, 5))
        assertEquals("marked it done", words.last())
    }

    @Test fun aLongDescriptionFoldsAtAWord() {
        assertNull(TodoShape.folded("The left hinge."))
        val link = "https://app.example.org/p/" + "a".repeat(200)
        assertNull(TodoShape.folded("Meeting notes of today\n" + link.take(95)))
        // eight steps of two rows: the first whole, the next cut after a word
        val step = "turn the heap, take out what has not rotted, and put it back in the bin on the right."
        val f = TodoShape.folded((1..8).joinToString("\n\n") { "Step $it: $step" })!!
        assertEquals("Step 1: $step", f.lines().first())
        assertTrue(f.endsWith(" …") && f.lines().last().removeSuffix(" …").let { ("Step 3: $step").startsWith(it) || ("Step 2: $step").startsWith(it) }, f)
        // an address is never cut
        assertEquals("$link …", TodoShape.folded("$link and more"))
        assertEquals("a\nb\nc\nd …", TodoShape.folded("a\nb\nc\nd\ne"))
        assertNull(TodoShape.folded("a\nb\nc\nd"))
    }

    @Test fun whatIsAttached() {
        fun m(url: String, mime: String, name: String? = null) = Media(url, mime, name)
        val c = TodoFiles.counts(listOf(m("https://x.example/a.jpg", "image/jpeg"), m("https://x.example/b.pdf", "application/pdf"), m("https://x.example/c.png", "image/png")))
        assertEquals(2, c.pictures); assertEquals("1 PDF", c.fileText)
        assertEquals("2 pictures and a file", TodoFiles.words(listOf(m("https://x.example/a.jpg", "image/jpeg"), m("https://x.example/b.pdf", "application/pdf"), m("https://x.example/c.png", "image/png"))))
        val lines = listOf(TodoLine("1", ana, 1, null, "see https://x.example/a.jpg", "comment"), TodoLine("2", ana, 2, null, "", "comment", listOf(m("https://x.example/b.pdf", "application/pdf"))))
        assertEquals(listOf("https://x.example/b.pdf", "https://x.example/a.jpg"), todoAttachments(listOf(m("https://x.example/b.pdf", "application/pdf")), lines).map { it.url })
    }
}
