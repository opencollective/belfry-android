package sh.belfry.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** vectors/activity-comments.json (the web's, copied as is): a comment on a to-do has a line (CH-139), and which lines the town square shows. */
class ActivityCommentsVectorsTest {
    private val file = "activity-comments.json"
    private val names = Vectors.load(file)["names"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun words(p: ActivityPreview) = Previews.words(p.verb, null).let { names.getValue(p.who) + " " + it.before + p.title + it.after + Previews.after(p) }

    @Test fun theFileIsTheOneAgreed() {
        assertEquals("f2a6751137da8771d437293335017fe274d34b2621adca58037d9a419745c376", sha256Hex(Vectors.file(file).readBytes()))
    }

    @Test fun everyCase() {
        val cases = Vectors.load(file)["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 9)
        for (c in cases) {
            val h = c.s("channel")
            // whoever wrote the group's metadata here is its relay and its steward
            val events = c["events"]!!.jsonArray.map { Event.fromJson(it.jsonObject.let { o -> JsonObject(o + ("sig" to kotlinx.serialization.json.JsonPrimitive(""))) })!! }
            val me = names.keys.first()
            val w = World(events, emptyList(), WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC"), groupsKey = "9".repeat(64)), null)
            val lines = w.previews(h).list
            val want = c["feed"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(want, lines.map(::words), c.s("name"))
            for (p in lines) if (p.verb == Previews.COMMENTED) assertEquals(2103, p.eventKind)
            val town = w.townDone(listOfNotNull(w.group(h)), 100, 0)
            assertEquals(if (c["town"]!!.jsonPrimitive.boolean) want else emptyList(), town.map { words(it.p) }, c.s("name") + ", in the town square")
            c["folded"]?.let { f ->
                val got = ActivityRuns.groups(lines, same = ActivityRuns::similar).map { if (it.size == 1) words(it[0]) else names.getValue(it[0].who) + " " + ActivityRuns.phrase(it) }
                assertEquals(f.jsonArray.map { it.jsonPrimitive.content }, got)
            }
        }
    }
}
