package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.Event
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** That a group's settings were read counts only while the phone would hear of a change ([GroupsHere]). */
class GroupsCurrentTest : PrivateGroupSessions() {
    private val held = CountDownLatch(1)
    @AfterTest fun letGo() = held.countDown()

    private fun live(sub: String) = sub.substringBeforeLast('~') == "main"
    private fun byName() = g.reqTexts.count { it.startsWith("[\"REQ\",\"q") && "\"kinds\":[39000]" in it && "#d" in it }
    /** The relay has these settings now, and tells nobody. */
    private fun quietly(e: Event) { g.stored.removeAll { it.kind == 39000 && it.tag("d") == gid }; g.stored.add(e) }
    /** The live subscription ended and isn't opened again. */
    private suspend fun ended() {
        g.closeSubs = { live(it) }
        g.end("main")
        delay(300)
    }
    /** Settings that say private arrive, and the phone is slow to keep them; the relay's answers say the older ones again. */
    private suspend fun arrivesSlowly(): Event {
        val old = g.stored.last { it.kind == 39000 && it.tag("d") == gid }
        val e = meta(true, now())
        val there = AtomicBoolean()
        store.onAdd = { l -> if (l.any { it.id == e.id }) { there.set(true); held.await(30, TimeUnit.SECONDS) } }
        g.inject(e)
        until("it is being kept") { there.get() }
        quietly(old)
        return e
    }
    private suspend fun outEncrypted() {
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
    }

    @Test fun withoutALiveSubscriptionEverySendAsks() = runBlocking<Unit> {
        val s = started(private = false)
        ended()
        s.postMessage(gid, "one")
        until("one is out") { inClear().size == 1 && store.outbox().isEmpty() }
        quietly(meta(true, now()))
        s.postMessage(gid, "two")
        outEncrypted()
        assertEquals(listOf("one"), inClear().map { it.content })
    }

    @Test fun aReplacedSubscriptionStartsAnew() = runBlocking<Unit> {
        val s = started(private = false)
        s.postMessage(gid, "one")
        until("one is out") { inClear().size == 1 && store.outbox().isEmpty() }
        quietly(meta(true, now()))
        g.slowMs = 700
        s.groupsAgain()
        s.postMessage(gid, "two")
        outEncrypted()
        assertEquals(listOf("one"), inClear().map { it.content })
    }

    /** Once it stands again, one question about the group is enough. */
    @Test fun oneQuestionOnceItStands() = runBlocking<Unit> {
        val s = started(private = false)
        val answered = AtomicInteger()
        g.onAnswered = { fs -> if (fs.size > 1) answered.incrementAndGet() }
        s.groupsAgain()
        until("answered") { answered.get() > 0 }
        delay(300)
        val before = byName()
        for (i in 1..4) s.postMessage(gid, "message $i")
        until("all out") { inClear().size == 4 && store.outbox().isEmpty() }
        assertEquals(1, byName() - before)
    }

    @Test fun aNewerOneOnItsWayIsWaitedFor() = runBlocking<Unit> {
        val s = started(private = false)
        arrivesSlowly()
        s.postMessage(gid, "for the group only")
        delay(1_500)
        assertEquals(emptyList(), inClear())
        assertEquals(1, store.outbox().size)
        held.countDown()
        outEncrypted()
        assertEquals(emptyList(), inClear())
    }

    /** The last look: it comes in while the signer signs. */
    @Test fun aNewerOneWhileTheSignerSigns() = runBlocking<Unit> {
        val s = started(private = false)
        val done = AtomicBoolean()
        onSign = { t -> if (t.kind == 9 && done.compareAndSet(false, true)) arrivesSlowly() }
        s.postMessage(gid, "for the group only")
        until("the signer was asked") { done.get() }
        delay(1_500)
        assertEquals(emptyList(), inClear())
        held.countDown()
        outEncrypted()
        assertEquals(emptyList(), inClear())
    }

    /** The phone couldn't keep it: what was read before counts no more, whatever the relay says next, until it is kept. */
    @Test fun aNewerOneThePhoneCouldNotKeep() = runBlocking<Unit> {
        val s = started(private = false)
        val old = g.stored.last { it.kind == 39000 && it.tag("d") == gid }
        val e = meta(true, now())
        delay(1_000)
        until("nothing else is on its way") { store.outbox().isEmpty() }
        store.full = true
        g.inject(e)
        until("refused") { store.refused.any { it.id == e.id } }
        delay(200)
        quietly(old)
        store.full = false
        s.postMessage(gid, "for the group only")
        until("it was tried") { (store.outbox().singleOrNull()?.tries ?: 0) >= 1 }
        delay(500)
        assertEquals(emptyList(), inClear())
        assertEquals(Session.GROUP_NOT_READ, store.outbox().single().error)
        g.inject(e)
        outEncrypted()
        assertEquals(emptyList(), inClear())
    }

