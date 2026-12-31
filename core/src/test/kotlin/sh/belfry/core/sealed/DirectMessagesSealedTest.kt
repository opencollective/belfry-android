package sh.belfry.core.sealed

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.DmHost
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The wiring of sealed conversations into direct messages (sealed.md §4, §6, §8, §9), on the
 * engine test's fake relay: Alice (phone) and Bob (phone), both ready.
 */
class DirectMessagesSealedTest {
    private val relay = SealedEngineTest.FakeRelay()
    private val server = SealedEngineTest.Server()
    private var now = 1_795_000_000L

    private inner class Ports(val account: LocalSigner) : SealedPorts {
        var saved: Map<String, String> = emptyMap()
        override suspend fun query(q: Query) = relay.query(q)
        override suspend fun publish(e: Event): Boolean { relay.add(e); return true }
        override suspend fun signAsAccount(t: EventTemplate): Event = account.signNow(t)
        override suspend fun sessions(): List<SessionRow>? = server.sessions[account.pubkey]?.toList() ?: emptyList()
        override suspend fun revoke(clientPubkey: String) { server.sessions[account.pubkey]?.removeAll { it.clientPubkey == clientPubkey } }
        override fun loadKeys() = saved
        override fun saveKeys(keys: Map<String, String>): Boolean { saved = keys; return true }
    }

    /** A signer that counts its calls: sealed messages must never reach it. */
    private class CountingSigner(val inner: LocalSigner) : Signer by inner {
        var calls = 0
        override suspend fun sign(template: EventTemplate): Event { calls++; return inner.sign(template) }
        override suspend fun nip44Encrypt(peer: String, plaintext: String): String { calls++; return inner.nip44Encrypt(peer, plaintext) }
        override suspend fun nip44Decrypt(peer: String, payload: String): String { calls++; return inner.nip44Decrypt(peer, payload) }
    }

    private inner class Host(override val signer: CountingSigner, override val sealed: SealedEngine?) : DmHost {
        val queued = ArrayList<OutboxItem>()
        override val me: String get() = signer.pubkey
        override val domain = "belfry.example"
        override val blossom = "https://files.belfry.example"
        override val localOnly = false
        override fun now() = now
        var bridge: String? = null
        override fun bridgeKey(): String? = bridge
        override fun realName(pubkey: String) = ""
        override fun outbox(): List<OutboxItem> = queued
        override suspend fun enqueueSigned(target: Target, event: Event, dm: String?): String {
            val it = OutboxItem("l${queued.size}", target, event.kind, event.content, event.tags, event.createdAt, signed = event, dm = dm)
            queued.add(it); return it.localId
        }
        override suspend fun requeue(items: List<OutboxItem>) {}
        override fun addLocalEvents(events: List<Event>) {}
        override suspend fun queryMain(filter: JsonObject): List<Event> = emptyList()
        override suspend fun fetchBytes(url: String): ByteArray = ByteArray(0)
        var nip05Down = false
        override suspend fun nip05(name: String): String? = if (nip05Down) throw java.io.IOException("offline") else null
        override fun later(delayMs: Long, block: suspend () -> Unit) {}
        // files (vectors/dm-files.json): the item the outbox would hold, the bytes, an upload that works
        val files = ArrayList<OutboxItem>()
        val blobs = HashMap<String, ByteArray>()
        override fun putBlob(key: String, bytes: ByteArray) { blobs[key] = bytes }
        override fun blob(key: String): ByteArray? = blobs[key]
        override suspend fun enqueue(item: OutboxItem) { files.add(item) }
        override suspend fun uploadSealed(bytes: ByteArray, progress: (Long, Long) -> Unit): String = "https://files.belfry.example/" + sh.belfry.core.crypto.sha256Hex(bytes)
    }

    private val alice = LocalSigner.random()
    private val bob = LocalSigner.random()
    private val alicePhone = LocalSigner.random()
    private val bobPhone = LocalSigner.random()

    private fun engine(account: LocalSigner, device: LocalSigner) = SealedEngine(Ports(account), device, account.pubkey, clock = { now }, removalJitter = 0)

    private val hosts = HashMap<DirectMessages, Host>()
    private fun dmOf(h: Host) = DirectMessages(MemoryStore(), h).also { hosts[it] = h }

    private fun ready(): Pair<Triple<SealedEngine, DirectMessages, CountingSigner>, Triple<SealedEngine, DirectMessages, CountingSigner>> = runBlocking {
        server.live(alice.pubkey, alicePhone.pubkey, "Pixel 8")
        server.live(bob.pubkey, bobPhone.pubkey, "Bob's phone")
        val a = engine(alice, alicePhone); a.start("Pixel 8", "phone"); a.checkReady()
        val b = engine(bob, bobPhone); b.start("Bob's phone", "phone"); b.checkReady()
        val sa = CountingSigner(alice); val sb = CountingSigner(bob)
        Pair(Triple(a, dmOf(Host(sa, a)), sa), Triple(b, dmOf(Host(sb, b)), sb))
    }

    private fun conv(x: String) = "n:$x"
    /** What an older app sent in CONV: a kind 14 sealed by the device, one wrap for each person and one for its own account. */
    private fun oldSend(e: SealedEngine, to: LocalSigner, text: String, vararg more: List<String>): Pair<Event, List<Event>> = runBlocking {
        val r = GiftWrap.rumor(14, e.account, listOf(listOf("p", to.pubkey)) + more, text, now)
        r to e.seal(r, e.plan(conv(to.pubkey), listOf(to.pubkey)) as SealedEngine.Plan.Seal).map { it.wrap }
    }
    private fun List<Event>.to(p: LocalSigner) = first { it.tag("p") == p.pubkey }

