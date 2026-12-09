package sh.belfry.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The person asking's side of their request's thread (docs/join-requests.md §2, §4; the web's direct.ts at chat 14e6efc). */
class WayInThreadTest {
    private fun o(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun thePendingStatusCarriesTheThreadNamesOnly() {
        val out = WayIn.next("apply/status", 200, o("""{"state":"pending","name":"Lina","thread":{"id":"abc","comments":[
            {"id":"c1","name":"Ana Silva","text":"Could you fix the kiln?","at":1796800000,"mine":false},
            {"id":"c2","name":"","text":"Yes!","at":1796800100,"mine":true,"edited_at":1796800200},
            {"id":"c3"},{"text":"no id"}],
            "reactions":[{"emoji":"👍","count":2},{"emoji":"☕","count":0},{"emoji":"🎉","count":1}]}}"""), "belfry.example")
        assertEquals(WayIn.Screen.PENDING, out.screen)
        val t = out.thread!!
        assertEquals(listOf("Ana Silva", WayIn.SOMEBODY), t.comments.map { it.name })
        assertTrue(t.comments[1].mine)
        assertEquals(1796800200L, t.comments[1].editedAt)
        assertEquals(listOf("👍" to 2, "🎉" to 1), t.reactions)
    }

    @Test fun noThreadIsNoThread() {
        val out = WayIn.next("apply/status", 200, o("""{"state":"pending","name":"Lina"}"""), "belfry.example")
        assertNull(out.thread)
        assertEquals("Lina", out.pending!!["name"])
    }

    @Test fun aRefusedPostAfterTheCodeSendsTheFormAgainWithItsProof() {
        val out = WayIn.next("apply/verify", 503, o("""{"error":"relay","proof":"p-123"}"""), "belfry.example")
        assertEquals(WayIn.Screen.AGAIN_WITH_PROOF, out.screen)
        assertEquals("p-123", out.proof)
        // without a proof: the old words; never on another call
        assertEquals(WayIn.Screen.STAY, WayIn.next("apply/verify", 503, o("""{"error":"signer"}"""), "belfry.example").screen)
        assertEquals(WayIn.Screen.STAY, WayIn.next("login/verify", 503, o("""{"error":"relay","proof":"p"}"""), "belfry.example").screen)
    }

    @Test fun theWords() {
        assertEquals("Replies", WayIn.replies(0))
        assertEquals("1 reply", WayIn.replies(1))
        assertEquals("3 replies", WayIn.replies(3))
        assertEquals("Your request has been answered: replies are closed.", WayIn.commentRefusal(409, o("""{"error":"decided"}""")))
        assertEquals("Too many replies for now. Try again in a while.", WayIn.commentRefusal(429, o("""{"error":"too_many"}""")))
        assertEquals("No connection. Try again.", WayIn.commentRefusal(0, null))
        assertEquals(WayIn.NOT_SENT, WayIn.commentRefusal(500, null))
        assertEquals("Yes", WayIn.commentOf(o("""{"id":"x","text":"Yes","at":5}"""))!!.text)
    }
}
