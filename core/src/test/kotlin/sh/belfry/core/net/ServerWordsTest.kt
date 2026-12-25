package sh.belfry.core.net

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerWordsTest {
    private fun body(m: String) = buildJsonObject { put("error", JsonPrimitive("new_code")); put("message", JsonPrimitive(m)) }

    @Test fun aRefusalThisAppHasNoWordsFor() {
        assertEquals("The hall is closed on Mondays.", ServerWords.of(409, body("  The hall is closed\n on Mondays.\u0007 ")))
        assertEquals("abc", ServerWords.of(422, body("a\u202Eb\u200Bc")), "nothing that turns or hides text")
        assertEquals(300, ServerWords.of(400, body("x".repeat(900)))!!.length)
        assertNull(ServerWords.of(500, body("Traceback: /srv/belfry/app.py")), "never a server's own trouble")
        assertNull(ServerWords.of(0, body("x")))
        assertNull(ServerWords.of(404, body("  ")))
        assertNull(ServerWords.of(404, buildJsonObject { }))
    }
}
