package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import sh.belfry.core.FakeRelay
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.outbox.MailConfirm
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.store.Store
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** UI-66 / UI-69: Try again publishes the SAME event (never signed anew); an e-mail the belfry didn't confirm, the same. */
class SendFailuresTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val host = chain.request().url.host
        if (host != "localhost" && host != "127.0.0.1" && host != "::1" && host != "[::1]") throw IOException("no network in tests")
        chain.proceed(chain.request())
    }).build()
    private val fakes = ArrayList<FakeRelay>()
    private val sessions = ArrayList<Session>()

    private fun fake(): FakeRelay = FakeRelay(false).also { it.expect(6); fakes.add(it) }
    private fun community(g: FakeRelay, m: FakeRelay): Community =
        Community.defaults("example.org").copy(groupsRelay = g.url, mainRelay = m.url, blossom = "http://localhost:9")
    private fun session(c: Community, store: Store, signer: LocalSigner, clock: () -> Long): Session =
        Session(c, store, signer, http, scope, false, clock, null, ZoneOffset.UTC).formatKnownForTests().also { sessions.add(it) }

    @AfterTest
    fun tearDown() {
        sessions.forEach { it.stop() }
        scope.cancel()
        fakes.forEach { try { it.server.shutdown() } catch (e: Exception) { /* sockets still open */ } }
    }

    private suspend fun until(what: String, timeoutMs: Long = 10_000, cond: suspend () -> Boolean) {
        val ok = withTimeoutOrNull(timeoutMs) { while (!cond()) delay(20); true }
        if (ok != true) fail("timed out waiting for: $what")
    }

    @Test
    fun tryAgainPublishesTheSameSignedEvent() = runBlocking<Unit> {
        val g = fake(); val m = fake()
        val store = MemoryStore()
        val refused = CopyOnWriteArrayList<Event>()
        g.refuseEvent = { e -> if (e.kind == 9 && e.content == "And the cord too") { refused.add(e); "blocked: not now" } else null }
        val s = session(community(g, m), store, LocalSigner.random()) { System.currentTimeMillis() / 1000 }
        s.start()
        s.send(sh.belfry.core.model.Actions.createGeneral("example.org"))
        until("general exists") { g.published.any { it.kind == 9002 } && store.outbox().isEmpty() }
        val id = s.postMessage("general", "And the cord too")
        until("refused") { store.outbox().singleOrNull()?.status == OutboxStatus.FAILED }
        val first = refused.single()
        // the event as signed is kept with the item
        assertEquals(first, store.outbox().single().signedOnce)
        val why = s.sendWhy(id, "test")
        assertNotNull(why)
        assertEquals("Not sent", why.title)
        assertTrue(why.rows.contains("Its words" to "blocked: not now"), why.rows.toString())
        assertFalse(why.details.contains("And the cord too"))
        // Try again: the very same event, same id and signature
        g.refuseEvent = null
        s.tryAgain(id)
        until("out") { g.published.any { it.kind == 9 && it.content == "And the cord too" } }
        val out = g.published.single { it.kind == 9 && it.content == "And the cord too" }
        assertEquals(first.id, out.id)
        assertEquals(first.sig, out.sig)
        until("gone from the outbox") { store.outbox().isEmpty() }
    }

    @Test
    fun anEmailTheBelfryDidNotConfirmGoesAgainAsTheSameEvents() = runBlocking<Unit> {
        val g = fake(); val m = FakeRelay(true).also { it.expect(6); fakes.add(it) }
        val bob = LocalSigner.random()
        val bridge = LocalSigner.random()
        val store = MemoryStore()
        store.set(Session.K_BRIDGE, bridge.pubkey)
        store.addEvents(listOf(bob.signNow(EventTemplate(0, "{\"name\":\"Bob\",\"nip05\":\"bob@example.org\"}", emptyList(), 1_700_000_000))))
        var now = System.currentTimeMillis() / 1000
        val belfry = MailBelfry(bob)
        val s = Session(belfry.at(community(g, m), m), store, bob, http, scope, false, { now }, null, ZoneOffset.UTC, testDevice = belfry.device, vault = MemoryVault())
            .formatKnownForTests(sh.belfry.core.enc.EncFormatState.DOC_3).also { sessions.add(it) }
        s.start()
        val conv = s.sendDm("m:lou@example.org", "Yes: 12 rakes", subject = "Rakes")
        until("the wraps are out") { m.published.filter { it.kind == sh.belfry.core.enc.Enc.MSG }.map { it.id }.toSet().size == 2 }
        val emailId = belfry.mail(m)!!.tag("email-id")!!
        until("waiting for the belfry") { s.dms.value.mailState(emailId, now) == MailConfirm.State.WAITING }
        val d = s.dms.value.thread(conv).first { it.mine }
        assertEquals("Sent to the belfry, waiting for its answer", s.dms.value.stateLine(d))
        // WAITING starts with the belfry's copy; mine may still wait for its OK, and only what went out goes again
        until("both copies accepted") { store.outbox().isEmpty() }
        // no answer within 2 minutes
        now += 121
        assertEquals(MailConfirm.State.UNCONFIRMED, s.dms.value.mailState(emailId, now))
        // (the fake relay records every EVENT, a socket's own resend too: count from here, compare ids)
        val firstIds = m.published.filter { it.kind == sh.belfry.core.enc.Enc.MSG }.map { it.id }.toSet()
        assertEquals(2, firstIds.size, "two wraps: Lou's way and mine")
        val before = m.published.size
        s.retryMail(emailId)
        until("published again") { m.published.drop(before).filter { it.kind == sh.belfry.core.enc.Enc.MSG }.map { it.id }.toSet() == firstIds }
        assertTrue(m.published.filter { it.kind == sh.belfry.core.enc.Enc.MSG }.all { it.id in firstIds }, "the same events, never new ones")
        until("waiting again") { s.dms.value.mailState(emailId, now) == MailConfirm.State.WAITING }
        assertEquals(2, s.dms.value.mailOut[emailId]?.tries)
        // Discard: only here
        now += 121
        s.discardMail(emailId)
        assertNull(s.dms.value.mailState(emailId, now))
        assertTrue(s.dms.value.thread(conv).none { it.mine })
    }
}
