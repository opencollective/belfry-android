package sh.belfry.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import java.io.IOException
import java.net.URLEncoder

/** JavaScript's encodeURIComponent (what the web chat uses in links and thread keys). */
fun encodeURIComponent(s: String): String =
    URLEncoder.encode(s, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'")
        .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

/**
 * Everything a client needs to know about a belfry, from its domain (SPEC 1): the discovery
 * document `https://<domain>/.well-known/belfry.json` over the fallbacks.
 */
data class Community(
    val domain: String,
    val name: String,
    val groupsRelay: String,
    val mainRelay: String,
    val signerRelays: List<String>,
    val blossom: String,
    val apiBase: String,
    val channelInvites: String,
    val follows: String,
    val authorize: String,
    val token: String,
    val revoke: String,
    val logout: String,
    /** Community admins (64-hex keys only). */
    val admins: List<String>,
    /** The chat on the web, with a trailing slash. */
    val chatUrl: String,
    /** The belfry's own key, when the document gives it. */
    val belfryPubkey: String? = null,
    /** Members' own agents (belfry.json `agents`): agent key → its member's key, 64-hex only. */
    val agents: Map<String, String> = emptyMap(),
    /** The names members gave their agents (belfry.json `agent_names`, docs/agents.md; UI-65): agent key → name. */
    val agentNames: Map<String, String> = emptyMap(),
    /** The belfry's branding (belfry.json `branding`, web 2026-11-11): its primary colour, #rrggbb. */
    val brandPrimary: String? = null,
    /** Its logo (https only). */
    val brandLogo: String? = null,
    /** Its cover image (https only) and its secondary colour (#rrggbb): badges and highlights. */
    val brandCover: String? = null,
    val brandSecondary: String? = null,
    /** The accent for each mode the belfry worked out from its primary (`branding.colors`, 2026-11-20), when it says. */
    val brandColors: BrandColors? = null,
    /**
     * Where the phone apps sign in without a browser (belfry.json `sign_in.sessions.api`, the full
     * address of `…/session`; SPEC 19.20). Null: this belfry does not say it has it.
     */
    val sessionApi: String? = null,
    /** The belfry's groups key (belfry.json `groups_key.pubkey`): signs answers to `belfry:` buttons, e-mail cards, guest joins. */
    val groupsKey: String? = null,
    /**
     * belfry.json `encrypted` as the last document read said it (docs/encrypted.md §12): `EncFormatState.DOC_NONE`,
     * `DOC_1`, `DOC_3`, `DOC_OTHER`; null = not known from this copy (a copy kept by an older build, or the defaults).
     * The format a device writes is not this: it is `EncFormatCache`, fed only by successful reads (SPEC 19.82).
     */
    val encrypted: String? = null,
    /** belfry.json `event_applications` as the last document read said it ([sh.belfry.core.model.ApplyOnWeb]); null = not known from this copy. */
    val eventApplications: String? = null,
    /**
     * belfry.json `domains.primary`: the name this belfry shows and writes (addresses, links, mail From), re-read with
     * the document. Null: the document does not say ([shownDomain] is then [domain]).
     */
    val primaryDomain: String? = null,
    /** belfry.json `domains.also` + `domains.redirects`: the belfry's other names (the same belfry, never a second one). */
    val otherDomains: List<String> = emptyList(),
    /**
     * belfry.json `"outside": {"messages": true}` (docs/outside-messages.md §2): members can be written to from any Nostr
     * app. False: nothing of it shows (no requests, no outside conversation, no switch).
     */
    val outsideMessages: Boolean = false,
    /** belfry.json `"imap": {…}` (docs/imap.md §4): this belfry offers mail clients (IMAP and SMTP). Absent: no Mail client row. */
    val mailClients: Boolean = false,
    /** belfry.json `"expenses": true`: expenses can be turned on here (docs/expenses.md §5). It guards only turning them on. */
    val expenses: Boolean = false,
    /** `POST /apply/status {"peek": true}` tells the state and makes no session (belfry.json `apply_peek`); an older belfry would hand it out. */
    val applyPeek: Boolean = false,
    /** belfry.json `agents_run` (+ `agents_run_models`): the agents the belfry runs; null = not known from this copy (the defaults, an older build's). */
    val agentsRun: sh.belfry.core.model.AgentsRun? = null,
) {
    /** The name shown and written: `domains.primary`, else the stored domain. */
    val shownDomain: String get() = primaryDomain ?: domain

    /** Every name of this belfry: the stored domain, the primary, the others (lower case). */
    val ownDomains: Set<String> get() = LinkedHashSet<String>().apply { add(domain.lowercase()); primaryDomain?.let { add(it) }; addAll(otherDomains) }

    /** Is D one of this belfry's names? */
    fun isOwnDomain(d: String?): Boolean = d != null && cleanDomain(d).trimEnd('.') in ownDomains

    /** Is ADDRESS `name@<one of this belfry's names>`? */
    fun isOwnAddress(address: String?): Boolean {
        val a = address?.trim()?.lowercase() ?: return false
        if (a.count { it == '@' } != 1 || a.startsWith("@")) return false
        return isOwnDomain(a.substringAfter('@'))
    }

    /** An address of this belfry as it is shown: `username@<primary>` (SPEC 1 `domains`); another belfry's as it is. */
    fun shownAddress(address: String?): String? {
        val a = address?.trim()?.lowercase()?.takeIf { it.contains('@') } ?: return null
        return if (isOwnAddress(a)) a.substringBefore('@') + "@" + shownDomain else a
    }

    /** Two records of the same belfry: one's name is among the other's names. */
    fun sameBelfry(other: Community): Boolean =
        domain.equals(other.domain, ignoreCase = true) || other.domain.lowercase() in ownDomains || domain.lowercase() in other.ownDomains

    /** The four branding values as the belfry's `/branding` takes them ("" = none). */
    val branding: Branding get() = Branding(brandLogo.orEmpty(), brandCover.orEmpty(), brandPrimary.orEmpty(), brandSecondary.orEmpty(), brandColors)

    /** B's values; its colours, or the ones known when it has none and the primary didn't change. */
    fun withBranding(b: Branding): Community = copy(
        brandLogo = b.logo.ifEmpty { null }, brandCover = b.cover.ifEmpty { null },
        brandPrimary = b.primary.ifEmpty { null }, brandSecondary = b.secondary.ifEmpty { null },
        brandColors = b.colors ?: brandColors.takeIf { b.primary.isNotEmpty() && b.primary == brandPrimary },
    )

    /** The web chat's link to a channel (the member invite link). */
    fun channelLink(id: String): String = chatUrl + "#/c/" + encodeURIComponent(id)

    /**
     * A message's address (SPEC 19.44): in an event's chat `#/events/<slug or d>/m/<id>` (no group
     * id when the event is known: the lead, 2026-11-20), else `#/c/<group>/m/<id>`.
     */
    fun messageLink(groupId: String, id: String, eventLink: String? = null): String =
        if (eventLink != null) chatUrl + "#/events/" + encodeURIComponent(eventLink) + "/m/" + id else channelLink(groupId) + "/m/" + id

    /** A channel's to-do's address (SPEC 19.44): `#/c/<group>/todo/<id>`. */
    /** An expense's address: `#/c/<group>/expense/<id>`. */
    fun expenseLink(groupId: String, id: String): String = channelLink(groupId) + "/expense/" + encodeURIComponent(id)
    fun todoLink(groupId: String, id: String, comment: String? = null): String = channelLink(groupId) + "/todo/" + encodeURIComponent(id) + commentPath(comment)
    /** One of a to-do's comments (CH-135). */
    private fun commentPath(id: String?): String = if (id == null) "" else "/c/$id"

    /** A private conversation's to-do and message (CH-135): by their own id alone, never the conversation's address, which names its people. */
    fun dmTodoLink(id: String, comment: String? = null): String = chatUrl + "#/dm/todo/" + id + commentPath(comment)
    fun dmMessageLink(rid: String): String = chatUrl + "#/dm/m/" + rid

    /** My address here for a username. */
    fun address(username: String): String = "$username@$shownDomain"

    fun toJson(): JsonObject = buildJsonObject {
        put("domain", JsonPrimitive(domain))
        put("name", JsonPrimitive(name))
        put("groupsRelay", JsonPrimitive(groupsRelay))
        put("mainRelay", JsonPrimitive(mainRelay))
        put("signerRelays", buildJsonArray { signerRelays.forEach { add(JsonPrimitive(it)) } })
        put("blossom", JsonPrimitive(blossom))
        put("apiBase", JsonPrimitive(apiBase))
        put("channelInvites", JsonPrimitive(channelInvites))
        put("follows", JsonPrimitive(follows))
        put("authorize", JsonPrimitive(authorize))
        put("token", JsonPrimitive(token))
        put("revoke", JsonPrimitive(revoke))
        put("logout", JsonPrimitive(logout))
        put("admins", buildJsonArray { admins.forEach { add(JsonPrimitive(it)) } })
        put("chatUrl", JsonPrimitive(chatUrl))
        if (belfryPubkey != null) put("belfryPubkey", JsonPrimitive(belfryPubkey))
        if (agents.isNotEmpty()) put("agents", buildJsonObject { agents.forEach { (a, o) -> put(a, JsonPrimitive(o)) } })
        if (agentNames.isNotEmpty()) put("agentNames", buildJsonObject { agentNames.forEach { (a, n) -> put(a, JsonPrimitive(n)) } })
        if (sessionApi != null) put("sessionApi", JsonPrimitive(sessionApi))
        if (groupsKey != null) put("groupsKey", JsonPrimitive(groupsKey))
        if (encrypted != null) put("encrypted", JsonPrimitive(encrypted))
        if (eventApplications != null) put("eventApplications", JsonPrimitive(eventApplications))
        if (primaryDomain != null) put("primaryDomain", JsonPrimitive(primaryDomain))
        if (otherDomains.isNotEmpty()) put("otherDomains", buildJsonArray { otherDomains.forEach { add(JsonPrimitive(it)) } })
        if (outsideMessages) put("outsideMessages", JsonPrimitive(true))
        if (mailClients) put("mailClients", JsonPrimitive(true))
        if (expenses) put("expenses", JsonPrimitive(true))
        if (applyPeek) put("applyPeek", JsonPrimitive(true))
        if (agentsRun != null) put("agentsRun", agentsRun.toJson())
        // kept so the colours and the logo are there before the belfry answers (and offline)
        val b = branding
        if (b != Branding()) put("branding", b.toJson(withColors = true))
    }

    /** For the offline cache. */
    fun toJsonString(): String = toJson().toString()

    companion object {
        fun cleanDomain(raw: String): String =
            raw.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')

        /** A plausible domain (letters, digits, dots, hyphens; at least one dot). */
        fun isDomain(s: String): Boolean {
            val d = s.lowercase()
            return d.length in 4..253 && DOMAIN.matches(d)
        }

        private val DOMAIN = Regex("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

        /**
         * The members relay when belfry.json can't be read or names none (SRV-78, 2026-12-14): relay.members.<domain>,
         * which every belfry answers; the name belfry.sh has relay.belfry.sh only (the lead, 2026-12-14).
         */
        fun defaultMembersRelay(domain: String): String =
            if (domain in NO_MEMBERS_NAME) "wss://relay.$domain" else "wss://relay.members.$domain"

        private val NO_MEMBERS_NAME = setOf("belfry.sh")

        fun defaults(rawDomain: String): Community {
            val d = cleanDomain(rawDomain)
            val api = "https://belfry.$d/api/v1"
            return Community(
                domain = d, name = d,
                groupsRelay = "wss://groups-relay.$d", mainRelay = defaultMembersRelay(d), signerRelays = listOf("wss://bunker.$d"),
                blossom = "https://blossom.$d", apiBase = api, channelInvites = "$api/channel-invites", follows = "$api/me/follows",
                authorize = "https://belfry.$d/connect/authorize", token = "https://belfry.$d/connect/token",
                revoke = "https://belfry.$d/connect/revoke", logout = "https://belfry.$d/connect/logout",
                admins = emptyList(), chatUrl = "https://$d/chat/",
            )
        }

        /**
         * Plain `ws://` relays are taken from belfry.json only here: set by debug builds (the app) and tests. A released
         * build takes `wss://` alone (SRV-78).
         */
        @Volatile var plainRelaysAllowed: Boolean = false

        /**
         * belfry.json `relays.community` / `relays.groups` (SRV-78): `wss://` on one of the belfry's own names (DOMAIN, the
         * names in `domains`, or a subdomain of one of them), no user info, no path beyond "/", no query or fragment;
         * `ws://` only when [plainRelaysAllowed]. Normalised to `scheme://host[:port]`. Null: refused.
         */
        fun ownRelay(raw: String?, domain: String, names: Collection<String>): String? {
            val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val plain = v.startsWith("ws://")
            if (!v.startsWith("wss://") && !(plain && plainRelaysAllowed)) return null
            if ('?' in v || '#' in v) return null
            val u = ("http" + v.removePrefix("ws")).toHttpUrlOrNull() ?: return null
            if (u.username.isNotEmpty() || u.password.isNotEmpty()) return null
            if (u.encodedPath != "/") return null
            val host = u.host.lowercase()
            val port = if (u.port == okhttp3.HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"
            val out = (if (plain) "ws://" else "wss://") + (if (':' in host) "[$host]" else host) + port
            if (plain) return out
            val own = (listOf(domain) + names).map { cleanDomain(it) }.filter { it.isNotEmpty() }
            return out.takeIf { own.any { o -> host == o || host.endsWith(".$o") } }
        }

        /**
         * The discovery document over the defaults (the SPEC 1 table). A null document = the defaults. CURRENT: the
         * members relay in use, CURRENT_GROUPS the groups relay in use: each kept when the document names one that is not the
         * belfry's own ([ownRelay]).
         */
        fun parse(domain: String, doc: JsonObject?, current: String? = null, currentGroups: String? = null): Community {
            var c = defaults(domain)
            if (doc == null) return c
            fun clean(v: String?): String? = v?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
            fun https(v: String?): String? = clean(v)?.takeIf { it.startsWith("https://") || it.startsWith("http://localhost") }
            fun wss(v: String?): String? = clean(v)?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }

            doc.s("name")?.trim()?.takeIf { it.isNotEmpty() }?.let { c = c.copy(name = it) }
            c = c.withBranding(Branding.clean(doc["branding"].obj()))
            val relays = doc["relays"].obj()
            val (primaryName, otherNames) = domainsOf(c.domain, doc["domains"].obj())
            val ownNames = listOfNotNull(primaryName) + otherNames
            relays?.get("groups")?.let { said -> c = c.copy(groupsRelay = ownRelay(said.str(), c.domain, ownNames) ?: currentGroups ?: c.groupsRelay) }
            relays?.get("community")?.let { said -> c = c.copy(mainRelay = ownRelay(said.str(), c.domain, ownNames) ?: current ?: c.mainRelay) }
            relays?.get("signer").arr()?.mapNotNull { wss(it.str()) }?.takeIf { it.isNotEmpty() }?.let { c = c.copy(signerRelays = it) }
            https(doc.s("blossom"))?.let { c = c.copy(blossom = it) }
            val api = doc["api"].obj()
            https(api?.s("base"))?.let { c = c.copy(apiBase = it, channelInvites = "$it/channel-invites", follows = "$it/me/follows") }
            https(api?.s("channel_invites"))?.let { c = c.copy(channelInvites = it) }
            https(api?.s("follows"))?.let { c = c.copy(follows = it) }
            val connect = doc["sign_in"].obj()?.get("connect").obj()
            https(connect?.s("authorize"))?.let { c = c.copy(authorize = it) }
            https(connect?.s("token"))?.let { c = c.copy(token = it) }
            https(connect?.s("logout"))?.let { c = c.copy(logout = it) }
            https(connect?.s("revoke"))?.let { c = c.copy(revoke = it) }
            https(doc["sign_in"].obj()?.get("sessions").obj()?.s("api"))?.let { c = c.copy(sessionApi = it) }
            val admins = LinkedHashSet<String>()
            doc["admins"].arr()?.forEach { a -> a.str()?.takeIf(Hex::isKey)?.let(admins::add) }
            doc["access"].obj()?.get("admins").arr()?.forEach { a -> a.str()?.takeIf(Hex::isKey)?.let(admins::add) }
            c = c.copy(admins = admins.toList())
            val chat = doc["apps"].arr()?.mapNotNull { it.obj() }?.firstOrNull { it.s("name")?.lowercase() == "chat" }?.s("url")
            if (chat != null && chat.startsWith("https://")) c = c.copy(chatUrl = if (chat.endsWith("/")) chat else "$chat/")
            doc["nostr"].obj()?.s("pubkey")?.takeIf(Hex::isKey)?.let { c = c.copy(belfryPubkey = it) }
            c = c.copy(agents = agentsOf(doc["agents"].obj()), agentNames = agentNamesOf(doc["agent_names"].obj()))
            doc["groups_key"].obj()?.s("pubkey")?.takeIf(Hex::isKey)?.let { c = c.copy(groupsKey = it) }
            val enc = doc["encrypted"] as? JsonObject
            val fmt = (enc?.get("format") as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()
            c = c.copy(encrypted = sh.belfry.core.enc.EncFormatState.docOf(enc != null, fmt))
            // any other value is a way this build doesn't know: the web page, never the old way
            c = c.copy(eventApplications = if (doc["event_applications"].let { it == null || it is kotlinx.serialization.json.JsonNull }) sh.belfry.core.model.ApplyOnWeb.NONE else sh.belfry.core.model.ApplyOnWeb.THREAD)
            c = c.copy(primaryDomain = primaryName, otherDomains = otherNames)
            // outside messages: only an explicit true (a relays list is the server's own business: never asked from here)
            val om = (doc["outside"] as? JsonObject)?.get("messages") as? JsonPrimitive
            c = c.copy(outsideMessages = om != null && !om.isString && om.content == "true")
            c = c.copy(mailClients = doc["imap"] is JsonObject)
            c = c.copy(expenses = (doc["expenses"] as? JsonPrimitive)?.content == "true")
            c = c.copy(applyPeek = (doc["apply_peek"] as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true)
            c = c.copy(agentsRun = sh.belfry.core.model.AgentsRun.of(doc["agents_run"], doc["agents_run_models"]))
            return c
        }

        fun parse(domain: String, document: String, current: String? = null, currentGroups: String? = null): Community =
            parse(domain, parseJsonOrNull(document) as? JsonObject, current, currentGroups)

        /** From [toJsonString]; null when the text is not one. */
        fun fromJsonString(text: String): Community? {
            val o = parseJsonOrNull(text) as? JsonObject ?: return null
            val domain = o.s("domain") ?: return null
            val d = defaults(domain)
            fun list(key: String): List<String>? = (o[key] as? JsonArray)?.mapNotNull { it.str() }
            return Community(
                domain = d.domain,
                name = o.s("name") ?: d.name,
                groupsRelay = o.s("groupsRelay") ?: d.groupsRelay,
                mainRelay = o.s("mainRelay") ?: d.mainRelay,
                signerRelays = list("signerRelays")?.takeIf { it.isNotEmpty() } ?: d.signerRelays,
                blossom = o.s("blossom") ?: d.blossom,
                apiBase = o.s("apiBase") ?: d.apiBase,
                channelInvites = o.s("channelInvites") ?: d.channelInvites,
                follows = o.s("follows") ?: d.follows,
                authorize = o.s("authorize") ?: d.authorize,
                token = o.s("token") ?: d.token,
                revoke = o.s("revoke") ?: d.revoke,
                logout = o.s("logout") ?: d.logout,
                admins = list("admins")?.filter(Hex::isKey) ?: emptyList(),
                chatUrl = o.s("chatUrl") ?: d.chatUrl,
                belfryPubkey = o.s("belfryPubkey")?.takeIf(Hex::isKey),
                agents = agentsOf(o["agents"].obj()),
                agentNames = agentNamesOf(o["agentNames"].obj()),
                sessionApi = o.s("sessionApi"),
                groupsKey = o.s("groupsKey")?.takeIf(Hex::isKey),
                encrypted = o.s("encrypted")?.takeIf { it in setOf("none", "1", "3", "other") },
                eventApplications = o.s("eventApplications"),
                primaryDomain = o.s("primaryDomain")?.let(::cleanDomain)?.takeIf(::isDomain),
                otherDomains = list("otherDomains")?.map(::cleanDomain)?.filter(::isDomain)?.distinct()?.take(MAX_DOMAINS) ?: emptyList(),
                outsideMessages = o["outsideMessages"].bool() == true,
                mailClients = o["mailClients"].bool() == true,
                expenses = o["expenses"].bool() == true,
                applyPeek = o["applyPeek"].bool() == true,
                agentsRun = sh.belfry.core.model.AgentsRun.kept(o["agentsRun"].obj()),
            ).withBranding(Branding.clean(o["branding"].obj()))
        }

        /** At most this many other names are kept (the belfry allows ten redirects). */
        const val MAX_DOMAINS = 20

        /**
         * belfry.json `domains` `{"primary", "also": [], "redirects": []}`: the primary (null when the document has none
         * or it is not a plain domain name) and the other names, plain domain names only, never the primary or STORED.
         */
        fun domainsOf(stored: String, o: JsonObject?): Pair<String?, List<String>> {
            if (o == null) return null to emptyList()
            fun name(v: String?): String? = v?.let(::cleanDomain)?.trimEnd('.')?.takeIf(::isDomain)
            val primary = name(o.s("primary"))
            val others = LinkedHashSet<String>()
            for (k in listOf("also", "redirects")) o[k].arr()?.forEach { v -> name(v.str())?.let(others::add) }
            others.remove(stored.lowercase()); primary?.let(others::remove)
            return primary to others.toList().take(MAX_DOMAINS)
        }

        /** `{agent key: name}`: 64-hex keys, names 1–60 characters once trimmed; anything else dropped. */
        fun agentNamesOf(o: JsonObject?): Map<String, String> =
            o?.entries?.mapNotNull { (a, v) -> v.str()?.trim()?.takeIf { Hex.isKey(a) && sh.belfry.core.model.Profiles.nameOk(it) }?.let { a to it } }?.toMap() ?: emptyMap()

        /** `{agent key: member key}`, both 64-hex; anything else dropped. */
        fun agentsOf(o: JsonObject?): Map<String, String> =
            o?.entries?.mapNotNull { (a, v) -> v.str()?.takeIf { Hex.isKey(a) && Hex.isKey(it) }?.let { a to it } }?.toMap() ?: emptyMap()
    }
}

/**
 * The belfry's branding (web core/branding.ts, 2026-11-11): admins set it (Me → Branding,
 * `POST <api>/branding`), the belfry keeps it in its own key's profile and lists it in
 * belfry.json `branding`. "" = not set. Addresses are https only, colours `#rrggbb`.
 */
data class Branding(val logo: String = "", val cover: String = "", val primary: String = "", val secondary: String = "", val colors: BrandColors? = null) {
    /** The four values as `POST /branding` takes them; WITH_COLORS adds the belfry's colours (the offline copy). */
    fun toJson(withColors: Boolean = false): JsonObject = buildJsonObject {
        put("logo", JsonPrimitive(logo)); put("cover", JsonPrimitive(cover))
        put("primary", JsonPrimitive(primary)); put("secondary", JsonPrimitive(secondary))
        if (withColors && colors != null) put("colors", colors.toJson())
    }

    companion object {
        private val HEX = Regex("^#[0-9a-fA-F]{6}$")
        private val URL = Regex("^https://[^\\s\"<>]+$")
        fun isColour(s: String): Boolean = HEX.matches(s)
        fun isImageUrl(s: String): Boolean = s.length <= 2000 && URL.matches(s)

        /** Only well-formed values survive; anything else reads as not set. */
        fun clean(o: JsonObject?): Branding = Branding(
            logo = o?.s("logo")?.trim()?.takeIf(::isImageUrl).orEmpty(),
            cover = o?.s("cover")?.trim()?.takeIf(::isImageUrl).orEmpty(),
            primary = o?.s("primary")?.trim()?.takeIf(::isColour)?.lowercase().orEmpty(),
            secondary = o?.s("secondary")?.trim()?.takeIf(::isColour)?.lowercase().orEmpty(),
            colors = BrandColors.parse(o?.get("colors") as? JsonObject),
        )
    }
}

/** One mode's accent and the label colour on a button filled with it (`#rrggbb`; ON_ACCENT may be missing). */
data class BrandMode(val accent: String, val onAccent: String?) {
    fun toJson(): JsonObject = buildJsonObject {
        put("accent", JsonPrimitive(accent)); if (onAccent != null) put("on_accent", JsonPrimitive(onAccent))
    }
}

/**
 * `branding.colors` (the lead, 2026-11-20, live on OSV and belfry.sh): the primary when it reads on
 * that mode's page, else the primary with hue and saturation kept and lightness moved until it
 * does. Read leniently: a mode without a well-formed accent is absent.
 */
data class BrandColors(val light: BrandMode?, val dark: BrandMode?) {
    fun forMode(dark: Boolean): BrandMode? = if (dark) this.dark else light

    fun toJson(): JsonObject = buildJsonObject {
        light?.let { put("light", it.toJson()) }; dark?.let { put("dark", it.toJson()) }
    }

    companion object {
        private fun mode(o: JsonObject?): BrandMode? {
            val accent = o?.s("accent")?.trim()?.takeIf(Branding::isColour)?.lowercase() ?: return null
            return BrandMode(accent, o.s("on_accent")?.trim()?.takeIf(Branding::isColour)?.lowercase())
        }

        fun parse(o: JsonObject?): BrandColors? {
            if (o == null) return null
            val c = BrandColors(mode(o["light"] as? JsonObject), mode(o["dark"] as? JsonObject))
            return c.takeIf { it.light != null || it.dark != null }
        }
    }
}

/** A guest link: `https://chat.<domain>/join/<token>` (also the web's `…/#/join/<token>`). */
/**
 * An event's address on the chat host, `https://chat.<domain>/events/<link>` (the belfry
 * redirects it to the web chat's `#/events/<link>`; the app opens the event page). Only the
 * domain and the link are read; nothing of the address is ever displayed.
 */
data class EventLink(val domain: String, val link: String, /** A ticket's code (`/t/<code>`, SPEC 19.29): only the code is read. */ val code: String? = null) {
    companion object {
        private val LINK = Regex("^https://chat\\.([a-z0-9.-]+)/(?:#/)?events/([A-Za-z0-9_-]{1,80})(?:/t/([a-z2-7]{16}))?/?$")

        fun parse(url: String): EventLink? {
            val m = LINK.matchEntire(url.trim()) ?: return null
            val domain = m.groupValues[1]
            if (!Community.isDomain(domain)) return null
            return EventLink(domain, m.groupValues[2], m.groupValues[3].ifEmpty { null })
        }
    }
}

/**
 * "Link your phone" (the web chat's Accounts → QR; canvas home/link-phone, onboarding/scan-login):
 * `https://chat.<domain>/login/<username>` — exactly https, the host read in lower case, no
 * query, fragment, user or port, one trailing slash at most; `<username>` = lower-case letters and
 * digits, `.` `_` `-` inside, 1–30 characters, as written (`vectors/login-links.json`). No secret
 * in it: the code mailed to that address is the proof.
 */
data class LoginLink(val domain: String, val username: String, val linkSecret: String? = null) {
    val address: String get() = "$username@$domain"

    /** The link again, with its `#l=` secret when it has one (sealed.md §5.2). */
    fun url(): String = "https://chat.$domain/login/$username" + (linkSecret?.let { "#l=$it" } ?: "")

    companion object {
        /**
         * The only fragment taken is `#l=<64 lower-case hex>`: the one-time link secret of sealed.md
         * §5.2 (it never reaches a server; a device that signs in from the link proves it in its request).
         */
        private val LINK = Regex("^https://([A-Za-z0-9.-]+)/login/([a-z0-9](?:[a-z0-9._-]{0,28}[a-z0-9])?)/?(?:#l=([0-9a-f]{64}))?$")

        fun parse(url: String): LoginLink? {
            val m = LINK.matchEntire(url) ?: return null
            val host = m.groupValues[1].lowercase()
            if (!host.startsWith("chat.")) return null
            val domain = host.removePrefix("chat.")
            if (!Community.isDomain(domain)) return null
            return LoginLink(domain, m.groupValues[2], m.groupValues[3].ifEmpty { null })
        }
    }
}

data class InviteLink(val domain: String, val token: String) {
    companion object {
        private val LINK = Regex("^https://chat\\.([a-z0-9.-]+)/(?:#/)?join/([A-Za-z0-9_-]{20,})/?$")

        /** Null when the address is not a guest link. Nothing of the address is ever displayed. */
        fun parse(url: String): InviteLink? {
            val m = LINK.matchEntire(url.trim()) ?: return null
            val domain = m.groupValues[1]
            if (!Community.isDomain(domain)) return null
            return InviteLink(domain, m.groupValues[2])
        }

        fun isToken(s: String): Boolean = Regex("^[A-Za-z0-9_-]{20,}$").matches(s)
    }
}

/** Blocking OkHttp calls moved off the caller's thread, within [HttpTimeouts.CALL_MS] (a timeout is an IOException: "no connection"). */
internal suspend fun OkHttpClient.fetch(request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
    bounded(request).execute().use { res -> res.code to (res.body?.string() ?: "") }
}

/** belfry.json fetched again: a new document (with its ETag), or "the copy you have is current" (304). */
sealed interface Revalidated {
    data class Fresh(val community: Community, val etag: String?) : Revalidated
    data object NotModified : Revalidated
}

object Discovery {
    /** Fetches and parses belfry.json. Throws IOException when there is none (use the cached copy). */
    suspend fun fetch(domain: String, http: OkHttpClient): Community =
        (revalidate(domain, http, null) as Revalidated.Fresh).community

    /**
     * belfry.json, always asked of the belfry (`Cache-Control: no-cache`, never a stored answer).
     * With the [etag] of the copy the app holds, the belfry may answer 304: [Revalidated.NotModified].
     * Throws IOException when there is no document (offline: keep the copy).
     */
    suspend fun revalidate(domain: String, http: OkHttpClient, etag: String?, currentRelay: String? = null, currentGroups: String? = null): Revalidated {
        val d = Community.cleanDomain(domain)
        if (!Community.isDomain(d)) throw IOException("not a domain")
        return fromEither(d) { host -> belfryJson(host, d, http, etag, currentRelay, currentGroups) }
            ?: throw IOException("no belfry.json")
    }

    /** One host's belfry.json, parsed for DOMAIN (every check stays on the domain, not the host); null = no usable answer. */
    private suspend fun belfryJson(host: String, d: String, http: OkHttpClient, etag: String?, currentRelay: String?, currentGroups: String?): Revalidated? {
        val b = Request.Builder().url("https://$host/.well-known/belfry.json").header("Accept", "application/json").header("Cache-Control", "no-cache")
        if (!etag.isNullOrEmpty()) b.header("If-None-Match", etag)
        return try {
            withContext(Dispatchers.IO) {
                http.bounded(b.build()).execute().use { res ->
                    if (res.code == 304 && !etag.isNullOrEmpty()) return@use Revalidated.NotModified
                    val doc = parseJsonOrNull(res.body?.string() ?: "") as? JsonObject
                    if (res.code !in 200..299 || doc == null || doc["relays"] !is JsonObject) return@use null
                    Revalidated.Fresh(Community.parse(d, doc, currentRelay, currentGroups), res.header("ETag"))
                }
            }
        } catch (e: IOException) {
            null
        }
    }

    /**
     * SRV-129: a belfry also answers its well-known documents at `belfry.<domain>`, so it can be set up before the root
     * domain points to it. The root is asked first; only when it gives no usable answer is `belfry.<domain>` asked.
     * Which one answered is kept per domain for this run of the app (memory only: each cold start asks the root again);
     * when the kept `belfry.` host stops answering, the root is asked again.
     */
    private val viaBelfryHost: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** The host the well-known documents of DOMAIN are fetched from now: the root, or `belfry.<domain>` (SRV-129). */
    fun hostFor(domain: String): String {
        val d = Community.cleanDomain(domain)
        return if (d in viaBelfryHost) "belfry.$d" else d
    }

    /** Forget every `belfry.` choice (a cold start; tests). */
    fun forgetHosts() = viaBelfryHost.clear()

    internal suspend fun <T : Any> fromEither(domain: String, ask: suspend (host: String) -> T?): T? {
        val d = Community.cleanDomain(domain)
        val alt = "belfry.$d".takeUnless { d.startsWith("belfry.") }
        val order = if (alt != null && d in viaBelfryHost) listOf(alt, d) else listOfNotNull(d, alt)
        for (host in order) {
            val answer = ask(host) ?: continue
            if (host == d) viaBelfryHost.remove(d) else viaBelfryHost.add(d)
            return answer
        }
        return null
    }

    /** NIP-05: the key behind NAME@DOMAIN (`_smtp`, `_groups`, a username), or null (no key, or no answer). */
    suspend fun nip05(name: String, domain: String, http: OkHttpClient): String? =
        (nip05Answer(name, domain, http) as? Nip05Answer.Key)?.pubkey

    /** What a NIP-05 lookup said (iOS Discovery.nip05Answer). */
    sealed interface Nip05Answer {
        data class Key(val pubkey: String) : Nip05Answer
        /** The belfry answered: nobody by that name. */
        data object None : Nip05Answer
        /** No answer: offline, a non-200, or a body without a `names` object. */
        data object Failed : Nip05Answer
    }

    /** NIP-05 with "nobody" and "no answer" told apart: only a 200 with a `names` object is an answer. */
    suspend fun nip05Answer(name: String, domain: String, http: OkHttpClient): Nip05Answer =
        fromEither(domain) { host -> nip05At(name, host, http) } ?: Nip05Answer.Failed

    /** One host's answer; null = no usable answer (offline, a non-2xx, no `names` object). */
    private suspend fun nip05At(name: String, host: String, http: OkHttpClient): Nip05Answer? {
        val url = "https://$host/.well-known/nostr.json".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("name", name)?.build() ?: return null
        return try {
            val (code, body) = http.fetch(Request.Builder().url(url).build())
            if (code !in 200..299) return null
            val names = (parseJsonOrNull(body) as? JsonObject)?.get("names").obj() ?: return null
            pick(names, name)?.let { Nip05Answer.Key(it) } ?: Nip05Answer.None
        } catch (e: IOException) {
            null
        }
    }

    internal fun pick(names: JsonObject, name: String): String? {
        val k = names.s(name) ?: names.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.str()
        return k?.lowercase()?.takeIf(Hex::isKey)
    }

    /** The mail bridge's key (SPEC 10). */
    suspend fun bridgeKey(domain: String, http: OkHttpClient): String? = nip05("_smtp", domain, http)

    /** The key that posts e-mail cards and guest joins. */
    suspend fun groupsKey(domain: String, http: OkHttpClient): String? = nip05("_groups", domain, http)
}
