package sh.belfry.core.model

/**
 * New message over all communities (the web's src/multi/NewMessage.tsx; boards multi/new-message): who was picked, of which community,
 * and whether they can write together. One: the conversation. Several of one community: a group there.
 */
object NewMessage {
    enum class Kind { MEMBER, OUTSIDE, MAIL }
    /** [account]: the account it is written from; [id]: a key, or an e-mail address; [line]: under the name instead of the community's. */
    data class Pick(val account: String, val community: String, val kind: Kind, val id: String, val name: String, val guest: Boolean = false, val line: String? = null) {
        val key get() = "$account $id"
        val conv get() = when (kind) { Kind.MEMBER -> "n:"; Kind.OUTSIDE -> sh.belfry.core.dm.Outside.PREFIX; Kind.MAIL -> "m:" } + id
        val first get() = if (name.contains('@')) name else sh.belfry.core.typing.Typing.firstName(name)
    }
    /** Why they can't write together; [swap]: the same name in the other's community, maybe the one that was meant. */
    data class Stop(val words: String, val swap: Pair<Pick, Pick>? = null)

    fun and(l: List<String>): String = if (l.size < 2) l.joinToString("") else l.dropLast(1).joinToString(", ") + " and " + l.last()

    fun stop(chosen: List<Pick>, contacts: List<Pick>, mayMakeGroups: (String) -> Boolean): Stop? {
        if (chosen.size < 2) return null
        chosen.firstOrNull { it.kind != Kind.MEMBER }?.let {
            return Stop(if (it.kind == Kind.MAIL) "An e-mail address can’t be added to a group yet." else "${it.first} is outside your communities and can’t be added to a group yet.")
        }
        val homes = chosen.groupBy { it.account }
        if (homes.size > 1) {
            val by = homes.values.map { l -> "${and(l.map { it.first })} ${if (l.size > 1) "are" else "is"} in ${l[0].community}" }
            val swap = homes.keys.firstNotNullOfOrNull { a ->
                chosen.filter { it.account != a }.firstNotNullOfOrNull { p -> contacts.firstOrNull { it.account == a && it.name == p.name && chosen.none { c -> c.key == it.key } }?.let { p to it } }
            }
            return Stop(by.joinToString(", ") + ". A group across communities isn’t possible yet.", swap)
        }
        return if (mayMakeGroups(chosen[0].account)) null else Stop("You are a guest in ${chosen[0].community} and can’t make a group there.")
    }

    private val MAIL = Regex("^[^@\\s]+@[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,}$")
    fun isMail(a: String) = MAIL.matches(a)
}
