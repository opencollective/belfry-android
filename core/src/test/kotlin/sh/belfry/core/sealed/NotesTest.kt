package sh.belfry.core.sealed

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmHost
import sh.belfry.core.dm.DmReader
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.engine.SessionTyping
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.model.Notes
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.isValid
import sh.belfry.core.nostr.s
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.read.ReadState
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Notes to myself (collective-belfry docs/one-shape.md "Notes to myself"; SPEC 19.66): the `notes`
 * section of vectors/sealed.json, and the rules on the engine test's fake relay.
 */
class NotesTest {
    private val relay = SealedEngineTest.FakeRelay()
    private var now = 1_795_010_000L

    private inner class Ports(val account: LocalSigner, var saved: Map<String, String> = emptyMap()) : SealedPorts {
        var state: String? = null
        override suspend fun query(q: Query) = relay.query(q)
        override suspend fun publish(e: Event): Boolean { if (relay.refuse(e)) return false; relay.add(e); return true }
        override suspend fun signAsAccount(t: EventTemplate): Event = account.signNow(t)
        override suspend fun sessions(): List<SessionRow>? = emptyList()
        override suspend fun revoke(clientPubkey: String) {}
        override fun loadKeys() = saved
        override fun saveKeys(keys: Map<String, String>): Boolean { saved = keys; return true }
        override fun loadState(): String? = state
        override fun saveState(json: String) { state = json }
    }

