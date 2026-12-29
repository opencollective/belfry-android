package sh.belfry.core.outbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import kotlin.test.Test
import kotlin.test.assertEquals

/** vectors/rebase.json (shared with iOS and the web): what is replaced whole is written on the newest copy. */
class RebaseVectorsTest {
    private val v = Vectors.load("rebase.json")
    private fun cases(k: String) = (v[k] as JsonArray).map { it as JsonObject }
    private fun text(c: JsonObject, k: String): String? = c[k]?.takeIf { it !is JsonNull }?.toString()
    private fun fills(c: JsonObject) = (c["fills"] as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()

    @Test fun merge() {
        for (c in cases("merge")) assertEquals(c["expected"], Rebase.fields(Rebase.content(text(c, "base"), text(c, "new")!!, text(c, "current"), fills(c))), c.s("name"))
    }

    @Test fun chain() {
        for (c in cases("chain")) {
            var there = text(c, "current")
            // (base, new) of what was refused at its turn
            var refused = emptyList<Pair<JsonObject, JsonObject>>()
            for (x in (c["changes"] as JsonArray).map { it as JsonObject }) {
                val base = Rebase.fields(text(x, "base")); val new = Rebase.fields(text(x, "new"))
                if ((x["refused"] as? JsonPrimitive)?.content == "true") { refused = refused + (base to new); continue }
                there = Rebase.content(base.toString(), new.toString(), there, fills(x))
                refused = refused.mapNotNull { (b, n) -> Rebase.left(b, n, base, new, fills(x))?.let { b to it } }
            }
            for ((b, n) in refused) there = Rebase.content(b.toString(), n.toString(), there)
            assertEquals(c["expected"], Rebase.fields(there), c.s("name"))
        }
    }

    @Test fun date() {
        for (c in cases("date")) assertEquals(c["expected"].long(), Rebase.date(c["change"].long()!!, c["current"].long(), c["now"].long()!!), c.s("name"))
    }

    @Test fun left() {
        for (c in cases("left")) {
            val o = c["older"].obj()!!; val n = c["newer"].obj()!!
            assertEquals(c["expected"].obj(), Rebase.left(Rebase.fields(text(o, "base")), o["new"].obj()!!, Rebase.fields(text(n, "base")), n["new"].obj()!!), c.s("name"))
        }
    }

    @Test fun keptInTheStore() {
        val i = OutboxItem("local-1", Target.GROUPS, 30078, "{}", listOf(listOf("d", "belfry:web:garden")), 5, base = "{\"on\":true}", fills = listOf("slug"), authors = listOf("a"))
        assertEquals(i, OutboxItem.fromJson(i.toJson()))
    }
}
