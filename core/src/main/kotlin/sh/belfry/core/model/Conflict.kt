package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.engine.Session
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Rebase

/** A change that wasn't saved because somebody changed the same meanwhile: both versions, for the person to pick (the web's conflict.ts, ui/Conflict.tsx). */
class Conflict(
    val item: OutboxItem,
    /** Whose is there; null: mine, from another device. */
    val by: String?,
    /** [by] is the belfry itself. */
    val belfry: Boolean,
    val at: Long,
    /** What clashes; a thing written in two fields once. */
    val keys: List<String>,
    val theirs: JsonObject,
    val mine: JsonObject,
) {
    /** The channel whose settings these are; null: my profile, the channels' order. */
    val channel: String? get() = item.tag("h")
}

private fun OutboxItem.tag(k: String): String? = tags.firstOrNull { it.size >= 2 && it[0] == k }?.get(1)

/** The changes that wait for the person's choice, of channel H's settings; H null: of my profile and the channels' order. */
fun World.conflicts(h: String? = null): List<OutboxItem> =
    outboxItems.filter { it.status == OutboxStatus.FAILED && it.error == Session.CHANGED_MEANWHILE && it.tag("h") == h }

/** Both versions of [o]; null: nothing is known of the other one here, or nothing clashes any more. */
fun World.conflictOf(o: OutboxItem): Conflict? {
    // (from the log itself: in what the screens read, mine stands in its place)
    val there = log.filter { it.kind == o.kind && (it.pubkey == me || it.pubkey in o.authors) && it.tag("d") == o.tag("d") }
        .maxWithOrNull(compareBy<Event> { it.createdAt }.thenByDescending { it.id }) ?: return null
    val keys = Rebase.clashes(o.base, o.content, there.content, o.fills)
    // (a name is written in two fields, and when a channel was public goes with who can read it)
    val shown = keys.filter { !(it == "display_name" && "name" in keys) && !(it == "periods" && "visibility" in keys) }
    if (shown.isEmpty()) return null
    val by = there.pubkey.takeIf { it != me }
    return Conflict(o, by, by != null && (by == ctx.groupsKey || by == ctx.belfryKey || by == ctx.groupsRelayKey), there.createdAt, shown, Rebase.fields(there.content), Rebase.fields(o.content))
}

/** Every word about it: the web's (Conflict.tsx). */
object ConflictText {
    const val MARK = "Not saved: somebody changed the same meanwhile. Pick one"
    const val ROW = "A change wasn’t saved"
    const val PICK = "pick the one to keep"
    const val KEEP_MINE = "Keep mine"
    const val YOURS = "Yours"
    const val NOT_SAVED = "not saved"
    const val ANOTHER_DEVICE = "From another device"
    fun row(community: String) = "Changed meanwhile in $community. Pick the one to keep."

    private val LABEL = mapOf(
        "name" to "name", "display_name" to "name", "about" to "“About you”", "picture" to "picture", "website" to "website", "nip05" to "address",
        "tags" to "tags", "place" to "place", "share" to "choice of what to share of your place", "visibility" to "Who can read it", "periods" to "Who can read it",
        "posts" to "Posts", "notes" to "Notes", "on" to "Web page", "slug" to "the address of the web page", "order" to "the order of the channels", "categories" to "the categories",
    )
    private val POSTS = mapOf("thread" to "Threads only", "event" to "Events only", "proposal" to "Proposals only", "request" to "Requests")

    private fun own(c: Conflict) = c.channel == null && (c.item.kind == 0 || "share" in c.mine || "tags" in c.mine)

    fun label(c: Conflict, k: String, w: World): String = when {
        k == "on" && c.item.tag("d").orEmpty().startsWith(World.INBOX_D) -> "E-mails from anyone"
        k == "visibility" && c.channel?.let(w::group)?.isPod == true -> "Who can join"
        else -> LABEL[k] ?: "a setting"
    }

    /** Who changed it, by name; null: me, on another device (never named: a profile is readable by others). */
    fun who(c: Conflict, w: World): String? = if (c.by == null) null else if (c.belfry) "The belfry" else w.displayName(c.by)
    private fun first(c: Conflict, w: World): String? = who(c, w)?.let { if (c.belfry) "the belfry" else it.split(' ').first() }

