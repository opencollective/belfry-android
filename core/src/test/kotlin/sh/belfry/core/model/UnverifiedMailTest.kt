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

    /** CH-99 (the lead): the face follows the e-mails' own belfry-auth pass, never Not spam or an answer. */
    @Test
    fun theFaceFollowsTheProof() {
        assertTrue(w.mailThread("hello", good.id)!!.senderVerified)
        assertFalse(w.mailThread("hello", bad.id)!!.senderVerified)
        assertFalse(w.mailThread("hello", noAuth.id)!!.senderVerified)
        // answered: shown in the channel, but a forged From still gets the grey face
        assertFalse(w.mailThread("hello", answered.id)!!.unverified)
        assertFalse(w.mailThread("hello", answered.id)!!.senderVerified)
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

    private fun sender(pk: String, at: Long, value: String, card: String, ns: String = MailInbox.SENDER_NS) =
        ev(pk, at, 1985, "", t("h", "hello"), t("L", ns), t("l", value, ns), t("e", card))

    @Test
    fun notSpamCountsOnlyFromThoseWhoMay() {
        val steward = alice // the channel's maker
        val admin = "d".repeat(64)
        fun w2(vararg extra: Event) = World(listOf(create, good, bad, noAuth, answered, answer, chat) + extra, emptyList(),
            WorldContext(me = alice, domain = "example.org", communityName = "Example", communityAdmins = setOf(admin), groupsKey = groupsKey, zone = ZoneId.of("UTC")))
        // a member's label is ignored; a steward's, a belfry admin's or the groups key's counts
        assertTrue(w2(sender(bob, t0 + 100, "accepted", bad.id)).mailThread("hello", bad.id)!!.unverified)
        for (who in listOf(steward, admin, groupsKey)) {
            val w = w2(sender(who, t0 + 100, "accepted", bad.id))
            assertFalse(w.mailThread("hello", bad.id)!!.unverified, who)
            assertTrue(bad.id in w.mailThreads("hello").shown.map { it.id })
            assertTrue(bad.id in w.feed("hello").filterIsInstance<FeedItem.MailThread>().map { it.t.id })
            // the sender itself stays unverified on its e-mail
            assertFalse(w.mailThread("hello", bad.id)!!.mails.single().verified)
        }
        // the old namespace does nothing
        assertTrue(w2(sender(steward, t0 + 100, "accepted", bad.id, ns = "belfry/inbox")).mailThread("hello", bad.id)!!.unverified)
        // "unverified" takes it back; latest wins, the lower id on a tie
        assertTrue(w2(sender(steward, t0 + 100, "accepted", bad.id), sender(admin, t0 + 200, "unverified", bad.id)).mailThread("hello", bad.id)!!.unverified)
        val x = sender(steward, t0 + 300, "accepted", bad.id); val y = sender(admin, t0 + 300, "unverified", bad.id)
        val first = if (x.id < y.id) "accepted" else "unverified"
        assertEquals(first == "unverified", w2(x, y).mailThread("hello", bad.id)!!.unverified)
        // only that thread
        assertTrue(w2(sender(steward, t0 + 100, "accepted", bad.id)).mailThread("hello", noAuth.id)!!.unverified)
    }

    @Test
    fun theLabel() {
        val d = Actions.acceptMailSender("hello", bad.id)
        assertEquals(1985, d.kind)
        assertEquals(listOf(t("h", "hello"), t("L", "belfry/mail-sender"), t("l", "accepted", "belfry/mail-sender"), t("e", bad.id)), d.tags)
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
