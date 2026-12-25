package sh.belfry.core.net

import kotlinx.serialization.json.JsonObject
import sh.belfry.core.nostr.s

/**
 * What the belfry itself says about a refusal this app has no words for (the lead, 2026-12-25): `message` of a 4xx answer, as
 * plain text on one line, at most [MAX] characters. Never of a 5xx (a server's own trouble, possibly with its insides), and only
 * after the app's own words for the `error` code.
 */
object ServerWords {
    const val MAX = 300

    fun of(status: Int, body: JsonObject?): String? {
        if (status !in 400..499) return null
        // control characters and the invisible ones that turn text around are dropped, any run of spaces or lines is one space
        val t = body?.s("message")?.map { if (it.isWhitespace()) ' ' else it }
            ?.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }?.joinToString("") ?: return null
        val line = t.trim().replace(Regex(" +"), " ")
        return (if (line.length <= MAX) line else line.take(MAX - 1).trimEnd() + "…").ifEmpty { null }
    }
}
