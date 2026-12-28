package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.withId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A channel's log (web ChannelInfo.tsx `logItem`, c6579a0): one line per event, the web's words. */
class ChannelLogTest {
    private val relay = "f".repeat(64)
    private val admin = "a".repeat(64)
    private val member = "b".repeat(64)
    private val now = 1_800_000_000L
    private val g = "garden"

    private fun ev(pk: String, at: Long, kind: Int, tags: List<List<String>>, content: String = ""): Event =
        Event("", pk, at, kind, tags, content).withId()

    private fun world(events: List<Event>) =
        World(events, emptyList(), WorldContext(me = member, domain = "example.org", communityName = "Example", zone = ZoneOffset.UTC))

    private fun line(e: Event, titles: Map<String, String> = emptyMap()): LogItem? = ChannelLog.item(e, titles) { "<" + it.take(2) + ">" }
    private fun h(vararg more: List<String>): List<List<String>> = listOf(listOf("h", g)) + more

    @Test
    fun receiptsAreNeverALine() {
        // receipts.md §2, §3: the group receipt (38576, or the 30078 fallback) and a private group's 8576
        assertNull(line(ev(member, now, 38576, h(listOf("d", g), listOf("delivered", "$now"), listOf("read", "$now")))))
        assertNull(line(ev(member, now, 30078, h(listOf("d", "belfry:receipt:$g"), listOf("read", "off")))))
        assertNull(line(ev(member, now, 8576, h(listOf("delivered", "$now")))))
        assertNotNull(line(ev(member, now, 30078, h(listOf("d", "belfry:web:$g")))), "other settings stay")
    }

    @Test
    fun everyKindHasItsWords() {
        fun words(kind: Int, tags: List<List<String>>, content: String = "") = line(ev(member, now, kind, tags, content))!!.let { it.icon + " " + it.text }
        assertEquals("💬 posted a message", words(9, h(), "Hello   there"))
        assertEquals("⬡ created a group", words(9, h(listOf("pod", "pod-x")), "⬡ New pod"))
        assertEquals("📄 made a proposal", words(9, h(listOf("proposal", "prop-x"))))
        assertEquals("🖼 posted a photo", words(9, h(listOf("imeta", "url https://x/a.jpg", "m image/jpeg"))))
        assertEquals("🖼 posted 2 photos", words(9, h(listOf("imeta", "url https://x/a.jpg", "m image/jpeg"), listOf("imeta", "url https://x/b.jpg", "m image/png"))))
        assertEquals("🎙 posted a recording", words(9, h(listOf("imeta", "url https://x/a.m4a", "m audio/mp4"))))
        assertEquals("📎 posted a file", words(9, h(listOf("imeta", "url https://x/a.pdf", "m application/pdf"))))
        assertEquals("✉️ an e-mail came in", words(9, h(listOf("mail-from", "x@example.org"), listOf("subject", "Hi"))))
        assertEquals("↩️ replied in a thread", words(1111, h(listOf("E", "root"))))
        assertEquals("✏️ edited a message", words(1010, h(listOf("e", "m1"))))
        assertEquals("🎉 reacted", words(7, h(listOf("e", "m1")), "🎉"))
        assertEquals("👍 reacted", words(7, h(listOf("e", "m1")), "+"))
        assertEquals("👍 reacted", words(7, h(listOf("e", "m1")), ":a-long-custom-emoji:"))
        assertEquals("☑️ made a to-do", words(2100, h(), "Book the room"))
        assertEquals("☑️ took a to-do", words(2101, h(listOf("e", "t1"), listOf("action", "claim"))))
        assertEquals("✅ marked a to-do done", words(2101, h(listOf("e", "t1"), listOf("action", "done"))))
        assertEquals("☑️ reopened a to-do", words(2101, h(listOf("e", "t1"), listOf("action", "undone"))))
        assertEquals("💬 commented on a to-do", words(2103, h(listOf("e", "t1")), "On it"))
        assertEquals("👋 added someone", words(9000, h(listOf("p", admin, "member"))))
        assertEquals("👋 made someone an admin", words(9000, h(listOf("p", admin, "admin"))))
        assertEquals("🚪 removed someone", words(9001, h(listOf("p", admin))))
        assertEquals("🙋 asked to join", words(9021, h(), "Because"))
        assertEquals("🚪 left", words(9022, h()))
        assertEquals("⚙️ changed the channel", words(9002, h(listOf("name", "garden"))))
        assertEquals("✨ created the channel", words(9007, h()))
        assertEquals("📌 pinned a message", words(1985, h(listOf("L", "belfry/pin"), listOf("l", "pinned", "belfry/pin"), listOf("e", "m1"))))
        assertEquals("✅ checked someone in", words(1985, h(listOf("L", "belfry/attendance"), listOf("l", "attended", "belfry/attendance"), listOf("p", admin))))
        assertEquals("🏷 marked someone not there", words(1985, h(listOf("L", "belfry/attendance"), listOf("l", "absent", "belfry/attendance"), listOf("p", admin))))
        assertEquals("🏷 labelled something organiser", words(1985, h(listOf("L", "x"), listOf("l", "organiser", "x"))))
        assertEquals("# changed the pinned topics", words(1985, h(listOf("L", "#t"), listOf("l", "garden", "#t"))))
        assertEquals("⚙️ changed a setting", words(30078, h(listOf("d", "belfry:inbox"))))
        assertEquals("📅 set the event", words(31923, h(listOf("d", "2026-abc123"), listOf("title", "Garden day"))))
        assertEquals("👥 set the meeting", words(31923, h(listOf("d", "2026-abc123"), listOf("t", "meeting"))))
        assertEquals("📅 answered going", words(31925, h(listOf("status", "accepted"))))
        assertEquals("📅 answered can't go", words(31925, h(listOf("status", "declined"))))
        assertEquals("📅 answered maybe", words(31925, h(listOf("status", "tentative"))))
        assertEquals("• kind 4242", words(4242, h()))
    }

