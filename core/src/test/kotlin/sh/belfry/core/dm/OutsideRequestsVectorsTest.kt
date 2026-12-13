package sh.belfry.core.dm

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * vectors/outside-requests.json, the web's file byte for byte (open-belfry/chat 068f5a8; never edit it here; a new copy =
 * a new pinned sha256). Message requests for outside conversations (MSG-99): place, read, merge, decide, limits.
 */
class OutsideRequestsVectorsTest {
    private val v = Vectors.load("outside-requests.json")
    private val keys: Map<String, String> = v["keys"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }

    /** The vectors write people by name ("noor"): the same map by key. */
    private fun named(o: JsonElement?): JsonObject = JsonObject((o as? JsonObject ?: JsonObject(emptyMap())).mapKeys { keys[it.key] ?: it.key })

    private fun people(o: JsonElement?): Map<String, Outside.Entry> = Outside.readPeople(named(o))

    @Test fun pinned() {
        assertEquals(PINNED, sha256Hex(Vectors.file("outside-requests.json").readBytes()))
    }

    @Test fun place() {
        for (c in v["place"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content
            val got = Outside.placeOf(people(c["people"]), keys[c["key"]!!.jsonPrimitive.content]!!, c["at"]!!.jsonPrimitive.long, c["i_wrote"]!!.jsonPrimitive.boolean)
            assertEquals(c["place"]!!.jsonPrimitive.content, got.name.lowercase(), name)
        }
    }

    @Test fun read() {
        for (c in v["read"]!!.jsonArray.map { it.jsonObject }) {
            val stored = c["stored"]!!.let { s -> if (s is JsonObject) named(s) else s }
            assertEquals(people(c["people"]), Outside.readPeople(stored), c["name"]!!.jsonPrimitive.content)
        }
    }

    @Test fun merge() {
        for (c in v["merge"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(people(c["people"]), Outside.merge(people(c["a"]), people(c["b"])), c["name"]!!.jsonPrimitive.content)
        }
    }

    @Test fun decide() {
        for (c in v["decide"]!!.jsonArray.map { it.jsonObject }) {
            val s = Outside.State.entries.first { it.wire == c["s"]!!.jsonPrimitive.content }
            val got = Outside.decide(people(c["people"]), keys[c["key"]!!.jsonPrimitive.content]!!, s, c["now"]!!.jsonPrimitive.long, c["upto"]?.jsonPrimitive?.longOrNull)
            assertEquals(people(c["people_after"]), got, c["name"]!!.jsonPrimitive.content)
        }
    }

    @Test fun limits() {
        val max = v["limits"]!!.jsonObject["max_entries"]!!.jsonPrimitive.int
        assertEquals(max, Outside.MAX_ENTRIES)
        // over the cap: the oldest deleted go first, then the oldest accepted; blocked are never dropped
        fun k(i: Int) = i.toString(16).padStart(64, '0')
        val p = LinkedHashMap<String, Outside.Entry>()
        for (i in 0 until max) p[k(i)] = Outside.Entry(Outside.State.ACCEPTED, 1000L + i)
        p[k(5000)] = Outside.Entry(Outside.State.DELETED, 9000, 8999)
        p[k(5001)] = Outside.Entry(Outside.State.BLOCKED, 1)
        val out = Outside.prune(p) // two over: the deleted one first, then the oldest accepted
        assertEquals(max, out.size)
        assertTrue(k(5001) in out, "blocked kept")
        assertTrue(k(5000) !in out, "the deleted one went first, however new")
        assertTrue(k(0) !in out && k(1) in out, "then the oldest accepted")
    }

    // the round trip of what this device stores
    @Test fun storedAsRead() {
        val p = people(v["merge"]!!.jsonArray[2].jsonObject["people"])
        assertEquals(p, Outside.readPeople(Outside.peopleJson(p)))
    }

    companion object {
        const val PINNED = "8869036de883044745720f2dae86d7ff476052d699d6dce27c071fd497ac7941"
    }
}
