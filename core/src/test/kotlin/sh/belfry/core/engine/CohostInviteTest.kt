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
import sh.belfry.core.model.PendingCohost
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

    /** `GET /me/cohost-invites` (server 167051e): every field checked; a bad id or d drops the entry, a bad link reads as the d. */
    @Test
    fun theListIsReadFieldByField() {
        val body = Json.parseToJsonElement("""{"invites":[
            {"id":"ci_1","d":"k3x9qa","link":"garden-day","title":" Garden day ","start":1800100000,"url":"https://chat.example/#/events/garden-day",
             "by":{"name":"Sam Rivera","slug":"sam","picture":"https://example.com/sam.jpg"},"at":1799990000},
            {"id":"ci_2","d":"p4m2zz","link":"../../x","title":"Swap","start":1800200000,"by":{"name":"Maya","slug":"Not A Slug","picture":"http://x/y.jpg"},"at":1799990100},
            {"id":"ci_3","d":"NOPE!!","link":"bad","title":"x","start":1,"by":{"name":"x"},"at":1},
            {"id":"","d":"q1w2e3","title":"x","start":1,"by":{"name":"x"},"at":1},
            {"id":"ci_4","d":"k3x9qa","link":"garden-day","title":"again","start":1,"by":{"name":"x"},"at":1},
            "not an object"
        ]}""").jsonObject
        val got = PendingCohost.list(body)
        assertEquals(listOf("ci_1", "ci_2"), got.map { it.id })
        assertEquals(PendingCohost("ci_1", "k3x9qa", "garden-day", "Garden day", 1800100000L, "Sam Rivera", "sam", "https://example.com/sam.jpg", 1799990000L), got[0])
        assertEquals("p4m2zz", got[1].link)
        assertNull(got[1].bySlug)
        assertNull(got[1].byPicture)
        assertEquals(CohostInvite("ci_1", "Sam Rivera", 1799990000L), got[0].invite)
        assertTrue(PendingCohost.list(Json.parseToJsonElement("""{"invites":null}""").jsonObject).isEmpty())
        assertTrue(PendingCohost.list(null).isEmpty())
    }

    /** The list holds every pending invitation of mine (the demo: its own); one answered here leaves it at once. */
    @Test
    fun theListLeavesWhatIAnswered() {
        val s = demo()
        val e = s.world.value.eventByLink(Demo.SWAP_D)!!
        s.events.demoCohostInvites[e.d] = CohostInvite("ci_5", "Maya", now - 60)
        val listed = runBlocking { s.events.refreshCohostInvites() }
        assertEquals(listOf(e.d), listed.map { it.d })
        assertEquals("Maya", listed[0].byName)
        assertEquals(e.title, listed[0].title)
        assertEquals(listed, s.events.cohostInvites.value)
        runBlocking { s.events.answerCohost(e, false) }
        assertTrue(s.events.cohostInvites.value.isEmpty())
        // asked again before the belfry forgot it: still not listed
        s.events.demoCohostInvites[e.d] = CohostInvite("ci_5", "Maya", now - 60)
        assertTrue(runBlocking { s.events.refreshCohostInvites() }.isEmpty())
    }

    /** A swipe on the list (events/cohost-list-swipe, -list-undo): the row leaves at once, Undo sends nothing, leaving the app sends it. */
    @Test
    fun aSwipeIsHeldForUndo() {
        val s = demo()
        val e = s.world.value.eventByLink(Demo.SWAP_D)!!
        s.events.demoCohostInvites[e.d] = CohostInvite("ci_6", "Maya", now - 60)
        val p = runBlocking { s.events.refreshCohostInvites() }.single()
        s.events.holdCohost(p, false)
        assertTrue(s.events.cohostInvites.value.isEmpty())
        assertEquals("Declined ${e.title}", s.events.cohostHeld.value.single().line)
        // a refresh meanwhile does not bring it back
        assertTrue(runBlocking { s.events.refreshCohostInvites() }.isEmpty())
        s.events.undoCohost(e.d)
        assertTrue(s.events.cohostHeld.value.isEmpty())
        assertEquals(listOf(e.d), s.events.cohostInvites.value.map { it.d })
        assertNull(s.events.answeredCohost.value[e.d])
        // Accept, then the app goes to the background: sent now
        s.events.holdCohost(p, true)
        s.background()
        runBlocking { waitFor { s.events.answeredCohost.value[e.d] == "accepted" } }
        assertEquals("accepted", s.events.answeredCohost.value[e.d])
        assertTrue(s.events.cohostHeld.value.isEmpty())
        runBlocking { waitFor { s.me in s.world.value.group(e.groupId)!!.admins } }
        assertTrue(s.me in s.world.value.group(e.groupId)!!.admins)
    }

    /** Ignore is the device's: what the line and the list show leaves those ids out, soonest first. */
    @Test
    fun shownLeavesOutTheIgnored() {
        fun p(id: String, d: String, start: Long) = PendingCohost(id, d, d, "x", start, "Sam", null, null, 1)
        val list = listOf(p("b", "bbbbbb", 20), p("a", "aaaaaa", 10), p("c", "cccccc", 5))
        assertEquals(listOf("c", "a"), CohostText.shown(list, setOf("b")).map { it.id })
        assertEquals("To co-host · 8", CohostText.section(CohostText.TO_COHOST, 8))
        assertEquals("Repair café, Thu 17 Dec: Lina Moreau invited you to co-host. Open the event",
            CohostText.rowLabel(PendingCohost("x", "aaaaaa", "aaaaaa", "Repair café", 1, "Lina Moreau", null, null, 1), "Thu 17 Dec"))
    }

    /** Invited's number (events/cohost-cal-many): co-host and event invitations not shown yet; opening Invited marks them, kept in the store. */
    @Test
    fun invitedCountsWhatWasNotShown() {
        val s = demo()
        val e = s.world.value.eventByLink(Demo.SWAP_D)!!
        val p = PendingCohost("ci_9", "k3x9qa", "k3x9qa", "Garden day", 1, "Sam", null, null, 1)
        assertEquals(2, sh.belfry.core.model.InvitedNew.count(listOf(p), listOf(e), s.events.invitedSeen.value))
        s.events.markInvitedSeen(sh.belfry.core.model.InvitedNew.keys(listOf(p), listOf(e)))
        assertEquals(0, sh.belfry.core.model.InvitedNew.count(listOf(p), listOf(e), s.events.invitedSeen.value))
        // a new one counts again
        val q = p.copy(id = "ci_10", d = "q1w2e3")
        assertEquals(1, sh.belfry.core.model.InvitedNew.count(listOf(p, q), listOf(e), s.events.invitedSeen.value))
        assertTrue(s.store.get("invited-seen")!!.contains("c:ci_9"))
    }
}
