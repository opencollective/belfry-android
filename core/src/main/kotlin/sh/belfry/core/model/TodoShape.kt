package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.Target
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The to-do in one shape (collective-belfry docs/one-shape.md 3; canvas one-shape/todo-*,
// 2026-11-22; the same rules as belfry-ios TodoShape.swift). Due date: ["due", "<unix seconds>"] on
// the kind 2100; the newest kind 1010 edit, by anyone who may do it (CH-106), replaces the title and
// the tags (its due wins; an edit without one clears it). Shown first in the pull-down, never in the header. The conversation
// weaves in quiet lines: made, took it, gave it, done, reopened, and what each edit changed.

/** One quiet line in a to-do's conversation ([words] after the name), or a comment ([comment]). */
data class TodoLine(val id: String, val who: String, val at: Long, val words: String?, val comment: String? = null, val what: String = "", val media: List<Media> = emptyList(), val preview: List<List<String>> = emptyList())

object TodoShape {
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

    /** "Sat 28 Nov, 9 AM", "Sat 28 Nov, 9:30 AM"; the year when it is not this year's. */
    fun dueLabel(due: Long, zone: ZoneId, now: Long): String {
        val t = Instant.ofEpochSecond(due).atZone(zone)
        val year = Instant.ofEpochSecond(now).atZone(zone).year
        val day = (if (t.year == year) DAY else DAY_YEAR).format(t)
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        val clock = if (t.minute == 0) "$h" else "$h:" + t.minute.toString().padStart(2, '0')
        return "$day, $clock " + (if (t.hour < 12) "AM" else "PM")
    }

    /** "Sat 28 Nov" (the year when not this year's): the day a to-do was done. */
    fun dayLabel(at: Long, zone: ZoneId, now: Long): String {
        val t = Instant.ofEpochSecond(at).atZone(zone)
        val year = Instant.ofEpochSecond(now).atZone(zone).year
        return (if (t.year == year) DAY else DAY_YEAR).format(t)
    }

    /**
     * CH-106: every version (kind 1010) of the to-dos TITLED by id, oldest first, by ANYONE who writes in the place (the web's
     * reader, chat 6bb87df): the last one is what the to-do says now. Of this place only (its `h` or list `t`); deleted ones and
     * ones without a title don't count.
     */
    fun edits(all: List<Event>, ids: Set<String>, groupId: String, deleted: Set<String>): Map<String, List<Event>> {
        val list = World.listIdFor(groupId)
        return all.filter { e ->
            e.t("e") in ids && e.id !in deleted && (e.t("h") == groupId || e.t("t") == list) && TodoFiles.read(e.content, e.tags).first.isNotEmpty()
        }.sortedWith(World.BY_TIME).groupBy { it.t("e")!! }
    }

    private const val FOLD_ROWS = 4
    private const val ROW = 48

    /**
     * A long description folded: about its first four rows on a phone, cut after a whole word with "…" (never through a line of
     * text, nor inside a link's address); null when it is short enough to show whole.
     */
    fun folded(text: String): String? {
        val out = ArrayList<String>()
        var rows = FOLD_ROWS
        val lines = text.trim().lines()
        for ((i, line) in lines.withIndex()) {
            if (line.isBlank()) { out.add(line); continue }
            val need = (line.length + ROW - 1) / ROW
            if (need <= rows) { out.add(line); rows -= need; if (rows == 0 && lines.drop(i + 1).any { it.isNotBlank() }) { out[out.size - 1] = "$line …"; return out.joinToString("\n") }; continue }
            // the words that fit; at least one, whole
            val words = line.split(' ')
            var cut = words.first()
            for (w in words.drop(1)) { if (cut.length + 1 + w.length > rows * ROW) break; cut += " $w" }
            out.add(if (cut.length < line.trimEnd().length) "$cut …" else cut)
            return if (cut.length < line.trimEnd().length || lines.drop(i + 1).any { it.isNotBlank() }) out.joinToString("\n") else null
        }
        return null
    }

    /** What changed between two versions, one (what, words after the name) per field. */
    fun changes(was: TodoVersion, now: TodoVersion, zone: ZoneId, at: Long): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (was.title != now.title) out.add("title" to "renamed it")
        if (was.description != now.description) out.add("description" to if (now.description == null) "removed the description" else "changed the description")
        if (was.due != now.due) out.add("due" to dueWords(now.due, zone, at))
        val before = was.media.map { it.url }.toSet(); val after = now.media.map { it.url }.toSet()
        val added = now.media.filter { it.url !in before }; val removed = was.media.filter { it.url !in after }
        if (added.isNotEmpty() || removed.isNotEmpty()) out.add("files" to listOfNotNull(
            added.takeIf { it.isNotEmpty() }?.let { "added " + TodoFiles.words(it) }, removed.takeIf { it.isNotEmpty() }?.let { "removed " + TodoFiles.words(it) },
        ).joinToString(" and "))
        return out
    }

    /** The words after the name for a due date set ([due]) or cleared (null). */
    fun dueWords(due: Long?, zone: ZoneId, now: Long): String =
        if (due == null) "cleared the due date" else "set the due date to " + dueLabel(due, zone, now)
}

