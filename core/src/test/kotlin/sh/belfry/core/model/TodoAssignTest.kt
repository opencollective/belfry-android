package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sh.belfry.core.model.TodoAssign.Button as B

/** Claim, assign, unassign a to-do (SPEC 19.40): what each writes, and what everyone reads. */
class TodoAssignTest {
    private val ana = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val cleo = "c".repeat(64)
    private val g = "garden"
    private var n = 0
    private val t0 = 1_793_000_000L

    private fun world(events: List<Event>, me: String = ana) =
        World(events, emptyList(), WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC")), null)

    /** The event an action would make, signed by WHO at AT. */
    private fun signed(d: Draft, who: String, at: Long): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), who, at, d.kind, d.tags, d.content)
    }

    private val made = signed(Actions.addTask(g, "Water the beans"), ana, t0)
    private fun task(events: List<Event>, me: String = ana) = world(listOf(made) + events, me).tasks(g).single()

    @Test fun theWireFormat() {
        // to me: the plain claim every client reads
        val claim = Actions.assignTask(g, made.id, ana, me = ana)
        assertEquals(2101, claim.kind)
        assertEquals(listOf("action", "claim"), claim.tags.first { it[0] == "action" })
        assertNull(claim.tags.firstOrNull { it[0] == "p" })
        // to someone else: `assign` + p, with the list's t and the group's h
        val give = Actions.assignTask(g, made.id, bob, me = ana)
        assertEquals(listOf(listOf("e", made.id), listOf("action", "assign"), listOf("p", bob), listOf("t", World.listIdFor(g)), listOf("h", g)), give.tags)
        // off: my own = unclaim; someone else's = unassign + p
        assertEquals(listOf("action", "unclaim"), Actions.unassignTask(g, made.id, ana, me = ana).tags.first { it[0] == "action" })
        val off = Actions.unassignTask(g, made.id, bob, me = ana)
        assertEquals(listOf("action", "unassign"), off.tags.first { it[0] == "action" })
        assertEquals(listOf("p", bob), off.tags.first { it[0] == "p" })
    }

    @Test fun claimAssignUnassign() {
        assertNull(task(emptyList()).assignee)
        val claimed = signed(Actions.assignTask(g, made.id, ana, ana), ana, t0 + 1)
        assertEquals(ana, task(listOf(claimed)).assignee)
        // Ana gives it to Bob
        val given = signed(Actions.assignTask(g, made.id, bob, ana), ana, t0 + 2)
        assertEquals(bob, task(listOf(claimed, given)).assignee)
        // Cleo takes Bob off it
        val off = signed(Actions.unassignTask(g, made.id, bob, cleo), cleo, t0 + 3)
        assertNull(task(listOf(claimed, given, off)).assignee)
        // an unassign naming someone who is not on it changes nothing
        val stale = signed(Actions.unassignTask(g, made.id, cleo, ana), ana, t0 + 4)
        assertEquals(bob, task(listOf(claimed, given, stale)).assignee)
        // Bob lets go of it himself (unclaim)
        val letGo = signed(Actions.unassignTask(g, made.id, bob, bob), bob, t0 + 5)
        assertNull(task(listOf(given, letGo)).assignee)
        // the steps are kept for the thread's lines
        assertEquals(listOf("created", "claim", "assign", "unassign"), task(listOf(claimed, given, off)).history.map { it.what })
        assertEquals("took it and gave it to someone", TaskSteps.text(listOf("claim", "assign")))
    }

    @Test fun anAssignWithoutAKeyIsIgnored() {
        val bad = Event("f".repeat(64), ana, t0 + 1, 2101, listOf(listOf("e", made.id), listOf("action", "assign"), listOf("p", "nope"), listOf("t", World.listIdFor(g)), listOf("h", g)), "")
        assertNull(task(listOf(bad)).assignee)
    }

    @Test fun whoItCanGoTo() {
        val inChannel = Event("e".repeat(64), bob, t0 + 1, 9, listOf(listOf("h", g)), "hi")
        val list = world(listOf(made, inChannel)).todoAssignees(g)
        assertEquals(ana, list.first())
        assertEquals(setOf(ana, bob), list.toSet())
    }

    /** The screen's buttons (IOS-31): nobody → Assign to me · Assign to…; someone else → Take it over · Reassign…; me → Reassign…; done → none. */
    @Test fun theButtons() {
        assertEquals(listOf(B.TO_ME, B.TO_SOMEONE), TodoAssign.buttons(null, ana, done = false))
        assertEquals(listOf(B.TAKE_OVER, B.REASSIGN), TodoAssign.buttons(bob, ana, done = false))
        assertEquals(listOf(B.REASSIGN), TodoAssign.buttons(ana, ana, done = false))
        assertEquals(emptyList(), TodoAssign.buttons(bob, ana, done = true))
        assertEquals("Assign to me", TodoAssign.label(B.TO_ME))
        assertEquals("Unassign me", TodoAssign.unassign(true, "Ana"))
        assertEquals("Unassign Bob", TodoAssign.unassign(false, "Bob"))
    }

    /** "On it since <day> · assigned by <name>": by "you" when I gave it, nothing when they took it themselves. */
    @Test fun theOnItLine() {
        val given = signed(Actions.assignTask(g, made.id, bob, ana), ana, t0 + 2)
        val w = world(listOf(made, given))
        val t = w.tasks(g).single()
        assertEquals("On it since " + TodoShape.dayLabel(t0 + 2, ZoneId.of("UTC"), t0 + 10) + " · assigned by you", w.todoOnItLine(t, t0 + 10))
        val taken = signed(Actions.assignTask(g, made.id, bob, bob), bob, t0 + 3)
        val w2 = world(listOf(made, given, taken))
        assertEquals("On it since " + TodoShape.dayLabel(t0 + 3, ZoneId.of("UTC"), t0 + 10), w2.todoOnItLine(w2.tasks(g).single(), t0 + 10))
        assertNull(world(listOf(made)).todoOnItLine(task(emptyList()), t0))
    }

    /** The people list: me first, searchable by name ("me" finds me), and how many open to-dos each has here. */
    @Test fun thePeopleList() {
        val inChannel = Event("e".repeat(64), bob, t0 + 1, 9, listOf(listOf("h", g)), "hi")
        val given = signed(Actions.assignTask(g, made.id, bob, ana), ana, t0 + 2)
        val bobsName = Event("d".repeat(64), bob, t0, 0, emptyList(), """{"name":"Bob Okafor"}""")
        val w = world(listOf(made, inChannel, given, bobsName))
        assertEquals(ana, w.todoPeople(g, "").first())
        assertEquals(listOf(ana), w.todoPeople(g, "me"))
        assertEquals(listOf(bob), w.todoPeople(g, "oka"))
        assertEquals(emptyList(), w.todoPeople(g, "zzzz"))
        assertEquals("On 1 to-do here", w.todoPersonLine(g, bob))
        assertNull(w.todoPersonLine(g, ana))
        assertEquals("On 2 to-dos here", TodoAssign.onTodos(2))
        assertEquals("Search people in #garden", TodoAssign.search("garden"))
    }

    /** The list's swipe to the right: under a quarter nothing, then "Me", past 60 % "Someone else…". */
    @Test fun theSwipe() {
        assertEquals(TodoAssign.Swipe.NONE, TodoAssign.swipe(20f, 400f))
        assertEquals(TodoAssign.Swipe.ME, TodoAssign.swipe(150f, 400f))
        assertEquals(TodoAssign.Swipe.ELSE, TodoAssign.swipe(300f, 400f))
        assertEquals(TodoAssign.Swipe.NONE, TodoAssign.swipe(300f, 0f))
    }

    /** The belfry's groups key posting in the channel (the mail bridge) is never in the people list. */
    @Test fun neverTheGroupsKey() {
        val relay = "9".repeat(64)
        val bridged = Event("8".repeat(64), relay, t0 + 1, 9, listOf(listOf("h", g)), "an e-mail came in")
        val inChannel = Event("e".repeat(64), bob, t0 + 2, 9, listOf(listOf("h", g)), "hi")
        val w = World(listOf(made, bridged, inChannel), emptyList(), WorldContext(me = ana, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC"), groupsKey = relay), null)
        val list = w.todoAssignees(g)
        assertEquals(false, relay in list)
        assertEquals(false, relay in w.todoPeople(g, ""))
        assertEquals(setOf(ana, bob), list.toSet())
    }
}
