package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.EventTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `private` in a group's metadata is what makes it encrypted: not what its id looks like, nor `closed` beside it. */
abstract class PrivateByItsWord : PrivateGroupSessions() {
    override val privateSays = listOf(listOf("private"))

    @Test fun writtenEncryptedFilesToo() = runBlocking<Unit> {
        val s = started(private = true)
        assertTrue(s.privateNow(gid))
        val photo = "the words of a photo, in clear".toByteArray()
        s.postMessage(gid, "For us only", listOf(NewAttachment("a.jpg", "image/jpeg", photo)))
        until("out, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(emptyList(), inClear())
        assertFalse(uploads.single().contentEquals(photo))
        assertEquals(1, s.world.value.messages(gid).size, "and shown")
    }

    @Test fun itsKeysAndMessagesAreAskedForAndNothingInClearCounts() = runBlocking<Unit> {
        val s = started(private = true)
        until("asked for") { g.reqTexts.any { "8572" in it && "\"#h\":[\"$gid\"]" in it } }
        s.postMessage(gid, "the first")
        until("out") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        arrives(bob.signNow(EventTemplate(9, "in clear", listOf(listOf("h", gid)), now() + 1)))
        s.settle()
        assertEquals(listOf("the first"), s.world.value.messages(gid).map { it.text })
    }

    /** The world is drawn again between the start and the connection, as often happens: the group is still asked for live. */
    @Test fun drawnBeforeTheConnection() = runBlocking<Unit> {
        val s = session(private = true)
        s.refreshRelayKey(true)
        s.start()
        s.settle()
        until("signed in") { g.authedAs != null }
        until("asked for live") { g.reqTexts.any { !it.startsWith("[\"REQ\",\"q") && "8572" in it && "\"#h\":[\"$gid\"]" in it } }
    }

    @Test fun oneThatBecomesPrivateIsEncryptedFromThenOn() = runBlocking<Unit> {
        val s = started(private = false)
        s.postMessage(gid, "one")
        until("one") { inClear().size == 1 }
        arrives(meta(true, now()))
        s.postMessage(gid, "two")
        until("two, encrypted") { g.published.any { it.kind == Enc.MSG } && store.outbox().isEmpty() }
        assertEquals(1, inClear().size)
    }
}

/** An application's thread and a hosts' group go under their own keys, which this app doesn't write with: nothing leaves, encrypted for the group or readable. */
class PrivateApplicationTest : PrivateGroupSessions() {
    override val gid = "pod-apply-abcd1234"
    override val privateSays = listOf(listOf("private"))
    @Test fun nothingIsWrittenThere() = runBlocking<Unit> {
        store.putOutbox(sh.belfry.core.outbox.OutboxItem("local-a", sh.belfry.core.outbox.Target.GROUPS, 9, "an answer", listOf(listOf("h", gid)), now()))
        val s = session(private = true)
        s.start()
        until("refused") { store.outbox().singleOrNull()?.status == sh.belfry.core.outbox.OutboxStatus.FAILED }
        assertTrue(runCatching { s.postMessage(gid, "another") }.exceptionOrNull() is ActionException)
        assertTrue(g.published.none { it.kind == 9 || it.kind == Enc.KEY || it.kind == Enc.MSG })
    }
}

class PrivateChannelTest : PrivateByItsWord() { override val gid = "roof-12" }
class PrivateEventGroupTest : PrivateByItsWord() { override val gid = "ev-dinner-1" }
class PrivatePodNotClosedTest : PrivateByItsWord() { override val gid = "pod-garden-00" }
