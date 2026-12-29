package sh.belfry.core.model

import sh.belfry.core.nostr.Tag

// Groups: open, closed, private (SPEC 19.59; collective-belfry docs/one-shape.md "Groups: open,
// closed, private (2026-11-22)"; canvas groups/new, groups/new-pick, groups/settings-closed).
//
// | Choice  | In the form           | On the 9007 / 9002   |
// | Open    | Any member can join   | `open`, `public`     |
// | Closed  | Members apply to join | `closed`, `public`   |
// | Private | Only invited people   | `closed`, `private`  |
//
// The app filters Private groups itself (never relies on the relay): one I'm not in is in no list,
// card, count or search; its 9021s are never shown or answered; it has no Apply / Join.

/** Who can join a group: the three choices of the New group form and of the group's Settings. */
enum class GroupJoin(val key: String, val label: String, val sub: String) {
    OPEN("open", "Open", "Any member can join"),
    CLOSED("closed", "Closed", "Members apply to join"),
    PRIVATE("private", "Private", "Only invited people");

    val closed: Boolean get() = this != OPEN
    val isPrivate: Boolean get() = this == PRIVATE

    /** PRIV-55, under the choice in New group: only Private limits reading; Closed says who joins and writes. */
    fun reads(community: String): String = if (isPrivate) "Only the people in it can read it." else "Every member of ${community.ifEmpty { "this belfry" }} can read it."

    /** The access a new group is made with: a new Closed group starts with no question (its Settings add one). */
    fun access(): PodAccess = PodAccess(closed = closed, isPrivate = isPrivate)

    companion object {
        /** ENC-114: the belfry refuses it too (409 always_private). */
        const val STAYS = "A private group stays private"

        /** What G's settings offer. */
        fun choices(g: Group): List<GroupJoin> = if (g.isPrivate) listOf(PRIVATE) else entries

        fun of(g: Group): GroupJoin = when { g.isPrivate -> PRIVATE; g.closed -> CLOSED; else -> OPEN }

        /** Is a group with these members hidden from ME? A Private one I'm not in (member, admin or a guest let in). */
        fun hides(isPrivate: Boolean, me: String, members: Set<String>, admins: Set<String>, reading: Set<String> = emptySet()): Boolean =
            isPrivate && me !in members && me !in admins && me !in reading

        /** The 9007 / 9002 tags for who can join (NIP-29 `open|closed` + `public|private`; no belfry tag, never `hidden`). */
        fun tags(closed: Boolean, isPrivate: Boolean): List<Tag> = when {
            isPrivate -> listOf(listOf("closed"), listOf("private"))
            closed -> listOf(listOf("closed"), listOf("public"))
            else -> listOf(listOf("open"), listOf("public"))
        }
    }
}

/** Can people ask to join G (an Apply / Ask to join)? Closed and not Private. */
fun Group.takesRequests(): Boolean = closed && !isPrivate

/** The belfry's members I can add to a new group: the directory (no guests, no agents, no one removed), me left out, by name. */
fun World.pickableMembers(): List<String> =
    memberKeys().filter { it != me }.sortedWith(compareBy({ displayName(it).lowercase() }, { it }))

/** Members whose name has every word of QUERY (case and accents folded). */
fun World.pickableMembers(query: String): List<String> {
    val words = java.text.Normalizer.normalize(query.lowercase(), java.text.Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        .split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return pickableMembers()
    return pickableMembers().filter { pk ->
        val hay = java.text.Normalizer.normalize(displayName(pk).lowercase(), java.text.Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        words.all { hay.contains(it) }
    }
}

/** Add PUBKEYS to group ID: one 9000 each, `["p", <pubkey>, "member"]`, by an admin of the group (its creator). */
fun Actions.addMembers(id: String, pubkeys: List<String>): List<Draft> = pubkeys.distinct().map { admit(id, it) }

/**
 * PRIV-55: who can read G, in one sentence, wherever that is said. The groups relay hides a place from the belfry's members only
 * when it is `private`; `closed` limits who joins and who writes.
 */
fun World.whoReads(g: Group): String =
    if (g.isPrivate) "The people in this group can read it." else "Every member of ${ctx.communityName.ifEmpty { "this belfry" }} can read it."

/** The menu's "who can read" row of a place that isn't encrypted, and what stands behind it (UI-89; the web's `visibilityText`). */
data class WhoReadsText(val title: String, val lines: List<String>, val address: String?)
const val READ_MEMBERS = "Only members can read this"
fun World.whoReadsText(g: Group): WhoReadsText {
    val page = webPage(g)?.takeIf { it.on && it.slug.isNotEmpty() }?.let { ctx.domain + "/" + it.slug }
    val lines = ArrayList<String>()
    if (isPublicChannel(g)) {
        lines += "Everything posted here is public: anyone can read it" + (page?.let { " at $it." } ?: ".")
        lines += if (webPage(g)?.posts in setOf("proposal", "event")) "Members post here; people from outside read." else "People from outside can open a thread there; members answer here."
        return WhoReadsText("Public", lines, page)
    }
    lines += whoReads(g)
    if (g.closed && !g.isPrivate) lines += "Only the people in this ${if (g.isPod) "group" else "channel"} can write."
    if (page != null) lines += "People from outside can open a thread at $page: they see only their own."
    if (publicPeriods(g).isNotEmpty()) lines += "What was posted while it was public stays readable at ${page ?: ctx.domain}."
    return WhoReadsText(READ_MEMBERS, lines, null)
}
