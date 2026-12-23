package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event

/**
 * CH-118: a to-do given to everybody. vectors/todo-everybody.json is belfry-ios's file with the web's CH-132 cases, as is
 * (open-belfry/chat 8932a2d, 2026-12-23): never edit it here, copy a new one and pin its sha256 again.
 */
class TodoEverybodyVectorsTest {
    private val file = "todo-everybody.json"
    private val group = "garden"
    private fun key(c: String) = c.lowercase().repeat(64)
    private val people = listOf("A", "B", "C").map(::key)

    @Test fun theFileIsTheOneAgreed() {
        assertEquals("6470cad7d5a6e9b6e344eaaebc4b0537ec2460b97a2c57bdd4941d4cfed6dda5", sha256Hex(Vectors.file(file).readBytes()))
    }

    /** A case's steps on to-do ID as 2101s, the first at FROM (also their ids, apart between to-dos). */
    private fun stepEvents(id: String, steps: JsonArray, from: Int): List<Event> = steps.mapIndexed { i, s ->
        val a = s.jsonArray
        val p = a[2].takeIf { it !is JsonNull }?.jsonPrimitive?.content?.let(::key)
        val tags = listOf(listOf("e", id), listOf("action", a[1].jsonPrimitive.content)) +
            (if (p != null) listOf(listOf("p", p)) else emptyList()) +
            (if (a[3].jsonPrimitive.booleanOrNull == true) listOf(listOf("each", "1")) else emptyList()) +
            listOf(listOf("t", World.listIdFor(group)), listOf("h", group))
        Event((from + i).toString().padStart(64, '0'), key(a[0].jsonPrimitive.content), 0L + from + i, 2101, tags, "", "")
    }

    /** "faces": [done, all] under each person's face, the same for every reader. */
    @Test fun facesCases() {
        val cases = Vectors.load(file)["faces"]!!.jsonArray
        assertEquals(5, cases.size)
        for (c in cases.map { it.jsonObject }) for (me in people) {
            // the start of the reader's day: what was done before it has left the day of whoever did it
            val dayStart = c["day_start"]?.jsonPrimitive?.content?.toLong() ?: 0
            val keep = { t: ConvTodo -> !t.done || (t.doneAt ?: 0) >= dayStart }
            val name = c["name"]!!.jsonPrimitive.content
            val events = c["todos"]!!.jsonArray.flatMapIndexed { n, s ->
                val todo = Event("e$n".padStart(64, 'f'), key("A"), 100L + n, 2100, listOf(listOf("t", World.listIdFor(group)), listOf("h", group)), "to-do $n", "")
                listOf(todo) + stepEvents(todo.id, s.jsonArray, 200 + 10 * n)
            }
            val column = World(events, emptyList(), WorldContext(me = me)).tasks(group).map { TodoColumn.of(it, me) }
            val faces = ConvTodoText.faces(column.filter(keep), people, me, column, keep).filter { it.who != null }.associate { it.who!! to listOf(it.progress.done, it.progress.all) }
            val want = c["counts"]!!.jsonObject.entries.associate { (k, v) -> key(k) to v.jsonArray.map { it.jsonPrimitive.content.toInt() } }
            assertEquals(want, faces, "$name, read by ${me.take(1)}")
        }
    }

    @Test fun readerCases() {
        val v = Vectors.load(file)
        val cases = v["cases"]!!.jsonArray
        assertEquals(21, cases.size)
        for (c in cases.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content
            val todo = Event("f".repeat(64), key("A"), 100, 2100, listOf(listOf("t", World.listIdFor(group)), listOf("h", group)), "Water the beds", "")
            val steps = stepEvents(todo.id, c["steps"]!!.jsonArray, 110)
            val t = World(listOf(todo) + steps, emptyList(), WorldContext(me = key("A"))).tasks(group).single()
            fun keys(n: String) = c[n]!!.jsonArray.map { key(it.jsonPrimitive.content) }.toSet()
            fun one(n: String) = c[n]!!.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.let(::key)
            assertEquals(c["everybody"]!!.jsonPrimitive.booleanOrNull, t.everybody, "$name: everybody")
            assertEquals(one("assignee"), t.assignee, "$name: assignee")
            assertEquals(one("assigned_by"), t.assignedBy, "$name: assigned_by")
            assertEquals(keys("done_by"), t.doneBy.keys, "$name: done_by")
            assertEquals(keys("open_for"), t.openFor(people).toSet(), "$name: open_for")
            assertEquals(c["done_for_place"]!!.jsonPrimitive.booleanOrNull, t.doneForPlace(people), "$name: done_for_place")
            if ("working" in c) assertEquals(keys("working"), people.filter { t.startedBy(it) }.toSet(), "$name: working")
            val done = c["done"]!!.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
            if (done == null) assertEquals(true, t.everybody, "$name: done is null only while everybody's") else assertEquals(done, t.done, "$name: done")
        }
    }

