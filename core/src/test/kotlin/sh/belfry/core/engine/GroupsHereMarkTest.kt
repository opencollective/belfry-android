package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.FakeRelay
import sh.belfry.core.net.Relay
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** [GroupsHere] alone, on a relay whose live subscription this test names. */
class GroupsHereMarkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val g = FakeRelay(strict = true).also { it.expect(2) }
    private val relay = Relay(g.url, OkHttpClient(), scope)
    private val key = LocalSigner.random()
    private val log = CopyOnWriteArrayList<Event>()
    /** The live subscription as last asked, and whether it was answered. */
    @Volatile private var live: String? = "1"
    @Volatile private var stands = true
    private val here: GroupsHere = GroupsHere(scope, { relay }, { l, _ -> log.addAll(l); stored(l) }, {}, asking = { live }, standing = { live.takeIf { stands } }, kept = { log.toList() })
    private fun stored(l: List<Event>) = here.stored(l)
    private fun meta(at: Long, vararg says: String) = key.signNow(EventTemplate(39000, "", listOf(listOf("d", "a"), listOf("name", "A")) + says.map { listOf(it) }, at))
    private suspend fun look() = here.has("a", key.pubkey)
    private fun questions() = g.reqTexts.size

    @AfterTest fun tearDown() { relay.close(); scope.cancel(); try { g.server.shutdown() } catch (e: Exception) { /* a socket still open */ } }

    @Test fun aReadLastsWhileTheSubscriptionStands() = runBlocking<Unit> {
        g.stored.add(meta(100, "public"))
        relay.connect()
        assertEquals(GroupsHere.Look.READ, look())
        val n = questions()
        assertEquals(GroupsHere.Look.READ, look())
        assertEquals(n, questions(), "nothing asked again")
        stands = false
        assertEquals(GroupsHere.Look.READ, look())
        assertEquals(n + 1, questions(), "asked for this one")
        assertEquals(GroupsHere.Look.READ, look())
        assertEquals(n + 2, questions(), "and for this one")
        stands = true
        assertEquals(GroupsHere.Look.READ, look())
        assertEquals(n + 2, questions(), "the same subscription, answered now")
        live = null
        g.closeReqs = true
        assertEquals(GroupsHere.Look.WAIT, look(), "ended, and no answer")
    }

    @Test fun anAnswerFromBesideAnEarlierSubscription() = runBlocking<Unit> {
        g.stored.add(meta(100, "public"))
        relay.connect()
        g.slowMs = 500
        val first = async(Dispatchers.Default) { look() }
        delay(200)
        live = "2"
        assertEquals(GroupsHere.Look.READ, first.await(), "it serves the one that asked")
        val n = questions()
        g.slowMs = 0
        assertEquals(GroupsHere.Look.READ, look())
        assertEquals(n + 1, questions(), "and no other")
    }

    /** Two of one second: either may be the relay's, and it was read. */
    @Test fun twoOfTheSameSecond() = runBlocking<Unit> {
        log.add(meta(100, "private"))
        g.stored.add(meta(100, "public"))
        relay.connect()
        assertEquals(GroupsHere.Look.READ, look())
    }

    @Test fun olderThanTheNewestKept() = runBlocking<Unit> {
        log.add(meta(101, "public"))
        g.stored.add(meta(100, "public"))
        relay.connect()
        assertEquals(GroupsHere.Look.WAIT, look())
        g.stored.add(meta(102, "public"))
        assertEquals(GroupsHere.Look.READ, look())
    }
}
