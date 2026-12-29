package sh.belfry.core.model

/**
 * How many PEOPLE are in a group or channel (Xavier, 2026-12-26: "number of people in top header is wrong"): its members without
 * the agents, and without who only posted since the relay's newest list ([Group.members] takes them in, vectors/groups.json: the
 * belfry's own keys post too).
 */
fun World.peopleIn(g: Group): Int {
    val list = ofKind(39002).filter { it.tag("d") == g.id }.maxByOrNull { it.createdAt }
    val listed = list?.tags?.filter { it.size >= 2 && it[0] == "p" }?.mapTo(HashSet()) { it[1] }
    if (listed != null) for (e in groupEventsSorted(g.id)) if (e.kind == 9000 && e.createdAt >= list.createdAt) e.tag("p")?.let(listed::add)
    return g.members.count { !isAgent(it) && (listed == null || it in listed) }
}

/** The agents among its members. */
fun World.agentsIn(g: Group): Int = g.members.count { isAgent(it) }

object HeadCount {
    fun words(n: Int): String = if (n == 1) "1 person" else "$n people"
    /** Over the list of members: "1 person · 6 agents". */
    fun both(people: Int, agents: Int): String = words(people) + " · " + agents(agents)
    fun agents(n: Int): String = if (n == 1) "1 agent" else "$n agents"
}
