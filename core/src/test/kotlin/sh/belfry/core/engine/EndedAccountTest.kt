package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import sh.belfry.core.crypto.Keys
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncDeviceText
import sh.belfry.core.enc.RemovedAnswer
import sh.belfry.core.enc.RemovedHere
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.SyncLog
import sh.belfry.core.outbox.SyncState
import sh.belfry.core.outbox.Target
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The belfry ended accounts of this phone (docs/encrypted.md §16.6): cleared only on proof of my own doing, else closed with everything kept. */
class EndedAccountTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Domain → what its `/sessions/removed` says; none: offline. */
    private val says = ConcurrentHashMap<String, String>()
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val u = chain.request().url
        val text = says.entries.firstOrNull { u.host.endsWith(it.key) }?.value
        if (!u.encodedPath.endsWith("/sessions/removed") || text == null) throw IOException("no network in tests")
        asked += u.host
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(text.toResponseBody("application/json".toMediaType())).build()
    }).build()
    private val vault = MemoryVault()
    private val stores = MemoryStores()
    private val now = 1_800_000_000L
    private val on = Onboarding(vault, stores, http, scope, { now }, ZoneOffset.UTC)
    private val belfry = Keys.generateSecret()
    private val me = LocalSigner.random()
    private val here = LocalSigner.random()
    private val other = LocalSigner.random()

    @AfterTest fun tearDown() { scope.cancel() }

    private fun list(n: Int, prev: Event?, vararg devices: LocalSigner): Event {
        val tags = ArrayList<Tag>()
        tags += listOf("p", me.pubkey); tags += listOf("n", "$n")
        if (prev != null) tags += listOf("prev", prev.id)
        devices.forEach { tags += listOf("device", it.pubkey) }
        return Enc.signWith(belfry, Enc.LIST, 1000L + 100L * n, tags, "")
    }
    private val l1 = list(1, null, other)
    private val l2 = list(2, l1, other, here)
    private val l3 = list(3, l2, other)

    /** Two accounts: mine in one.example with [l1] and [l2], and another in two.example, which is the open one. */
    private fun phone(): Pair<String, String> {
        var list = AccountList.EMPTY
        fun add(domain: String, pubkey: String, device: LocalSigner): String {
            val (l, rec, _) = list.signedIn(domain, pubkey)
            list = l
            val c = Community.defaults(domain).copy(belfryPubkey = Enc.pub(belfry))
            vault.set(Slots.key(Onboarding.V_SESSION, rec.slot), SavedSession(c, "bunker://${LocalSigner.random().pubkey}?relay=wss://bunker.$domain", device.secretHex, pubkey).toJsonString())
            return rec.id
        }
        val mine = add("one.example", me.pubkey, here)
        val open = add("two.example", LocalSigner.random().pubkey, LocalSigner.random())
        vault.set(Onboarding.V_ACCOUNTS, list.toJsonString())
        stores.open("").wipe()
        stores.open("").addEvents(listOf(l1, l2))
        stores.open("").set("drafts", "kept")
        return mine to open
    }

    private fun answer(why: String?, list: Event? = null) = buildJsonObject {
        put("removed", true); put("at", 5000)
        if (why != null) put("why", JsonPrimitive(why))
        if (list != null) put("list", list.toJson())
    }.toString()

    @Test fun anAccountThatIsNotOpenIsClearedOnProof() = runBlocking<Unit> {
        val (mine, open) = phone()
        assertTrue(on.checkEnded { it == open }.isEmpty(), "offline: nothing changes")
        says["one.example"] = answer("you", l3); says["two.example"] = answer("you", l3)
        val e = on.checkEnded { it == open }.single()
        assertEquals(mine, e.account.id); assertTrue(e.removed.clear)
        assertNull(on.accounts[mine]); assertNull(vault.get(Onboarding.V_SESSION)); assertNull(stores.open("").get("drafts"))
        assertNotNull(on.accounts[open], "the other account goes on")
        assertTrue(asked.all { it.endsWith("one.example") }, "the open one looks for itself")
    }

    @Test fun everyOtherEndClosesItAndKeepsEverything() = runBlocking<Unit> {
        for (a in listOf(answer("app_off", l3), answer("belfry", l3), answer(null, l3), answer("you"), answer("you", l2))) {
            val (mine, open) = phone()
            says["one.example"] = a
            assertFalse(on.checkEnded { it == open }.single().removed.clear, a)
            assertTrue(on.accounts[mine]!!.isClosed)
            assertEquals("kept", stores.open("").get("drafts"))
            assertNotNull(vault.get(Onboarding.V_SESSION))
            assertNull(on.resume(mine), "it doesn't open")
            assertNull(on.resume(), "and nothing opens in its place unasked")
            assertNotNull(on.accounts[mine], "it stays an account")
            assertEquals(LinkAccounts.None, on.accounts.forLink("one.example"))
            assertTrue(on.accounts.pushOwners().none { it.id == mine })
            assertNull(on.asAccount(mine) { _, _ -> 1 })
            assertTrue(Onboarding(vault, stores, http, scope).accounts[mine]!!.isClosed, "still at the next start")
        }
    }

    /** Whoever swaps belfry.json signs both lists with a key of their own, one naming this phone and one not: closed, nothing cleared. */
    @Test fun aSwappedBelfryKeyClearsNothing() = runBlocking<Unit> {
        val thief = Keys.generateSecret()
        fun theirs(l: Event, prev: Event? = null) = Enc.signWith(thief, Enc.LIST, l.createdAt, l.tags.map { if (it[0] == "prev") listOf("prev", prev!!.id) else it }, "")
        val t1 = theirs(l1); val t2 = theirs(l2, t1); val t3 = theirs(l3, t2)
        // the key was noted before the swap; or it never was (an earlier version) and lists by two keys, or by the old one only, name this phone
        for ((noted, came) in listOf(true to listOf(t1, t2), false to listOf(t1, t2), false to emptyList())) {
            val (mine, open) = phone()
            val keys = EncKeyStore(vault, EncKeyStore.V_KEYS, me.pubkey)
            assertTrue(keys.save(emptyList(), emptyMap(), if (noted) mapOf(Enc3.N_LISTED_KEY to here.pubkey + "|" + Enc.pub(belfry)) else emptyMap()))
            val s = SavedSession.fromJsonString(vault.get(Onboarding.V_SESSION)!!)!!
            vault.set(Onboarding.V_SESSION, s.copy(community = s.community.copy(belfryPubkey = Enc.pub(thief))).toJsonString())
            stores.open("").addEvents(came)
            says["one.example"] = answer("you", t3)
            assertFalse(on.checkEnded { it == open }.single().removed.clear, "$noted ${came.size}")
            assertTrue(on.accounts[mine]!!.isClosed)
            assertEquals("kept", stores.open("").get("drafts"))
            assertTrue(on.checkEnded { it == open }.isEmpty(), "nor when it is asked again")
        }
    }

    @Test fun listsByTwoKeysNoteNone() {
        val t = Enc.signWith(Keys.generateSecret(), Enc.LIST, l2.createdAt, l2.tags, "")
        fun key(vararg l: Event) = Enc3.firstListedKey(l.toList(), me.pubkey, here.pubkey)
        assertEquals(Enc.pub(belfry), key(l1, l2, l3))
        assertNull(key(l1, l3), "none names it")
        assertEquals(Enc3.TWO_KEYS, key(l1, l2, t))
        assertEquals(Enc3.TWO_KEYS, Enc3.listedKey(here.pubkey + "|" + Enc3.TWO_KEYS, here.pubkey), "for good")
        assertNull(Enc3.listedKey(here.pubkey + "|" + Enc.pub(belfry), other.pubkey), "a new device key starts anew")
    }

    @Test fun theProofMayComeLater() = runBlocking<Unit> {
        val (mine, open) = phone()
        says["one.example"] = answer("you")
        on.checkEnded { it == open }
        assertTrue(on.othersHold(mine))
        assertTrue(on.checkEnded { it == open }.isEmpty(), "closed already")
        says["one.example"] = answer("you", l3)
        assertTrue(on.checkEnded { it == open }.single().removed.clear)
        assertNull(on.accounts[mine])
    }

    @Test fun theOnlyDeviceIsSaidSo() = runBlocking<Unit> {
        val (mine, open) = phone()
        says["one.example"] = answer("belfry", list(3, l2))
        on.checkEnded { it == open }
        assertFalse(on.othersHold(mine))
        on.forget(mine)
        assertNull(on.accounts[mine]); assertNull(stores.open("").get("drafts"))
    }

    @Test fun signingInAgainOpensItWithWhatItKept() {
        val l = AccountList.EMPTY.signedIn("one.example", me.pubkey).first
        val id = l.current!!
        val closed = l.closed(id, RemovedAnswer.APP_OFF)
        assertEquals("app_off", AccountList.fromJsonString(closed.toJsonString())!![id]!!.closed)
        assertEquals("Signed out on this phone", closed[id]!!.line)
        val (again, rec, new) = closed.signedIn("one.example", me.pubkey)
        assertFalse(new); assertEquals("", rec.slot); assertFalse(again[id]!!.isClosed)
    }

    /** The signed-out screen says how many messages wait: not steps, not what the others already have; never a name. */
    @Test fun howManyMessagesWait() = runBlocking<Unit> {
        val (mine, open) = phone()
        says["one.example"] = answer("belfry", l3)
        on.checkEnded { it == open }
        val store = stores.open("")
        fun sealed(id: String, to: LocalSigner, dm: String) = store.putOutbox(OutboxItem(id, Target.MAIN, Enc.MSG, "", emptyList(), now, signed = Enc.signWith(belfry, Enc.MSG, now, listOf(listOf("p", to.pubkey)), id), dm = dm))
        fun kept(kind: Int, conv: String) = """{"rumor":{"id":"x","pubkey":"${me.pubkey}","created_at":1,"kind":$kind,"tags":[],"content":"x","sig":""},"to":[],"self":true,"conv":"$conv"}"""
        val ben = "n:" + other.pubkey
        store.set(DirectMessages.K_ENCOUT, """{"m1":${kept(14, ben)},"m2":${kept(14, ben)},"step":${kept(2101, ben)}}""")
        store.set(DirectMessages.K_HELD, """{"m3":${kept(14, ben)}}""")
        assertEquals(1, on.waiting(mine))
        sealed("a", other, "m1"); sealed("b", me, "m1"); sealed("c", me, "m2"); sealed("d", other, "step")
        store.putOutbox(OutboxItem("post", Target.GROUPS, 9, "x", listOf(listOf("h", "general")), now))
        store.putOutbox(OutboxItem("setting", Target.GROUPS, 9002, "", listOf(listOf("h", "general")), now))
        assertEquals(3, on.waiting(mine), "m1, m3 and the post")
        on.describe(mine, "Ana", "ana@one.example", "One", "https://x.example/a.jpg", false)
        assertEquals("One", on.accounts[mine]!!.shownName)
        assertEquals("Signed out on this phone", on.accounts[mine]!!.line)
        assertEquals("Signed out on this phone", on.accounts[mine]!!.menuLine)
    }

    /** What waited when the same account signs in again: by its age and kind; nothing of the old device key goes; safe to do twice. */
    @Test fun whatWaitedGoesAsksOrIsDropped() {
        val store = stores.open("")
        val old = now - 2 * 86_400
        fun put(id: String, kind: Int, at: Long, h: String = "general", signed: Event? = null, dm: String? = null, byDevice: Boolean = false, once: Event? = null) =
            store.putOutbox(OutboxItem(id, if (dm != null) Target.MAIN else Target.GROUPS, kind, "x", listOf(listOf("h", h)), at, signed = signed, dm = dm, byDevice = byDevice, signedOnce = once))
        fun sealed(kind: Int, to: LocalSigner) = Enc.signWith(belfry, kind, now, listOf(listOf("p", to.pubkey)), "x")
        store.set(DirectMessages.K_RESEAL, "earlier")
        put("envelope", Enc.KEY, now, signed = sealed(Enc.KEY, other)); put("marker", 30078, now, byDevice = true)
        put("to-ben", Enc.MSG, now, signed = sealed(Enc.MSG, other), dm = "m1"); put("to-me", Enc.MSG, now, signed = sealed(Enc.MSG, me), dm = "m1")
        put("only-mine", Enc.MSG, now, signed = sealed(Enc.MSG, me), dm = "m2")
        put("said-now", 9, now - 3_600, once = sealed(Enc.MSG, other)); put("said-old", 9, old, once = sealed(Enc.MSG, other)); put("reply-old", 1111, old)
        for (k in listOf(7, 5, 1010, 2100, 2103, 1068)) put("made-$k", k, old)
        for (k in listOf(2101, 31925, 30078, 9002, 9000, 1018)) { put("set-$k", k, old); put("set-now-$k", k, now) }
        put("group", 9007, old, h = "new"); put("its-name", 9002, old, h = "new")
        repeat(2) {
            on.newDevice("", me.pubkey)
            val box = store.outbox().associateBy { it.localId }
            assertEquals(setOf("said-now", "said-old", "reply-old", "group", "its-name") + listOf(7, 5, 1010, 2100, 2103, 1068).map { "made-$it" } + listOf(2101, 31925, 30078, 9002, 9000, 1018).map { "set-now-$it" }, box.keys)
            assertEquals(setOf("said-old", "reply-old"), box.values.filter { it.error == EncDeviceText.NOT_SENT && it.status == OutboxStatus.FAILED }.map { it.localId }.toSet())
            assertTrue(box.values.all { it.signedOnce == null })
            assertEquals("earlier,m1,own|m2", store.get(DirectMessages.K_RESEAL))
            assertEquals("said-now", store.get(Session.K_GOING))
            assertEquals(listOf(2101, 31925, 30078, 9002, 9000, 1018).map { "set-$it" }.toSet(), SyncLog(store.get(Session.K_SYNC_LOG), {}).records.value.filter { it.state == SyncState.DROPPED }.map { it.id }.toSet())
        }
    }

    /** Made, then private, then closed, and people put in and out: two days, signed in again, all of it goes, in order; what was said in it asks. */
    @Test fun aGroupMadeAndThenPrivateArrivesPrivate() {
        val store = stores.open("")
        val old = now - 2 * 86_400
        fun put(id: String, kind: Int, n: Int, path: String? = null, h: String = "new") =
            store.putOutbox(OutboxItem(id, if (path != null) Target.API else Target.GROUPS, kind, "", listOf(listOf("h", h)), old + n, path = path, body = path?.let { "{}" }))
        put("made", 9007, 0); put("named", 9002, 1); put("ben-in", 9000, 2); put("private", 9002, 3, "/group-meta"); put("ben-out", 9001, 4); put("closed", 9002, 5, "/group-meta")
        put("said", 9, 6); put("elsewhere", 9002, 7, "/group-meta", h = "general")
        val goes = listOf("made", "named", "ben-in", "private", "ben-out", "closed")
        on.newDevice("", me.pubkey)
        val box = store.outbox()
        assertEquals(goes, box.filter { it.status == OutboxStatus.QUEUED }.map { it.localId })
        assertEquals(listOf("said"), box.filter { it.status == OutboxStatus.FAILED }.map { it.localId })
        // the sending loop's own rule for old calls lets them go too, also once the making is out
        assertTrue(Outbox.tooOldIn(box, emptySet(), now).isEmpty())
        assertTrue(Outbox.tooOldIn(box.filter { it.kind != 9007 }, setOf("new"), now).isEmpty())
        assertEquals(setOf("private", "closed"), Outbox.tooOldIn(box.filter { it.kind != 9007 }, emptySet(), now).map { it.localId }.toSet(), "a group others have: as before")
    }
}
