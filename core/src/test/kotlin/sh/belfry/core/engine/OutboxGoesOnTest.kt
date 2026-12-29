package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The phone's storage is full just when something went out: the outbox goes on, and nothing goes out twice. */
class OutboxGoesOnTest : PrivateGroupSessions() {
    private fun said() = g.published.filter { it.kind == 9 }.map { it.content }
    private suspend fun quiet(s: Session) { delay(1_000); until("nothing else is on its way") { store.outbox().isEmpty() } }

    @Test fun fullWhileOneIsSent() = runBlocking<Unit> {
        val s = started(private = false)
        quiet(s)
        g.refuseEvent = { if (it.content == "one") store.full = true; null }
        s.postMessage(gid, "one")
        s.postMessage(gid, "two")
        until("one reached the relay") { said() == listOf("one") }
        delay(3_000)
        assertEquals(listOf("one", "two"), store.outbox().filter { it.kind == 9 }.map { it.content }, "kept until the phone can note that it went")
        assertEquals(Session.NOT_KEPT, store.outbox().first { it.content == "one" }.error)
        store.full = false
        until("noted") { store.outbox().isEmpty() }
        s.postMessage(gid, "three")
        until("the next one too") { "three" in said() && store.outbox().isEmpty() }
        assertEquals(listOf("one", "two", "three"), said(), "each once")
        s.settle()
        assertEquals(3, s.world.value.messages(gid).size)
    }

    /** Nothing at all can be written for a while, the outbox included. */
    @Test fun nothingCanBeWritten() = runBlocking<Unit> {
        val s = started(private = false)
        quiet(s)
        g.refuseEvent = { if (it.content == "one") { store.full = true; store.fullBox = true }; null }
        s.postMessage(gid, "one")
        until("it reached the relay") { "one" in said() }
        delay(3_000)
        store.full = false; store.fullBox = false
        until("noted") { store.outbox().isEmpty() }
        s.postMessage(gid, "two")
        until("the next one too") { "two" in said() && store.outbox().isEmpty() }
        assertEquals(listOf("one", "two"), said(), "each once")
    }
}