/** A to-do as it stood after its 2100 or one of its edits (CH-106: anyone can see any version of it). */
data class TodoVersion(val id: String, val who: String, val at: Long, val title: String, val description: String?, val due: Long?, val media: List<Media>)

/**
 * CH-106 / CH-108: a new version of the to-do (kind 1010), by anyone who may do it, as the web's `editGroupTodo` and iOS's
 * `editTask`: CURRENT's tags (its newest version, else the 2100) but due and description, then e, k 2100 and the new ones (null =
 * none). The content is the title, then each file's address on its own line (CH-111). What isn't changed is kept.
 */
fun Actions.editTask(task: Event, current: Event, title: String, due: Long?, description: String?): Draft {
    val kept = current.tags.filter {
        it.isEmpty() || !(it[0] == "due" || it[0] == "description" || (it[0] == "e" && it.getOrNull(1) == task.id) || (it[0] == "k" && it.getOrNull(1) == "2100"))
    }
    val about = description?.trim()?.sliceUnits(OneShape.MAX_DESCRIPTION)?.takeIf { it.isNotEmpty() }
    return Draft(
        Target.GROUPS, World.EDIT_KIND, (listOf(title.trim()) + Imeta.media(current.tags).map { it.url }).joinToString("\n"),
        kept + listOf(listOf("e", task.id), listOf("k", "2100")) + (if (due != null) listOf(listOf("due", due.toString())) else emptyList()) +
            (if (about != null) listOf(listOf("description", about)) else emptyList()),
    )
}

/** The due date only, on the 2100 as it was made. */
fun Actions.setTaskDue(task: Event, title: String, due: Long?): Draft = editTask(task, task, title, due, OneShape.description(task.tags))

/** Every version of a to-do, the first (its 2100) to the newest; empty when it isn't here. */
fun World.todoVersions(groupId: String, taskId: String): List<TodoVersion> {
    val first = taskEvent(groupId, taskId) ?: return emptyList()
    return (listOf(first) + todoEdits(groupId, taskId)).map { e ->
        val (title, files) = TodoFiles.read(e.content, e.tags)
        TodoVersion(e.id, e.pubkey, e.createdAt, title, OneShape.description(e.tags), OneShape.due(e.tags), files)
    }
}

/** Not the ones dated after the to-do was moved away (CH-109). */
internal fun World.todoEdits(groupId: String, taskId: String): List<Event> {
    val until = taskOrMoved(groupId, taskId)?.moved?.at ?: Long.MAX_VALUE
    return TodoShape.edits(editEvents(), setOf(taskId), groupId, deleted)[taskId].orEmpty().filter { it.createdAt <= until }
}

/** The event that says what the to-do is now: its newest version, else its 2100 (what [Actions.editTask] starts from). */
fun World.taskCurrent(groupId: String, taskId: String): Event? = todoEdits(groupId, taskId).lastOrNull() ?: taskEvent(groupId, taskId)

/** The to-do's own kind 2100. */
fun World.taskEvent(groupId: String, taskId: String): Event? = taskEventsOf(groupId).firstOrNull { it.kind == 2100 && it.id == taskId }

/** What the to-do says beyond its title: the text of the message it was made from, when that says more. */
fun World.todoDescription(groupId: String, t: Task): String? =
    // a message whose mentions the title already says by name says nothing more
    OneShape.todoDescription(t.description, t.title, t.source?.let { message(groupId, it) }?.text?.takeIf { withNames(it).trim() != t.title.trim() })

/** Who wrote the message a to-do was made from, if it is here. */
fun World.todoSourceAuthor(groupId: String, t: Task): String? = t.source?.let { message(groupId, it) }?.pubkey

/**
 * The to-do's conversation, oldest first: its quiet lines (words after the person's name) and its
 * comments. Starting and stopping work make a line, an agent's heartbeats none.
 */
