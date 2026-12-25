package sh.belfry.core.engine

import sh.belfry.core.net.RelayState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** SPEC 19.99: a sign-in that keeps coming to nothing reads "Connecting…", also while a socket is open. */
class StatusTest {
    @Test fun aFailingSignInReadsConnecting() {
        val up = Status(groups = RelayState.UP, main = RelayState.UP, access = AccessState.IN)
        assertEquals(null, up.banner)
        val failing = up.copy(main = RelayState.AUTH, signInFailing = true)
        assertFalse(failing.connected)
        assertEquals("Connecting…", failing.banner)
        assertEquals("Connecting… · 2 waiting to be sent", failing.copy(queued = 2).banner)
    }
}
