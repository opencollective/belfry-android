package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.RequestText
import sh.belfry.core.model.groupRequestCount
import sh.belfry.core.model.groupReqs
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ONB-89 (Xavier 2026-12-09, "When opening a request anyone should be able to chat about it"): a group's request is the
 * person's own 9021; every member of the group sees it, reacts (kind 7, k 9021) and replies (1111, K / k 9021); only the
 * group's own stewards decide.
 */
class GroupRequestThreadTest {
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

    private fun Session.joinTools() = runBlocking {
        demoAddEvents(listOf(Demo.relay.signNow(EventTemplate(9000, "", listOf(listOf("h", Demo.TOOLS), listOf("p", me)), now))))
        waitFor { me in world.value.group(Demo.TOOLS)!!.members }
    }

    private fun Session.lenasRequest() = world.value.let { w -> w.groupReqs(w.group(Demo.TOOLS)!!, emptySet()).single() }

    @Test
    fun notAMemberSeesNoneAMemberSeesItAndCannotDecide() {
        val s = demo()
        val w0 = s.world.value
        assertTrue(w0.groupReqs(w0.group(Demo.TOOLS)!!, emptySet()).isEmpty())
        s.joinTools()
        val r = s.lenasRequest()
        assertFalse(r.canDecide)
        val t = assertNotNull(r.thread)
        assertEquals(Demo.TOOLS, t.group)
        assertEquals(9021, t.kind)
        assertTrue(s.world.value.groupRequestCount() >= 1)
    }

    @Test
    fun aMembersReactionAndReplyPointAtThe9021() = runBlocking {
        val s = demo()
        s.joinTools()
        val r = s.lenasRequest()
        s.members.react(r, "☕")
        waitFor { s.lenasRequest().thread!!.others.any { it.emoji == "☕" && it.mine } }
        val rx = s.world.value.ofKind(7).single { it.pubkey == s.me && it.content == "☕" }
        assertTrue(listOf("h", Demo.TOOLS) in rx.tags && listOf("k", "9021") in rx.tags && rx.tags.any { it.size >= 2 && it[0] == "e" && it[1] == r.thread!!.id })

        s.members.reply(r, "Saturday works. Which grit?")
        waitFor { s.lenasRequest().thread!!.replies.size == 1 }
        val reply = s.lenasRequest().thread!!.replies.single()
        assertEquals("Saturday works. Which grit?", reply.text)
        val tags = reply.ev.tags
        assertTrue(listOf("h", Demo.TOOLS) in tags && listOf("K", "9021") in tags && listOf("k", "9021") in tags)
        assertTrue(tags.any { it.size >= 2 && it[0] == "E" && it[1] == r.thread!!.id })
    }

    @Test
    fun withoutVouchesAThumbIsAReactionLikeAnyOther() = runBlocking {
        val s = demo()
        s.joinTools()
        assertEquals(0, s.world.value.group(Demo.TOOLS)!!.vouches)
        val r = s.lenasRequest()
        s.members.react(r, RequestText.THUMB)
        waitFor { s.lenasRequest().thread!!.others.any { it.emoji == RequestText.THUMB && it.mine } }
        val t = s.lenasRequest().thread!!
        assertTrue(t.vouchers.isEmpty())
        assertFalse(t.mineThumb)
    }
}
