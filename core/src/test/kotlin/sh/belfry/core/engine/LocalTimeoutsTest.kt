package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import sh.belfry.core.model.Named
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-76 "Local first": no button waits for an answer that never comes; offline never reads as "no such thing". */
class LocalTimeoutsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun end() { scope.cancel() }

    private fun named(vararg n: String) = n.map { Named(it, null) }
    private val network = ActionException("network", "No connection to the belfry. Check your connection and try again.")

    // ---- the people added by name to a new meeting ----

    @Test fun offlineNobodyIsAskedAndEveryNameIsSaid() = runBlocking<Unit> {
        var asked = 0
        val r = MeetingGuests.add(named("Ines", "Omar"), online = false, add = { asked++; "k" }, wait = { error("no wait offline") })
        assertEquals(0, asked)
        assertEquals(listOf("Ines", "Omar"), r.missing)
        assertTrue(r.offline)
        assertEquals("The meeting is made. No connection: Ines and Omar could not be added yet. Add them from the meeting when you are back online.", r.message)
    }

    @Test fun aFirstTryWithNoConnectionEndsAtOnce() = runBlocking<Unit> {
        var asked = 0
        val waits = ArrayList<Long>()
        val r = MeetingGuests.add(named("Ines", "Omar", "Lou"), online = true, add = { asked++; throw network }, wait = { waits.add(it) })
        assertEquals(1, asked, "never tried again, the others never asked")
        assertTrue(waits.isEmpty())
        assertEquals(listOf("Ines", "Omar", "Lou"), r.missing)
        assertTrue(r.message!!.contains("Ines, Omar and Lou could not be added yet"))
    }

    @Test fun theConnectionLostHalfwayKeepsThoseAdded() = runBlocking<Unit> {
        val r = MeetingGuests.add(named("Ines", "Omar"), online = true, add = { if (it.name == "Ines") "k1" else throw network }, wait = { })
        assertEquals(listOf("k1"), r.keys)
        assertEquals(listOf("Omar"), r.missing)
        assertTrue(r.offline)
    }

    @Test fun aChatTheBelfryDoesNotKnowYetIsAskedAgainWithinItsBudget() = runBlocking<Unit> {
        var asked = 0
        val waits = ArrayList<Long>()
        val r = MeetingGuests.add(named("Ines"), online = true, add = { if (++asked < 3) throw ActionException("no_channel", "Not yet.") else "k" }, wait = { waits.add(it) })
        assertEquals(listOf("k"), r.keys)
        assertNull(r.message)
        assertEquals(listOf(1000L, 2000L), waits)
        // never more than the budget, whatever happens
        val all = ArrayList<Long>()
        val never = MeetingGuests.add(named("A", "B", "C"), online = true, add = { throw ActionException("no_channel", "Not yet.") }, wait = { all.add(it) })
        assertTrue(all.sum() <= MeetingGuests.WAIT_BUDGET_MS, "waited ${all.sum()} ms")
        assertEquals(listOf("A", "B", "C"), never.missing)
        assertFalse(never.offline)
        assertEquals("The meeting is made, but A, B and C could not be added: Not yet. Add them from the meeting.", never.message)
    }

    @Test fun anotherRefusalSkipsOnlyThatName() = runBlocking<Unit> {
        val r = MeetingGuests.add(named("Ines", "Omar"), online = true, add = { if (it.name == "Ines") throw ActionException("invalid", "That address is not valid.") else "k2" }, wait = { error("not worth a wait") })
        assertEquals(listOf("k2"), r.keys)
        assertEquals(listOf("Ines"), r.missing)
        assertEquals("The meeting is made, but Ines could not be added: That address is not valid. Add them from the meeting.", r.message)
    }

    // ---- an event opened by its link ----

    @Test fun theWordsTellNoConnectionFromNoSuchEvent() {
        assertEquals(RemoteEvent.OPENING, RemoteEvent.words(null).title)
        assertEquals("There is no such event here.", RemoteEvent.words(RemoteEvent(error = "not_found")).title)
        assertEquals("This event is for members.", RemoteEvent.words(RemoteEvent(error = "members_only")).title)
        for (code in listOf("network", "signer")) {
            val w = RemoteEvent.words(RemoteEvent(error = code))
            assertEquals("No connection", w.title)
            assertEquals("The event will load when you are back online.", w.text)
        }
        assertEquals("The event could not be read just now.", RemoteEvent.words(RemoteEvent(error = "http")).title)
        assertEquals("The event could not be read just now.", RemoteEvent.words(RemoteEvent(error = "too_many")).title)
    }

    @Test fun anEventByLinkOfflineIsNoConnectionAndAskedAgainOnceBack() = runBlocking<Unit> {
        val asked = AtomicInteger()
        var answer: (() -> Response)? = null
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asked.incrementAndGet()
            val a = answer ?: throw IOException("no network in tests")
            a().newBuilder().request(chain.request()).build()
        }).build()
        fun status(code: Int, body: String) = { Response.Builder().request(okhttp3.Request.Builder().url("https://x.example/").build()).protocol(Protocol.HTTP_1_1).code(code).message("t").body(body.toResponseBody("application/json".toMediaType())).build() }
        val s = Session(Community.defaults("example.org"), MemoryStore(), LocalSigner.random(), http, scope, false, { 1_800_000_000L }, null, ZoneOffset.UTC)
        try {
            s.setOnline(false)
            val off = s.events.fetch("garden-day")
            assertEquals("network", off.error)
            assertTrue(off.unreachable)
            assertEquals(0, asked.get(), "offline: not asked at all")
            // back online, the belfry can't be reached: still no connection, and not kept (asked again next time)
            s.setOnline(true)
            assertEquals("network", s.events.fetch("garden-day").error)
            assertEquals(1, asked.get())
            // the belfry answers 404: only now is there no such event (and that answer is kept a minute)
            answer = status(404, """{"error":"not_found"}""")
            assertEquals("not_found", s.events.fetch("garden-day").error)
            assertEquals(2, asked.get())
            assertEquals("not_found", s.events.fetch("garden-day").error)
            assertEquals(2, asked.get())
            assertNotNull(s.events.remote.value["garden-day"])
        } finally {
            s.stop()
        }
    }
}
