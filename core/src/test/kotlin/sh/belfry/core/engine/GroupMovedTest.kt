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
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import sh.belfry.core.FakeRelay
import sh.belfry.core.crypto.Keys
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncFormatState
import sh.belfry.core.enc.EncWrite
import sh.belfry.core.model.MessageButton
import sh.belfry.core.net.Community
import sh.belfry.core.net.RelayInfo
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.store.MemoryStore
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace
import java.io.IOException
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A group becomes private, or someone is taken out of it, while a message is on its way out: its files go up, the signer signs, and
 * only then does it leave. Nothing decided before that may still hold (the lead and belfry-ios, 2026-12-23). A whole session on fake
 * relays: me, Bob and Carol, one phone each.
 */
class GroupMovedTest : PrivateGroupSessions() {
    @Test fun privateWhileTheSignerSigns() = runBlocking<Unit> {
        val s = started(private = false)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == 9 && done.compareAndSet(false, true)) arrives(meta(true, now())) }
        val photo = "the words of a photo, in clear".toByteArray()
        s.postMessage(gid, "For the group only", listOf(NewAttachment("a.jpg", "image/jpeg", photo)))
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertTrue(done.get(), "it had been decided in clear")
        assertEquals(emptyList(), inClear(), "never in clear")
        assertTrue(g.published.indexOfFirst { it.kind == Enc.KEY } in 0 until g.published.indexOfFirst { it.kind == Enc.MSG }, "its key first")
        // the file went up again, encrypted, and the message names that one
        assertEquals(2, uploads.size)
        assertFalse(uploads[1].contentEquals(photo))
        val said = store.allEvents().single { it.kind == 9 && it.content.startsWith("For the group only") }
        assertTrue(said.content.endsWith("/2"), said.content)
        assertTrue(assertNotNull(said.tags.singleOrNull { it[0] == "imeta" }).any { it.startsWith("decryption-key ") })
        s.settle()
        assertEquals(1, s.world.value.messages(gid).size, "shown once")
    }

    /** A guest's session decides on the same log: held, for a guest has no way to write in a private group. */
    @Test fun privateWhileAGuestsSignerSigns() = runBlocking<Unit> {
        val s = started(private = false, guest = GuestInfo("general", saved = true))
        s.postMessage(gid, "while it was open")
        until("out, readable: the group is open") { inClear().size == 1 }
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == 9 && done.compareAndSet(false, true)) arrives(meta(true, now())) }
        s.postMessage(gid, "For the group only")
        until("held") { store.outbox().singleOrNull()?.error == "held: enc3:GUEST" }
        assertTrue(done.get(), "it had been decided in clear")
        // a file is held before it goes up
        s.postMessage(gid, "A photo", listOf(NewAttachment("a.jpg", "image/jpeg", "a photo".toByteArray())))
        delay(1_500)
        assertEquals(1, inClear().size)
        assertEquals(0, uploads.size)
    }

    @Test fun privateWhileAFileGoesUp() = runBlocking<Unit> {
        val s = started(private = false)
        onUpload = { onUpload = null; runBlocking { arrives(meta(true, now())) } }
        s.postMessage(gid, "Two photos", listOf(NewAttachment("a.jpg", "image/jpeg", "first photo".toByteArray()), NewAttachment("b.jpg", "image/jpeg", "second photo".toByteArray())))
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(emptyList(), inClear())
        assertFalse(9 in asked, "nobody was asked to sign it in clear")
        assertEquals(listOf("first photo"), uploads.map { String(it) }.filter { it.endsWith("photo") }, "the second never went up in clear")
        assertEquals(3, uploads.size)
    }

    /** Someone taken out while the signer signs gets no key to what is sent after. */
    @Test fun takenOutWhileTheSignerSigns() = runBlocking<Unit> {
        val s = started(private = true)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == Enc.MSG && done.compareAndSet(false, true)) arrives(members(now(), account, bob)) }
        s.postMessage(gid, "Without Carol")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertTrue(done.get())
        val msg = g.published.single { it.kind == Enc.MSG }
        val key = Enc.one(msg, "d")!!
        assertEquals(setOf(phone.pubkey, bobPhone.pubkey), s.enc3Groups!!.entriesOf(gid, key).toSet(), "who can open it")
        assertEquals(emptyList(), inClear())
    }

    @Test fun aPressIsNotSentInClear() = runBlocking<Unit> {
        val s = started(private = false)
        arrives(bob.signNow(EventTemplate(9, "Shall we?", listOf(listOf("h", gid)), now())))
        until("Bob's message") { s.world.value.messages(gid).isNotEmpty() }
        onSign = { t -> if (t.kind == 1985) arrives(meta(true, now())) }
        val x = runCatching { s.pressButton(gid, s.world.value.messages(gid).single(), MessageButton("yes", "Yes", "primary", "")) }.exceptionOrNull()
        assertEquals("not_sent", assertIs<ActionException>(x).code)
        assertEquals(emptyList(), inClear())
    }

    @Test fun typingIsNotSentInClear() = runBlocking<Unit> {
        val s = started(private = false)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        onSign = { t -> if (t.kind == Typing.KIND) { arrives(meta(true, now())); done.set(true) } }
        s.typed(TypingPlace(group = gid), "Hel")
        until("the signer was asked") { done.get() }
        delay(500)
        assertEquals(emptyList(), inClear())
    }

    /** A write is decided on the log as it is, not on the world the screens drew last (drawn again some 100 ms later). */
    @Test fun decidedOnTheLog() = runBlocking<Unit> {
        val s = started(private = false)
        assertIs<EncWrite.Clear>(s.encWriteGroup(gid, 9))
        for (i in 1..20) {
            val private = i % 2 == 1
            s.arrivedForTests(listOf(bob.signNow(EventTemplate(0, """{"name":"Bob $i"}""", emptyList(), t0 + i)))) // the world is drawn now, and not again for a while
            val now = meta(private, t0 + i)
            g.stored.removeAll { it.kind == 39000 }; g.stored.add(now) // (the relay says the same when it is asked)
            s.arrivedForTests(listOf(now))
            val w = s.encWriteGroup(gid, 9)
            assertEquals(!private, w is EncWrite.Clear, "$i: $w")
        }
    }
}
