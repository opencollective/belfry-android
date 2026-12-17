package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

/**
 * The belfry's homepage in the app (UI-88; open-belfry/server docs/branding.md §3; board branding/belfry-home-phone): a
 * member or steward taps the community's name at the top of the Town drawer. `GET /api/v1/belfry-home`, read field by field;
 * kept on the device (UI-72). Visitors and the follow form are the web's.
 */
enum class HomeAudience(val wire: String) { VISITOR("visitor"), MEMBER("member"), STEWARD("steward") }

data class HomeUpdate(
    val channel: String,
    val channelName: String,
    val at: Long,
    val text: String,
    val author: String,
    val picture: String?,
    /** Members only: the author's key and the message's id (opens it). */
    val pubkey: String?,
    val id: String?,
)

data class HomeFace(val pubkey: String, val name: String, val picture: String?, val messages: Int)

data class HomeStats(
    val members: Int = 0,
    val membersNewMonth: Int = 0,
    val openChannels: Int = 0,
    val eventsMonth: Int = 0,
    /** Members and stewards only (null for a visitor's answer). */
    val activeMonth: Int? = null,
    val groups: Int? = null,
    val channels: Int? = null,
)

data class BelfryHome(
    val audience: HomeAudience,
    val name: String,
    val description: String,
    val logo: String?,
    val cover: String?,
    val domain: String,
    /** "2025-03". */
    val since: String?,
    val stats: HomeStats,
    val updates: List<HomeUpdate>,
    val mostActive: List<HomeFace>,
    /** Am I in "Most active lately" (members only). */
    val meMostActive: Boolean?,
    val chatLink: String?,
    /** Stewards only: the belfry's console. */
    val console: String?,
) {
    val steward: Boolean get() = audience == HomeAudience.STEWARD

    companion object {
        private val URL = Regex("^https://[^\\s\"<>]+$")
        private fun https(s: String?): String? = s?.trim()?.takeIf { it.length <= 2000 && URL.matches(it) }
        private fun int(e: JsonElement?): Int? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt()

        /** The answer, field by field: a bad entry is left out, never the whole page. Null when it is not one. */
        fun parse(o: JsonObject?): BelfryHome? {
            if (o == null) return null
            val audience = HomeAudience.entries.firstOrNull { it.wire == o.s("audience") } ?: return null
            val name = o.s("name")?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: return null
            val st = o["stats"].obj()
            val stats = HomeStats(
                members = int(st?.get("members")) ?: 0,
                membersNewMonth = int(st?.get("members_new_month")) ?: 0,
                openChannels = int(st?.get("open_channels")) ?: 0,
                eventsMonth = int(st?.get("events_month")) ?: 0,
                activeMonth = int(st?.get("active_month")),
                groups = int(st?.get("groups")),
                channels = int(st?.get("channels")),
            )
            val updates = o["updates"].arr()?.mapNotNull { e ->
                val u = e.obj() ?: return@mapNotNull null
                val text = u.s("text")?.trim()?.takeIf { it.isNotEmpty() }?.take(280) ?: return@mapNotNull null
                val a = u["author"].obj()
                HomeUpdate(
                    channel = u.s("channel")?.take(80).orEmpty(),
                    channelName = u.s("channel_name")?.trim()?.take(80)?.ifEmpty { null } ?: u.s("channel")?.take(80).orEmpty(),
                    at = (u["at"] as? JsonPrimitive)?.longOrNull ?: 0,
                    text = text,
                    author = a?.s("name")?.trim()?.take(80)?.ifEmpty { null } ?: SOMEBODY,
                    picture = https(a?.s("picture")),
                    pubkey = a?.s("pubkey")?.lowercase()?.takeIf(Hex::isKey),
                    id = u.s("id")?.lowercase()?.takeIf(Hex::isKey),
                )
            }.orEmpty().take(10)
            val faces = o["most_active"].arr()?.mapNotNull { e ->
                val f = e.obj() ?: return@mapNotNull null
                val pk = f.s("pubkey")?.lowercase()?.takeIf(Hex::isKey) ?: return@mapNotNull null
                HomeFace(pk, f.s("name")?.trim()?.take(80)?.ifEmpty { null } ?: SOMEBODY, https(f.s("picture")), int(f["messages"]) ?: 0)
            }.orEmpty().take(5)
            val links = o["links"].obj()
            return BelfryHome(
                audience = audience,
                name = name,
                description = o.s("description")?.trim()?.take(1000).orEmpty(),
                logo = https(o.s("logo")),
                cover = https(o.s("cover")),
                domain = o.s("domain")?.trim()?.lowercase()?.take(253).orEmpty(),
                since = o.s("since")?.takeIf { Regex("^\\d{4}-\\d{2}$").matches(it) },
                stats = stats,
                updates = updates,
                mostActive = faces,
                meMostActive = (o["me"].obj()?.get("most_active") as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull(),
                chatLink = https(links?.s("chat")),
                console = if (audience == HomeAudience.STEWARD) https(links?.s("console")) else null,
            )
        }

        const val SOMEBODY = "Somebody"

        /**
         * The demo's belfry answering from what the device knows: the members, groups and channels here, the newest messages
         * of the main channel as its announcements, who wrote most in the last 30 days.
         */
        fun demo(w: World, name: String, domain: String, steward: Boolean, now: Long, logo: String?, cover: String?): JsonObject {
            val members = w.memberKeys()
            val month = now - 30 * 86_400
            val open = w.groups.filter { it.type == ChannelType.CHANNEL && !it.isPrivate && !it.closed }
            val pods = w.groups.filter { it.isPod && !it.isPrivate }
            val said = HashMap<String, Int>()
            for (g in open) for (m in w.messages(g.id)) if (m.ev.createdAt >= month && m.ev.pubkey in members) said[m.ev.pubkey] = (said[m.ev.pubkey] ?: 0) + 1
            val top = said.entries.sortedByDescending { it.value }.take(5)
            val main = open.firstOrNull { it.id == "general" } ?: open.firstOrNull()
            val news = main?.let { g -> w.messages(g.id).filter { it.text.isNotBlank() }.takeLast(3).reversed() }.orEmpty()
            return buildJsonObject {
                put("audience", JsonPrimitive(if (steward) "steward" else "member"))
                put("name", JsonPrimitive(name))
                put("description", JsonPrimitive("Neighbours sharing tools, food and time along the river."))
                if (logo != null) put("logo", JsonPrimitive(logo))
                if (cover != null) put("cover", JsonPrimitive(cover))
                put("domain", JsonPrimitive(domain))
                put("since", JsonPrimitive("2025-03"))
                put("links", buildJsonObject {
                    put("chat", JsonPrimitive("https://chat.$domain/"))
                    if (steward) put("console", JsonPrimitive("https://belfry.$domain/"))
                })
                put("stats", buildJsonObject {
                    put("members", JsonPrimitive(members.size)); put("members_new_month", JsonPrimitive(1))
                    put("open_channels", JsonPrimitive(open.size)); put("events_month", JsonPrimitive(w.calendar.count { it.start >= now - 30 * 86_400 && it.start <= now + 30 * 86_400 }))
                    put("active_month", JsonPrimitive(said.size)); put("groups", JsonPrimitive(pods.size)); put("channels", JsonPrimitive(open.size))
                })
                put("updates", JsonArray(news.map { m ->
                    buildJsonObject {
                        put("channel", JsonPrimitive(main!!.id)); put("channel_name", JsonPrimitive(main.name)); put("at", JsonPrimitive(m.ev.createdAt))
                        put("text", JsonPrimitive(m.text.take(280)))
                        put("author", buildJsonObject { put("name", JsonPrimitive(w.displayName(m.ev.pubkey))); put("pubkey", JsonPrimitive(m.ev.pubkey)) })
                        put("id", JsonPrimitive(m.ev.id))
                    }
                }))
                put("most_active", JsonArray(top.map { (pk, n) ->
                    buildJsonObject { put("pubkey", JsonPrimitive(pk)); put("name", JsonPrimitive(w.displayName(pk))); put("messages", JsonPrimitive(n)) }
                }))
                put("me", buildJsonObject { put("most_active", JsonPrimitive(true)) })
            }
        }
    }
}

/** Every word of the homepage (board branding/belfry-home-phone) and Me › Privacy's switch (§3.2). */
object HomeText {
    const val SETTINGS = "Settings"
    const val CONSOLE = "Console"
    const val INVITE = "Invite people"
    const val SHARE = "Share"
    const val MOST_ACTIVE = "Most active lately"
    const val GROUPS_AND_CHANNELS = "Groups and channels"
    const val LATEST = "Latest updates"
    const val NO_UPDATES = "No announcements yet."
    const val FAILED = "The belfry's page could not be loaded. Check your connection and try again."
    const val PRIVACY_TITLE = "Show me in Most active lately"
    const val PRIVACY_LINE = "On the community's page, members see who wrote most in open channels this month."

    /** "demo.belfry.sh · 128 members". */
    fun address(domain: String, members: Int): String = listOf(domain, count(members, "member")).filter { it.isNotEmpty() }.joinToString(" · ")

    fun count(n: Int, one: String): String = "$n ${if (n == 1) one else one + "s"}"

    /** "Ana, Lina, Ben and 2 more": first names of the first three. */
    fun faces(names: List<String>): String {
        val first = names.take(3).map { it.trim().substringBefore(' ') }
        val more = names.size - first.size
        return when {
            first.isEmpty() -> ""
            more > 0 -> first.joinToString(", ") + " and $more more"
            first.size == 1 -> first[0]
            else -> first.dropLast(1).joinToString(", ") + " and " + first.last()
        }
    }

    /** "Kitchen crew, Garden team…": the first two names, … when there are more. */
    fun some(names: List<String>): String = names.take(2).joinToString(", ") + if (names.size > 2) "…" else ""

    /** "Ana Silva · #announcements · 2 h". */
    fun updateLine(u: HomeUpdate, now: Long): String = "${u.author} · #${u.channelName} · ${ago(u.at, now)}"

    /** "now", "12 min", "2 h", "yesterday", "3 days", "14 Dec". */
    fun ago(at: Long, now: Long): String {
        val s = (now - at).coerceAtLeast(0)
        return when {
            s < 60 -> "now"
            s < 3600 -> "${s / 60} min"
            s < 86_400 -> "${s / 3600} h"
            s < 2 * 86_400 -> "yesterday"
            s < 7 * 86_400 -> "${s / 86_400} days"
            else -> java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH).format(java.time.Instant.ofEpochSecond(at).atZone(java.time.ZoneOffset.UTC))
        }
    }

    /** The belfry's refusals in our words. */
    val ERRORS = mapOf(
        "relay" to "The belfry can't read its relay just now. Try again in a moment.",
        "not_here" to "Only members of this community have this setting.",
        "invalid" to "The belfry did not take this. Try again.",
    )
}
