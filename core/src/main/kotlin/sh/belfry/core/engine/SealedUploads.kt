package sh.belfry.core.engine

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.dm.DmFiles
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.store.Store

/**
 * A private group's file (SPEC 19.88), encrypted and uploaded ONCE per outbox attachment: where it is and what opens it stay in the
 * store until its message is out. A retry, also after the app was killed, writes the same words, so the message inside keeps its id
 * and readers keep one copy (the lead, 2026-12-22: a retry never makes a new event id).
 */
internal class SealedUploads(private val store: Store) {
    private fun key(blobKey: String) = "sealed-upload:$blobKey"

    /** The address and the seal of BLOB_KEY's file; UPLOAD puts the ciphertext on the server, only the first time. */
    suspend fun once(blobKey: String, plain: ByteArray, upload: suspend (ByteArray) -> String): Pair<String, DmFiles.Sealed> {
        kept(blobKey, plain.size.toLong())?.let { return it }
        val f = DmFiles.seal(plain)
        val url = upload(f.ciphertext)
        store.set(key(blobKey), buildJsonObject {
            put("url", JsonPrimitive(url)); put("key", JsonPrimitive(f.key)); put("nonce", JsonPrimitive(f.nonce)); put("x", JsonPrimitive(f.x)); put("ox", JsonPrimitive(f.ox))
        }.toString())
        return url to f
    }

    /** (The ciphertext itself is not kept: it is on the server.) */
    private fun kept(blobKey: String, size: Long): Pair<String, DmFiles.Sealed>? {
        val o = parseJsonOrNull(store.get(key(blobKey)) ?: return null).obj() ?: return null
        return (o.s("url") ?: return null) to DmFiles.Sealed(o.s("key") ?: return null, o.s("nonce") ?: return null, ByteArray(0), o.s("x") ?: return null, o.s("ox") ?: return null, size)
    }

    fun forget(blobKey: String) = store.remove(key(blobKey))
}
