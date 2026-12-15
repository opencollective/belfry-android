package sh.belfry.core.dm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.model.Notes
import sh.belfry.core.model.PersonalTodos
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * CH-102, the lead's condition (2026-12-15): reading Notes copies an older build marked seen once more may bring out
 * personal to-dos ONLY. No message comes back or reads as new, no count moves, `seen` stays as it was.
 */
class PersonalTodosRereadTest {
    private val me = LocalSigner.random()
    private val bob = LocalSigner.random()
    private val now = 1_797_400_500L

    private inner class Host : DmHost {
        override val me: String get() = this@PersonalTodosRereadTest.me.pubkey
        override val domain = "belfry.example"
        override val blossom = "https://files.belfry.example"
        override val localOnly = false
        override val signer = this@PersonalTodosRereadTest.me
        override fun now() = now
        override fun bridgeKey(): String? = null
        override fun realName(pubkey: String) = ""
        override fun outbox(): List<OutboxItem> = emptyList()
        override suspend fun enqueueSigned(target: Target, event: Event, dm: String?): String = "l"
        override suspend fun requeue(items: List<OutboxItem>) {}
        override fun addLocalEvents(events: List<Event>) {}
        override suspend fun queryMain(filter: JsonObject): List<Event> = emptyList()
        override suspend fun fetchBytes(url: String): ByteArray = ByteArray(0)
        override suspend fun nip05(name: String): String? = null
        override fun later(delayMs: Long, block: suspend () -> Unit) {}
    }

    private fun wrapToMe(r: Event, from: LocalSigner): Event = runBlocking { GiftWrap.wrap(r, me.pubkey, from) }

    @Test
    fun theRereadBringsOutToDosOnly() = runBlocking<Unit> {
        val dm = DirectMessages(MemoryStore(), Host())
        val notes = Notes.conv(me.pubkey)
        val (k, t, c) = PersonalTodos.create(me.pubkey, "Renew the passport")
        val todo = GiftWrap.rumor(k, me.pubkey, t, c, now - 300)
        val oldNote = GiftWrap.rumor(14, me.pubkey, listOf(listOf("p", me.pubkey)), "An old note", now - 200)
        val fromBob = GiftWrap.rumor(14, bob.pubkey, listOf(listOf("p", me.pubkey)), "Hello from Bob", now - 100)
        val reaction = GiftWrap.rumor(7, me.pubkey, listOf(listOf("p", me.pubkey), listOf("e", oldNote.id)), "👍", now - 50)
        val wraps = listOf(wrapToMe(todo, me), wrapToMe(oldNote, me), wrapToMe(fromBob, bob), wrapToMe(reaction, me))
        // an older build: Bob's message read (and unread), everything else marked seen without being kept
        dm.offer(listOf(wraps[2]))
        dm.process()
        dm.markSeenForTest(wraps.map { it.id })
        val before = dm.snapshot.value
        val seenBefore = dm.seenForTest()
        assertTrue(before.items.any { it.text == "Hello from Bob" }, "Bob's message was read by the ordinary path")

        assertEquals(1, dm.rereadForTodos(wraps), "one to-do came out")
        val after = dm.snapshot.value
        assertEquals(listOf("Renew the passport"), after.personalTodos.map { it.title }, "the to-do is there")
        assertEquals(before.items.map { it.rid to it.text }.toSet(), after.items.map { it.rid to it.text }.toSet(), "no message came back")
        assertTrue(after.thread(notes).isEmpty(), "the old note stays dropped: nothing new in Notes")
        assertEquals(before.reactions, after.reactions, "no reaction taken")
        assertEquals(before.unreadTotal, after.unreadTotal, "no count moved")
        assertEquals(before.threads.map { it.conv to it.unread }, after.threads.map { it.conv to it.unread }, "no thread reads as new")
        assertEquals(seenBefore, dm.seenForTest(), "seen stays as it was")

        assertEquals(0, dm.rereadForTodos(wraps), "a second read brings nothing new")
    }

    @Test
    fun aCopyNotSeenYetIsLeftToTheOrdinaryPath() = runBlocking<Unit> {
        val dm = DirectMessages(MemoryStore(), Host())
        val (k, t, c) = PersonalTodos.create(me.pubkey, "Call the plumber")
        val w = wrapToMe(GiftWrap.rumor(k, me.pubkey, t, c, now - 10), me)
        assertEquals(0, dm.rereadForTodos(listOf(w)), "not seen: not this pass's")
        dm.offer(listOf(w))
        dm.process()
        assertEquals(listOf("Call the plumber"), dm.snapshot.value.personalTodos.map { it.title }, "the ordinary read takes it")
    }
}
