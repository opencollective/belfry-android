package sh.belfry.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A ticket I bought for somebody else (EV-120; docs/sales.md §16 `me.gifts`): a link that works once. It is worth a ticket: shown to
 * its buyer only, held in memory, never kept, logged or put in a text anywhere (so no data class: it says nothing of itself).
 */
class GiftLink(val code: String, val title: String, val url: String?, val used: Boolean, /** Unix seconds. */ val usedAt: Long?) {
    /** What is copied or shared. */
    val secret: String get() = url ?: code
    override fun toString() = if (used) "a used link" else "a link to give away"
}

object GiftText {
    const val TITLE = "Tickets for others"
    const val OFFLINE = "The links show once this phone is online. They aren’t kept on it."
    const val FAILED = "The links could not be read just now."
    const val ALL_USED = "All links are used"
    const val ABOUT = "Each link works once. Whoever uses it gives a name and an e-mail and gets the ticket with nothing to pay; they see only your first name. A link nobody uses is not refunded. The links are also in the e-mail with your receipt."
    /** Under the number on "Your order": what is asked for; the community's page decides (docs/sales.md "Where people buy tickets"). */
    fun order(count: Int, holds: Boolean): String? = when {
        holds -> "You have a ticket already: these are asked for as links to give away."
        count > 1 -> "One for you; ${if (count == 2) "the other is" else "the others are"} asked for as links to give away."
        else -> null
    }?.replace("is asked for as links", "is asked for as a link")
    const val MORE = "More tickets on the event’s page"
    private val DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)

    /** "2 links to give away", "1 of 3 links left to give away". */
    fun left(l: List<GiftLink>): String {
        val n = l.count { !it.used }
        return when {
            n == 0 -> ALL_USED
            n < l.size -> "$n of ${l.size} links left to give away"
            n == 1 -> "1 link to give away"
            else -> "$n links to give away"
        }
    }

    /** "Used on 31 December": a date, never by whom. */
    fun used(g: GiftLink, zone: ZoneId): String = "Used" + (g.usedAt?.let { " on " + DAY.format(Instant.ofEpochSecond(it).atZone(zone)) } ?: "")
}