    @Test
    fun whatIsLeftOutAndWhereALineLeads() {
        // heartbeats and "seen" markers are no news
        assertNull(line(ev(member, now, 2101, h(listOf("e", "t1"), listOf("action", "working")))))
        assertNull(line(ev(member, now, 2101, h(listOf("e", "t1"), listOf("action", "idle")))))
        assertNull(line(ev(member, now, 30078, h(listOf("d", "seen:garden")))))

        val msg = ev(member, now, 9, h(), "  Watering   rota:\nMon Joris ")
        val l = line(msg)!!
        assertEquals("Watering rota: Mon Joris", l.detail)
        assertEquals(LogGo.Message(msg.id), l.go)
        assertEquals(LogGo.Thread("root"), line(ev(member, now, 1111, h(listOf("E", "root"))))!!.go)
        assertEquals(LogGo.Message("m1"), line(ev(member, now, 7, h(listOf("e", "m1")), "🎉"))!!.go)
        assertNull(line(ev(member, now, 7, h(), "🎉"))!!.go)
        assertEquals(LogGo.Todos, line(ev(member, now, 2100, h(), "x"))!!.go)
        assertEquals(LogGo.Members, line(ev(relay, now, 9000, h(listOf("p", admin))))!!.go)
        // a to-do step says which to-do; someone added is named
        assertEquals("Book the room", line(ev(member, now, 2101, h(listOf("e", "t1"), listOf("action", "done"))), mapOf("t1" to "Book the room"))!!.detail)
        assertEquals("<aa>", line(ev(relay, now, 9000, h(listOf("p", admin))))!!.detail)
        assertEquals("garden · Beds and compost", line(ev(admin, now, 9002, h(listOf("name", "garden"), listOf("about", "Beds and compost"))))!!.detail)
        // cut on one line
        assertEquals(60, ChannelLog.short("x".repeat(100), 60).length)
        assertTrue(ChannelLog.short("x".repeat(100), 60).endsWith("…"))
        assertEquals("a b", ChannelLog.short(" a \n\t b "))
    }

