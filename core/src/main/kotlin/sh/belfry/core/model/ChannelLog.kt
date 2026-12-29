package sh.belfry.core.model

import sh.belfry.core.nostr.Event

/** Where a line of the log leads ("Go there"). */
sealed interface LogGo {
    /** The message, shown in the channel. */
    data class Message(val id: String) : LogGo
    data class Thread(val root: String) : LogGo
    data object Todos : LogGo
    data object Members : LogGo
    data class Expense(val id: String) : LogGo
}

/** One line of a channel's log: an icon for the kind of thing, what was done, and more about it. */
class LogItem(
    val ev: Event, val icon: String, val text: String, val detail: String? = null, val go: LogGo? = null,
    /** Deleted (MSG-24): the line stays, without what it said; its event is not shown either. */
    val gone: Boolean = false,
) {
    fun wordless() = LogItem(ev, icon, text, gone = true)
}

/**
 * A channel's log (web ChannelInfo.tsx `logItem`, c6579a0): one line per Nostr event carrying the
 * channel's `h`, newest first: who did what. Heartbeats ("working" / "idle" on a to-do) and "seen"
 * markers are left out. The words are the web's.
 */
object ChannelLog {
    private val LABEL_WORDS = mapOf(
        "pinned" to "pinned a message", "unpinned" to "unpinned a message", "attended" to "checked someone in",
        "absent" to "marked someone not there", "saved" to "saved their account", "member" to "became a member",
        "cancelled" to "cancelled the event", "scheduled" to "reopened the event", "assigned" to "assigned a mail",
        "done" to "closed a mail", "open" to "reopened a mail",
    )
    private val TASK_WORDS = mapOf(
        "claim" to "took a to-do", "unclaim" to "let go of a to-do", "done" to "marked a to-do done",
        "undone" to "reopened a to-do", "delete" to "deleted a to-do",
        "assign" to "gave a to-do to someone", "unassign" to "took someone off a to-do",
    )
    private val SPACES = Regex("\\s+")

    /** On one line, at most N characters ("…" at the cut). */
    fun short(text: String, n: Int = 80): String {
        val x = text.replace(SPACES, " ").jsTrim()
        return if (x.length > n) x.substring(0, n - 1) + "…" else x
    }

    /** Receipts (receipts.md §2, §3: 38576, a private group's 8576, the 30078 fallback) are never a line of the log. */
    fun isReceipt(e: Event): Boolean =
        e.kind == 8576 || e.kind == 38576 || (e.kind == 30078 && e.t("d")?.startsWith("belfry:receipt:") == true)

