package sh.belfry.core.outbox

/**
 * A mail server's refusal in plain words first (Messages canvas messages/ticks-sheet-email-failed): "Lou's mailbox is
 * full (552 mailbox full)". WHO is the recipient's name, or their address when no name is known; the server's own
 * words follow in parentheses, scrubbed as everywhere ([SendWhy.scrub]: no keys, links, addresses or the message).
 */
object SmtpWords {
    private val CODE = Regex("\\b([245])(\\d{2})\\b")
    private val FULL = Regex("mailbox (is )?full|over ?quota|quota exceeded|insufficient (system )?storage|\\b[45]\\.2\\.2\\b", RegexOption.IGNORE_CASE)
    private val UNKNOWN = Regex(
        "user unknown|unknown user|no such (user|recipient|mailbox)|mailbox (is )?unavailable|does not exist|doesn't exist|address rejected|recipient rejected|invalid recipient|\\b5\\.1\\.[0-3]\\b",
        RegexOption.IGNORE_CASE,
    )
    private val REFUSED = Regex("spam|policy|blocked|block ?list|black ?list|denied|rejected for|\\b5\\.7\\.\\d+\\b", RegexOption.IGNORE_CASE)

    enum class Kind { FULL, UNKNOWN, REFUSED }

    /** What kind of refusal RAW is. */
    fun kind(raw: String): Kind {
        val code = CODE.find(raw)?.value
        return when {
            code == "552" || code == "452" || FULL.containsMatchIn(raw) -> Kind.FULL
            UNKNOWN.containsMatchIn(raw) -> Kind.UNKNOWN
            (code == "551" || code == "553") && !REFUSED.containsMatchIn(raw) -> Kind.UNKNOWN
            else -> Kind.REFUSED
        }
    }

    /** "Lou's mailbox is full (552 mailbox full)", "lou@x.example's address doesn't exist (550 …)", "Lou's mail server refused it (…)". */
    fun plain(who: String, raw: String?, text: String = ""): String {
        val words = raw?.takeIf { it.isNotBlank() }?.let { SendWhy.scrub(it, text) }?.takeIf { it.isNotEmpty() }
        val name = who.trim().ifEmpty { "Their" }
        val owner = if (name == "Their") "Their" else possessive(name)
        val lead = when (if (words == null) Kind.REFUSED else kind(raw!!)) {
            Kind.FULL -> "$owner mailbox is full"
            Kind.UNKNOWN -> "$owner address doesn't exist"
            Kind.REFUSED -> "$owner mail server refused it"
        }
        return if (words != null) "$lead ($words)" else lead
    }

    private fun possessive(name: String): String = "$name's"
}
