package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.push.Push
import sh.belfry.core.push.PushNote
import sh.belfry.core.read.ReadState
import sh.belfry.core.read.Unread
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** CH-96: an unverified sender's thread is out of the feed, the counts, the E-mails list, the unread count and push. */
class UnverifiedMailTest {
    private val alice = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val groupsKey = "9".repeat(64)
    private var n = 0
    private val t0 = 1_793_000_000L

    private fun ev(pk: String, at: Long, kind: Int, content: String = "", vararg tags: List<String>): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), pk, at, kind, tags.toList(), content)
    }
    private fun t(vararg v: String) = v.toList()
    private fun world(events: List<Event>) =
        World(events, emptyList(), WorldContext(me = alice, domain = "example.org", communityName = "Example", groupsKey = groupsKey, zone = ZoneId.of("UTC")))
    private fun card(at: Long, from: String, subject: String, auth: String?) = ev(
        groupsKey, at, 9, "**$subject**\n\nText", t("h", "hello"), t("client", "belfry-mail"), t("mail-from", from), t("mail-name", from),
        t("subject", subject), *listOfNotNull(auth?.let { t("belfry-auth", it) }).toTypedArray(),
    )

    private val create = ev(alice, t0 - 100, 9007, "", t("h", "hello"))
    private val good = card(t0, "ana@example.org", "Visiting", "pass")
    private val bad = card(t0 + 10, "billing@paypa1.example", "Confirm your account", "none")
    private val noAuth = card(t0 + 20, "old@example.net", "No auth tag", null)
    private val answered = card(t0 + 30, "lou@example.com", "Rakes", "fail")
    private val answer = ev(groupsKey, t0 + 40, 9, "Yes", t("h", "hello"), t("client", "belfry-mail-out"), t("e", answered.id), t("mail-to", "lou@example.com"), t("subject", "Re: Rakes"), t("sent-by", alice))
    private val chat = ev(bob, t0 + 50, 9, "hi", t("h", "hello"))
    private val w = world(listOf(create, good, bad, noAuth, answered, answer, chat))

    @Test
    fun theIndexSplitsThreads() {
        val mt = w.mailThreads("hello")
        assertEquals(4, mt.list.size)
        // answered by e-mail = verified (the channel wrote to that address)
        assertEquals(listOf(good.id, answered.id), mt.shown.map { it.id })
        assertEquals(listOf(bad.id, noAuth.id), mt.unverified.map { it.id })
        assertEquals(setOf(bad.id, noAuth.id), mt.unverifiedIds)
        assertTrue(w.mailThread("hello", bad.id)!!.unverified)
        assertFalse(w.mailThread("hello", answered.id)!!.unverified)
    }

    @Test
    fun notInTheFeed() {
        val threads = w.feed("hello").filterIsInstance<FeedItem.MailThread>().map { it.t.id }
        assertEquals(listOf(good.id, answered.id), threads)
        val msgs = w.feed("hello").filterIsInstance<FeedItem.Msg>().map { it.m.id }
        assertFalse(bad.id in msgs || noAuth.id in msgs)
    }

    @Test
    fun notUnread() {
        // good, answered, answer (the groups key: not me) and bob's line; never the two unverified
        assertEquals(4, Unread.channel(w, ReadState.EMPTY, "hello", t0 + 100))
    }

    @Test
    fun pushDroppedOnlyWhenKnownUnverified() {
        fun note(ev: String?, type: String = "message") = PushNote(type, "example.org", "#hello", "x", "hello", ev, null)
        assertTrue(Push.fromUnverified(note(bad.id), w))
        assertFalse(Push.fromUnverified(note(good.id), w))
        assertFalse(Push.fromUnverified(note(answered.id), w))
        assertFalse(Push.fromUnverified(note(chat.id), w))
        assertFalse(Push.fromUnverified(note("f".repeat(64)), w)) // not here yet: shown
        assertFalse(Push.fromUnverified(note(null), w))
        assertFalse(Push.fromUnverified(note(bad.id, "dm"), w))
        // a private group's outer id is read through the session's id map
        assertTrue(Push.fromUnverified(note("outer"), w) { if (it == "outer") bad.id else it })
    }
}