    @Test fun receiveSealed() = runBlocking<Unit> {
        val (a, b) = ready()
        val toBob = oldSend(a.first, bob, "hello Bob").second.to(bob)
        b.second.offer(listOf(toBob))
        b.second.process()
        assertEquals("hello Bob", b.second.snapshot.value.thread(conv(alice.pubkey)).single().text)
        assertEquals(0, b.third.calls)
        assertTrue(b.first.sealedSince.containsKey(conv(alice.pubkey)))
    }

    /** A sealed reply (docs/one-shape.md 3) shows under its root. */
    @Test fun sealedReplyGoesUnderItsRoot() = runBlocking<Unit> {
        val (a, b) = ready()
        val (root, first) = oldSend(a.first, bob, "Could you bring the extension cable?")
        now += 1
        val reply = oldSend(a.first, bob, "The reel, please.", listOf("e", root.id, "", "root")).second
        b.second.offer(listOf(first.to(bob), reply.to(bob)))
        b.second.process()
        val snap = b.second.snapshot.value
        assertEquals(listOf("Could you bring the extension cable?"), snap.inline(conv(alice.pubkey)).map { it.text })
        assertEquals(listOf("The reel, please."), snap.replies(conv(alice.pubkey), root.id).map { it.text })
        assertEquals(0, b.third.calls)
    }

    /**
     * Xavier's mail to himself (2026-11-22): a device of mine not in my head gets a wrap to my letterbox it
     * can't open. No conversation shows it, so the snapshot counts it (Messages' waiting line, the push
     * that stays); the count survives a restart and a wrap seen twice counts once.
     */
    @Test fun lockedWrapIsCounted() = runBlocking<Unit> {
        val (a, _) = ready()
        val aliceTablet = LocalSigner.random()
        server.live(alice.pubkey, aliceTablet.pubkey, "Tablet")
        val tablet = engine(alice, aliceTablet)
        tablet.start("Tablet", "tablet")
        assertEquals(SealedEngine.Mine.WAITING, tablet.mine, "not allowed yet")
        val toMe = oldSend(a.first, bob, "Gate code is 4417.").second.to(alice)
        val store = MemoryStore()
        val host = Host(CountingSigner(alice), tablet)
        val dm = DirectMessages(store, host).also { hosts[it] = host }
        dm.offer(listOf(toMe)); dm.process()
        assertTrue(dm.snapshot.value.items.isEmpty(), "nothing it can show")
        assertEquals(1, dm.snapshot.value.lockedCount)
        assertEquals(0, host.signer.calls, "never the signer")
        dm.offer(listOf(toMe)); dm.process()
        assertEquals(1, dm.snapshot.value.lockedCount, "the same wrap once")
        val again = DirectMessages(store, host)
        assertEquals(1, again.snapshot.value.lockedCount, "kept across a restart, from the first snapshot")
        assertTrue(!sh.belfry.core.push.Push.dmsRead(0, again.snapshot.value.lockedCount), "its push stays")
        assertTrue(sh.belfry.core.push.Push.dmsRead(0, 0))
    }

    /** No engine yet: a sealed wrap is kept, never handed to the signer. */
    @Test fun sealedWrapKeptWithoutEngine() = runBlocking<Unit> {
        val (a, _) = ready()
        val toBob = oldSend(a.first, bob, "x").second.to(bob)
        val sb = CountingSigner(bob)
        val dm = dmOf(Host(sb, null))
        dm.offer(listOf(toBob)); dm.process()
        assertTrue(dm.snapshot.value.items.isEmpty())
        assertEquals(0, sb.calls)
    }

    /** §6: an old-style reaction after sealing is ignored; an old-style message is marked "not sealed". */
    @Test fun oldStyleAfterSealing() = runBlocking<Unit> {
        val (a, b) = ready()
        val toBob = oldSend(a.first, bob, "sealed one").second.to(bob)
        b.second.offer(listOf(toBob)); b.second.process()
        now += 60
        val old = GiftWrap.rumor(14, alice.pubkey, listOf(listOf("p", bob.pubkey)), "from an old app", now)
        val react = GiftWrap.rumor(7, alice.pubkey, listOf(listOf("e", old.id), listOf("p", bob.pubkey)), "👍", now)
        b.second.offer(listOf(GiftWrap.wrap(old, bob.pubkey, alice), GiftWrap.wrap(react, bob.pubkey, alice)))
        b.second.process()
        val t = b.second.snapshot.value.thread(conv(alice.pubkey))
        assertTrue(t.single { it.text == "from an old app" }.notSealed)
        assertTrue(b.second.snapshot.value.reactionsOf(old.id).isEmpty())
    }

    /** Third review P5: a failed lookup of an address on this belfry never turns a direct message into e-mail in clear. */
    @Test fun ownDomainLookupFailureRefuses() = runBlocking<Unit> {
        val (a, _) = ready()
        val host = hosts.getValue(a.second)
        host.nip05Down = true
        kotlin.test.assertFailsWith<sh.belfry.core.dm.DmException> { a.second.convFor("lina@belfry.example", emptyList()) }
        host.nip05Down = false
        assertEquals("m:ana@example.org", a.second.convFor("ana@example.org", emptyList()), "another domain is e-mail")
    }
}
