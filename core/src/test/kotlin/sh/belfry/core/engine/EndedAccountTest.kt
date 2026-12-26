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
import sh.belfry.core.enc.RemovedAnswer
import sh.belfry.core.enc.RemovedHere
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.outbox.OutboxItem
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

    @Test fun aStewardsSwitchNeverClearsLater() = runBlocking<Unit> {
        val (mine, open) = phone()
        says["one.example"] = answer("app_off", l3)
        on.checkEnded { it == open }
        says["one.example"] = answer("you", l3)
        assertTrue(on.checkEnded { it == open }.isEmpty())
        assertTrue(on.accounts[mine]!!.isClosed)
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

    /** What waited sealed by the old device key: noted before it goes, also when that is cut short and done again. */
    @Test fun whatWaitedIsNotedAndTheOldKeysCopiesGo() {
        val store = stores.open("")
        fun signed(kind: Int, dm: String?) = OutboxItem("x$kind$dm", Target.MAIN, kind, "", emptyList(), now, signed = Enc.signWith(belfry, kind, now, emptyList(), "$dm"), dm = dm)
        store.set(DirectMessages.K_RESEAL, "earlier")
        store.putOutbox(signed(Enc.KEY, null)); store.putOutbox(signed(Enc.MSG, "m1")); store.putOutbox(signed(Enc.MSG, "m1b"))
        store.putOutbox(OutboxItem("marker", Target.MAIN, 30078, "", emptyList(), now, byDevice = true))
        store.putOutbox(OutboxItem("post", Target.GROUPS, 9, "in a channel", listOf(listOf("h", "general")), now))
        store.putOutbox(OutboxItem("group", Target.GROUPS, 9, "in a group", listOf(listOf("h", "pod")), now, signedOnce = Enc.signWith(belfry, Enc.MSG, now, emptyList(), "x")))
        on.newDevice("", me.pubkey)
        assertEquals(setOf("post", "group"), store.outbox().map { it.localId }.toSet())
        assertNull(store.getOutbox("group")!!.signedOnce)
        assertEquals("earlier,m1,m1b", store.get(DirectMessages.K_RESEAL))
        on.newDevice("", me.pubkey)
        assertEquals("earlier,m1,m1b", store.get(DirectMessages.K_RESEAL))
    }
}
