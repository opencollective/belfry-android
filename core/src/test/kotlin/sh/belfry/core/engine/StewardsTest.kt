package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.StewardText
import sh.belfry.core.model.GroupPowers
import sh.belfry.core.model.keepsSafe
import sh.belfry.core.model.mayDeleteOthers
import sh.belfry.core.model.mayRemoveFrom
import sh.belfry.core.model.noStewardHere
import sh.belfry.core.model.runs
import sh.belfry.core.model.runsClosed
import sh.belfry.core.model.decidesFor
import sh.belfry.core.model.stewardOutside
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.store.MemoryStore
import kotlinx.serialization.json.JsonObject
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Who runs a closed group (docs/checkin.md, MOD-9…11; Home canvas groups/steward-outside*): in the demo I am a belfry steward
 * and not in the closed Tool library (made by Tomás): I keep the safety actions, never its settings, requests or roles.
 */
class StewardsTest {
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
    fun aBelfryStewardOutsideKeepsOnlyTheSafetyActions() {
        val s = demo()
        val w = s.world.value
        val g = w.group(Demo.TOOLS)!!
        assertTrue(w.isCommunityAdmin)
        assertFalse(w.runs(g))
        assertTrue(w.keepsSafe(g))
        assertTrue(w.stewardOutside(g))
        val tomas = g.creator!!
        val kofisMessage = w.messages(Demo.TOOLS).first { it.text.startsWith("Borrowing the drill") }
        assertTrue(w.mayDeleteOthers(Demo.TOOLS, kofisMessage))
        assertFalse(w.mayRemoveFrom(g, tomas), "never its creator")
        assertTrue(w.mayRemoveFrom(g, kofisMessage.pubkey))
        assertFalse(w.noStewardHere(g), "Tomás is still in it")
    }

    @Test
    fun aStewardByRoleRunsItAndAnOpenGroupIsAsBefore() {
        val s = demo()
        runBlocking {
            s.demoAddEvents(listOf(Demo.relay.signNow(EventTemplate(9000, "", listOf(listOf("h", Demo.TOOLS), listOf("p", s.me, "admin")), now))))
            waitFor { s.me in s.world.value.group(Demo.TOOLS)!!.ownStewards }
        }
        val w = s.world.value
        val g = w.group(Demo.TOOLS)!!
        assertTrue(w.runs(g))
        assertFalse(w.stewardOutside(g))
        val open = w.group(Demo.POD_OPEN)!!
        assertEquals(w.canAdmin(open), w.runs(open))
        assertFalse(w.stewardOutside(open))
    }

    @Test
    fun theDemoBelfrySaysWhoRunsItAndAStewardsDeleteGoesOut() {
        val s = demo()
        val p = assertNotNull(runBlocking { s.members.groupPowers(Demo.TOOLS) })
        assertTrue(p.closed); assertFalse(p.runs); assertTrue(p.safety); assertFalse(p.appoint)
        assertEquals(listOf(s.world.value.group(Demo.TOOLS)!!.creator), p.stewards)
        val m = s.world.value.messages(Demo.TOOLS).first { it.text.startsWith("Borrowing the drill") }
        runBlocking {
            s.deleteOthersMessage(Demo.TOOLS, m.id)
            waitFor { s.deletingMessage(m.id) || m.id in s.world.value.deleted }
        }
        assertTrue(s.deletingMessage(m.id) || m.id in s.world.value.deleted)
    }

    @Test
    fun groupPowersIsReadFieldByField() {
        val o = parseJsonOrNull("""{"channel":"pod-garden","closed":true,"runs":false,"safety":true,"appoint":true,"stewards":["${"a".repeat(64)}","short"]}""") as JsonObject
        assertEquals(GroupPowers("pod-garden", true, false, true, true, listOf("a".repeat(64))), GroupPowers.parse(o))
        assertEquals(null, GroupPowers.parse(parseJsonOrNull("""{"runs":true}""") as JsonObject))
    }

    @Test
    fun theWordsOfTheBoards() {
        assertEquals("As a steward of Riverside Commons", StewardText.section("Riverside Commons"))
        assertEquals("Settings, requests to join and invites are up to the group's stewards: Chloé Martin.", StewardText.upTo(listOf("Chloé Martin")))
        assertEquals("Delete Emma Lind's message for everyone?", StewardText.deleteTitle("Emma Lind"))
    }

    /** An event's requests are its hosts' only (EV-14; the lead 2026-12-09): never a belfry steward as such. */
    @Test
    fun anEventsRequestsAreItsHostsOnly() {
        val w = demo().world.value
        assertTrue(w.isCommunityAdmin)
        val swap = w.calendar.first { it.d == Demo.SWAP_D }
        assertTrue(swap.creator != w.me, "maya's event")
        assertFalse(w.decidesFor(swap), "a belfry steward who is not a host")
        w.group(swap.groupId)?.let { assertFalse(w.runsClosed(it)) }
        val repair = w.calendar.first { it.d == Demo.REPAIR_D }
        assertTrue(w.decidesFor(repair), "my own event")
        assertTrue(w.runsClosed(w.group(repair.groupId)!!))
    }
}
