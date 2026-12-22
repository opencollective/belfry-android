package sh.belfry.core.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.model.Actions
import sh.belfry.core.model.ConvTodo
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.Draft
import sh.belfry.core.model.TodoMove
import sh.belfry.core.model.TodoPlace
import sh.belfry.core.model.World
import sh.belfry.core.model.movePlace
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus

/** A to-do on its way from here to the channel or group [to]; [failed]: its new copy was refused, nothing has moved. */
data class Moving(val to: String, val failed: Boolean)

/** Where a moved to-do is; [id] null: its new copy is not out yet (the old place says "Moving to…"). */
data class MovedTo(val place: TodoPlace, val id: String?)

/**
 * CH-109: moving a to-do ([TodoMove] is the rule). Always in this order, each through the outbox: the new place's 2100, who is
 * on it and done (`["moved","1"]`), then the old place's `moved`. In a channel or group the new 2100's id is known only once
 * it is signed, and it may be refused: such a move is kept (store `todo-moves`) and finished when the 2100 is OUT, also after a
 * restart; until then nothing is said in the old place, so it can be taken back.
 */
class TodoMoves internal constructor(private val host: Host) {
    internal interface Host {
        val me: String
        val world: World
        fun get(key: String): String?
        fun set(key: String, value: String)
        fun outboxItem(localId: String): OutboxItem?
        /** The id outbox item LOCAL_ID went out as: only once its event is in the log. */
        fun outAs(localId: String): String?
        suspend fun send(d: Draft): String
        suspend fun discard(localId: String)
        suspend fun tryAgain(localId: String)
        suspend fun sendPersonal(kind: Int, tags: List<Tag>, content: String): String
        suspend fun sendConv(conv: String, kind: Int, tags: List<Tag>, content: String): String
        fun convPeople(conv: String): List<String>
        fun convTodos(conv: String): List<ConvTodo>
        fun personalTodos(): List<ConvTodo>
        suspend fun convTodosHere(conv: String): Boolean
    }

    /** NEW_ID: known from an earlier try, else [localId] says it. STATE is emptied once it is queued. */
    internal data class Waiting(val old: String, val from: TodoPlace, val to: String, val localId: String, val newId: String?, val state: List<TodoMove.Step>, val oldTags: List<Tag>)

    private val lock = Mutex()
    private val _waiting = MutableStateFlow(read(host.get(KEY)))
    internal val waiting: List<Waiting> get() = _waiting.value

    /** Changes when a move starts or ends (screens read [moving] again). */
    val changes: StateFlow<*> get() = _waiting

    /** Where to-do OLD_ID is on its way to, from here; null: nowhere. */
    fun moving(oldId: String): Moving? = waiting.firstOrNull { it.old == oldId }?.let { w ->
        Moving(w.to, failed = w.localId.isNotEmpty() && host.outboxItem(w.localId)?.status == OutboxStatus.FAILED)
    }

    /** Moves T from FROM to TO. Throws [ActionException] with words for the person. */
    suspend fun move(from: TodoPlace, t: TodoMove.What, to: TodoPlace): MovedTo {
        // not cut short when the screen goes: what is queued must also be kept here
        val r = withContext(NonCancellable) { lock.withLock { start(from, t, to) } }
        if (r.id != null || to !is TodoPlace.Group) return r
        finish()
        // it opens there once its new copy is out (seconds); else the old place says it is moving
        repeat(16) {
            newest(to.id, t.movedFrom?.first ?: t.id)?.let { return MovedTo(to, it) }
            delay(250)
        }
        return r
    }

    private suspend fun start(from: TodoPlace, t: TodoMove.What, to: TodoPlace): MovedTo {
        if (to == from) throw ActionException("moved", TodoMove.ALREADY_THERE)
        if (waiting.any { it.old == t.id }) throw ActionException("moved", TodoMove.ON_ITS_WAY)
        val w = host.world
        val p = TodoMove.parts(t, w.movePlace(from), w.movePlace(to)) { pk ->
            when (to) {
                TodoPlace.Me -> pk == host.me
                is TodoPlace.Conv -> pk in host.convPeople(to.conv)
                is TodoPlace.Group -> w.group(to.id)?.members?.contains(pk) == true
            }
        }
        if (to is TodoPlace.Group) {
            // a copy of mine already there (an earlier try that didn't end): go on from it
            val had = newest(to.id, p.first)
            val localId = if (had != null) "" else host.send(Actions.movedTask(to.id, p))
            keep(waiting + Waiting(t.id, from, to.id, localId, had, if (had != null) emptyList() else p.state, p.old(NO_ID)))
            return MovedTo(to, null)
        }
        val conv = (to as? TodoPlace.Conv)?.conv
        if (conv != null && !host.convTodosHere(conv)) throw ActionException("moved", sh.belfry.core.dm.DirectMessages.TODOS_NEED_ENC)
        suspend fun there(kind: Int, tags: List<Tag>, content: String = "") =
            if (conv != null) host.sendConv(conv, kind, ConvTodos.tags(host.convPeople(conv), tags), content) else host.sendPersonal(kind, ConvTodos.tags(listOf(host.me), tags), content)
        val mine = (if (conv != null) host.convTodos(conv) else host.personalTodos()).firstOrNull { it.movedFrom?.first == p.first && it.author == host.me && it.moved == null }?.id
        val id = mine ?: there(ConvTodos.TODO, p.tags, p.title).also { id ->
            for (s in p.state) there(ConvTodos.ACTION, listOf(listOf("e", id), listOf("action", s.action)) + (s.who?.let { listOf(listOf("to", it)) } ?: emptyList()) + listOf(TodoMove.CARRIED))
        }
        away(from, p.old(id))
        return MovedTo(to, id)
    }

