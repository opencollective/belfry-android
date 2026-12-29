package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncWrite
import sh.belfry.core.enc.HoldReason
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The conversation keys stay on the phone over a restart (until 0.29.2 they never did: the session was made before it was told where
 * to keep them), and nothing is encrypted, or sent in clear on an unknown past, while the phone's key storage refuses.
 */
class KeysKeptTest : PrivateGroupSessions() {
    /** A key only this phone has (its envelopes refused so far) is the one used after a restart. */
    @Test fun aKeyThatHadNotGoneOutIsStillThere() = runBlocking<Unit> {
        val s = started(private = true)
        val tried = java.util.concurrent.atomic.AtomicInteger()
        g.refuseEvent = { e -> if (e.kind == Enc.KEY) { tried.incrementAndGet(); "error: try again later" } else null }
        s.postMessage(gid, "Before the restart")
        until("its key was tried") { tried.get() > 0 && store.outbox().any { it.tries > 0 } }
        val key = s.enc3!!.allKeys().single()
        assertTrue(key.envPending)
        s.stop()
        val again = phoneStarts()
        assertEquals(key.secret, assertNotNull(again.enc3!!.key(key.pub), "kept").secret)
        assertTrue(again.enc3!!.key(key.pub)!!.envPending, "and that its envelopes still go first")
        g.refuseEvent = null
        again.start()
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(key.pub, Enc.one(g.published.single { it.kind == Enc.MSG }, "d"), "under the same key")
        assertTrue(g.published.indexOfFirst { it.kind == Enc.KEY } in 0 until g.published.indexOfFirst { it.kind == Enc.MSG })
    }

