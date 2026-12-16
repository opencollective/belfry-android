package sh.belfry.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * CH-103: vectors/dm-todos.json is open-belfry/chat bc6d58d's file, copied as is (never edit it here). Every section: the
 * 1:1 and group steps (after + header), the drops (kept or dropped only: the reasons are words), the silent copies.
 */
class ConvTodosTest {
    private val v = Vectors.load("dm-todos.json")

    private fun rumor(o: JsonObject): Event = Event.fromJson(o)!!
    private fun people(sec: String) = v[sec]!!.jsonObject["people"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun theFileIsTheWebsOwn() {
        assertEquals("2730084fba6f259e196f937aa3495f653ab063bcb6a21ce5390ef40b2841fec8", sha256Hex(Vectors.file("dm-todos.json").readBytes()), "copy the web's file as is")
        assertEquals(setOf("about", "keys", "one_to_one", "group", "drop", "silent"), v.keys)
    }

    private fun steps(sec: String) {
        val ps = people(sec)
        val seen = ArrayList<Event>()
        for (s in v[sec]!!.jsonObject["steps"]!!.jsonArray.map { it.jsonObject }) {
            val name = "$sec: " + s["name"]!!.jsonPrimitive.content
            val r = rumor(s["rumor"]!!.jsonObject)
            assertEquals(s["drop"] is JsonNull, ConvTodos.dropWhy(r, ps) == null, "$name: kept or dropped")
            seen += r
            val todos = ConvTodos.of(seen, ps)
            val target = if (r.kind == ConvTodos.TODO) r.id else r.tag("e")!!
            val t = todos.firstOrNull { it.id == target }
            val after = s["after"]
            if (after == null || after is JsonNull) {
                assertNull(t, "$name: gone")
            } else {
                val a = after.jsonObject
                assertNotNull(t, "$name: there")
                assertEquals(a["title"]!!.jsonPrimitive.content, t.title, "$name: title")
                assertEquals(a["done"]!!.jsonPrimitive.boolean, t.done, "$name: done")
                assertEquals((a["assignee"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content, t.assignee, "$name: assignee")
                assertEquals(a["comments"]!!.jsonPrimitive.int, t.comments.size, "$name: comments")
                assertEquals(a["due"]?.jsonPrimitive?.long, t.due, "$name: due")
            }
            val h = s["header"]!!.jsonObject
            assertEquals(
                ConvTodoState(h["open"]!!.jsonPrimitive.int, h["assigned"]!!.jsonPrimitive.int, h["done"]!!.jsonPrimitive.int),
                ConvTodos.state(todos), "$name: header",
            )
        }
    }

    @Test fun oneToOne() = steps("one_to_one")

    @Test fun group() = steps("group")

    @Test
    fun drops() {
        val ps = people("drop")
        for (c in v["drop"]!!.jsonObject["cases"]!!.jsonArray.map { it.jsonObject }) {
            val r = rumor(c["rumor"]!!.jsonObject)
            assertEquals(c["drop"] is JsonNull, ConvTodos.dropWhy(r, ps) == null, c["why"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun silentCopies() {
        for (c in v["silent"]!!.jsonObject["cases"]!!.jsonArray.map { it.jsonObject }) {
            val r = rumor(c["rumor"]!!.jsonObject)
            for ((who, silent) in c["copies"]!!.jsonObject) {
                assertEquals(silent.jsonPrimitive.boolean, ConvTodos.silentCopy(r, who), c["name"]!!.jsonPrimitive.content + " → " + who.take(8))
            }
        }
    }

    /** Our writers make the vectors' rumors, id for id (the tags in the same order). */
    @Test
    fun writersMakeTheVectorsRumors() {
        for (sec in listOf("one_to_one", "group")) {
            val ps = people(sec)
            for (s in v[sec]!!.jsonObject["steps"]!!.jsonArray.map { it.jsonObject }) {
                val r = rumor(s["rumor"]!!.jsonObject)
                if (r.kind == ConvTodos.TODO && r.tag("due")?.all { it.isDigit() } == false) continue // a bad due: not ours to write
                val (k, tags, c) = when (r.kind) {
                    ConvTodos.TODO -> ConvTodos.create(ps, r.content, r.tag("due")?.toLong())
                    ConvTodos.COMMENT -> ConvTodos.comment(ps, r.tag("e")!!, r.content)
                    else -> ConvTodos.action(ps, r.tag("e")!!, r.tag("action")!!, r.tag("to"))
                }
                assertEquals(r.id, GiftWrap.rumor(k, r.pubkey, tags, c, r.createdAt).id, "$sec: " + s["name"]!!.jsonPrimitive.content)
            }
        }
    }

    @Test
    fun aConversationsPeople() {
        val me = "a".repeat(64); val b = "b".repeat(64); val c = "c".repeat(64)
        assertEquals(listOf(me, b), ConvTodos.people("n:$b", me))
        assertEquals(listOf(me, b, c), ConvTodos.people("n:$b,$c", me))
        assertNull(ConvTodos.people("n:$me", me), "Notes: personal to-dos")
        assertNull(ConvTodos.people("m:lou@example.org", me), "e-mail")
        assertTrue(ConvTodos.ACTIONS.contains("assign"))
    }
}
