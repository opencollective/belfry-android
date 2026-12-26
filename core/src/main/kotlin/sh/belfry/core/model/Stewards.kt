package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.nostr.s

/*
 * Who runs a closed group (server docs/checkin.md "Who runs a closed group", MOD-9…11; Home canvas groups/steward-outside,
 * -outside-hold, -outside-delete, -none). Two kinds of action:
 * - running it (settings, requests to join, roles, inviting as a steward, its mail, its printed card): in a closed group that
 *   is not an event's, only its OWN stewards (its creator + stewards by role, never the relay's 39001); elsewhere as before;
 * - keeping the belfry safe (delete a message, remove a person, archive, delete an empty group, retire a card): the group's
 *   stewards and the belfry's stewards.
 */

/** I run G: its own stewards in a closed group, an event's hosts in its chat (EV-14), whoever may admin it anywhere else (open groups). */
fun World.runs(g: Group?): Boolean {
    if (g == null) return false
    if (g.isEvent) return runsClosed(g)
    if (g.closed) return me in g.ownStewards
    return canAdmin(g)
}

fun World.runs(groupId: String): Boolean = runs(group(groupId))

/** I have the safety actions in G: its stewards and the belfry's (delete a message, remove someone, archive, delete it empty). */
fun World.keepsSafe(g: Group?): Boolean = g != null && (runs(g) || canAdmin(g))

/** A belfry steward in a closed group they don't run: the safety actions only, under "As a steward of <community>". */
fun World.stewardOutside(g: Group?): Boolean = g != null && g.closed && !g.isEvent && isCommunityAdmin && !runs(g)

/** I may delete someone else's message M in G for everyone (`POST /message-delete`): only with the safety actions. */
fun World.mayDeleteOthers(groupId: String, m: Message): Boolean =
    m.pubkey != me && !isPending(m.id) && keepsSafe(group(groupId)) && !amGuest

/** I may take [pubkey] out of G: the safety actions, never its creator (409 `always_admin`), never myself here. */
fun World.mayRemoveFrom(g: Group, pubkey: String): Boolean =
    keepsSafe(g) && pubkey != me && !(g.closed && !g.isEvent && pubkey == g.creator)

/**
 * What the belfry says of my powers in a group (`POST /api/v1/group-powers {"channel"}`): `runs`, `safety`, `appoint` (a belfry
 * steward may appoint one of its members now: no steward of it holds a pass), `stewards` (who runs it).
 */
data class GroupPowers(val channel: String, val closed: Boolean, val runs: Boolean, val safety: Boolean, val appoint: Boolean, val stewards: List<String>) {
    companion object {
        fun parse(o: JsonObject?): GroupPowers? {
            val c = o?.s("channel") ?: return null
            fun b(k: String) = (o[k] as? JsonPrimitive)?.content == "true"
            val st = (o["stewards"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.length == 64 } } ?: emptyList()
            return GroupPowers(c, b("closed"), b("runs"), b("safety"), b("appoint"), st)
        }
    }
}

/** What the device can tell alone: no steward of a closed group is one of its members any more (the belfry decides for good). */
fun World.noStewardHere(g: Group): Boolean = g.closed && !g.isEvent && g.ownStewards.none { it in g.members }

/** Every word of the two-part stewards boards. */
object StewardText {
    fun section(community: String) = "As a steward of ${community.ifBlank { "the belfry" }}"
    const val REMOVE = "Remove someone"
    fun archive(g: Group) = if (g.isPod) "Archive this group" else "Archive this channel"
    fun delete(g: Group) = if (g.isPod) "Delete this group" else "Delete this channel"
    fun upTo(names: List<String>): String =
        if (names.isEmpty()) "Settings, requests to join and invites are up to the group's stewards."
        else "Settings, requests to join and invites are up to the group's stewards: ${names.joinToString(", ")}."
    const val NONE_TITLE = "No steward left"
    fun noneText(g: Group) = "${g.name} has nobody to run it. Pick one of its members."
    const val APPOINT = "Appoint a steward"
    const val AFTER_APPOINT = "Once appointed, the new steward runs the group: settings, requests to join and invites."
    fun deleteTitle(author: String) = "Delete $author's message for everyone?"
    fun deleteText(community: String, authorFirst: String, g: Group) =
        "You're a steward of ${community.ifBlank { "the belfry" }}. $authorFirst is not told; ${g.name}'s Activity log shows that you deleted it."
    fun deleteTextSteward(authorFirst: String, place: String) = "$authorFirst is not told; $place's Activity log shows that you deleted it."
    const val DELETE_EMPTY_ONLY = "Only a group nobody wrote in can be deleted. Archive it instead."
    fun deleteGroupTitle(g: Group) = "Delete ${g.name}?"
    const val DELETE_GROUP_TEXT = "Nobody wrote in it. It leaves the belfry for everyone."
}