    /** The line for one event; null for what the log leaves out. TITLES: to-do id → title; NAME: a person's name. */
    fun item(e: Event, titles: Map<String, String>, pod: Boolean = false, name: (String) -> String): LogItem? {
        fun t(k: String) = e.t(k)
        if (isReceipt(e)) return null
        val toMessage = t("e")?.let { LogGo.Message(it) }
        return when (e.kind) {
            9 -> {
                val here = LogGo.Message(e.id)
                val media = e.tags.filter { it.isNotEmpty() && it[0] == "imeta" && !sh.belfry.core.preview.LinkPreviews.isPreviewImeta(it) }.map { x -> x.firstOrNull { it.startsWith("m ") }?.substring(2) ?: "" }
                when {
                    t("pod") != null -> LogItem(e, "⬡", "created a group", short(e.content, 200), here)
                    t("proposal") != null -> LogItem(e, "📄", "made a proposal", short(e.content, 200), here)
                    media.any { it.startsWith("audio/") } -> LogItem(e, "🎙", "posted a recording", short(e.content, 200), here)
                    media.any { it.startsWith("image/") } -> LogItem(e, "🖼", if (media.size > 1) "posted ${media.size} photos" else "posted a photo", short(e.content, 200), here)
                    media.isNotEmpty() -> LogItem(e, "📎", "posted a file", short(e.content, 200), here)
                    t("mail-from") != null -> LogItem(e, "✉️", "an e-mail came in", short(t("subject")?.ifEmpty { null } ?: e.content, 200), here)
                    else -> LogItem(e, "💬", "posted a message", short(e.content, 200), here)
                }
            }
            1111 -> LogItem(e, "↩️", "replied in a thread", short(e.content, 200), LogGo.Thread(t("E") ?: e.id))
            2110 -> Expenses.readVersion(Expenses.Seen(e), null)?.let { LogItem(e, "🧾", if (it.type == Expenses.Type.EXPENSE) "added an expense" else if (it.type == Expenses.Type.INCOME) "added an income" else "added a transaction", short(it.title, 200), LogGo.Expense(e.id)) }
            1010 -> if (Expenses.isRecord(e)) LogItem(e, "🧾", if (t("removed") == "1") "removed an expense" else "edited an expense", short(e.content, 200), t("e")?.let(LogGo::Expense))
                else if (t("k") == "2100") LogItem(e, "✏️", "edited a to-do", short(e.content, 200), LogGo.Todos)
                else LogItem(e, "✏️", "edited a message", short(e.content, 200), toMessage)
            7 -> LogItem(e, if (e.content.isNotEmpty() && e.content.length <= 4 && e.content != "+") e.content else "👍", "reacted", go = toMessage)
            5, 9005 -> null // [deletionLine]'s
            2100 -> LogItem(e, "☑️", "made a to-do", short(t("title")?.ifEmpty { null } ?: e.content, 200), LogGo.Todos)
            2101 -> {
                val w = TASK_WORDS[t("action") ?: ""] ?: return null
                LogItem(e, if (t("action") == "done") "✅" else "☑️", w, titles[t("e") ?: ""], LogGo.Todos)
            }
            2103 -> if (t("k") == "2110") LogItem(e, "💬", "commented on an expense", short(e.content, 200), t("e")?.let(LogGo::Expense))
                else LogItem(e, "💬", "commented on a to-do", short(e.content, 200), LogGo.Todos)
            9000 -> LogItem(
                e, "👋", if (e.tags.any { it.size >= 3 && it[0] == "p" && it[2] == "admin" }) "made someone an admin" else "added someone",
                t("p")?.let(name), LogGo.Members,
            )
            9001 -> LogItem(e, "🚪", "removed someone", t("p")?.let(name), LogGo.Members)
            9021 -> LogItem(e, "🙋", "asked to join", short(e.content, 200))
            9022 -> LogItem(e, "🚪", "left")
            9002 -> LogItem(e, "⚙️", "changed the channel", listOfNotNull(t("name"), t("about")).filter { it.isNotEmpty() }.joinToString(" · ") { short(it, 120) })
            9007 -> LogItem(e, "✨", if (pod) "created the group" else "created the channel")
            1985 -> {
                val l = e.tags.firstOrNull { it.isNotEmpty() && it[0] == "l" }?.getOrNull(1) ?: ""
                if (t("L") == "#t") LogItem(e, "#", "changed the pinned topics")
                else LogItem(
                    e, if (l == "pinned" || l == "unpinned") "📌" else if (l == "attended") "✅" else "🏷",
                    LABEL_WORDS[l] ?: "labelled something $l", t("p")?.let(name), toMessage,
                )
            }
            30078 -> {
                val d = t("d") ?: ""
                if (d.startsWith("seen:")) null else LogItem(e, "⚙️", "changed a setting", d)
            }
            31922, 31923 -> {
                val meeting = e.tags.any { it.size >= 2 && it[0] == "t" && it[1] == "meeting" }
                LogItem(e, if (meeting) "👥" else "📅", if (meeting) "set the meeting" else "set the event", t("title"))
            }
            31925 -> LogItem(e, "📅", "answered " + when (t("status")) { "accepted" -> "going"; "declined" -> "can't go"; else -> "maybe" })
            else -> LogItem(e, "•", "kind ${e.kind}")
        }
    }
}

/** The to-dos of a place that were deleted: a 9005, their author's kind 5, or their author's own 2101 `delete`. */
fun World.goneTodos(groupId: String): Set<String> {
    val steps = taskEventsOf(groupId)
    val authors = steps.filter { it.kind == 2100 }.associate { it.id to it.pubkey }
    return authors.keys.filter { it in deleted }.toSet() +
        steps.filter { it.kind == 2101 && it.id !in deleted && it.t("action") == "delete" && authors[it.t("e")] == it.pubkey }.mapNotNull { it.t("e") }
}

/**
 * MSG-24 (the web's `wordless`): the log says that something was posted, never what a deleted thing said. True for an event that was
 * deleted (an event also by its address), for a deleted to-do, and for what edits or comments on one of those.
 */
fun World.wordless(groupId: String): (Event) -> Boolean {
    val todos = goneTodos(groupId)
    fun gone(id: String?) = id != null && (id in deleted || id in todos)
    return { e ->
        gone(e.id) || ((e.kind == World.EDIT_KIND || e.kind in 2101..2103) && gone(e.t("e"))) ||
            (e.kind in 30000..39999 && "${e.kind}:${e.pubkey}:${e.t("d") ?: ""}" in deleted)
    }
}

/** Everything that happened in a channel, newest first (at most LIMIT lines). */
fun World.channelLog(groupId: String, limit: Int = 1000): List<LogItem> {
    val titles = tasks(groupId).associate { it.id to it.title }
    // a Private group takes no requests: its 9021s are never shown (SPEC 19.59)
    val noRequests = group(groupId)?.isPrivate == true
    val pod = World.typeOfId(groupId) == ChannelType.POD
    val silent = wordless(groupId)
    return groupEventsSorted(groupId).asReversed().asSequence()
        .filter { !(noRequests && it.kind == 9021) }
        .mapNotNull { (if (it.kind == 5 || it.kind == 9005) deletionLine(it) else ChannelLog.item(it, titles, pod) { pk -> displayName(pk) })?.let { l -> if (silent(it)) l.wordless() else l } }
        .take(limit).toList()
}

