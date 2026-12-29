package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.typing.TypingPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two member lists of one second: a private group's key goes to the people of the one the relay holds. */
class MemberListsTest : PrivateGroupSessions() {
    private fun list(i: Int, at: Long, vararg who: LocalSigner) = relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", gid)) + who.map { listOf("p", it.pubkey) } + listOf(listOf("n", "$i")), at))
    private fun messages() = g.published.filter { it.kind == Enc.MSG }
    private fun phonesOf(s: Session, message: Event) = s.enc3Groups!!.entriesOf(gid, Enc.one(message, "d")!!).toSet()

    /** The relay holds the one with the higher id; both came, the held one first. It answers nothing until [answers]. */
    private suspend fun two(held: Array<LocalSigner>, other: Array<LocalSigner>): Event {
        val at = now()
        val b = list(0, at, *other)
        val a = generateSequence(1) { it + 1 }.firstNotNullOf { i -> list(i, at, *held).takeIf { it.id > b.id } }
        g.closeReqs = true
        arrives(a); arrives(b)
        g.stored.removeAll { it.kind == 39002 && it.tag("d") == gid }; g.stored.add(a)
        return a
    }

    private suspend fun goesTo(held: Array<LocalSigner>, other: Array<LocalSigner>, phones: Set<String>) {
        val s = started(private = true)
        s.postMessage(gid, "one")
        until("one is out") { messages().size == 1 && store.outbox().none { it.kind == 9 } }
        two(held, other)
        s.postMessage(gid, "two")
        until("it was tried") { (store.outbox().singleOrNull { it.kind == 9 }?.tries ?: 0) >= 1 }
        delay(500)
        assertEquals(1, messages().size, "nothing before the relay said which")
        g.closeReqs = false
        until("two is out") { messages().size == 2 && store.outbox().none { it.kind == 9 } }
        assertEquals(phones, phonesOf(s, messages().last()))
        assertEquals(emptyList(), inClear())
    }

    @Test fun oneTakenOut() = runBlocking<Unit> { goesTo(arrayOf(account, bob), arrayOf(account, bob, carol), setOf(phone.pubkey, bobPhone.pubkey)) }
    @Test fun oneThatStays() = runBlocking<Unit> { goesTo(arrayOf(account, bob, carol), arrayOf(account, bob), setOf(phone.pubkey, bobPhone.pubkey, carolPhone.pubkey)) }

    @Test fun nobodyTypesMeanwhile() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "one")
        until("one is out") { messages().size == 1 && store.outbox().none { it.kind == 9 } }
        two(arrayOf(account, bob), arrayOf(account, bob, carol))
        s.typed(TypingPlace(group = gid), "Hel")
        delay(1_500)
        assertTrue(g.published.none { it.kind == 28572 })
    }

    private val held = java.util.concurrent.CountDownLatch(1)
    @kotlin.test.AfterTest fun letGo() = held.countDown()
    /** Carol is taken out, and the phone is slow to keep that. */
    private suspend fun takenOutSlowly() {
        val e = list(1, now(), account, bob)
        val there = java.util.concurrent.atomic.AtomicBoolean()
        store.onAdd = { l -> if (l.any { it.id == e.id }) { there.set(true); held.await(30, java.util.concurrent.TimeUnit.SECONDS) } }
        g.inject(e)
        until("it is being kept") { there.get() }
    }
    private suspend fun withOneOut(): Session = started(private = true).also { s ->
        s.postMessage(gid, "one")
        until("one is out") { messages().size == 1 && store.outbox().none { it.kind == 9 } }
    }
    private val without = setOf(phone.pubkey, bobPhone.pubkey)

    @Test fun oneOnItsWay() = runBlocking<Unit> {
        val s = withOneOut()
        takenOutSlowly()
        s.postMessage(gid, "two")
        s.typed(TypingPlace(group = gid), "Hel")
        delay(1_500)
        assertEquals(1, messages().size)
        assertTrue(g.published.none { it.kind == 28572 })
        held.countDown()
        until("two is out") { messages().size == 2 && store.outbox().none { it.kind == 9 } }
        assertEquals(without, phonesOf(s, messages().last()))
    }

    @Test fun oneOnItsWayWhileTheSignerSigns() = runBlocking<Unit> {
        val s = withOneOut()
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == Enc.MSG && done.compareAndSet(false, true)) takenOutSlowly() }
        s.postMessage(gid, "two")
        until("the signer was asked") { done.get() }
        delay(1_500)
        assertEquals(1, messages().size)
        held.countDown()
        until("two is out") { messages().size == 2 && store.outbox().none { it.kind == 9 } }
        assertEquals(without, phonesOf(s, messages().last()))
    }

    @Test fun oneThePhoneCouldNotKeep() = runBlocking<Unit> {
        val s = withOneOut()
        delay(1_000)
        until("nothing else is on its way") { store.outbox().isEmpty() }
        val before = g.stored.last { it.kind == 39002 && it.tag("d") == gid }
        val e = list(1, now(), account, bob)
        store.full = true
        g.inject(e)
        until("refused") { store.refused.any { it.id == e.id } }
        delay(200)
        g.stored.removeAll { it.kind == 39002 && it.tag("d") == gid }; g.stored.add(before) // (it says the one before again)
        store.full = false
        s.postMessage(gid, "two")
        until("it was tried") { (store.outbox().singleOrNull { it.kind == 9 }?.tries ?: 0) >= 1 }
        delay(500)
        assertEquals(1, messages().size)
        g.inject(e)
        until("two is out") { messages().size == 2 && store.outbox().none { it.kind == 9 } }
        assertEquals(without, phonesOf(s, messages().last()))
    }

    /** A relay that lost the newest list says an older one again: the newest it signed counts. */
    @Test fun anOlderOneSaidAgain() = runBlocking<Unit> {
        val s = withOneOut()
        val before = g.stored.last { it.kind == 39002 && it.tag("d") == gid }
        arrives(list(1, now(), account, bob))
        g.stored.removeAll { it.kind == 39002 && it.tag("d") == gid }; g.stored.add(before)
        val opened = g.opens
        g.dropAll()
        until("connected again") { g.opens > opened }
        s.postMessage(gid, "two")
        until("two is out") { messages().size == 2 && store.outbox().none { it.kind == 9 } }
        assertEquals(without, phonesOf(s, messages().last()))
    }

    /** Who is shown as a member: the relay's own answer, also after the app started again without a connection. */
    @Test fun whoIsShown() = runBlocking<Unit> {
        val s = started(private = false)
        two(arrayOf(account, bob), arrayOf(account, bob, carol))
        delay(500) // (both are in the log)
        s.settle()
        assertEquals(3, s.world.value.relayMembers(gid)?.second?.size, "the last that came, at first")
        g.closeReqs = false
        val want = setOf(account.pubkey, bob.pubkey)
        g.dropAll() // (asked again on the next connection)
        until("as the relay says") { s.world.value.relayMembers(gid)?.second == want }
        s.stop()
        val again = phoneStarts(dead = true)
        again.start()
        until("the same") { again.world.value.relayMembers(gid)?.second == want }
    }
}
