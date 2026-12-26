package sh.belfry.core.enc

/**
 * Group keys in key packs (the lead and belfry-encryption, 2026-12-26; vectors/group-key-packs.json, made here): a pack holds only
 * keys of groups the account is in now, and one received is set aside until the group's member list was read whole.
 */
enum class InGroup {
    IN,
    /** A complete answer: the group is there and its list doesn't name me, or isn't shown to me (the relay keeps it from who isn't in). */
    OUT,
    /** A complete answer with nothing at all about the group. */
    SILENT,
    /** No complete answer (no connection, not signed in, cut short), or the relay's own key isn't known. */
    UNKNOWN;

    companion object {
        /** COMPLETE: the relay answered to the end on the signed-in connection. THERE: it gave the group's 39000. MEMBERS: its newest 39002, if any. Both signed by the relay. */
        fun of(complete: Boolean, there: Boolean, members: Set<String>?, me: String): InGroup = when {
            !complete -> UNKNOWN
            members != null -> if (me in members) IN else OUT
            there -> OUT
            else -> SILENT
        }

        /** The groups whose keys go in a pack; null: one can't be known now, so nothing is shared yet ("try again"). */
        fun given(groups: Map<String, InGroup>): Set<String>? = if (groups.values.any { it == UNKNOWN }) null else groups.filterValues { it == IN }.keys
    }
}
