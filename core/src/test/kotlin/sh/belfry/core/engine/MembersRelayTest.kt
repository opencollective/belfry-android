package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SRV-78 (2026-12-14): the members relay moves to relay.members.<domain>. belfry.json names it; a signed-in phone uses it
 * as soon as it reads it (the account opens again, outbox and store untouched); for both relays only the belfry's own
 * names are taken, as scheme://host[:port];
 * the fallback is relay.members.<domain> (belfry.sh: relay.belfry.sh); belfry.json is read again on a return to the
 * foreground, at most every 5 minutes. Through the real Discovery and a real Session; only the HTTP layer is fake.
 */
class MembersRelayTest {
    @Volatile private var doc = """{"relays":{"community":"wss://relay.members.example.org","groups":"wss://groups-relay.example.org"}}"""
    private val asked = AtomicInteger()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        if (req.url.host != "example.org" || req.url.encodedPath != "/.well-known/belfry.json") throw IOException("no network in tests")
        asked.incrementAndGet()
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("x")
            .body(doc.toResponseBody("application/json".toMediaType())).build()
    }).build()

    @AfterTest fun tearDown() { scope.cancel(); Community.plainRelaysAllowed = false }

    private fun old() = Community.defaults("example.org").copy(mainRelay = "wss://relay.example.org")

    @Test fun theFallbackIsTheMembersName() {
        assertEquals("wss://relay.members.example.org", Community.defaults("example.org").mainRelay)
        assertEquals("wss://relay.members.example.org", Community.parse("example.org", """{"name":"X"}""").mainRelay, "no relays.community")
        assertEquals("wss://relay.belfry.sh", Community.defaults("belfry.sh").mainRelay, "belfry.sh has no relay.members name")
        assertEquals("wss://relay.members.openbelfry.org", Community.defaults("openbelfry.org").mainRelay)
    }

    @Test fun onlyTheBelfrysOwnNamesAreTaken() {
        val names = listOf("old.example")
        fun own(v: String) = Community.ownRelay(v, "example.org", names)
        assertEquals("wss://relay.members.example.org", own("wss://relay.members.example.org/"))
        assertEquals("wss://example.org", own("wss://example.org"))
        assertEquals("wss://relay.old.example", own("wss://relay.old.example"), "a name in belfry.json domains")
        assertEquals("wss://relay.example.org:444", own("wss://relay.example.org:444/"), "normalised: scheme://host[:port]")
        assertEquals("wss://relay.example.org", own("wss://Relay.Example.org:443"), "the default port is left out")
        assertNull(own("wss://relay.example.org/x"), "a path beyond /")
        assertNull(own("wss://relay.example.org/?a=1"), "a query")
        assertNull(own("wss://relay.example.org#x"), "a fragment")
        assertNull(own("wss://relay.evil.example"))
        assertNull(own("wss://example.org.evil.example"))
        assertNull(own("wss://evilexample.org"))
        assertNull(own("wss://me@relay.example.org"), "no user info")
        assertNull(own("https://relay.example.org"))
        assertNull(own("ws://relay.example.org"), "plain ws:// in a released build")
        assertNull(own(""))
        Community.plainRelaysAllowed = true
        assertEquals("ws://localhost:9", own("ws://localhost:9/"), "a debug build or a test")
        assertNull(own("ws://localhost:9/x"))
    }

    @Test fun aRefusedRelayKeepsTheOneInUse() {
        val bad = """{"relays":{"community":"wss://relay.evil.example"}}"""
        assertEquals("wss://relay.example.org", Community.parse("example.org", bad, "wss://relay.example.org").mainRelay)
        assertEquals("wss://relay.members.example.org", Community.parse("example.org", bad).mainRelay, "nothing in use: the fallback")
        assertEquals("wss://relay.example.org", Community.parse("example.org", """{"relays":{"community":7}}""", "wss://relay.example.org").mainRelay)
        val moved = """{"domains":{"primary":"example.org","also":["old.example"]},"relays":{"community":"wss://relay.members.old.example"}}"""
        assertEquals("wss://relay.members.old.example", Community.parse("example.org", moved, "wss://relay.example.org").mainRelay)
    }

    @Test fun theGroupsRelayFollowsTheSameRule() {
        val now = "wss://groups-relay.example.org"
        fun groups(v: String) = Community.parse("example.org", """{"relays":{"groups":"$v"}}""", currentGroups = now).groupsRelay
        assertEquals("wss://groups.members.example.org", groups("wss://groups.members.example.org/"))
        assertEquals(now, groups("wss://groups.evil.example"), "not the belfry's own: the one in use kept")
        assertEquals(now, groups("wss://groups.example.org/path"))
        assertEquals(now, groups("wss://me@groups.example.org"))
        assertEquals(now, groups("ws://groups.example.org"))
        assertEquals("wss://groups-relay.example.org", Community.parse("example.org", """{"relays":{"groups":"wss://x.evil.example"}}""").groupsRelay, "nothing in use: the fallback")
    }

    @Test fun aMovedRelayOpensTheAccountAgainOnceWithItsOutbox() = runBlocking<Unit> {
        val store = MemoryStore()
        val queued = OutboxItem("q1", Target.MAIN, 30078, "{}", listOf(listOf("d", "belfry:pins")), 1_800_000_000L)
        store.putOutbox(queued)
        val s = Session(old(), store, LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        var saved: Community? = null
        val reopened = AtomicInteger()
        s.onRecordChanged = { c, _ -> saved = c }
        s.onRelaysChanged = { reopened.incrementAndGet() }
        s.refreshCommunity()
        assertEquals("wss://relay.members.example.org", saved?.mainRelay, "saved before the account opens again")
        assertEquals("wss://relay.members.example.org", s.community.mainRelay)
        assertEquals(1, reopened.get())
        assertEquals(listOf(queued), store.outbox(), "the queued item stays, for the main relay (no URL in it)")
        s.refreshCommunity()
        assertEquals(1, reopened.get(), "once per session")

        // the new session on the saved community: nothing moved
        val t = Session(saved!!, store, LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        t.onRelaysChanged = { reopened.incrementAndGet() }
        t.refreshCommunity()
        assertEquals(1, reopened.get())

        // a groups relay that moved counts too; one that is not the belfry's own is ignored, the one in use kept
        doc = """{"relays":{"community":"wss://relay.evil.example","groups":"wss://groups.members.example.org"}}"""
        t.refreshCommunity()
        assertEquals("wss://relay.members.example.org", t.community.mainRelay)
        assertEquals(2, reopened.get())
    }

    @Test fun aForeignRelayNeverOpensTheAccountAgain() = runBlocking<Unit> {
        doc = """{"relays":{"community":"wss://relay.evil.example","groups":"wss://groups-relay.example.org"}}"""
        val s = Session(old(), MemoryStore(), LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC).formatKnownForTests()
        var reopened = 0
        s.onRelaysChanged = { reopened++ }
        s.refreshCommunity()
        assertEquals("wss://relay.example.org", s.community.mainRelay)
        assertEquals(0, reopened)
    }

    @Test fun theForegroundReadsBelfryJsonAtMostEveryFiveMinutes() = runBlocking<Unit> {
        doc = """{"relays":{"community":"wss://relay.example.org","groups":"wss://groups-relay.example.org"}}"""
        var now = 1_800_000_000L
        val s = Session(old(), MemoryStore(), LocalSigner.random(), http, scope, false, { now }, null, ZoneOffset.UTC).formatKnownForTests()
        s.start()
        s.setOnline(true)
        suspend fun settle(n: Int) { var i = 0; while (asked.get() < n && i++ < 100) delay(50); delay(300) }
        settle(1)
        val first = asked.get()
        assertTrue(first >= 1, "read when the session starts")
        s.wake()
        settle(first + 1)
        assertEquals(first, asked.get(), "not again within 5 minutes")
        now += Session.BELFRY_JSON_EVERY_S
        s.wake()
        settle(first + 1)
        assertEquals(first + 1, asked.get(), "again after 5 minutes")
        s.stop()
    }
}
