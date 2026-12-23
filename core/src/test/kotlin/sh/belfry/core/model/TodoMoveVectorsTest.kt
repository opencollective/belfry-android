package sh.belfry.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * CH-109: vectors/todo-move.json, and CH-106 / CH-108 in a conversation: vectors/dm-todo-edits.json (the web's dm-todos.json,
 * whose "edits" our older dm-todos.json lacks). Both open-belfry/chat's, copied as they are (never edit them here).
 */
class TodoMoveVectorsTest {
    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun tags(e: JsonElement) = e.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }

    @Test
    fun theFilesAreTheWebsOwn() {
        assertEquals("1fe6fb044751ea36f96559f91fb4238d9acfa09d5cad22b0c78172fa0ff37399", sha256Hex(Vectors.file("todo-move.json").readBytes()))
        assertEquals("45e3a03aebb0378baf59ef3083312f34c2964a1458576e754978c41022810feb", sha256Hex(Vectors.file("dm-todo-edits.json").readBytes()))
    }

    private fun steps(sec: JsonObject) {
        val people = sec["people"]!!.jsonArray.map { it.jsonPrimitive.content }
        val seen = ArrayList<Event>()
        for (s in sec["steps"]!!.jsonArray.map { it.jsonObject }) {
            val name = s["name"].text()!!
            val r = Event.fromJson(s["rumor"]!!.jsonObject)!!
            assertEquals(s["drop"] is JsonNull, ConvTodos.dropWhy(r, people) == null, "$name: kept or dropped")
            seen += r
            val id = if (r.kind == ConvTodos.TODO) r.id else r.tag("e")!!
            val t = ConvTodos.of(seen, people).firstOrNull { it.id == id }
            if (s["after"] is JsonNull) { assertNull(t, name); continue }
            val a = s["after"]!!.jsonObject
            assertNotNull(t, name)
            assertEquals(a["title"].text(), t.title, "$name: title")
            assertEquals(a["done"]!!.jsonPrimitive.boolean, t.done, "$name: done")
            assertEquals(a["assignee"].text(), t.assignee, "$name: assignee")
            assertEquals(a["comments"]!!.jsonPrimitive.int, t.comments.size, "$name: comments")
            assertEquals(a["due"]?.jsonPrimitive?.long, t.due, "$name: due")
            assertEquals(a["description"].text(), t.description, "$name: description")
            if ("files" in a) assertEquals(tags(a["files"]!!), t.imeta, "$name: files")
            val m = a["moved"]?.jsonObject
            assertEquals(m?.let { Moved(it["by"].text()!!, it["at"]!!.jsonPrimitive.long, it["place"].text()!!, it["id"].text()!!) }, t.moved, "$name: moved")
            val f = a["movedFrom"]?.jsonObject
            assertEquals(f?.let { MovedFrom(it["place"].text()!!, it["first"].text()!!) }, t.movedFrom, "$name: moved from")
            a["edits"]?.jsonArray?.let { want -> assertEquals(want.map { it.jsonObject["who"].text() to it.jsonObject["at"]!!.jsonPrimitive.long }, t.edits.map { it.who to it.at }, "$name: edits") }
        }
    }

    @Test fun theOldPlace() = steps(Vectors.load("todo-move.json")["old_place"]!!.jsonObject)
    @Test fun theNewPlace() = steps(Vectors.load("todo-move.json")["new_place"]!!.jsonObject)
    @Test fun editsInAConversation() = steps(Vectors.load("dm-todo-edits.json")["edits"]!!.jsonObject)

    @Test
    fun whatAMoveSends() {
        val sends = Vectors.load("todo-move.json")["sends"]!!.jsonObject
        val newId = sends["new_id"].text()!!
        fun place(e: JsonElement): TodoMove.Place = e.jsonObject.let { o ->
            when (o["kind"].text()) {
                "personal" -> TodoMove.Place(personal = true)
                "conv" -> TodoMove.Place()
                else -> TodoMove.Place(o["id"].text(), named = o["open"]!!.jsonPrimitive.boolean)
            }
        }
        for (c in sends["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"].text()!!
            val t = c["todo"]!!.jsonObject
            val from = t["movedFrom"]?.jsonObject?.let { MovedFrom(it["place"].text()!!, it["first"].text()!!) }
            val readers = c["new_place_readers"]!!.jsonArray.map { it.jsonPrimitive.content }
            val p = TodoMove.parts(
                TodoMove.What(t["id"].text()!!, t["title"].text()!!, t["due"]?.jsonPrimitive?.long, t["description"].text(), t["files"]?.let(::tags).orEmpty(), t["assignee"].text(), t["done"]!!.jsonPrimitive.boolean, from, everybody = t["everybody"]?.jsonPrimitive?.boolean == true),
                place(c["from"]!!), place(c["to"]!!),
            ) { it in readers }
            assertEquals(c["first"].text(), p.first, "$name: first")
            assertEquals(c["new_2100"]!!.jsonObject["content"].text(), p.title, "$name: title")
            assertEquals(tags(c["new_2100"]!!.jsonObject["tags"]!!), p.tags, "$name: the new 2100")
            assertEquals(c["state"]!!.jsonArray.map { it.jsonObject["action"].text() to (if (it.jsonObject["each"]?.jsonPrimitive?.boolean == true) Actions.EVERYBODY else it.jsonObject["who"].text()) }, p.state.map { it.action to it.who }, "$name: state")
            assertEquals(tags(c["old_2101"]!!), p.old(newId), "$name: the old place")
        }
    }
}
