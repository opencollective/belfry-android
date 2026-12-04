package sh.belfry.core.model

import kotlinx.coroutines.runBlocking
import sh.belfry.core.engine.MembersService
import sh.belfry.core.net.BelfryRequest
import sh.belfry.core.net.MembersApi
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.outbox.ErrorClass
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.SendOutcome
import sh.belfry.core.outbox.Target
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-71 / SRV-67: Accept / Decline on a request to join is instant and offline (the outbox), never waits on the belfry. */
class InstantDecideTest {
    private val relay = "f".repeat(64)
    private val me = "a".repeat(64)
    private val ben = "b".repeat(64)
    private var n = 0

    private fun ev(pk: String, kind: Int, at: Long, tags: List<List<String>>, c: String = ""): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), pk, at, kind, tags, c)
    }

    private val id = "board-5d1e"
    private val events by lazy {
        listOf(
            ev(relay, 39000, 100, listOf(listOf("d", id), listOf("name", "Board"), listOf("closed"))),
            ev(relay, 39001, 100, listOf(listOf("d", id), listOf("p", me, "admin"))),
            ev(relay, 39002, 100, listOf(listOf("d", id), listOf("p", me))),
            ev(ben, 9021, 200, listOf(listOf("h", id)), "I can help with the budget"),
        )
    }

    private fun world(box: List<OutboxItem>) =
        World(events, box, WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC")), null)

    private fun groupDecision(approve: Boolean, status: OutboxStatus = OutboxStatus.QUEUED) = OutboxItem(
        "local-g", Target.API, if (approve) 9000 else 9001, "", listOf(listOf("h", id), listOf("p", ben)), 300, status = status,
        path = Outbox.DECIDE_GROUP, body = MembersApi.groupDecideBody(id, ben, approve).toString(),
    )

    private fun appDecision(reqId: Int, status: OutboxStatus = OutboxStatus.QUEUED) = OutboxItem(
        "local-a$reqId", Target.API, Outbox.DECIDE_KIND, "", listOf(listOf("d", "application:$reqId")), 300, status = status,
        path = Outbox.DECIDE_APPLICATION, body = MembersApi.decideBody(reqId, true).toString(),
    )

    @Test
    fun aGroupRequestLeavesAtOnceAndARefusalBringsItBack() {
        assertEquals(listOf(ben), world(emptyList()).group(id)!!.applications.map { it.pubkey })
        // Accept, queued (offline too): they are in, the request is gone
        val accepted = world(listOf(groupDecision(true))).group(id)!!
        assertTrue(accepted.applications.isEmpty())
        assertTrue(ben in accepted.members)
        // Decline, queued: the request is gone, they are not in
        val declined = world(listOf(groupDecision(false))).group(id)!!
        assertTrue(declined.applications.isEmpty())
        assertFalse(ben in declined.members)
        // refused for good (403 not_allowed): nothing of it shows, the request waits again
        val refused = world(listOf(groupDecision(true, OutboxStatus.FAILED))).group(id)!!
        assertEquals(listOf(ben), refused.applications.map { it.pubkey })
        assertFalse(ben in refused.members)
    }

    @Test
    fun aBelfryRequestsDecisionIsNeverAnEventInTheLog() {
        val w = world(listOf(appDecision(7), appDecision(8, OutboxStatus.FAILED)))
        assertTrue(w.all.none { it.kind == Outbox.DECIDE_KIND })
        assertEquals(listOf(ben), w.group(id)!!.applications.map { it.pubkey })
    }

    @Test
    fun theCallsAndTheirBodies() {
        assertEquals("""{"decide":7,"approve":true}""", MembersApi.decideBody(7, true).toString())
        assertEquals("""{"decide":7,"approve":false}""", MembersApi.decideBody(7, false).toString())
        assertEquals("""{"channel":"$id","pubkey":"$ben","action":"approve"}""", MembersApi.groupDecideBody(id, ben, true).toString())
        assertEquals("""{"channel":"$id","pubkey":"$ben","action":"decline"}""", MembersApi.groupDecideBody(id, ben, false).toString())
        val a = appDecision(7)
        assertTrue(a.isDecision)
        assertEquals("application:7", a.decides)
        assertTrue(groupDecision(true).isDecision)
        assertNull(groupDecision(true).decides)
        val agent = a.copy(path = Outbox.DECIDE_AGENT, tags = listOf(listOf("d", "agent-request:3")))
        assertEquals("agent-request:3", agent.decides)
        // a settings call is not one
        val meta = OutboxItem("m", Target.API, 9002, "", listOf(listOf("h", id)), 1, path = "/group-meta", body = "{}")
        assertFalse(meta.isDecision)
        assertNull(meta.decides)
        // kept through restarts as is
        assertEquals(a, OutboxItem.fromJson(a.toJson()))
        assertEquals(parseJsonOrNull(a.body!!), parseJsonOrNull(OutboxItem.fromJson(a.toJson()).body!!))
    }

    @Test
    fun decidedAlreadyIsDoneEverythingElseAsBefore() {
        // the same decision again, the opposite one while the first works, someone else's, a request that is gone: done
        for ((path, code) in listOf(
            Outbox.DECIDE_APPLICATION to "decided", Outbox.DECIDE_APPLICATION to "not_found",
            Outbox.DECIDE_AGENT to "decided", Outbox.DECIDE_AGENT to "not_found", Outbox.DECIDE_AGENT to "in_already",
            Outbox.DECIDE_GROUP to "no_request",
        )) {
            assertTrue(Outbox.httpOutcome(if (code == "not_found") 404 else 409, code, path) is SendOutcome.Ok, "$path $code")
        }
        // 5xx, a timeout's 408, 429: tried again later
        for (status in listOf(500, 502, 503, 408, 429)) {
            val o = Outbox.httpOutcome(status, null, Outbox.DECIDE_APPLICATION) as SendOutcome.Error
            assertEquals(ErrorClass.RETRY, Outbox.classify(o.message), "$status")
        }
        // a real refusal stays one
        for ((path, code) in listOf(Outbox.DECIDE_APPLICATION to "not_admin", Outbox.DECIDE_GROUP to "not_allowed", Outbox.DECIDE_GROUP to "archived")) {
            val o = Outbox.httpOutcome(403, code, path) as SendOutcome.Error
            assertEquals(ErrorClass.FAILED, Outbox.classify(o.message), "$path $code")
        }
        // the same codes on another call are not done
        assertTrue(Outbox.httpOutcome(409, "decided", "/group-meta") is SendOutcome.Error)
        assertTrue(Outbox.httpOutcome(409, "decided") is SendOutcome.Error)
    }

    @Test
    fun aRefreshedListNeverBringsBackAQueuedDecisionButAFailedRowAlwaysShows() {
        fun r(id: Int, failed: Boolean = false) = BelfryRequest(id, "N$id", "", "", 0, false, null, failed = failed)
        val list = listOf(r(1), r(2), r(3, failed = true))
        val queued = setOf("application:2", "application:3", "agent-request:1")
        assertEquals(listOf(1, 3), MembersService.withoutQueued(list, queued).map { it.id })
        assertEquals(listOf(1, 2, 3), MembersService.withoutQueued(list, emptySet()).map { it.id })
        // the belfry's "failed" is read from its list (SRV-67)
        val parsed = MembersApi.parseRequests(parseJsonOrNull("""[{"id":4,"name":"A","state":"new","failed":true},{"id":5,"name":"B"}]""") as kotlinx.serialization.json.JsonArray)
        assertEquals(listOf(true, false), parsed.map { it.failed })
    }

    @Test
    fun eachBelfryDecisionHasItsOwnLane() = runBlocking {
        assertEquals("k:${Outbox.DECIDE_KIND}:application:7", Outbox.lane(appDecision(7)))
        // one waiting for the belfry (503) never holds back another one
        val r = Outbox.run(listOf(appDecision(7), appDecision(8))) { if (it.localId == "local-a7") Outbox.httpOutcome(503, null, it.path) else SendOutcome.Ok() }
        assertEquals(listOf("local-a7", "local-a8"), r.attempted)
        assertEquals(listOf("local-a8"), r.sent.map { it.item.localId })
        assertEquals(OutboxStatus.QUEUED, r.items.first { it.localId == "local-a7" }.status)
    }
}
