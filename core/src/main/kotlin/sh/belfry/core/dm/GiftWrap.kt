package sh.belfry.core.dm

import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.Random
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.isValid
import sh.belfry.core.nostr.unixNow
import sh.belfry.core.nostr.withId

/** NIP-59 gift wraps carrying NIP-17 messages (kind 14) and Nostr Mail (kind 1301). SPEC 10. */
object GiftWrap {
    /** Random up to two days in the past, as NIP-59 asks. */
    fun backdate(now: Long = unixNow()): Long = now - Random.int(2 * 86400)

    /** An unsigned rumor with its id. */
    fun rumor(kind: Int, pubkey: String, tags: List<Tag>, content: String, createdAt: Long = unixNow()): Event =
        Event("", pubkey, createdAt, kind, tags, content, "").withId()

    /**
     * A wrap that addresses only its own sender says so (docs/sealed.md §4 "Silent wraps", SPEC 19.67): the
     * belfry sends no push for it. On the outer kind 1059 only; readers ignore it. Only this exact tag counts.
     */
    val SILENT: Tag = listOf("silent", "1")
    val RECEIPT: Tag = listOf("receipt", "1")

    fun isSilent(wrap: Event): Boolean = wrap.kind == 1059 && wrap.tags.any { it == SILENT }

    /**
     * Seal (signed by SIGNER, the author) and wrap (signed by a one-time key) RUMOR for TO. SILENT: the wrap
     * addresses only its own sender (my own copy, a note to myself: TO is the signer; or keys for one of my
     * own devices, which the caller says). RECEIPT: it carries a receipt (receipts.md §3): silent and `["receipt", "1"]`.
     */
    suspend fun wrap(rumor: Event, to: String, signer: Signer, silent: Boolean = to == signer.pubkey, receipt: Boolean = rumor.kind == 8576): Event {
        if (!Hex.isKey(to)) throw IllegalArgumentException("not a key")
        val sealed = signer.nip44Encrypt(to, rumor.copy(sig = "").toJsonString())
        val seal = signer.sign(EventTemplate(13, sealed, emptyList(), backdate()))
        val oneTime = LocalSigner.random()
        val content = oneTime.nip44EncryptNow(to, seal.toJsonString())
        return oneTime.signNow(EventTemplate(1059, content, listOfNotNull(listOf("p", to), SILENT.takeIf { silent || receipt }, RECEIPT.takeIf { receipt }), backdate()))
    }

    /**
     * A live signal (typing, docs/typing.md): RUMOR sealed and put in a kind 21059 ephemeral gift
     * wrap for TO, both with the real time (readers ask with `since` and drop old ones).
     */
    suspend fun wrapEphemeral(rumor: Event, to: String, signer: Signer, now: Long = unixNow()): Event {
        if (!Hex.isKey(to)) throw IllegalArgumentException("not a key")
        val sealed = signer.nip44Encrypt(to, rumor.copy(sig = "").toJsonString())
        val seal = signer.sign(EventTemplate(13, sealed, emptyList(), now))
        val oneTime = LocalSigner.random()
        val content = oneTime.nip44EncryptNow(to, seal.toJsonString())
        return oneTime.signNow(EventTemplate(EPHEMERAL_KIND, content, listOf(listOf("p", to)), now))
    }

    const val EPHEMERAL_KIND = 21059

    class Opened(val rumor: Event, val sealPubkey: String)

    /**
     * Wrap → seal (signature checked) → rumor. Null when the seal is not valid or the rumor claims
     * another author. Throws what the signer throws (a timeout means "try again later").
     */
    suspend fun unwrap(wrap: Event, signer: Signer): Opened? {
        val sealJson = signer.nip44Decrypt(wrap.pubkey, wrap.content)
        val seal = Event.fromJsonString(sealJson) ?: return null
        if (seal.kind != 13 || !seal.isValid()) return null
        val rumorJson = signer.nip44Decrypt(seal.pubkey, seal.content)
        var rumor = Event.fromJsonString(rumorJson) ?: return null
        if (rumor.pubkey != seal.pubkey) return null
        rumor = rumor.withId() // always computed: an id inside is never trusted (the review's 13)
        return Opened(rumor.copy(sig = ""), seal.pubkey)
    }
}
