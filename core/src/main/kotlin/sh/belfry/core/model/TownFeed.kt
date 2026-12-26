package sh.belfry.core.model

/** Town as one conversation (docs/panes.md): what is said in all the town's channels, by time; each channel stays what it is. */
data class TownSaid(val channel: Group, val m: Message)

/** The channels Town mixes: the town's own, not archived, that I can read. */
fun World.townFeedChannels(): List<Group> = (if (amGuest) guestChannels() else townChannels()).filter { !isArchived(it.id) && maySee(it.id) }

/** The newest [limit] messages of [channels], oldest first; e-mails and a printed card's first line stay in their channel. */
fun World.townFeed(channels: List<Group>, limit: Int): List<TownSaid> {
    val out = ArrayList<TownSaid>()
    for (g in channels) {
        val mail = mailThreads(g.id).of
        val list = messages(g.id)
        var n = 0
        for (i in list.indices.reversed()) {
            if (n >= limit) break
            val m = list[i]
            if (m.id in mail || cardLine(g.id, m) != null) continue
            out.add(TownSaid(g, m)); n++
        }
    }
    out.sortWith(compareBy<TownSaid> { it.m.at }.thenBy { it.m.id })
    return if (out.size <= limit) out else out.subList(out.size - limit, out.size).toList()
}

/** Where a message under "All" goes: the Town square; for who isn't in it, their own channel there (its name is then said). Null: no field. */
fun World.townWriteIn(channels: List<Group>): Group? {
    fun mayWrite(g: Group) = !isLocked(g.id) && !readOnlyClosed(g) && (!amGuest || me in g.members)
    return channels.firstOrNull { it.id == "general" && mayWrite(it) } ?: channels.firstOrNull { me in it.members && mayWrite(it) }
}
