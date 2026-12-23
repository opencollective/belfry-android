package sh.belfry.core.model

/*
 * One To-dos component everywhere (CH-105; To-dos column canvas, approved 2026-12-16: todo-column/many, -one-person, -agent,
 * -empty, -phone-profile, -phone-one-person). A conversation's to-dos are already `ConvTodo`s; a channel's (`Task`) become one
 * here, so the column, its faces, sections and words (`ConvTodoText`) serve both. A row that lives in a channel or group keeps
 * where it lives ([ColumnTodo.group]); one from a conversation keeps its conversation.
 */

/** A row of the column and where it lives: a group / channel id, or a people conversation `n:…`. */
data class ColumnTodo(val todo: ConvTodo, val group: String? = null, val conv: String? = null)

object TodoColumn {
    /**
     * A channel's to-do as the column draws it. A step `assign` never counts as the assignee taking it:
     * "on it" waits for their own claim or working (as a conversation's), and a given one is "up next".
     */
    /** PENDING: whether an event is still in the outbox (`World.isPending`): CH-115's dimmed who. */
    fun of(t: Task, me: String? = null, everybodyOf: Int? = null, pending: (String) -> Boolean = { false }): ConvTodo = ConvTodo(
        // CH-118: everybody's is done as ME did it (each person's own)
        id = t.id, title = t.title, author = t.author, at = t.at, done = if (t.everybody) me != null && me in t.doneBy else t.done, assignee = t.assignee,
        comments = t.comments.map { ConvComment(it.author, it.text, it.at) }, due = t.due,
        history = t.history.filter { it.what != "created" }.map { ConvTodoStep(it.who, it.what, it.at, it.to, pending = it.id.isNotEmpty() && pending(it.id)) },
        doneAt = if (t.everybody) me?.let { t.doneBy[it] } else t.doneAt,
        media = t.media, everybody = t.everybody, doneBy = t.doneBy, everybodyOf = everybodyOf,
        startedBy = if (t.everybody) t.own.filter { (pk, _) -> t.startedBy(pk) }.mapValues { it.value.since } else emptyMap(), viewer = me,
    )

    /** "#garden · 8 people with to-dos" (todo-column/many). */
    fun channelSub(place: String, shown: List<ConvTodo>): String {
        val n = shown.mapNotNull { it.assignee }.distinct().size
        return if (n == 0) place else "$place · $n " + (if (n == 1) "person" else "people") + " with to-dos"
    }

    /** A channel's empty column. */
    const val EMPTY_CHANNEL = "Add one here, or from + in the channel."

    /** One person's empty column. */
    fun emptyOne(name: String): String = "Nothing on $name that you can see."

    const val ONLY_YOU_SEE = "only what you can see"

    /** Under one person's face: "1 of 3 done today · only what you can see". */
    fun oneLine(p: ConvTodoText.Progress): String = ConvTodoText.doneToday(p) + " · " + ONLY_YOU_SEE

    /** The profile's last row (todo-column/phone-profile). */
    const val ALL = "All to-dos"

    fun addFor(name: String): String = "Add a to-do for $name…"

    /** Under one person's Add (todo-column/one-person); the board's "already on her" said without a pronoun. */
    fun addHint(name: String): String = "It goes in your DM with $name, already on $name."

    const val DM_WITH_YOU = "DM with you"

    /**
     * A row's line in one person's column: where it lives, then its state without the person's name ("#townsquare · on it since
     * 10:12", "Garden crew", "DM with you · done 9:30").
     */
    fun oneRowLine(t: ConvTodo, where: String, time: (Long) -> String): String = when (ConvTodoText.ring(t)) {
        ConvTodoRing.DONE -> where + " · done" + (t.doneAt?.let { " " + time(it) } ?: "")
        ConvTodoRing.ON_IT -> "$where · on it since ${time(t.onItSince!!)}"
        else -> where
    }

    /** Where a row lives, in words. */
    fun where(w: World, r: ColumnTodo): String = when {
        r.conv != null -> DM_WITH_YOU
        r.group != null -> Profiles.where(w, r.group)
        else -> ""
    }

    /**
     * One person's to-dos (todo-column/one-person): every channel and group to-do on PK that I can read ([readableForActivity]:
     * never a closed or private group I'm not in), and the ones on them in my DM with them (CONV_TODOS = that conversation's).
     */
    fun personRows(w: World, pk: String, convTodos: List<ConvTodo>): List<ColumnTodo> {
        val out = ArrayList<ColumnTodo>()
        for (g in w.groups) {
            if (Charter.hidden(g.id) || !w.readableForActivity(g.id)) continue
            for (t in w.tasks(g.id)) if (t.assignee == pk) out += ColumnTodo(of(t), group = g.id)
        }
        val dm = dmWith(pk)
        for (t in convTodos) if (t.assignee == pk) out += ColumnTodo(t, conv = dm)
        return out
    }

    /** My DM with PK: the people conversation whose only other person is them. */
    fun dmWith(pk: String): String = "n:$pk"
}