    @Test
    fun theLogOfAChannelNewestFirst() {
        val made = ev(admin, now - 5000, 9007, h())
        val meta = ev(relay, now - 4999, 39000, listOf(listOf("d", g), listOf("name", "garden")))
        val joined = ev(relay, now - 4990, 9000, h(listOf("p", member)))
        val todo = ev(member, now - 4000, 2100, h(listOf("t", World.listIdFor(g))), "Book the room")
        val done = ev(admin, now - 3000, 2101, h(listOf("t", World.listIdFor(g)), listOf("e", todo.id), listOf("action", "done")))
        val beat = ev(admin, now - 3500, 2101, h(listOf("t", World.listIdFor(g)), listOf("e", todo.id), listOf("action", "working")))
        val seen = ev(member, now - 2000, 30078, h(listOf("d", "seen:$g")))
        val elsewhere = ev(member, now - 1000, 9, listOf(listOf("h", "kitchen")), "Soup")
        val msg = ev(member, now - 500, 9, h(), "Hello")
        val w = world(listOf(msg, made, meta, joined, todo, beat, done, seen, elsewhere))
        val log = w.channelLog(g)
        assertEquals(listOf(msg.id, done.id, todo.id, joined.id, made.id), log.map { it.ev.id })
        assertEquals("Book the room", log[1].detail)
        // the relay signs joins itself: its key reads as the community
        assertEquals("Example", w.logWho(g, relay))
        assertEquals(w.displayName(admin), w.logWho(g, admin))
        assertEquals(2, w.channelLog(g, limit = 2).size)
        assertTrue(w.channelLog("nowhere").isEmpty())
    }

    /** The belfry's docs/moderation.md, "The Activity log": who deleted whose message. */
    @Test
    fun aDeletionSaysWhoAndWhose() {
        val key = "9".repeat(64); val ana = "1".repeat(64); val sam = "2".repeat(64); val nobody = "3".repeat(64)
        fun named(pk: String, name: String) = ev(pk, now - 9000, 0, emptyList(), "{\"name\":\"$name\"}")
        val target = "e".repeat(64)
        fun said(signer: String, vararg tags: List<String>, held: Event? = null, community: String = "Example"): String? {
            val x = ev(signer, now, 9005, h(listOf("e", held?.id ?: target)) + tags)
            val w = World(listOfNotNull(named(ana, "Ana"), named(sam, "Sam"), held, x), emptyList(),
                WorldContext(me = member, domain = "example.org", communityName = community, groupsKey = key, zone = ZoneOffset.UTC))
            return w.channelLog(g).singleOrNull { it.ev.kind == 9005 }?.let { w.logWho(g, it.ev) + " " + it.text }
        }
        fun by(pk: String) = listOf("by", pk)
        fun p(pk: String) = listOf("p", pk)
        fun k(n: Int) = listOf("k", "$n")
        val thread = listOf("thread", "1")
        assertEquals("Sam deleted a message by Ana", said(key, by(sam), p(ana), k(9)))
        assertEquals("Sam deleted a to-do by Ana", said(key, by(sam), p(ana), k(2100)))
        assertEquals("Sam deleted a thread by Ana", said(key, by(sam), p(ana), k(9), thread))
        assertEquals("Ana deleted their message", said(key, by(ana), p(ana), k(9)))
        assertEquals("Ana deleted their to-do", said(key, by(ana), p(ana), k(2100)))
        assertEquals("You deleted your message", said(key, by(member), p(member), k(9)))
        assertEquals("You deleted a message by Ana", said(key, by(member), p(ana), k(9)))
        assertEquals("Sam deleted your message", said(key, by(sam), p(member), k(9)))
        assertEquals("Sam deleted your to-do", said(key, by(sam), p(member), k(2100)))
        assertEquals("Sam deleted your thread", said(key, by(sam), p(member), k(9), thread))
        // by its kind
        assertEquals("Sam deleted a message by Ana", said(key, by(sam), p(ana), k(1111)))
        assertEquals("Sam deleted a comment by Ana", said(key, by(sam), p(ana), k(2103)))
        assertEquals("Sam deleted a reaction by Ana", said(key, by(sam), p(ana), k(7)))
        assertEquals("Sam deleted an edit by Ana", said(key, by(sam), p(ana), k(1010)))
        assertEquals("Sam deleted a note by Ana", said(key, by(sam), p(ana), k(30023)))
        assertEquals("Sam deleted something", said(key, by(sam), p(ana), k(31923)), "no word for a calendar event")
        // what the groups key posted: an e-mail, unless the event held here is not one
        assertEquals("Sam deleted an e-mail", said(key, by(sam), p(key), k(9)))
        val mail = ev(key, now - 900, 9, h(listOf("client", "belfry-mail"), listOf("mail-from", "x@example.org")), "Dear all")
        assertEquals("Sam deleted an e-mail", said(key, by(sam), p(key), k(9), held = mail))
        val own = ev(key, now - 900, 9, h(), "Welcome")
        assertEquals("Sam deleted a message by Example", said(key, by(sam), p(key), k(9), held = own))
        assertEquals("Sam deleted a message by the belfry", said(key, by(sam), p(key), k(9), held = own, community = ""))
        assertEquals("Sam deleted a thread", said(key, by(sam), p(key), k(9), thread))
        // no line: a part of a larger deletion; the belfry's own housekeeping
        assertNull(said(key, by(sam), p(ana), k(9), listOf("part", target)))
        assertNull(said(key, p(ana), k(9)))
        assertNull(said(key, by("not a key"), p(ana), k(9)))
        // by anybody else: its signer, whatever its `by` says
        assertEquals("Ana deleted a message by Sam", said(ana, by(sam), p(sam), k(9)))
        assertEquals("Ana deleted a message", said(ana))
        // never a key for a name
        assertEquals("Sam deleted a message by somebody", said(key, by(sam), p(nobody), k(9)))
        assertEquals("Somebody deleted a message by Ana", said(key, by(nobody), p(ana), k(9)))
    }

