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
        val a = (1..200).firstNotNullOf { i -> list(i, at, *held).takeIf { it.id > b.id } }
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

    /** Who is shown as a member: the relay's own answer, also after the app started again without a connection. */
    @Test fun whoIsShown() = runBlocking<Unit> {
        val s = started(private = false)
        two(arrayOf(account, bob), arrayOf(account, bob, carol))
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
