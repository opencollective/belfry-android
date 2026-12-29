package sh.belfry.core.outbox

/**
 * A relay's refusal of an event in fixed words, chosen by its OK message's standard prefix (NIP-01), never its own
 * text (the lead, 2026-12-10; canvas Local first v27; the web's words, chat 7e11652 `refusalWords`). The relay's own
 * answer appears only where the details are copied (Copy details, [SendWhy.details]).
 */
object RelayRefusal {
    const val DUPLICATE = "Already there"
    const val NOT_ALLOWED_HERE = "The belfry did not allow this"
    const val INVALID = "The belfry could not accept this"
    const val RATE_LIMITED = "Too many at once, try again later"
    const val BLOCKED = "Not allowed"
    const val OTHER = "Refused by the belfry"
    /** A 9007 refused because the group exists. */
    const val GROUP_EXISTS = "A group with this name already exists"

    private val PREFIX = Regex("^([a-z-]+):")

    /** The fixed words for the relay's answer RAW to an event of KIND (null: not known). */
    fun words(raw: String?, kind: Int? = null): String {
        val m = raw?.trim().orEmpty()
        if (kind == 9007 && Regex("already exists|duplicate", RegexOption.IGNORE_CASE).containsMatchIn(m)) return GROUP_EXISTS
        // ENC-114: the groups relay's own word for an edit that would open a private group
        if (m.contains("a private group stays private", ignoreCase = true)) return sh.belfry.core.model.GroupJoin.STAYS
        return when (PREFIX.find(m)?.groupValues?.get(1)) {
            "duplicate", "replaced" -> DUPLICATE
            "restricted", "auth-required" -> NOT_ALLOWED_HERE
            "invalid" -> INVALID
            "rate-limited" -> RATE_LIMITED
            "blocked" -> BLOCKED
            else -> OTHER
        }
    }

    /** RAW starts with one of the relay's standard prefixes (or `error:` / `pow:`, which NIP-01 also allows). */
    fun fromRelay(raw: String?): Boolean =
        PREFIX.find(raw?.trim().orEmpty())?.groupValues?.get(1) in setOf("duplicate", "replaced", "restricted", "auth-required", "invalid", "rate-limited", "blocked", "pow", "error")
}
