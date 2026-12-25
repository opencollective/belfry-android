package sh.belfry.core.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmHost
import sh.belfry.core.dm.Outside
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncJson
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.Tag
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.sealed.SealedEngine
import sh.belfry.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * vectors/new-device.json (docs/encrypted.md §28, 2026-12-25; made by tools/vectors/gen-new-device.mjs, shared with iOS and
 * the web): what a device added since writes waits for its list, and is refused only by a read that began after it came.
 * Every case runs through the app's own runtime ([Enc3], [Enc3Groups], [DirectMessages]) over a relay that answers when told.
 */
class NewDeviceTest {
    private val v = Vectors.load("new-device.json")
    private fun o(e: JsonElement?) = e as JsonObject
    private fun s(e: JsonElement?) = (e as JsonPrimitive).content
    private fun strings(e: JsonElement?) = (e as? JsonArray)?.map { s(it) } ?: emptyList()
    private fun events(e: JsonElement?): List<Event> = (e as? JsonArray)?.map { assertNotNull(EncJson.event(it), "a signed event in the file") } ?: emptyList()
    private val belfry = s(v["belfry"])
    private val reader = o(v["reader"])
    private val group = s(v["group"])
    private val now = s(v["now"]).toLong()

    /** One question for lists the app (or its periodic look) asked, answered when the case says so. */
    private class Read(val accounts: List<String>) { val answer = CompletableDeferred<SealedEngine.Answer?>() }

    private inner class Phone : DmHost, Enc3Ports {
        // everything runs at once, in order, until it waits for the relay
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val reads = ArrayList<Read>()
        val asked = HashSet<String>()
        var ms = now * 1000
        override fun belfryKey(): String? = belfry
        override fun groupsKey(): String? = "9".repeat(64)
        override fun connection(): Int? = 1
        override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? {
            if (strings(filter["kinds"]) != listOf("${Enc.LIST}")) return SealedEngine.Answer(emptyList(), true)
            val r = Read(strings(filter["#p"]))
            asked += r.accounts
            reads += r
            return r.answer.await()
        }
        override fun addEvents(events: List<Event>) {}
        override suspend fun chatSessions(): Int? = 1
        override suspend fun enqueueByDevice(kind: Int, tags: List<Tag>, content: String) {}
        override fun resubscribe() {}
        override fun later(block: suspend () -> Unit) { scope.launch { block() } }
        override fun nowMs(): Long = now * 1000
        override fun runningMs(): Long = ms

        override val me = s(reader["account"])
        override val domain = "belfry.example"
        override val blossom = "https://files.belfry.example"
        override val localOnly = false
        override val signer: Signer = LocalSigner(s(reader["secret"]))
        override fun now(): Long = this@NewDeviceTest.now
        override fun bridgeKey(): String? = belfry
        override fun realName(pubkey: String) = ""
        override fun outbox(): List<OutboxItem> = emptyList()
        override suspend fun enqueueSigned(target: Target, event: Event, dm: String?): String = "l"
        override suspend fun requeue(items: List<OutboxItem>) {}
        override fun addLocalEvents(events: List<Event>) {}
        override suspend fun queryMain(filter: JsonObject): List<Event> = emptyList()
        override suspend fun fetchBytes(url: String): ByteArray = ByteArray(0)
        override suspend fun nip05(name: String): String? = null
        override fun later(delayMs: Long, block: suspend () -> Unit) { scope.launch { block() } }
        override fun format3Since(): Long? = 0

        override val enc3 = Enc3(LocalSigner(s(reader["device_secret"])), me, this, null)
        val opened = ArrayList<Event>()
        val groups = Enc3Groups(enc3, object : Enc3GroupPorts {
            override fun groupsKey(): String? = this@Phone.groupsKey()
            override fun belfryKey(): String? = belfry
            override fun connection(): Int? = 1
            override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? = SealedEngine.Answer(emptyList(), true)
            override fun addEvents(events: List<Event>) {}
            override fun privateMeta(h: String): Boolean = h == group
            override fun members(h: String): Set<String>? = strings(v["members"]).toSet()
            override fun relayKey(): String? = null
            override fun isGuest(account: String): Boolean = false
            override fun opened(rumors: List<Event>) { opened += rumors }
            override fun later(block: suspend () -> Unit) = this@Phone.later(block)
            override fun nowMs(): Long = now * 1000
        })
        val store = MemoryStore()
        var dm = DirectMessages(store, this)

        init { enc3.onKeys = { groups.poke(); scope.launch { dm.keysArrived() } } }

        fun arrive(events: List<Event>) {
            enc3.offer(events); groups.offer(events); dm.offer(events)
            scope.launch { dm.process() }
        }
    }

