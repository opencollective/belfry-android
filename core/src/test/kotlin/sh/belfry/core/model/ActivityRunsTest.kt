package sh.belfry.core.model

import sh.belfry.core.crypto.Bech32
import sh.belfry.core.nostr.Event
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** CH-85 / CH-86: activity lines folded from four, reactions on them, and what their titles may show. */
class ActivityRunsTest {
    private val ana = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val g = "garden"
    private var n = 0
    private val t0 = Instant.parse("2026-11-22T08:00:00Z").epochSecond

    private fun world(events: List<Event>, me: String = ana) =
        World(events, emptyList(), WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC")), null)

    private fun signed(d: Draft, who: String, at: Long): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), who, at, d.kind, d.tags, d.content)
    }

    private fun line(who: String, verb: String, i: Int, kind: PreviewKind = PreviewKind.TODO) =
        ActivityPreview("pv:$who:$verb:$i", kind, who, verb, "t$i", "Title $i", t0 + i * 60, "e$who$verb$i", 2101, who)

    private fun rows(vararg items: FeedItem, newDayAt: Set<Int> = emptySet()) = items.mapIndexed { i, it -> FeedRow(it, i == 0 || i in newDayAt, false) }
    private fun pv(p: ActivityPreview) = FeedItem.Preview(p)

    // ---- folding (pure) ----

    @Test fun foldsFromFour() {
        val four = (1..4).map { line(ana, "finished", it) }
        val folded = ActivityRuns.fold(rows(*four.map(::pv).toTypedArray()))
        assertEquals(1, folded.size)
        val run = folded.single().item as FeedItem.Run
        assertEquals(four, run.lines)
        assertEquals(four.first().at, run.at)
        assertEquals("run:" + four.first().key, run.key)
        assertTrue(folded.single().newDay)
    }

    @Test fun oneTwoOrThreeStayPlain() {
        for (k in 1..3) {
            val lines = (1..k).map { pv(line(ana, "finished", it)) }
            val out = ActivityRuns.fold(rows(*lines.toTypedArray()))
            assertEquals(k, out.size)
            assertTrue(out.all { it.item is FeedItem.Preview })
        }
    }

    @Test fun anotherAuthorAnotherVerbOrAMessageBreaksARun() {
        val a = (1..3).map { pv(line(ana, "finished", it)) }
        // Bob's line between: two runs of three, neither folds
        val broken = ActivityRuns.fold(rows(*(a + pv(line(bob, "finished", 9)) + (4..6).map { pv(line(ana, "finished", it)) }).toTypedArray()))
        assertEquals(7, broken.size)
        // another verb by the same person is not similar
        val verbs = ActivityRuns.fold(rows(*(a + pv(line(ana, "made a to-do", 9))).toTypedArray()))
        assertEquals(4, verbs.size)
        // another kind with the same words is not similar either
        assertFalse(ActivityRuns.similar(line(ana, "voted", 1, PreviewKind.PROPOSAL), line(ana, "voted", 2, PreviewKind.EVENT)))
        // a message between
        val msg = FeedItem.Join(GuestJoin("j", bob, null, t0, agent = false, unsaved = false, member = false))
        assertEquals(5, ActivityRuns.fold(rows(*(a.take(2) + msg + a.drop(2) + pv(line(ana, "finished", 7))).toTypedArray())).size)
    }

    @Test fun aRunStopsAtANewDayAndLongRunsStayOne() {
        val lines = (1..9).map { pv(line(ana, "made a to-do", it)) }
        // a new day before the 6th: 5 fold, then 4 fold
        val out = ActivityRuns.fold(rows(*lines.toTypedArray(), newDayAt = setOf(5)))
        assertEquals(listOf(5, 4), out.map { (it.item as FeedItem.Run).lines.size })
        assertEquals(listOf(true, true), out.map { it.newDay })
        // before and after a run, rows are kept in order
        val m = FeedItem.Join(GuestJoin("j", bob, null, t0, agent = false, unsaved = false, member = false))
        val mixed = ActivityRuns.fold(rows(m, *lines.take(4).toTypedArray(), m))
        assertEquals(listOf("Join", "Run", "Join"), mixed.map { it.item::class.simpleName })
    }

    @Test fun findsALineInsideARun() {
        val four = (1..4).map { line(ana, "finished", it) }
        val r = ActivityRuns.fold(rows(FeedItem.Join(GuestJoin("j", bob, null, t0, agent = false, unsaved = false, member = false)), *four.map(::pv).toTypedArray()))
        assertEquals(1, ActivityRuns.indexOf(r, four[2].eventId))
        assertEquals(1, ActivityRuns.indexOf(r, four[2].key))
        assertEquals(0, ActivityRuns.indexOf(r, "jj"))
        assertEquals(-1, ActivityRuns.indexOf(r, "nothing"))
        assertEquals(four, ActivityRuns.runOf(r, four[3].eventId)?.lines)
        assertNull(ActivityRuns.runOf(r, "nothing"))
    }

    @Test fun words() {
        fun w(verb: String, kind: PreviewKind = PreviewKind.TODO, n: Int = 4, mine: Boolean = false) = ActivityRuns.phrase((1..n).map { line(ana, verb, it, kind) }, mine)
        assertEquals("made 27 to-dos", w("made a to-do", n = 27))
        assertEquals("marked 4 to-dos done", w("finished"))
        assertEquals("took 4 to-dos", w("took"))
        assertEquals("assigned 4 to-dos", w("assigned"))
        assertEquals("reopened 4 to-dos", w("reopened"))
        assertEquals("set up 4 events", w("set up an event", PreviewKind.EVENT))
        assertEquals("set up 5 meetings", w("set up a meeting", PreviewKind.MEETING, 5))
        assertEquals("opened 4 proposals", w("opened a proposal", PreviewKind.PROPOSAL))
        assertEquals("voted on 4 proposals", w("voted", PreviewKind.PROPOSAL))
        assertEquals("is going to 4 events", w("is going", PreviewKind.EVENT))
        assertEquals("are going to 4 events", w("is going", PreviewKind.EVENT, mine = true))
        assertEquals("can't go to 4 meetings", w("can't go", PreviewKind.MEETING))
    }

    @Test fun reactionsAddedUp() {
        val ev = Event("1".repeat(64), ana, t0, 7, emptyList(), "🎉")
        val a = listOf(Reaction("🎉", setOf(ana, bob), mine = ev), Reaction("👍", setOf(bob)))
        val b = listOf(Reaction("👏", setOf(bob, "c")), Reaction("🎉", setOf("c")))
        val sum = ActivityRuns.sum(listOf(a, emptyList(), b))
        assertEquals(listOf(ActivityRuns.Sum("🎉", 3, true), ActivityRuns.Sum("👏", 2, false), ActivityRuns.Sum("👍", 1, false)), sum)
        assertEquals(emptyList(), ActivityRuns.sum(emptyList()))
    }

    // ---- titles ----

    @Test fun titlesNeverShowAnAddressOrAnId() {
        assertEquals("Read example.org before Friday", ActivityText.clean("Read https://www.example.org/a/b?c=d before Friday"))
        assertEquals("See the plan", ActivityText.clean("See the plan nostr:nevent1qqsabc"))
        assertEquals("Fix it at site.net", ActivityText.clean("Fix it at http://site.net"))
        assertEquals("bold title", ActivityText.clean("**bold** `title`"))
        assertEquals(ActivityText.EMPTY, ActivityText.clean("nostr:naddr1qqqq"))
        assertEquals("Water the seedlings", ActivityText.clean("  Water\nthe   seedlings "))
    }

    @Test fun aTodosLineNamesItsMentionAndDropsTheRest() {
        val prof = Event("f".repeat(64), bob, t0 - 100, 0, emptyList(), "{\"name\":\"Bob Stone\"}")
        val npub = Bech32.npub(bob)
        val made = signed(Actions.addTask(g, "Ask nostr:$npub about https://tools.example/x nostr:nevent1qqqq"), ana, t0)
        val line = world(listOf(prof, made)).previews(g).list.single()
        assertEquals("Ask @Bob Stone about tools.example", line.title)
    }

    // ---- the lines' events (what a reaction points at) ----

    @Test fun eachLineKnowsItsEvent() {
        val made = signed(Actions.addTask(g, "Plant the garlic"), ana, t0)
        val done = signed(Actions.taskAction(g, made.id, "done"), bob, t0 + 600)
        val w = world(listOf(made, done))
        val list = w.previews(g).list
        assertEquals(2, list.size)
        assertEquals(Triple(made.id, 2100, ana), Triple(list[0].eventId, list[0].eventKind, list[0].signer))
        assertEquals(Triple(done.id, 2101, bob), Triple(list[1].eventId, list[1].eventKind, list[1].signer))
        // a reaction to the "done" line, as a message reaction with k = 2101, is that line's
        val r = signed(Actions.react(g, done.id, bob, "🎉", kind = 2101), ana, t0 + 700)
        assertEquals(listOf("h", g), r.tags[0])
        assertEquals(listOf("e", done.id), r.tags[1])
        assertEquals(listOf("p", bob), r.tags[2])
        assertEquals(listOf("k", "2101"), r.tags[3])
        val after = world(listOf(made, done, r))
        val chips = after.reactionsOf(g, done.id)
        assertEquals(listOf("🎉"), chips.map { it.emoji })
        assertTrue(chips.single().mine != null)
        assertTrue(after.reactionsOf(g, made.id).isEmpty())
    }

    @Test fun aChannelFoldsFourToDosDoneByOnePerson() {
        val tasks = (1..4).map { signed(Actions.addTask(g, "Job $it"), bob, t0 + it) }
        // made by Bob within seconds: one run of four "made a to-do"
        val done = tasks.mapIndexed { i, t -> signed(Actions.taskAction(g, t.id, "done"), ana, t0 + 3600 + i * 60) }
        val w = world(tasks + done)
        val folded = ActivityRuns.fold(w.feedRowsWithPreviews(g))
        assertEquals(2, folded.size)
        val made = folded[0].item as FeedItem.Run
        val finished = folded[1].item as FeedItem.Run
        assertEquals("made 4 to-dos", ActivityRuns.phrase(made.lines))
        assertEquals("marked 4 to-dos done", ActivityRuns.phrase(finished.lines, mine = true))
        assertEquals(done.map { it.id }, finished.lines.map { it.eventId })
    }
}