    /** An author's own kind 5 reads as a 9005 whose `by` is its `p`. */
    @Test
    fun anAuthorsOwnDeletion() {
        fun said(signer: String, vararg tags: List<String>, held: Event? = null): String? {
            val x = ev(signer, now, 5, h(listOf("e", held?.id ?: "e".repeat(64))) + tags)
            val w = world(listOfNotNull(ev(admin, now - 9000, 0, emptyList(), "{\"name\":\"Ana\"}"), held, x))
            return w.channelLog(g).singleOrNull { it.ev.kind == 5 }?.let { w.logWho(g, it.ev) + " " + it.text }
        }
        assertEquals("Ana deleted their message", said(admin))
        assertEquals("You deleted your message", said(member))
        assertEquals("Ana deleted their to-do", said(admin, listOf("k", "2100")))
        assertEquals("Ana took back a reaction", said(admin, listOf("k", "7")))
        assertEquals("You took back a reaction", said(member, listOf("k", "7")))
        // without a `k`: what the event held here is
        assertEquals("Ana deleted their message", said(admin, held = ev(admin, now - 9, 1111, h(), "Yes")))
        assertEquals("Ana deleted their comment", said(admin, held = ev(admin, now - 9, 2103, h(listOf("e", "t1")), "Yes")))
        assertEquals("Ana took back a reaction", said(admin, held = ev(admin, now - 9, 7, h(listOf("e", "m1")), "🎉")))
        assertEquals("Ana deleted something", said(admin, listOf("a", "30078:$admin:drop:tok")), "a file link is no message")
        assertNull(said(admin, held = ev(member, now - 9, 9, h(), "Hello")), "another person's: nothing was deleted")
    }

