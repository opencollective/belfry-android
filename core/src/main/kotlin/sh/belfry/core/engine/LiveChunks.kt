package sh.belfry.core.engine

/**
 * One target's live subscription sent as chunks of at most [Session.MAX_FILTERS_PER_REQ] filters (the community relay's
 * max_filters). It counts as answered only when EVERY chunk has its EOSE, and as the member's whole view (the late-AUTH
 * rule: marks and catch-up move only then) only when every chunk's EOSE came after NIP-42. After AUTH the relay is sent
 * every chunk again, so a public-only round is followed by a whole one. A CLOSED reopens its own chunk only.
 */
internal class LiveChunks {
    private val lock = Any()
    private var ids: List<String> = emptyList()
    private val answered = HashSet<String>()
    private val answeredAuthed = HashSet<String>()

    /** New REQs for IDS (a new round); returns how many chunks there were before (to CLOSE the ones left over). */
    fun start(newIds: List<String>): Int = synchronized(lock) {
        val before = ids.size
        ids = newIds
        answered.clear()
        answeredAuthed.clear()
        before
    }

    /**
     * An EOSE on SUB. Null while some chunk has not answered in this round; once all have, whether every answer came
     * after NIP-42, and a new round begins.
     */
    fun eose(sub: String, authed: Boolean): Boolean? = synchronized(lock) {
        if (sub !in ids) return@synchronized null
        answered.add(sub)
        if (authed) answeredAuthed.add(sub) else answeredAuthed.remove(sub)
        if (!answered.containsAll(ids)) return@synchronized null
        val all = answeredAuthed.containsAll(ids)
        answered.clear()
        answeredAuthed.clear()
        all
    }

    /** SUB was CLOSED and is asked again: its index in a subscription of PARTS chunks, or null (send them all again). */
    fun reopening(sub: String, parts: Int): Int? = synchronized(lock) {
        val i = ids.indexOf(sub)
        if (i < 0 || ids.size != parts) return@synchronized null
        answered.remove(sub)
        answeredAuthed.remove(sub)
        i
    }
}
