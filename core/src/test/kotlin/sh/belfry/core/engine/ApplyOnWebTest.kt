package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import sh.belfry.core.model.Actions
import sh.belfry.core.model.AppGroupWords
import sh.belfry.core.model.ApplyOnWeb
import sh.belfry.core.model.Ticket
import sh.belfry.core.net.Community
import sh.belfry.core.net.EventsApi
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.MemoryStore
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/event-applications.md, the lead and Xavier 2026-12-23: on a belfry with application threads people apply on the web; no 9021
 * (its answer readable by the event's whole group) and no `request` leaves this app. And nothing is written in an application's or
 * hosts' group with an ordinary private group's key.
 */
class ApplyOnWebTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val called = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain -> called.add(chain.request().url.encodedPath); throw IOException("no network in tests") }).build()
    private val sessions = ArrayList<Session>()

    @AfterTest fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private fun t(closed: Boolean = false, prompt: String = "", implicit: Boolean = false) =
        Ticket("2027-abc123:t", "t", "Dinner", closed = closed, prompt = prompt, implicit = implicit)

    @Test fun theRule() {
        val on = ApplyOnWeb.THREAD
        fun web(apps: String?, t: Ticket, applies: Boolean = false, q: Boolean? = null) = ApplyOnWeb.needed(apps, t, applies, q)
        assertTrue(web(on, t(closed = true)), "an application")
        assertTrue(web(on, t(prompt = "Any allergies?"), q = false), "the ticket asks")
        assertTrue(web(on, t(), q = true), "the event asks everyone")
        assertTrue(web(on, t()), "nothing read yet: the web, never the old way")
        assertTrue(web(on, t(), applies = true, q = false), "the waitlist and a price asked for are applications too")
        assertFalse(web(on, t(), q = false), "asks nothing: as before")
        assertFalse(web(on, t(implicit = true)), "a plain RSVP carries no answer")
        assertTrue(web(on, t(implicit = true), q = true))
        assertTrue(web(null, t(closed = true)), "which belfry this is isn't known yet")
        assertFalse(web(ApplyOnWeb.NONE, t(closed = true, prompt = "Why?"), applies = true, q = true), "join requests stay where they are the way")
    }

    @Test fun whatTheBelfrySays() {
        fun apps(doc: String) = Community.parse("example.org", doc).eventApplications
        assertEquals(ApplyOnWeb.THREAD, apps("""{"belfry":1,"event_applications":"thread"}"""))
        assertEquals(ApplyOnWeb.THREAD, apps("""{"belfry":1,"event_applications":"something newer"}"""))
        assertEquals(ApplyOnWeb.NONE, apps("""{"belfry":1}"""))
        assertNull(Community.defaults("example.org").eventApplications, "not read")
        val c = Community.parse("example.org", """{"belfry":1,"event_applications":"thread"}""")
        assertEquals(c.eventApplications, Community.fromJsonString(c.toJson().toString())!!.eventApplications)
        fun asks(q: String) = EventsApi.asks(parseJsonOrNull(q))
        assertFalse(EventsApi.asks(null)); assertFalse(EventsApi.asks(JsonNull)); assertFalse(asks("""{"fields":[]}""")); assertFalse(asks("[]"))
        assertTrue(asks("""{"fields":[{"id":"abcd","label":"Diet?"}]}""")); assertTrue(asks("""{"form":"x"}"""))
    }

    private fun session(apps: String?): Pair<Session, MemoryStore> {
        val me = LocalSigner.random()
        val host = LocalSigner.random()
        val d = "2027-abc123"
        val at = 1_800_000_000L
        val store = MemoryStore()
        store.addEvents(listOf(
            host.signNow(EventTemplate(9007, "", listOf(listOf("h", "ev-$d")), at)),
            host.signNow(EventTemplate(31923, "", listOf(listOf("d", d), listOf("title", "Garden day"), listOf("start", (at + 86_400).toString()), listOf("h", "ev-$d"), listOf("visibility", "members")), at)),
        ))
        val c = Community.defaults("example.org").copy(groupsRelay = "ws://localhost:9", mainRelay = "ws://localhost:9", eventApplications = apps)
        val s = Session(c, store, me, http, scope, false, { at }, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }
        s.rebuildNow()
        return s to store
    }

    @Test fun noOldApplicationLeaves() = runBlocking<Unit> {
        for (apps in listOf(ApplyOnWeb.THREAD, null)) {
            val (s, store) = session(apps)
            val e = s.world.value.calendar.single()
            for (ticket in listOf(t(closed = true, prompt = "Why do you want to come?"), t(closed = true), t())) for (waitlist in listOf(true, false)) {
                val x = runCatching { s.events.apply(e, ticket, "I am allergic to nuts", waitlist) }.exceptionOrNull()
                assertEquals("apply_on_web", (x as? ActionException)?.code, "$apps $ticket")
            }
            assertEquals("apply_on_web", (runCatching { s.events.takeTicket(e, t(prompt = "Diet?")) }.exceptionOrNull() as? ActionException)?.code)
            assertTrue(store.outbox().none { it.kind == 9021 }, "no 9021")
            assertTrue(called.none { it.endsWith("/apply") }, "no request: $called")
        }
        // the old way stays where the belfry says nothing of threads
        val (s, store) = session(ApplyOnWeb.NONE)
        s.events.apply(s.world.value.calendar.single(), t(closed = true, prompt = "Why?"), "I like gardens", false)
        assertEquals("I like gardens", store.outbox().single { it.kind == 9021 }.content)
    }

    @Test fun nothingIsWrittenInAnApplicationsGroup() = runBlocking<Unit> {
        val (s, store) = session(ApplyOnWeb.THREAD)
        for (id in listOf("pod-apply-abcd2345", "pod-hosts-abcd2345")) {
            val x = runCatching { s.send(Actions.postMessage(id, "Hello")) }.exceptionOrNull()
            assertEquals("answer_on_web", (x as? ActionException)?.code, id)
            // one an older build queued never leaves either
            val d = Actions.postMessage(id, "Queued before the update")
            store.putOutbox(OutboxItem("old-$id", Target.GROUPS, d.kind, d.content, d.tags, 1_800_000_000))
            val out = s.sendOneForTests(store.getOutbox("old-$id")!!)
            assertEquals("invalid: " + AppGroupWords.ANSWER_ON_WEB, (out as sh.belfry.core.outbox.SendOutcome.Error).message)
        }
        assertTrue(store.outbox().none { it.content == "Hello" })
    }
}
