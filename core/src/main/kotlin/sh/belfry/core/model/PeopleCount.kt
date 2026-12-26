package sh.belfry.core.model

/** How many PEOPLE are in a group or channel: its members without the agents (Xavier, 2026-12-26: "number of people in top header is wrong"). */
fun World.peopleIn(g: Group): Int = g.members.count { !isAgent(it) }

object HeadCount {
    fun words(n: Int): String = if (n == 1) "1 person" else "$n people"
    /** Over the list of members: "1 person · 6 agents". */
    fun both(people: Int, agents: Int): String = words(people) + " · " + if (agents == 1) "1 agent" else "$agents agents"
}
