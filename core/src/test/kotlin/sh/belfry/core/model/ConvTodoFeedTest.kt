package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ConvTodoFeedTest {
    private val me = "me"
    private fun name(k: String) = k.replaceFirstChar { it.uppercase() }

    @Test fun stepsAndCommentsInterleaveByTime() {
        val t = ConvTodo(
            "t", "Fix the shed door", "lina", 100,
            history = listOf(
                ConvTodoStep("lina", "assign", 101, "ben"),
                ConvTodoStep("ben", "working", 110),
                ConvTodoStep("ben", "claim", 120),
                ConvTodoStep("ana", "done", 200),
            ),
            comments = listOf(ConvComment("lina", "The screws are in the blue box.", 105, id = "c1"), ConvComment("ben", "Found them.", 150, id = "c2")),
        )
        val lines = ConvTodoFeed.of(t, me, ::name).map {
            when (it) {
                is ConvTodoFeed.Step -> it.who + " " + it.words
                is ConvTodoFeed.Comment -> it.comment.author + ": " + it.comment.text
            }
        }
        assertEquals(
            listOf("lina made this to-do", "lina gave it to Ben", "lina: The screws are in the blue box.", "ben started it", "ben took it", "ben: Found them.", "ana marked it done"),
            lines, "heartbeats make no line",
        )
    }

    @Test fun theWords() {
        fun w(what: String, to: String? = null) = ConvTodoFeed.words(ConvTodoStep("x", what, 1, to), me, ::name)
        assertEquals("gave it to you", w("assign", me))
        assertEquals("took Ben off it", w("unassign", "ben"))
        assertEquals("took you off it", w("unassign", me))
        assertEquals("let go of it", w("unclaim"))
        assertEquals("reopened it", w("undone"))
        assertEquals("stopped working on it", w("idle"))
    }

    /** One line when someone starts and one when they stop, never one per heartbeat. */
    @Test fun startedAndStopped() {
        val t = ConvTodo("t", "x", "a", 5, assignee = "bot", history = listOf(
            ConvTodoStep("a", "assign", 6, "bot"), ConvTodoStep("bot", "working", 100), ConvTodoStep("bot", "working", 220), ConvTodoStep("bot", "working", 340),
            ConvTodoStep("bot", "idle", 400), ConvTodoStep("bot", "idle", 410), ConvTodoStep("bot", "working", 500),
        ))
        assertEquals(listOf("made", "assign", "working", "idle", "working"), ConvTodoFeed.of(t, me, ::name).filterIsInstance<ConvTodoFeed.Step>().map { it.what })
    }

    @Test fun aTieKeepsTheOrderItCame() {
        val t = ConvTodo("t", "x", "a", 5, history = listOf(ConvTodoStep("a", "claim", 5)), comments = listOf(ConvComment("a", "hi", 5, id = "c")))
        assertEquals(listOf("made", "s0", "c"), ConvTodoFeed.of(t, me, ::name).map { it.key })
    }
}
