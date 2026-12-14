package sh.belfry.core.net

/**
 * A scanned QR code (the sign-in screen's "Scan an invitation"). Only an invitation link counts,
 * read by the same parser as a link the app is opened with ([InviteLink.parse]): its domain and
 * token. Nothing else of the code is used and none of its text is ever shown.
 */
object InviteScan {
    /** What the scanner says for any other code. */
    const val NOT_AN_INVITE = "This isn’t a Belfry invitation."

    /** A QR code holds at most a few thousand characters; an invitation link is short. */
    private const val MAX = 512

    fun read(text: String?): InviteLink? {
        if (text == null || text.length > MAX) return null
        return InviteLink.parse(text)
    }

    /** Only scheme and host, both case-insensitive, then at most "/". */
    private val HOME = Regex("^https://chat\\.([a-z0-9.-]+)/?$", RegexOption.IGNORE_CASE)

    /**
     * A belfry's homepage QR code (the lead, 2026-12-14): exactly `https://chat.<domain>`, with or without the trailing
     * slash and nothing after it. Only its domain is used (looked up like a typed one); nothing else of the text.
     */
    fun home(text: String?): String? {
        if (text == null || text.length > MAX) return null
        val domain = HOME.matchEntire(text.trim())?.groupValues?.get(1)?.lowercase() ?: return null
        return domain.takeIf { Community.isDomain(it) }
    }

    /** A printed card's QR code (`https://chat.<domain>/g/<id>`, SPEC 19.72): its domain and id, nothing else. */
    fun card(text: String?): sh.belfry.core.model.CardLink? {
        if (text == null || text.length > MAX) return null
        return sh.belfry.core.model.CardLink.parse(text)?.card // never a Confirm link's token from a QR code (SPEC 19.89)
    }
}
