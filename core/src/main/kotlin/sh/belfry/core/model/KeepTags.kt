package sh.belfry.core.model

import sh.belfry.core.nostr.Tag

/**
 * Saving an event or a ticket again keeps what the form doesn't know: an event's parent, a second link, tags of a later app
 * (belfry and osv, 24 Dec 2026). A port of the web's src/core/keeptags.ts (open-belfry/chat 0bf72cd): change both together.
 */
object KeepTags {
    /** Said about one save only, never carried into the next: the app's name, and "mail the people going" with what changed. */
    val ONCE = setOf("client", "notify", "changed")

    /** A group's metadata as this app models it (and what belongs to the event alone: `d`, `h`, `-`, the app's name). */
    private val GROUP_KNOWN = setOf("d", "h", "-", "client", "name", "about", "picture", "open", "closed", "public", "private", "prompt", "vouches", "archived", "t", "expenses")

    /** What a 39000 (CUR) holds beyond that: the relay replaces the whole metadata with each 9002, so one without these would drop them. (Of its own the relay adds only `d`: seen on a real one, 28 Dec 2026.) */
    fun ofGroup(cur: List<Tag>): List<Tag> = cur.filter { !it.firstOrNull().isNullOrEmpty() && it[0] !in GROUP_KNOWN }

    /**
     * [cur], the newest version's tags, with only what the host changed: [before] and [after] are the tags the form writes for
     * what it showed and for what it says now. A field that reads the same keeps its tags as they are, whatever they hold; a
     * changed one is replaced where it stood. [many]: names that can stand several times (the form shows one: only that one is
     * touched). [together]: names that mean something only as a set.
     */
    fun of(cur: List<Tag>, before: List<Tag>, after: List<Tag>, many: Set<String> = emptySet(), together: List<List<String>> = emptyList()): List<Tag> {
        val out = cur.filter { it.firstOrNull() !in ONCE }.toMutableList()
        val sets = together + (before + after).mapNotNull { it.firstOrNull() }.distinct().filter { n -> together.none { n in it } }.map { listOf(it) }
        for (names in sets) {
            val was = before.filter { it.firstOrNull() in names }
            val now = after.filter { it.firstOrNull() in names }.toMutableList()
            if (was == now) continue
            if (names[0] in many) {
                fun same(a: Tag, b: Tag) = a.firstOrNull() == b.firstOrNull() && a.getOrNull(1) == b.getOrNull(1)
                for (t in was) {
                    val i = out.indexOfFirst { same(it, t) }
                    if (i < 0 || now.any { it.getOrNull(1) == t.getOrNull(1) }) continue
                    out.removeAt(i)
                    if (now.isNotEmpty()) out.add(i, now.removeAt(0))
                }
                for (t in now) if (out.none { same(it, t) }) out.add(t)
            } else {
                val i = out.indexOfFirst { it.firstOrNull() in names }
                out.removeAll { it.firstOrNull() in names }
                out.addAll(if (i < 0) out.size else minOf(i, out.size), now)
            }
        }
        return out
    }
}
