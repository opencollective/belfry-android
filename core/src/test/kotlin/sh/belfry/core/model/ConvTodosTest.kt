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
 * CH-103: vectors/dm-todos.json is belfry-ios aa10da8's file (open-belfry/chat bc6d58d's plus "files", CH-111), copied as is (never edit it here). Every section: the
 * 1:1 and group steps (after + header), the drops (kept or dropped only: the reasons are words), the silent copies.
 */
class ConvTodosTest {
    private val v = Vectors.load("dm-todos.json")

    private fun rumor(o: JsonObject): Event = Event.fromJson(o)!!
    private fun people(sec: String) = v[sec]!!.jsonObject["people"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun theFileIsTheWebsOwn() {
        assertEquals("a7f1fcbc1ffd58c2f46ab52b13bcc9ad401340c909e7f66038a8a071f2688439", sha256Hex(Vectors.file("dm-todos.json").readBytes()), "copy the web's file as is")
        assertEquals(setOf("about", "keys", "one_to_one", "group", "drop", "silent", "files"), v.keys)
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

    private fun files(o: kotlinx.serialization.json.JsonElement) = o.jsonArray.map { f ->
        val fo = f.jsonObject
        fun s(k: String) = fo[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        listOf(s("url"), s("m"), s("alt"), s("dim"), fo["sealed"]!!.jsonPrimitive.boolean.toString(), fo["readable"]!!.jsonPrimitive.boolean.toString())
    }
    private fun got(m: List<Media>) = m.map {
        listOf(it.url, it.mime, it.name, if (it.w != null && it.h != null) "${it.w}x${it.h}" else null, (it.sealed != null || it.unopenable).toString(), (!it.unopenable).toString())
    }

    /** CH-111: files on a conversation's to-do and its comments, read as the vectors say; the dropped ones dropped. */
    @Test
    fun filesOnConversationToDos() {
        val sec = v["files"]!!.jsonObject
        val ps = sec["people"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (c in sec["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content
            val rumors = c["rumors"]!!.jsonArray.map { rumor(it.jsonObject) }
            val dropped = c["dropped"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            for (r in rumors) assertEquals(r.id in dropped, ConvTodos.dropWhy(r, ps) != null, "$name: ${r.id.take(8)} dropped?")
            val todos = ConvTodos.of(rumors, ps)
            val want = c["todos"]!!.jsonArray.map { it.jsonObject }
            assertEquals(want.size, todos.size, name)
            for ((w, t) in want.zip(todos)) {
                assertEquals(w["title"]!!.jsonPrimitive.content, t.title, name)
                assertEquals(files(w["files"]!!), got(t.media), "$name: files")
                val wc = w["comments"]!!.jsonArray.map { it.jsonObject }
                assertEquals(wc.map { it["text"]!!.jsonPrimitive.content }, t.comments.map { it.text }, "$name: comments")
                assertEquals(wc.map { files(it["files"]!!) }, t.comments.map { got(it.media) }, "$name: comments' files")
            }
        }
    }

    /** The imeta a client writes for a file, and our writers make the files cases' rumors, id for id. */
    @Test
    fun filesAreWrittenAsTheVectorsSay() {
        val sec = v["files"]!!.jsonObject
        for (w in sec["write"]!!.jsonArray.map { it.jsonObject }) {
            val f = w["file"]!!.jsonObject
            fun s(k: String) = f[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            val dim = s("dim")?.split("x")
            val tag = ConvTodoFiles.imeta(s("url")!!, s("m")!!, f["size"]!!.jsonPrimitive.long, s("x")!!, s("ox")!!, s("key")!!, s("nonce")!!, dim?.get(0)?.toInt(), dim?.get(1)?.toInt(), s("name"))
            assertEquals(w["imeta"]!!.jsonArray.map { it.jsonPrimitive.content }, tag, w["name"]!!.jsonPrimitive.content)
        }
        val ps = sec["people"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (c in sec["cases"]!!.jsonArray.map { it.jsonObject }) for (r in c["rumors"]!!.jsonArray.map { rumor(it.jsonObject) }) {
            if (c["name"]!!.jsonPrimitive.content.contains("wrong key") || r.content.contains("https://")) continue // not ours to write
            val imetas = r.tags.filter { it.firstOrNull() == "imeta" }
            val (k, tags, content) = if (r.kind == ConvTodos.TODO) ConvTodos.create(ps, r.content, files = imetas) else ConvTodos.comment(ps, r.tag("e")!!, r.content, imetas)
            assertEquals(r.id, GiftWrap.rumor(k, r.pubkey, tags, content, r.createdAt).id, c["name"]!!.jsonPrimitive.content)
        }
    }
}
