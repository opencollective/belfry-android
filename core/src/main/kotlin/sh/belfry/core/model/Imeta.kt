package sh.belfry.core.model

/**
 * The files of an event (NIP-92 `imeta`), the one reader for every written note: a channel message, a thread reply, a
 * to-do comment (CH-101: a 2103 carries files exactly as a kind 9). A link preview's `imeta` is never a file.
 */
object Imeta {
    fun media(tags: List<List<String>>): List<Media> {
        val media = ArrayList<Media>()
        for (t in tags) {
            if (t.isEmpty() || t[0] != "imeta" || sh.belfry.core.preview.LinkPreviews.isPreviewImeta(t)) continue
            val f = HashMap<String, String>()
            for (p in t.drop(1)) {
                val i = p.indexOf(' ')
                if (i < 0) f[p.dropLast(1)] = p else f[p.substring(0, i)] = p.substring(i + 1)
            }
            val url = f["url"] ?: continue
            if (!url.startsWith("http:") && !url.startsWith("https:")) continue
            val dim = (f["dim"] ?: "").split("x")
            // §23 (SPEC 19.88): a private group's file, encrypted before its upload: what opens it travels in the rumor
            val sealed = if (f["encryption-algorithm"] == sh.belfry.core.dm.DmFiles.ALGORITHM) {
                val k = f["decryption-key"]; val n = f["decryption-nonce"]; val x = f["x"]; val ox = f["ox"]
                if (k != null && n != null && x != null && ox != null) SealedMedia(k, n, x, ox) else null
            } else null
            if (f["encryption-algorithm"] != null && sealed == null) continue // encrypted but nothing to open it with: never shown as a plain file
            media.add(Media(url, f["m"] ?: "", f["alt"], dimOf(dim.getOrNull(0)), dimOf(dim.getOrNull(1)), sealed))
        }
        return media
    }

    /** TEXT without the URLs of MEDIA (they are drawn as the files), trimmed. */
    fun textWithout(text: String, media: List<Media>): String {
        var out = text
        for (m in media) out = out.replace(m.url, "")
        return out.trim()
    }

    private fun dimOf(s: String?): Int? = s?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it != 0.0 }?.toInt()
}
