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

    @Test fun again() {
        fun yes(c: JsonObject, k: String) = (c[k] as? JsonPrimitive)?.content == "true"
        for (c in cases("again")) {
            val base = Rebase.fields(text(c, "base")); val sent = c["sent"].obj()!!; val a = c["answer"].obj()
            val got = Rebase.next(base, c["mine"].obj()!!, Rebase.fields(text(c, "on")), sent.s("id")!!, sent["at"].long()!!,
                a?.let { Rebase.Copy(it.s("id")!!, it["at"].long()!!, it["content"].obj()!!) }, ok = yes(c, "ok"), later = yes(c, "later"), given = yes(c, "given"), own = yes(c, "own"))
            val (next, left) = when (got) {
                Rebase.Next.Out -> "out" to null
                Rebase.Next.First -> "first" to null
                is Rebase.Next.On -> "on" to got.left
                is Rebase.Next.NotSent -> "not sent" to got.left
            }
            assertEquals(c.s("next"), next, c.s("name"))
            c["write"].obj()?.let { assertEquals(it, Rebase.merge(base, left!!, a!!["content"].obj()!!), c.s("name")) }
        }
    }

    @Test fun tags() {
        fun list(c: JsonObject, k: String) = (c[k] as JsonArray).map { t -> (t as JsonArray).map { (it as JsonPrimitive).content } }
        for (c in cases("tags")) assertEquals(list(c, "expected"), Rebase.tags(list(c, "mine"), list(c, "current")), c.s("name"))
    }

    @Test fun keptInTheStore() {
        val i = OutboxItem("local-1", Target.GROUPS, 30078, "{}", listOf(listOf("d", "belfry:web:garden")), 5, base = "{\"on\":true}", fills = listOf("slug"), authors = listOf("a"))
        assertEquals(i, OutboxItem.fromJson(i.toJson()))
    }
}
