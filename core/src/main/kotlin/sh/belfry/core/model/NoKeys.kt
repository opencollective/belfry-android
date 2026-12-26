package sh.belfry.core.model

import sh.belfry.core.crypto.Bech32
import sh.belfry.core.crypto.Hex

/**
 * UI-120 / UI-30: a key or an event id is never shown as text (vectors/no-keys.json, shared with the web and the iPhone; the
 * web's core/nokeys.ts). ONLY for what is drawn: nothing that is sent, saved, copied or put in a field goes through here.
 */
object NoKeys {
    private const val WORDS = "npub|nprofile|naddr|nevent|note|nsec"
    private const val B32 = "[02-9ac-hj-np-z]{20,}"
    private val BECH = Regex("(?:$WORDS)1$B32", RegexOption.IGNORE_CASE)
    private val HEX = Regex("(?<![0-9a-zA-Z])[0-9a-fA-F]{64}(?![0-9a-zA-Z])")
    private val SECRET = Regex("nsec1$B32", RegexOption.IGNORE_CASE)
    /** A key as a word of its own (nostr: or @ before it is part of it); "_" before it is a mark ("_npub1…_") unless a word stands before that ("my_note1…"). */
    private val WORD = Regex("(?<![\\p{L}\\p{N}/])(?<![\\p{L}\\p{N}]_)(?:nostr:|@)?((?:$WORDS)1$B32)", RegexOption.IGNORE_CASE)
    private const val GONE = "…"

    /** An address as it is shown, whole: every key in it as "…". Shorten it afterwards, never before. */
    fun address(url: String): String = HEX.replace(BECH.replace(url, GONE), GONE)

    /** Code stays as written, except a secret key. */
    fun code(text: String): String = SECRET.replace(text, GONE)

    sealed interface Piece {
        data class Text(val text: String) : Piece
        /** Somebody this belfry knows: their name, which opens their profile. */
        data class Person(val pubkey: String, val name: String) : Piece
    }

    /**
     * Plain words (no Markdown) in pieces: somebody [nameOf] knows by name, any other key "…", addresses with their keys cut. 64 hex
     * characters outside an address stay: mostly a checksum, which people compare.
     */
    fun pieces(text: String, nameOf: (String) -> String?): List<Piece> {
        if (!BECH.containsMatchIn(text) && !HEX.containsMatchIn(text)) return listOf(Piece.Text(text))
        val out = ArrayList<Piece>()
        fun add(s: String) {
            if (s.isEmpty()) return
            val last = out.lastOrNull()
            if (last is Piece.Text) out[out.size - 1] = Piece.Text(last.text + s) else out.add(Piece.Text(s))
        }
        fun words(s: String) {
            var last = 0
            for (m in WORD.findAll(s)) {
                add(s.substring(last, m.range.first))
                val pk = person(m.groupValues[1])
                val name = pk?.let(nameOf)
                if (pk != null && !name.isNullOrEmpty()) out.add(Piece.Person(pk, name)) else add(GONE)
                last = m.range.last + 1
            }
            add(s.substring(last))
        }
        var last = 0
        for (f in Links.find(text)) {
            words(text.substring(last, f.start))
            add(address(f.url))
            last = f.end
        }
        words(text.substring(last))
        return out
    }

    /** One line of plain words (a list, a title, a quoted message, a preview card). */
    fun line(text: String, nameOf: (String) -> String?): String =
        pieces(text, nameOf).joinToString("") { if (it is Piece.Person) "@" + it.name else (it as Piece.Text).text }

    /** Only the people known, by name; other keys and every address stay for [line] to cut. */
    internal fun named(text: String, nameOf: (String) -> String?): String {
        if (!BECH.containsMatchIn(text)) return text
        val links = Links.find(text)
        return WORD.replace(text) { m ->
            if (links.any { m.range.first >= it.start && m.range.first < it.end }) return@replace m.value
            person(m.groupValues[1])?.let(nameOf)?.takeIf { it.isNotEmpty() }?.let { "@$it" } ?: m.value
        }
    }

    /** The person an npub or an nprofile is of. */
    private fun person(word: String): String? {
        val (hrp, bytes) = Bech32.decode(word.lowercase()) ?: return null
        if (hrp == "npub") return bytes.takeIf { it.size == 32 }?.let(Hex::encode)
        if (hrp != "nprofile") return null
        var i = 0
        while (i + 2 <= bytes.size) {
            val type = bytes[i].toInt() and 0xff
            val n = bytes[i + 1].toInt() and 0xff
            if (i + 2 + n > bytes.size) return null
            if (type == 0) return if (n == 32) Hex.encode(bytes.copyOfRange(i + 2, i + 34)) else null
            i += 2 + n
        }
        return null
    }
}

/** The name of somebody this belfry knows, else null (then a key reads "…"). */
fun World.knownName(pubkey: String): String? = realName(pubkey).ifEmpty { null }

/** TEXT with the bare keys of people this belfry knows as "@Name", everything else as written: before Markdown is stripped. */
fun World.peopleNamed(text: String): String = NoKeys.named(text, ::knownName)

/** TEXT as a title or a line in a list shows it ([NoKeys.line]). Never for what is saved, sent or put in a field. */
fun World.shownLine(text: String): String = NoKeys.line(text, ::knownName)