    /** A signer that counts its calls: a sealed note must never reach it. */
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
        override fun bridgeKey(): String? = null
        override suspend fun encWrite(conv: String): sh.belfry.core.enc.EncWrite = sh.belfry.core.enc.EncWrite.Clear // as a guest's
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
        override suspend fun nip05(name: String): String? = null
        override fun later(delayMs: Long, block: suspend () -> Unit) {}
        val files = ArrayList<OutboxItem>()
        val blobs = HashMap<String, ByteArray>()
        override fun putBlob(key: String, bytes: ByteArray) { blobs[key] = bytes }
        override fun blob(key: String): ByteArray? = blobs[key]
        override suspend fun enqueue(item: OutboxItem) { files.add(item) }
        override suspend fun uploadSealed(bytes: ByteArray, progress: (Long, Long) -> Unit): String = "https://files.belfry.example/" + sh.belfry.core.crypto.sha256Hex(bytes)
    }

    private val alice = LocalSigner.random()
    private val bob = LocalSigner.random()
    private val phone = LocalSigner.random()
    private val bobPhone = LocalSigner.random()
    private val me get() = alice.pubkey
    private val notes get() = Notes.conv(me)

    private fun engine(account: LocalSigner = alice, device: LocalSigner = phone, ports: Ports = Ports(account)) =
        SealedEngine(ports, device, account.pubkey, clock = { now }, removalJitter = 0)

    private class Side(val eng: SealedEngine?, val host: NotesTest.Host, val dm: DirectMessages, val signer: CountingSigner)

    private fun side(eng: SealedEngine?, account: LocalSigner = alice): Side {
        val s = CountingSigner(account)
        val h = Host(s, eng)
        return Side(eng, h, DirectMessages(MemoryStore(), h), s)
    }

    /** The rumor inside a sealed wrap of the outbox, opened with the engine's own keys. */
    private fun opened(eng: SealedEngine, wrap: Event): Opening.Opened = assertIs<Opening.Opened>(Sealing.open(wrap, eng.keys))

    // ---- the conversation and its row ------------------------------------------------------------

    @Test fun theConversationIsTheDmIdOfMe() {
        assertEquals("n:$me", Notes.conv(me))
        assertTrue(Notes.isNotes(Notes.conv(me), me))
        assertFalse(Notes.isNotes("n:${bob.pubkey}", me))
        assertFalse(Notes.isNotes("n:", ""), "no account, no notes")
        // the id a rumor of mine with one p tag, my own, lands in
        val r = GiftWrap.rumor(14, me, Notes.pTags(notes, me, MailThreads.peers(notes)), "x", now)
        assertEquals(listOf(listOf("p", me)), r.tags)
        assertEquals(notes, DmReader.convOf(r, me, null))
        // any other conversation keeps its p tags: the others, never me
        assertEquals(listOf(listOf("p", bob.pubkey)), Notes.pTags("n:${bob.pubkey}", me, listOf(bob.pubkey, me)))
    }

    private fun dm(rid: String, conv: String, from: String, at: Long, text: String) = Dm(rid, conv, from, from == me, at, 14, text)

    @Test fun theRowIsAlwaysFirstAndNeverUnread() {
        // empty: the row is there, alone
        val empty = DmSnapshot(emptyList(), emptyMap(), ReadState.EMPTY, me, now)
        assertEquals(listOf(notes), empty.messagesRows.map { it.conv })
        assertTrue(empty.messagesRows[0].notes)
        assertNull(empty.messagesRows[0].thread)
        assertNull(empty.lastNote)
        // an old note, newer messages from others: still first; the others newest first
        val carol = LocalSigner.random().pubkey
        val items = listOf(
            dm("a", notes, me, now - 5000, "Bring the extension reel"),
            dm("b", "n:${bob.pubkey}", bob.pubkey, now - 100, "See you Sunday!"),
            dm("c", "n:$carol", carol, now - 50, "Thanks for the soup!"),
            // a copy of a note that did not come back as mine (it cannot, but the count must not depend on it)
            dm("d", notes, me, now - 10, "Where the shed key hangs").copy(mine = false),
        )
        val s = DmSnapshot(items, emptyMap(), ReadState.EMPTY, me, now)
        assertEquals(listOf(notes, "n:$carol", "n:${bob.pubkey}"), s.messagesRows.map { it.conv })
        assertEquals(listOf(true, false, false), s.messagesRows.map { it.notes })
        assertEquals(0, s.messagesRows[0].unread)
        assertEquals(0, s.threads.first { it.conv == notes }.unread)
        assertEquals(2, s.unreadTotal, "the two conversations, never Notes")
        assertEquals("Where the shed key hangs", s.lastNote?.text)
        // no other conversation is the notes row
        assertEquals(1, s.messagesRows.count { it.notes })
    }

    @Test fun theWords() {
        assertEquals("Notes to myself", Notes.TITLE)
        assertEquals("Only you can read these", Notes.EMPTY_PREVIEW)
        assertEquals("Encrypted for your own devices. Nobody else can read your notes, not the belfry's admins either.", Notes.line(sealed = true))
        assertEquals("Private to your account. Not end-to-end encrypted on this account.", Notes.line(sealed = false))
        assertFalse(Notes.line(sealed = false).contains("obody else"), "never the claim on an account that is not sealed")
        assertEquals("Note to myself", Notes.PLACEHOLDER)
    }

    // ---- no typing events ------------------------------------------------------------------------

    @Test fun noTypingEvents() {
        assertTrue(Typing.recipients(notes, me).isEmpty(), "nobody to tell")
        val world = World(emptyList(), ctx = WorldContext(me = me))
        val typing = SessionTyping(CoroutineScope(Dispatchers.Unconfined), me, alice, { now }, { now.toDouble() }, { null }, { world }, { true }, { false })
        assertFalse(typing.allowed(TypingPlace.dm(notes)), "not sealed either: still none")
        assertTrue(typing.allowed(TypingPlace.dm("n:${bob.pubkey}")))
        // and one that arrives is no place
        assertNull(Typing.placeOfRumor(Typing.dmRumor(me, listOf(me), now = now), me))
    }

    // ---- sealing ---------------------------------------------------------------------------------

    /**
     * UI-84 / CH-101 (the lead 2026-12-14): in a private conversation a mention is nostr:npub in the text ONLY, never a p (every
     * p of a kind 14 / 15 is a participant): a DM, Notes, and a file + caption in a DM thread. And a file in a DM thread is a
     * kind 15 whose LAST tag is ["e", root, "", "root"], its caption a kind 14 with the same, as in v0.18.0.
     */
    @Test fun aMentionIsNeverAPInAPrivateConversationAndAThreadFileCarriesItsRoot() = runBlocking<Unit> {
        val carol = LocalSigner.random().pubkey
        val text = "Ask nostr:" + sh.belfry.core.crypto.Bech32.npub(carol) + " about the shed"
        // a DM (NIP-17, the old way: the rumor is readable here)
        val old = side(null)
        val withBob = "n:${bob.pubkey}"
        old.dm.send(withBob, text)
        val dm = GiftWrap.unwrap(old.host.queued.map { it.signed!! }.single { it.tag("p") == me }, old.signer)!!.rumor
        assertEquals(14, dm.kind)
        assertEquals(listOf(bob.pubkey), dm.tagValues("p"), "the participants only, never the person mentioned")
        assertTrue(dm.content.contains(sh.belfry.core.crypto.Bech32.npub(carol)), "the mention stays in the text")
        // Notes: one p, me
        old.dm.send(notes, text)
        assertEquals(listOf(me), GiftWrap.unwrap(old.host.queued.last().signed!!, old.signer)!!.rumor.tagValues("p"))
        // a file and its caption in a DM thread
        val root = "9".repeat(64)
        old.host.queued.clear()
        old.dm.sendFiles(withBob, listOf(sh.belfry.core.dm.DmNewFile("shed.jpg", "image/jpeg", ByteArray(64) { 3 }, 4, 4)), caption = text, root = root)
        val item = old.host.files.single()
        val file = GiftWrap.unwrap(old.dm.prepareFile(item) {}.single { it.tag("p") == me }, old.signer)!!.rumor
        assertEquals(15, file.kind)
        assertEquals(listOf("e", root, "", "root"), file.tags.last(), "the thread's root, last, in the 4-element form")
        assertEquals(listOf(bob.pubkey), file.tagValues("p"))
        val caption = GiftWrap.unwrap(old.host.queued.map { it.signed!! }.single { it.tag("p") == me }, old.signer)!!.rumor
        assertEquals(14, caption.kind)
        assertTrue(listOf("e", root, "", "root") in caption.tags)
        assertEquals(file.tag("group"), caption.tag("group"), "one group: the file and its caption")
        assertEquals(listOf(bob.pubkey), caption.tagValues("p"))
    }

    /** Old unsealed notes stay readable; one that arrives the old way after sealing is marked like any old message. */
    @Test fun oldNotesStayAndLateOnesAreMarked() = runBlocking<Unit> {
        val before = side(null)
        before.dm.send(notes, "An old note")
        val oldWrap = before.host.queued.single().signed!!
        val eng = engine(); eng.start("Pixel 8", "phone")
        val a = side(eng)
        a.dm.offer(listOf(oldWrap)); a.dm.process()
        now += 10
        val note = GiftWrap.rumor(14, me, listOf(listOf("p", me)), "A sealed note", now)
        a.dm.offer(eng.seal(note, assertIs<SealedEngine.Plan.Seal>(eng.plan(notes, emptyList()))).map { it.wrap }); a.dm.process()
        now += 100
        before.dm.send(notes, "Written the old way, later")
        a.dm.offer(listOf(before.host.queued.last().signed!!)); a.dm.process()
        val t = a.dm.snapshot.value.thread(notes)
        assertEquals(listOf("An old note", "A sealed note", "Written the old way, later"), t.map { it.text })
        assertEquals(listOf(false, false, true), t.map { it.notSealed })
    }

    // ---- silent wraps (docs/sealed.md §4 "Silent wraps", SPEC 19.67) -----------------------------

    private fun silent(w: Event) = GiftWrap.isSilent(w)

    /** Unencrypted (NIP-17, §25): the copy to myself is silent, the other person's never. */
    @Test fun myOwnCopyIsSilent() = runBlocking<Unit> {
        val o = side(null)
        o.dm.send("n:${bob.pubkey}", "The old way")
        val old = o.host.queued.map { it.signed!! }
        assertTrue(silent(old.single { it.tag("p") == me }))
        assertFalse(silent(old.single { it.tag("p") == bob.pubkey }))
        o.dm.send(notes, "An old note")
        assertTrue(silent(o.host.queued.last().signed!!))
    }

    private val sv get() = v["silent"] as JsonObject

    @Test fun vectorsSilentTags() {
        assertEquals(strs(sv["tag"]), GiftWrap.SILENT)
        val all = (sv["tags"] as JsonArray).map { it as JsonObject }
        assertTrue(all.size >= 12)
        for (c in all) {
            val tags = (c["tags"] as JsonArray).map { strs(it) }
            val wrap = Event("", "", 0, 1059, tags, "", "")
            assertEquals((c["expected"] as JsonObject)["silent"]!!.jsonPrimitive.boolean, GiftWrap.isSilent(wrap), c.s("name"))
        }
        // never read on anything but a wrap
        assertFalse(GiftWrap.isSilent(Event("", "", 0, 14, listOf(GiftWrap.SILENT), "", "")))
    }

    @Test fun vectorsSilentWrapsOpenAsBefore() = runBlocking<Unit> {
        val account = LocalSigner((keys[sv.s("account")!!] as JsonObject).s("secret")!!)
        val kc = KeyChain().also { it.add(pub(sv.s("letterbox")!!), sv.s("letterbox_secret")!!) }
        val all = (sv["wraps"] as JsonArray).map { it as JsonObject }
        assertTrue(all.size >= 4)
        for (c in all) {
            val name = c.s("name")!!
            val e = c["expected"] as JsonObject
            val wrap = ev(c["wrap"] as JsonObject)
            assertTrue(wrap.isValid(), name)
            assertEquals(e["silent"]!!.jsonPrimitive.boolean, GiftWrap.isSilent(wrap), name)
            val want = (e["rumor"] as JsonObject).s("id")
            if (c["sealed"]!!.jsonPrimitive.boolean) {
                val o = assertIs<Opening.Opened>(Sealing.open(wrap, kc), name)
                assertEquals(want, o.rumor.id, name); assertEquals(e.s("seal_pubkey"), o.sealPubkey, name)
            } else {
                assertEquals(Opening.NotSealed, Sealing.open(wrap, kc), name)
                val o = assertNotNull(GiftWrap.unwrap(wrap, account), name)
                assertEquals(want, o.rumor.id, name); assertEquals(e.s("seal_pubkey"), o.sealPubkey, name)
            }
        }
        // and through the whole reading path: the sealed one lands in Notes once, the old-style one too
        relay.events.clear()
        val root = ((v["notes"] as JsonObject)["wrap"] as JsonObject)["chain"] as JsonObject
        relay.add(ev(root["anchor"] as JsonObject)); evs(root["rosters"]).forEach { relay.add(it) }
        val device = LocalSigner((keys["alice_phone"] as JsonObject).s("secret")!!)
        val eng = engine(account, device, Ports(account, mapOf(pub(sv.s("letterbox")!!) to sv.s("letterbox_secret")!!)))
        eng.start("Pixel 8", "phone")
        val a = side(eng, account)
        a.dm.offer(all.map { ev(it["wrap"] as JsonObject) }); a.dm.process()
        assertEquals(listOf("Where the shed key hangs"), a.dm.snapshot.value.thread(Notes.conv(account.pubkey)).map { it.text })
    }

    // ---- vectors/sealed.json "notes" -------------------------------------------------------------

    private val v = Vectors.load("sealed.json")
    private val n = v["notes"] as JsonObject
    private val keys = v["keys"] as JsonObject
    private fun pub(name: String) = (keys[name] as JsonObject).s("pubkey")!!
    private fun secretOf(pubkey: String) = keys.values.map { it as JsonObject }.first { it.s("pubkey") == pubkey }.s("secret")!!
    private fun ev(o: JsonObject): Event = Event.fromJson(o)!!
    private fun evs(a: Any?): List<Event> = (a as? JsonArray)?.map { ev(it as JsonObject) } ?: emptyList()
    private fun strs(a: Any?) = (a as JsonArray).map { it.jsonPrimitive.content }
    private fun rumorOf(o: JsonObject): Event =
        GiftWrap.rumor(o["kind"]!!.jsonPrimitive.int, o.s("pubkey")!!, ev(JsonObject(o + mapOf("sig" to JsonPrimitive("")))).tags, o.s("content")!!, o["created_at"]!!.jsonPrimitive.long)

    @Test fun vectorsRumors() {
        val account = n.s("account")!!
        val c = n["conversation"] as JsonObject
        assertEquals(listOf(account), strs(c["participants"]))
        assertEquals(c.s("android_id"), Notes.conv(account))
        val all = (n["rumors"] as JsonArray).map { it as JsonObject }
        assertTrue(all.size >= 9)
        for (k in all) {
            val name = k.s("name")!!
            val r = k["rumor"] as JsonObject
            val rumor = rumorOf(r)
            assertEquals(r.s("id"), rumor.id, name)
            val e = k["expected"] as JsonObject
            assertEquals(strs(e["participants"]), (listOf(rumor.pubkey) + rumor.tagValues("p")).toSortedSet().toList(), name)
            val conv = DmReader.convOf(rumor, account, null)
            assertEquals(e["notes"]!!.jsonPrimitive.boolean, Notes.isNotes(conv, account), name)
        }
        // what this implementation writes for a note is the first case's rumor, to the letter
        val first = all.first()["rumor"] as JsonObject
        val conv = Notes.conv(account)
        val mine = GiftWrap.rumor(14, account, Notes.pTags(conv, account, MailThreads.peers(conv)), first.s("content")!!, first["created_at"]!!.jsonPrimitive.long)
        assertEquals(first.s("id"), mine.id)
        assertEquals(first.toString(), mine.copy(sig = "").toJsonString(), "serialised as the vectors are")
    }

    @Test fun vectorsWrap() {
        val w = n["wrap"] as JsonObject
        val e = w["expected"] as JsonObject
        val ch = w["chain"] as JsonObject
        val chain = Chain.of(n.s("account")!!, listOf(ev(ch["anchor"] as JsonObject)), evs(ch["rosters"]))!!
        assertEquals(e["chain_ready"]!!.jsonPrimitive.boolean, chain.ready)
        val wrap = ev(w["wrap"] as JsonObject)
        assertEquals(n.s("account"), wrap.tag("p"))
        assertEquals(chain.head.lb, wrap.tag("lb"), "to my own head letterbox")
        val o = assertIs<Opening.Opened>(Sealing.open(wrap, KeyChain().also { it.add(pub(w.s("letterbox")!!), w.s("letterbox_secret")!!) }))
        assertEquals(e.s("seal_pubkey"), o.sealPubkey)
        assertEquals((e["rumor"] as JsonObject).s("id"), o.rumor.id)
        assertEquals(listOf(listOf("p", n.s("account")!!)), o.rumor.tags)
        val verdict = Sealing.verdict(o, chain, firstSeen = wrap.createdAt, now = wrap.createdAt + 10, myLetterboxes = chain.letterboxes.toSet())
        assertEquals(e["accepted"]!!.jsonPrimitive.boolean, verdict == Sealing.Verdict.ACCEPT, "accepted without ready")
        assertEquals(1, e["wraps"]!!.jsonPrimitive.int)
    }
}