    fun title(c: Conflict, w: World): String {
        val one = label(c, c.keys.first(), w); val several = c.keys.size > 1
        val what = if (several) "${c.keys.size} ${if (own(c)) "things in your profile" else "settings"}" else if (own(c) && c.keys.first() != "about") "Your $one" else one
        val who = who(c, w) ?: return what.replaceFirstChar { it.uppercase() } + (if (several || one == "tags" || one == "the categories") " were" else " was") + " changed meanwhile"
        return "$who changed $what meanwhile"
    }

    fun where(c: Conflict, w: World, community: String): String = c.channel?.let { h -> "Settings of " + channel(h, w) } ?: community
    /** "Ana’s" over their version. */
    fun theirs(c: Conflict, w: World): String = first(c, w)?.let { "$it’s" } ?: "The other one"
    fun keepTheirs(c: Conflict, w: World): String = first(c, w)?.let { "Keep $it’s" } ?: "Keep the other one"
    fun several(c: Conflict, w: World): String = "Keep mine saves only what you changed; the rest ${first(c, w)?.let { "of $it’s" } ?: "of the other one"} stays. " +
        "${keepTheirs(c, w)} drops all of this change of yours."

    private fun channel(id: String, w: World): String = w.group(id)?.let { if (it.type == ChannelType.CHANNEL && (it.id != "general" || it.name.startsWith("#"))) "#" + it.name.removePrefix("#") else it.name } ?: "a channel"

    /** The value of field K as words; of a list of channels only what moved or is new against [other]. */
    fun value(k: String, v: JsonElement?, other: JsonElement?, w: World): String = when (k) {
        "on" -> if (v.isTrue()) "On" else "Off"
        "notes" -> if ((v as? JsonPrimitive)?.content == "false") "Off" else "On"
        "posts" -> POSTS[v.str()] ?: "Anything"
        "visibility" -> if (v.str() == "public") "Public" else "Members only"
        "periods" -> if (((v as? JsonArray)?.lastOrNull() as? JsonArray)?.getOrNull(1) is JsonNull) "Public" else "Members only"
        "share" -> when (v.str()) { "country" -> "Country only"; "none" -> "Nothing"; else -> "City" }
        "place" -> People.placeLabel(v.obj()?.let { People.parsePlace(it) }).ifEmpty { "None" }
        "slug" -> v.str()?.takeIf { it.isNotEmpty() }?.let { "${w.ctx.domain}/$it" } ?: "None"
        "order", "categories" -> {
            val l = (v as? JsonArray).orEmpty(); val only = differ(l, (other as? JsonArray).orEmpty()).first
            l.withIndex().filter { only[it.index] }.joinToString(", ") { (i, x) -> "${i + 1}. " + (x.str()?.let { channel(it, w) } ?: x.obj()?.s("name") ?: "A category") }.ifEmpty { "Without them" }
        }
        else -> if (v is JsonArray) v.mapNotNull { it.str() }.joinToString(", ").ifEmpty { "None" } else v.str()?.takeIf { it.isNotBlank() } ?: "Nothing"
    }

    private fun JsonElement?.isTrue() = (this as? JsonPrimitive)?.content == "true"

    /** A long text in pieces, true = this piece isn't in OTHER; a short one is one piece, unmarked. */
    fun marked(text: String, other: String): List<Pair<String, Boolean>> {
        if (maxOf(text.length, other.length) < 40) return listOf(text to false)
        val a = pieces(text); val only = differ(a, pieces(other)).first
        return a.mapIndexed { i, x -> x to (only[i] && x.isNotBlank()) }
    }

    private fun pieces(t: String): List<String> = Regex("\\s+|\\S+").findAll(t).map { it.value }.toList()

    /** What two lists don't share, by the longest row both have in the same order: true = only here (or moved). */
    fun <T> differ(a: List<T>, b: List<T>): Pair<BooleanArray, BooleanArray> {
        val n = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) n[i][j] = if (a[i] == b[j]) n[i + 1][j + 1] + 1 else maxOf(n[i + 1][j], n[i][j + 1])
        val x = BooleanArray(a.size) { true }; val y = BooleanArray(b.size) { true }
        var i = 0; var j = 0
        while (i < a.size && j < b.size) if (a[i] == b[j]) { x[i++] = false; y[j++] = false } else if (n[i + 1][j] >= n[i][j + 1]) i++ else j++
        return x to y
    }
}