/**
 * A 9005 as one line after who did it ([logWho]): "deleted a message by Ana" (the belfry's docs/moderation.md, "The Activity log";
 * as iOS). Its `by` counts only from the groups key; any other 9005 names its own signer. Null: one `part` of a larger deletion, or
 * the belfry's own housekeeping (the groups key without a `by`). An author's own kind 5 reads the same: "deleted their message".
 */
fun World.deletionLine(e: Event): LogItem? {
    if (e.kind == 5) return ownDeletionLine(e)
    if (e.tags.any { it.firstOrNull() == "part" }) return null
    val key = ctx.groupsKey?.takeIf { it.isNotEmpty() }
    val by = if (key != null && e.pubkey == key) CardAuthors.by(e, key) ?: return null else e.pubkey
    val p = e.t("p")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }
    val thread = e.t("thread") == "1"
    // a calendar event, a file link: no word for it
    val what = if (thread) "thread" else thing(e.t("k") ?: "9") ?: return LogItem(e, "🗑", "deleted something")
    val a = (if (what == "edit") "an " else "a ") + what
    val text = when {
        p == null -> "deleted $a"
        p == by -> "deleted ${if (by == me) "your" else "their"} $what"
        // an e-mail's card, or a line of the belfry's own: the event says which, while it is held here
        p == key -> {
            val held = e.t("e")?.let { id -> groupEventsSorted(e.t("h") ?: "").firstOrNull { it.id == id } }
            val mail = held == null || held.t("mail-from") != null || held.t("client")?.startsWith("belfry-mail") == true
            if (thread) "deleted a thread" else if (mail) "deleted an e-mail" else "deleted $a by ${ctx.communityName.ifEmpty { "the belfry" }}"
        }
        p == me -> "deleted your $what"
        // "Somebody", "An agent", "Guest" for one without a name: small inside a sentence
        else -> "deleted $a by " + displayName(p).let { n -> if (realName(p).isEmpty()) n.lowercase() else n }
    }
    return LogItem(e, "🗑", text)
}

/** What a deletion of kind K names; null for a kind the log has no word for. */
private fun thing(k: String): String? = when (k) {
    "9", "1111" -> "message"; "2100" -> "to-do"; "2103" -> "comment"; "7" -> "reaction"; "1010" -> "edit"; "30023" -> "note"
    else -> null
}

/** A kind 5: its author's own thing, by its `k`, else by the event while it is held here. Somebody else's thing: it deleted nothing, no line. */
private fun World.ownDeletionLine(e: Event): LogItem? {
    val held = e.t("e")?.let { id -> groupEventsSorted(e.t("h") ?: "").firstOrNull { it.id == id } }
    if (held != null && held.pubkey != e.pubkey) return null
    val k = e.t("k") ?: held?.kind?.toString() ?: e.t("a")?.substringBefore(':')
    val whose = if (e.pubkey == me) "your" else "their"
    return LogItem(e, "🗑", when {
        k == "7" -> "took back a reaction"
        k == null -> "deleted $whose message"
        else -> thing(k)?.let { "deleted $whose $it" } ?: "deleted something" // a file link, …
    })
}

/** Who a log line is by ([realAuthor]: a printed card's claimer, not the groups key that signed for them). */
fun World.logWho(groupId: String, e: Event): String = logWho(groupId, realAuthor(e))

/** Who a log line is by: the relay signs joins and channel changes itself, so its key reads as the community. */
fun World.logWho(groupId: String, pubkey: String): String =
    if (pubkey != me && pubkey == metaAuthors[groupId] && ctx.communityName.isNotEmpty()) ctx.communityName else displayName(pubkey)

/** The latest 20 to-dos (web `latestTasks`): the open ones first, then the done ones; newest first in each. */
fun latestTasks(tasks: List<Task>): List<Task> {
    val recent = tasks.sortedByDescending { it.at }.take(20)
    return recent.filter { !it.done } + recent.filter { it.done }
}

/** An event as indented JSON, for the Log's "Inspect the Nostr event" (developer mode). */
fun Event.prettyJson(): String {
    fun q(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()
    val lines = tags.joinToString(",\n") { tag -> "    [" + tag.joinToString(", ") { q(it) } + "]" }
    return buildString {
        append("{\n")
        append("  \"id\": ${q(id)},\n")
        append("  \"pubkey\": ${q(pubkey)},\n")
        append("  \"created_at\": $createdAt,\n")
        append("  \"kind\": $kind,\n")
        append("  \"tags\": [" + (if (tags.isEmpty()) "" else "\n$lines\n  ") + "],\n")
        append("  \"content\": ${q(content)}")
        if (sig.isNotEmpty()) append(",\n  \"sig\": ${q(sig)}")
        append("\n}")
    }
}
