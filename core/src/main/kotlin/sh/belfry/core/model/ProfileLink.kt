package sh.belfry.core.model

import sh.belfry.core.net.Community

/**
 * A person's profile link (UI-68; belfry 1aa3546 "Profiles have an address"): `https://chat.<domain>/u/<username>`,
 * named by username, never by a key (names-not-ids). The belfry answers it with a 302 to `/#/u/<username>`, so
 * both are read. Only the domain and the username are taken from it. A port of the iPhone's `ProfileLink`
 * (belfry-ios 2180018): change both together.
 */
data class ProfileLink(val domain: String, val username: String) {
    val url: String get() = url(domain, username)

    companion object {
        private val USERNAME = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
        private val LINK = Regex("^https://([A-Za-z0-9.-]+)/(?:#/)?u/([^/?#]+)/?$")

        fun url(domain: String, username: String): String = "https://chat.$domain/u/${username.lowercase()}"

        fun isUsername(u: String): Boolean = USERNAME.matches(u)

        /** The username of an address on DOMAIN ("lou@belfry.sh" → "lou"); null for another domain or no address. */
        fun username(address: String?, domain: String): String? {
            val a = address?.trim()?.lowercase() ?: return null
            val at = a.indexOf('@')
            if (at <= 0 || a.substring(at + 1) != domain.lowercase()) return null
            return a.substring(0, at).takeIf(::isUsername)
        }

        /** The person's own profile link, when their address is on this belfry. */
        fun of(address: String?, domain: String): String? = username(address, domain)?.let { url(domain, it) }

        /**
         * The web's older person address `#/u/<npub or hex>` (SPEC 19.44 "person"): the key it names, else null
         * (then it is a username).
         */
        fun keyOf(segment: String): String? {
            val s = segment.lowercase()
            if (sh.belfry.core.crypto.Hex.isKey(s)) return s
            if (s.startsWith("npub1")) return sh.belfry.core.crypto.Bech32.npubToHex(s)?.takeIf(sh.belfry.core.crypto.Hex::isKey)
            return null
        }

        fun parse(url: String): ProfileLink? {
            val m = LINK.matchEntire(url.trim()) ?: return null
            val host = m.groupValues[1].lowercase()
            if (!host.startsWith("chat.")) return null
            val domain = host.removePrefix("chat.")
            if (!Community.isDomain(domain)) return null
            val u = m.groupValues[2].lowercase()
            return if (isUsername(u)) ProfileLink(domain, u) else null
        }
    }
}
