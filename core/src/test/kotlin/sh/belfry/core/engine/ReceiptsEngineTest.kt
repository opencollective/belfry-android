package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.withId
import sh.belfry.core.read.ReadState
import sh.belfry.core.receipts.ReadValue
import sh.belfry.core.receipts.Receipt
import sh.belfry.core.receipts.ReceiptGates
import sh.belfry.core.receipts.ReceiptPeople
import sh.belfry.core.receipts.Receipts
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.store.Store
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** receipts.md: the book (reading, "up to"), and both writers with their gates (both ship on since 2026-12-04). */
class ReceiptsEngineTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val me = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val carol = "c".repeat(64)
    private val relay = "d".repeat(64)
    private val g = "garden"
    private val now = System.currentTimeMillis() / 1000

    @AfterTest
    fun tearDown() {
        ReceiptGates.groupWriter = true
        ReceiptGates.privateWriter = true
        scope.cancel()
    }

    private fun ev(pk: String, at: Long, kind: Int, tags: List<List<String>>, content: String = ""): Event = Event("", pk, at, kind, tags, content).withId()

    private val base = listOf(
        ev(relay, 10, 39000, listOf(listOf("d", g), listOf("name", "garden"))),
        ev(relay, 10, 39002, listOf(listOf("d", g), listOf("p", me), listOf("p", bob), listOf("p", carol))),
    )
    private val bobSays = ev(bob, now - 30, 9, listOf(listOf("h", g)), "Who has the key?")
    private val mine = ev(me, now - 20, 9, listOf(listOf("h", g)), "I do")

    private inner class FakeHost(var events: List<Event>, var dms: DmSnapshot = DmSnapshot.empty(me), var isPrivate: Boolean = false) : SessionReceipts.Host {
        val groupSent = CopyOnWriteArrayList<Pair<Int, List<List<String>>>>()
        val dmSent = CopyOnWriteArrayList<Pair<String, List<List<String>>>>()
        var read = ReadState(s = 0)
        override fun world(): World = World(events, emptyList(), WorldContext(me = me, domain = "belfry.example"))
        override fun dms(): DmSnapshot = dms
        override fun read(): ReadState = read
        override fun writes(): Boolean = true
        override fun privateGroup(groupId: String): Boolean = isPrivate
        override fun newestIn(groupId: String): Long = events.filter { it.tag("h") == groupId }.maxOf { it.createdAt }
        override suspend fun enqueueGroup(groupId: String, kind: Int, tags: List<List<String>>): Boolean { groupSent.add(kind to tags); return true }
        override suspend fun sendDm(conv: String, tags: List<List<String>>): Boolean { dmSent.add(conv to tags); return true }
        var device: String? = null
        override fun device(): String? = device
    }

    private object Local : ReceiptSettings.Host {
        override fun shared(): Boolean = false
        override suspend fun encryptToSelf(text: String) = text
        override suspend fun decryptFromSelf(payload: String) = payload
        override suspend fun publish(content: String, minCreatedAt: Long) {}
    }

    private fun receipts(store: Store, host: FakeHost): SessionReceipts =
        SessionReceipts(store, scope, me, { now }, host, Local).also { r ->
            for (w in listOf(r.groupWriter, r.dmWriter)) { w.debounceMs = 10; w.gapMs = 0; w.spacingMs = 0 }
        }

    private suspend fun until(what: String, cond: () -> Boolean) {
        if (withTimeoutOrNull(5_000) { while (!cond()) delay(10); true } != true) fail("timed out waiting for: $what")
    }

    private fun tag(tags: List<List<String>>, k: String) = tags.firstOrNull { it[0] == k }?.get(1)

    @Test
    fun theGroupWriterIsOffUntilItsGateIsOn() = runBlocking<Unit> {
        ReceiptGates.groupWriter = false
        val host = FakeHost(base + bobSays + mine)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(bobSays))
        delay(200)
        assertTrue(host.groupSent.isEmpty(), "the gate is off: nothing written")
    }

    @Test
    fun theGroupWriterWritesA38576WhenAValueMovesAndNeverTheSameTwice() = runBlocking<Unit> {
        ReceiptGates.groupWriter = true
        val store = MemoryStore()
        val host = FakeHost(base + bobSays + mine)
        host.read = ReadState(s = 0).mark('c', g, now - 30)
        val r = receipts(store, host)
        r.offer(listOf(bobSays))
        until("a receipt") { host.groupSent.size == 1 }
        val (kind, tags) = host.groupSent.single()
        assertEquals(38576, kind)
        assertEquals(g, tag(tags, "d"))
        assertEquals(g, tag(tags, "h"))
        assertEquals((now - 20).toString(), tag(tags, "delivered"))
        assertEquals((now - 30).toString(), tag(tags, "read"))
        // the same values again: never sent
        r.offer(listOf(bobSays))
        delay(200)
        assertEquals(1, host.groupSent.size)
        // ... also after a restart (the last sent is kept)
        val again = receipts(store, host)
        again.offer(listOf(bobSays))
        delay(200)
        assertEquals(1, host.groupSent.size)
        // reading moves it forward
        host.read = host.read.mark('c', g, now - 20)
        again.readGroup(g)
        until("a second receipt") { host.groupSent.size == 2 }
        assertEquals((now - 20).toString(), tag(host.groupSent[1].second, "read"))
        // my receipts off: ["read","off"], delivered still sent
        again.settings.set(false)
        again.readGroup(g)
        until("off") { host.groupSent.size == 3 }
        assertEquals("off", tag(host.groupSent[2].second, "read"))
        assertNotNull(tag(host.groupSent[2].second, "delivered"))
    }

    @Test
    fun myOwnMessageOrAReceiptNeverTriggersAWrite() = runBlocking<Unit> {
        ReceiptGates.groupWriter = true
        val host = FakeHost(base + bobSays + mine)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(mine, ev(bob, now, 38576, listOf(listOf("d", g), listOf("h", g), listOf("delivered", "1")))))
        delay(200)
        assertTrue(host.groupSent.isEmpty())
    }

    @Test
    fun aPrivateGroupsReceiptIsAn8576BehindThePrivateGate() = runBlocking<Unit> {
        ReceiptGates.groupWriter = true
        ReceiptGates.privateWriter = false
        val host = FakeHost(base + bobSays + mine, isPrivate = true)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(bobSays))
        delay(200)
        assertTrue(host.groupSent.isEmpty(), "the private gate is off")
        ReceiptGates.privateWriter = true
        r.offer(listOf(bobSays))
        until("an 8576") { host.groupSent.size == 1 }
        assertEquals(8576, host.groupSent.single().first)
        assertNull(tag(host.groupSent.single().second, "d"))
        assertEquals(g, tag(host.groupSent.single().second, "h"))
        // receipt-copies.json: the h tag, delivered, read; never thread entries
        assertEquals(listOf("h", "delivered", "read"), host.groupSent.single().second.map { it[0] })
    }

    @Test
    fun overAHundredMembersNothingIsWritten() = runBlocking<Unit> {
        ReceiptGates.groupWriter = true
        val many = ev(relay, 11, 39002, listOf(listOf("d", g), listOf("p", me)) + (1..101).map { listOf("p", it.toString().padStart(64, '0')) })
        val host = FakeHost(base + many + bobSays + mine)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(bobSays))
        delay(200)
        assertTrue(host.groupSent.isEmpty())
    }

    @Test
    fun thePeopleWriterSendsAn8576WhenSomeoneElsesMessageArrives() = runBlocking<Unit> {
        val conv = "n:$bob"
        fun snap(vararg d: Dm) = DmSnapshot(d.toList(), emptyMap(), ReadState.EMPTY, me)
        val first = Dm("r1", conv, bob, false, now - 60, 14, "Hi")
        val second = Dm("r2", conv, bob, false, now - 10, 14, "There?")
        ReceiptGates.privateWriter = false
        val store = MemoryStore()
        val host = FakeHost(base, snap(first))
        val r = receipts(store, host)
        r.dmsChanged(host.dms) // the first look: nothing moved yet
        host.dms = snap(first, second)
        r.dmsChanged(host.dms)
        delay(200)
        assertTrue(host.dmSent.isEmpty(), "the gate is off")
        ReceiptGates.privateWriter = true
        host.dms = snap(first, second, Dm("r3", conv, bob, false, now - 5, 14, "Hello?"))
        r.dmsChanged(host.dms)
        until("an 8576") { host.dmSent.size == 1 }
        assertEquals(conv, host.dmSent.single().first)
        assertEquals((now - 5).toString(), tag(host.dmSent.single().second, "delivered"))
        // equal: never again
        r.readConv(conv)
        delay(200)
        assertEquals(1, host.dmSent.size)
        // Notes to myself: never
        assertNull(r.dmValues("n:$me"))
    }

    @Test
    fun notesSendReadOnlyForWhatThisDeviceShowedNeverASyncedMark() = runBlocking<Unit> {
        // MSG-106 (the lead, 2026-12-14): the phone writes with Notes open, the read state syncs to the tablet; the tablet
        // (Notes never opened) sends delivered only; once Notes is on ITS screen it sends read. The setting doesn't apply.
        val notes = "n:$me"
        val phone = "e".repeat(64)
        val tablet = "f".repeat(64)
        val note = Dm("n1", notes, me, true, now - 30, 14, "milk", enc = true, device = phone)
        val host = FakeHost(base, DmSnapshot(listOf(note), emptyMap(), ReadState.EMPTY, me))
        host.device = tablet
        host.read = ReadState(s = 0).mark('d', notes, now - 30) // the phone's mark, synced here
        val r = receipts(MemoryStore(), host)
        r.settings.set(false)
        r.dmsChanged(host.dms)
        r.dmsChanged(host.dms)
        until("the tablet's receipt") { host.dmSent.size == 1 }
        assertEquals(notes, host.dmSent[0].first)
        assertEquals((now - 30).toString(), tag(host.dmSent[0].second, "delivered"))
        assertEquals("0", tag(host.dmSent[0].second, "read"), "never read for a note this tablet didn't show")
        r.readConv(notes)
        delay(200)
        assertEquals(1, host.dmSent.size, "the synced mark moves nothing")
        // Notes opened on the tablet
        r.shownHere(notes, now - 30)
        until("read") { host.dmSent.size == 2 }
        assertEquals((now - 30).toString(), tag(host.dmSent[1].second, "read"), "read, even with my Read receipts off")
        // the phone itself answers none of its own notes
        host.device = phone
        assertNull(r.dmValues(notes))
    }

    @Test
    fun bothWritersShipOn() {
        // the lead, 2026-11-30: 38576 verified live on the groups relay (receipts.md §8, server 164c5dc);
        // 2026-12-04: the 8576 gate lifted on Xavier's word (receipts.md §3)
        assertTrue(ReceiptGates.groupWriter)
        assertTrue(ReceiptGates.privateWriter)
    }

    @Test
    fun everyGroupReceiptCarriesItsHTagEqualToItsD() = runBlocking<Unit> {
        // receipts.md §2 (server 164c5dc): a copy without h replaces the good one and is then not served by #h
        val host = FakeHost(base + bobSays + mine)
        host.read = ReadState(s = 0).mark('c', g, now - 30)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(bobSays))
        until("a receipt") { host.groupSent.size == 1 }
        host.read = host.read.mark('c', g, now - 20)
        r.readGroup(g)
        until("a second receipt") { host.groupSent.size == 2 }
        r.settings.set(false)
        r.readGroup(g)
        until("off") { host.groupSent.size == 3 }
        for ((kind, tags) in host.groupSent) {
            assertEquals(38576, kind)
            assertEquals(listOf(listOf("h", g)), tags.filter { it[0] == "h" }, "exactly one h, the group")
            assertEquals(listOf(listOf("d", g)), tags.filter { it[0] == "d" }, "exactly one d, the group")
            assertTrue(Receipts.groupCopyCounts(tags), "my own copy must count for readers")
        }
    }

    @Test
    fun aGroupReceiptWithoutHOrWhoseHDiffersFromItsDIsIgnored() {
        val host = FakeHost(base + mine)
        val r = receipts(MemoryStore(), host)
        val values = listOf(listOf("delivered", (now - 20).toString()), listOf("read", (now - 20).toString()))
        r.offer(listOf(
            ev(bob, now - 5, 38576, listOf(listOf("d", g)) + values),                       // no h
            ev(bob, now - 4, 38576, listOf(listOf("d", "elsewhere"), listOf("h", g)) + values), // h differs from d
            ev(carol, now - 4, 38576, listOf(listOf("h", g)) + values),                     // no d
            ev(carol, now - 3, 38576, listOf(listOf("d", g), listOf("h", "elsewhere")) + values),
        ))
        assertTrue(r.book.of(ReceiptBook.group(g)).isEmpty(), "none of them counts in the group")
        assertTrue(r.book.of(ReceiptBook.group("elsewhere")).isEmpty(), "nor in the group its h names")
        // a good copy still counts
        r.offer(listOf(ev(bob, now - 2, 38576, listOf(listOf("d", g), listOf("h", g)) + values)))
        assertEquals(Receipt(now - 20, ReadValue.At(now - 20)), r.book.of(ReceiptBook.group(g))[bob]!!.receipt)
        // the pure rule
        assertTrue(Receipts.groupCopyCounts(Receipts.groupPlaceTags(g)))
        assertFalse(Receipts.groupCopyCounts(listOf(listOf("d", g))))
        assertFalse(Receipts.groupCopyCounts(listOf(listOf("d", g), listOf("h", "x"))))
        assertFalse(Receipts.groupCopyCounts(listOf(listOf("d", ""), listOf("h", ""))))
    }

    @Test
    fun theBookKeepsTheHighestValuesEverSeenAndOnlyMembersCount() {
        val host = FakeHost(base + mine)
        val r = receipts(MemoryStore(), host)
        r.offer(listOf(
            ev(bob, now - 5, 38576, listOf(listOf("d", g), listOf("h", g), listOf("delivered", (now - 20).toString()), listOf("read", (now - 20).toString()))),
            // a racing device's newer, lower copy: not a step back
            ev(bob, now - 1, 38576, listOf(listOf("d", g), listOf("h", g), listOf("delivered", "100"), listOf("read", "100"))),
            ev(carol, now - 4, 38576, listOf(listOf("d", g), listOf("h", g), listOf("delivered", (now - 20).toString()), listOf("read", "50"))),
            // not a member: ignored where it is read
            ev("e".repeat(64), now - 4, 38576, listOf(listOf("d", g), listOf("h", g), listOf("delivered", now.toString()), listOf("read", now.toString()))),
        ))
        assertEquals(Receipt(now - 20, ReadValue.At(now - 20)), r.book.of(ReceiptBook.group(g))[bob]!!.receipt)
        val f = ReceiptPeople.group(host.world(), g, now - 20, null, r.book.state.value, myOff = false)
        assertEquals(listOf(true, true), f.people.map { it.deliveredAt != null })
        assertEquals(listOf(true, false), f.people.map { it.readAt != null })
        assertEquals(now - 5, f.people.first { it.readAt != null }.readAt, "read at the copy that first reached it")
        // kept across restarts
        assertEquals(r.book.state.value, ReceiptBook(MemoryStore().also { it.set(ReceiptBook.K_BOOK, ReceiptBook.serialize(r.book.state.value)) }).state.value)
    }

    @Test
    fun aPeopleReceiptIsKeptForItsConversation() {
        val r = receipts(MemoryStore(), FakeHost(base))
        r.dmReceipt("n:$bob", bob, listOf(listOf("p", me), listOf("delivered", "10"), listOf("read", "off")), now)
        assertEquals(Receipt(10, ReadValue.Off), r.book.of(ReceiptBook.conv("n:$bob"))[bob]!!.receipt)
    }

    @Test
    fun firstDmTriggersDeliveredReceiptAndExcludesOwnMessages() = runBlocking<Unit> {
        val conv = "n:$bob"
        val fromBob = Dm("r1", conv, bob, false, now - 40, 14, "Hello")
        val myReply = Dm("r2", conv, me, true, now - 10, 14, "Hi back")
        val host = FakeHost(base, DmSnapshot(listOf(fromBob, myReply), emptyMap(), ReadState.EMPTY, me))
        val r = receipts(MemoryStore(), host)
        r.dmsChanged(host.dms)
        until("first dm receipt") { host.dmSent.size == 1 }
        assertEquals(conv, host.dmSent.single().first)
        // delivered must reflect Bob's newest message, never my own newer reply
        assertEquals((now - 40).toString(), tag(host.dmSent.single().second, "delivered"))
        assertEquals("0", tag(host.dmSent.single().second, "read"))
    }
}
