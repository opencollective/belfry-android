package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncPlan
import sh.belfry.core.enc.EncWrite
import sh.belfry.core.enc.HoldReason
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.model.isGuest
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "You are a guest" and "Become a member" only on the belfry's own word (Xavier, 31 Dec 2026: read by a member in airplane mode). */
class MyKindTest : PrivateGroupSessions() {
    private fun invited(h: String, who: String = account.pubkey, vararg more: List<String> = arrayOf(listOf("guest", "2099-12-31"))): Event =
        relayKey.signNow(EventTemplate(9000, "", listOf(listOf("h", h), listOf("p", who), listOf("invited-by", carol.pubkey)) + more, t0 + 5))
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
        val s = session(private = false).also { it.missedAgainMs = longArrayOf(200); it.start() }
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
        until("encrypted") { m.published.count { it.kind == Enc.MSG } == 2 }
        assertTrue(m.published.none { it.kind == 1059 })
    }

    /** §25: "A key the answer leaves out is not a guest." */
    @Test fun leftOutIsNoGuest() = runBlocking<Unit> {
        store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid)); roles = emptyMap()
        val s = session(private = false).also { it.start() }
        until("asked") { store.get("my-kind") == "" && s.world.value.ctx.kinds[account.pubkey] == "" }
        assertFalse(s.world.value.amGuest); assertFalse(s.world.value.mayApply(false))
    }

    /** The cases of iOS `testAGuestOnlyByTheBelfrysWord` (its SPEC 19.122). */
    @Test fun aGuestOnlyByTheBelfrysWord() {
        fun me(kind: String?, e: Event) = World(listOf(meta(false, t0), members(t0, account, bob), e), emptyList(),
            WorldContext(me = account.pubkey, kinds = kind?.let { mapOf(account.pubkey to it) } ?: emptyMap(), guestRecord = false))
        for ((kind, shown, careful) in listOf(Triple(null, false, true), Triple("guest", true, true), Triple("member", false, false), Triple("agent", false, false))) {
            val w = me(kind, invited(gid)); val why = kind ?: "no answer"
            assertEquals(shown, w.amGuest, why); assertEquals(shown, w.isGuest(account.pubkey), why); assertEquals(careful, w.maybeGuest, why)
        }
        // an event's host made me a co-host: no guest's line, for me or for anybody else
        assertFalse(me(null, invited(gid, account.pubkey, *emptyArray())).maybeGuest)
        val other = me(null, invited(gid, bob.pubkey, *emptyArray()))
        assertFalse(other.isGuest(bob.pubkey)); assertTrue(other.guestJoins(gid).isEmpty())
        assertTrue(me(null, invited(gid, bob.pubkey, listOf("agent", "1"))).isGuest(bob.pubkey))
    }

    /** Who gets a group's key, with no answer from the belfry: a co-host does, somebody who came as a guest doesn't. */
    @Test fun aCoHostGetsTheGroupsKey() = runBlocking<Unit> {
        val events = listOf(invited(gid, bob.pubkey, *emptyArray()), invited(gid, carol.pubkey))
        store.addEvents(events); g.stored.addAll(events); whoisDown = true
        val s = started(private = true)
        val plan = (s.encWriteGroup(gid, 9) as EncWrite.V3).plan as EncPlan.Group
        assertEquals(setOf(phone.pubkey, bobPhone.pubkey), plan.devices.toSet())
    }

    /** I may be a guest: nothing is written in a private group, no key made; the belfry says member, and it goes by itself. */
    @Test fun aWriteWaitsForMyOwnRole() = runBlocking<Unit> {
        store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid)); whoisDown = true
        val s = session(private = true).also { it.missedAgainMs = longArrayOf(300); it.start() }
        until("the group, both relays") { s.world.value.group(gid)?.isPrivate == true && m.authedAs != null && g.authedAs != null }
        s.send(sh.belfry.core.model.Draft(sh.belfry.core.outbox.Target.GROUPS, 9, "waiting for my role", listOf(listOf("h", gid))))
        until("it waits for that") { s.encWriteGroup(gid, 9) == EncWrite.Hold(HoldReason.GROUP_UNKNOWN) }
        kotlinx.coroutines.delay(1_500)
        assertTrue(m.published.none { it.kind == Enc.KEY } && g.published.none { it.kind == Enc.KEY || it.kind == Enc.MSG } && inClear().isEmpty())
        roles = mapOf(account.pubkey to "member"); whoisDown = false
        until("it goes by itself, encrypted") { g.published.any { it.kind == Enc.MSG } }
        assertTrue(inClear().isEmpty())
    }

    @Test fun aGuestMakesNoGroupKey() = runBlocking<Unit> {
        store.addEvents(listOf(invited(gid))); g.stored.add(invited(gid)); roles = mapOf(account.pubkey to "guest")
        val s = session(private = true).also { it.start() }
        until("said so") { s.encWriteGroup(gid, 9) == EncWrite.Hold(HoldReason.GUEST) }
        // made a member meanwhile: known when the app comes to the front
        roles = mapOf(account.pubkey to "member"); s.wake()
        until("a member writes") { s.encWriteGroup(gid, 9) is EncWrite.V3 }
    }
}
