package sh.belfry.core.model

/**
 * PRIV-54 (Channels canvas channels/public-line*): while someone writes in a channel published on the website, its threads and
 * replies, the box says "Public on <address>". Whether it is published and where are read as for the header (CH-100).
 */
object PublicPlace {
    const val TITLE = "Public on the web"
    const val WARNING = "Don't post private information: an address, a phone number, an e-mail address. Send it in a direct message instead."
    const val HIDDEN = "On the website, phone numbers and outside e-mail addresses are hidden automatically. Members still see them in the chat."

    /** ADDRESS "" = published, its address not known here. */
    fun line(address: String): String = "Public on " + address.ifEmpty { "the web" }

    /** PLACE: "#requests", or a group's name. */
    fun who(place: String, address: String): String =
        "Anyone on the web can read what you write in $place, also without an account" + if (address.isEmpty()) "." else ": $address."
}

/** The short public address of a channel published on the website ("demo.belfry.sh/requests"), "" when it has none here; null: not public. */
fun World.publicAddress(g: Group?, host: String = ctx.domain): String? {
    if (g == null || !isPublicChannel(g)) return null
    val slug = webPage(g)?.slug.orEmpty()
    return if (slug.isEmpty()) "" else "$host/$slug"
}

/** MSG-113: a message with `belfry:` buttons nobody has answered yet: "Waiting for a decision", and who can (channels/actions-waiting*). */
object Waiting {
    const val DECISION = "Waiting for a decision"
    const val OPEN = "Open"
    const val INCLUDES_YOU = "That includes you."

    /** The line under a message with these BUTTONS; null: none of them is the belfry's. */
    fun line(buttons: List<MessageButton>): String? {
        val belfry = buttons.filter { it.belfry }
        return if (belfry.isEmpty()) null else if (onlyClose(buttons)) OPEN else DECISION
    }

    /** Who can decide is known (the stewards) only for the actions this app knows. */
    fun explains(buttons: List<MessageButton>): Boolean = buttons.filter { it.belfry }.let { l -> l.isNotEmpty() && l.none { it.unknown } }

    fun who(buttons: List<MessageButton>, community: String, listed: Boolean): String =
        "A steward of $community can " + (if (onlyClose(buttons)) "close" else "approve or decline") + " this" + if (listed) ":" else "."

    /** What a steward reads under the names; OPENED: the message is open already. */
    fun includesYou(buttons: List<MessageButton>, opened: Boolean): String =
        INCLUDES_YOU + if (opened) "" else " Open the message to " + if (onlyClose(buttons)) "close it." else "decide."

    private fun onlyClose(buttons: List<MessageButton>) = buttons.all { it.action == Buttons.REQUEST_CLOSE }
}

/** The belfry's stewards (belfry.json `admins`), agents left out: the ones its own buttons accept. */
fun World.deciders(): List<String> = ctx.communityAdmins.filter { !isAgent(it) }.sortedBy { displayName(it).lowercase() }

/**
 * The buttons to show on the opened message. A `belfry:` one goes only when it is certain that I can't press it: the stewards'
 * list was read ([listRead]) and I am not in it.
 */
fun World.buttonsForMe(buttons: List<MessageButton>, listRead: Boolean): List<MessageButton> {
    if (!listRead || ctx.communityAdmins.isEmpty() || me in deciders()) return buttons
    return buttons.filter { !it.belfry }
}