    private fun newest(group: String, first: String): String? =
        host.world.tasks(group).lastOrNull { it.movedFrom?.first == first && it.author == host.me && !it.pending }?.id

    private suspend fun away(from: TodoPlace, tags: List<Tag>) {
        when (from) {
            TodoPlace.Me -> host.sendPersonal(ConvTodos.ACTION, ConvTodos.tags(listOf(host.me), tags), "")
            is TodoPlace.Conv -> host.sendConv(from.conv, ConvTodos.ACTION, ConvTodos.tags(host.convPeople(from.conv), tags), "")
            is TodoPlace.Group -> host.send(Actions.movedAway(from.id, tags))
        }
    }

    /** Ends the moves whose new 2100 is out; one whose item is gone without going out (Discard) stays where it was. */
    suspend fun finish() = lock.withLock {
        for (w0 in waiting) {
            var w = w0
            val id = w.newId ?: run {
                if (host.outboxItem(w.localId) != null) return@run null
                // the log has it before it leaves the outbox: gone from both = given up
                host.outAs(w.localId) ?: run { keep(waiting - w0); null }
            } ?: continue
            try {
                if (w.state.isNotEmpty()) {
                    for (s in w.state) host.send(Actions.movedStep(w.to, id, s))
                    w = w.copy(newId = id, state = emptyList())
                    keep(waiting.map { if (it.old == w.old) w else it })
                }
                away(w.from, w.oldTags.map { if (it[0] == "moved-to" && it[1].isNotEmpty()) listOf(it[0], it[1], id) else it })
            } catch (e: CancellationException) { throw e } catch (e: Exception) { continue } // asked again at the next send or start
            keep(waiting.filter { it.old != w.old })
        }
    }

    /** Takes a move back while its new copy isn't out; false: it was too late. */
    suspend fun cancel(oldId: String): Boolean = lock.withLock {
        val w = waiting.firstOrNull { it.old == oldId } ?: return@withLock false
        if (w.localId.isEmpty() || host.outboxItem(w.localId) == null) return@withLock false
        host.discard(w.localId)
        if (host.outAs(w.localId) != null) return@withLock false // it went out meanwhile: it moves
        keep(waiting - w)
        true
    }

    /** Try again on a refused move. */
    suspend fun retry(oldId: String) { waiting.firstOrNull { it.old == oldId }?.localId?.takeIf { it.isNotEmpty() }?.let { host.tryAgain(it) } }

    private fun keep(l: List<Waiting>) { host.set(KEY, write(l)); _waiting.value = l }

    internal companion object {
        const val KEY = "todo-moves"
        private val NO_ID = "0".repeat(64)

        private fun place(p: TodoPlace): String = when (p) { TodoPlace.Me -> "me"; is TodoPlace.Conv -> "conv:" + p.conv; is TodoPlace.Group -> "group:" + p.id }
        private fun place(s: String): TodoPlace? = when {
            s == "me" -> TodoPlace.Me
            s.startsWith("conv:") -> TodoPlace.Conv(s.drop(5))
            s.startsWith("group:") -> TodoPlace.Group(s.drop(6))
            else -> null
        }

        fun write(l: List<Waiting>): String = JsonArray(l.map { w ->
            buildJsonObject {
                put("old", JsonPrimitive(w.old)); put("from", JsonPrimitive(place(w.from))); put("to", JsonPrimitive(w.to)); put("local", JsonPrimitive(w.localId))
                w.newId?.let { put("new", JsonPrimitive(it)) }
                put("state", JsonArray(w.state.map { s -> JsonArray(listOfNotNull(s.action, s.who).map(::JsonPrimitive)) }))
                put("tags", JsonArray(w.oldTags.map { t -> JsonArray(t.map(::JsonPrimitive)) }))
            }
        }).toString()

        fun read(stored: String?): List<Waiting> = parseJsonOrNull(stored ?: "").arr()?.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            fun rows(k: String) = o[k].arr().orEmpty().map { r -> r.arr().orEmpty().mapNotNull { (it as? JsonPrimitive)?.content } }.filter { it.isNotEmpty() }
            Waiting(
                o.s("old") ?: return@mapNotNull null, place(o.s("from") ?: "") ?: return@mapNotNull null, o.s("to") ?: return@mapNotNull null,
                o.s("local").orEmpty(), o.s("new"), rows("state").map { TodoMove.Step(it[0], it.getOrNull(1)) }, rows("tags"),
            )
        }.orEmpty()
    }
}