    @Test fun wireCases() {
        val v = Vectors.load(file)
        val wire = v["wire"]!!.jsonArray
        assertEquals(7, wire.size)
        for (w in wire.map { it.jsonObject }) {
            val name = w["name"]!!.jsonPrimitive.content
            val me = key(w["me"]!!.jsonPrimitive.content)
            val t = when (w["state"]!!.jsonPrimitive.content) {
                "everybody" -> Task("<task>", "x", key("A"), null, false, false, emptyList(), everybody = true)
                else -> Task("<task>", "x", key("A"), null, false, false, emptyList())
            }
            val ch = w["choice"]!!.jsonPrimitive.content
            // CH-132: my own steps, as the screen sends them
            val step = mapOf("start" to "working", "pause" to "idle", "done" to "done")[ch]
            val choice = if (step != null) null else when (ch) { "everybody" -> Actions.EVERYBODY; "nobody" -> null; else -> key(ch) }
            val d = if (step != null) Actions.taskAction(group, t.id, step) else Actions.giveTask(group, t, choice, me)!!
            val want = w["tags"]!!.jsonArray.map { tag -> tag.jsonArray.map { x ->
                val s = x.jsonPrimitive.content
                if (s.length == 1 && s[0] in 'A'..'C') key(s) else s
            } } + listOf(listOf("t", World.listIdFor(group)), listOf("h", group))
            assertEquals(2101, d.kind, name)
            assertEquals(want, d.tags, name)
        }
    }
}

