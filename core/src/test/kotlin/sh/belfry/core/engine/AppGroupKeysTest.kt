package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncJson
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.sealed.SealedEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An application's thread read as it arrives, through the private groups' runtime (Enc3Groups), with the events of
 * vectors/groupkeys.json: hosts h1 (devices hd1, hd2) and h2 (hd3), the applicant p (pd1, pd2).
 */
class AppGroupKeysTest {
    private val v = Vectors.load("groupkeys.json")
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private val hosts = v.s("hosts_group"); private val thread = v.s("thread_group")
    private val keys = v["keys"]!!.jsonObject
    private fun evs(section: String, vararg names: String): List<Event> = names.map { EncJson.event(v[section]!!.jsonObject[it])!! }
    private val announced = evs("announcements", "1", "2a", "2b")
    private val wrapped = evs("thread_envelopes", "start", "rewrap", "change")
    private val said = evs("thread_messages", "participant", "host", "answers", "after_change", "wrong_label", "author_not_outer")

    private inner class Device(account: String, device: String) {
        val members = HashMap<String, Pair<Long, Set<String>>>()
        val opened = ArrayList<Event>()
        private val later = ArrayList<suspend () -> Unit>()
        private val now = v["now"]!!.jsonPrimitive.content.toLong() * 1000
        val e3 = Enc3(LocalSigner(v["secrets"]!!.jsonObject.s(device)), keys.s(account), object : Enc3Ports {
            override fun belfryKey(): String? = v.s("belfry")
            override fun groupsKey(): String? = "9".repeat(64)
            override fun connection(): Int? = 1
            override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? = SealedEngine.Answer(emptyList(), true)
            override fun addEvents(events: List<Event>) {}
            override suspend fun chatSessions(): Int? = 1
            override suspend fun enqueueByDevice(kind: Int, tags: List<Tag>, content: String) {}
            override fun resubscribe() {}
            override fun later(block: suspend () -> Unit) { later += block }
            override fun nowMs(): Long = now
        }, null)
        val gr = Enc3Groups(e3, object : Enc3GroupPorts {
            override fun groupsKey(): String? = "9".repeat(64)
            override fun belfryKey(): String? = v.s("belfry")
            override fun connection(): Int? = 1
            override suspend fun query(filter: JsonObject, pageMs: Long): SealedEngine.Answer? = SealedEngine.Answer(emptyList(), true)
            override fun addEvents(events: List<Event>) {}
            override fun privateMeta(h: String): Boolean = true
            override fun members(h: String): Set<String>? = null
            override fun relayKey(): String? = v.s("relay")
            override fun relayMembers(h: String): Pair<Long, Set<String>>? = members[h]
            override fun isGuest(account: String): Boolean = false
            override fun opened(rumors: List<Event>) { opened += rumors }
            override fun later(block: suspend () -> Unit) { later += block }
            override fun nowMs(): Long = now
        })
        fun people(h: String, at: Long, vararg who: String) { members[h] = at to who.map { keys.s(it) }.toSet(); gr.membersMoved(); run() }
        fun everyone() { people(hosts, 1, "h1", "h2"); people(thread, 1, "p", "h1", "h2") }
        fun take(events: List<Event>) { gr.offer(events); run() }
        private fun run() = runBlocking { var n = 0; while (later.isNotEmpty() && n++ < 200) later.removeAt(0)() }
        val texts get() = opened.sortedBy { it.createdAt }.map { it.kind to it.content }
    }

    private val all = listOf(1069 to "", 9 to "Hello hosts, I would love to come.", 9 to "Welcome! One question about your workshop.", 9 to "New key from here on.")

    @Test fun aHostReadsTheWholeThread() {
        val d = Device("h1", "hd1"); d.everyone()
        d.take(said + wrapped + announced) // whatever comes first
        assertEquals(all, d.texts, "a wrong label and a message in someone else's name are not there")
        assertTrue(d.opened.all { it.sig.isEmpty() })
        assertEquals(0 to 0, d.gr.waiting(thread), "nor counted as unreadable")
        assertEquals(0, d.e3.keyCount, "no secret goes to the key store")
        assertNull(d.gr.typingKey(thread))
    }

    @Test fun theApplicantReadsTheirOwn() {
        val d = Device("p", "pd2"); d.people(thread, 1, "p", "h1", "h2") // they never see the hosts' group
        d.take(wrapped + said)
        assertEquals(all, d.texts)
    }

    @Test fun withoutTheHostsKeyItSaysSoAndOpensWhenItComes() {
        val d = Device("h1", "hd1"); d.everyone()
        d.take(wrapped + said)
        assertEquals(emptyList(), d.texts)
        assertEquals(0 to said.size, d.gr.waiting(thread), "this phone can't read them yet")
        d.take(announced)
        assertEquals(all, d.texts)
        assertEquals(0 to 0, d.gr.waiting(thread))
    }

    /** Only the groups relay's own list says who is in it. */
    @Test fun theMembersDecide() {
        val d = Device("h1", "hd1")
        d.take(announced + wrapped + said)
        assertEquals(emptyList(), d.texts, "the members aren't known: nothing is judged")
        d.people(hosts, 1, "h1", "h2")
        d.people(thread, 1, "p", "h1")
        assertEquals(all.filter { it.second != "Welcome! One question about your workshop." }, d.texts, "h2 is no member of the thread")
        assertEquals(0 to 0, d.gr.waiting(thread), "not there, not counted")
        d.people(thread, 2, "p", "h1", "h2")
        assertEquals(all, d.texts, "h2 is one now")
    }

    @Test fun aDeviceWithNoEntryReadsNothing() {
        val d = Device("h2", "hd5"); d.everyone()
        d.take(announced + wrapped + said)
        assertEquals(emptyList(), d.texts)
        assertEquals(said.size, d.gr.waiting(thread).second)
    }
}