    /** An older one said again is no news of the group. */
    @Test fun anOlderOneSaidAgain() = runBlocking<Unit> {
        val s = started(private = false)
        val old = g.stored.last { it.kind == 39000 && it.tag("d") == gid }
        val e = meta(false, now())
        arrives(e)
        quietly(old)
        s.groupsAgain()
        s.postMessage(gid, "hello")
        until("it was tried") { (store.outbox().singleOrNull()?.tries ?: 0) >= 1 }
        assertEquals(emptyList(), inClear())
        assertEquals(Session.GROUP_NOT_READ, store.outbox().single().error)
        quietly(e)
        s.sendNow()
        until("out", 40_000) { inClear().size == 1 && store.outbox().isEmpty() }
    }

    /** One with a wrong signature is nothing, and keeps nothing waiting. */
    @Test fun aForgedOneHoldsNothing() = runBlocking<Unit> {
        val s = started(private = false)
        val e = meta(true, now())
        g.inject(e.copy(sig = "0".repeat(128)))
        g.stored.removeAll { it.id == e.id }
        delay(300)
        s.postMessage(gid, "hello")
        until("out", 5_000) { inClear().size == 1 && store.outbox().isEmpty() }
    }

    @Test fun typingWithoutALiveSubscription() = runBlocking<Unit> {
        val s = started(private = false)
        ended()
        quietly(meta(true, now()))
        s.typed(TypingPlace(group = gid), "Hel")
        until("the signer was asked") { Typing.KIND in asked }
        delay(1_000)
        assertEquals(emptyList(), inClear())
    }

    @Test fun typingWhileANewerOneIsOnItsWay() = runBlocking<Unit> {
        val s = started(private = false)
        arrivesSlowly()
        s.typed(TypingPlace(group = gid), "Hel")
        until("the signer was asked") { Typing.KIND in asked }
        delay(1_000)
        assertEquals(emptyList(), inClear())
        held.countDown()
        delay(1_000)
        assertEquals(emptyList(), inClear())
    }

    private val ways = listOf(listOf("private"), listOf("closed"))
    private fun one(i: Int, at: Long, vararg tags: List<String>) = relayKey.signNow(sh.belfry.core.nostr.EventTemplate(39000, "", listOf(listOf("d", gid), listOf("name", "Garden"), listOf("n", "$i")) + tags, at))

    /** Two of one second, whichever has the lower id and whichever the relay says when asked, and after the app started again. */
    @Test fun twoOfOneSecond() = runBlocking<Unit> {
        val s = started(private = false)
        val at = now()
        val open = one(0, at, listOf("public"), listOf("open"))
        val closed = generateSequence(1) { it + 1 }.firstNotNullOf { i -> one(i, at, *ways.toTypedArray()).takeIf { it.id > open.id } }
        arrives(closed)
        arrives(open)
        quietly(open)
        s.groupsAgain()
        s.postMessage(gid, "for the group only")
        outEncrypted()
        assertEquals(emptyList(), inClear())
        s.stop()
        val again = phoneStarts()
        again.start()
        until("the group") { again.world.value.groupMetaTrusted && again.world.value.group(gid) != null }
        assertTrue(again.world.value.group(gid)!!.isPrivate)
    }

    /** A change of mine from before, still here and refused, doesn't say how the group is now. */
    @Test fun aRefusedChangeOfMine() = runBlocking<Unit> {
        val s = session(private = false)
        g.refuseEvent = { if (it.kind == 9002) "blocked: not possible" else null }
        store.putOutbox(sh.belfry.core.outbox.OutboxItem("local-name", sh.belfry.core.outbox.Target.GROUPS, 9002, "", listOf(listOf("h", gid), listOf("name", "Orchard"), listOf("open"), listOf("public")), now()))
        quietly(meta(true, now() - 60))
        s.start()
        until("Not sent") { store.outbox().singleOrNull { it.kind == 9002 }?.status == sh.belfry.core.outbox.OutboxStatus.FAILED }
        s.postMessage(gid, "for the group only")
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().none { it.kind == 9 } }
        assertEquals(emptyList(), inClear())
        assertEquals("Orchard", s.world.value.group(gid)?.name, "its name still shows")
        assertEquals(1, store.outbox().count { it.kind == 9002 }, "and it is still Not sent")
    }

    /** The live subscription asks for every group's settings, whatever the group and however old. */
    @Test fun theLiveSubscriptionCoversEveryGroup() {
        for (full in listOf(true, false)) assertTrue(GroupFilters.of(Session.KINDS_GROUPS, now(), full).any { it["kinds"].toString() == "[39000]" && it.keys == setOf("kinds", "limit") })
    }
}