/** CH-118 in the column: everybody's is on each person's face until they did it, never Nobody's; done as I did it. */
class TodoEverybodyColumnTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)

    /** CH-126: an everybody's that is newer and due sooner still comes after the ones given by name; nobody picked = as before. */
    @Test fun byNameThenEverybodys() {
        val group = "garden"
        fun ev(n: Int, at: Long, kind: Int, content: String, tags: List<List<String>>) =
            sh.belfry.core.nostr.Event(n.toString().padStart(64, '0'), b, at, kind, tags + listOf(listOf("t", World.listIdFor(group)), listOf("h", group)), content, "")
        fun make(n: Int, at: Long, due: Long?) = ev(n, at, 2100, "to-do $n", listOfNotNull(due?.let { listOf("due", "$it") }))
        fun act(n: Int, at: Long, d: Draft) = ev(n, at, 2101, "", d.tags.filter { it[0] != "t" && it[0] != "h" })
        fun id(n: Int) = n.toString().padStart(64, '0')
        // 1: everybody's, made first; 2: on me, no date; 3: everybody's, the newest, due the soonest
        val log = listOf(
                Event("99".padStart(64, '0'), a, 1, 9007, listOf(listOf("h", group)), "", ""),
                make(1, 100, null), make(2, 200, null), make(3, 300, 400),
                act(4, 310, Actions.assignEverybody(group, id(1))), act(5, 320, Actions.assignTask(group, id(2), a, b)), act(6, 330, Actions.assignEverybody(group, id(3))),
        )
        val w = World(log, emptyList(), WorldContext(me = a))
        assertEquals(listOf(id(2), id(1), id(3)), w.myTodos().first.map { it.task.id }, "To-dos")
        assertEquals(id(2), w.personTodos(a, 1000).onIt.first().task.id, "the profile")
        // everybody's is Up next, after mine; Open is only nobody's; Ben had to-do 7 by name, then it went to everybody: his face stays
        val w2 = World(log + listOf(make(7, 340, null), act(8, 350, Actions.assignTask(group, id(7), b, a)), act(9, 360, Actions.assignEverybody(group, id(7))), make(10, 370, null)), emptyList(), WorldContext(me = a))
        val column = w2.tasks(group).map { TodoColumn.of(it, a) }
        val mine = ConvTodoText.sections(ConvTodoText.only(column, a), a)
        assertEquals(listOf(ConvTodoText.Section.NEXT), mine.map { it.first })
        assertEquals(listOf(id(2), id(1), id(3), id(7)), mine.single().second.map { it.id })
        assertEquals(listOf(id(10)), ConvTodoText.sections(column).first { it.first == ConvTodoText.Section.OPEN }.second.map { it.id })
        assertEquals(listOf(null, a, b), ConvTodoText.faces(column, listOf(a), a).map { it.who })
        // in one section: done by me, everybody's the latest
        fun did(id: String, at: Long, all: Boolean) = ConvTodo(id, id, b, 1, assignee = if (all) null else a, done = true, doneAt = at, everybody = all, doneBy = if (all) mapOf(a to at) else emptyMap())
        val done = listOf(did("x", 90, true), did("y", 50, false), did("z", 70, false))
        assertEquals(listOf("z", "y", "x"), ConvTodoText.sections(ConvTodoText.only(done, a), a).single().second.map { it.id })
        assertEquals(listOf("x", "z", "y"), ConvTodoText.sections(done).single().second.map { it.id }, "no face picked")
        assertEquals(listOf("x", "z", "y"), ConvTodoText.sections(done, ConvTodoText.NOBODY_KEY).single().second.map { it.id }, "Nobody")
    }

    /** CH-132: Start, Pause, Resume and Done are each person's own; a person's start stays, an agent's needs its heartbeat. */
    @Test fun eachPersonsOwnStart() {
        val g = "garden"; val id = "1".padStart(64, '0'); val agent = "c".repeat(64)
        fun ev(n: Int, who: String, at: Long, kind: Int, vararg tags: List<String>) =
            Event(n.toString().padStart(64, '0'), who, at, kind, tags.toList() + listOf(listOf("t", World.listIdFor(g)), listOf("h", g)), if (kind == 2100) "Read the charter" else "", "")
        fun act(n: Int, who: String, at: Long, what: String, vararg more: List<String>) = ev(n, who, at, 2101, listOf("e", id), listOf("action", what), *more)
        val log = listOf(ev(1, a, 100, 2100), act(2, a, 110, "assign", listOf("each", "1")), act(3, b, 200, "working"), act(4, agent, 200, "working"))
        val late = 200L + 10 * Task.BEAT_FRESH
        fun world(me: String, vararg more: Event) = World(log + more, emptyList(), WorldContext(me = me, agents = mapOf(agent to a)))
        fun World.it() = tasks(g).single()
        assertEquals(false, world(a).run { working(it(), 210) }, "Ben's start is not mine")
        assertEquals(true, world(b).run { working(it(), late) }, "Ben's stays until Pause or Done")
        assertEquals(200L, world(b).run { workingSince(it()) })
        assertEquals(true, world(a).run { working(it().forMe(b), late) }, "on Ben's profile, Ben's")
        assertEquals(true, world(a).run { working(it().forMe(agent), 210) })
        assertEquals(false, world(a).run { working(it().forMe(agent), late) }, "an agent has to keep saying so")
        // the column: Working on now for Ben only
        val mine = TodoColumn.of(world(a).it(), a)
        assertEquals(ConvTodoRing.UP_NEXT, ConvTodoText.ring(mine))
        assertEquals(ConvTodoRing.ON_IT, ConvTodoText.ring(mine.seenBy(b)))
        assertEquals(ConvTodoRing.ON_IT, ConvTodoText.ring(TodoColumn.of(world(b).it(), b)))
        // paused, then done
        val paused = world(b, act(5, b, 300, "idle"))
        assertEquals(false, paused.working(paused.it(), 310))
        assertEquals(listOf(true, false), listOf(b, a).map { paused.it().pausedBy(it) }, "Resume is Ben's only")
        val done = world(b, act(5, b, 300, "idle"), act(6, b, 310, "working"), act(7, b, 320, "done"))
        assertEquals(listOf(false, true, false), listOf(done.working(done.it(), 330), done.it().doneFor(b), done.it().doneFor(a)))
        assertEquals(listOf("started it", "paused it", "started it", "did it"), done.todoLines(g, id, 400).filter { it.who == b }.map { it.words })
    }

    @Test fun eachPersonsOwn() {
        val t = Task("t", "Read the charter", a, null, false, false, emptyList(), everybody = true, doneBy = mapOf(b to 120L))
        val mine = TodoColumn.of(t, me = a)
        val bens = TodoColumn.of(t, me = b)
        assertEquals(false, mine.done, "I haven't")
        assertEquals(true, bens.done, "Ben has, for himself")
        assertEquals(120L, bens.doneAt)
        assertEquals(listOf(mine), ConvTodoText.only(listOf(mine), a), "in my list")
        assertEquals(listOf(bens), ConvTodoText.only(listOf(mine), b), "in Ben's, done by his own mark")
        assertEquals(emptyList<ConvTodo>(), ConvTodoText.only(listOf(mine), ConvTodoText.NOBODY_KEY), "never Nobody's")
        // my done is mine only: on Ben's face, while he hasn't, it stays open
        val iDid = TodoColumn.of(t.copy(doneBy = mapOf(a to 130L)), me = a)
        assertEquals(listOf("0", "1/1", "0/1"), ConvTodoText.faces(listOf(iDid), listOf(a, b), a).map { ConvTodoText.faceCount(it) })
        assertEquals(listOf(true), ConvTodoText.only(listOf(iDid), a).map { it.done }, "mine: under Done today")
        assertEquals(listOf(false), ConvTodoText.only(listOf(iDid), b).map { it.done }, "Ben's: still to do")
        // I did it days ago: gone from my list today, still under Ben's face
        val keep = { t: ConvTodo -> !t.done || (t.doneAt ?: 0) >= 1000 }
        assertEquals(listOf("0", "0/0", "0/1"), ConvTodoText.faces(listOf(iDid).filter(keep), listOf(a, b), a, listOf(iDid), keep).map { ConvTodoText.faceCount(it) })
        assertEquals("Everybody · 1 done", ConvTodoText.line(mine, a, false, { it }) { "" })
        assertEquals("Everybody · 1 done", ConvTodoText.line(bens, b, false, { it }) { "" }, "Ben too: the tick says he did it")
    }
}
