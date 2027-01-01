package sh.belfry.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** vectors/activity.json (belfry-ios 8d73c55, copied as is): which to-do steps make a line in a channel, its words, the folding. */
class ActivityVectorsTest {
    private val file = "activity.json"
    private val g = "garden"
    private val ana = "a".repeat(64)
    private val lina = "c".repeat(64)

    private fun JsonObject.s(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull
    private fun cases(k: String) = Vectors.load(file)[k]!!.jsonArray.map { it.jsonObject }

    private fun event(n: Int, who: String, kind: Int, tags: List<List<String>>, content: String = "") =
        Event(n.toString(16).padStart(64, '0'), who, 1000L + n, kind, tags, content, "")

    private fun lines(events: List<Event>) =
        World(events, emptyList(), WorldContext(me = ana, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC")), null).previews(g).list

    private val verbs = mapOf(
        "made" to Previews.MADE, "took" to Previews.TOOK, "gave" to Previews.GAVE, "done" to Previews.DONE,
        "going" to "is going", "maybe" to "might go", "voted" to "voted",
    )

    @Test fun theFileIsTheOneAgreed() {
        assertEquals("e0ec2b2b14f590a91b83973be53e92499f390a686cc4d5d7c78d15bdfb7a1e05", sha256Hex(Vectors.file(file).readBytes()))
    }

    @Test fun whichStepsMakeALine() {
        val all = cases("todo_lines")
        assertEquals(17, all.size)
        val list = listOf(listOf("t", World.listIdFor(g)), listOf("h", g))
        val made = event(1, ana, 2100, list, "Water the seedlings")
        for (c in all) {
            val kind = c["kind"]!!.jsonPrimitive.int
            val each = c["each"]?.jsonPrimitive?.booleanOrNull == true
            val tags = (if (kind == 2100) emptyList() else listOf(listOf("e", made.id))) +
                listOfNotNull(c.s("action")?.let { listOf("action", it) }, c.s("p")?.let { listOf("p", it) }, if (each) listOf("each", "1") else null) + list
            val step = event(2, lina, kind, tags, if (kind == 2100) "Another" else "")
            if (kind == 2103) { assertEquals(listOf(Previews.COMMENTED), lines(listOf(made, step)).filter { it.who == lina }.map { it.verb }); continue } // replaced by activity-comments.json (CH-139)
            val got = lines(listOf(made, step)).filter { it.who == lina }
            assertEquals(listOfNotNull(c.s("expect")?.let(verbs::getValue)), got.map { it.verb }, "$c")
            // to whom: the person named, else everybody
            if (c.s("expect") == "gave") assertEquals(c.s("p") ?: Actions.EVERYBODY, got.single().to, "$c")
        }
    }

    @Test fun theWordsOfALine() {
        for (c in cases("words")) {
            val w = Previews.words(verbs.getValue(c.s("verb")!!), c.s("to"))
            assertEquals(c.s("line"), c.s("who") + " " + w.before + c.s("title") + w.after)
        }
    }

    private fun line(who: String, verb: String, i: Int, kind: PreviewKind = PreviewKind.TODO) =
        ActivityPreview("k$i", kind, who, verb, "t$i", "Title $i", 1000L + i, "e$i", 2101, who)

    @Test fun theWordsOfARun() {
        for (c in cases("run_words")) {
            if (c.s("kind") == "join") {
                val (count, rest) = ActivityRuns.joined(World(emptyList(), emptyList(), WorldContext(me = "a".repeat(64), domain = "example.org", communityName = "", zone = java.time.ZoneId.of("UTC"))), FeedItem.Joins((1..c["n"]!!.jsonPrimitive.int).map(::join)))
                assertEquals(c.s("bold"), count)
                assertEquals(c.s("line"), count + rest)
                continue
            }
            val kind = when (c.s("verb")) { "going", "maybe" -> PreviewKind.EVENT; "voted" -> PreviewKind.PROPOSAL; else -> PreviewKind.TODO }
            val run = (1..c["n"]!!.jsonPrimitive.int).map { line("x", verbs.getValue(c.s("verb")!!), it, kind) }
            assertEquals(c.s("line"), c.s("who") + " " + ActivityRuns.phrase(run))
        }
    }

    /** A guest of the channel, or someone new in the belfry: joins alike. */
    private fun join(i: Int): FeedItem =
        if (i % 2 == 0) FeedItem.Join(GuestJoin("$i", "p$i", null, 1000L + i, agent = false, unsaved = false, member = false))
        else FeedItem.BelfryJoined(BelfryJoin("$i", "p$i", "Person $i", agent = false, at = 1000L + i))

    /** A link to one of the folded joins still finds its place. */
    @Test fun aJoinInsideARunIsFound() {
        val rows = ActivityRuns.fold((1..4).map { FeedRow(join(it), false, false) })
        assertEquals(1, rows.size)
        assertEquals(0, ActivityRuns.indexOf(rows, join(3).key))
    }

    @Test fun onlyGoingAndMaybeMakeALine() {
        assertEquals(listOf("is going", "might go", null), listOf(Rsvp.ACCEPTED, Rsvp.TENTATIVE, Rsvp.DECLINED).map(Previews::rsvpVerb))
    }

    @Test fun folding() {
        val all = cases("fold")
        assertEquals(8, all.size)
        for (c in all) {
            val rows = c["feed"]!!.jsonArray.map { it.jsonObject }.mapIndexed { i, f ->
                val item = when (f.s("t")) {
                    "line" -> FeedItem.Preview(line(f.s("who")!!, verbs.getValue(f.s("verb")!!), i))
                    "join" -> join(i)
                    else -> FeedItem.Answer("m", Rsvp.ACCEPTED, 1000L + i) // a message: any row that never folds
                }
                FeedRow(item, f["new_day"]?.jsonPrimitive?.booleanOrNull == true, false)
            }
            val got = ActivityRuns.fold(rows).map { r ->
                when (val i = r.item) { is FeedItem.Run -> "run:" + i.lines.size; is FeedItem.Joins -> "run:" + i.rows.size; else -> "row" }
            }
            assertEquals(c["expect"]!!.jsonArray.map { it.jsonPrimitive.content }, got, c.s("name"))
        }
    }

    /** Given to people and to everybody in one go: one run; its maker's own steps are not merged. */
    @Test fun aMixedRunAndNoMerging() {
        val made = (1..4).map { event(it, ana, 2100, listOf(listOf("t", World.listIdFor(g)), listOf("h", g)), "Job $it") }
        val gave = made.mapIndexed { i, t ->
            val d = if (i % 2 == 0) Actions.assignEverybody(g, t.id) else Actions.assignTask(g, t.id, lina, ana)
            event(5 + i, ana, d.kind, d.tags)
        }
        val runs = ActivityRuns.fold(lines(made + gave).map { FeedRow(FeedItem.Preview(it), false, false) }).map { ActivityRuns.phrase((it.item as FeedItem.Run).lines) }
        assertEquals(listOf("made 4 to-dos", "gave 4 to-dos to others"), runs)
    }

    @Test fun receiversAndShortWords() {
        val p = line(lina, Previews.GAVE, 1)
        val name = { _: String -> "Ben" }
        assertEquals("everybody", Previews.receiver(p.copy(to = Actions.EVERYBODY), ana, name))
        assertEquals("you", Previews.receiver(p.copy(to = ana), ana, name))
        assertEquals("Ben", Previews.receiver(p.copy(to = "b".repeat(64)), ana, name))
        assertEquals("gave a to-do to everybody", Previews.shortWords(Previews.GAVE, "everybody"))
        assertEquals("marked a to-do done", Previews.shortWords(Previews.DONE, null))
        assertEquals("made a to-do", Previews.shortWords(Previews.MADE, null))
        // an assign to oneself (another app's) is taking it
        assertEquals(Previews.TOOK, Previews.todoVerb(TaskStep(1, ana, "assign", to = ana)))
    }
}