fun World.todoLines(groupId: String, taskId: String, now: Long): List<TodoLine> {
    val t = taskOrMoved(groupId, taskId) ?: return emptyList()
    val zone = ctx.zone
    fun name(pk: String) = displayName(pk)
    val out = ArrayList<TodoLine>()
    val from = todoSourceAuthor(groupId, t)
    val came = t.movedFrom
    if (came != null) out.add(TodoLine(t.id, t.author, t.at, TodoMove.here(came, movePlaceName(came.place.takeIf { it.startsWith("h:") }?.drop(2)), t.author == me), what = "moved-here"))
    else out.add(TodoLine(t.id, t.author, t.at, if (from != null) "made this to-do from ${if (from == t.author) "their own" else name(from) + "'s"} message" else "made this to-do", what = "created"))
    // CH-118: while it is everybody's, a done / undone is that person's own
    var all = false
    // what each person said last here (working, idle, done) and when: a line when they start and stop, none per heartbeat
    val said = HashMap<String, Pair<String, Long>>()
    for (e in taskEventsOf(groupId)) {
        if (e.t("e") != taskId || t.moved.let { it != null && e.createdAt > it.at }) continue
        if (e.kind == 2103) {
            // CH-101: its files from `imeta` (their URLs left out of the words); an older comment has none and is drawn as before
            val media = Imeta.media(e.tags)
            out.add(TodoLine(e.id, e.pubkey, e.createdAt, null, Imeta.textWithout(e.content, media).sliceUnits(2000), "comment", media, sh.belfry.core.preview.LinkPreviews.wireTags(e.tags)))
            continue
        }
        if (e.kind != 2101) continue
        val a = e.t("action") ?: continue
        val p = e.t("p")
        val each = e.t("each") == "1" && p == null
        when (a) { "assign" -> all = each; "claim" -> all = false; "unassign" -> if (each) all = false }
        val words = when (a) {
            "claim" -> "took it"
            "unclaim" -> "let go of it"
            "assign" -> p?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }?.let { if (it == me) "gave it to you" else "gave it to ${name(it)}" }
                ?: if (e.t("each") == "1") TodoEverybody.GAVE else null
            "unassign" -> p?.let { if (it == me) "took you off it" else "took ${name(it)} off it" } ?: if (e.t("each") == "1") TodoEverybody.TOOK_OFF else null
            // CH-118: on an everybody's to-do each done is that person's own
            "done" -> if (all) TodoEverybody.DID_IT else "marked it done"
            "undone" -> if (all) TodoEverybody.TOOK_BACK else "reopened it"
            "working", "idle" -> said[e.pubkey].let { TodoWho.workWords(a, it?.first, e.createdAt - (it?.second ?: 0), isAgent(e.pubkey)) }?.let { if (all && a == "idle") TodoWho.PAUSED else it }
            else -> null
        }
        if (a == "working" || a == "idle" || a == "done") said[e.pubkey] = a to e.createdAt
        if (words == null) continue
        if (TodoMove.carried(e.tags)) continue
        out.add(TodoLine(e.id, e.pubkey, e.createdAt, words, what = a))
    }
    // CH-106: each edit, by whoever made it, one line per field it changed
    todoVersions(groupId, taskId).zipWithNext { was, v ->
        for ((what, words) in TodoShape.changes(was, v, zone, now)) out.add(TodoLine(v.id, v.who, v.at, words, what = what))
    }
    return out.sortedWith(compareBy<TodoLine> { it.at }.thenBy { it.id })
}

/**
 * The pictures linked in a to-do comment (canvas v180 one-shape/todo-conversation: the picture under
 * it, not a file line) and the comment's text without them. Links by [Pictures]' rule (an extension).
 */
fun todoCommentPictures(text: String): Pair<String, List<Media>> {
    val urls = Regex("https://\\S+").findAll(text).map { it.value.trimEnd('.', ',', ')', ']') }.filter { Pictures.isPicture(null, it) }.distinct().toList()
    var rest = text
    for (u in urls) rest = rest.replace(u, "")
    return rest.trim() to urls.map { Media(it, "") }
}

/** Every picture and file of a to-do: its own, then its comments' (LINES), each once (the top bar's counts). */
fun todoAttachments(own: List<Media>, lines: List<TodoLine>): List<Media> =
    (own + lines.filter { it.comment != null }.flatMap { it.media + todoCommentPictures(it.comment!!).second }).distinctBy { it.url }