    /** "Once encrypted" is known at the first moment, with no relay and before any envelope is read again. */
    @Test fun onceEncryptedSurvivesWithoutARelay() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "Encrypted")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        s.stop()
        store.addEvents(listOf(meta(false, now() + 1))) // and now the group's own metadata says public
        val again = phoneStarts(dead = true)
        again.refreshRelayKey(true) // its metadata counts: without the memory of the keys this would be a clear write
        assertTrue(again.enc3!!.everEncrypted(Enc3.groupConv(gid)))
        assertFalse(again.world.value.group(gid)!!.isPrivate)
        val w = again.encWriteGroup(gid, 9)
        assertIs<EncWrite.Hold>(w, "never in clear: $w")
        assertEquals(1, again.world.value.messages(gid).size, "what was read is still there")
    }

    @Test fun nothingGoesWhileTheStorageRefuses() = runBlocking<Unit> {
        val s = started(private = true)
        vault.refusesWrites = true
        s.postMessage(gid, "Not yet")
        until("held") { store.outbox().singleOrNull()?.error == "held: enc3:STORE" }
        assertTrue(g.published.none { it.kind == Enc.KEY || it.kind == Enc.MSG || it.kind == 9 })
        assertTrue("encryption keys: NOT saved" in s.diagnostics(), s.diagnostics())
        vault.refusesWrites = false
        until("out once it takes them") { s.flush(); g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertTrue("encryption keys: saved on this phone" in s.diagnostics())
    }

    /** What is kept but can't be read is not "nothing": it is not written over, and nothing goes in clear meanwhile. */
    @Test fun keptButUnreadable() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "Encrypted")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        s.stop()
        val name = EncKeyStore.V_KEYS
        val kept = assertNotNull(vault.get(name))
        store.addEvents(listOf(meta(false, now() + 1)))
        vault.refusesReads = true
        val again = phoneStarts(dead = true)
        again.refreshRelayKey(true) // its metadata counts: without the memory of the keys this would be a clear write
        assertEquals(EncWrite.Hold(HoldReason.STORE), again.encWriteGroup(gid, 9).let { if (it is EncWrite.Hold) it.copy(who = null) else it })
        assertTrue("NOT readable" in again.diagnostics())
        vault.refusesReads = false
        assertEquals(kept, vault.get(name), "untouched")
        assertIs<EncWrite.Hold>(again.encWriteGroup(gid, 9), "read now: once encrypted")
        assertTrue(again.enc3!!.everEncrypted(Enc3.groupConv(gid)))
    }

    /** The first start after the update: nothing kept yet; what the envelopes give is kept, beside what is there. */
    @Test fun theFirstStartAfterTheUpdate() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "From before the update")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        val key = s.enc3!!.allKeys().single()
        s.stop()
        vault.remove(EncKeyStore.V_KEYS)
        vault.set("session", "mine"); vault.set("enc-keys@a2", "another account's")
        val again = phoneStarts()
        again.start()
        until("kept") { vault.get(EncKeyStore.V_KEYS)?.contains(key.pub) == true }
        assertEquals("mine", vault.get("session"))
        assertEquals("another account's", vault.get("enc-keys@a2"))
    }

    /** A record that can never be read again is no dead end: a new one is started, and each group is read whole once before a clear write. */
    @Test fun lostForGood() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "Encrypted")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        s.stop()
        val name = EncKeyStore.V_KEYS
        val old = assertNotNull(vault.raw(name))
        vault.loses(name)
        vault.writes.clear()
        val town = "pod-town-0000"
        val open = listOf(
            relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", town), listOf("name", "Town"), listOf("public"), listOf("open")), t0)),
            relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", town), listOf("p", account.pubkey)), t0)),
        )
        store.addEvents(open); g.stored.addAll(open)
        val again = phoneStarts()
        again.storeRetryMs = 100
        again.enc3!!.storeLostMs = 1_500
        val asks = g.reqTexts.size
        assertIs<EncWrite.Hold>(again.encWriteGroup(town, 9), "not known yet: it waits")
        assertEquals(old, vault.raw(name), "untouched")
        again.start()
        again.postMessage(town, "For everyone")
        again.postMessage(gid, "Encrypted again")
        until("both out") { store.outbox().isEmpty() && g.published.count { it.kind == Enc.MSG } == 2 }
        assertEquals("For everyone", g.published.single { it.kind == 9 }.content, "the public one in clear, the private one not")
        assertTrue(g.reqTexts.drop(asks).any { "8572" in it && town in it }, "after a whole read of it")
        until("kept") { vault.get(name) != null && !vault.has("$name:new") }
        assertEquals("$name:new", vault.writes.first { it.startsWith(name) }, "the new record first, the old one only then")
        assertTrue("started again" in again.diagnostics(), again.diagnostics())
        again.stop()
        // the next start: read at once, and what was found out is still known
        val next = phoneStarts(dead = true)
        next.refreshRelayKey(true)
        assertTrue(next.enc3!!.storeRead)
        assertTrue(next.enc3!!.everEncrypted(Enc3.groupConv(gid)))
        assertEquals(EncWrite.Hold(HoldReason.GROUP_NOT_READ), next.encWriteGroup(town, 9), "in clear but for the connection: only its settings are to be read again")
    }

    /** Started over, a group whose metadata says public by now but that has encrypted messages is never written in clear. */
    @Test fun lostForGoodAndOnceEncrypted() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "Encrypted")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        s.stop()
        vault.loses(EncKeyStore.V_KEYS)
        arrivesLater(meta(false, now() + 1))
        val again = phoneStarts()
        again.storeRetryMs = 50
        again.enc3!!.storeLostMs = 200
        again.start()
        until("public by its metadata, and the record started over") { again.world.value.groupMetaTrusted && again.world.value.group(gid)?.isPrivate == false && again.enc3!!.storeRead }
        again.postMessage(gid, "Still not in clear")
        until("out") { g.published.count { it.kind == Enc.MSG } == 2 && store.outbox().isEmpty() }
        assertEquals(emptyList(), inClear())
    }

    /** The phone says its key is gone: started over at once. Junk by no listed device keeps nobody from writing; one by a listed device counts. */
    @Test fun lostSaidOutrightAndJunk() = runBlocking<Unit> {
        val s = started(private = true)
        s.postMessage(gid, "Encrypted")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        s.stop()
        val real = g.published.single { it.kind == Enc.MSG }
        vault.loses(EncKeyStore.V_KEYS)
        vault.saysLost = true
        fun town(id: String) = listOf(
            relayKey.signNow(EventTemplate(39000, "", listOf(listOf("d", id), listOf("name", id), listOf("public"), listOf("open")), t0)),
            relayKey.signNow(EventTemplate(39002, "", listOf(listOf("d", id), listOf("p", account.pubkey), listOf("p", bob.pubkey)), t0)),
        )
        val junk = sh.belfry.core.nostr.LocalSigner.random()
        val seal = sh.belfry.core.enc.EncJson.signedJson(junk.signNow(EventTemplate(Enc.SEAL, "x", emptyList(), now())))
        val state = town("pod-junk-0000") + town("pod-once-0000") + listOf(
            junk.signNow(EventTemplate(Enc.MSG, seal, listOf(listOf("h", "pod-junk-0000"), listOf("d", junk.pubkey)), now() - 400)),
            bob.signNow(EventTemplate(Enc.MSG, seal, listOf(listOf("h", "pod-junk-0000"), listOf("d", junk.pubkey)), now() - 400)), // Bob's account, no device of theirs
            bob.signNow(EventTemplate(Enc.MSG, sh.belfry.core.enc.EncJson.signedJson(bobPhone.signNow(EventTemplate(Enc.SEAL, "x", emptyList(), now()))), listOf(listOf("h", "pod-once-0000"), listOf("d", Enc.one(real, "d")!!)), now())),
        )
        store.addEvents(state.filter { it.kind != Enc.MSG }); g.stored.addAll(state)
        val again = phoneStarts()
        assertTrue(again.enc3!!.storeRead, "at once")
        again.start()
        until("junk: in clear") { again.encWriteGroup("pod-junk-0000", 9).also { decided = it } is EncWrite.Clear }
        until("sealed by Bob's phone: encrypted") { again.encWriteGroup("pod-once-0000", 9).also { decided = it } is EncWrite.V3 }
    }

    private fun arrivesLater(e: sh.belfry.core.nostr.Event) { store.addEvents(listOf(e)); g.stored.add(e) }
}
