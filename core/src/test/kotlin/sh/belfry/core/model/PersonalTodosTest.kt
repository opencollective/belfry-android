package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** CH-102: vectors/personal-todos.json is open-belfry/chat main's file, copied as is (never edit it here). */
class PersonalTodosTest {
    private val v = Vectors.load("personal-todos.json")
    private val me = v["me"]!!.jsonPrimitive.content

    private fun rumor(o: JsonObject): Event = Event.fromJson(o)!!

    @Test
    fun theFileIsTheWebsOwn() {
        val hex = sha256Hex(Vectors.file("personal-todos.json").readBytes())
        assertEquals("0a583a86443ab07fb1b5f67511d824d43dd6a9be5e5dbe52a09dd78f7e7669e7", hex, "copy the web's file as is")
    }

    @Test
    fun writersMakeTheVectorsRumors() {
        val steps = v["steps"]!!.jsonArray.map { it.jsonObject }
        val id = rumor(steps[0]["rumor"]!!.jsonObject).id
        for (s in steps) {
            val r = rumor(s["rumor"]!!.jsonObject)
            val name = s["name"]!!.jsonPrimitive.content
            val (k, tags, c) = when (r.kind) {
                PersonalTodos.TODO -> PersonalTodos.create(me, r.content)
                PersonalTodos.COMMENT -> PersonalTodos.comment(me, id, r.content)
                else -> PersonalTodos.action(me, id, r.tag("action")!!)
            }
            val made = GiftWrap.rumor(k, me, tags, c, r.createdAt)
            assertEquals(r.id, made.id, "step $name: the rumor's id")
        }
    }

    @Test
    fun stepsReadAsTheVectorsSay() {
        val steps = v["steps"]!!.jsonArray.map { it.jsonObject }
        val seen = ArrayList<Event>()
        for (s in steps) {
            val name = s["name"]!!.jsonPrimitive.content
            seen += rumor(s["rumor"]!!.jsonObject)
            val after = s["after"]!!.jsonObject
            val t = PersonalTodos.of(seen, me).single()
            assertEquals(after["title"]!!.jsonPrimitive.content, t.title, "step $name: title")
            assertEquals(after["done"]!!.jsonPrimitive.boolean, t.done, "step $name: done")
            val who = after["assignee"].let { if (it == null || it is JsonNull) null else it.jsonPrimitive.content }
            assertEquals(who, t.assignee, "step $name: assignee")
            assertEquals(after["comments"]!!.jsonPrimitive.int, t.comments.size, "step $name: comments")
        }
    }

    @Test
    fun droppedRumorsNeverCount() {
        for (d in (v["drop"] as JsonArray).map { it.jsonObject }) {
            val r = rumor(d["rumor"]!!.jsonObject)
            val why = d["why"]!!.jsonPrimitive.content
            assertFalse(PersonalTodos.keeps(r, me), why)
            assertTrue(PersonalTodos.of(listOf(r), me).isEmpty(), why)
        }
    }

    @Test
    fun deleteTakesItAwayAndTheNewestDecides() {
        val (k, t, c) = PersonalTodos.create(me, "Water the plants")
        val todo = GiftWrap.rumor(k, me, t, c, 100)
        fun act(a: String, at: Long) = PersonalTodos.action(me, todo.id, a).let { (k2, t2, c2) -> GiftWrap.rumor(k2, me, t2, c2, at) }
        assertTrue(PersonalTodos.of(listOf(todo, act("done", 120), act("undone", 110)), me).single().done, "the newest action decides, whatever the order read")
        assertTrue(PersonalTodos.of(listOf(todo, act("delete", 130)), me).isEmpty(), "a deleted one is gone")
        val other = GiftWrap.rumor(PersonalTodos.ACTION, me, listOf(listOf("p", me), listOf("e", "f".repeat(64)), listOf("action", "done")), "", 140)
        assertFalse(PersonalTodos.of(listOf(todo, other), me).single().done, "an action on another to-do does nothing here")
    }
}
