package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "You are a guest" and "Become a member" only on the belfry's own word (Xavier, 31 Dec 2026: read by a member in airplane mode). */
class MyKindTest : PrivateGroupSessions() {
    private fun invited(h: String): Event = relayKey.signNow(EventTemplate(9000, "", listOf(listOf("h", h), listOf("p", account.pubkey), listOf("invited-by", carol.pubkey)), t0 + 5))
    private suspend fun offline() = phoneStarts(dead = true).also { it.setOnline(false); it.start() }

    @Test fun offlineWithoutAnAnswerNobodyIsAGuest() = runBlocking<Unit> {
        store.addEvents(listOf(meta(false, t0), members(t0, account, bob), invited(gid)))
        whoisDown = true
        val w = offline().world.value
        assertFalse(w.amGuest); assertFalse(w.mayApply(false))
        assertTrue(w.maybeGuest, "nothing that a guest must not do is done meanwhile")
    }

    @Test fun theLastAnswerIsKeptForTheNextStart() = runBlocking<Unit> {
        store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid))
        for ((said, guest) in listOf("member" to false, "guest" to true)) {
            whoisDown = false; roles = mapOf(account.pubkey to said)
            val s = if (sessions.isEmpty()) started(private = false) else phoneStarts().also { it.start() }
            until("the belfry's answer: $said") { s.world.value.ctx.kinds[account.pubkey] == said }
            assertEquals(guest, s.world.value.amGuest)
            s.stop()
            whoisDown = true
            val again = offline()
            assertEquals(guest, again.world.value.amGuest, "offline, last told: $said")
            again.stop()
        }
    }

    @Test fun askedAgainOnceItCanAnswer() = runBlocking<Unit> {
        store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid))
        roles = mapOf(account.pubkey to "guest"); whoisDown = true
        val s = session(private = false).also { it.missedAgainMs = 200; it.start() }
        until("online") { s.status.value.online && g.authedAs != null }
        assertFalse(s.world.value.amGuest)
        whoisDown = false
        until("asked again, without a restart") { s.world.value.amGuest }
    }

    /** §25 keeps asking for itself: an answer from an earlier run lets nothing go unencrypted. */
    @Test fun theKeptAnswerSendsNothingUnencrypted() = runBlocking<Unit> {
        store.set("my-kind", "guest"); store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid))
        whoisDown = true
        val s = started(private = false)
        assertTrue(s.world.value.amGuest, "the screens say so")
        s.sendDm("n:" + bob.pubkey, "hello")
        until("encrypted") { m.published.count { it.kind == sh.belfry.core.enc.Enc.MSG } == 2 }
        assertTrue(m.published.none { it.kind == 1059 })
    }

    @Test fun anEventHostsInvitationMakesNoGuest() = runBlocking<Unit> {
        store.addEvents(listOf(relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", "ev-dinner-01"), listOf("name", "Dinner")), t0)), invited("ev-dinner-01")))
        val w = phoneStarts(dead = true).world.value
        assertTrue(w.group("ev-dinner-01") != null)
        assertFalse(w.maybeGuest)
    }
}
