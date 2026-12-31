package sh.belfry.core.dm

import sh.belfry.core.model.World
import sh.belfry.core.model.fold
import sh.belfry.core.model.plainLine

/** The search of Messages (docs/panes.md): a conversation by whom it is with (an e-mail also by its subject), else by the words of a message. On this phone only. */
object MessagesSearch {
    private const val BEFORE = 24

    /** The conversations found → the line to show: null, found by its name; else the newest message with the words. */
    fun find(dms: DmSnapshot, world: World, query: String): Map<String, String?> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String?>()
        for (r in dms.messagesRows) {
            val t = r.thread
            val names = if (r.notes) sh.belfry.core.model.Notes.TITLE else dms.convName(r.conv, world) + if (dms.isMail(r.conv)) " " + dms.threadName(r.conv) else ""
            if (q in fold(names)) out[r.conv] = null
            else if (t != null) dms.thread(r.conv).asReversed().firstOrNull { q in fold(it.text) }?.let { out[r.conv] = (if (it.mine) "You: " else "") + around(world.plainLine(it.text), q) }
        }
        return out
    }

    /** TEXT on one line, from a little before the words: they are on the row whatever stands before them. */
    internal fun around(text: String, q: String): String {
        val line = text.replace(Regex("\\s+"), " ").trim()
        val at = fold(line).let { if (it.length == line.length) it.indexOf(q) else -1 }
        if (at <= BEFORE) return line
        return "…" + line.substring(line.indexOf(' ', at - BEFORE).let { if (it in 0 until at) it + 1 else at - BEFORE })
    }
}
