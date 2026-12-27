package sh.belfry.core.read

/**
 * When what stands at the end of a conversation, a thread or the list of mentions is read (docs/panes.md rule 11, the
 * "conversations" of vectors/read-on-show.json): opened by the person, as soon as it shows; uncovered, or the app back in front,
 * a second later, counted from zero each time.
 */
class PaneShow {
    private var opened = false
    private var since: Long? = null
    private var reading = false

    /** The screen as it is at [nowMs]. [shows]: enough of it is out and the app is in front. [open]: the person opens it now. */
    fun look(nowMs: Long, shows: Boolean, open: Boolean = false): Boolean {
        if (open) opened = true
        if (!shows) { since = null; reading = false; return false }
        val from = since ?: nowMs.also { since = it }
        if (opened || nowMs - from >= OnShow.STAY_MS) reading = true
        opened = false
        return reading
    }
}
