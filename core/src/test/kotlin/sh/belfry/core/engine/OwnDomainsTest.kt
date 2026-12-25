package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import sh.belfry.core.crypto.Keys
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.read.ReadState
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One belfry under several names (belfry.json `domains`, the openbelfry.org move, 2026-12-03): the shown address is
 * `username@<primary>`, a name of the belfry is never a second belfry, accounts are one per key + belfry; and nothing
 * dated before this device's sign-in is unread.
 */
class OwnDomainsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient()
    private val now = 1_800_000_000L

    @AfterTest fun tearDown() { scope.cancel() }

    private fun doc(s: String) = parseJsonOrNull(s) as JsonObject
    private val moved = """{"name":"Belfry","domains":{"primary":"openbelfry.org","also":["belfry.sh"],"redirects":["openbelfry.com"]}}"""

    @Test
    fun withoutDomainsNothingChanges() {
        // no `domains` key: the record is the one an older build made, the stored domain is the only name
        val plain = Community.parse("belfry.sh", doc("""{"name":"Belfry"}"""))
        assertNull(plain.primaryDomain)
        assertEquals(emptyList(), plain.otherDomains)
        assertEquals("belfry.sh", plain.shownDomain)
        assertEquals(setOf("belfry.sh"), plain.ownDomains)
        assertEquals(Community.defaults("belfry.sh").copy(name = "Belfry", encrypted = plain.encrypted, eventApplications = sh.belfry.core.model.ApplyOnWeb.NONE, agentsRun = sh.belfry.core.model.AgentsRun(emptySet())), plain)
        assertFalse(plain.toJsonString().contains("Domain"))
        // the primary is the stored domain, nothing else: the same, shown with the same name
        val same = Community.parse("belfry.sh", doc("""{"domains":{"primary":"belfry.sh","also":[]}}"""))
        assertEquals("belfry.sh", same.shownDomain)
        assertEquals(setOf("belfry.sh"), same.ownDomains)
        assertEquals("lou@belfry.sh", same.shownAddress("Lou@Belfry.sh"))
    }

    @Test
    fun theBelfrysNamesAreReadAndKept() {
        val c = Community.parse("belfry.sh", doc(moved))
        assertEquals("openbelfry.org", c.shownDomain)
        assertEquals(setOf("belfry.sh", "openbelfry.org", "openbelfry.com"), c.ownDomains)
        assertEquals("belfry.sh", c.domain) // the stored domain stays: the account's key
        assertEquals(c, Community.fromJsonString(c.toJsonString()))
        // the same document read from the new name: the same belfry
        val o = Community.parse("openbelfry.org", doc(moved))
        assertEquals("openbelfry.org", o.shownDomain)
        assertTrue(c.sameBelfry(o) && o.sameBelfry(c))
        assertFalse(c.sameBelfry(Community.defaults("enspiral.eu")))
        // junk is left out
        val junk = Community.parse("belfry.sh", doc("""{"domains":{"primary":"https://x","also":["a b","ok.example",3],"redirects":"no"}}"""))
        assertNull(junk.primaryDomain)
        assertEquals(listOf("ok.example"), junk.otherDomains)
    }

    @Test
    fun addressesOnAnyNameAreOursAndShownWithThePrimary() {
        val c = Community.parse("belfry.sh", doc(moved))
        for (a in listOf("lou@belfry.sh", "lou@openbelfry.org", "LOU@openbelfry.com")) assertTrue(c.isOwnAddress(a), a)
        for (a in listOf("lou@gmail.com", "lou@chat.belfry.sh", "@belfry.sh", "a@b@belfry.sh", null)) assertFalse(c.isOwnAddress(a), "$a")
        assertEquals("lou@openbelfry.org", c.shownAddress("lou@belfry.sh"))
        assertEquals("lou@gmail.com", c.shownAddress("lou@gmail.com"))
        assertEquals("lou@openbelfry.org", c.address("lou"))
    }

    @Test
    fun myAddressIsMyUsernameAtThePrimary() {
        val me = LocalSigner("1".padStart(64, '0'))
        val c = Community.parse("belfry.sh", doc(moved))
        fun world(nip05: String, ctx: WorldContext) =
            World(listOf(me.signNow(EventTemplate(0, "{\"name\":\"Lou\",\"nip05\":\"$nip05\"}", emptyList(), now))), ctx = ctx)
        val ctx = WorldContext(me = me.pubkey, domain = c.domain, ownDomains = c.ownDomains, shownDomain = c.shownDomain)
        // the profile (kind 0) still says the old name: shown with the primary, re-read from belfry.json
        assertEquals("lou@openbelfry.org", world("lou@belfry.sh", ctx).myAddress)
        assertEquals("lou@openbelfry.org", world("Lou@OpenBelfry.org", ctx).myAddress)
        // an address elsewhere is as the profile says
        assertEquals("lou@example.org", world("lou@example.org", ctx).myAddress)
        // no `domains`: as before
        assertEquals("lou@belfry.sh", world("lou@belfry.sh", WorldContext(me = me.pubkey, domain = "belfry.sh")).myAddress)
    }

    @Test
    fun nothingBeforeThisDevicesSignInIsUnread() {
        val r = ReadState(s = now - 10_000)
        // a conversation with no mark: everything in the last 30 days is unread …
        assertTrue(r.readUpTo('d', "n:x", now) < now - 3600)
        // … except before this device's sign-in, in every section
        val here = r.copy(local = now - 60)
        for (sec in listOf('c', 't', 'd', 'm')) assertEquals(now - 60, here.readUpTo(sec, "k", now), "$sec")
        // never shared: the published state is the same
        assertEquals(r.serialize(), here.serialize())
        assertEquals(0L, ReadState.merge(here, r).local)
        // a mark above it still counts
        assertEquals(now - 5, here.mark('d', "n:x", now - 5).readUpTo('d', "n:x", now))
    }

    @Test
    fun aFreshSignInSetsTheFloorAndTheDemoDoesNot() {
        val host = object : ReadSync.Host {
            override fun shared() = false
            override suspend fun encryptToSelf(text: String) = text
            override suspend fun decryptFromSelf(payload: String) = payload
            override suspend fun publish(content: String, minCreatedAt: Long) {}
        }
        val fresh = sh.belfry.core.store.MemoryStore()
        val sync = ReadSync(fresh, "me", { now }, scope, host, seedD = { emptyMap() }, floorOnFirstRun = true)
        assertEquals(now, sync.localFloor)
        assertEquals(now, sync.state.value.local)
        // the same store later: the floor kept, not moved
        assertEquals(now, ReadSync(fresh, "me", { now + 999 }, scope, host, seedD = { emptyMap() }, floorOnFirstRun = true).localFloor)
        // a device that was signed in before the rule: no floor
        val old = sh.belfry.core.store.MemoryStore().also { it.set(ReadSync.K_STATE, ReadState(s = 5).serialize()) }
        assertEquals(0L, ReadSync(old, "me", { now }, scope, host, seedD = { emptyMap() }, floorOnFirstRun = true).localFloor)
        // the demo
        assertEquals(0L, ReadSync(sh.belfry.core.store.MemoryStore(), "me", { now }, scope, host, seedD = { emptyMap() }).localFloor)
    }

    @Test
    fun oneKeyInOneBelfryUnderTwoNamesIsOneAccount() = runBlocking<Unit> {
        val vault = MemoryVault()
        val stores = MemoryStores()
        val me = LocalSigner("1".padStart(64, '0')).pubkey
        val other = LocalSigner("2".padStart(64, '0')).pubkey
        fun saved(c: Community, n: Int, pk: String = me) = SavedSession(
            c, "bunker://${LocalSigner((100 + n).toString(16).padStart(64, '0')).pubkey}?relay=wss://bunker.${c.domain}&secret=s$n",
            Keys.generateSecretHex(), pk,
        )
        val one = Community.parse("one.example", doc("""{"domains":{"primary":"two.example","also":["one.example"]}}"""))
        val two = Community.parse("two.example", doc("""{"domains":{"primary":"two.example","also":["one.example"]}}"""))
        // what an older build left: the same key signed in under both names, plus someone else under one of them
        var list = AccountList.EMPTY
        for ((c, n, pk) in listOf(Triple(one, 1, me), Triple(two, 2, me), Triple(one, 3, other))) {
            val (l, rec, _) = list.signedIn(c.domain, pk)
            list = l
            vault.set(Slots.key(Onboarding.V_SESSION, rec.slot), saved(c, n, pk).toJsonString())
        }
        list = list.select("$me@two.example")
        vault.set(Onboarding.V_ACCOUNTS, list.toJsonString())
        val on = Onboarding(vault, stores, http, scope, { now }, ZoneOffset.UTC)

        // the duplicate still has an unsent message: not merged yet, still there to drain
        stores.open("a2").putOutbox(OutboxItem("local-2", Target.GROUPS, 9, "unsent", listOf(listOf("h", "general")), now - 5))
        assertEquals(emptyList(), on.mergeDuplicates())
        assertEquals(3, on.accounts.accounts.size)
        stores.open("a2").dropOutbox("local-2")

        assertEquals(listOf("$me@one.example"), on.mergeDuplicates())
        assertEquals(listOf("$me@one.example", "$other@one.example"), on.accounts.accounts.map { it.id })
        // the merged one was open: the kept one is now
        assertEquals("$me@one.example", on.accounts.current)
        assertNull(vault.get(Slots.key(Onboarding.V_SESSION, "a2")))
        // nothing more to merge
        assertEquals(emptyList(), on.mergeDuplicates())
        // two records of different belfries are never one
        val lone = Onboarding(MemoryVault().also { v ->
            val l = AccountList.EMPTY.signedIn("one.example", me).first.signedIn("three.example", me).first
            v.set(Onboarding.V_SESSION, saved(Community.defaults("one.example"), 1).toJsonString())
            v.set(Slots.key(Onboarding.V_SESSION, "a2"), saved(Community.defaults("three.example"), 2).toJsonString())
            v.set(Onboarding.V_ACCOUNTS, l.toJsonString())
        }, MemoryStores(), http, scope, { now }, ZoneOffset.UTC)
        assertEquals(emptyList(), lone.mergeDuplicates())
        assertEquals(2, lone.accounts.accounts.size)
    }
}
