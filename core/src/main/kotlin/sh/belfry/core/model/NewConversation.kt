package sh.belfry.core.model

import sh.belfry.core.dm.DmThread
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.net.DirMember

/**
 * New message's lists (iOS NewConversation.lists, f3b3207; Xavier 2026-12-08): my agents, then the people of my
 * latest one-to-one conversations (at most 5), then every member of the belfry (the directory, members only, plus
 * any profile known here that is neither a guest nor an agent), all of them. Never me, never someone taken out,
 * never a nameless key.
 */
object NewConversation {
    /** Someone in the list: a name (never a key) and a second line (an address, "Your agent"). */
    data class Pick(val pubkey: String, val name: String, val line: String?)

    data class Lists(val agents: List<Pick>, val recent: List<Pick>, val members: List<Pick>)

    const val RECENT = 5
    const val YOUR_AGENT = "Your agent"

    fun lists(w: World, threads: List<DmThread>, directory: List<DirMember>, skip: Set<String> = emptySet()): Lists {
        val me = w.me
        val gone = w.removedSilent
        fun pick(pk: String, fallback: String = "", line: String? = null): Pick? {
            if (pk == me || pk in gone || pk in skip) return null
            val n = w.realName(pk).takeIf { it.isNotEmpty() && it != pk && !it.startsWith("npub1") } ?: fallback
            if (n.isEmpty()) return null
            return Pick(pk, n, line ?: w.profiles[pk]?.nip05?.takeIf { it.isNotEmpty() })
        }
        val byName = compareBy<Pick>({ fold(it.name) }, { it.pubkey })
        val dirAgents = directory.firstOrNull { it.pubkey == me }?.agents.orEmpty()
        val agentKeys = (w.ctx.agents.filterValues { it == me }.keys + dirAgents.map { it.first }).toSet()
        val agents = agentKeys.mapNotNull { pk -> pick(pk, dirAgents.firstOrNull { it.first == pk }?.second.orEmpty(), YOUR_AGENT) }.sortedWith(byName)

        val seen = HashSet<String>()
        val members = ArrayList<Pick>()
        for (m in directory) {
            if (m.pubkey in seen || w.isGuest(m.pubkey) || w.isAgent(m.pubkey)) continue
            pick(m.pubkey, m.name)?.let { members.add(it); seen.add(m.pubkey) }
        }
        for ((pk, p) in w.profiles) {
            if (pk in seen || (p.name.isNullOrEmpty() && p.nip05.isNullOrEmpty()) || w.isGuest(pk) || w.isAgent(pk)) continue
            pick(pk)?.let { members.add(it); seen.add(pk) }
        }
        members.sortWith(byName)

        val notes = Notes.conv(me)
        val recent = ArrayList<Pick>()
        for (t in threads.filter { it.conv != notes && !MailThreads.isMail(it.conv) }.sortedByDescending { it.last.at }) {
            val others = MailThreads.peers(t.conv).filter { it != me }
            val pk = others.singleOrNull() ?: continue
            if (pk in agentKeys || recent.any { it.pubkey == pk }) continue
            pick(pk)?.let { recent.add(it) }
            if (recent.size == RECENT) break
        }
        return Lists(agents, recent, members)
    }

    /** Typed text Q finds P by name or by its second line (an address). */
    fun hit(p: Pick, q: String): Boolean = q.isEmpty() || fold(p.name).contains(q) || (p.line?.lowercase()?.contains(q) ?: false)
}
