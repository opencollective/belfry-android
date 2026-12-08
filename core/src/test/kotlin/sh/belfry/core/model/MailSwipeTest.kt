package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import java.time.ZoneId
import sh.belfry.core.model.MailSwipe.Action as A
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An e-mail thread's row swipes like the iPhone's (Xavier 2026-12-08; iOS MailSwipe.swift at ee06571). */
class MailSwipeTest {
    private val me = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val groupsKey = "9".repeat(64)
    private var n = 0
    private val t0 = 1_793_000_000L

    @Test
    fun towardTheEndMeThenSomeoneElse() {
        assertEquals(listOf(A.ME, A.ELSE), MailSwipe.leading(CardStatus.OPEN, null, me, mayWrite = true))
        assertEquals(listOf(A.ME, A.ELSE), MailSwipe.leading(CardStatus.WAITING, bob, me, mayWrite = true))
        // already mine: only the people list
        assertEquals(listOf(A.ELSE), MailSwipe.leading(CardStatus.OPEN, me, me, mayWrite = true))
        // never on a closed thread, never for someone who may not write here
        assertEquals(emptyList(), MailSwipe.leading(CardStatus.CLOSED, null, me, mayWrite = true))
        assertEquals(emptyList(), MailSwipe.leading(CardStatus.OPEN, null, me, mayWrite = false))
    }

    @Test
    fun towardTheStartCloseThenDeleteForStewards() {
        assertEquals(listOf(A.CLOSE, A.DELETE), MailSwipe.trailing(CardStatus.OPEN, mayWrite = true, steward = true))
        assertEquals(listOf(A.REOPEN, A.DELETE), MailSwipe.trailing(CardStatus.CLOSED, mayWrite = true, steward = true))
        assertEquals(listOf(A.CLOSE), MailSwipe.trailing(CardStatus.WAITING, mayWrite = true, steward = false))
        assertEquals(emptyList(), MailSwipe.trailing(CardStatus.OPEN, mayWrite = false, steward = true))
        assertEquals(listOf("Me", "Someone else…", "Close", "Reopen", "Delete"), A.entries.map { it.word })
    }

    @Test
    fun theDistanceChoosesTheStage() {
        val lead = listOf(A.ME, A.ELSE)
        val trail = listOf(A.CLOSE, A.DELETE)
        assertNull(MailSwipe.chosen(79f, 80f, 190f, lead, trail))
        assertEquals(A.ME, MailSwipe.chosen(80f, 80f, 190f, lead, trail))
        assertEquals(A.ME, MailSwipe.chosen(189f, 80f, 190f, lead, trail))
        assertEquals(A.ELSE, MailSwipe.chosen(190f, 80f, 190f, lead, trail))
        assertEquals(A.CLOSE, MailSwipe.chosen(-100f, 80f, 190f, lead, trail))
        assertEquals(A.DELETE, MailSwipe.chosen(-400f, 80f, 190f, lead, trail))
        // one stage only: far is still the first
        assertEquals(A.CLOSE, MailSwipe.chosen(-400f, 80f, 190f, lead, listOf(A.CLOSE)))
        assertEquals(A.ELSE, MailSwipe.chosen(400f, 80f, 190f, listOf(A.ELSE), trail))
        // a side with nothing chooses nothing
        assertNull(MailSwipe.chosen(300f, 80f, 190f, emptyList(), trail))
        assertEquals(0, MailSwipe.stage(10f, 80f, 190f, lead, trail))
        assertEquals(1, MailSwipe.stage(-100f, 80f, 190f, lead, trail))
        assertEquals(2, MailSwipe.stage(-200f, 80f, 190f, lead, trail))
    }

    private fun ev(pk: String, at: Long, kind: Int, content: String = "", vararg tags: List<String>): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), pk, at, kind, tags.toList(), content)
    }
    private fun t(vararg v: String) = v.toList()
    private fun card(at: Long, subject: String) = ev(
        groupsKey, at, 9, "**$subject**\n\nText", t("h", "hello"), t("client", "belfry-mail"), t("mail-from", "ana@example.org"),
        t("mail-name", "Ana"), t("subject", subject), t("belfry-auth", "pass"),
    )
    private fun delete(threadId: String, status: OutboxStatus = OutboxStatus.QUEUED) =
        OutboxItem("d-$threadId", Target.API, Outbox.CALL_KIND, "", listOf(listOf("d", MailSwipe.deleteKey(threadId))), t0 + 100, path = "/message-delete", status = status)

    @Test
    fun aThreadBeingDeletedLeavesEveryListAndComesBackIfRefused() {
        val create = ev(me, t0 - 100, 9007, "", t("h", "hello"))
        val one = card(t0, "Visiting")
        val two = card(t0 + 10, "Rakes")
        val events = listOf(create, one, two)
        fun world(outbox: List<OutboxItem>) = World(events, outbox, WorldContext(me = me, domain = "example.org", communityName = "Example", groupsKey = groupsKey, zone = ZoneId.of("UTC")))
        fun feedThreads(w: World) = w.feed("hello").filterIsInstance<FeedItem.MailThread>().map { it.t.id }

        val before = world(emptyList())
        assertEquals(listOf(one.id, two.id), feedThreads(before))
        assertFalse(before.deletingMail(one.id))

        val deleting = world(listOf(delete(one.id)))
        assertTrue(deleting.deletingMail(one.id))
        assertEquals(listOf(two.id), feedThreads(deleting))
        assertEquals(listOf(two.id), deleting.mailShown("hello").map { it.id })
        // the index itself keeps it (the thread screen, a refusal)
        assertEquals(2, deleting.mailThreads("hello").shown.size)

        // refused for good: it is back
        val refused = world(listOf(delete(one.id, OutboxStatus.FAILED)))
        assertFalse(refused.deletingMail(one.id))
        assertEquals(listOf(one.id, two.id), feedThreads(refused))
    }
}
