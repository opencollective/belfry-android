package sh.belfry.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Hex
import sh.belfry.core.dm.Outside
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.s

/** What to show of an outside person (`GET /outside-profile`): read by the belfry, never from a public relay here. */
data class OutsideProfile(val pubkey: String, val name: String? = null, val about: String? = null, val picture: String? = null, val nip05: String? = null) {
    /** Their name, else their confirmed address, else [Outside.SOMEONE]: never a key or an npub (UI-30). */
    val shown: String get() = name ?: nip05 ?: Outside.SOMEONE

    companion object {
        /** The belfry's answer, cleaned: a picture only from its own image proxy at API_BASE (PRIV-21). Null without a valid key. */
        fun parse(o: JsonObject, apiBase: String, pubkey: String? = null): OutsideProfile? {
            val pk = o.s("pubkey")?.lowercase()?.takeIf(Hex::isKey) ?: pubkey ?: return null
            if (pubkey != null && pk != pubkey) return null
            return OutsideProfile(
                pk, Outside.clean(o.s("name"), 80), Outside.clean(o.s("about"), 300), Outside.picture(o.s("picture"), apiBase), Outside.clean(o.s("nip05"), 120),
            )
        }
    }
}

/** `POST /outside-lookup`'s answer: who an address is; [inside] = somebody of this belfry (open the usual conversation). */
data class OutsideLookup(val profile: OutsideProfile, val inside: Boolean)

/** Me › Privacy's switch (`POST /outside-messages`): [available] false = nothing to show. */
data class OutsideSwitch(val on: Boolean, val available: Boolean, val address: String)

/**
 * The belfry's outside-messages calls (docs/outside-messages.md §5), NIP-98 by the account key. Errors are fixed words
 * chosen by the `error` code ([Outside.lookupWords]), never the server's text.
 */
class OutsideApi(private val api: BelfryApi, private val signer: Signer) {
    private val base: String get() = api.community.apiBase

    private suspend fun call(url: String, method: String, body: JsonObject?): JsonObject {
        val (status, b) = try { api.signedFetch(signer, url, method, body) } catch (e: ApiException) { throw e } catch (e: Exception) {
            throw ApiException("network", 0, Outside.lookupWords("network"))
        }
        if (status !in 200..299 || b == null) {
            val code = b?.s("error")?.ifEmpty { null } ?: if (status == 0) "network" else "http"
            throw ApiException(code, status, Outside.lookupWords(code))
        }
        return b
    }

    suspend fun profile(pubkey: String): OutsideProfile {
        require(Hex.isKey(pubkey))
        val b = call("$base/outside-profile?pubkey=$pubkey", "GET", null)
        return OutsideProfile.parse(b, base, pubkey) ?: throw ApiException("invalid", 200, Outside.lookupWords("invalid"))
    }

    suspend fun lookup(address: String): OutsideLookup {
        val b = call("$base/outside-lookup", "POST", buildJsonObject { put("address", JsonPrimitive(address.trim())) })
        val p = OutsideProfile.parse(b, base) ?: throw ApiException("invalid", 200, Outside.lookupWords("invalid"))
        return OutsideLookup(p, b["inside"].bool() == true)
    }

    /** `{}` reads; ON sets. */
    suspend fun switch(on: Boolean? = null): OutsideSwitch {
        val b = call("$base/outside-messages", "POST", buildJsonObject { if (on != null) put("on", JsonPrimitive(on)) })
        return parseSwitch(b)
    }

    companion object {
        fun parseSwitch(b: JsonObject): OutsideSwitch =
            OutsideSwitch(b["on"].bool() == true, b["available"].bool() == true, b.s("address")?.trim()?.take(200) ?: "")
    }
}
