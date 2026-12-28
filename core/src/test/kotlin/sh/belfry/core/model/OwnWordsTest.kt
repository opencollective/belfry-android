package sh.belfry.core.model

import sh.belfry.core.dm.DmReaction
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A kind 5 counts for what its own author wrote (a 9005 for everything), in whatever order things come. */
class OwnWordsTest {
    private val ann = "a".repeat(64)
    private val bob = "b".repeat(64)
    private fun id(n: Int) = n.toString(16).padStart(64, '0')
    private fun ev(n: Int, by: String, kind: Int, tags: List<List<String>>, content: String = "", at: Long = 100L + n) = Event(id(n), by, at, kind, tags, content)
    private fun world(vararg e: Event) = World(e.toList(), emptyList(), WorldContext(me = ann, domain = "belfry.example"))

    // ---- reactions of a private conversation

    private val heart = ev(1, ann, 7, listOf(listOf("e", id(9))), "❤️")
    private fun back(n: Int, by: String) = ev(n, by, 5, listOf(listOf("e", id(1)), listOf("k", "7")))
    private fun left(vararg r: Pair<Event, Boolean>): Set<String> {
        val reacts = LinkedHashMap<String, DmReaction>(); val gone = HashMap<String, String>()
        for ((e, plain) in r) DmReaction.apply(reacts, gone, e, plain)
        return reacts.keys
    }

    @Test fun aReactionTakenBackByItsAuthorStaysAway() {
        assertEquals(emptySet(), left(back(2, ann) to false, back(3, bob) to false, heart to false), "another person's comes in between")
        assertEquals(emptySet(), left(back(3, bob) to false, back(2, ann) to false, heart to false))
        assertEquals(emptySet(), left(heart to false, back(2, ann) to false, back(3, bob) to false, heart to false), "read again")
    }

    @Test fun anotherPersonsTakesNothingBack() {
        assertEquals(setOf(id(1)), left(back(3, bob) to false, heart to false))
        assertEquals(setOf(id(1)), left(heart to false, back(3, bob) to false))
    }

    @Test fun oneThatCameUnencryptedCountsOnlyForAnUnencryptedReaction() {
        assertEquals(setOf(id(1)), left(back(2, ann) to true, heart to false))
        assertEquals(emptySet(), left(back(2, ann) to true, back(3, bob) to true, heart to true))
        assertEquals(emptySet(), left(back(2, ann) to true, back(4, ann) to false, heart to false))
    }

    @Test fun mineThatDidNotGoOutLeavesTheOthers() {
        val gone = HashMap<String, String>()
        DmReaction.note(gone, id(1), bob); DmReaction.note(gone, id(1), ann); DmReaction.unnote(gone, id(1), ann)
        assertEquals(mapOf(id(1) to bob), gone)
        DmReaction.unnote(gone, id(1), bob)
        assertTrue(gone.isEmpty())
    }

    // ---- a shared file link

    private fun drop(n: Int, by: String, until: Long) = ev(n, by, 30078, listOf(listOf("d", "drop:tok"), listOf("h", "general"), listOf("expiration", "$until")))
    private fun gone(n: Int, by: String, of: String, e: Int) = ev(n, by, 5, listOf(listOf("e", id(e)), listOf("a", "30078:$of:drop:tok")))
    private fun World.seen() = refSeen(RefTarget.Drop("tok"), now = 1000)

    @Test fun aFileLinkEndsByItsAuthor() {
        assertIs<RefSeen.DropSeen>(world(drop(1, ann, 5000)).seen())
        assertIs<RefSeen.Deleted>(world(drop(1, ann, 5000), gone(2, ann, ann, 1)).seen())
        assertIs<RefSeen.Deleted>(world(drop(1, ann, 900)).seen(), "over")
        assertIs<RefSeen.DropSeen>(world(drop(1, ann, 5000), gone(2, bob, ann, 1)).seen())
        assertIs<RefSeen.DropSeen>(world(drop(1, ann, 5000), drop(2, bob, 900)).seen(), "another person's with the same token, over")
        assertIs<RefSeen.DropSeen>(world(drop(1, ann, 5000), drop(2, bob, 5000), gone(3, bob, bob, 2)).seen())
        assertIs<RefSeen.Loading>(world().seen())
    }

    // ---- a request's conversation, a person's activity

