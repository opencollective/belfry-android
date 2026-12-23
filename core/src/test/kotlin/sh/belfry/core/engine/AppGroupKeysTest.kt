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
        var hostsOfThread: String? = hosts
        var applicant = false
        var reads = true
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
            override fun hostsOf(thread: String): String? = hostsOfThread
            override fun isApplicant(thread: String): Boolean = applicant
            override fun readsApplications(): Boolean = reads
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
        d.take(said)
        assertEquals(said.size to 0, d.gr.waiting(thread), "their key's envelope isn't here yet: opening")
        d.take(wrapped)
        assertEquals(emptyList(), d.texts)
        assertEquals(said.size to 0, d.gr.waiting(thread), "the hosts' key isn't here yet: still opening")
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

    /** A thread wrapped for another event's hosts, whose key this phone holds too, isn't opened with it. */
    @Test fun onlyThroughTheThreadsOwnHosts() {
        val d = Device("h1", "hd1"); d.everyone(); d.hostsOfThread = "pod-hosts-zzzz2345"
        d.take(announced + wrapped + said)
        assertEquals(emptyList(), d.texts)
        val unknown = Device("h1", "hd1"); unknown.everyone(); unknown.hostsOfThread = null
        unknown.take(announced + wrapped + said)
        assertEquals(all, unknown.texts, "the belfry's record isn't here yet")
    }

    /** Something signed in clear in such a group never counts, before any key is known here too; the relay's own list does. */
    @Test fun nothingSaidInClearCounts() {
        val d = Device("h1", "hd1")
        val who = LocalSigner.random()
        fun ev(kind: Int, h: String) = who.signNow(sh.belfry.core.nostr.EventTemplate(kind, "in clear", listOf(listOf("h", h)), 5))
        for (h in listOf(thread, hosts)) for (kind in listOf(9, 7, 1111, 1069)) assertTrue(d.gr.refuses(ev(kind, h), emptyMap()), "$kind in $h")
        assertTrue(!d.gr.refuses(ev(9000, thread), emptyMap()))
        assertTrue(!d.gr.refuses(ev(9, "pod-garden"), emptyMap()) && !d.gr.refuses(ev(9, "general"), emptyMap()))
    }

    /** Session.hostApplications off (a release): nothing of it is opened, and a clear message is judged as in 0.29.2. */
    @Test fun offNothingIsOpened() {
        val d = Device("h1", "hd1"); d.reads = false; d.everyone()
        d.take(announced + wrapped + said)
        assertEquals(emptyList(), d.texts)
        assertEquals(said.size to 0, d.gr.waiting(thread))
        val clear = LocalSigner.random().signNow(sh.belfry.core.nostr.EventTemplate(9, "in clear", listOf(listOf("h", thread)), 5))
        assertTrue(!d.gr.refuses(clear, emptyMap()))
    }

    @Test fun aDeviceWithNoEntryReadsNothing() {
        val d = Device("h2", "hd5"); d.everyone()
        d.take(announced + wrapped + said)
        assertEquals(emptyList(), d.texts)
        assertEquals(0 to said.size, d.gr.waiting(thread), "everything is here and nothing is for it: it can't read them")
        // an applicant's phone with no entry: the hosts' key never comes to it
        val p = Device("p", "hd5"); p.applicant = true; p.people(thread, 1, "p", "h1", "h2")
        p.take(wrapped + said)
        assertEquals(0 to said.size, p.gr.waiting(thread))
    }
}
