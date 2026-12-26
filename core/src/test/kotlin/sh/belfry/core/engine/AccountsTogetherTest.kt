package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import sh.belfry.core.FakeRelay
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * All accounts of a phone are open at the same time, one client between them (the lead, 2026-12-25): what goes to community A is
 * signed by A's key alone and names nothing of B, and B's data outlives A's sign-out.
 */
class AccountsTogetherTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** One client for both, as in the app. Only the local fakes may be reached. */
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        if (chain.request().url.host !in setOf("localhost", "127.0.0.1", "::1", "[::1]")) throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val sessions = ArrayList<Session>()
    private val fakes = ArrayList<FakeRelay>()

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        fakes.forEach { try { it.server.shutdown() } catch (e: Exception) { /* sockets still open */ } }
    }

    private suspend fun until(what: String, cond: () -> Boolean) {
        if (withTimeoutOrNull(20_000) { while (!cond()) delay(20); true } != true) fail("timed out waiting for: $what")
    }

    private inner class Place(domain: String) {
        val groups = FakeRelay(requireAuth = true).also { it.expect(6); fakes.add(it) }
        val main = FakeRelay(requireAuth = true).also { it.expect(6); fakes.add(it) }
        val me = LocalSigner.random()
        val store = MemoryStore()
        val community = Community.defaults(domain).copy(groupsRelay = groups.url, mainRelay = main.url, blossom = "http://localhost:9")
        val session = Session(community, store, me, http, scope, false, { System.currentTimeMillis() / 1000 }, null, ZoneOffset.UTC)
            .formatKnownForTests().also { sessions.add(it) }
        val relays get() = listOf(groups, main)
        /** Everything that reached this community, as text. */
        fun heard() = relays.flatMap { r -> r.signIns.map { it.toJson().toString() } + r.published.map { it.toJson().toString() } + r.reqTexts }
    }

    @Test
    fun eachRelayHearsOnlyItsOwnAccount() = runBlocking<Unit> {
        val a = Place("one.example"); val b = Place("two.example")
        a.session.start(); b.session.start()
        until("both signed in everywhere") { (a.relays + b.relays).all { it.authedAs != null } }
        a.session.postMessage("general", "for the first")
        b.session.postMessage("general", "for the second")
        until("both sent") { a.groups.published.any { it.content == "for the first" } && b.groups.published.any { it.content == "for the second" } }
        // a dropped connection signs in again: still its own key
        val before = b.main.signIns.size
        b.main.dropAll()
        until("signed in again") { b.main.signIns.size > before }
        for ((here, other) in listOf(a to b, b to a)) {
            assertTrue(here.relays.all { r -> r.signIns.isNotEmpty() && r.signIns.all { it.pubkey == here.me.pubkey } }, "a sign-in is by its own key")
            val text = here.heard()
            assertTrue(text.isNotEmpty())
            for (word in listOf(other.me.pubkey, other.community.domain, other.groups.url, other.main.url))
                assertTrue(text.none { word in it }, "nothing of the other community: $word")
        }
        assertTrue(a.groups.published.none { it.content == "for the second" })
        assertTrue(b.groups.published.none { it.content == "for the first" })
    }

    @Test
    fun signingOutOfOneLeavesTheOtherAsItWas() = runBlocking<Unit> {
        val a = Place("one.example"); val b = Place("two.example")
        a.session.start(); b.session.start()
        until("both signed in") { (a.relays + b.relays).all { it.authedAs != null } }
        b.session.postMessage("general", "stays")
        until("sent, and in its log") { b.store.outbox().isEmpty() && b.store.allEvents().any { it.content == "stays" } }
        b.store.set("mine", "1")
        a.store.set("mine", "1")
        val kept = b.store.allEvents().map { it.id }.toSet()
        a.session.signOut(revoke = false)
        assertEquals(null, a.store.get("mine"))
        assertTrue(a.store.allEvents().isEmpty())
        assertEquals("1", b.store.get("mine"))
        assertTrue(b.store.allEvents().map { it.id }.toSet().containsAll(kept))
        // and it goes on working
        b.session.postMessage("general", "still here")
        until("the other still sends") { b.groups.published.any { it.content == "still here" } }
    }

    /** Three communities in one feed: what is read in one is told to that one's belfry alone, up to what was on show there. */
    @Test
    fun aReadMarkGoesOnlyToTheBelfryOfItsMessage() = runBlocking<Unit> {
        val three = listOf(Place("one.example"), Place("two.example"), Place("three.example"))
        three.forEach { it.session.start() }
        until("all signed in") { three.all { p -> p.relays.all { it.authedAs != null } } }
        fun marks(p: Place) = p.main.published.filter { it.kind == 30078 && it.tag("d") == sh.belfry.core.read.ReadState.READ_D }
        fun state(p: Place) = marks(p).lastOrNull()?.let { runBlocking { sh.belfry.core.read.ReadState.parse(p.me.nip44Decrypt(p.me.pubkey, it.content)) } }
        // a first state of each settles (a new sign-in says its start)
        delay(5_000)
        val before = three.map { marks(it).size }
        val at = System.currentTimeMillis() / 1000 + 5
        three[1].session.markChannelReadUpTo("general", at)
        until("its belfry hears it") { state(three[1])?.c?.get("general") == at }
        delay(4_000)
        for (i in listOf(0, 2)) {
            assertEquals(before[i], marks(three[i]).size, "nobody else hears anything")
            assertEquals(null, state(three[i])?.c?.get("general")?.takeIf { it == at }, "`general` is another channel there")
        }
    }
}
