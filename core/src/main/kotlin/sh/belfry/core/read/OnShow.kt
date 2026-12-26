package sh.belfry.core.read

import sh.belfry.core.crypto.Bech32
import sh.belfry.core.model.Message
import sh.belfry.core.model.World

/**
 * What counts as read in a feed that mixes channels (docs/panes.md rule 11; vectors/read-on-show.json, shared with the web and
 * the iPhone): a channel up to the newest of ITS messages that stood on show for a second, the app in front and nothing over the
 * feed; never past a message that names me and wasn't on show, and never back.
 */
class OnShow {
    /** One message as drawn now: its height and how much of it is inside the list, in the same unit as the list's height. */
    data class Drawn(val id: String, val height: Int, val visible: Int)

    private val since = HashMap<String, Long>()
    private val done = LinkedHashSet<String>()
    /** Every message that stood on show long enough since this feed opened. */
    val seen: Set<String> get() = done

    /** The feed as it is at [nowMs]. [front]: the app in front and nothing over the feed. Returns what has now been on show for a second. */
    fun look(nowMs: Long, front: Boolean, viewport: Int, drawn: List<Drawn>): List<String> {
        val here = if (front) drawn.filter { onShow(it, viewport) }.map { it.id } else emptyList()
        since.keys.retainAll(here.toSet())
        val out = ArrayList<String>()
        for (id in here) {
            val from = since.getOrPut(id) { nowMs }
            if (nowMs - from >= STAY_MS && done.add(id)) out.add(id)
        }
        return out
    }

    companion object {
        const val STAY_MS = 1_000L

        /** Half of it, or half the list's height for a long one. */
        fun onShow(d: Drawn, viewport: Int): Boolean = d.visible > 0 && (d.visible * 2 >= d.height || d.visible * 2 >= viewport)

        /**
         * Up to where [group] is read, [seen] being what stood on show: its newest one of those, held back by an older one that
         * names me and didn't. Asked again whenever something more was seen: that one may have been the one holding back. Null:
         * nothing new to mark.
         */
        fun mark(w: World, r: ReadState, group: String, seen: Set<String>, now: Long): Long? {
            val npub = "nostr:" + runCatching { Bech32.npub(w.me) }.getOrDefault("-")
            val list = w.messages(group)
            var at = list.lastOrNull { it.id in seen }?.ev?.createdAt ?: return null
            // oldest first: the first one missed is where it stops
            for (m in list) {
                if (m.ev.createdAt > at) break
                if (m.id !in seen && namesMe(m, w.me, npub) && Unread.mentionIsNew(r, m.ev, now)) { at = m.ev.createdAt - 1; break }
            }
            return at.takeIf { it > r.readUpTo('c', group, now) }
        }

        private fun namesMe(m: Message, me: String, npub: String): Boolean =
            m.ev.pubkey != me && (m.ev.tags.any { it.size > 1 && it[0] == "p" && it[1] == me } || m.ev.content.contains(npub))
    }
}
