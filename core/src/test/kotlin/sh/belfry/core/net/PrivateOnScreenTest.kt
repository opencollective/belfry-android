package sh.belfry.core.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/** MSG-105 (the lead, 2026-12-14): 10 s of quiet while a private conversation is on screen, 25 s elsewhere. */
class PrivateOnScreenTest {
    @Test fun tenSecondsWhileAnyPrivateScreenIsOpen() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val c = Connections(scope)
            assertEquals(Connections.QUIET_MS, c.quietMs)
            val a = c.privateOnScreen()
            val b = c.privateOnScreen() // Notes over a DM: two screens
            assertEquals(Connections.QUIET_PRIVATE_MS, c.quietMs)
            a(); a() // the same screen gone twice counts once
            assertEquals(Connections.QUIET_PRIVATE_MS, c.quietMs, "one still open")
            b()
            assertEquals(Connections.QUIET_MS, c.quietMs)
        } finally {
            scope.cancel()
        }
    }
}
