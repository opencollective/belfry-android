package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Draft
import sh.belfry.core.model.ConvTodo
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.Task
import sh.belfry.core.model.TodoMove
import sh.belfry.core.model.TodoPlace
import sh.belfry.core.model.World
import sh.belfry.core.model.moveWhat
import sh.belfry.core.model.todoLines
import sh.belfry.core.nostr.Tag
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** CH-109: moving a to-do through a whole session (the demo's), and what happens when its new copy is refused or late. */
class TodoMovesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ArrayList<Session>()

    @AfterTest fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private suspend fun demo(): Session =
        Onboarding(MemoryVault(), MemoryStore(), OkHttpClient(), scope, clock = { 1_800_000_000 }, zone = ZoneOffset.UTC).demo().also { sessions.add(it); it.settle() }

    private suspend fun <T> until(what: String, look: () -> T?): T {
        repeat(500) { look()?.let { return it }; delay(20) }
        return assertNotNull(look(), what)
    }

    private suspend fun newTask(s: Session, title: String): Task {
        s.send(Actions.addTask(Demo.GARDEN, title))
        val t = until("made") { s.world.value.tasks(Demo.GARDEN).firstOrNull { it.title == title && !it.pending } }
        s.send(Actions.taskAction(Demo.GARDEN, t.id, "claim")); s.send(Actions.taskAction(Demo.GARDEN, t.id, "done"))
        s.commentTask(Demo.GARDEN, t.id, "The ladder is in the shed")
        return until("done, with its comment") { s.world.value.tasks(Demo.GARDEN).firstOrNull { it.id == t.id && it.done && it.assignee == s.me && it.comments.size == 1 } }
    }

    @Test fun fromAChannelToAnother() = runBlocking<Unit> {
        val s = demo()
        val t = newTask(s, "Fix the gutter")
        val r = s.todoMoves.move(TodoPlace.Group(Demo.GARDEN), s.world.value.moveWhat(Demo.GARDEN, t), TodoPlace.Group(Demo.KITCHEN))
        val id = assertNotNull(r.id, "it opens in its new place")
        val there = until("there, as it was") { s.world.value.tasks(Demo.KITCHEN).firstOrNull { it.id == id && it.done && it.assignee == s.me } }
        assertEquals("h:" + Demo.GARDEN to t.id, there.movedFrom!!.let { it.place to it.first })
        assertEquals(0, there.comments.size, "its comments stay where they were")
        val lines = s.world.value.todoLines(Demo.KITCHEN, id, 1_800_000_000)
        assertEquals(listOf("moved-here"), lines.map { it.what }, "what was carried over makes no line")
        val old = until("moved away") { s.world.value.movedTasks(Demo.GARDEN).firstOrNull { it.id == t.id } }
        assertEquals("h:" + Demo.KITCHEN to id, old.moved!!.let { it.place to it.id })
        assertTrue(s.world.value.tasks(Demo.GARDEN).none { it.id == t.id }, "in no list")
        assertNull(s.todoMoves.moving(t.id), "the move ended")
        // read-only from then on: what comes after changes nothing
        s.commentTask(Demo.GARDEN, t.id, "Too late")
        s.send(Actions.taskAction(Demo.GARDEN, t.id, "undone"))
        s.flush(); delay(200)
        s.world.value.movedTasks(Demo.GARDEN).first { it.id == t.id }.let { assertEquals(1 to true, it.comments.size to it.done) }
    }

    /** Everybody's stays everybody's in a channel, open for each person (nobody can carry another's mark); on nobody in mine. */
    @Test fun everybodysMoves() = runBlocking<Unit> {
        val s = demo()
        s.send(Actions.addTask(Demo.GARDEN, "Bring a chair"))
        val id = until("made") { s.world.value.tasks(Demo.GARDEN).firstOrNull { it.title == "Bring a chair" && !it.pending } }.id
        s.send(Actions.assignEverybody(Demo.GARDEN, id)); s.send(Actions.taskAction(Demo.GARDEN, id, "done"))
        val t = until("mine is done") { s.world.value.tasks(Demo.GARDEN).firstOrNull { it.id == id && it.everybody && s.me in it.doneBy } }
        val r = s.todoMoves.move(TodoPlace.Group(Demo.GARDEN), s.world.value.moveWhat(Demo.GARDEN, t), TodoPlace.Group(Demo.KITCHEN))
        val there = until("everybody's there") { s.world.value.tasks(Demo.KITCHEN).firstOrNull { it.id == r.id && it.everybody } }
        assertEquals(emptyMap(), there.doneBy)
        assertEquals(emptyList(), TodoMove.parts(s.world.value.moveWhat(Demo.KITCHEN, there), TodoMove.Place(Demo.KITCHEN, true), TodoMove.Place()) { true }.state)
    }

    @Test fun toMyselfAndToAConversation() = runBlocking<Unit> {
        val s = demo()
        val t = newTask(s, "Call the plumber")
        s.todoMoves.move(TodoPlace.Group(Demo.GARDEN), s.world.value.moveWhat(Demo.GARDEN, t), TodoPlace.Me)
        val mine = until("mine") { s.dms.value.personalTodos.firstOrNull { it.title == "Call the plumber" } }
        assertTrue(mine.done)
        val old = until("moved away") { s.world.value.movedTasks(Demo.GARDEN).firstOrNull { it.id == t.id } }
        assertEquals("", old.moved!!.place, "the garden is not told where")
        val conv = "n:" + s.world.value.group(Demo.GARDEN)!!.members.first { it != s.me }
        val what = s.dms.value.let { _ -> ConvTodos.moveWhat(s.personalForMove().first { it.id == mine.id }) }
        val r = s.todoMoves.move(TodoPlace.Me, what, TodoPlace.Conv(conv))
        val there = until("in the conversation") { s.dms.value.convTodo(conv, r.id!!) }
        assertEquals("" to t.id, there.movedFrom!!.let { it.place to it.first }, "moved twice: the first id is kept")
        assertEquals(s.me to true, there.assignee to there.done)
        until("gone from mine") { if (s.dms.value.personalTodos.none { it.id == mine.id }) true else null }
        val again = runCatching { s.todoMoves.move(TodoPlace.Conv(conv), ConvTodos.moveWhat(there), TodoPlace.Conv(conv)) }
        assertEquals(TodoMove.ALREADY_THERE, again.exceptionOrNull()?.message)
    }

    // ---- a refused or late new copy ----

    private class Fake(private val w: World) : TodoMoves.Host {
        val kept = HashMap<String, String>(); val box = LinkedHashMap<String, OutboxItem>(); val out = HashMap<String, String>(); val sent = ArrayList<Draft>()
        override val me = w.me
        override val world get() = w
        override fun get(key: String) = kept[key]
        override fun set(key: String, value: String) { kept[key] = value }
        override fun outboxItem(localId: String) = box[localId]
        override fun outAs(localId: String) = out[localId]
        override suspend fun send(d: Draft): String {
            sent += d
            val id = "local-${sent.size}"
            box[id] = OutboxItem(id, d.target, d.kind, d.content, d.tags, 1_800_000_000L + sent.size)
            return id
        }
        override suspend fun discard(localId: String) { box.remove(localId) }
        override suspend fun tryAgain(localId: String) { box[localId] = box[localId]!!.copy(status = OutboxStatus.QUEUED) }
        override suspend fun sendPersonal(kind: Int, tags: List<Tag>, content: String) = error("not here")
        override suspend fun sendConv(conv: String, kind: Int, tags: List<Tag>, content: String) = error("not here")
        override fun convPeople(conv: String): List<String> = emptyList()
        override fun convTodos(conv: String): List<ConvTodo> = emptyList()
        override fun personalTodos(): List<ConvTodo> = emptyList()
        override suspend fun convTodosHere(conv: String) = true
    }

    private val old = "a".repeat(64)
    private val new = "b".repeat(64)
    private fun what(me: String) = TodoMove.What(old, "Mend the gate", null, null, emptyList(), me, true, null)

    @Test fun nothingIsSaidInTheOldPlaceUntilTheNewCopyIsOut() = runBlocking<Unit> {
        val h = Fake(demo().world.value)
        val m = TodoMoves(h)
        assertNull(m.move(TodoPlace.Group(Demo.GARDEN), what(h.me), TodoPlace.Group(Demo.KITCHEN)).id)
        assertEquals(1, h.sent.size, "only the new copy")
        assertEquals(Moving(Demo.KITCHEN, failed = false), m.moving(old))
        // the app is closed and opened again meanwhile
        val later = TodoMoves(h)
        later.finish()
        assertEquals(1, h.sent.size)
        h.box.remove("local-1"); h.out["local-1"] = new
        later.finish()
        assertEquals(listOf("assign", "done", TodoMove.MOVED), h.sent.drop(1).map { d -> d.tags.first { it[0] == "action" }[1] })
        assertEquals(listOf(new, new, old), h.sent.drop(1).map { d -> d.tags.first { it[0] == "e" }[1] })
        assertEquals(listOf("moved-to", "h:" + Demo.KITCHEN, new), h.sent.last().tags.first { it[0] == "moved-to" })
        assertNull(later.moving(old))
        later.finish()
        assertEquals(4, h.sent.size, "said once")
    }

    @Test fun aRefusedMoveCanBeTakenBack() = runBlocking<Unit> {
        val h = Fake(demo().world.value)
        val m = TodoMoves(h)
        m.move(TodoPlace.Group(Demo.GARDEN), what(h.me), TodoPlace.Group(Demo.KITCHEN))
        h.box["local-1"] = h.box["local-1"]!!.copy(status = OutboxStatus.FAILED)
        m.finish()
        assertEquals(Moving(Demo.KITCHEN, failed = true), m.moving(old))
        assertTrue(m.cancel(old))
        assertNull(m.moving(old))
        assertEquals(1, h.sent.size, "the old place was never told")
    }
}
