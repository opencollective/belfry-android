package sh.belfry.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** PR #2 review (the lead's 2b): the chunked live subscription's EOSE and CLOSED rules. */
class LiveChunksTest {
    private val ids = listOf("main", "main-2")

    @Test fun answeredOnlyWhenEveryChunkHasItsEose() {
        val c = LiveChunks()
        assertEquals(0, c.start(ids))
        assertNull(c.eose("main", authed = true), "one chunk is not the answer")
        assertNull(c.eose("main", authed = true), "nor the same one twice")
        assertEquals(true, c.eose("main-2", authed = true))
        assertNull(c.eose("other", authed = true), "not a live chunk")
    }

    @Test fun marksMoveOnlyWhenEveryChunkAnsweredAfterAuth() {
        val c = LiveChunks()
        c.start(ids)
        // both answered before NIP-42 (the public part only): answered, not whole
        assertNull(c.eose("main", authed = false))
        assertEquals(false, c.eose("main-2", authed = false))
        // the relay is sent every chunk again after AUTH: the first one's EOSE alone moves nothing
        assertNull(c.eose("main", authed = true), "one chunk after AUTH is not the whole view")
        assertEquals(true, c.eose("main-2", authed = true))
        // mixed: one before AUTH, one after: not whole; the next whole round is
        assertNull(c.eose("main", authed = false))
        assertEquals(false, c.eose("main-2", authed = true))
        assertNull(c.eose("main-2", authed = true))
        assertEquals(true, c.eose("main", authed = true))
    }

    @Test fun aClosedChunkIsAskedAgainAlone() {
        val c = LiveChunks()
        c.start(ids)
        assertNull(c.eose("main", authed = true))
        // main-2 CLOSED: only it is asked again (index 1), main's answer stands
        assertEquals(1, c.reopening("main-2", parts = 2))
        assertEquals(true, c.eose("main-2", authed = true))
        // the chunks changed meanwhile (3 now): everything again
        assertNull(c.reopening("main-2", parts = 3))
        assertNull(c.reopening("main-9", parts = 2))
        // a new round forgets the old answers; start says how many chunks there were (to CLOSE the extra ones)
        assertNull(c.eose("main", authed = true))
        assertEquals(2, c.start(listOf("main")))
        assertNull(c.eose("main-2", authed = true), "no longer a chunk")
        assertEquals(true, c.eose("main", authed = true))
    }
}
