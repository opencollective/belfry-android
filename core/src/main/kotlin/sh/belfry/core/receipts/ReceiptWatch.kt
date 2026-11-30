package sh.belfry.core.receipts

import sh.belfry.core.model.World
import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendMarks
import sh.belfry.core.outbox.SendPlace

/**
 * Which groups' receipts the groups relay sends live (receipts.md §2, the lead 2026-11-30): the channels on screen,
 * plus the channels where a message of mine from the last [RECENT_S] is not blue yet; never a group of more than
 * [Receipts.MAX_MEMBERS] (no receipts there). One filter `{kinds:[38576], "#h":[…]}`; none when the set is empty.
 */
object ReceiptWatch {
    const val RECENT_S = 7 * 86400L

    /** The set for ON_SCREEN (group ids shown now) at NOW, from BOOK ([sh.belfry.core.engine.ReceiptBook]'s state). */
    fun groups(world: World, onScreen: Set<String>, book: Map<String, Map<String, Seen>>, myOff: Boolean, now: Long): Set<String> {
        val me = world.me
        val out = sortedSetOf<String>()
        for (id in onScreen) {
            val g = world.group(id) ?: continue
            if (g.members.size <= Receipts.MAX_MEMBERS) out.add(id)
        }
        for (g in world.groups) {
            if (g.id in out || me !in g.members || g.members.size > Receipts.MAX_MEMBERS) continue
            // receipts are "up to": when my newest recent message is blue, the older ones are too
            val newest = world.messages(g.id).lastOrNull { it.pubkey == me && it.at >= now - RECENT_S } ?: continue
            val f = ReceiptPeople.group(world, g.id, newest.at, null, book, myOff)
            val mark = SendMarks.of(MarkFacts(SendPlace.CHANNEL, people = f.people, receiptsOn = !myOff, large = f.large))
            if (mark != SendMark.TWO_BLUE) out.add(g.id)
        }
        return out
    }

    /** The 38576 filter's `#h` for SET, or null: no subscription. */
    fun filterGroups(set: Set<String>): List<String>? = set.sorted().takeIf { it.isNotEmpty() }
}

/**
 * Sends the subscription only when the set changes (receipts.md §2): moving to a channel already in the set re-sends
 * nothing. SUBSCRIBE gets the new `#h` list, or null to close the subscription.
 */
class ReceiptWatcher(private val subscribe: (List<String>?) -> Unit) {
    private var current: Set<String>? = null

    /** The set is SET now; true when the subscription was (re)sent. */
    @Synchronized
    fun update(set: Set<String>): Boolean {
        if (set == current || (set.isEmpty() && current == null)) return false
        current = set
        subscribe(ReceiptWatch.filterGroups(set))
        return true
    }

    /** What is subscribed now (empty: nothing). */
    @Synchronized
    fun now(): Set<String> = current.orEmpty()
}