    private fun run(c: JsonObject) {
        val name = s(c["name"])
        val people = s(c["place"]) == "people"
        val p = Phone()
        p.enc3.offer(events(c["held"]))
        val before = strings(c["refused_before"])
        p.dm.markSeenForTest(before)
        var reading: Read? = null
        for ((i, step) in (c["steps"] as JsonArray).map { o(it) }.withIndex()) {
            val at = "$name, step $i"
            when (s(step["do"])) {
                "arrives" -> {
                    p.asked.clear()
                    val es = events(step["events"])
                    p.arrive(es)
                    if (people && before.isNotEmpty()) p.scope.launch { p.dm.secondLook(es) }
                }
                "read_begins" -> {
                    // the app's own question when it has one waiting for its answer, else a read for something else (the periodic look)
                    if (p.reads.isEmpty()) p.scope.launch { if (p.enc3.readLists(strings(step["accounts"]), 1000)) p.enc3.onKeys?.invoke() }
                    reading = p.reads.removeAt(0)
                }
                "read_ends" -> { p.ms += 1000; reading!!.answer.complete(SealedEngine.Answer(events(step["lists"]), true)) }
                "read_fails" -> { p.ms += 1000; reading!!.answer.complete(null) }
                "expect" -> {
                    val shown = if (people) p.dm.snapshot.value.items.filter { !it.opening }.map { it.rid } else p.opened.map { it.id }
                    assertEquals(strings(step["shown"]).toSet(), shown.toSet(), "$at: shown")
                    strings(step["never_shown"]).forEach { assertTrue(it !in shown, "$at: never shown") }
                    val waiting = strings(step["waiting"])
                    val refused = strings(step["refused"])
                    if (people) {
                        val seen = p.dm.seenForTest()
                        waiting.forEach { assertTrue(it !in seen && p.dm.hasKept3(), "$at: waits") }
                        refused.forEach { assertTrue(it in seen, "$at: refused") }
                        if (waiting.isEmpty()) assertTrue(!p.dm.hasKept3(), "$at: nothing waits")
                    } else if (step["never_shown"] == null) assertEquals(waiting.size, p.groups.waiting(group).let { it.first + it.second }, "$at: waiting (${refused.size} refused)")
                    strings(step["asks"]).forEach { assertTrue(it in p.asked, "$at: asked for the author's lists by itself") }
                    if (waiting.isEmpty()) assertTrue(p.enc3.followed.isEmpty(), "$at: nobody is followed when nothing waits")
                }
                else -> error("unknown step in $at")
            }
        }
        c["unread"]?.let { assertEquals(s(it).toInt(), p.dm.snapshot.value.unreadTotal, "$name: unread") }
    }

    @Test fun everySharedCase() {
        val cases = (v["cases"] as JsonArray).map { o(it) }
        assertEquals(21, cases.size)
        val wrong = cases.mapNotNull { c -> try { run(c); null } catch (e: AssertionError) { e.message } }
        assertEquals(emptyList(), wrong)
    }

