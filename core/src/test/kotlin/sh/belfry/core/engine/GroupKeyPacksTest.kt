package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.Keys
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.enc.DeviceCard
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncKeys
import sh.belfry.core.enc.EncLists
import sh.belfry.core.enc.EncPacks
import sh.belfry.core.enc.InGroup
import sh.belfry.core.enc.PackKey
import sh.belfry.core.enc.RemovedAnswer
import sh.belfry.core.net.SessionInfo
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import sh.belfry.core.sealed.SealedEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** vectors/group-key-packs.json (made here, tools/group-key-packs-vectors.py; the web and the iPhone run the same file), through the real runtime on fake relays. */
class GroupKeyPacksTest {
    private val doc = Vectors.load("group-key-packs.json")

    @Test
    fun theFileIsTheSharedOne() = assertEquals("36643e3b63bcd5d6dfd30b004c08795f3da1c9e650438c97dc9161d34cc33f23", sha256Hex(Vectors.file("group-key-packs.json").readBytes()))

    @Test
    fun everyCase() { for (c in doc["cases"].arr()!!) Run(c.obj()!!).go() }

    private inner class Run(val case: JsonObject) {
        val name = case.s("name")!!
        val belfry = Keys.generateSecret()
        val relayKey = LocalSigner.random()
        val me = LocalSigner.random(); val maya = LocalSigner.random()
        val old = LocalSigner.random(); val here = LocalSigner.random(); val new = LocalSigner.random(); val hers = LocalSigner.random()
        val vault = MemoryVault()
        val secrets = HashMap<String, String>()
        val packs = ArrayList<Event>(); val envelopes = ArrayList<Event>()
        var says: Map<String, String> = emptyMap()
        fun k(n: String) = secrets.getOrPut(n) { Keys.generateSecretHex() }
        fun pub(n: String) = Keys.publicKeyHex(k(n))
        fun nameOf(pub: String) = secrets.keys.single { pub(it) == pub }

        fun list(account: String, n: Int, prev: Event?, vararg d: String): Event =
            Enc.signWith(belfry, Enc.LIST, 1000L + n, listOf(listOf("p", account), listOf("n", "$n")) + (if (prev != null) listOf(listOf("prev", prev.id)) else emptyList()) + d.map { listOf("device", it) }, "")
        val l1 = list(me.pubkey, 1, null, old.pubkey)
        val l2 = list(me.pubkey, 2, l1, old.pubkey, here.pubkey)
        val l3 = list(me.pubkey, 3, l2, old.pubkey, here.pubkey, new.pubkey)
        val lists = listOf(l1, l2, l3, list(maya.pubkey, 1, null, hers.pubkey))

        fun wants(f: JsonObject, n: String) = (f[n] as? JsonArray)?.map { (it as JsonPrimitive).content }
        fun matches(e: Event, f: JsonObject): Boolean =
            wants(f, "kinds")?.let { "${e.kind}" in it } != false && f.keys.filter { it.startsWith("#") }.all { t -> e.tags.any { it.size >= 2 && it[0] == t.drop(1) && it[1] in wants(f, t)!! } }

        fun members(h: String, me: Boolean, at: Long) = EventTemplate(39002, "", listOf(listOf("d", h), listOf("p", maya.pubkey)) + (if (me) listOf(listOf("p", this.me.pubkey)) else emptyList()), at)
        /** Maya's device list: can the community relay give it? */
        var makerKnown = true
        fun known() = if (makerKnown) lists else lists.filter { !it.hasTag("p", maya.pubkey) }

        fun answer(f: JsonObject): SealedEngine.Answer? {
            val asked = wants(f, "#d") ?: return SealedEngine.Answer(emptyList(), true)
            val out = ArrayList<Event>()
            var complete = true
            for (h in asked) {
                val how = says[h] ?: "nothing"
                if (how == "no answer") return null
                if (how == "nothing") continue
                val by = if (how == "signed by somebody else") maya else relayKey
                out += by.signNow(EventTemplate(39000, "", listOf(listOf("d", h), listOf("private"), listOf("closed")), 5000))
                if (how == "39000, and a list by somebody else") { out += maya.signNow(members(h, true, 6000)); continue }
                if (how == "older names me, newer doesn't") { out += relayKey.signNow(members(h, true, 5000)); out += relayKey.signNow(members(h, false, 5001)); continue }
                if (how != "39000 only") out += by.signNow(EventTemplate(39002, "", listOf(listOf("d", h), listOf("p", maya.pubkey)) + (if (how == "without me") emptyList() else listOf(listOf("p", me.pubkey))), 5000))
                if (how == "not complete") complete = false
            }
            return SealedEngine.Answer(out, complete)
        }

        inner class App {
            val sent = ArrayList<Event>()
            val e3 = Enc3(here, me.pubkey, object : Enc3Ports {
                override fun belfryKey(): String? = Enc.pub(belfry)
                override fun groupsKey(): String? = null
                override fun connection(): Int? = 1
                override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? =
                    if (!makerKnown && maya.pubkey in wants(filter, "#p").orEmpty()) null else SealedEngine.Answer(lists.filter { matches(it, filter) }, true)
                override fun addEvents(events: List<Event>) {}
                override suspend fun chatSessions(): Int? = 1
                override suspend fun enqueueByDevice(kind: Int, tags: List<Tag>, content: String) {}
                override fun resubscribe() {}
                override fun later(block: suspend () -> Unit) = runBlocking { block() }
                override fun nowMs(): Long = System.currentTimeMillis()
            }, EncKeyStore(vault, EncKeyStore.V_KEYS, me.pubkey))
            val groups = Enc3Groups(e3, object : Enc3GroupPorts {
                override fun groupsKey(): String? = null
                override fun belfryKey(): String? = Enc.pub(belfry)
                override fun connection(): Int? = 1
                override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? = answer(filter)
                override fun addEvents(events: List<Event>) {}
                override fun privateMeta(h: String): Boolean = true
                override fun members(h: String): Set<String>? = null
                override fun relayKey(): String? = relayKey.pubkey
                override fun isGuest(account: String): Boolean = false
                override fun opened(rumors: List<Event>) {}
                override fun later(block: suspend () -> Unit) = runBlocking { block() }
                override fun nowMs(): Long = System.currentTimeMillis()
            })
            val devices = Enc3Devices(e3, object : Enc3DevicePorts {
                override suspend fun sessions(): List<SessionInfo>? = listOf(SessionInfo("Belfry", "Tablet", "", "b".repeat(64), "", null, new.pubkey, true))
                override suspend fun revoke(device: String, bunker: String?, by: String) {}
                override suspend fun agentReads(agent: String, reads: Boolean) {}
                override suspend fun enqueueSigned(e: Event) { sent += e }
                override suspend fun removedAnswer(): RemovedAnswer? = null
                override fun v1Secrets(): Map<String, String> = emptyMap()
                override fun takeV1(secrets: Map<String, String>) {}
                override fun missing(): Int = 0
                override fun since3(): Long = 0
                override fun takeAside(): Set<String> = groups.takeAside()
                override suspend fun inGroups(groups: Set<String>): Map<String, InGroup> = this@App.groups.inGroups(groups)
                override fun later(block: suspend () -> Unit) = runBlocking { block() }
            })

            init {
                e3.offer(known())
                runBlocking { e3.readLists(listOf(me.pubkey) + (if (makerKnown) listOf(maya.pubkey) else emptyList()), 1000) }
                groups.offer(envelopes)
                devices.offer(packs)
            }
            fun look() = runBlocking { devices.tick() }
        }

        /** The group's envelope by Maya, with an entry for this device; a message under it, so it is needed. */
        fun envelope(n: String, h: String): Event {
            val e = EncKeys.groupEnvelopes(Hex.decode(hers.secretHex), k(n), h, listOf(hers.pubkey, here.pubkey), "").single()
            return maya.signNow(e)
        }

        fun go() {
            case["stored_before"].arr()?.map { it.obj()!! }?.let { was ->
                val from = { o: JsonObject -> o["from"].arr()!!.map { it.str() } }
                for (o in was) if ("envelope" in from(o)) envelopes += envelope(o.s("key")!!, o.s("group")!!)
                EncKeyStore(vault, EncKeyStore.V_KEYS, me.pubkey).save(was.map { o ->
                    val n = o.s("key")!!; val h = o.s("group")!!
                    // as an earlier version wrote it: the pack's record stayed the first even when an envelope came after it
                    if ("pack" in from(o)) ConvKey(pub(n), k(n), Enc3.groupConv(h), old.pubkey, 2000, mine = false, group = true)
                    else ConvKey(pub(n), k(n), Enc3.groupConv(h), hers.pubkey, 2000, mine = false, group = true, claimed = EncKeys.deviceSet(listOf(hers.pubkey, here.pubkey)))
                }, emptyMap(), emptyMap())
            }
            if (case["steps"].arr()!!.any { it.obj()!!.s("maker") != null }) makerKnown = false
            var app = App()
            for ((i, el) in case["steps"].arr()!!.withIndex()) {
                val st = el.obj()!!
                val at = "$name, step ${i + 1} (${st.s("do")})"
                when (st.s("do")) {
                    "relay" -> { says = st["groups"].obj()!!.mapValues { it.value.str()!! }; continue }
                    "pack" -> {
                        val keys = st["keys"].arr()!!.map { it.obj()!! }.map { PackKey.Group(k(it.s("key")!!), pub(it.s("key")!!), it.s("group")!!) }
                        val p = EncPacks.packs(Hex.decode(old.secretHex), me.pubkey, here.pubkey, keys)
                        packs += p; app.devices.offer(p)
                    }
                    "envelope" -> { val e = envelope(st.s("key")!!, st.s("group")!!); envelopes += e; app.groups.offer(listOf(e)); app.need(st.s("group")!!, st.s("key")!!) }
                    "maker known" -> { makerKnown = true; app.e3.offer(known()); runBlocking { app.e3.readLists(listOf(maya.pubkey), 1000) }; app.groups.poke() }
                    "look" -> app.look()
                    "restart" -> { app = App(); app.look() }
                    "share" -> {
                        app.sent.clear()
                        runBlocking { app.devices.readNames(force = true) }
                        val said = try { runBlocking { app.devices.share(DeviceCard(new.pubkey, 1003, name = "Tablet")) }; null } catch (e: ActionException) { e.code }
                        if (st["try_again"] != null) { assertEquals("offline", said, at); assertEquals(0, app.sent.size, "$at: nothing is sent") }
                        else {
                            assertNull(said, at)
                            val chain = EncLists.chainOf(listOf(l1, l2, l3), Enc.pub(belfry), me.pubkey)
                            val given = app.sent.filter { it.kind == Enc.PACK }.flatMap { EncPacks.openPack(Hex.decode(new.secretHex), me.pubkey, it, chain)!!.keys }.filterIsInstance<PackKey.Group>().map { nameOf(it.pub) }
                            assertEquals(st["gives"].arr()!!.map { it.str()!! }, given.sorted(), "$at: given")
                        }
                    }
                }
                assertEquals(st["held"].arr()!!.map { it.str()!! }, app.e3.allKeys().filter { it.group }.map { nameOf(it.pub) }.sorted(), "$at: held")
                assertEquals(st["aside"].arr()!!.map { it.str()!! }, app.e3.asideKeys().map { nameOf(it.key.pub) }.sorted(), "$at: aside")
                for (a in app.e3.asideKeys()) assertNull(app.groups.heldKey(a.key.conv.removePrefix("g:"), a.key.pub), "$at: opens nothing")
            }
        }

        /** A message under K makes the app take its envelope, as in life. */
        private fun App.need(h: String, n: String) { groups.offer(listOf(message(h, n))) }
        private fun message(h: String, n: String): Event {
            val rumor = Enc.withId(Event("", maya.pubkey, System.currentTimeMillis() / 1000, 9, listOf(listOf("h", h)), "hello", ""))
            return maya.signNow(sh.belfry.core.enc.EncMessages.groupMessage(Hex.decode(hers.secretHex), rumor, pub(n), h))
        }
    }
}
