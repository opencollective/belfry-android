package sh.belfry.core.model

/**
 * Files on a conversation's to-do (rumor 2100) and its comments (rumor 2103), CH-111 (vectors/dm-todos.json "files",
 * belfry-ios aa10da8; the web's shape, chat 90d1198). The content is the title / the text alone; one `imeta` per file:
 * url, m, size (plain bytes), x (sha256 of the ciphertext), ox (of the plain file), encryption-algorithm aes-gcm,
 * decryption-key, decryption-nonce, then dim (image/… only), then alt (the name, cut at 120; not for image/… or audio/…).
 */
object ConvTodoFiles {
    const val MAX = 20
    private val URL = Regex("^https://\\S+$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private val HEX24 = Regex("^[0-9a-f]{24}$")

    /** The files of a rumor: an `https://` address; the first of a repeated field wins; at most 20. */
    fun read(tags: List<List<String>>): List<Media> {
        val out = ArrayList<Media>()
        for (t in tags) {
            if (out.size >= MAX) break
            if (t.isEmpty() || t[0] != "imeta" || sh.belfry.core.preview.LinkPreviews.isPreviewImeta(t)) continue
            val f = LinkedHashMap<String, String>()
            for (p in t.drop(1)) {
                val i = p.indexOf(' ')
                if (i <= 0) continue
                f.putIfAbsent(p.substring(0, i), p.substring(i + 1))
            }
            val url = f["url"]?.takeIf { URL.matches(it) } ?: continue
            val dim = f["dim"]?.split("x")
            val w = dim?.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            val h = dim?.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            val key = f["decryption-key"]
            val sealed = if (key != null) {
                val n = f["decryption-nonce"]; val x = f["x"]; val ox = f["ox"]
                if (f["encryption-algorithm"] == "aes-gcm" && HEX64.matches(key) && n != null && HEX24.matches(n) && x != null && HEX64.matches(x) && ox != null && HEX64.matches(ox))
                    SealedMedia(key, n, x, ox) else null
            } else null
            out.add(Media(url, f["m"] ?: "", f["alt"], if (w != null && h != null) w else null, if (w != null && h != null) h else null, sealed, unopenable = key != null && sealed == null))
        }
        return out
    }

    /** What a file is called when it has no name. */
    fun kindWord(m: Media): String = when {
        m.mime.startsWith("image/") -> "Picture"
        m.mime.startsWith("audio/") -> "Audio recording"
        else -> "File"
    }

    /** A to-do's title: the content without its files' addresses, trimmed, cut at 300; no words = the first file's name. */
    fun title(content: String, files: List<Media>): String =
        Imeta.textWithout(content, files).jsTrim().sliceUnits(300).ifEmpty { files.firstOrNull()?.let { it.name?.takeIf(String::isNotBlank) ?: kindWord(it) }.orEmpty() }

    /** A comment's text: without its files' addresses, trimmed, cut at 2000 (may be empty when it carries files). */
    fun text(content: String, files: List<Media>): String = Imeta.textWithout(content, files).jsTrim().sliceUnits(2000)

    /** The tag a client writes for one file (vectors "files" → "write"). */
    fun imeta(url: String, mime: String, size: Long, x: String, ox: String, key: String, nonce: String, w: Int?, h: Int?, name: String?): List<String> {
        val t = arrayListOf("imeta", "url $url", "m $mime", "size $size", "x $x", "ox $ox", "encryption-algorithm aes-gcm", "decryption-key $key", "decryption-nonce $nonce")
        if (mime.startsWith("image/") && w != null && h != null) t.add("dim ${w}x$h")
        if (!mime.startsWith("image/") && !mime.startsWith("audio/") && !name.isNullOrBlank()) t.add("alt " + name.sliceUnits(120))
        return t
    }

    /**
     * UI-72: the rumor a queued to-do / comment with files stands for until it is sent (conversation, rumor; id = the item's
     * local id; each file from this device: `https://blob.local/<blob>`, plain). Null for any other outbox item.
     */
    fun pendingRumor(o: sh.belfry.core.outbox.OutboxItem, me: String): Pair<String, sh.belfry.core.nostr.Event>? {
        if (o.signed != null || (o.kind != ConvTodos.TODO && o.kind != ConvTodos.COMMENT && o.kind != Expenses.RECORD && o.kind != Expenses.EDIT)) return null
        val conv = o.tags.firstOrNull { it.size >= 2 && it[0] == "_conv" }?.get(1) ?: return null
        val people = ConvTodos.people(conv, me) ?: return null
        val files = o.attachments.map { a ->
            listOfNotNull("imeta", "url " + sh.belfry.core.engine.Session.LOCAL_BLOB + a.blobKey, "m " + a.mime, "size ${a.size}",
                if (a.width != null && a.height != null) "dim ${a.width}x${a.height}" else null, "alt " + a.name)
        }
        val more = o.tags.filter { it.size >= 2 && !it[0].startsWith("_") }
        val tags = ConvTodos.tags(people, more + files)
        return conv to sh.belfry.core.nostr.Event(o.localId, me, o.createdAt, o.kind, tags, o.content, "")
    }
}
