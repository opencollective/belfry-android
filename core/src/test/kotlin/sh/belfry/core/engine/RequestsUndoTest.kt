package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import sh.belfry.core.model.AcceptedMark
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.Requests
import sh.belfry.core.model.agentReq
import sh.belfry.core.model.personReq
import sh.belfry.core.net.AgentRequest
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.Community
import sh.belfry.core.net.MembersApi
import sh.belfry.core.net.MembershipSettings
import sh.belfry.core.net.Voucher
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.store.Store
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-78 / ONB-84 (Home canvas "Accept / Decline are instant"; web src/core/requests.ts): held 8 s for Undo, then the outbox. */
class RequestsUndoTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("no network in tests") }).build()
    private val sessions = ArrayList<Session>()
    private val pk = "c".repeat(64)

    @AfterTest
    fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private fun session(store: Store, key: LocalSigner = LocalSigner.random()): Session {
        val c = Community.defaults("example.org").copy(
            apiBase = "http://localhost:9/api/v1", admins = listOf(key.pubkey),
            groupsRelay = "ws://localhost:9", mainRelay = "ws://localhost:9", blossom = "http://localhost:9",
        )
        return Session(c, store, key, http, scope, false, { 1_800_000_000 }, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }
    }

    private fun kept(store: Store, vararg r: BelfryRequest) = Kept.put(store, Kept.REQUESTS, Kept.requestsJson(r.toList()))

    private fun decisions(store: Store) = store.outbox().mapNotNull { it.decides }

    @Test
    fun theWordsAreTheBoards() {
        val s = session(MemoryStore())
        val w = s.world.value
        val lina = w.personReq(BelfryRequest(1, "Lina Moreau", "I run the Saturday repair café.", "2026-12-05 09:40:00", 1, false, "lina@example.org", username = "lina"),
            MembershipSettings(accept = "vouches", vouches = 2), "Riverside Commons")
        assertEquals("p:1", lina.key)
        assertEquals("Asks to join Riverside Commons", lina.asks)
        assertEquals("to join Riverside Commons", lina.to)
        assertEquals(listOf("@lina · lina@example.org"), lina.extra) // stewards see the address
        assertEquals("Lina Moreau accepted", RequestText.undoLine(lina, true))
        assertEquals("Lina Moreau declined", RequestText.undoLine(lina, false))
        assertEquals("Could not be accepted", RequestText.refusedTitle(true))
        assertEquals("Could not be declined", RequestText.refusedTitle(false))
        assertEquals("Lina Moreau · asks to join Riverside Commons", RequestText.refusedWhat(lina))
        assertEquals("Undo · 8", RequestText.undoButton(8))
        assertEquals("Undo, 8 seconds left", RequestText.undoLabel(8))
        assertEquals("Waiting for you · 3", RequestText.waiting(3))
        val v = lina.vouch!!
        assertEquals(2, v.needs)
        assertEquals("👍 1", RequestText.chip(v.count))
        assertEquals("Needs 2 to join", RequestText.needs(2))
        assertEquals("👍 1 vouch", RequestText.sheetTitle(1))
        assertEquals("👍 2 vouches", RequestText.sheetTitle(2))
        assertEquals("👍 Vouch too", RequestText.sheetButton(v))
        assertEquals("Take back my vouch", RequestText.sheetButton(v.copy(mine = true)))
        assertEquals("👍 Vouch", RequestText.sheetButton(v.copy(count = 0)))
        assertEquals("Lina Moreau asks to join Riverside Commons · needs 2", RequestText.sheetSub(lina))
        assertEquals("👍 1: a vouch. Tap to vouch. Long press to see who", RequestText.chipLabel(v))
        assertEquals("Tue 10:12", RequestText.vouchedAt(java.time.LocalDateTime.of(2026, 12, 8, 10, 12).toEpochSecond(ZoneOffset.UTC), ZoneOffset.UTC))
        assertEquals("", RequestText.vouchedAt(0, ZoneOffset.UTC))
        val scout = agentReq(AgentRequest(7, pk, "Scout", "Sorts the bug reports.", "2026-12-05", true))
        assertEquals("Asks to be your agent", scout.asks)
        assertEquals("Let in", RequestText.acceptWord(scout))
        assertEquals("Let it in as my agent", RequestText.acceptButton(scout))
        assertEquals("Scout let in as your agent", RequestText.undoLine(scout, true))
        assertEquals("Accept", RequestText.acceptWord(lina))
    }

    @Test
    fun vouchesByComeFromTheBelfrysList() {
        val list = MembersApi.parseRequests(kotlinx.serialization.json.Json.parseToJsonElement(
            """[{"id":1,"name":"Lina","vouches":1,"vouches_by":[{"pubkey":"$pk","name":"Ana Silva","at":1796800000},{"pubkey":"nope","name":"x"}]}]""",
        ) as kotlinx.serialization.json.JsonArray)
        assertEquals(listOf(Voucher(pk, "Ana Silva", 1796800000)), list.single().vouchesBy)
        // and they are kept as they came
        assertEquals(list, Kept.requests(Kept.requestsJson(list)))
    }

    @Test
    fun theTimesOfTheBelfrysList() {
        assertEquals(java.time.LocalDate.of(2026, 11, 19).atStartOfDay().toEpochSecond(ZoneOffset.UTC), Requests.seconds("2026-11-19"))
        assertEquals(java.time.LocalDateTime.of(2026, 12, 5, 9, 40).toEpochSecond(ZoneOffset.UTC), Requests.seconds("2026-12-05 09:40:00"))
        assertEquals(0, Requests.seconds("soon"))
        assertTrue(Requests.dayOnly("2026-11-19"))
        assertFalse(Requests.dayOnly("2026-12-05 09:40:00"))
        assertEquals("tools" to pk, Requests.groupOf("g:tools:$pk"))
        assertNull(Requests.groupOf("p:1"))
    }

    @Test
    fun aDecisionIsHeldForUndoThenQueued() = runBlocking<Unit> {
        val store = MemoryStore()
        kept(store, BelfryRequest(1, "Lina Moreau", "", "2026-12-05", 0, false, null), BelfryRequest(2, "Omar", "", "2026-12-04", 0, false, null))
        val s = session(store)
        s.members.undoMs = 300
        val r = s.world.value.personReq(s.members.requests.value.first { it.id == 1 }, MembershipSettings(), "Riverside Commons")
        s.members.decide(r, true)
        // at once: the row leaves, the person is accepted here with no mark, nothing is in the outbox yet
        assertEquals(listOf(2), s.members.requests.value.map { it.id })
        assertEquals(listOf("p:1"), s.members.held.value.map { it.key })
        assertEquals("Lina Moreau accepted", s.members.held.value.single().line)
        val a = s.members.acceptedHere(null, emptySet()).single()
        assertEquals("Lina Moreau", a.name)
        assertEquals(AcceptedMark.NONE, s.members.acceptedMark(a))
        assertTrue(decisions(store).isEmpty())
        // a refresh meanwhile never brings the row back (kept copy too)
        assertEquals(listOf(2), Kept.read(store, Kept.REQUESTS, Kept::requests)?.map { it.id })
        // Undo lapses: queued, the clock until it is sent
        delay(900)
        assertTrue(s.members.held.value.isEmpty())
        assertEquals(listOf("application:1"), decisions(store))
        assertEquals(AcceptedMark.CLOCK, s.members.acceptedMark(a))
        assertEquals(listOf(2), s.members.requests.value.map { it.id })
    }

    @Test
    fun undoSendsNothingAndPutsTheRowBack() = runBlocking<Unit> {
        val store = MemoryStore()
        kept(store, BelfryRequest(1, "Lina Moreau", "", "2026-12-05", 0, false, null), BelfryRequest(2, "Omar", "", "2026-12-04", 0, false, null))
        val s = session(store)
        s.members.undoMs = 300
        val r = s.world.value.personReq(s.members.requests.value.first { it.id == 1 }, MembershipSettings(), "Riverside Commons")
        s.members.decide(r, false)
        assertEquals("Lina Moreau declined", s.members.held.value.single().line)
        assertTrue(s.members.acceptedHere(null, emptySet()).isEmpty()) // a decline adds nobody
        s.members.undo("p:1")
        assertEquals(listOf(1, 2), s.members.requests.value.map { it.id }) // back in its place
        assertTrue(s.members.held.value.isEmpty())
        delay(900)
        assertTrue(decisions(store).isEmpty())
    }

    @Test
    fun leavingTheAppSendsWhatIsHeld() = runBlocking<Unit> {
        val store = MemoryStore()
        kept(store, BelfryRequest(1, "Lina Moreau", "", "2026-12-05", 0, false, null))
        val s = session(store)
        val r = s.world.value.personReq(s.members.requests.value.single(), MembershipSettings(), "Riverside Commons")
        s.members.decide(r, true)
        assertTrue(decisions(store).isEmpty())
        s.background()
        var waited = 0
        while (decisions(store).isEmpty() && waited < 3000) { delay(50); waited += 50 }
        assertEquals(listOf("application:1"), decisions(store)) // once, never twice
        assertTrue(s.members.held.value.isEmpty())
    }

    @Test
    fun aRefusedDecisionComesBackWithWhy() = runBlocking<Unit> {
        val store = MemoryStore()
        store.putOutbox(OutboxItem("local-1", Target.API, Outbox.DECIDE_KIND, "", listOf(listOf("d", "application:1")), 300,
            path = Outbox.DECIDE_APPLICATION, body = """{"decide":1,"approve":true}""", status = OutboxStatus.FAILED, error = "invalid: http 403 not_admin"))
        store.putOutbox(OutboxItem("local-2", Target.API, 9001, "", listOf(listOf("h", "tools"), listOf("p", pk)), 301,
            path = Outbox.DECIDE_GROUP, body = """{"channel":"tools","pubkey":"$pk","action":"decline"}""", status = OutboxStatus.FAILED, error = "invalid: http 500"))
        val s = session(store)
        val refused = s.members.refused()
        assertEquals(true, refused["p:1"]?.approve)
        assertEquals("Only stewards of the belfry can do this.", refused["p:1"]?.why)
        assertEquals(false, refused["g:tools:$pk"]?.approve)
        assertEquals(RequestText.DID_NOT_GO, refused["g:tools:$pk"]?.why)
        // Discard: the line goes, the row stays
        s.members.discardRefusal("p:1")
        assertNull(s.members.refused()["p:1"])
    }
}
