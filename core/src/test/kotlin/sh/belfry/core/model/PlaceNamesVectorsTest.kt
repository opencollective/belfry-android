package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import kotlin.test.Test
import kotlin.test.assertEquals

/** vectors/placenames.json (iOS e380294, byte for byte): "Town square" for `general` while its name is a default, old or new. */
class PlaceNamesVectorsTest {
    private val v = Vectors.load("placenames.json")
    private fun cases(k: String) = (v[k] as JsonArray).map { it as JsonObject }
    private fun s(e: JsonElement?): String? = if (e == null || e is JsonNull) null else (e as JsonPrimitive).content

    @Test fun everyCase() {
        assertEquals((v["names"] as JsonObject).mapValues { s(it.value) }, PlaceNames.defaults.toMap<String, String?>())
        for (c in cases("display")) assertEquals(s(c["expected"]), PlaceNames.display(s(c["id"])!!, s(c["name"])!!), "display $c")
        for (c in cases("wire")) assertEquals(s(c["expected"]), PlaceNames.wire(s(c["id"])!!, s(c["name"])!!), "wire $c")
    }
}
