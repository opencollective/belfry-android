package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import sh.belfry.core.model.CohostInvite
import sh.belfry.core.model.CohostText
import sh.belfry.core.model.eventByLink
import sh.belfry.core.net.EventsApi
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The invitee's side of an invitation to co-host (docs/checkin.md "Inviting a member to co-host"; Events canvas events/cohost-banner,
 * -accepted): `me.cohost_invite` read field by field; Accept makes me a host (the groups key's 9000), Decline sends nothing to the relay.
 */
class CohostInviteTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ArrayList<Session>()
    private val now = 1_800_000_000L

    @AfterTest
    fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private fun demo(): Session = runBlocking {
        val me = Demo.me()
        val store = MemoryStore()
        Demo.seed(store, now, me)
        Session(Demo.community(me.pubkey), store, me, OkHttpClient(), scope, true, { now }, null, ZoneOffset.UTC).also { sessions.add(it) }
    }

    private suspend fun waitFor(what: () -> Boolean) { var n = 0; while (!what() && n < 100) { delay(50); n++ } }

    @Test
    fun theInvitationIsReadFromMe() {
        val d = "2026-garden"
        val json = """{"d":"$d","coord":"31923:${"a".repeat(64)}:$d","group":"ev-$d","title":"Garden day",
            "me":{"host":false,"member":true,"cohost_invite":{"id":"ci_7","by":{"name":"Sam Rivera","slug":"sam","picture":null},"at":1799990000}}}"""
        val api = EventsApi.parse(Json.parseToJsonElement(json).jsonObject)!!
        assertEquals(CohostInvite("ci_7", "Sam Rivera", 1799990000L), api.me?.cohostInvite)
        val none = EventsApi.parse(Json.parseToJsonElement(json.replace(""""cohost_invite":{"id":"ci_7","by":{"name":"Sam Rivera","slug":"sam","picture":null},"at":1799990000}""", """"cohost_invite":null""")).jsonObject)!!
        assertNull(none.me?.cohostInvite)
        assertEquals("Sam Rivera invited you to co-host this event", CohostText.banner("Sam Rivera"))
    }

    @Test
    fun acceptMakesMeAHost() {
        val s = demo()
        val e = s.world.value.eventByLink(Demo.SWAP_D)!!
        assertTrue(s.me !in s.world.value.group(e.groupId)!!.admins)
        s.events.demoCohostInvites[e.d] = CohostInvite("ci_1", "Maya", now - 60)
        assertNotNull(s.events.cohostInvite(e))
        runBlocking {
            s.events.answerCohost(e, true)
            waitFor { s.me in s.world.value.group(e.groupId)!!.admins }
        }
        assertTrue(s.me in s.world.value.group(e.groupId)!!.admins)
        assertNull(s.events.cohostInvite(e))
        assertEquals("accepted", s.events.answeredCohost.value[e.d])
    }

    @Test
    fun declineSendsNothingToTheRelay() {
        val s = demo()
        val e = s.world.value.eventByLink(Demo.SWAP_D)!!
        s.events.demoCohostInvites[e.d] = CohostInvite("ci_2", "Maya", now - 60)
        val before = s.world.value.ofKind(9000).size
        runBlocking { s.events.answerCohost(e, false) }
        assertNull(s.events.cohostInvite(e))
        assertEquals("declined", s.events.answeredCohost.value[e.d])
        assertEquals(before, s.world.value.ofKind(9000).size)
    }
}
