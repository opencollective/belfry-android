package sh.belfry.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** vectors/event-forms.json is the web's vectors/forms.json byte for byte: never edit it here. */
class QuestionFormVectorsTest {
    private val v = Vectors.load("event-forms.json")
    private val eventId = v.s("event_id")
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.cases(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.strings(k: String) = this[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun form(name: String) = assertNotNull(EncJson.event(v["form_events"]!!.jsonObject[name])).also { assertEquals(true, Enc.valid(it), name) }
    private fun rumor(name: String) = assertNotNull(EncJson.rumor(v["answer_rumors"]!!.jsonObject[name]))
    private fun field(el: JsonElement) = el.jsonObject.let { f ->
        QuestionForm.Field(
            f.s("id"), QuestionForm.Render.entries.single { it.wire == f.s("render") }, f.s("label"),
            f.cases("options").map { QuestionForm.Option(it.s("id"), it.s("label")) }, f["required"]!!.jsonPrimitive.boolean, f["tickets"]?.jsonArray?.map { it.jsonPrimitive.content },
        )
    }

    @Test fun theFileIsTheWebs() {
        val sha = sha256Hex(Vectors.file("event-forms.json").readBytes())
        assertEquals("156ff43e" to "0c20", sha.take(8) to sha.takeLast(4))
    }

    @Test fun theHostsForm() {
        for (c in v.cases("form_cases")) {
            val got = QuestionForm.current(c.strings("events").map(::form), eventId, c.strings("hosts"))
            val want = c["expect"] as? JsonObject
            if (want == null) { assertNull(got, c.s("name")); continue }
            assertEquals(listOf(want.s("id"), want.s("author"), want.s("coord")), listOf(got!!.id, got.author, got.coord), c.s("name"))
            assertEquals(want["fields"]!!.jsonArray.map(::field), got.fields, c.s("name"))
        }
        for (c in v.cases("field_tags")) assertEquals(field(c["field"]!!), QuestionForm.field(c.strings("tag")))
    }

    @Test fun someonesAnswers() {
        for (c in v.cases("current")) {
            val got = QuestionForm.answers(c.strings("rumors").map(::rumor), c.s("author"), eventId)
            val want = c["expect"]!!.takeIf { it !is JsonNull }?.jsonObject
            assertEquals(want?.s("id"), got?.id, c.s("name"))
            assertEquals(want?.get("values")?.jsonObject?.mapValues { it.value.jsonPrimitive.content }, got?.values, c.s("name"))
        }
        val hosts = v["keys"]!!.jsonObject.let { listOf(it.s("h1"), it.s("h2")) }
        val form = QuestionForm.current(v["form_events"]!!.jsonObject.keys.map(::form), eventId, hosts)!!
        for (c in v.cases("unanswered")) {
            val a = c["rumor"]!!.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.let(::rumor)
            assertEquals(c.strings("expect"), form.unanswered(a?.let { QuestionForm.answers(listOf(it), it.pubkey, eventId) }), c.s("name"))
        }
    }
}