    @Test fun aRequestsConversation() {
        val h = listOf("h", Joining.ID)
        val ask = ev(1, bob, 9, listOf(h), "May I join?")
        val reply = ev(2, ann, 1111, listOf(h, listOf("E", id(1)), listOf("e", id(1))), "Welcome")
        val smile = ev(3, ann, 7, listOf(h, listOf("e", id(1))), "😀")
        fun del(n: Int, by: String, kind: Int = 5) = ev(n, by, kind, listOf(h, listOf("e", id(2)), listOf("e", id(3))))
        fun count(vararg more: Event) = world(ask, reply, smile, *more).requestThread(id(1))!!.let { it.replies.size to it.others.size }
        assertEquals(1 to 1, count())
        assertEquals(1 to 1, count(del(4, bob)))
        assertEquals(0 to 0, count(del(4, ann)))
        assertEquals(0 to 0, count(del(4, ann), del(5, bob)), "another person's after it changes nothing")
        assertEquals(0 to 0, count(del(4, bob, 9005)), "the relay takes it from stewards only")
    }

    // ---- a to-do's comment, a channel's pictures

    @Test fun aTodosComment() {
        val g = "general"
        fun by(n: Int, who: String, d: Draft) = ev(n, who, d.kind, d.tags, d.content)
        val todo = by(1, ann, Actions.addTask(g, "Fix the gate"))
        val comment = by(2, bob, Actions.commentTask(g, id(1), "On it"))
        fun del(n: Int, who: String, kind: Int = 5) = ev(n, who, kind, listOf(listOf("h", g), listOf("e", id(2))))
        fun said(vararg more: Event) = world(todo, comment, *more).tasks(g).single().comments.map { it.text }
        assertEquals(listOf("On it"), said())
        assertEquals(listOf("On it"), said(del(3, ann)))
        assertEquals(emptyList(), said(del(3, bob)))
        assertEquals(emptyList(), said(del(3, bob), del(4, ann)))
        assertEquals(emptyList(), said(del(3, ann, 9005)))
    }

    @Test fun aTodoAStewardDeleted() {
        val d = Actions.addTask("general", "Fix the gate")
        val todo = ev(1, ann, d.kind, d.tags, d.content)
        fun del(who: String, kind: Int) = ev(2, who, kind, listOf(listOf("h", "general"), listOf("e", id(1))))
        fun left(vararg more: Event) = world(todo, *more).tasks("general").size
        assertEquals(1, left())
        assertEquals(1, left(del(bob, 5)))
        assertEquals(0, left(del(bob, 9005)))
        assertEquals(0, left(del(ann, 5)))
    }

    @Test fun aDeletedMessagesPicturesLeaveTheFiles() {
        val m = ev(1, bob, 9, listOf(listOf("h", "general"), listOf("imeta", "url https://belfry.example/a.jpg", "m image/jpeg")), "https://belfry.example/a.jpg")
        assertEquals(listOf(id(1)), world(m).postedFiles("general").map { it.message })
        assertEquals(emptyList(), world(m, ev(2, bob, 5, listOf(listOf("h", "general"), listOf("e", id(1))))).postedFiles("general"))
    }

    @Test fun aDeletedTodoHasNoLinesOnAProfile() {
        fun by(n: Int, who: String, d: Draft) = ev(n, who, d.kind, d.tags, d.content)
        val meta = ev(8, "c".repeat(64), 39000, listOf(listOf("d", "general"), listOf("name", "general")))
        val todo = by(1, ann, Actions.addTask("general", "Fix the gate"))
        val done = by(2, bob, Actions.taskAction("general", id(1), "done"))
        fun del(who: String, kind: Int, of: Int = 1) = ev(3, who, kind, listOf(listOf("h", "general"), listOf("e", id(of))))
        fun lines(vararg more: Event) = world(meta, todo, done, *more).let { w ->
            listOf(ann, bob).map { pk -> w.personActivity(pk).count { it.what is PersonActivity.What.CreatedTodo || it.what is PersonActivity.What.CompletedTodo } }
        }
        assertEquals(listOf(1, 1), lines())
        assertEquals(listOf(1, 1), lines(del(bob, 5)))
        assertEquals(listOf(0, 0), lines(del(bob, 9005)))
        assertEquals(listOf(0, 0), lines(del(ann, 5)))
        assertEquals(listOf(0, 0), lines(by(3, ann, Actions.taskAction("general", id(1), "delete"))))
        assertEquals(listOf(1, 1), lines(by(3, bob, Actions.taskAction("general", id(1), "delete"))), "only its author's")
        assertEquals(listOf(1, 0), lines(del(bob, 5, of = 2)), "the step taken back")
    }
}