    /** MSG-24: the log says who deleted something, never what it said. */
    @Test
    fun whatWasDeletedKeepsItsLineWithoutItsWords() {
        val list = listOf("t", World.listIdFor(g))
        val msg = ev(member, now - 900, 9, h(), "Secret soup")
        val edit = ev(member, now - 890, 1010, h(listOf("e", msg.id)), "Secret stew")
        val mail = ev(admin, now - 880, 9, h(listOf("mail-from", "x@example.org"), listOf("subject", "Secret offer")), "Dear all")
        val reply = ev(member, now - 870, 1111, h(listOf("E", mail.id), listOf("e", mail.id)), "Secret answer")
        val todo = ev(member, now - 860, 2100, h(list, listOf("imeta", "url https://x/secret.pdf", "m application/pdf")), "Secret errand https://x/secret.pdf")
        val said = ev(admin, now - 850, 2103, h(list, listOf("e", todo.id)), "Secret comment")
        val done = ev(admin, now - 840, 2101, h(list, listOf("e", todo.id), listOf("action", "done")))
        val event = ev(member, now - 830, 31923, h(listOf("d", "2026-abc123"), listOf("title", "Secret party")))
        val all = listOf(msg, edit, mail, reply, todo, said, done, event)
        fun del(pk: String, kind: Int, vararg of: Event) = ev(pk, now, kind, h() + of.map { listOf("e", it.id) })
        fun log(vararg more: Event) = world(all + more).channelLog(g).filter { it.ev.kind != 5 && it.ev.kind != 9005 }
        fun silent(vararg more: Event) = log(*more).filter { it.gone }.map { it.ev.id }.toSet()

        assertEquals(emptySet(), silent())
        assertEquals("Secret errand https://x/secret.pdf", log().single { it.ev.id == todo.id }.detail)
        // somebody else's kind 5 hides nothing; the author's hides the message and its edit
        assertEquals(emptySet(), silent(del(admin, 5, msg, todo)))
        assertEquals(setOf(msg.id, edit.id), silent(del(member, 5, msg)))
        assertEquals(setOf(event.id), silent(ev(member, now, 5, h(listOf("a", "31923:$member:2026-abc123")))), "by its address")
        // a to-do: its title, its files, its comments, its steps; also by its author's own delete
        val aTodo = setOf(todo.id, said.id, done.id)
        assertEquals(aTodo, silent(del(member, 5, todo)))
        val own = ev(member, now, 2101, h(list, listOf("e", todo.id), listOf("action", "delete")))
        assertEquals(aTodo + own.id, silent(own))
        assertEquals(emptySet(), silent(ev(admin, now, 2101, h(list, listOf("e", todo.id), listOf("action", "delete")))), "not its author")
        // a steward's 9005 counts for all: every line is there, none says a word nor leads anywhere
        val left = log(del(relay, 9005, msg, mail, reply, todo, event))
        assertEquals(all.map { it.id }.toSet(), left.map { it.ev.id }.toSet())
        assertTrue(left.all { it.gone && it.detail == null && it.go == null && "Secret" !in it.text })
        assertEquals(setOf("posted a message", "edited a message", "an e-mail came in", "replied in a thread", "made a to-do", "commented on a to-do", "marked a to-do done", "set the event"), left.map { it.text }.toSet())
    }

    @Test
    fun theLatestTodosOpenOnesFirst() {
        fun task(id: String, at: Long, done: Boolean) = Task(id, id, member, null, done, false, emptyList(), at = at)
        val tasks = (1..25).map { task("t$it", now + it, done = it % 2 == 0) }
        val latest = latestTasks(tasks)
        assertEquals(20, latest.size)
        // the 20 newest (t6…t25): the open ones first, newest first in each
        assertEquals("t25", latest.first().id)
        assertEquals(listOf(false, true), latest.map { it.done }.distinct())
        assertEquals("t24", latest.first { it.done }.id)
        assertTrue(latest.none { it.id == "t5" })
    }

    @Test
    fun anEventAsIndentedJson() {
        val e = ev(member, now, 9, h(listOf("t", "garden")), "He said \"hi\"\n")
        val back = Event.fromJson(parseJsonOrNull(e.prettyJson())!!)
        assertNotNull(back)
        assertEquals(e.id, back.id)
        assertEquals(e.tags, back.tags)
        assertEquals(e.content, back.content)
        assertTrue(e.prettyJson().contains("\n  \"kind\": 9,\n"))
        assertTrue(ev(member, now, 9, emptyList()).prettyJson().contains("\"tags\": [],"))
    }
}
