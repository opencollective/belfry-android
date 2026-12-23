package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str

/**
 * The groups the belfry makes for an event's applications, as people see them (EV-94, Xavier 2026-12-18; a port of iOS
 * BelfryCore/Model/AppGroups.swift at open-belfry/ios 15dc278, web src/core/appgroups.ts): "<Name>'s application to <event>"
 * and "Hosts of <event>". Worked out on the device from the application's records (mine: GET /me/applications; an event I
 * host: GET /events/<link>/applications), kept on the device and never written to the group: the relay serves a private
 * group's name to every member of the belfry (encrypted.md §22), so the name on the relay stays "Application" / "Hosts".
 * Until the record is known the group has no name here. Change it with iOS and the web.
 */
data class AppGroup(
    val kind: Kind,
    /** The event: its d, its link and the title the record gave. */
    val d: String,
    val link: String,
    val title: String,
    /** A thread: whose application it is, and the name the belfry gave for them. */
    val applicant: String? = null,
    val person: String? = null,
) {
    enum class Kind { THREAD, HOSTS }
}

object AppGroups {
    private val THREAD = Regex("^pod-apply-[a-z0-9-]{4,40}$")
    private val HOSTS = Regex("^pod-hosts-[a-z0-9-]{4,40}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    fun isThread(id: String): Boolean = THREAD.matches(id)
    fun isHosts(id: String): Boolean = HOSTS.matches(id)
    /**
     * This app writes in these groups. Every message there goes under the THREAD's key (docs/event-applications.md §6): an ordinary
     * private group's key is wrong there, whoever could read it. False until the thread keys are built (the lead, 2026-12-23): no
     * screen offers it, `Session.send` and the outbox refuse it, and [sh.belfry.core.engine.Enc3Groups] never makes or uses a key.
     */
    const val WRITES = false

    /** A group of these kinds by its id (the relay's name of it is never shown). */
    fun isAppGroup(id: String): Boolean = id.startsWith("pod-apply-") || id.startsWith("pod-hosts-")

    /** The event a list was asked for (an older belfry gives its d alone in each record). */
    data class EventRef(val d: String, val link: String, val title: String)

    /**
     * What one record says: its thread and its hosts' group. MINE: the record is my own application (the applicant is ME);
     * EVENT: the event the list was asked for.
     */
    fun take(raw: JsonElement?, mine: Boolean, me: String, event: EventRef? = null, known: Map<String, AppGroup> = emptyMap()): Map<String, AppGroup> {
        val r = raw.obj() ?: return emptyMap()
        val t = r.s("thread")?.takeIf(::isThread) ?: return emptyMap()
        val h = r.s("hosts")?.takeIf(::isHosts) ?: return emptyMap()
        val ev = r["event"].obj()
        val d = event?.d ?: ev?.s("d") ?: r["event"].str() ?: ""
        if (d.isEmpty()) return emptyMap()
        val link = event?.link ?: ev?.s("link") ?: d
        val title = (event?.title ?: ev?.s("title") ?: "").take(200)
        val person = r["person"].obj()?.s("name")?.take(100)
        val key = r.s("pubkey")?.takeIf { HEX64.matches(it) }
        val applicant = if (mine) me else key ?: known[t]?.applicant
        return mapOf(
            t to AppGroup(AppGroup.Kind.THREAD, d, link, title, applicant, if (mine) null else person ?: known[t]?.person),
            h to AppGroup(AppGroup.Kind.HOSTS, d, link, title),
        )
    }

    /** Every record of an answer's lists (KEYS: `applications`, and for an event's list also `holders`, `earlier`). */
    fun takeAll(body: JsonObject?, keys: List<String>, mine: Boolean, me: String, event: EventRef? = null, known: Map<String, AppGroup>): Map<String, AppGroup> {
        val out = LinkedHashMap(known)
        for (k in keys) for (r in (body?.get(k) as? JsonArray).orEmpty()) out.putAll(take(r, mine, me, event, out))
        return out
    }

    /** The name people read. PROFILE: the applicant's own name when their profile is on the device ("" = not). */
    fun name(g: AppGroup, me: String, profile: String = ""): String {
        val ev = g.title.trim().ifEmpty { "an event" }
        if (g.kind == AppGroup.Kind.HOSTS) return "Hosts of $ev"
        if (g.applicant != null && g.applicant == me) return "Your application to $ev"
        val given = (g.person ?: "").trim()
        val who = profile.ifEmpty { given.ifEmpty { "Someone" } }
        return "$who’s application to $ev"
    }

    /** Kept per account (store key [KEY]) so the names read offline. */
    const val KEY = "app-groups"

    fun toJson(all: Map<String, AppGroup>): String = JsonObject(all.mapValues { (_, g) ->
        JsonObject(mapOf(
            "kind" to JsonPrimitive(g.kind.name.lowercase()), "d" to JsonPrimitive(g.d), "link" to JsonPrimitive(g.link),
            "title" to JsonPrimitive(g.title), "applicant" to (g.applicant?.let(::JsonPrimitive) ?: JsonNull),
            "person" to (g.person?.let(::JsonPrimitive) ?: JsonNull),
        ))
    }).toString()

    fun fromJson(text: String?): Map<String, AppGroup> {
        val o = sh.belfry.core.nostr.parseJsonOrNull(text ?: return emptyMap()).obj() ?: return emptyMap()
        val out = LinkedHashMap<String, AppGroup>()
        for ((id, v) in o) {
            val g = v.obj() ?: continue
            if (!isAppGroup(id)) continue
            val kind = when (g.s("kind")) { "thread" -> AppGroup.Kind.THREAD; "hosts" -> AppGroup.Kind.HOSTS; else -> continue }
            out[id] = AppGroup(kind, g.s("d") ?: continue, g.s("link") ?: continue, g.s("title") ?: "", g.s("applicant"), g.s("person"))
        }
        return out
    }
}

/**
 * EV-96 (server main 459c596b, Xavier 2026-12-21): what an application's group and a hosts' group say about themselves, at the top
 * of their chat, as iOS `AppGroupWords` (ios-round1221 154bb01). Until the record is here: the plain sentence ("this event").
 */
object AppGroupWords {
    /** EV-97: where such a group is, in lists: "in <event>" from its record; null while the record is unknown (never "in Townsquare"). */
    fun place(rec: AppGroup?): String? = rec?.title?.trim()?.takeIf { it.isNotEmpty() }?.let { "in $it" }

    const val VIEW_EVENT = "View event"
    /** Where the message box would be ([AppGroups.WRITES]). */
    const val ANSWER_ON_WEB = "Answer in the web chat for now"
    const val OPEN = "Open"
    const val EMPTY = "No messages yet."

    /** The card's bold line (boards events/app-group-open, hosts-group-open): "Noor Haddad applied to Mill open day · Sat 9 Jan"; DAY: the event's, when it is here. Null: nothing known of a hosts' event. */
    fun head(hosts: Boolean, event: String, who: String, mine: Boolean, day: String?): String? {
        val ev = event.trim()
        val tail = day?.let { " · $it" }.orEmpty()
        if (hosts) return if (ev.isEmpty()) null else ev + tail
        return (if (mine) "You" else who.trim().ifEmpty { "Someone" }) + " applied to " + ev.ifEmpty { "this event" } + tail
    }

    /** What the group is for, under the links. */
    fun about(hosts: Boolean, event: String, mine: Boolean): String =
        if (hosts) "This group is for the co-hosts of ${event.trim().ifEmpty { "this event" }}."
        else "This group is for the co-hosts of this event to talk privately with " + if (mine) "you." else "the applicant."
}
