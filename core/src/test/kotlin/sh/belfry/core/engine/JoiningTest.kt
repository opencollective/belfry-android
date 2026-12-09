package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.Joining
import sh.belfry.core.model.MembershipSettings
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.personReq
import sh.belfry.core.model.requestThread
import sh.belfry.core.model.townChannels
import sh.belfry.core.net.MembersApi
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A request to join is a message in `joining` (docs/join-requests.md, ONB-84 / ONB-85; the web's src/core/joining.ts at chat 14e6efc). */
class JoiningTest {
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

    private suspend fun Session.waitFor(what: () -> Boolean) { var n = 0; while (!what() && n < 100) { delay(50); n++ } }

    @Test
    fun emojiOfFollowsTheDoc() {
        assertEquals("👍", Joining.emojiOf("+"))
        assertEquals("👍", Joining.emojiOf(""))
        assertEquals("👍", Joining.emojiOf("👍🏽"))
        assertEquals("☕", Joining.emojiOf("☕"))
    }

    @Test
    fun theRequestsEventIsReadAndKept() {
        val ev = "a".repeat(64)
        val list = MembersApi.parseRequests(kotlinx.serialization.json.Json.parseToJsonElement("""[{"id":1,"name":"Lina","event":"$ev"},{"id":2,"name":"Old","event":"nope"}]""") as kotlinx.serialization.json.JsonArray)
        assertEquals(listOf(ev, ""), list.map { it.event })
        assertEquals(list, Kept.requests(Kept.requestsJson(list)))
    }

    @Test
    fun joiningIsNeverAChannelOfTheTown() {
        val s = demo()
        val w = s.world.value
        assertNotNull(w.group(Joining.ID))
        assertFalse(w.townChannels().any { it.id == Joining.ID })
    }

    @Test
    fun theDemoRequestIsAMessageWithReactionsAndAReply() = runBlocking<Unit> {
        val s = demo()
        s.members.refreshRequests()
        val p = s.members.requests.value.first { it.id == 13 }
        assertEquals(64, p.event.length)
        val t = s.world.value.requestThread(p.event)!!
        assertEquals(setOf(Demo.maya.pubkey), t.vouchers.keys) // Maya's 👍 is a vouch
        assertEquals(listOf("☕"), t.others.map { it.emoji }) // her ☕ is only a reaction
        assertEquals(1, t.replies.size)
        assertNull(t.outcome)
        val r = s.world.value.personReq(p, MembershipSettings(accept = "vouches", vouches = 2), "Riverside Commons")
        assertEquals(1, r.vouch!!.count)
        assertEquals("Maya Okafor", r.vouch!!.who.single().name)
        assertFalse(r.vouch!!.mine)
        // my 👍 is a kind 7 on the message through the outbox (local first): the chip counts it at once
        s.members.vouch(r, true)
        s.waitFor { s.world.value.requestThread(p.event)!!.mineThumb }
        val r2 = s.world.value.personReq(p, MembershipSettings(accept = "vouches", vouches = 2), "Riverside Commons")
        assertTrue(r2.vouch!!.mine)
        assertEquals(2, r2.vouch!!.count)
        // a reply is a 1111 in joining
        s.members.reply(r2, "Welcome! Bring the clay.")
        s.waitFor { s.world.value.requestThread(p.event)!!.replies.size == 2 }
        assertEquals("Welcome! Bring the clay.", s.world.value.requestThread(p.event)!!.replies.last().text)
    }

    @Test
    fun theOutcomeIsTheGroupsKeysLabelOnly() = runBlocking<Unit> {
        val s = demo()
        s.members.refreshRequests()
        val id = s.members.requests.value.first { it.id == 13 }.event
        fun label(by: LocalSigner?, l: String, at: Long) = (by ?: LocalSigner.random()).signNow(EventTemplate(1985, "",
            listOf(listOf("h", Joining.ID), listOf("L", Joining.OUTCOME_NS), listOf("l", l, Joining.OUTCOME_NS), listOf("e", id), listOf("by", "vouches")), at))
        // someone else's label means nothing
        s.demoAddEvents(listOf(label(null, "accepted", now - 10)))
        delay(400)
        assertNull(s.world.value.requestThread(id)!!.outcome)
        // the groups key's: the request shows Accepted (no Accept / Decline any more)
        s.demoAddEvents(listOf(label(Demo.relay, "accepted", now - 5)))
        s.waitFor { s.world.value.requestThread(id)!!.outcome != null }
        assertEquals("accepted", s.world.value.requestThread(id)!!.outcome)
        assertEquals("Accepted", RequestText.outcome("accepted"))
        assertEquals("Declined", RequestText.outcome("declined"))
        assertEquals("Reply to Lina", RequestText.replyTo("Lina Moreau"))
        assertEquals("2 replies", RequestText.replies(2))
    }
}