    /** The second look twice (the app was closed before it was noted as done), and a restart while one still waits. */
    @Test fun aSecondLookIsKeptOverARestartAndChangesNothingTwice() = runBlocking<Unit> {
        val c = (v["cases"] as JsonArray).map { o(it) }.first { s(it["name"]).startsWith("a tablet added") && s(it["place"]) == "people" }
        val steps = (c["steps"] as JsonArray).map { o(it) }
        val es = events(steps.first { s(it["do"]) == "arrives" }["events"])
        val lists = events(steps.last { s(it["do"]) == "read_ends" }["lists"])
        val msg = es.single { it.kind == Enc.MSG }
        val p = Phone()
        p.enc3.offer(events(c["held"]))
        p.dm.markSeenForTest(listOf(msg.id))
        p.arrive(es)
        p.dm.secondLook(es)
        assertTrue(msg.id !in p.dm.seenForTest(), "waits for the lists")
        assertTrue(p.dm.snapshot.value.items.isEmpty() && p.dm.snapshot.value.openingCount == 0, "and shows nothing meanwhile: it may have been read long ago")
        p.dm = DirectMessages(p.store, p) // the app starts again
        p.enc3.offer(lists)
        p.dm.process()
        val got = p.dm.snapshot.value.items.single()
        assertTrue(got.late, "still known as one from the second look")
        assertEquals(0, p.dm.snapshot.value.unreadTotal)
        p.dm.secondLook(es)
        assertEquals(listOf(got), p.dm.snapshot.value.items, "nothing twice")
    }

    @Test fun whatTheSecondLookBringsBackStaysAwayWhereIDeletedOrBlocked() {
        val key = "a".repeat(64)
        val conv = Outside.conv(key)
        fun m(id: String, at: Long, mine: Boolean = false, late: Boolean = true) = Dm(id, conv, key, mine, at, 14, id, late = late)
        fun view(s: Outside.State?, at: Long = 200, upto: Long? = 100) = Outside.View(true, if (s == null) emptyMap() else mapOf(key to Outside.Entry(s, at, upto.takeIf { s == Outside.State.DELETED })))
        val all = listOf(m("theirs before", 150), m("mine before", 160, mine = true), m("after", 250))
        // deleted at 200, when the newest message SHOWN was of 100: 150 and 160 had been refused, they stay away
        val deleted = Outside.visible(view(Outside.State.DELETED), conv, all)
        assertEquals(listOf("after"), deleted.map { it.rid })
        assertTrue(Outside.isRequest(view(Outside.State.DELETED), conv, deleted), "still a request: my old answer doesn't make it a conversation again")
        assertTrue(Outside.visible(view(Outside.State.BLOCKED), conv, all).isEmpty(), "blocked: nothing, mine neither")
        assertEquals(3, Outside.visible(view(null), conv, all).size, "no decision: all of it")
        // what came the usual way is judged as before
        assertEquals(listOf("came late by itself"), Outside.visible(view(Outside.State.DELETED), conv, listOf(m("came late by itself", 150, late = false))).map { it.rid })
    }

    @Test fun oneAuthorIsAskedForFurtherAndFurtherApart() {
        val a = ListAsks()
        var now = 0L
        val at = ArrayList<Long>()
        // somebody sends a message by a device on no list, every second for an hour
        while (now < 3_600_000) { a.want("x", "list-1", now); if (a.next(now).isNotEmpty()) at += now; now += 1000 }
        assertEquals(listOf(0L, 10_000L, 40_000L, 160_000L, 760_000L), at.take(5))
        assertTrue(at.size <= 10, "${at.size} reads in an hour")
        // their list changed: at once again
        a.want("x", "list-2", now)
        assertEquals(listOf("x"), a.next(now))
        // no answer: 30 s later, whatever comes in between
        a.failed(listOf("x"), now)
        a.want("x", "list-2", now + 1000)
        assertTrue(a.next(now + 5000).isEmpty())
        assertEquals(listOf("x"), a.next(now + 30_000))
    }

    @Test fun manyAuthorsAreAskedForTogetherAndNeverWithoutBounds() {
        val a = ListAsks()
        for (i in 0 until 5000) a.want("k$i", null, 0)
        var reads = 0
        var people = 0
        for (t in 0 until 9_000 step 100) a.next(t.toLong()).let { if (it.isNotEmpty()) { reads++; people += it.size; assertTrue(it.size <= ListAsks.AT_ONCE) } }
        assertEquals(ListAsks.MOST_WAITING, people)
        assertEquals(10, reads)
        assertEquals(null, a.nextAt(), "nothing waits: no timer")
    }
}
