package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.nostr.s
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** vectors/way-in.json (belfry-ios af85497): what the app shows after each answer of the new way in. */
class WayInVectorsTest {
    private val v = Vectors.load("way-in.json")
    private val domain = v.s("domain")!!

    @Test fun cases() {
        val cases = (v["cases"] as JsonArray).map { it as JsonObject }
        assertTrue(cases.size >= 41)
        for (c in cases) {
            val name = c.s("name")
            val o = WayIn.next(c.s("call")!!, c["status"]!!.jsonPrimitive.content.toInt(), c["body"] as? JsonObject, domain)
            assertEquals(c.s("screen")!!.uppercase(), o.screen.name, name)
            assertEquals(c.s("message"), o.message, "$name: message")
            assertEquals((c["clears_code"] as? JsonPrimitive)?.booleanOrNull ?: false, o.clearsCode, "$name: clears_code")
            if (c.containsKey("suggestions")) assertEquals((c["suggestions"] as JsonArray).map { it.jsonPrimitive.content }, o.suggestions, "$name: suggestions")
            if (c.containsKey("proof")) assertEquals(c.s("proof"), o.proof, "$name: proof")
            if (c.containsKey("nip05")) assertEquals(c["nip05"].takeIf { it !is JsonNull }?.jsonPrimitive?.content, o.nip05, "$name: nip05")
            if (c.containsKey("pending")) assertEquals((c["pending"] as JsonObject).mapValues { it.value.jsonPrimitive.content }, o.pending, "$name: pending")
        }
    }

    @Test fun aPeekSaysOnlyTheState() {
        fun o(s: String) = sh.belfry.core.nostr.parseJsonOrNull(s) as? JsonObject
        assertEquals(WayIn.Peek.WAITING, WayIn.peek(200, o("""{"state":"pending","name":"Lina"}""")))
        assertEquals(WayIn.Peek.IN, WayIn.peek(200, o("""{"state":"approved","ready":true}""")))
        assertEquals(WayIn.Peek.IN, WayIn.peek(200, o("""{"state":"approved","ready":false}""")))
        assertEquals(WayIn.Peek.DECLINED, WayIn.peek(200, o("""{"state":"declined"}""")))
        assertEquals(WayIn.Peek.NONE, WayIn.peek(200, o("""{"state":"none"}""")))
        for ((s, b) in listOf(200 to null, 404 to null, 503 to o("""{"error":"relay"}"""), 200 to o("""{"state":"archived"}"""))) assertEquals(null, WayIn.peek(s, b))
        val c = sh.belfry.core.net.Community.parse("belfry.sh", o("""{"apply_peek":true}""")!!)
        assertTrue(c.applyPeek && sh.belfry.core.net.Community.fromJsonString(c.toJsonString())!!.applyPeek)
        for (d in listOf("""{"name":"x"}""", """{"apply_peek":"true"}""", """{"apply_peek":false}""")) assertEquals(false, sh.belfry.core.net.Community.parse("belfry.sh", o(d)!!).applyPeek, d)
    }

    @Test fun usernameLines() {
        for (c in (v["username_check"] as JsonArray).map { it as JsonObject }) {
            assertEquals(c.s("line"), WayIn.usernameLine(c["body"] as JsonObject, domain), c.s("name"))
            if (c.containsKey("offers")) assertEquals((c["offers"] as JsonArray).map { it.jsonPrimitive.content }, WayIn.usernameOffers(c["body"] as JsonObject), "${c.s("name")}: offers")
        }
    }
}
