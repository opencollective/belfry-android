package sh.belfry.core.engine

import sh.belfry.core.net.GroupCard
import sh.belfry.core.net.GroupCardApi

/**
 * The printed card a group or topic was started from, for its stewards (SPEC 19.76; docs/cards.md
 * §2.5, §2.6): [forGroup] asks the belfry, [retire] retires it. The last answer is kept per group ([kept], UI-72): the
 * section draws from it at once (its count as last read) and the answer replaces it.
 * Retiring is not queued: it is asked for with a confirmation and answers at once, like a
 * channel's address. The demo answers here.
 */
class GroupCardService internal constructor(private val s: Session) {
    private val demo: Boolean get() = s.localOnly
    private val demoRetired: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** GROUP's card, or null: none in use, not mine to see (403), an older belfry, or no answer just now. */
    suspend fun forGroup(group: String): GroupCard? {
        if (demo) return demoCard(group)
        return try {
            s.apiCall(write = false) { GroupCardApi(it, s.signer).forGroup(group) }.also { Kept.keepCard(s.store, group, it) }
        } catch (e: ActionException) {
            // no answer: the kept card stays (a refusal is a null answer above, kept as none)
            if (e.code == "network") kept(group)?.value else null
        }
    }

    /** UI-72: GROUP's card as last answered here (its value null: none); null when never read on this device. */
    fun kept(group: String): KeptAnswer<GroupCard>? = if (demo) KeptAnswer(demoCard(group)) else Kept.card(s.store, group)

    /** Retires CARD. Throws [ActionException] with fixed words ([sh.belfry.core.net.GroupCards.ERRORS]). */
    suspend fun retire(card: GroupCard) {
        if (demo) { s.checkWrite(); demoRetired.add(card.id); return }
        // UI-73: gone from the section at once, `POST /cards/<id>/retire` from the outbox (a repeat answers retired again)
        s.queueCall("/cards/" + java.net.URLEncoder.encode(card.id, "UTF-8").replace("+", "%20") + "/retire", kotlinx.serialization.json.JsonObject(emptyMap()), "card-retire:${card.id}")
        Kept.obj(s.store, Kept.GROUP_CARDS)?.keys?.forEach { g -> if (Kept.card(s.store, g)?.value?.id == card.id) Kept.keepCard(s.store, g, null) }
    }

    // the demo: the two groups Demo seeds from cards, for their stewards and the belfry's admins
    private fun demoCard(group: String): GroupCard? {
        val w = s.world.value
        if (!w.canAdmin(group)) return null
        val card = when (group) {
            Demo.POD_CARD -> GroupCard(Demo.CARD_GROUP, false, "Sam Carter", Demo.sam.pubkey, 8)
            Demo.TOPIC_CARD -> GroupCard(Demo.CARD_TOPIC, true, "Lena Fischer", Demo.lena.pubkey, 3)
            else -> return null
        }
        return card.takeIf { it.id !in demoRetired }
    }
}
