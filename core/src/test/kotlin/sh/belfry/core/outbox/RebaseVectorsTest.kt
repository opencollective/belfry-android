package sh.belfry.core.outbox

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.s
import kotlin.test.Test
import kotlin.test.assertEquals

/** What is replaced whole is written on the newest copy: vectors/save.json (the web's rule), and the dates and tags of vectors/rebase.json (the rest of that file is iOS's). */
class RebaseVectorsTest {
    private val v = Vectors.load("rebase.json")
    private fun cases(k: String, of: JsonObject = v) = (of[k] as JsonArray).map { it as JsonObject }
    private fun text(c: JsonObject, k: String): String? = c[k]?.takeIf { it !is JsonNull }?.toString()
    private fun fills(c: JsonObject) = (c["fills"] as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()

    @Test fun save() {
        for (c in cases("save", Vectors.load("save.json"))) {
            val got = Rebase.content(text(c, "base"), text(c, "new")!!, text(c, "current"), fills(c), anyway = (c["anyway"] as? JsonPrimitive)?.content == "true")
            assertEquals(text(c, "expected")?.let(Rebase::fields), got?.let(Rebase::fields), c.s("name"))
        }
    }

    @Test fun date() {
        for (c in cases("date")) assertEquals(c["expected"].long(), Rebase.date(c["change"].long()!!, c["current"].long(), c["now"].long()!!), c.s("name"))
    }

    @Test fun tags() {
        fun of(c: JsonObject, k: String) = (c[k] as JsonArray).map { t -> (t as JsonArray).map { (it as JsonPrimitive).content } }
        for (c in cases("tags")) assertEquals(of(c, "expected"), Rebase.tags(of(c, "mine"), of(c, "current")), c.s("name"))
    }

    /** Only I write my pins and nobody is asked: what I pinned is added, what I took away goes, what another phone pinned stays. */
    @Test fun pins() {
        assertEquals(listOf("b", "x", "c"), Rebase.pins(listOf("a", "b"), listOf("b", "c"), listOf("a", "b", "x")))
        assertEquals(listOf("b", "a"), Rebase.pins(listOf("a", "b"), listOf("b", "a"), listOf("a", "b")), "moved")
        assertEquals(listOf("a", "b", "c"), Rebase.pins(emptyList(), listOf("c"), listOf("a", "b")), "a phone that knew of none")
    }

    /** On top of a refused one: one change, from what was there before it; a field only one of them is about stays. */
    @Test fun joined() {
        fun item(base: String, content: String) = OutboxItem("x", Target.MAIN, 0, content, emptyList(), 5, base = base)
        val j = Rebase.joined(item("""{"name":"A","picture":"p"}""", """{"name":"B","picture":"q"}"""), item("""{"name":"B","about":"x"}""", """{"name":"C","about":"x"}"""))
        assertEquals(Rebase.fields("""{"name":"C","about":"x","picture":"q"}"""), Rebase.fields(j.content))
        assertEquals(Rebase.fields("""{"name":"A","about":"x","picture":"p"}"""), Rebase.fields(j.base))
    }

    @Test fun keptInTheStore() {
        val i = OutboxItem("local-1", Target.GROUPS, 30078, "{}", listOf(listOf("d", "belfry:web:garden")), 5, base = "{\"on\":true}", fills = listOf("slug"), authors = listOf("a"), anyway = true)
        assertEquals(i, OutboxItem.fromJson(i.toJson()))
    }
}
