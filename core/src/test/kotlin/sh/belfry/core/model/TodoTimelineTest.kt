package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sh.belfry.core.model.TodoTimelineStep.What as W

/** A done to-do's timeline (CH-87; canvas todos/done-android): the steps, their order, their words. */
class TodoTimelineTest {
    private val ana = "a".repeat(64)
    private val chloe = "c".repeat(64)
    private val dev = "d".repeat(64)
    private val g = "garden"
    private var n = 0
    private val utc = ZoneId.of("UTC")

    private fun at(month: Int, day: Int, h: Int, m: Int) = LocalDateTime.of(2026, month, day, h, m).toEpochSecond(ZoneOffset.UTC)
    private val now = at(11, 30, 12, 0)

    private fun world(events: List<Event>, me: String = ana) =
        World(events, emptyList(), WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = utc), null)

    private fun signed(d: Draft, who: String, at: Long): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), who, at, d.kind, d.tags, d.content)
    }

    private fun profile(pk: String, name: String, at: Long) = signed(Draft(sh.belfry.core.outbox.Target.MAIN, 0, "{\"name\":\"$name\"}", emptyList()), pk, at)

    /** The board's to-do: made by Dev's agent, edited and given to Chloé by Ana, taken and done by Chloé. */
    private fun board(): Pair<List<Event>, Event> {
        val made = signed(Actions.addTask(g, "Order compost for the beds"), dev, at(11, 23, 17, 2))
        val edited = signed(Actions.setTaskDue(made, made.content, at(11, 28, 9, 0)), dev, at(11, 23, 20, 38))
        val byOther = signed(Actions.setTaskDue(made, made.content, null), ana, at(11, 23, 20, 39)) // CH-106: anyone's edit is a step
        val given = signed(Actions.assignTask(g, made.id, chloe, me = ana), ana, at(11, 23, 20, 41))
        val taken = signed(Actions.assignTask(g, made.id, chloe, me = chloe), chloe, at(11, 24, 9, 5))
        val working = signed(Actions.taskAction(g, made.id, "working"), chloe, at(11, 24, 9, 6))
        val done = signed(Actions.taskAction(g, made.id, "done"), chloe, at(11, 27, 18, 20))
        val names = listOf(profile(ana, "Ana Silva", 1), profile(chloe, "Chloé Martin", 2), profile(dev, "Dev's agent", 3))
        return (names + listOf(made, edited, byOther, given, taken, working, done)) to made
    }

    @Test fun theBoardsTimelineNewestFirst() {
        val (events, made) = board()
        val w = world(events, me = "e".repeat(64))
        assertEquals(listOf(W.DONE, W.TAKEN, W.ASSIGNED, W.EDITED, W.EDITED, W.MADE), w.todoTimeline(g, made.id).map { it.what })
        val lines = w.todoTimelineLines(g, made.id, now)
        assertEquals(
            listOf(
                "Done by Chloé Martin · Friday, Nov 27 at 18:20",
                "Taken by Chloé Martin · Tuesday, Nov 24 at 9:05",
                "Assigned to Chloé Martin by Ana Silva · Monday, Nov 23 at 20:41",
                "Edited by Ana Silva · Monday, Nov 23 at 20:39",
                "Edited by Dev's agent · Monday, Nov 23 at 20:38",
                "Made by Dev's agent · Monday, Nov 23 at 17:02",
            ),
            lines.map { it.words + " · " + it.time },
        )
    }

    @Test fun theDoneCard() {
        val (events, made) = board()
        val w = world(events)
        val t = w.tasks(g).single()
        assertEquals(chloe to at(11, 27, 18, 20), w.todoDoneBy(t))
        assertEquals("Did it on Friday, Nov 27", TodoTimeline.didIt(at(11, 27, 18, 20), utc, now))
        assertEquals("Thursday, Nov 27, 2025", TodoTimeline.day(at(11, 27, 18, 20) - 365L * 86400, utc, now))
        assertNull(world(events.filter { it.t("action") != "done" }).todoDoneBy(world(events.filter { it.t("action") != "done" }).tasks(g).single()))
        assertEquals(made.id, t.id)
    }

    @Test fun reopenedAddsAStepAndIsNotDone() {
        val (events, made) = board()
        val reopened = signed(Actions.taskAction(g, made.id, "undone"), ana, at(11, 29, 8, 0))
        val w = world(events + reopened)
        val t = w.tasks(g).single()
        assertEquals(false, t.done)
        assertNull(w.todoDoneBy(t))
        val first = w.todoTimelineLines(g, made.id, now).first()
        assertEquals(W.REOPENED, first.what)
        assertEquals("Reopened by you", first.words) // me = Ana
    }

    @Test fun unassigningAndLettingGoAreStepsInTimeOrder() {
        val (events, made) = board()
        // after the board's steps: Chloé lets go, then Ana reopens; then it is done again
        val letGo = signed(Actions.unassignTask(g, made.id, chloe, me = chloe), chloe, at(11, 28, 9, 0))
        val reopened = signed(Actions.taskAction(g, made.id, "undone"), ana, at(11, 28, 8, 0))
        val w = world(events + letGo + reopened)
        val whats = w.todoTimeline(g, made.id).map { it.what }
        assertEquals(W.UNASSIGNED, whats[0], "newest first, by time")
        assertEquals(W.REOPENED, whats[1], "Reopened sorted with the rest, not at the end")
        assertEquals("Unassigned by " + w.displayName(chloe), w.todoTimelineLines(g, made.id, now).first().words)
    }

    @Test fun onlyWhatHappened() {
        val made = signed(Actions.addTask(g, "Sweep"), ana, at(11, 23, 10, 0))
        val letGo = signed(Actions.unassignTask(g, made.id, ana, me = ana), ana, at(11, 23, 10, 5))
        val badAssign = Event("f".repeat(64), ana, at(11, 23, 10, 6), 2101, listOf(listOf("e", made.id), listOf("action", "assign"), listOf("p", "nope"), listOf("h", g)), "")
        val w = world(listOf(made, letGo, badAssign))
        assertEquals(listOf(W.UNASSIGNED, W.MADE), w.todoTimeline(g, made.id).map { it.what })
        assertEquals(listOf("Unassigned by you", "Made by you"), w.todoTimelineLines(g, made.id, now).map { it.words })
        assertEquals(emptyList(), w.todoTimeline(g, "0".repeat(64)))
    }
}
