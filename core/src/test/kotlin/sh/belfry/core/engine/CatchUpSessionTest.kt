package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncKeys
import sh.belfry.core.enc.EncMessages
import sh.belfry.core.crypto.Hex
import sh.belfry.core.enc.EnvelopeFor
import sh.belfry.core.enc.KeyPerson
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals

/** MSG-115 through a whole session: a phone that was away, on relays that are slow, cut their answers, or say something live first. */
class CatchUpSessionTest : PrivateGroupSessions() {
    private fun said(i: Int, at: Long): Event = bob.signNow(EventTemplate(9, "missed $i", listOf(listOf("h", gid)), at))
    private fun Session.texts() = world.value.messages(gid).map { it.text }.filter { it.startsWith("missed") }.toSet()
    private suspend fun wholeOnce(s: Session, vararg streams: String) = until("read whole once: ${streams.toList()}") {
        streams.all { k -> store.get("${Session.K_CATCH_UP}:$k")?.let { "\"top\"" in it && "\"gaps\":[]" in it } == true }
    }.also { s.stop() }

    @Test fun moreThanTheRelayGivesAtOnce() = runBlocking<Unit> {
        wholeOnce(started(private = false), "groups")
        g.stored.addAll((1..250).map { said(it, now() - 500 + it) })
        g.cut = 110
        val again = phoneStarts().also { it.start() }
        until("every one of them", 60_000) { again.texts().size == 250 }
    }

    @Test fun aRelayThatAnswersAfterSevenSecondsAndSomethingNewerHeldAlready() = runBlocking<Unit> {
        wholeOnce(started(private = false), "groups", "enc-people")
        val missed = (1..5).map { said(it, now() - 500 + it) }
        val live = said(6, now())
        g.stored.addAll(missed + live)
        store.addEvents(listOf(live)) // it came live, before the catch-up asked
        g.slowMs = 7_000; m.slowMs = 7_000
        val again = phoneStarts().also { it.start() }
        until("the older ones too", 60_000) { again.texts().size == 6 }
    }

    /** The case found by reading (2026-12-25): the newest private message is here, the ones before it never came. */
    @Test fun privateMessagesBeforeTheNewestOneHeld() = runBlocking<Unit> {
        wholeOnce(started(private = false), "enc-people")
        val aliceList = m.stored.single { it.kind == Enc.LIST && it.hasTag("p", account.pubkey) }
        val bobList = m.stored.single { it.kind == Enc.LIST && it.hasTag("p", bob.pubkey) }
        val key = EncKeys.newKey()
        val rumor = EncKeys.keyRumor(bobPhone.pubkey, key.secret, listOf(KeyPerson(account.pubkey, aliceList.id), KeyPerson(bob.pubkey, bobList.id)), t0 + 10)
        val env = EncKeys.peopleEnvelopes(Hex.decode(bobPhone.secretHex), rumor, listOf(EnvelopeFor(account.pubkey, listOf(phone.pubkey)), EnvelopeFor(bob.pubkey, listOf(bobPhone.pubkey))))
            .single { it.hasTag("p", account.pubkey) }
        fun dm(text: String, at: Long): Event {
            val r = GiftWrap.rumor(14, bob.pubkey, listOf(listOf("p", account.pubkey)), text, at)
            val f = sh.belfry.core.enc.Fixed(at, at, sh.belfry.core.crypto.Keys.generateSecret(), { sh.belfry.core.crypto.Keys.generateSecret() }, ByteArray(32))
            return EncMessages.peopleMessage(Hex.decode(bobPhone.secretHex), r, key.pub, listOf(account.pubkey), bob.pubkey, f).single { it.hasTag("p", account.pubkey) }
        }
        val all = (1..4).map { dm("private $it", now() - 100 + it * 10) }
        m.stored.addAll(listOf(env) + all)
        store.addEvents(listOf(env, all.last()))
        m.cut = 2
        val again = phoneStarts().also { it.start() }
        until("all four", 60_000) { again.dms.value.thread("n:" + bob.pubkey).map { it.text }.toSet() == all.indices.map { "private ${it + 1}" }.toSet() }
        assertEquals(4, again.dms.value.thread("n:" + bob.pubkey).size, "nothing twice")
    }

    /** A closed group I come into: its older messages were never shown to me, whatever was read before. */
    @Test fun aGroupIJoinIsReadFromItsBeginning() = runBlocking<Unit> {
        val club = "pod-club-0001"
        fun meta(at: Long) = relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", club), listOf("name", "Club"), listOf("public"), listOf("closed")), at))
        fun people(at: Long, vararg who: sh.belfry.core.nostr.LocalSigner) = relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", club)) + who.map { listOf("p", it.pubkey) }, at))
        g.stored.addAll(listOf(meta(t0), people(t0, bob)))
        val s = started(private = false)
        until("read whole once") { store.get("${Session.K_CATCH_UP}:groups")?.let { "\"top\"" in it && "\"gaps\":[]" in it } == true && store.get(Session.K_GROUPS_IN) != null }
        // hidden from me until now, and much older than what was read
        g.stored.add(bob.signNow(EventTemplate(9, "from long ago", listOf(listOf("h", club)), t0 - 90 * 86_400)))
        arrives(people(now(), bob, account))
        until("its old message", 30_000) { s.world.value.messages(club).any { it.text == "from long ago" } }
    }

    /** "Is this group gone?": 100 groups in one question, a relay that cuts: a quiet one left out of the answer isn't gone. */
    @Test fun aQuietGroupIsntGoneBecauseTheAnswerWasCut() = runBlocking<Unit> {
        val s = started(private = false)
        val ids = listOf("general") + (1..30).map { "tool-%04d".format(it) }
        g.stored.addAll(ids.mapIndexed { i, id -> relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", id), listOf("name", id), listOf("public"), listOf("open")), t0 - i)) })
        g.stored.addAll((1..60).map { relayKey.signNow(EventTemplate(9002, "", listOf(listOf("h", ids[1 + it % 3]), listOf("name", ids[1 + it % 3])), t0 - it)) })
        g.cut = 7
        s.checkPresence(force = true, extra = ids)
        until("asked, and here") { s.world.value.group(ids.last()) != null }
        assertEquals(emptyList(), ids.filter { s.world.value.group(it) == null }, "none looks deleted")
    }

    /** The phone's storage is full for a while: what came then is neither lost nor marked as read, and the app goes on. */
    @Test fun whatThePhoneCouldNotWriteIsAskedForAgain() = runBlocking<Unit> {
        wholeOnce(started(private = false), "groups")
        fun mark() = Regex("\"top\":(\\d+)").find(store.get("${Session.K_CATCH_UP}:groups")!!)!!.groupValues[1]
        val before = mark()
        g.stored.addAll((1..5).map { said(it, now() - 100 + it) })
        store.full = true
        val s = phoneStarts().also { it.start() }
        until("signed in") { g.authedAs != null && s.status.value.online }
        kotlinx.coroutines.delay(1_500)
        assertEquals(before, mark(), "no mark over what isn't kept")
        store.full = false
        g.inject(said(6, now()))
        until("something live still comes in", 20_000) { "missed 6" in s.texts() }
        s.stop()
        val again = phoneStarts().also { it.start() }
        until("all of them after a restart", 30_000) { again.texts().size == 6 }
    }
}
