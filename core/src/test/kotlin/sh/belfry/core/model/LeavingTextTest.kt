package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LeavingTextTest {
    @Test
    fun whatIsLost() {
        assertNull(LeavingText.lost(0, 0))
        assertEquals("1 message is not sent yet and will be lost. Sign out anyway?", LeavingText.lost(1, 0))
        assertEquals("2 recordings are not posted yet and will be lost. Sign out anyway?", LeavingText.lost(0, 2))
        assertEquals("1 recording is not posted yet and will be lost. Sign out anyway?", LeavingText.lost(0, 1))
        assertEquals("3 messages and 1 recording are not sent yet and will be lost. Sign out anyway?", LeavingText.lost(3, 1))
    }
}
