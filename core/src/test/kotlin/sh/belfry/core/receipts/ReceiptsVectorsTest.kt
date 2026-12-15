package sh.belfry.core.receipts

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.Recipient
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendMarks
import sh.belfry.core.outbox.SendPlace
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * vectors/receipts.json, the web's file byte for byte (open-belfry/chat 02b2627, MSG-109; never edit it here). Every section:
 * marks (also through the step-1 mark model, the way the screens compute it), receipt_of, merge, forward, triggers,
 * conversation, hide_waiting.
 */
class ReceiptsVectorsTest {
    private val v = Vectors.load("receipts.json")
    private val sections = listOf("marks", "receipt_of", "merge", "forward", "triggers", "conversation", "hide_waiting")

    @Test
    fun theFileIsTheWebsOwn() {
        assertEquals(PINNED, sha256Hex(Vectors.file("receipts.json").readBytes()))
        assertEquals((sections + "about").toSet(), v.keys)
    }

    private fun arr(name: String) = v[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun strings(e: JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
    private fun tags(e: JsonElement?) = e!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }

    private fun receipt(e: JsonElement?): Receipt? {
        if (e == null || e is JsonNull) return null
        val o = e.jsonObject
        val r = o["read"]!!.jsonPrimitive
        val read = if (r.isString && r.content == "off") ReadValue.Off else ReadValue.At(r.long)
        return Receipt(o["delivered"]!!.jsonPrimitive.long, read, o["threads"]?.jsonObject?.mapValues { it.value.jsonPrimitive.long } ?: emptyMap())
    }

    private fun input(o: JsonObject): MarkInput {
        val where = when (o.str("where")) {
            "channel" -> Where.CHANNEL; "people" -> Where.PEOPLE; "private-group" -> Where.PRIVATE_GROUP; "note" -> Where.NOTE; else -> Where.EMAIL
        }
        val sent = when (o.str("sent")) { "queued" -> Sent.QUEUED; "failed" -> Sent.FAILED; else -> Sent.OK }
        val email = o["email"]?.jsonObject?.let { EmailFacts(it.str("status"), strings(it["recipients"]), strings(it["opened"])) }
        return MarkInput(
            where, sent, o["at"]!!.jsonPrimitive.long, o.str("thread_root"), strings(o["others"]),
            strings(o["agents"]).toSet(), strings(o["reading"]).toSet(), o["members"]?.jsonPrimitive?.int,
            o["receipts"]?.jsonObject?.mapValues { receipt(it.value)!! } ?: emptyMap(),
            o["my_receipts_off"]?.jsonPrimitive?.booleanOrNull == true, email,
        )
    }

    @Test
    fun marks() {
        for (c in arr("marks")) {
            val m = input(c["input"]!!.jsonObject)
            assertEquals(c.str("expect"), Receipts.markFor(m).key, c.str("name"))
            // the screens' way: receipts → Recipients → the step-1 mark
            assertEquals(c.str("expect"), stepOne(m).name.let(::keyOf), "step 1: " + c.str("name"))
        }
    }

    private fun keyOf(n: String) = when (n) { "CLOCK" -> "clock"; "ONE" -> "one"; "TWO" -> "two"; "TWO_FIRST_BLUE" -> "half"; "TWO_BLUE" -> "blue"; else -> "failed" }

    private fun stepOne(m: MarkInput): SendMark {
        val place = when (m.where) {
            Where.CHANNEL, Where.PRIVATE_GROUP -> SendPlace.CHANNEL; Where.PEOPLE -> if (m.others.size > 1) SendPlace.GROUP else SendPlace.DM
            Where.NOTE -> SendPlace.NOTE; Where.EMAIL -> SendPlace.EMAIL
        }
        val people: List<Recipient> = if (m.where == Where.EMAIL) {
            val e = m.email!!
            val opened = e.opened.map { it.lowercase() }.toSet()
            e.recipients.map { a -> Recipient(a, deliveredAt = if (e.status == "delivered") m.at else null, readAt = if (e.status == "delivered" && a.lowercase() in opened) m.at else null) }
        } else Receipts.recipients(m, emptyMap()) { it }
        return SendMarks.of(MarkFacts(
            place, waiting = m.sent == Sent.QUEUED, failed = m.sent == Sent.FAILED || m.email?.status == "failed", people = people,
            receiptsOn = !m.myReceiptsOff, large = (m.members ?: 0) > Receipts.MAX_MEMBERS,
        ))
    }

    @Test
    fun receiptOf() {
        for (c in arr("receipt_of")) assertEquals(receipt(c["expect"]), Receipts.receiptOf(tags(c["tags"])), c.str("name"))
    }

    @Test
    fun merge() {
        for (c in arr("merge")) {
            assertEquals(receipt(c["expect"]), Receipts.merge(receipt(c["had"]), receipt(c["next"])!!, c["next_is_newer"]?.jsonPrimitive?.booleanOrNull ?: true), c.str("name"))
        }
    }

    @Test
    fun forward() {
        for (c in arr("forward")) assertEquals(c["expect"]!!.jsonPrimitive.booleanOrNull, Receipts.movesForward(receipt(c["sent"]), receipt(c["now"])!!), c.str("name"))
    }

    @Test
    fun triggers() {
        for (c in arr("triggers")) assertEquals(c["expect"]!!.jsonPrimitive.booleanOrNull, Receipts.triggers(c["kind"]!!.jsonPrimitive.int, c["mine"]!!.jsonPrimitive.booleanOrNull == true), c.toString())
    }

    @Test
    fun conversation() {
        for (c in arr("conversation")) {
            val known = c["known"]!!.jsonArray.map { strings(it) }
            val want = c["expect"]?.let { if (it is JsonPrimitive && !it.isString) null else it.jsonPrimitive.contentOrNull }
            assertEquals(want, Receipts.conversation(strings(c["p"]), c.str("author")!!, known), c.str("name"))
        }
    }

    @Test
    fun hideWaiting() {
        for (c in arr("hide_waiting")) assertEquals(c["expect"]!!.jsonPrimitive.booleanOrNull, Receipts.hideWaitingCopy(tags(c["tags"])), c.str("name"))
    }

    companion object {
        const val PINNED = "bf4c0136c0d19be894581d0d8bde568588f205f508bb1c5c0cdab582f3b2bf29"
    }
}
