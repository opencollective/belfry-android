package sh.belfry.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import sh.belfry.core.crypto.Bech32
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.str
import sh.belfry.core.outbox.OutboxItem
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the screens show, derived from the local event log plus the queued outbox items
 * (SPEC 6): an immutable snapshot. Build a new one when the log or the outbox changes; every view
 * is computed on first use and cached. Port of the web chat's `src/core/model.ts` (+ people.ts,
 * access.ts canAdmin and the feed logic of ui/Chat.tsx).
 *
 * Nothing here reads the clock: functions that depend on the time take `now` (Unix seconds).
 *
 * [prev], the snapshot before this one, is only a way to do less work: when this log is that
 * one plus a few everyday events (messages, reactions, thread replies, seen markers, to-do steps
 * in ordinary channels; gift wraps), what [prev] worked out for the channels they did not touch
 * is taken over as it is, the very same objects. Anything else (a deletion, an edit, a profile,
 * membership, an event, a proposal, a change in the outbox, another context) and everything is
 * worked out again. The result is the same with or without [prev] (WorldCarryTest).
 */
class World(events: List<Event>, outbox: List<OutboxItem> = emptyList(), val ctx: WorldContext, prev: World? = null) {

    val me: String get() = ctx.me

    /** The whole outbox, oldest first (gift wraps on their way included). */
    val outboxItems: List<OutboxItem> = outbox.sortedBy { it.createdAt }

    internal val log: List<Event> = events
    private val pendingItems: List<OutboxItem> = outbox.filter { it.signed == null }
    private val pendingById: Map<String, OutboxItem> = pendingItems.associateBy { it.localId }

    /** A queued decision on a belfry or agent request shows nothing here; a group's refused one neither (UI-71). */
    private fun hidden(o: OutboxItem): Boolean = o.isCall || o.status == sh.belfry.core.outbox.OutboxStatus.FAILED &&
        // a refused application is not "Applied": the event offers to apply again
        (o.isDecision || o.kind == 9021 && o.tags.any { it.size >= 2 && it[0] == "ticket" })

    // ---- what the snapshot before already worked out -----------------------------------------------

    /** The channels whose events changed since [prev] and whether to-dos did; null: nothing is taken over. */
    private class Delta(val groups: Set<String>, val tasks: Boolean, val added: List<Event>, val pureAppend: Boolean)
    private val delta: Delta? = prev?.let { deltaFrom(it) }

    private fun deltaFrom(prev: World): Delta? {
        val old = prev.log
        if (old.size > log.size || prev.ctx != ctx || prev.pendingItems != pendingItems) return null
        for (i in old.indices) if (old[i] !== log[i]) return null
        val groups = HashSet<String>()
        var tasks = pendingItems.any { it.kind in 2100..2103 }
        val addedCount = log.size - old.size
        val added = ArrayList<Event>(addedCount)
        var pureAppend = pendingItems.isEmpty()
        for (i in old.size until log.size) {
            val e = log[i]
            val h = e.t("h")
            if (!isEveryday(e, h)) return null
            added.add(e)
            if (h != null) groups.add(h)
            if (e.kind in 2100..2103) tasks = true
            if (pureAppend && (e.kind in 39000..39003 || replaceKey(e) != null)) pureAppend = false
        }
        // what waits in the outbox is shown from fresh copies: its channels are worked out again
        for (p in pendingItems) p.tags.firstOrNull { it.isNotEmpty() && it[0] == "h" }?.getOrNull(1)?.let(groups::add)
        return Delta(groups, tasks, added, pureAppend)
    }

    /** All events, queued ones shown as if published (not the pre-signed gift wraps). In arrival order. */
    val all: List<Event> = if (delta != null && delta.pureAppend && prev != null) {
        if (delta.added.isEmpty()) prev.all
        else ArrayList<Event>(prev.all.size + delta.added.size).apply { addAll(prev.all); addAll(delta.added) }
    } else {
        newestCopies(relaySigned(if (pendingItems.isEmpty()) events else events + pendingItems.filterNot(::hidden).map { it.asEvent(ctx.me) }, ctx.groupsRelayKey), ctx.relayCopies)
    }

    /**
     * SPEC 19.94: the groups' relay metadata (39000–39003) can be trusted here: the groups relay's own key (its NIP-11
     * `self`, [WorldContext.groupsRelayKey]) is known, and every 39000–39003 by another author was left out of [all]
     * (names, access, private, admins, members). False: shown as before, but never a ground for who can read a private
     * group (its writes hold).
     */
    val groupMetaTrusted: Boolean get() = ctx.groupsRelayKey != null

    /** SPEC 19.94: H's newest 39002 by the groups relay's key (its date and members); null when that key isn't known or none is here. */
    fun relayMembers(h: String): Pair<Long, Set<String>>? {
        val key = ctx.groupsRelayKey ?: return null
        val n = ofKind(39002).filter { it.pubkey == key && it.t("d") == h }.maxWithOrNull(BY_TIME) ?: return null
        return n.createdAt to n.tags.filter { it.size >= 2 && it[0] == "p" && Hex.isKey(it[1]) }.mapTo(LinkedHashSet()) { it[1] }
    }

    /**
     * Changes when anything a message row may show from outside its own channel changed
     * (profiles, membership, events, proposals, pods, the outbox, who is who): the same object as
     * the snapshot before when only everyday events arrived. See [feedKey].
     */
    val epoch: Any = if (delta != null) prev!!.epoch else Any()

    private fun <V : Any> seeded(prev: World?, drop: Boolean = false, pick: (World) -> ConcurrentHashMap<String, V>): ConcurrentHashMap<String, V> {
        val out = ConcurrentHashMap<String, V>()
        val d = delta ?: return out
        if (prev != null && !drop) for ((k, v) in pick(prev)) if (k !in d.groups) out[k] = v
        return out
    }

    private fun <T : Any> kept(prev: World?, pick: (World) -> Lazy<T>): T? =
        if (delta != null && prev != null) pick(prev).takeIf { it.isInitialized() }?.value else null

    /**
     * Whether a group is private, from what is said of it in order of time. "Private" counts at once, whoever says it, and over
     * "public" of the same second. Once the relay's own copy (39000) says it, only a later 39000 says otherwise: never a change
     * somebody asked for (9002, 9007), sent, waiting or refused.
     */
    private class Privacy {
        private var at = Long.MIN_VALUE
        private var now = false
        private var byRelay = false
        fun said(private: Boolean, e: Event): Boolean {
            val relay = e.kind == 39000
            if (private) { now = true; at = maxOf(at, e.createdAt); if (relay) byRelay = true }
            else if (e.createdAt > at && (relay || !byRelay)) { now = false; byRelay = false }
            return now
        }
    }

    /** [all] by `created_at`, ties by id. */
    val sorted: List<Event> by lazy { all.sortedWith(BY_TIME) }

    /** The outbox item behind an event that is not sent yet (queued or failed), else null. */
    fun pending(eventId: String): OutboxItem? = pendingById[eventId]
    fun isPending(eventId: String): Boolean = pendingById.containsKey(eventId)

    private val keptByH: Map<String, List<Event>>? = if (delta != null && delta.pureAppend) kept(prev) { it.byHLazy } else null
    private val byHLazy: Lazy<Map<String, List<Event>>> = lazy {
        val base = keptByH
        if (base != null && delta != null) {
            if (delta.added.isEmpty()) base
            else {
                val out = HashMap<String, List<Event>>(base)
                val touched = HashMap<String, ArrayList<Event>>()
                for (e in delta.added) {
                    val h = e.t("h") ?: continue
                    touched.getOrPut(h) { ArrayList<Event>((base[h]?.size ?: 0) + 2).apply { base[h]?.let(::addAll) } }.add(e)
                }
                if (touched.isEmpty()) base else { out.putAll(touched); out }
            }
        } else {
            val out = HashMap<String, MutableList<Event>>()
            for (e in all) { val h = e.t("h") ?: continue; out.getOrPut(h) { ArrayList() }.add(e) }
            out
        }
    }
    private val byH: Map<String, List<Event>> by byHLazy

    private val keptByKind: Map<Int, List<Event>>? = if (delta != null && delta.pureAppend) kept(prev) { it.byKindLazy } else null
    private val byKindLazy: Lazy<Map<Int, List<Event>>> = lazy {
        val base = keptByKind
        if (base != null && delta != null) {
            if (delta.added.isEmpty()) base
            else {
                val out = HashMap<Int, List<Event>>(base)
                val touched = HashMap<Int, ArrayList<Event>>()
                for (e in delta.added) {
                    touched.getOrPut(e.kind) { ArrayList<Event>((base[e.kind]?.size ?: 0) + 2).apply { base[e.kind]?.let(::addAll) } }.add(e)
                }
                out.putAll(touched)
                out
            }
        } else {
            all.groupBy { it.kind }
        }
    }
    private val byKind: Map<Int, List<Event>> by byKindLazy

    /** Group id → who claimed the printed card it was started from (SPEC 19.75: the card line's `p`). */
    private val keptCardClaimers: Map<String, String>? = kept(prev) { it.cardClaimersLazy }
    private val cardClaimersLazy: Lazy<Map<String, String>> = lazy { keptCardClaimers ?: CardAuthors.claimers(ofKind(9), ctx.groupsKey) }
    private val cardClaimers: Map<String, String> by cardClaimersLazy
    private val sortedByH: ConcurrentHashMap<String, List<Event>> = seeded(prev) { it.sortedByH }

    private class AuthorLookup(val base: AuthorLookup?, val own: Map<String, String>, val depth: Int) {
        operator fun get(id: String): String? = own[id] ?: base?.get(id)
    }

    /** Who wrote each event, by id (deletions and edits count only from the author). */
    private val keptAuthorLookup: AuthorLookup? = if (delta != null && delta.pureAppend) kept(prev) { it.authorLookupLazy } else null
    private val authorLookupLazy: Lazy<AuthorLookup> = lazy {
        val base = keptAuthorLookup
        if (base != null && delta != null && base.depth < 32) {
            if (delta.added.isEmpty()) base
            else AuthorLookup(base, delta.added.associate { it.id to it.pubkey }, base.depth + 1)
        } else {
            val out = HashMap<String, String>(all.size * 2)
            for (e in all) out[e.id] = e.pubkey
            AuthorLookup(null, out, 0)
        }
    }
    private val authorOf: AuthorLookup by authorLookupLazy

    /** Events carrying this `h`, in arrival order. */
    private fun inGroup(id: String): List<Event> = byH[id] ?: emptyList()
    private fun inGroupSorted(id: String): List<Event> = sortedByH.getOrPut(id) { inGroup(id).sortedWith(BY_TIME) }
    internal fun ofKind(kind: Int): List<Event> = byKind[kind] ?: emptyList()
    /** A group's events by time (Events.kt reads an event's people from them). */
    internal fun groupEventsSorted(id: String): List<Event> = inGroupSorted(id)

    // ---- deletion ------------------------------------------------------------------------------

    /** Deleted event ids and addresses (`kind:pubkey:d`): kind 5 by the same author, kind 9005 by a moderator. */
    private val keptDeleted: Set<String>? = kept(prev) { it.deletedLazy }
    private val deletedLazy: Lazy<Set<String>> = lazy {
        val base = keptDeleted
        if (base != null && delta != null) {
            val k5 = ofKind(5)
            if (k5.isEmpty() || delta.added.isEmpty()) base
            else {
                val addedById = delta.added.associate { it.id to it.pubkey }
                var extra: HashSet<String>? = null
                for (e in k5) for (t in e.tags) {
                    if (t.size >= 2 && t[0] == "e" && addedById[t[1]] == e.pubkey && t[1] !in base) {
                        (extra ?: HashSet(base).also { extra = it }).add(t[1])
                    }
                }
                extra ?: base
            }
        } else {
            val out = HashSet<String>()
            val authors = authorOf
            for (e in ofKind(9005)) for (t in e.tags) if (t.size >= 2 && t[0] == "e" && t[1].isNotEmpty()) out.add(t[1])
            for (e in ofKind(5)) for (t in e.tags) {
                if (t.size < 2) continue
                if (t[0] == "e" && authors[t[1]] == e.pubkey) out.add(t[1])
                if (t[0] == "a" && t[1].split(":").getOrNull(1) == e.pubkey) out.add(t[1])
            }
            out
        }
    }
    val deleted: Set<String> by deletedLazy

    // ---- profiles ------------------------------------------------------------------------------

    private val keptProfiles: Map<String, Profile>? = kept(prev) { it.profilesLazy }
    private val profilesLazy: Lazy<Map<String, Profile>> = lazy { keptProfiles ?: readProfiles() }
    val profiles: Map<String, Profile> by profilesLazy

    private fun readProfiles(): Map<String, Profile> {
        val out = HashMap<String, Profile>()
        val guests = ArrayList<Pair<String, String>>()
        for (e in ofKind(9000)) {
            val name = e.t("name")
            val p = e.t("p")
            if (!name.isNullOrEmpty() && !p.isNullOrEmpty()) guests.add(p to name.sliceUnits(100))
        }
        for (e in ofKind(0)) {
            val had = out[e.pubkey]
            if (had != null && had.at >= e.createdAt) continue
            val o = parseJsonOrNull(e.content).obj() ?: continue
            out[e.pubkey] = Profile(
                name = o["display_name"].str()?.takeIf { it.isNotEmpty() } ?: o["name"].str(),
                picture = o["picture"].str(),
                nip05 = o["nip05"].str(),
                about = o["about"].str() ?: "",
                at = e.createdAt,
            )
        }
        for ((pk, name) in guests) {
            val had = out[pk]
            if (had?.name.isNullOrEmpty()) out[pk] = (had ?: Profile()).copy(name = name)
        }
        return out
    }

    /** The name other people know someone by (never "You"): e-mail From lines, mentions. "" when unknown. */
    fun realName(pubkey: String): String {
        // docs/agents.md: the member's name for their agent first, then its own profile name
        ctx.agentNames[pubkey]?.let { if (it.isNotEmpty() && pubkey in ctx.agents) return it }
        val p = profiles[pubkey]
        return p?.name?.takeIf { it.isNotEmpty() } ?: p?.nip05?.substringBefore('@')?.takeIf { it.isNotEmpty() } ?: ""
    }

    fun displayName(pubkey: String): String {
        if (pubkey == me) return "You"
        // never a key as a name (Xavier, 2026-11-18)
        // no profile: "Somebody", an agent "An agent", never "unknown" (canvas Main, 2026-11-19; web to-do bbd452d5)
        // a reading guest (a 9000 tagged reading, never named): "Guest" until they save (SPEC 19.77; cards/contribute-save)
        return realName(pubkey).ifEmpty { if (isAgent(pubkey)) AN_AGENT else if (pubkey in readingAnywhere) GuestTopic.GUEST_NAME else SOMEBODY }
    }

    /** Keys that are reading somewhere (guest mode), whatever else they are in. */
    private val readingAnywhere: Set<String> by lazy { groups.flatMapTo(HashSet()) { it.reading } }

    /** The name over a message: "Drop box" for an upload through a drop link by a key without a profile. */
    fun nameOver(m: Message): String =
        if (m.viaDropBox && profiles[m.pubkey]?.name.isNullOrEmpty()) "Drop box" else displayName(m.author)

    fun aboutOf(pubkey: String): String = profiles[pubkey]?.about ?: ""

    /** My address here (`<username>@<domain>`), from my profile's nip05; null when I have none. */
    /**
     * My address as shown: on this belfry `username@<primary>` (belfry.json `domains.primary`, re-read with the
     * document), whichever of its names my profile's nip05 carries; an address elsewhere as the profile says.
     */
    val myAddress: String? by lazy { profiles[me]?.nip05?.lowercase()?.takeIf { it.contains('@') }?.let(::shownAddress) }

    /** ADDRESS on one of this belfry's names → `username@<primary>`; else as it is. */
    fun shownAddress(address: String): String {
        val at = address.lastIndexOf('@')
        if (at <= 0) return address
        val d = address.substring(at + 1).lowercase()
        val own = d == ctx.domain.lowercase() || d in ctx.ownDomains
        val shown = ctx.shownDomain.ifEmpty { ctx.domain }
        return if (own && shown.isNotEmpty()) address.substring(0, at) + "@" + shown else address
    }

    // ---- groups (NIP-29) -----------------------------------------------------------------------

    private class G(val id: String, at: Long) {
        var name = id
        var rawName = ""
        var about = ""
        var picture: String? = null
        var tags: List<String> = emptyList()
        var kept: List<sh.belfry.core.nostr.Tag> = emptyList()
        var expenses: sh.belfry.core.nostr.Tag? = null
        var expensesFrom: Event? = null
        var createdAt = at
        var lastActivity = at
        var members = LinkedHashSet<String>()
        /** Guest mode (SPEC 19.26): keys that opened a guest link and have not joined. */
        val reading = LinkedHashSet<String>()
        var admins = LinkedHashSet<String>()
        var relayAdmins: Set<String> = emptySet()
        /** Made admin by their latest role 9000 / 9001 (never the relay's 39001). */
        val roleAdmins = LinkedHashSet<String>()
        var parent: String? = null
        var parentAssumed = false
        val sharedIn = LinkedHashSet<String>()
        var closed = false
        var isPrivate = false
        var prompt: String? = null
        var vouches = 0
        var archived = false
        val applications = ArrayList<Application>()
        var pending = false
        var creator: String? = null
        /** Who signed its first 9007: the key the relay lets moderate (the groups key for a printed card's group). */
        var maker: String? = null
        var listedAdmins: Set<String>? = null
        val metaAt = HashMap<String, Long>()
    }

    /**
     * Every group that is there (archived ones too: SPEC 19.30), `general` first then by latest
     * activity; the deleted ones (a 9008, or the relay said it has none: [WorldContext.groupsAbsent]);
     * per id its newest 9007 / 9002 / 39000.
     */
    class GroupIndex(val all: List<Group>, val deleted: Set<String>, val newestMeta: Map<String, Long>, val hiddenPrivate: Set<String> = emptySet())

    private val keptGroupIndex: GroupIndex? = kept(prev) { it.groupIndexLazy }
    private val groupIndexLazy: Lazy<GroupIndex> = lazy {
        val base = keptGroupIndex
        if (base != null && delta != null) carryGroups(base, delta.added) ?: readGroups()
        else readGroups()
    }
    val groupIndex: GroupIndex by groupIndexLazy

    /** The groups in lists: `general` first, then by latest activity. Not deleted, not archived (SPEC 19.30). */
    val groups: List<Group> by lazy { groupIndex.all.filter { !it.archived } }

    /** Every group that is there, archived ones too (a card, a link, search). */
    val allGroups: List<Group> get() = groupIndex.all

    private fun carryGroups(base: GroupIndex, added: List<Event>): GroupIndex? {
        if (added.isEmpty()) return base
        val byId = HashMap<String, Group>(base.all.size * 2)
        for (g in base.all) byId[g.id] = g
        var updated: HashMap<String, Group>? = null
        var anyActivityChange = false
        for (e in added) {
            val h = e.t("h")
            if (h.isNullOrEmpty()) continue
            if (h in base.deleted || h in base.hiddenPrivate) return null
            val g = updated?.get(h) ?: byId[h] ?: return null
            if (e.createdAt < g.createdAt) return null
            if (e.kind == 9) {
                if (CardAuthors.isCardLine(e, ctx.groupsKey)) return null
                val newAct = maxOf(g.lastActivity, e.createdAt)
                val addMember = e.pubkey !in g.members && (e.pubkey == me || e.pubkey !in g.reading)
                if (newAct != g.lastActivity || addMember) {
                    if (newAct != g.lastActivity) anyActivityChange = true
                    val nextMembers = if (addMember) LinkedHashSet<String>(g.members.size + 1).apply { addAll(g.members); add(e.pubkey) } else g.members
                    (updated ?: HashMap<String, Group>().also { updated = it })[h] = g.copy(lastActivity = newAct, members = nextMembers)
                }
            }
        }
        val ups = updated ?: return base
        val list = ArrayList<Group>(base.all.size)
        for (g in base.all) list.add(ups[g.id] ?: g)
        if (anyActivityChange) {
            // Tie-break guard: if any bumped lastActivity ties another group's, fall back to readGroups() for exact insertion-order ties.
            for ((id, ug) in ups) {
                if (ug.id == "general") continue
                for (other in list) if (other.id != id && other.id != "general" && other.lastActivity == ug.lastActivity) return null
            }
            list.sortWith(compareBy<Group> { if (it.id == "general") 0 else 1 }.thenByDescending { it.lastActivity })
        }
        return GroupIndex(list, base.deleted, base.newestMeta, base.hiddenPrivate)
    }

    private fun readGroups(): GroupIndex {
        // Build group index without sorting the entire 30k-event log: only group-state events
        // (~1% of the log) and pod/proposal announcements need time ordering.
        val earliest = HashMap<String, Event>()
        for ((h, list) in byH) {
            if (h.isEmpty()) continue
            var minEv: Event? = null
            for (e in list) if (minEv == null || BY_TIME.compare(e, minEv) < 0) minEv = e
            if (minEv != null) earliest[h] = minEv
        }
        val structural = ArrayList<Event>()
        for (k in STRUCTURAL_GROUP_KINDS) {
            for (e in ofKind(k)) {
                val id = if (k in 39000..39003) e.t("d") else e.t("h")
                if (id.isNullOrEmpty()) continue
                if (k == 1985 && e.t("L") != GUEST_NS) continue
                structural.add(e)
                if (k in 39000..39003) {
                    val cur = earliest[id]
                    if (cur == null || BY_TIME.compare(e, cur) < 0) earliest[id] = e
                }
            }
        }
        structural.sortWith(BY_TIME_RELAY_LAST)

        val map = LinkedHashMap<String, G>(earliest.size * 2)
        for ((id, minEv) in earliest.entries.sortedWith(compareBy(BY_TIME) { it.value })) {
            map[id] = G(id, minEv.createdAt)
        }

        val applied = LinkedHashMap<Pair<String, String>, Event>()
        val decided = HashMap<Pair<String, String>, Long>()
        val gone = HashSet<String>()
        val newestMeta = HashMap<String, Long>()
        val byRole = LinkedHashMap<Pair<String, String>, Boolean>()
        val created = HashMap<String, Long>()
        val removed = HashMap<String, Long>()
        val removedMe = HashMap<String, Boolean>()
        val last39002 = HashMap<String, Event>()
        val privacy = HashMap<String, Privacy>()
        val lastRemoved = HashMap<Pair<String, String>, Event>()

        for (e in structural) {
            val id = (if (e.kind in 39000..39003) e.t("d") else e.t("h")) ?: continue
            if (id.isEmpty()) continue
            val g = map.getOrPut(id) { G(id, e.createdAt) }
            // deleted by a 9008 only when it is newer than every 9007 (a group made again lives)
            if (e.kind == 9008) removed[id] = maxOf(removed[id] ?: 0, e.createdAt)
            if (e.kind == 9007) {
                created[id] = maxOf(created[id] ?: 0, e.createdAt)
                g.createdAt = minOf(g.createdAt, e.createdAt)
                if (isPending(e.id)) g.pending = true
                // a printed card's group: its creator is who claimed the card, not the groups key (SPEC 19.75)
                if (g.creator == null) { g.creator = realAuthor(e); g.maker = e.pubkey }
            }
            // archived: the latest 9002 that says anything about it (never #general)
            if (e.kind == 9002 && id != "general") {
                val a = e.t("archived")
                if (a != null && (g.metaAt["archived"] ?: 0) <= e.createdAt) { g.archived = a == "1"; g.metaAt["archived"] = e.createdAt }
            }
            if (e.kind == 9007 || e.kind == 9002 || e.kind == 39000) {
                newestMeta[id] = maxOf(newestMeta[id] ?: 0, e.createdAt)
                for (k in META) {
                    val v = e.t(k) ?: continue
                    if ((g.metaAt[k] ?: 0) > e.createdAt) continue
                    when (k) { "name" -> { g.name = v; g.rawName = v }; "about" -> g.about = v; else -> g.picture = v }
                    g.metaAt[k] = e.createdAt
                }
                // CH-123: the current metadata's `t` tags are its hashtags (a 9002 / 39000 without any has none); never an app group's (EV-94)
                if (e.kind != 9007 && (g.metaAt["tags"] ?: 0) <= e.createdAt) {
                    g.tags = if (AppGroups.isAppGroup(id)) emptyList() else GroupTags.read(e.tags)
                    g.metaAt["tags"] = e.createdAt
                }
                // read like `archived`: the newest that carries a valid tag (the same second: the lowest id), whichever kind; an older app's
                // 9002 without it changes nothing
                e.tags.filter { it.firstOrNull() == "expenses" }.singleOrNull()?.takeIf { Expenses.settingTag(it) != null }?.let { t ->
                    val was = g.expensesFrom
                    if (was == null || e.createdAt > was.createdAt || (e.createdAt == was.createdAt && e.id < was.id)) { g.expenses = t; g.expensesFrom = e }
                }
                if (e.kind == 39000 && (g.metaAt["kept"] ?: 0) <= e.createdAt) { g.kept = KeepTags.ofGroup(e.tags); g.metaAt["kept"] = e.createdAt }
                val access = if (e.tags.any { it.firstOrNull() == "closed" }) true else if (e.tags.any { it.firstOrNull() == "open" } || e.kind == 39000) false else null // (the relay's own copy without `closed` is an open group: it lets anyone in)
                if (access != null && (g.metaAt["closed"] ?: 0) <= e.createdAt) { g.closed = access; g.metaAt["closed"] = e.createdAt }
                // SPEC 19.59: `private` / `public` (NIP-29); a 9002 that says neither keeps what was said
                val priv = if (e.tags.any { it.firstOrNull() == "private" }) true else if (e.tags.any { it.firstOrNull() == "public" }) false else null
                if (priv != null) g.isPrivate = privacy.getOrPut(id) { Privacy() }.said(priv, e)
                val prompt = e.t("prompt")
                if (prompt != null && (g.metaAt["prompt"] ?: 0) <= e.createdAt) { g.prompt = prompt; g.metaAt["prompt"] = e.createdAt }
                // the vouches rule goes with the access tags: open / closed without it = admins accept
                val v = e.t("vouches")
                if ((access != null || v != null) && (g.metaAt["vouches"] ?: 0) <= e.createdAt) {
                    g.vouches = if (access == false) 0 else (v?.toIntOrNull() ?: 0).coerceIn(0, 5)
                    g.metaAt["vouches"] = e.createdAt
                }
            }
            // admins (SPEC 19.29): the relay's latest 39001 (zooid lists only its own keys, the
            // belfry's admins and the creator), the creator, and admins by role
            if (e.kind == 39001) g.listedAdmins = e.tags.filter { it.size >= 2 && it[0] == "p" }.mapTo(LinkedHashSet()) { it[1] }
            if (e.kind == 39002) {
                g.members = e.tags.filter { it.size >= 2 && it[0] == "p" }.mapTo(LinkedHashSet()) { it[1] }
                last39002[id] = e
            }
            if (e.kind == 9000 || e.kind == 9001) {
                if (e.hasTag("p", me)) removedMe[id] = e.kind == 9001
                val p = e.t("p")
                if (!p.isNullOrEmpty()) {
                    if (e.kind == 9000) g.members.add(p) else { g.members.remove(p); lastRemoved[id to p] = e }
                    decided[id to p] = e.createdAt
                    // guest mode: a 9000 tagged `reading` is someone who opened a guest link and has
                    // not joined; a later 9000 without it (they joined), a 9001 or a label ends it
                    if (e.kind == 9000 && e.t(GuestMode.TAG) == "1") g.reading.add(p) else g.reading.remove(p)
                    // an admin by role (co-hosts, POST /group-roles): put in with ["p", k, "admin"]; a
                    // later 9000 tagged ["role", "member"] or a 9001 ends it (a ticket's 9000 does not)
                    if (e.kind == 9000 && e.tags.any { it.size >= 3 && it[0] == "p" && it[1] == p && it[2] == "admin" }) byRole[id to p] = true
                    else if (e.kind == 9001 || e.t("role") == "member") byRole[id to p] = false
                }
            }
            if (e.kind == 9021) {
                // an event's application or waitlist place is not a join
                if (!g.closed && e.tags.none { it.firstOrNull() == "waitlist" || it.firstOrNull() == "ticket" }) g.members.add(e.pubkey) else applied[id to e.pubkey] = e
            }
            if (e.kind == 9022) { g.members.remove(e.pubkey); lastRemoved[id to e.pubkey] = e; applied.remove(id to e.pubkey) }
            if (e.kind == 1985 && e.t("L") == GUEST_NS && e.tags.any { it.size >= 2 && it[0] == "l" && (it[1] == "saved" || it[1] == "member") }) {
                e.t("p")?.let(g.reading::remove)
            }
        }
        // Single linear pass over kind-9 messages: lastActivity, author membership, and pod/proposal parent announcements.
        val maxKind9 = HashMap<Pair<String, String>, Event>()
        val subAnnouncements = ArrayList<Event>()
        for (e in ofKind(9)) {
            val id = e.t("h") ?: continue
            if (id.isEmpty()) continue
            val g = map[id] ?: continue
            if (e.createdAt > g.lastActivity) g.lastActivity = e.createdAt
            if (CardAuthors.by(e, ctx.groupsKey) == null && !CardAuthors.isCardLine(e, ctx.groupsKey)) {
                val key = id to e.pubkey
                val prev9 = maxKind9[key]
                if (prev9 == null || BY_TIME.compare(e, prev9) > 0) maxKind9[key] = e
            }
            if (podOf(e) != null || proposalOf(e) != null) subAnnouncements.add(e)
        }
        for ((key, ev) in maxKind9) {
            val g = map[key.first] ?: continue
            val r39002 = last39002[key.first]
            if (r39002 != null && BY_TIME.compare(ev, r39002) <= 0) continue
            val rem = lastRemoved[key]
            if (rem != null && BY_TIME.compare(ev, rem) <= 0) continue
            g.members.add(key.second)
        }
        for (g in map.values) {
            val a = LinkedHashSet<String>()
            g.listedAdmins?.let(a::addAll)
            g.maker?.let(a::add)
            g.relayAdmins = LinkedHashSet(a)
            // … and the person a printed card's group was made for (an admin by role too: the claim's 9000)
            g.creator?.let(a::add)
            g.admins = a
        }
        for ((k, on) in byRole) if (on) map[k.first]?.let { it.admins.add(k.second); it.roleAdmins.add(k.second) }
        // … and until then they are in no member list or count (the relay's 39002 has their key)
        for (g in map.values) for (p in g.reading) if (p != me) g.members.remove(p)
        // a pod or proposal lives where it was announced: the first post carrying its tag
        if (subAnnouncements.isNotEmpty()) {
            subAnnouncements.sortWith(BY_TIME)
            for (e in subAnnouncements) {
                val sub = podOf(e) ?: proposalOf(e) ?: continue
                val h = e.t("h")
                val g = map[sub] ?: continue
                if (h.isNullOrEmpty() || h == sub) continue
                g.sharedIn.add(h)
                if (g.parent == null) g.parent = h
            }
        }
        // EV-97: an application's or hosts' group belongs to its event, never to the Townsquare: no parent is assumed
        for (g in map.values) if ((isPodId(g.id) || isProposalId(g.id)) && g.parent == null && !AppGroups.isAppGroup(g.id)) { g.parent = "general"; g.parentAssumed = true }
        if (ctx.placeNames) for (g in map.values) PlaceNames.display(g.id, g.name)?.let { g.name = it }
        // EV-94: an application's thread / a hosts' group reads by its record, never by the relay's word ("Application")
        for (g in map.values) if (AppGroups.isAppGroup(g.id)) {
            val rec = ctx.appGroups[g.id]
            val n = rec?.let { AppGroups.name(it, me, it.applicant?.let(::realName) ?: "") } ?: ""
            g.name = n.ifEmpty { g.id }; g.rawName = n
        }
        for ((k, e) in applied) {
            val g = map[k.first] ?: continue
            // a Private group takes no requests: its 9021s are never shown or answered (SPEC 19.59)
            if (g.isPrivate) continue
            if (e.pubkey in g.members || (decided[k] ?: 0) >= e.createdAt) continue
            g.applications.add(Application(e.pubkey, e.content, e.createdAt, e))
        }
        // deleted (SPEC 19.30): a 9008, or the relay said it has no such group and nothing newer
        // about it arrived since (never one I am still creating, never #general)
        for ((id, at) in removed) if (at > (created[id] ?: -1)) gone.add(id)
        // absence counts only for channels and groups this device holds no metadata of at all
        // (events and proposals never; a group known from its own 39000 / 9007 / 9002 is live, and
        // its events arriving later clear the mark: web groupstate.ts)
        for (id in ctx.groupsAbsent.keys) if (Presence.mayBeAbsent(id) && id !in newestMeta && map[id]?.pending != true) gone.add(id)
        // a Private group I'm not in is in no list, card, count or search (SPEC 19.59): left out here
        // … but one I was removed from stays, read only, with its "removed you" line (SPEC 19.88, encrypted/group-removed-self)
        val hidden = map.values.filter { GroupJoin.hides(it.isPrivate, me, it.members, it.admins, it.reading) && removedMe[it.id] != true }.mapTo(HashSet()) { it.id }
        val all = map.values.filter { it.id !in gone && it.id !in hidden }
            .sortedWith(compareBy<G> { if (it.id == "general") 0 else 1 }.thenByDescending { it.lastActivity })
            .map {
                // never the id as a name (Xavier, 2026-11-18): until its metadata arrives, the kind's word
                val named = it.rawName.isNotEmpty() || it.name != it.id
                Group(
                    id = it.id, name = if (named) it.name else kindWord(typeOfId(it.id)), named = named, about = it.about, picture = it.picture, createdAt = it.createdAt,
                    lastActivity = it.lastActivity, members = it.members, admins = it.admins, type = typeOfId(it.id),
                    parent = it.parent, parentAssumed = it.parentAssumed, sharedIn = it.sharedIn, closed = it.closed, prompt = it.prompt, applications = it.applications, pending = it.pending,
                    reading = it.reading, archived = it.archived, vouches = it.vouches, rawName = it.rawName,
                    relayAdmins = it.relayAdmins, creator = it.creator, isPrivate = it.isPrivate, tags = it.tags, kept = Expenses.keptWith(it.kept, it.expenses), expenses = Expenses.settingTag(it.expenses),
                    // MOD-9…11: a closed group's own stewards = who made it (the 9007's author, or the `by` key when the groups
                    // key signed it) + admins by role; never the relay's 39001 (it lists every belfry admin)
                    ownStewards = (listOfNotNull(it.maker?.takeIf { m -> m != ctx.groupsKey && m != ctx.groupsRelayKey }, it.creator) + it.roleAdmins).toSet(),
                )
            }
        return GroupIndex(all, gone, newestMeta, hidden)
    }

    /** The belfry admins' latest `belfry:channel-order` (SPEC 19.34, Categories.kt); anyone else's is ignored. */
    val channelLayoutRead: ChannelLayout by lazy {
        val own = ofKind(30078).filter { it.t("d") == ORDER_D && it.pubkey in ctx.communityAdmins }.maxWithOrNull(BY_TIME)
        ChannelLayout.parse(own?.content)
    }

    /** That event's raw content (a writer keeps every key it does not change: `pinned`, docs/one-shape.md §1). */
    val channelOrderContent: String? by lazy {
        ofKind(30078).filter { it.t("d") == ORDER_D && it.pubkey in ctx.communityAdmins }.maxWithOrNull(BY_TIME)?.content
    }

    /** Vouches (Membership.kt): per 9021 id, each author's latest `belfry/vouch` label and its time. */
    val vouchIndex: Map<String, Map<String, Pair<String, Long>>> by lazy {
        val out = HashMap<String, HashMap<String, Pair<String, Long>>>()
        for (e in ofKind(1985)) {
            if (e.t("L") != Vouches.NS) continue
            val req = e.t("e") ?: continue
            val v = e.t("l") ?: continue
            val m = out.getOrPut(req) { HashMap() }
            val was = m[e.pubkey]
            if (was != null && was.second > e.createdAt) continue
            m[e.pubkey] = v to e.createdAt
        }
        out
    }

    private val groupById: Map<String, Group> by lazy { groupIndex.all.associateBy { it.id } }

    /** Who signed each channel's metadata (kind 39000, the relay's key), by group id: the author of a channel reference. */
    val metaAuthors: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for (e in ofKind(39000)) { val d = e.t("d"); if (!d.isNullOrEmpty()) out[d] = e.pubkey }
        out
    }
    fun group(id: String): Group? = groupById[id]

    /**
     * Who really wrote E (SPEC 19.75): the person the groups key signed it for (`by`, or a printed
     * card's claimer), else its own author. The one place the app decides who created a group or
     * wrote such a post.
     */
    fun realAuthor(e: Event): String = if (e.pubkey != ctx.groupsKey) e.pubkey else CardAuthors.authorOf(e, ctx.groupsKey, cardClaimers)

    /** Who started GROUP from a printed card, when its first line says so here; null for any other group. */
    fun cardStarter(groupId: String): String? = cardClaimers[groupId]

    /** The words of a card's first line when M is one ([CardAuthors.isCardLine]): (who, the line); else null. */
    fun cardLine(groupId: String, m: Message): Pair<String?, String>? {
        if (!CardAuthors.isCardLine(m.ev, ctx.groupsKey)) return null
        val who = CardAuthors.cardLineWho(m.ev) ?: CardAuthors.by(m.ev, ctx.groupsKey)
        val name = who?.let { if (it == me) "You" else realName(it).ifEmpty { displayName(it) } }
        return who to CardAuthors.startedLine(name, typeOfId(groupId) == ChannelType.POD, CardAuthors.cardIdOf(m.ev))
    }

    internal val subgroupsByParent: Map<String, List<Group>> by lazy {
        val out = HashMap<String, ArrayList<Group>>()
        for (g in groups) {
            val p = g.parent ?: continue
            out.getOrPut(p) { ArrayList() }.add(g)
        }
        out
    }

    /** CH-124: the groups of this channel or group: created from it or shared in it (a card of theirs is here); one whose place is only assumed is in none. */
    fun pods(parent: String): List<Group> = groups.filter { it.isPod && (it.knownParent == parent || parent in it.sharedIn) }
    fun proposalsIn(parent: String): List<Proposal> = proposals.filter { group(it.groupId)?.parent == parent }

    // ---- admin rights --------------------------------------------------------------------------

    val isCommunityAdmin: Boolean get() = me in ctx.communityAdmins
    /** "Admin of the belfry" on someone's profile. */
    fun isBelfryAdmin(pubkey: String): Boolean = pubkey in ctx.communityAdmins
    /** May I administer this channel: its own admins, and the community's. Unknown channel → false. */
    fun canAdmin(g: Group?): Boolean = g != null && (me in g.admins || isCommunityAdmin)
    fun canAdmin(groupId: String): Boolean = canAdmin(group(groupId))

    // ---- messages ------------------------------------------------------------------------------

    /** The author's latest edit (kind 1010) per message id. Edits by anyone else are ignored. */
    private val edits: Map<String, Event> by lazy {
        val authors = authorOf
        val out = HashMap<String, Event>()
        for (e in ofKind(EDIT_KIND)) {
            if (e.id in deleted) continue
            val id = e.t("e") ?: continue
            if (authors[id] != e.pubkey) continue
            val had = out[id]
            if (had == null || had.createdAt < e.createdAt || (had.createdAt == e.createdAt && had.id < e.id)) out[id] = e
        }
        out
    }

    private fun parse(e: Event): Message {
        val x = edits[e.id]
        val src = x ?: e
        val media = Imeta.media(src.tags)
        var text = src.content
        for (m in media) text = text.replace(m.url, "")
        val topics = LinkedHashSet<String>()
        for (t in src.tags) if (t.size >= 2 && t[0] == "t" && t[1].isNotEmpty()) topics.add(Topics.norm(t[1]))
        val shown = text.jsTrim()
        // events: a message carrying an event's URL (or its `a` tag) shows its cards under the text, at
        // most three; the older automatic post ("📅 …", the `a` tag only) is the card alone
        val links = EventLinks.linksIn(shown, ctx.domain)
        val legacy = links.isEmpty() && shown.startsWith("📅") && eventCoordOf(e) != null
        val refs = ArrayList<EventRef>()
        if (!legacy) {
            val seen = HashSet<String>()
            for (c in EventLinks.coordsOf(e)) {
                val d = c.split(":").getOrElse(2) { "" }
                if (!seen.add(d)) continue
                refs.add(if (calendar.any { it.coord == c }) EventRef(coord = c) else EventRef(link = d))
            }
            for (l in links) {
                val d = calendar.firstOrNull { it.d == l || it.slug == l }?.d ?: l
                if (!seen.add(d)) continue
                refs.add(EventRef(link = l))
            }
        }
        return Message(
            ev = e, text = shown, media = media, topics = topics.toList(), edited = x?.createdAt,
            // the preview (SPEC 19.87): the latest version that carries one (an edit may carry a new one), else the original's
            preview = sh.belfry.core.preview.LinkPreviews.wireTags(if (x != null && x.tags.any { it.size >= 2 && it[0] == "preview" }) x.tags else e.tags),
            special = specialOf(e, legacy), author = realAuthor(e), viaDropBox = e.hasTag("client", "belfry-drop"), eventRefs = refs.take(3),
        )
    }

    private fun specialOf(e: Event, legacyEvent: Boolean): Special {
        val key = ctx.groupsKey
        val mail = if (e.hasTag("client", "belfry-mail")) {
            val o = e.tags.firstOrNull { it.size >= 4 && it[0] == "mail-original" && it[1].startsWith("https://") && it[2].isNotEmpty() && it[3].isNotEmpty() }
            Special.MemberMail(e.t("subject") ?: "", o?.let { MailOriginal(it[1], it[2], it[3]) })
        } else null
        if (key != null && e.pubkey == key) {
            val from = e.t("mail-from")
            if (!from.isNullOrEmpty() && mail != null)
                return Special.InboxCard(from, e.t("mail-name") ?: "", mail.subject, e.t("message-id"), e.t("belfry-auth") == "pass", mail.original)
            if (e.hasTag("client", "belfry-mail-out"))
                return Special.SentAsChannel(e.t("mail-to") ?: "", e.t("subject") ?: "", e.t("sent-by") ?: "")
        }
        if (legacyEvent) eventCoordOf(e)?.let { return Special.EventCard(it) }
        CardAuthors.newTopicOf(e)?.let { return Special.TopicCard(it) }
        podOf(e)?.let { return Special.PodCard(it) }
        proposalOf(e)?.let { return Special.ProposalCard(it) }
        return mail ?: Special.None
    }

    private val messagesCache: ConcurrentHashMap<String, List<Message>> = seeded(prev) { it.messagesCache }

    /** A channel's messages: kind 9, not deleted, oldest first, each as its author last edited it. */
    fun messages(groupId: String): List<Message> = messagesCache.getOrPut(groupId) {
        inGroupSorted(groupId).filter { it.kind == 9 && it.id !in deleted }.map(::parse)
    }

    fun message(groupId: String, id: String): Message? =
        messages(groupId).firstOrNull { it.id == id } ?: allReplies(groupId).firstOrNull { it.id == id }

    /** Your own plain message or reply can be edited (not a card, an e-mail, or one still in the outbox). */
    fun canEdit(m: Message): Boolean = m.pubkey == me && !isPending(m.id) && m.text.isNotEmpty() && m.special == Special.None
    fun canDelete(m: Message): Boolean = m.pubkey == me && !isPending(m.id)

    /** What the delete confirmation shows of the message (240 chars, mentions hidden). */
    fun deletePreview(m: Message): String {
        val t = m.text.ifEmpty { if (m.media.isEmpty()) "" else if (m.media.size == 1) "A photo or file" else "${m.media.size} photos or files" }
        return plainRefs(t).sliceUnits(240)
    }

    /** An announcement: tagged `t announcement` by one of the channel's admins. */
    fun isAnnouncement(m: Message, g: Group?): Boolean = Topics.ANNOUNCE in m.topics && g != null && m.pubkey in g.admins

    private val filesCache: ConcurrentHashMap<String, List<PostedFile>> = seeded(prev) { it.filesCache }

    /** Every photo and file posted in the channel, newest first. */
    fun files(groupId: String): List<Media> = postedFiles(groupId).map { it.media }

    /** The same with who posted each, when and in which message (UI-103). */
    fun postedFiles(groupId: String): List<PostedFile> = filesCache.getOrPut(groupId) {
        // a sealed file opens from its message only (SPEC 19.88)
        messages(groupId).flatMap { m -> m.media.filter { it.sealed == null }.map { PostedFile(it, m.pubkey, m.at, m.id) } }.reversed()
    }

    internal val pinnedCache: ConcurrentHashMap<String, List<Message>> = seeded(prev) { it.pinnedCache }
    internal val channelFactsCache: ConcurrentHashMap<Pair<String, Long>, ChannelFacts> = ConcurrentHashMap()

    // ---- threads (NIP-22 kind 1111, `E` = the message) -----------------------------------------

    private val repliesCache: ConcurrentHashMap<String, List<Message>> = seeded(prev) { it.repliesCache }
    private val repliesByRootCache: ConcurrentHashMap<String, Map<String, List<Message>>> = seeded(prev) { it.repliesByRootCache }
    private fun allReplies(groupId: String): List<Message> = repliesCache.getOrPut(groupId) {
        inGroupSorted(groupId).filter { it.kind == 1111 && it.id !in deleted }.map(::parse)
    }
    private fun repliesByRoot(groupId: String): Map<String, List<Message>> = repliesByRootCache.getOrPut(groupId) {
        val replies = allReplies(groupId)
        if (replies.isEmpty()) emptyMap()
        else {
            val out = HashMap<String, ArrayList<Message>>()
            for (m in replies) {
                val r = rootOf(m.ev) ?: continue
                out.getOrPut(r) { ArrayList() }.add(m)
            }
            out
        }
    }

    /** The root of thread reply ID (a 1111 here), or null when ID is no reply this device holds. */
    fun replyRoot(groupId: String, id: String): String? = allReplies(groupId).firstOrNull { it.id == id }?.let { rootOf(it.ev) }

    fun threadReplies(groupId: String, rootId: String): List<Message> = repliesByRoot(groupId)[rootId] ?: emptyList()

    /** Every thread reply (kind 1111) of a group, oldest first, each with its root (receipts' watch set). */
    fun repliesWithRoots(groupId: String): List<Pair<Message, String?>> = allReplies(groupId).map { it to rootOf(it.ev) }

    /** The inline thread's window: the latest 3 replies and how many earlier ones are hidden. */
    fun inlineThread(groupId: String, rootId: String, showAll: Boolean = false): Pair<List<Message>, Int> {
        val replies = threadReplies(groupId, rootId)
        val shown = if (showAll) replies else replies.takeLast(3)
        return shown to (replies.size - shown.size)
    }

    private val threadsCache: ConcurrentHashMap<String, Map<String, ThreadInfo>> = seeded(prev) { it.threadsCache }

    /** Per message id: how many replies its thread has, the latest time, who wrote (in arrival order). */
    fun threadsOf(groupId: String): Map<String, ThreadInfo> = threadsCache.getOrPut(groupId) {
        val out = LinkedHashMap<String, ThreadInfo>()
        for (e in inGroup(groupId)) {
            if (e.kind != 1111 || e.id in deleted) continue
            val root = rootOf(e) ?: continue
            val t = out[root] ?: ThreadInfo(0, 0, emptyList())
            out[root] = ThreadInfo(t.count + 1, maxOf(t.last, e.createdAt), if (e.pubkey in t.who) t.who else t.who + e.pubkey)
        }
        out
    }

    // ---- the feed ------------------------------------------------------------------------------

    /**
     * Everything a channel's message rows show, as one value to compare: equal to the key of the
     * snapshot before when nothing those rows read has changed (the channel's own messages,
     * replies, reactions, threads, joins, and [epoch] for what lies outside it). The screen keeps
     * showing the feed from the snapshot it has while the key stays the same, so a message arriving
     * in another channel redraws nothing here.
     */
    fun feedKey(groupId: String): FeedKey =
        FeedKey(arrayOf(epoch, expenses(groupId).toSet(), messages(groupId), allReplies(groupId), reactions(groupId), threadsOf(groupId), guestJoins(groupId), belfryJoins(groupId), previews(groupId), calEventFor(groupId)?.rsvpEvents ?: emptyMap<String, Event>(), mailDeletes))

    /** Compared part by part, by identity (the activity previews by value: they are made anew per snapshot). */
    class FeedKey internal constructor(private val parts: Array<Any>) {
        override fun equals(other: Any?): Boolean =
            other is FeedKey && parts.size == other.parts.size && parts.indices.all { parts[it] === other.parts[it] || ((parts[it] is PreviewList || parts[it] is Set<*>) && parts[it] == other.parts[it]) }
        override fun hashCode(): Int = parts.size
    }

    /**
     * A channel's feed: messages, guest joins and resurfaced threads, by time (at equal times
     * messages first). With a topic: only its messages (`announcement` = admins' announcements).
     */
    fun feed(groupId: String, topic: String? = null): List<FeedItem> {
        val g = group(groupId)
        val list = messages(groupId).filter { m -> topic == null || (if (topic == Topics.ANNOUNCE) isAnnouncement(m, g) else topic in m.topics) }
        // a shared inbox's e-mails: one row per thread, where its latest activity is (SPEC 19.33)
        val mt = mailThreads(groupId)
        val items = ArrayList<FeedItem>(list.size + 8)
        for (m in list) if (m.id !in mt.of) items.add(FeedItem.Msg(m))
        if (topic == null) {
            for (t in mt.shown) if (t.id !in mailDeletes) items.add(FeedItem.MailThread(t)) // CH-96: never an unverified sender's; nor one being deleted
            for (j in guestJoins(groupId)) items.add(FeedItem.Join(j))
            for (j in belfryJoins(groupId)) items.add(FeedItem.BelfryJoined(j))
            items.addAll(ExpensePlace.feed(expenses(groupId)))
            // an event's chat: each person's latest answer, where they gave it (one shape)
            calEventFor(groupId)?.let { e -> for ((pk, ev) in e.rsvpEvents) e.rsvps[pk]?.let { items.add(FeedItem.Answer(pk, it, ev.createdAt)) } }
            val byIdIdx = HashMap<String, Int>(list.size * 2)
            for (i in list.indices) byIdIdx[list[i].id] = i
            for ((rootId, info) in threadsOf(groupId)) {
                if (rootId in mt.of) continue
                val idx = byIdIdx[rootId] ?: continue
                val root = list[idx]
                var j = idx + 1
                while (j < list.size && list[j].at <= root.at) j++
                if (j >= list.size || list[j].at >= info.last) continue
                val last = threadReplies(groupId, rootId).lastOrNull() ?: continue
                items.add(FeedItem.Activity(root, last, info.last))
            }
        }
        return items.withIndex().sortedWith(
            compareBy<IndexedValue<FeedItem>> { it.value.at }.thenBy { if (it.value is FeedItem.Msg) 0 else 1 }.thenBy { it.index },
        ).map { it.value }
    }

    /**
     * The feed with layout hints: a day separator before the first item and at every change of
     * local day; a message starts a block after a day change, a different author, more than
     * 300 s, a non-message item, an unfolded thread ([openThreads]: root ids), or when it is an
     * announcement, an e-mail or a card.
     */
    fun feedRows(groupId: String, topic: String? = null, openThreads: Set<String> = emptySet()): List<FeedRow> =
        rowsOf(groupId, feed(groupId, topic), openThreads)

    /** [items] (in feed order) with [feedRows]' layout hints. */
    internal fun rowsOf(groupId: String, items: List<FeedItem>, openThreads: Set<String>): List<FeedRow> {
        val g = group(groupId)
        val out = ArrayList<FeedRow>(items.size)
        var prev: FeedItem? = null
        for (item in items) {
            val before = prev
            val newDay = before == null || dayOf(before.at) != dayOf(item.at)
            if (item is FeedItem.Msg) {
                val p = (before as? FeedItem.Msg)?.m?.takeIf { x -> x.id !in openThreads }
                val announce = isAnnouncement(item.m, g)
                val first = newDay || p == null || p.author != item.m.author || item.m.at - p.at > 300 ||
                    announce || item.m.special != Special.None
                out.add(FeedRow(item, newDay, first, announce))
            } else {
                out.add(FeedRow(item, newDay, false))
            }
            prev = item
        }
        return out
    }

    /** The local calendar day of a time (ISO date), in the context's zone. */
    fun dayOf(at: Long): LocalDate = Instant.ofEpochSecond(at).atZone(ctx.zone).toLocalDate()

    /** A resurfaced thread's first line: the root's text (80 chars; "a photo" when it has none), mentions hidden, channel references named. */
    fun activitySnippet(root: Message): String {
        // MSG-111: a message folded at its author's `---` is named by what is before the line
        val text = AuthorFold.shown(root.text)
        val base = text.ifEmpty { if (root.media.isNotEmpty()) "a photo" else "" }
        // the marks go before the cut: a bold title longer than 80 would keep its "**" (Xavier's iPhone, 2026-12-22)
        val plain = sh.belfry.core.markdown.Markdown.plain(References.plain(base, ctx.domain, { "@…" }) { plainName(it) }, person = ::knownName)
        return plain.sliceUnits(80) + if (plain.length > 80 || text != root.text) "…" else ""
    }

    /** Topics a message carries that its text doesn't show (sent inside an open topic), except the open one. */
    fun extraTopics(m: Message, openTopic: String? = null): List<String> {
        val inText = Topics.hashtags(m.text).toSet()
        // no #new-topic chip under a topic's card (SPEC 19.76)
        return m.topics.filter { it !in inText && it != openTopic && it != Topics.ANNOUNCE && !(it == CardAuthors.NEW_TOPIC && m.special is Special.TopicCard) }
    }

    // ---- reactions (NIP-25) --------------------------------------------------------------------

    private val reactionsCache: ConcurrentHashMap<String, Map<String, List<Reaction>>> = seeded(prev) { it.reactionsCache }

    /** Per message id: its reactions, most given first; `mine` is my reaction event (to undo it). */
    fun reactions(groupId: String): Map<String, List<Reaction>> = reactionsCache.getOrPut(groupId) {
        class R(val emoji: String) { val who = LinkedHashSet<String>(); val at = HashMap<String, Long>(); var mine: Event? = null }
        val byMsg = LinkedHashMap<String, LinkedHashMap<String, R>>()
        for (e in inGroupSorted(groupId)) {
            if (e.kind != 7 || e.id in deleted) continue
            val target = e.tags.lastOrNull { it.isNotEmpty() && it[0] == "e" }?.getOrNull(1)
            val c = e.content.ifEmpty { "+" }.jsTrim()
            val emoji = if (c == "+") "👍" else c
            if (target.isNullOrEmpty() || emoji.isEmpty() || emoji.length > 16) continue
            val r = byMsg.getOrPut(target) { LinkedHashMap() }.getOrPut(emoji) { R(emoji) }
            r.who.add(e.pubkey)
            r.at[e.pubkey] = maxOf(r.at[e.pubkey] ?: 0L, e.createdAt)
            if (e.pubkey == me) r.mine = e
        }
        byMsg.mapValues { (_, m) -> m.values.sortedByDescending { it.who.size }.map { Reaction(it.emoji, it.who, it.mine, it.at) } }
    }

    fun reactionsOf(groupId: String, messageId: String): List<Reaction> = reactions(groupId)[messageId] ?: emptyList()

    // ---- guests --------------------------------------------------------------------------------

    private val joinsCache: ConcurrentHashMap<String, List<GuestJoin>> = seeded(prev) { it.joinsCache }

    /** Who joined a channel as its guest, oldest first (SPEC 13 and 19). */
    fun guestJoins(groupId: String): List<GuestJoin> = joinsCache.getOrPut(groupId) {
        val list = inGroup(groupId)
        val saved = HashSet<String?>()
        val member = HashSet<String?>()
        for (e in list) {
            if (e.kind != 1985 || e.t("L") != GUEST_NS) continue
            if (e.tags.any { it.size >= 2 && it[0] == "l" && it[1] == "saved" }) saved.add(e.t("p"))
            if (e.tags.any { it.size >= 2 && it[0] == "l" && it[1] == "member" }) member.add(e.t("p"))
        }
        val out = ArrayList<GuestJoin>()
        val gone = HashMap<String, Long>()
        val wrote = HashSet<String>()
        for (e in list) {
            if (e.kind == 9001) { val p = e.t("p"); if (!p.isNullOrEmpty()) gone[p] = maxOf(gone[p] ?: 0, e.createdAt) }
            else if (e.kind == 9 || e.kind == 1111) wrote.add(e.pubkey)
            if (e.kind != 9000 || e.t("invited-by").isNullOrEmpty()) continue
            // a guest's (or a guest agent's) says so; an event host's invitation has neither (the web's guestJoins)
            if (e.t("agent") != "1" && e.t("guest") == null) continue
            // guest mode: opened the link, not joined: no line, no guest chip
            if (e.t(GuestMode.TAG) == "1") continue
            val p = e.t("p")
            if (p.isNullOrEmpty()) continue
            // the register (whois) knows who became a member; the labels are the fallback
            val isMember = when (ctx.kinds[p]) { "member", "agent" -> true; "guest" -> false; else -> p in member }
            out.add(GuestJoin(
                id = e.id, pubkey = p, by = e.t("invited-by"), at = e.createdAt, agent = e.t("agent") == "1",
                unsaved = e.t("unsaved") == "1" && p !in saved && !isMember, member = isMember, group = e.t("h") ?: "",
            ))
        }
        // taken out again without ever writing here (a cleaned-up double sign-up): no line
        out.filter { (it.pubkey in wrote || (gone[it.pubkey] ?: 0) < it.at) && it.pubkey !in removedSilent }.sortedBy { it.at }
    }

    private val belfryJoinsCache: ConcurrentHashMap<String, List<BelfryJoin>> = seeded(prev) { it.belfryJoinsCache }

    /**
     * Who joined the belfry, oldest first (SPEC 19.69): only in general, the groups key's 9000s with
     * `["joined","belfry"]`, once per person (the first). None for a guest's 9000 (`invited-by`: its
     * own line), a reading guest, or someone taken out of general since who never wrote.
     */
    fun belfryJoins(groupId: String): List<BelfryJoin> = belfryJoinsCache.getOrPut(groupId) {
        val key = ctx.groupsKey
        if (groupId != "general" || key.isNullOrEmpty()) return@getOrPut emptyList()
        val list = inGroupSorted(groupId)
        val gone = HashMap<String, Long>()
        for (e in list) if (e.kind == 9001) e.t("p")?.takeIf { it.isNotEmpty() }?.let { gone[it] = maxOf(gone[it] ?: 0, e.createdAt) }
        val reading = group(groupId)?.reading ?: emptySet()
        val seen = HashSet<String>()
        val out = ArrayList<BelfryJoin>()
        var wroteAnywhere: HashSet<String>? = null
        for (e in list) {
            if (e.kind != 9000 || e.pubkey != key || !e.hasTag("joined", "belfry")) continue
            if (!e.t("invited-by").isNullOrEmpty() || e.t(GuestMode.TAG) == "1") continue
            val p = e.t("p")?.takeIf { it.isNotEmpty() } ?: continue
            if (!seen.add(p)) continue
            if (p in reading || p in readingOnly || p in removedSilent) continue
            // taken out again later and never wrote anywhere: no line
            if ((gone[p] ?: 0) >= e.createdAt) {
                val authors = wroteAnywhere ?: HashSet<String>().also { set ->
                    for (ev in ofKind(9)) set.add(ev.pubkey)
                    for (ev in ofKind(1111)) set.add(ev.pubkey)
                    wroteAnywhere = set
                }
                if (p !in authors) continue
            }
            out.add(BelfryJoin(e.id, p, e.t("name").orEmpty(), e.t("agent") == "1", e.createdAt))
        }
        out
    }

    /** The words of a [BelfryJoin] line: (the name, in bold, and the whole line). */
    fun belfryJoinLine(j: BelfryJoin): Pair<String, String> {
        val known = realName(j.pubkey).ifEmpty { j.name.trim() }
        val name = if (j.pubkey == me) "You" else known.ifEmpty { displayName(j.pubkey) }
        val place = ctx.communityName.ifEmpty { "the belfry" }
        if (!j.agent && !isAgent(j.pubkey)) return name to "$name joined $place"
        return agentJoinedLine(known, agentOwner(j.pubkey), " joined $place")
    }

    /** "Codex, your agent, joined", "Ana Silva’s agent joined" without a name, "Codex, an agent, joined" when nobody knows whose (UI-128). */
    private fun agentJoinedLine(name: String, owner: String?, rest: String): Pair<String, String> {
        val whose = when { owner == null -> "an agent"; owner == me -> "your agent"; else -> "${displayName(owner)}’s agent" }
        if (name.isEmpty()) return whose.replaceFirstChar { it.uppercase() }.let { it to it + rest }
        return name to "$name, $whose," + rest
    }

    internal fun agentJoined(j: GuestJoin): Boolean = j.agent || isAgent(j.pubkey)
    /** Whose agent came in with J: its owner, else the member who brought it in as theirs. */
    internal fun joinOwner(j: GuestJoin): String? = agentOwner(j.pubkey) ?: j.by.takeIf { j.member }

    /** The words of a [GuestJoin] line: (the name, in bold, and the whole line). */
    fun guestJoinLine(j: GuestJoin): Pair<String, String> {
        val by = j.by?.let { ", invited by ${displayName(it)}" } ?: ""
        if (!agentJoined(j)) return displayName(j.pubkey).let { it to "$it joined as a guest$by" }
        val owner = joinOwner(j)
        return agentJoinedLine(realName(j.pubkey), owner, " joined" + if (owner == null) by else "")
    }

    /** Everyone brought in by a guest link or as a member's agent (9000 with `invited-by`, belfry.json
     *  `agents`): the keys to ask the register about (`POST /whois`). */
    val guestJoinKeys: Set<String> by lazy {
        val out = LinkedHashSet<String>()
        for (e in ofKind(9000)) if (!e.t("invited-by").isNullOrEmpty()) e.t("p")?.takeIf { it.isNotEmpty() }?.let(out::add)
        out.addAll(ctx.agents.keys)
        out
    }

    /** Someone's guest joins across all channels, members-since left out. Empty for a member. */
    fun guestJoinsOf(pubkey: String): List<GuestJoin> = allGuestJoins.filter { it.pubkey == pubkey }
    private val allGuestJoins: List<GuestJoin> by lazy { groups.flatMap { guestJoins(it.id) }.filter { !it.member } }

    /** Pubkeys marked as guest agents in any channel (memoized for O(1) [isAgent]). */
    internal val guestAgents: Set<String> by lazy {
        val out = HashSet<String>()
        for (g in groups) for (j in guestJoins(g.id)) if (j.agent) out.add(j.pubkey)
        out
    }

    /** Am I (still) a guest here, and not a member. */
    val amGuest: Boolean by lazy {
        // the register's word first: a member (a member link, an admin) is never a guest here,
        // whatever old guest events of mine the channels still hold
        when (ctx.kinds[me]) {
            "member", "agent" -> false
            "guest" -> true
            else -> ctx.guestRecord && cameAsGuest
        }
    }

    /** Join events of mine say guest: no proof, a member can have old ones. */
    internal val cameAsGuest: Boolean by lazy { allGuestJoins.any { it.pubkey == me } || groups.any { me in it.reading } }

    /** A guest, or not known yet while the join events say so: for what must not go wrong either way, never for words on a screen. */
    val maybeGuest: Boolean get() = amGuest || (ctx.kinds[me].isNullOrEmpty() && cameAsGuest)

    /** Whether "Become a member" may show to me (never to a member: GuestMode.mayApply). READING: this device's guest record. */
    fun mayApply(reading: Boolean): Boolean = GuestMode.mayApply(amGuest, reading, ctx.kinds[me])

    /** Keys that are reading somewhere (guest mode) and in no channel otherwise: nobody to mention or list. */
    val readingOnly: Set<String> by lazy {
        val r = HashSet<String>()
        for (g in groups) r.addAll(g.reading)
        if (r.isEmpty()) return@lazy r
        for (g in groups) r.removeAll(g.members)
        r.remove(me)
        r
    }

    /** How many guests are reading GROUP_ID (guest mode), me left out: "N guests are reading". */
    fun readingCount(groupId: String): Int = group(groupId)?.reading?.count { it != me } ?: 0

    /** Why this person can't be made an admin of the belfry (fixed text), or null when they can. */
    fun noAdminReason(pubkey: String): String? {
        val joins = guestJoinsOf(pubkey)
        return when {
            joins.any { it.agent } -> "An agent cannot be an admin."
            joins.isNotEmpty() && joins.all { it.unsaved } -> "This guest has no e-mail yet. Once they save their account, you can make them an admin."
            else -> null
        }
    }

    // ---- who sees a channel --------------------------------------------------------------------

    /** The people who opened or wrote in this channel in the last 30 days, most recent first. */
    fun recentlyActive(groupId: String, now: Long): List<Active> {
        val since = now - ACTIVE_DAYS * 86400L
        val g = group(groupId)
        val last = LinkedHashMap<String, Long>()
        val seen = seenD(groupId)
        for (e in inGroup(groupId)) {
            if (e.createdAt < since) continue
            val isSeen = e.kind == 30078 && e.t("d") == seen
            if (!isSeen && e.kind != 9 && e.kind != 1111 && e.kind != 7) continue
            if ((last[e.pubkey] ?: 0) < e.createdAt) last[e.pubkey] = e.createdAt
        }
        val known = if (g != null && g.members.isNotEmpty()) g.members + g.admins else null
        return last.entries.filter { (known == null || it.key in known) && (g == null || it.key !in g.reading) }.map { Active(it.key, it.value) }.sortedByDescending { it.at }
    }

    /** "N active members this month" under a channel's name. */
    fun activeLine(groupId: String, now: Long): String {
        val n = recentlyActive(groupId, now).size
        return if (n == 0) "Nobody active this month yet" else "$n active ${if (n == 1) "member" else "members"} this month"
    }

    private val mySeenCache: ConcurrentHashMap<String, Long> = seeded(prev) { it.mySeenCache }

    /** When I last told this channel I opened it (0: never). */
    fun mySeen(groupId: String): Long = mySeenCache.getOrPut(groupId) {
        val d = seenD(groupId)
        var at = 0L
        for (e in inGroup(groupId)) if (e.kind == 30078 && e.pubkey == me && e.t("d") == d) at = maxOf(at, e.createdAt)
        at
    }

    /** A closed pod I'm not in is not marked as seen. */
    fun maySee(groupId: String): Boolean {
        val g = group(groupId) ?: return false
        return !(g.isPod && g.closed && me !in g.members)
    }

    // ---- topics --------------------------------------------------------------------------------

    /** A channel's pinned topics: the `l` tags of the latest kind 1985 with namespace `#t`. */
    fun pinnedTopics(groupId: String): List<String> {
        val latest = inGroupSorted(groupId).lastOrNull { it.kind == 1985 && it.t("L") == Topics.NS } ?: return emptyList()
        return latest.tags.filter { it.size >= 3 && it[0] == "l" && it[2] == Topics.NS }.map { Topics.norm(it[1]) }
    }

    /** The topics line under a channel's name: pinned ones (the open one first when not pinned). */
    fun topicsBar(groupId: String, active: String? = null): List<String> {
        val list = pinnedTopics(groupId).filter { it != Topics.ANNOUNCE }
        return if (active != null && active != Topics.ANNOUNCE && active !in list) listOf(active) + list else list
    }

    fun hasAnnouncements(groupId: String): Boolean {
        val g = group(groupId)
        return messages(groupId).any { isAnnouncement(it, g) }
    }

    // ---- drop box links ------------------------------------------------------------------------

    /** Live drop box links of a channel (kind 30078, d = drop:<token>, NIP-40 expiration), newest first. */
    fun dropLinks(groupId: String, now: Long): List<DropLink> {
        val out = ArrayList<DropLink>()
        for (e in inGroup(groupId)) {
            val d = e.t("d") ?: ""
            if (e.kind != 30078 || !d.startsWith("drop:")) continue
            if (e.id in deleted || "30078:${e.pubkey}:$d" in deleted) continue
            val expires = e.t("expiration")?.toDoubleOrNull()?.toLong() ?: 0
            if (expires <= now) continue
            out.add(DropLink(d.substring(5), groupId, expires, e.tags.any { it.firstOrNull() == "login" }, e.pubkey, e))
        }
        return out.sortedByDescending { it.ev.createdAt }
    }

    fun dropUrl(token: String): String = "https://${ctx.domain}/drop/$token"

    // ---- channel settings waiting or refused (SPEC 19.37) --------------------------------------

    /**
     * My changes to GROUP_ID's settings the relay or the belfry refused for good: its 9002 (name,
     * description, access), `POST /group-meta`, the shared-inbox switch, its web page setting.
     * They still show; the header carries an error mark until they are tried again or discarded.
     */
    /** E-mail threads whose delete waits in the outbox (not refused): every list leaves them out meanwhile ([MailSwipe]). */
    val mailDeletes: Set<String> by lazy {
        outboxItems.mapNotNullTo(HashSet()) { o -> o.callKey?.takeIf { o.status != sh.belfry.core.outbox.OutboxStatus.FAILED && it.startsWith(MailSwipe.DELETE_PREFIX) }?.removePrefix(MailSwipe.DELETE_PREFIX) }
    }

    fun failedSettings(groupId: String): List<OutboxItem> = outboxItems.filter { o ->
        o.status == sh.belfry.core.outbox.OutboxStatus.FAILED && o.signed == null && o.error != sh.belfry.core.engine.Session.CHANGED_MEANWHILE && // (asked: [conflicts])
            o.tags.any { it.size >= 2 && it[0] == "h" && it[1] == groupId } &&
            (o.kind == 9002 || o.isCall || (o.kind == 30078 && o.tags.any { it.size >= 2 && it[0] == "d" && (it[1] == INBOX_D || it[1].startsWith("$INBOX_D:") || it[1].startsWith(WEB_D)) }))
    }

    // ---- buttons on messages (SPEC 19.36, Buttons.kt) ------------------------------------------

    /** Presses and answers (kind 1985 `belfry/action`, `belfry/action-result`) by the message they are about. */
    private val actionLabels: Map<String, List<Event>> by lazy {
        val out = HashMap<String, ArrayList<Event>>()
        for (e in ofKind(1985)) if (Buttons.isLabel(e)) e.t("e")?.let { out.getOrPut(it) { ArrayList() }.add(e) }
        out
    }

    /** The buttons under a channel message or thread reply (kinds 9 and 1111); an edit never changes them. */
    fun buttons(m: Message): List<MessageButton> = if (m.ev.kind == 9 || m.ev.kind == 1111) Buttons.parse(m.ev.tags) else emptyList()

    /** What M's buttons show for me: closed for everyone, my latest press and its answer. */
    fun buttonState(m: Message): ButtonState {
        val list = buttons(m)
        if (list.isEmpty()) return ButtonState.NONE
        return Buttons.state(m.id, m.pubkey, list, me, actionLabels[m.id].orEmpty(), ctx.belfryKey, ctx.groupsKey)
    }

    // ---- shared inbox --------------------------------------------------------------------------

    /**
     * Is the channel's shared inbox on: the latest setting by one of its admins, d =
     * `belfry:inbox:<channel>`, or the old d `belfry:inbox` with this channel in its h (docs/mail.md
     * @73a414f; read both, write only the new one).
     */
    fun isInbox(g: Group?): Boolean {
        if (g == null) return false
        val newD = inboxD(g.id)
        // a stale copy (old d, h=hello) the relay replaced (h=sponsors) is gone already: [all] holds the
        // newest copy per author + kind + d only, and only then is its h read (OSV, 2026-11-22)
        val own = inGroupSorted(g.id).lastOrNull { it.kind == 30078 && it.t("h") == g.id && (it.t("d") == newD || it.t("d") == INBOX_D) && it.pubkey in g.admins } ?: return false
        val on = parseJsonOrNull(own.content.ifEmpty { "{}" }).obj()?.get("on") ?: return false
        return truthy(on)
    }

    // ---- a channel's page on the web, its visibility, its type of post -----------------------
    // (web model.ts webPage; Belfry webthreads.py, 2026-11-11.) The latest NIP-78 setting
    // `belfry:web:<channel>` by one of its admins or by the relay's own key (the default
    // channels). "visibility": public | members; "posts": proposal | event | request.

    /** [accepts]: the kinds of post it takes (SPEC 19.60, [ChannelPosts.read]). */
    data class WebPage(val on: Boolean, val slug: String, val visibility: String, val posts: String?, val accepts: Set<PostKind> = ChannelPosts.ALL)

    /** The `belfry:web:<channel>` settings by their `d`, and who first signed each channel's metadata: read once. */
    private val webEvents: Map<String, List<Event>> by lazy {
        val out = HashMap<String, MutableList<Event>>()
        for (e in ofKind(30078)) { val d = e.t("d") ?: continue; if (d.startsWith(WEB_D)) out.getOrPut(d) { ArrayList() }.add(e) }
        out
    }
    private val firstMetaAuthor: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for (e in ofKind(39000)) { val d = e.t("d") ?: continue; if (d !in out) out[d] = e.pubkey }
        out
    }
    private val webCache: ConcurrentHashMap<String, List<WebPage>> = seeded(prev) { it.webCache }

    fun webPage(g: Group?): WebPage? {
        if (g == null) return null
        return webCache.getOrPut(g.id) { listOfNotNull(readWebPage(g)) }.firstOrNull()
    }

    private fun readWebPage(g: Group): WebPage? {
        val relayKey = firstMetaAuthor[g.id]
        val own = (webEvents[WEB_D + g.id] ?: return null).filter { it.t("h") == g.id && (it.pubkey in g.admins || it.pubkey == relayKey) }
            .maxByOrNull { it.createdAt } ?: return null
        val c = parseJsonOrNull(own.content.ifEmpty { "{}" }).obj() ?: return null
        val vis = c["visibility"]?.str()
        val members = vis == "members" || (vis == null && c["list"]?.str() == "own")
        val posts = c["posts"]?.str()?.takeIf { it in setOf("thread", "proposal", "event", "request") }
        return WebPage(c["on"]?.let { truthy(it) } == true, c["slug"]?.str().orEmpty(), if (members) "members" else "public", posts, ChannelPosts.read(c))
    }

    /**
     * The content of G's own latest web-settings event, every key kept (SPEC 19.38: written back
     * whole with a change, as the web's setWebPage does), or an empty object when there is none.
     */
    fun webContent(g: Group?): kotlinx.serialization.json.JsonObject {
        val empty = kotlinx.serialization.json.JsonObject(emptyMap())
        if (g == null) return empty
        val relayKey = firstMetaAuthor[g.id]
        val own = (webEvents[WEB_D + g.id] ?: return empty).filter { it.t("h") == g.id && (it.pubkey in g.admins || it.pubkey == relayKey) }
            .maxByOrNull { it.createdAt } ?: return empty
        return parseJsonOrNull(own.content.ifEmpty { "{}" }).obj() ?: empty
    }

    /** Whose web settings of G count: its admins' and the relay's key. */
    fun webAuthors(g: Group): List<String> = (g.admins + listOfNotNull(firstMetaAuthor[g.id])).toSortedSet().toList()

    /** A public channel: its page on the web is on and anyone may read it (a globe, not a hash). */
    fun isPublicChannel(g: Group?): Boolean = webPage(g)?.let { it.on && it.visibility == "public" } == true

    /**
     * The channel's e-mail address: what its answers go out from. The belfry's own answer
     * (`POST /mail-alias`, SPEC 19.60, [WorldContext.mailAddresses]) when this device has it, else
     * worked out here (SPEC 19.33: the plain alias, [mailLocal]).
     */
    fun mailAddress(groupId: String): String = ctx.mailAddresses[groupId] ?: "${mailLocal(groupId)}@${ctx.domain}"

    /** CH-128: it takes and answers e-mail; false only when the belfry said it is turned off. */
    fun mailReachable(groupId: String): Boolean = groupId !in ctx.mailOff

    /**
     * The left part of a channel's e-mail address (SPEC 19.33, web model.ts mailLocal, server
     * mail.channel_by_slug): its plain alias (`hello` for `hello-79f0`, from its own raw name) when
     * a belfry admin or the relay's key made it (its first 9007; none known: yes) and exactly one
     * group answers to that alias; else its id.
     */
    fun mailLocal(g: Group): String = ctx.mailAddresses[g.id]?.substringBefore('@')?.takeIf { it.isNotEmpty() } ?: autoMailLocal(g)

    /** [mailLocal] as worked out here, whatever the belfry said (its automatic address). */
    fun autoMailLocal(g: Group): String {
        fun bare(id: String) = id.replace(ID_TAIL, "")
        val raw = g.rawName
        val want = slugify(raw).ifEmpty { bare(g.id) }
        if (want.isEmpty() || want == g.id) return g.id
        if (!madeByAdmin(g)) return g.id
        return if (allGroups.count { bare(it.id) == want || slugify(it.rawName) == want } == 1) want else g.id
    }

    fun mailLocal(groupId: String): String = group(groupId)?.let { mailLocal(it) } ?: groupId

    /** Did a belfry admin (or the relay's own key) make G? Not known (no 9007 here): yes. */
    private fun madeByAdmin(g: Group): Boolean {
        val make = inGroupSorted(g.id).firstOrNull { it.kind == 9007 } ?: return true
        return make.pubkey == firstMetaAuthor[g.id] || make.pubkey in ctx.communityAdmins
    }

    /** The address to give people for this channel. */
    fun shownMailAddress(g: Group): String = ctx.mailAddresses[g.id] ?: "${mailLocal(g)}@${ctx.domain}"

    /** Why this page address can't be the channel's (fixed text), or null when it can. SLUG is [slugify]'d. */
    fun webSlugProblem(g: Group, slug: String): String? = when {
        slug.length < 2 -> "Give the page an address: two letters or more."
        slug in WEB_RESERVED -> "${ctx.domain}/$slug is taken by ${ctx.domain} itself: pick another address."
        else -> groups.firstOrNull { it.id != g.id && webPage(it)?.let { w -> w.on && w.slug == slug } == true }
            ?.let { "${ctx.domain}/$slug is the page of #${it.name}: pick another address." }
    }

    /** Per e-mail card id: open / answered / closed, who has it, how many answers went out. */
    fun inboxStates(groupId: String): Map<String, CardState> {
        val out = HashMap<String, CardState>()
        val sender = ctx.groupsKey
        for (e in inGroupSorted(groupId)) {
            if (e.id in deleted) continue
            val card = e.t("e")
            if (card.isNullOrEmpty()) continue
            val c = out[card] ?: CardState()
            if (e.kind == 1985 && e.tags.any { it.size >= 2 && it[0] == "L" && it[1] == INBOX_NS }) {
                when (e.tags.firstOrNull { it.size >= 3 && it[0] == "l" && it[2] == INBOX_NS }?.get(1)) {
                    "open" -> out[card] = c.copy(status = CardStatus.OPEN)
                    "closed" -> out[card] = c.copy(status = CardStatus.CLOSED)
                    "answered" -> out[card] = c.copy(status = CardStatus.WAITING)
                    "assigned" -> out[card] = c.copy(assignee = e.t("p")?.takeIf { it.isNotEmpty() })
                    else -> out[card] = c
                }
            } else if (e.kind == 9 && sender != null && e.pubkey == sender && e.hasTag("client", "belfry-mail-out")) {
                out[card] = c.copy(answered = c.answered + 1, status = if (c.status == CardStatus.OPEN) CardStatus.WAITING else c.status)
            }
        }
        return out
    }

    // ---- e-mail threads in a channel (SPEC 19.33, MailInbox.kt) --------------------------------

    /** An e-mail from outside: posted by the groups key with `client belfry-mail` and `mail-from`. */
    fun mailIn(m: Message): MailItem? {
        val e = m.ev
        val key = ctx.groupsKey ?: return null
        val from = e.t("mail-from")
        if (e.pubkey != key || from.isNullOrEmpty() || !e.hasTag("client", "belfry-mail")) return null
        val o = e.tags.firstOrNull { it.size >= 4 && it[0] == "mail-original" && it[1].startsWith("https://") && it[2].isNotEmpty() && it[3].isNotEmpty() }
        return MailItem(m, true, from.lowercase(), e.t("mail-name") ?: "", e.t("subject") ?: "", e.t("message-id")?.takeIf { it.isNotEmpty() },
            e.t("belfry-auth") == "pass", null, o?.let { MailOriginal(it[1], it[2], it[3]) },
            MailInbox.people(e.tags, "to"), MailInbox.people(e.tags, "cc"))
    }

    /** What went out as the channel (only the bridge posts these, with the groups key). */
    fun mailOut(m: Message): MailItem? {
        val e = m.ev
        val key = ctx.groupsKey ?: return null
        if (e.pubkey != key || !e.hasTag("client", "belfry-mail-out")) return null
        return MailItem(m, false, e.t("mail-to") ?: "", "", e.t("subject") ?: "", e.t("message-id")?.takeIf { it.isNotEmpty() },
            true, e.t("sent-by")?.takeIf { it.isNotEmpty() }, null,
            MailInbox.people(e.tags, "to"), MailInbox.people(e.tags, "cc"), e.t("draft")?.takeIf { it.isNotEmpty() },
            e.t("email-id")?.takeIf { it.isNotEmpty() })
    }

    private val mailCache: ConcurrentHashMap<String, MailThreadIndex> = seeded(prev) { it.mailCache }
    /** Activity previews per channel (Previews.kt), carried over when tasks and the channel did not change. */
    internal val previewCache: ConcurrentHashMap<String, PreviewList> = seeded(prev, drop = delta?.tasks == true) { it.previewCache }

    /** GROUP's e-mail threads, oldest first, and which thread each e-mail is in. */
    fun mailThreads(groupId: String): MailThreadIndex = mailCache.getOrPut(groupId) { readMailThreads(groupId) }

    private fun readMailThreads(groupId: String): MailThreadIndex {
        if (ctx.groupsKey == null) return MailThreadIndex.EMPTY
        class T(val id: String, var address: String, var name: String, val subject: String) {
            val mails = ArrayList<MailItem>(); val ids = ArrayList<String>(); val refs = ArrayList<String>()
            var lastIn: MailItem? = null; var last = 0L; var replies = 0; val who = ArrayList<String>()
        }
        val list = ArrayList<T>()
        val of = HashMap<String, Int>()
        val byMsgId = HashMap<String, Int>()
        val bySubject = HashMap<String, Int>()
        for (m in messages(groupId)) { // oldest first
            val item = mailIn(m) ?: mailOut(m) ?: continue
            var found: Int? = null
            if (item.incoming) {
                val refs = MailThreads.messageIds(m.ev.t("references")) + MailThreads.messageIds(m.ev.t("in-reply-to"))
                for (r in refs.reversed()) { val x = byMsgId[r]; if (x != null) { found = x; break } }
                if (found == null) found = bySubject[MailInbox.subjectKey(item.address, item.subject)]
            } else {
                val answered = m.ev.t("e")
                if (answered != null) found = of[answered]
            }
            val i = found ?: run {
                val base = MailThreads.baseSubject(item.subject)
                list.add(T(m.id, item.address, item.name, base.ifEmpty { item.subject }))
                list.size - 1
            }
            val th = list[i]
            th.mails.add(item); th.ids.add(m.id); of[m.id] = i
            val mid = item.messageId
            if (mid != null) { byMsgId[mid] = i; if (mid !in th.refs) th.refs.add(mid) }
            if (item.incoming) {
                th.lastIn = item
                bySubject[MailInbox.subjectKey(item.address, item.subject)] = i
                if (th.name.isEmpty() && item.name.isNotEmpty()) th.name = item.name
            }
            th.last = maxOf(th.last, m.at)
        }
        if (list.isEmpty()) return MailThreadIndex.EMPTY
        // the team's replies, under any of the thread's e-mails (internal drafts apart: docs/one-shape.md 4)
        val threads = threadsOf(groupId)
        val admins = group(groupId)?.admins.orEmpty()
        val draftsOf = HashMap<String, List<Message>>()
        for (th in list) {
            val drafts = threadReplies(groupId, th.id).filter { OneShape.isMailDraft(it.ev) && it.pubkey in admins }
            draftsOf[th.id] = drafts
            for (id in th.ids) {
                val r = threads[id] ?: continue
                th.replies += r.count
                th.last = maxOf(th.last, r.last)
                for (w in r.who) if (w !in th.who) th.who.add(w)
            }
            th.replies -= drafts.size
        }
        // state: Open → Answered once something went out → Open again when they write back; Closed
        // and who has it are NIP-32 labels (belfry/inbox) on any of its e-mails, latest wins
        val labelsByTarget = HashMap<String, ArrayList<Event>>()
        val senderLabels = ArrayList<Event>()
        for (e in inGroupSorted(groupId)) {
            if (e.kind != 1985 || e.id in deleted) continue
            var isInbox = false
            var isSender = false
            for (t in e.tags) {
                if (t.size >= 2 && t[0] == "L") {
                    if (t[1] == INBOX_NS) isInbox = true
                    else if (t[1] == MailInbox.SENDER_NS) isSender = true
                }
            }
            if (isInbox) {
                val target = e.t("e")
                if (!target.isNullOrEmpty()) labelsByTarget.getOrPut(target) { ArrayList() }.add(e)
            }
            if (isSender) senderLabels.add(e)
        }
        val mayAccept: (String) -> Boolean = { pk -> pk in admins || pk in ctx.communityAdmins || pk == ctx.groupsKey }
        val out = list.map { th ->
            val ids = th.ids.toSet()
            val own = if (labelsByTarget.isEmpty()) emptyList() else {
                val acc = ArrayList<Event>()
                for (id in th.ids) labelsByTarget[id]?.let(acc::addAll)
                if (acc.size > 1) acc.sortWith(BY_TIME)
                acc
            }
            val sent = th.mails.mapNotNull { it.draftId }.toSet()
            InboxThread(
                id = th.id, mails = th.mails, ids = th.ids, address = th.address, name = th.name, subject = th.subject,
                lastIn = th.lastIn, last = th.last, replies = th.replies, who = th.who, refs = th.refs,
                state = MailInbox.state(th.id, th.mails, own),
                drafts = MailInbox.drafts(draftsOf[th.id].orEmpty(), admins, sent), labels = own,
                accepted = senderLabels.isNotEmpty() && MailInbox.accepted(ids, senderLabels, mayAccept),
            )
        }
        return MailThreadIndex(out, of)
    }

    /** The e-mail thread an event belongs to (an e-mail's id or the root's). */
    fun mailThread(groupId: String, id: String): InboxThread? = mailThreads(groupId).threadOf(id)

    /** The team's replies in a thread (NIP-22 under any of its e-mails), oldest first. */
    fun mailThreadReplies(groupId: String, t: InboxThread): List<Message> {
        val admins = group(groupId)?.admins.orEmpty()
        return t.ids.flatMap { threadReplies(groupId, it) }.filter { !(OneShape.isMailDraft(it.ev) && it.pubkey in admins) }
            .sortedWith(compareBy<Message> { it.at }.thenBy { it.id })
    }

    // ---- member labels and the Members tab -----------------------------------------------------

    /** NIP-32 labels per member in a channel (one kind 1985 per member, latest wins). */
    fun memberLabels(groupId: String): Map<String, List<String>> {
        val latest = LinkedHashMap<String, Event>()
        for (e in inGroupSorted(groupId)) {
            if (e.kind != 1985 || e.t("L") != LABEL_NS) continue
            val p = e.t("p")
            if (!p.isNullOrEmpty()) latest[p] = e
        }
        return latest.mapValues { (_, e) -> e.tags.filter { it.size >= 3 && it[0] == "l" && it[2] == LABEL_NS }.map { it[1] } }
    }

    /** Everyone to list in a channel's Members tab. */
    fun memberRows(groupId: String): List<MemberRow> {
        val g = group(groupId)
        val labels = memberLabels(groupId)
        val keys = LinkedHashSet<String>()
        g?.members?.let(keys::addAll)
        keys.addAll(labels.keys)
        if (g?.isPod != true) keys.add(me)
        val invited = guestJoins(groupId).filter { !it.member }.associateBy { it.pubkey }
        return keys.filter { it.isNotEmpty() }.map {
            MemberRow(it, displayName(it), extras[it]?.place, invited[it], labels[it] ?: emptyList(), g != null && it in g.admins)
        }
    }

    // ---- expenses (docs/expenses.md) ----

    private val expensesByGroup: ConcurrentHashMap<String, List<Expenses.Expense>> = ConcurrentHashMap()
    /** A channel's or group's expense events: its 2110s, and what edits or comments on one. */
    private val expenseEvents: Map<String, List<Event>> by lazy {
        (ofKind(Expenses.RECORD) + ofKind(Expenses.EDIT).filter(Expenses::isRecord) + ofKind(Expenses.COMMENT).filter { it.t("k") == Expenses.RECORD.toString() }).groupBy { it.t("h") ?: "" }
    }
    /** Every record of a channel or group, removed ones too, newest day first. */
    fun expenses(groupId: String): List<Expenses.Expense> = expensesByGroup.getOrPut(groupId) { Expenses.of(expenseEvents[groupId].orEmpty().map { Expenses.Seen(it) }, null) }
    /** The setting that stood in GROUP_ID at AT. */
    fun expensesAt(groupId: String, at: Long): Expenses.Setting? =
        Expenses.settingOf((ofKind(9007) + ofKind(9002)).filter { it.t("h") == groupId && it.createdAt <= at }.map { Expenses.Seen(it) } + ofKind(39000).filter { it.t("d") == groupId && it.createdAt <= at }.map { Expenses.Seen(it) }, null)

    // ---- task list (tasklist.sh protocol, kinds 2100-2103) -------------------------------------

    /** To-do events (2100-2103) by their list (`t`), by time: read once. */
    private val taskEvents: Map<String, List<Event>> by lazy {
        val out = HashMap<String, MutableList<Event>>()
        for (kind in 2100..2103) for (e in ofKind(kind)) { val t = e.t("t") ?: continue; out.getOrPut(t) { ArrayList() }.add(e) }
        for (list in out.values) list.sortWith(BY_TIME)
        out
    }
    private val tasksCache: ConcurrentHashMap<String, List<Task>> = seeded(prev, drop = delta?.tasks == true) { it.tasksCache }

    private val movedCache: ConcurrentHashMap<String, List<Task>> = seeded(prev, drop = delta?.tasks == true) { it.movedCache }

    /** The to-dos that live here (CH-109: one moved away is in [movedTasks]). */
    fun tasks(groupId: String): List<Task> = tasksCache.getOrPut(groupId) { readTasks(groupId).filter { it.moved == null } }

    /** The to-dos moved away from here (CH-109): read-only, in no list or count; their screen and their lines still read them. */
    fun movedTasks(groupId: String): List<Task> = movedCache.getOrPut(groupId) { readTasks(groupId).filter { it.moved != null } }

    /** A channel's to-do events (2100-2103), by time (TodoShape reads a to-do's conversation from them). */
    internal fun taskEventsOf(groupId: String): List<Event> = taskEvents[listIdFor(groupId)] ?: emptyList()
    internal fun editEvents(): List<Event> = ofKind(EDIT_KIND)

    /** The charter's agreements (SPEC 19.32, Charter.kt): only the belfry's admins' count. */
    val charterList: List<Agreement> by lazy { Charter.parse(charterEvents, ctx.communityAdmins) { isPending(it) } }

    /** The charter's list (2100 / 2101) and the reactions and deletions in its group (ticks since ONB-102). */
    private val charterEvents: List<Event> by lazy {
        (taskEvents[Charter.LIST_ID] ?: emptyList()) + inGroup(Charter.ID).filter { it.kind == 7 || it.kind == 5 }
    }

    /** I ticked (or un-ticked) an agreement once: a new member's first minutes are over (web welcomeDue). */
    val charterTicked: Boolean by lazy {
        charterEvents.any { it.pubkey == me && it.t("h") == Charter.ID && (it.kind == 2101 && it.t("action").let { a -> a == "done" || a == "undone" } || it.kind == 7 || it.kind == 5) }
    }

    /** My reactions to agreement ID that still tick it (not taken back): what an un-tick deletes. */
    fun myCharterReactions(id: String): List<String> = charterList.firstOrNull { it.id == id }?.reactions?.get(me) ?: emptyList()

    private fun readTasks(groupId: String): List<Task> {
        val listId = listIdFor(groupId)
        class T(val id: String, var title: String, val author: String, val pending: Boolean, val source: String?) {
            var assignee: String? = null; var done = false; val comments = ArrayList<TaskComment>(); val history = ArrayList<TaskStep>()
            var lastBeat = 0L; var beat: Long? = null; var due: Long? = null; var doneAt: Long? = null; var description: String? = null
            var media: List<Media> = emptyList(); var moved: Moved? = null; var movedFrom: MovedFrom? = null
            /** CH-118: given to everybody of the place; each person's own done (when), the marks; who gave it last. */
            var everybody = false; val marks = LinkedHashMap<String, Long>(); var assignedBy: String? = null
            fun endEverybody() { everybody = false; marks.clear(); done = false; doneAt = null }
            /** Per person: the last of working / idle / done they said here, and when their current stretch began. */
            val lastSaid = HashMap<String, String>(); val stretch = HashMap<String, Long>()
        }
        val tasks = LinkedHashMap<String, T>()
        val beats = HashMap<String, Pair<String, Long>>() // per person: their latest heartbeat (task, at)
        for (e in taskEvents[listId] ?: emptyList()) {
            if (e.kind == 2100) {
                if (e.id in deleted) continue // CH-107: a steward's 9005, or its author's kind 5
                // CH-111: the files from its imeta, their addresses out of the title (TodoFiles.read)
                val (title, files) = TodoFiles.read(e.content, e.tags)
                if (title.isNotEmpty()) tasks[e.id] = T(e.id, title, e.pubkey, isPending(e.id), e.t("q")).also { it.history.add(TaskStep(e.createdAt, e.pubkey, "created", e.id, e.kind)); it.due = OneShape.due(e.tags); it.description = OneShape.description(e.tags); it.media = files; it.movedFrom = TodoMove.from(e.tags) }
            } else if (e.kind != 2102) {
                val t = tasks[e.t("e") ?: ""] ?: continue
                // CH-109: once moved, nothing dated after the move counts here (the same second still does)
                if (t.moved.let { it != null && e.createdAt > it.at }) continue
                if (e.kind == 2101 && e.t("action") == TodoMove.MOVED) {
                    if (t.moved == null) TodoMove.to(e.tags)?.let { (place, id) -> t.moved = Moved(e.pubkey, e.createdAt, place, id) }
                    continue
                }
                if (e.kind == 2103 && e.id !in deleted) t.comments.add(TaskComment(e.pubkey, e.content.sliceUnits(2000), e.createdAt, e.id))
                // what the mover carried over (["moved","1"]) counts below, and makes no line
                e.t("action")?.let { a -> if (!TodoMove.carried(e.tags) && a in setOf("claim", "working", "idle", "done", "undone", "assign", "unassign")) t.history.add(TaskStep(e.createdAt, e.pubkey, a, e.id, e.kind, e.t("p")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) && (a == "assign" || a == "unassign") }, e.t("each") == "1")) }
                // CH-118 (vectors/todo-everybody.json): `assign` with ["each","1"] and no p = everybody's; each person's own
                // done / undone counts for them only; a p-assign, a claim or an each-unassign ends it (the marks go, it is open)
                val each = e.t("each") == "1"
                when (e.t("action")) {
                    "claim" -> { if (t.everybody) t.endEverybody(); t.assignee = e.pubkey; t.assignedBy = null }
                    "unclaim" -> if (t.assignee == e.pubkey) { t.assignee = null; t.assignedBy = null }
                    // SPEC 19.40: someone gives it to a person (`p`), or takes it from them
                    "assign" -> {
                        val p = e.t("p")?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }
                        if (p != null) { if (t.everybody) t.endEverybody(); t.assignee = p; t.assignedBy = e.pubkey }
                        else if (each) { t.everybody = true; t.marks.clear(); t.assignee = null; t.done = false; t.doneAt = null; t.assignedBy = e.pubkey }
                    }
                    "unassign" -> if (t.everybody) { if (each && e.t("p") == null) { t.endEverybody(); t.assignedBy = null } }
                        else if (e.t("p") == t.assignee) { t.assignee = null; t.assignedBy = null }
                    "done" -> if (t.everybody) { t.marks[e.pubkey] = e.createdAt; t.lastSaid[e.pubkey] = "done" }
                        else { t.done = true; t.doneAt = e.createdAt; t.lastSaid[e.pubkey] = "done" }
                    "undone" -> if (t.everybody) t.marks.remove(e.pubkey) else t.done = false
                    "delete" -> if (e.pubkey == t.author) tasks.remove(t.id)
                    "working" -> {
                        // one stretch: beats of the same person less than BEAT_FRESH apart
                        if (!(t.lastSaid[e.pubkey] == "working" && t.lastBeat > 0 && e.createdAt - t.lastBeat < Task.BEAT_FRESH)) t.stretch[e.pubkey] = e.createdAt
                        t.lastBeat = e.createdAt; t.lastSaid[e.pubkey] = "working"
                        beats[e.pubkey] = t.id to e.createdAt
                    }
                    "idle" -> { t.lastSaid[e.pubkey] = "idle"; if (beats[e.pubkey]?.first == t.id) beats.remove(e.pubkey) }
                }
            }
        }
        for ((p, b) in beats) { val t = tasks[b.first]; if (t != null && t.assignee == p) t.beat = b.second }
        // CH-106: the newest kind 1010 edit, by anyone who may do it, replaces the title, the files, the due date and the
        // description (one without a due clears it)
        for ((id, versions) in TodoShape.edits(ofKind(EDIT_KIND), tasks.keys, groupId, deleted)) tasks[id]?.let {
            val x = versions.lastOrNull { v -> it.moved.let { m -> m == null || v.createdAt <= m.at } } ?: return@let
            val (title, files) = TodoFiles.read(x.content, x.tags)
            it.title = title; it.media = files; it.due = OneShape.due(x.tags); it.description = OneShape.description(x.tags)
        }
        return tasks.values.map {
            Task(
                it.id, it.title, it.author, it.assignee, it.done, it.pending, it.comments, it.source, it.history, it.beat,
                it.beat?.let { b -> it.assignee?.let { a -> it.stretch[a] } ?: b }, it.history.firstOrNull()?.at ?: 0,
                due = it.due, doneAt = if (it.done) it.doneAt else null, description = it.description, media = it.media,
                everybody = it.everybody, doneBy = LinkedHashMap(it.marks), assignedBy = it.assignedBy, moved = it.moved, movedFrom = it.movedFrom,
            )
        }
    }

    // ---- calendar (NIP-52) ---------------------------------------------------------------------

    /**
     * Every calendar event, by start time. Belfry events (`d` = <year>-<6>, group ev-<d>): among the
     * versions with that d signed by a host (the group's creator and admins), the newest counts and
     * the coordinate stays the creator's (rule B). Older events (session-<x> ↔ ws-<x>): one author.
     */
    private val keptCalendar: List<CalEvent>? = kept(prev) { it.calendarLazy }
    private val calendarLazy: Lazy<List<CalEvent>> = lazy { keptCalendar ?: readCalendar() }
    val calendar: List<CalEvent> by calendarLazy

    private fun readCalendar(): List<CalEvent> {
        val gs = groups.associateBy { it.id }
        val creators = HashMap<String, String>() // group id → its creator (first 9007)
        for (e in ofKind(9007).sortedWith(BY_TIME)) { val h = e.t("h") ?: continue; if (h !in creators) creators[h] = realAuthor(e) }
        val byKey = LinkedHashMap<String, MutableList<Event>>()
        fun addCal(e: Event) {
            val d = e.t("d")
            if (d.isNullOrEmpty()) return
            val key = if (EventLinks.D.matches(d)) "d:$d" else "${e.kind}:${e.pubkey}:$d"
            byKey.getOrPut(key) { ArrayList() }.add(e)
        }
        for (e in ofKind(31922)) addCal(e)
        for (e in ofKind(31923)) addCal(e)
        if (byKey.isEmpty()) return emptyList()
        val rsvps = HashMap<String, LinkedHashMap<String, Pair<Rsvp, Event>>>()
        for (e in ofKind(31925)) {
            val a = e.t("a") ?: continue
            val s = Rsvp.of(e.t("status")) ?: continue
            val m = rsvps.getOrPut(a) { LinkedHashMap() }
            val prev = m[e.pubkey]
            if (prev == null || prev.second.createdAt <= e.createdAt) m[e.pubkey] = s to e
        }
        val statusLabels = HashMap<String, MutableList<Event>>()
        for (e in ofKind(1985)) if (e.t("L") == EventLinks.STATUS_NS) { val h = e.t("h") ?: continue; statusLabels.getOrPut(h) { ArrayList() }.add(e) }
        val out = ArrayList<CalEvent>()
        for ((key, versions) in byKey) {
            val sorted = versions.sortedWith(BY_TIME)
            var e = sorted.last()
            var creator = e.pubkey
            var hosts: Set<String> = setOf(e.pubkey)
            val d = e.t("d")!!
            val isNew = key.startsWith("d:")
            val groupId = if (isNew) "ev-$d" else e.t("h").orEmpty().ifEmpty { "ws-" + d.removePrefix("session-") }
            var hostVersions = sorted
            if (isNew) {
                creator = creators[groupId] ?: sorted.first().pubkey
                // EV-14: exactly who made it and its co-hosts by role; the relay's 39001 (every belfry admin) counts for nothing in
                // an event, so a version signed by one of those is nobody's: every other app ignores it too
                hosts = setOf(creator) + (gs[groupId]?.ownStewards ?: emptySet())
                hostVersions = sorted.filter { it.pubkey in hosts }
                if (hostVersions.isEmpty()) continue
                e = hostVersions.last()
            }
            val kind = if (isNew) sorted.firstOrNull { it.pubkey == creator }?.kind ?: e.kind else e.kind
            val coord = "$kind:$creator:$d"
            if (coord in deleted) continue
            val allDay = e.kind == 31922
            val start = calTime(e.t("start"), allDay) ?: continue
            var status = if (e.t("status") == "cancelled") EventStatus.CANCELLED else EventStatus.SCHEDULED
            val labels = (statusLabels[groupId] ?: emptyList()).filter { it.pubkey in hosts }.sortedWith(BY_TIME)
            val last = labels.lastOrNull()
            if (last != null && (last.createdAt >= e.createdAt || status == EventStatus.SCHEDULED))
                status = if (last.tags.any { it.size >= 2 && it[0] == "l" && it[1] == "cancelled" }) EventStatus.CANCELLED else EventStatus.SCHEDULED
            val reason = if (status == EventStatus.CANCELLED) labels.lastOrNull { l -> l.tags.any { it.size >= 2 && it[0] == "l" && it[1] == "cancelled" } }?.content?.ifEmpty { null } else null
            val m = rsvps[coord] ?: LinkedHashMap()
            val answers = m.mapValues { it.value.first }
            val base = CalEvent(
                coord = coord, d = d, ev = e,
                title = e.t("title").orEmpty().ifEmpty { e.t("name").orEmpty().ifEmpty { "Untitled" } },
                description = e.content,
                location = e.t("location"),
                allDay = allDay, start = start, end = calTime(e.t("end"), allDay),
                groupId = groupId,
                links = e.tags.filter { it.size >= 2 && it[0] == "r" && it[1].startsWith("https://") }.map { it[1] },
                channels = emptyList(),
                rsvps = answers,
                rsvpEvents = m.mapValues { it.value.second },
                tz = e.t("start_tzid"), isNew = isNew, creator = creator, hosts = hosts,
                cover = e.t("image")?.ifEmpty { null },
                visibility = Visibility.of(e.t("visibility")),
                slug = e.t("slug")?.ifEmpty { null },
                status = status, statusReason = reason, versions = hostVersions,
                meeting = e.tags.any { it.size >= 2 && it[0] == "t" && it[1] == "meeting" },
                invited = e.tags.filter { it.size >= 4 && it[0] == "p" && it[3] == "invited" && sh.belfry.core.crypto.Hex.isKey(it[1]) }.map { it[1] }.distinct(),
                madeIn = e.t("channel")?.ifEmpty { null },
                website = EventDetails.websiteOf(e),
            )
            if (isNew) {
                val going = goingList(base, EventLinks.people(inGroupSorted(groupId)))
                out.add(base.copy(goingKeys = going, goingCount = going.size))
            } else out.add(base)
        }
        if (out.isEmpty()) return emptyList()
        // the channels showing each event's card: messages with its `a` tag or its URL, not deleted
        val byLink = HashMap<String, Int>()
        out.forEachIndexed { i, x -> byLink[x.d] = i; x.slug?.let { byLink[it] = i } }
        val byCoord = HashMap<String, Int>()
        out.forEachIndexed { i, x -> byCoord[x.coord] = i }
        val matches = ArrayList<Pair<Event, List<Int>>>()
        for (e in ofKind(9)) {
            if (e.id in deleted) continue
            val h = e.t("h") ?: continue
            val hasA = e.tags.any { it.size >= 2 && it[0] == "a" }
            val hasUrl = e.content.contains("/events/")
            if (!hasA && !hasUrl) continue
            val found = LinkedHashSet<Int>()
            if (hasA) for (c in EventLinks.coordsOf(e)) byCoord[c]?.let(found::add)
            if (hasUrl) for (l in EventLinks.linksIn(e.content, ctx.domain)) byLink[l]?.let(found::add)
            if (found.isNotEmpty()) matches.add(e to found.toList())
        }
        val channels = HashMap<Int, LinkedHashSet<String>>()
        if (matches.isNotEmpty()) {
            matches.sortWith(compareBy(BY_TIME) { it.first })
            for ((e, found) in matches) {
                val h = e.t("h") ?: continue
                for (i in found) if (out[i].groupId != h) channels.getOrPut(i) { LinkedHashSet() }.add(h)
            }
        }
        return out.mapIndexed { i, x -> channels[i]?.let { x.copy(channels = it.toList()) } ?: x }.sortedBy { it.start }
    }

    private fun calTime(v: String?, allDay: Boolean): Long? {
        if (v.isNullOrEmpty()) return null
        return if (allDay) {
            try { LocalDate.parse(v).atStartOfDay(ctx.zone).toEpochSecond() } catch (e: Exception) { null }
        } else v.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
    }

    fun calEvent(coord: String): CalEvent? = calendar.firstOrNull { it.coord == coord }
    /** The event whose chat this group is. */
    fun calEventFor(groupId: String): CalEvent? = calendar.firstOrNull { it.groupId == groupId }

    /** Upcoming events (not over yet: going on now counts), of one channel or of all (SPEC 19.46). */
    fun upcoming(channel: String? = null, now: Long): List<CalEvent> =
        calendar.filter { !isPast(it, now) && (channel == null || channel in it.channels) }

    /** The bar under a channel's name: its next event and how many more. */
    fun nextEvent(channel: String, now: Long): Pair<CalEvent, Int>? {
        val list = upcoming(channel, now)
        return list.firstOrNull()?.let { it to list.size - 1 }
    }

    fun myRsvp(e: CalEvent): Rsvp? = e.rsvps[me]

    /** Places already used for events: this channel's first (most recent first), then elsewhere. */
    fun eventPlaces(channel: String): List<String> {
        val recent = calendar.sortedByDescending { it.ev.createdAt }
        val out = LinkedHashSet<String>()
        for (e in recent) if (channel in e.channels && !e.location.isNullOrEmpty()) out.add(e.location)
        for (e in recent) if (!e.location.isNullOrEmpty()) out.add(e.location)
        return out.toList()
    }

    // ---- proposals -----------------------------------------------------------------------------

    private val keptProposals: List<Proposal>? = kept(prev) { it.proposalsLazy }
    private val proposalsLazy: Lazy<List<Proposal>> = lazy { keptProposals ?: readProposals() }
    val proposals: List<Proposal> by proposalsLazy

    private fun readProposals(): List<Proposal> {
        val latest = LinkedHashMap<String, Event>()
        for (e in ofKind(30023)) {
            if (!e.hasTag("t", "proposal")) continue
            val coord = "30023:${e.pubkey}:${e.t("d")}"
            val prev = latest[coord]
            if (prev == null || BY_TIME.compare(prev, e) < 0) latest[coord] = e
        }
        val votesByPoll = HashMap<String, ArrayList<Event>>()
        for (x in ofKind(1018)) {
            val pid = x.t("e") ?: continue
            votesByPoll.getOrPut(pid) { ArrayList() }.add(x)
        }
        val out = ArrayList<Proposal>()
        for ((coord, e) in latest) {
            if (coord in deleted) continue
            val groupId = e.t("h") ?: ""
            val g = group(groupId)
            val parent = g?.parent?.let { group(it) }
            // a belfry steward (belfry.json admins) decides any proposal, whatever its parent, known or not (the lead, 2026-12-21; web b0a9601)
            fun may(pk: String) = pk == e.pubkey || isBelfryAdmin(pk) || (g != null && pk in g.admins) || (parent != null && pk in parent.admins)
            var status = ProposalStatus.of(e.t("status")) ?: ProposalStatus.DRAFT
            var statusAt = 0L
            var pollEv: Event? = null
            for (x in inGroup(groupId)) {
                if (x.kind == 1985 && x.t("L") == PROPOSAL_NS && may(x.pubkey) && x.createdAt >= statusAt) {
                    val l = ProposalStatus.of(x.tags.firstOrNull { it.size >= 3 && it[0] == "l" && it[2] == PROPOSAL_NS }?.get(1))
                    if (l != null) { status = l; statusAt = x.createdAt }
                }
                if (x.kind == 1068 && x.t("a") == coord && (pollEv == null || BY_TIME.compare(pollEv, x) < 0)) pollEv = x
            }
            val poll = pollEv?.let { p ->
                val votes = LinkedHashMap<String, String>()
                val at = HashMap<String, Long>()
                for (x in votesByPoll[p.id] ?: emptyList()) {
                    if ((at[x.pubkey] ?: -1) > x.createdAt) continue
                    val r = x.t("response")
                    if (!r.isNullOrEmpty()) { votes[x.pubkey] = r; at[x.pubkey] = x.createdAt }
                }
                Poll(p, p.t("version")?.toIntOrNull()?.takeIf { it != 0 } ?: 1, votes)
            }
            out.add(Proposal(
                coord = coord, d = e.t("d") ?: "", ev = e, author = e.pubkey, groupId = groupId,
                title = e.t("title").orEmpty().ifEmpty { "Untitled proposal" }, summary = e.t("summary") ?: "", text = e.content,
                version = e.t("version")?.toIntOrNull()?.takeIf { it != 0 } ?: 1, status = status, poll = poll,
            ))
        }
        return out
    }

    /** The proposal whose chat this group is. */
    fun proposalFor(groupId: String): Proposal? = proposals.firstOrNull { it.groupId == groupId }

    /** Who may change a proposal's status: its author, a belfry steward, and the admins of its chat or its parent. */
    fun canDecide(p: Proposal): Boolean {
        val g = group(p.groupId)
        val parent = g?.parent?.let { group(it) }
        return me == p.author || isBelfryAdmin(me) || (g != null && me in g.admins) || (parent != null && me in parent.admins)
    }

    fun myVote(p: Proposal): String? = p.poll?.votes?.get(me)

    // ---- people: tags and places (kind 30078, d = belfry:profile) ------------------------------

    /** Every member's tags and place, newest event per member. */
    private val keptExtras: Map<String, Extras>? = kept(prev) { it.extrasLazy }
    private val extrasLazy: Lazy<Map<String, Extras>> = lazy { keptExtras ?: readExtras() }
    val extras: Map<String, Extras> by extrasLazy

    private fun readExtras(): Map<String, Extras> {
        val out = HashMap<String, Extras>()
        for (e in ofKind(30078)) {
            if (!e.hasTag("d", PROFILE_D)) continue
            val prev = out[e.pubkey]
            if (prev != null && prev.at >= e.createdAt) continue
            People.parseExtras(e.content, e.createdAt)?.let { out[e.pubkey] = it }
        }
        return out
    }

    /** Tags any member uses, most used first: the suggestions when you add yours. */
    val allTags: List<TagCount> by lazy {
        val n = LinkedHashMap<String, Int>()
        for (x in extras.values) for (t in x.tags) n[t] = (n[t] ?: 0) + 1
        n.map { TagCount(it.key, it.value) }.sortedWith(compareByDescending<TagCount> { it.count }.thenBy { it.tag })
    }

    /** My latest kind 0 content as JSON (to keep its other fields when saving), or an empty object. */
    val myProfileJson: JsonObject by lazy {
        val mine = ofKind(0).filter { it.pubkey == me }.maxByOrNull { it.createdAt }
        mine?.let { parseJsonOrNull(it.content).obj() } ?: JsonObject(emptyMap())
    }

    /** My latest belfry:profile content as JSON (to keep the keys the app doesn't own), or an empty object. */
    val myExtrasJson: JsonObject by lazy {
        val mine = ofKind(30078).filter { it.pubkey == me && it.hasTag("d", PROFILE_D) }.maxByOrNull { it.createdAt }
        mine?.let { parseJsonOrNull(it.content).obj() } ?: JsonObject(emptyMap())
    }

    /** People who can be mentioned or messaged: (pubkey, name) of everyone with a name, me left out. */
    val people: List<Pair<String, String>> by lazy {
        profiles.entries.filter { it.key != me && !it.value.name.isNullOrEmpty() && it.key !in readingOnly && it.key !in removedSilent }.map { it.key to it.value.name!! }
    }

    /**
     * Taken out and never wrote (the lead, 2026-11-22: Enspiral's guests "Marcel" 3–9): in every group
     * where they had a 9000 / 9001 the latest is a 9001, they are in no group now, the register doesn't
     * call them a member or an agent, and they never posted a message or a thread reply anywhere. They
     * show nowhere (join lines, Members, the mention picker, people lists); someone removed who wrote
     * still shows as the author of their messages, and nowhere else.
     */
    val removedSilent: Set<String> by lazy {
        val latest = HashMap<Pair<String, String>, Event>()
        fun offer(e: Event) {
            val p = e.t("p")?.takeIf { it.isNotEmpty() } ?: return
            val k = (e.t("h") ?: return) to p
            val had = latest[k]
            if (had == null || BY_TIME.compare(had, e) < 0) latest[k] = e
        }
        for (e in ofKind(9000)) offer(e)
        for (e in ofKind(9001)) offer(e)
        val removed = HashSet<String>()
        val kept = HashSet<String>()
        for ((k, e) in latest) if (e.kind == 9001) removed.add(k.second) else kept.add(k.second)
        removed.removeAll(kept)
        if (removed.isEmpty()) return@lazy removed
        for (g in allGroups) removed.removeAll(g.members)
        for (e in ofKind(9)) removed.remove(e.pubkey)
        for (e in ofKind(1111)) removed.remove(e.pubkey)
        removed.removeAll { it == me || ctx.kinds[it] == "member" || ctx.kinds[it] == "agent" }
        removed
    }

    // ---- search (SPEC 14) ----------------------------------------------------------------------

    /** Every word must appear (accents and case folded) in the text, the author's name or a file name. */
    fun search(query: String, channel: String? = null, limit: Int = 200): List<SearchHit> {
        val words = fold(query).split(WS).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val scope = if (channel == null) allGroups.map { it.id } else listOf(channel)
        val out = ArrayList<SearchHit>()
        for (gid in scope) for (m in messages(gid)) {
            val hay = fold("${m.text} ${displayName(m.pubkey)} ${m.media.joinToString(" ") { it.name ?: "" }}")
            if (words.all { hay.contains(it) }) out.add(SearchHit(m, gid))
        }
        return out.sortedByDescending { it.m.at }.take(limit)
    }

    companion object {
        /** [BY_TIME]; within a second the relay's own word on a group (39000) after what people asked for (9007, 9002). */
        private val BY_TIME_RELAY_LAST: Comparator<Event> = compareBy<Event> { it.createdAt }.thenBy { it.kind == 39000 }.thenBy { it.id }
        val BY_TIME: Comparator<Event> = compareBy<Event> { it.createdAt }.thenBy { it.id }

        const val EDIT_KIND = 1010
        const val ACTIVE_DAYS = 30
        /** The shared inbox's old d (read only, with h); write [inboxD]. */
        const val INBOX_D = "belfry:inbox"
        fun inboxD(groupId: String) = "$INBOX_D:$groupId"
        const val WEB_D = "belfry:web:"
        const val ORDER_D = "belfry:channel-order"
        const val INBOX_NS = "belfry/inbox"
        const val PROPOSAL_NS = "belfry/proposal-status"
        const val GUEST_NS = "belfry/guest"
        const val PROFILE_D = "belfry:profile"
        /** Member labels keep the web chat's namespace so both clients read each other's. */
        const val LABEL_NS = "osv/member-label"
        private val META = listOf("name", "about", "picture")

        private val ID_TAIL = Regex("-[0-9a-z]{3,8}$")
        private val MARKS = Regex("[\\u0300-\\u036f]")
        private val NOT_SLUG = Regex("[^a-z0-9]+")
        private val DASH_ENDS = Regex("^-+|-+$")
        private val WS = Regex("\\s+")
        private val STRUCTURAL_GROUP_KINDS = intArrayOf(9000, 9001, 9002, 9007, 9008, 9021, 9022, 39000, 39001, 39002, 39003, 1985)

        /** A page address from a name (web model.ts slugify): lower case, accents folded, dashes, 40 characters. */
        fun slugify(s: String): String =
            java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFKD).replace(MARKS, "").replace(NOT_SLUG, "-").replace(DASH_ENDS, "").take(40)

        /** Paths of the belfry's own: a channel's page can't take them (webthreads.RESERVED). */
        val WEB_RESERVED: Set<String> = ("api admin apply apps bridge calendar chat check claim console connect door drop events feedback follow git groups hooks internal " +
            "market me mentions people photos programme shop signin skills static steward theme tokens vote wallet welcome invite brand " +
            "changelog monitor privacy terms refunds rules help").split(" ").toSet()

        /**
         * An everyday event: it changes nothing outside its own (ordinary) channel that another
         * channel's rows could show. Messages without a card, reactions, thread replies, seen
         * markers and to-do steps in a plain channel; gift wraps and old direct messages.
         */
        internal fun isEveryday(e: Event, h: String?): Boolean {
            if (e.kind == 1059 || e.kind == 4) return true
            if (e.kind == 8576 || e.kind == 38576) return true // receipts (receipts.md): never anything outside their channel
            if (h.isNullOrEmpty() || typeOfId(h) != ChannelType.CHANNEL) return false
            return when (e.kind) {
                9 -> e.tags.none { it.isNotEmpty() && (it[0] == "pod" || it[0] == "proposal" || it[0] == "a" || it[0] == "card" || it[0] == "by") } && !e.content.contains("/events/")
                7, 1111 -> true
                30078 -> e.t("d")?.startsWith("seen:") == true
                in 2100..2103 -> true
                else -> false
            }
        }

        /**
         * Replaceable and addressable events (kinds 0, 3, 10000-19999 per author + kind; 30000-39999
         * per author + kind + d): only the newest copy is kept (NIP-01: newest created_at, then the
         * lowest id), before anything reads its h or its content. The store keeps every copy it got,
         * so a copy the relay replaced must not keep counting (Xavier's rule, 2026-11-22: settings
         * for different channels never override each other). Calendar events, proposals and RSVPs
         * keep their versions: those are their history (edits merged against the version they
         * started from; a channel's log of answers), and their readers take the newest themselves.
         */
        /** SPEC 19.94: with the groups relay's key known (KEY), 39000–39003 by any other author are left out; unknown: all kept. */
        internal fun relaySigned(events: List<Event>, key: String?): List<Event> {
            if (key == null || events.none { it.kind in 39000..39003 && it.pubkey != key }) return events
            return events.filter { it.kind !in 39000..39003 || it.pubkey == key }
        }

        /** COUNTS: of the relay's own copies with the same second, the one that counts ([sh.belfry.core.engine.RelayCopies]), by [replaceKey]. */
        internal fun newestCopies(events: List<Event>, counts: Map<String, String> = emptyMap()): List<Event> {
            var newest: HashMap<String, Event>? = null
            var lost: HashSet<String>? = null
            for (e in events) {
                val key = replaceKey(e) ?: continue
                val map = newest ?: HashMap<String, Event>().also { newest = it }
                val cur = map[key]
                if (cur == null) { map[key] = e; continue }
                if (cur.id == e.id) continue
                // two 39000s of one second: the relay may have kept either, so the one that says private counts
                val says = if (e.kind == 39000 && e.createdAt == cur.createdAt) saysPrivate(e).compareTo(saysPrivate(cur)) else 0
                val told = if (e.createdAt == cur.createdAt) counts[key] else null
                val eWins = e.createdAt > cur.createdAt || (e.createdAt == cur.createdAt &&
                    (if (told == e.id || told == cur.id) told == e.id else says > 0 || (says == 0 && e.id < cur.id)))
                val loser = if (eWins) cur else e
                if (eWins) map[key] = e
                (lost ?: HashSet<String>().also { lost = it }).add(loser.id)
            }
            val gone = lost ?: return events
            return events.filter { it.id !in gone }
        }

        internal fun saysPrivate(e: Event): Boolean = e.tags.any { it.firstOrNull() == "private" }

        private val KEEP_VERSIONS = setOf(31922, 31923, 30023, 31925)

        internal fun replaceKey(e: Event): String? = when {
            e.kind == 0 || e.kind == 3 || e.kind in 10000..19999 -> "${e.kind}:${e.pubkey}"
            e.kind in 30000..39999 && e.kind !in KEEP_VERSIONS -> "${e.kind}:${e.pubkey}:${e.t("d") ?: ""}"
            else -> null
        }

        fun seenD(groupId: String): String = "seen:$groupId"
        fun isPodId(id: String): Boolean = id.startsWith("pod-")
        fun isProposalId(id: String): Boolean = id.startsWith("prop-")
        fun typeOfId(id: String): ChannelType = when {
            id.startsWith("ws-") || id.startsWith("ev-") -> ChannelType.EVENT
            isPodId(id) -> ChannelType.POD
            isProposalId(id) -> ChannelType.PROPOSAL
            else -> ChannelType.CHANNEL
        }

        /** The pod a chat post announces (its `pod` tag), if any. */
        fun podOf(e: Event): String? = e.t("pod")?.takeIf { isPodId(it) }
        fun proposalOf(e: Event): String? = e.t("proposal")?.takeIf { isProposalId(it) }
        /** The calendar event a chat post links to (its `a` tag), if any. */
        fun eventCoordOf(e: Event): String? = e.t("a")?.takeIf { val k = it.substringBefore(':'); k == "31922" || k == "31923" }
        /** The message a thread reply hangs off (its `E` tag). */
        fun rootOf(e: Event): String? = e.t("E")
        /** The task list id of a channel (tasklist.sh; same derivation as the web chat). */
        fun listIdFor(groupId: String): String = sha256Hex("osv-village:$groupId").substring(0, 16)

        /** Someone whose name this device doesn't know (never their key). */
        const val UNKNOWN = "unknown"
        const val SOMEBODY = "Somebody"
        const val AN_AGENT = "An agent"

        /** A group's word while its name hasn't arrived (SPEC 19.39). */
        fun kindWord(t: ChannelType): String = when (t) { ChannelType.POD -> "Group"; ChannelType.EVENT -> "Event"; ChannelType.PROPOSAL -> "Proposal"; else -> "Channel" }

        /** The same inside a sentence: "this channel", "this group"… */
        fun kindPhrase(t: ChannelType): String = "this " + kindWord(t).lowercase()

        /** First 12 characters of the npub + "…". */
        fun shortKey(pubkey: String): String = try { Bech32.npub(pubkey).take(12) + "…" } catch (e: Exception) { pubkey.take(12) + "…" }


        /** JavaScript truthiness of a JSON value. */
        internal fun truthy(v: kotlinx.serialization.json.JsonElement): Boolean = when (v) {
            is JsonPrimitive -> if (v.isString) v.content.isNotEmpty() else (v.booleanOrNull ?: ((v.doubleOrNull ?: 0.0) != 0.0))
            else -> v.obj() != null || v.arr() != null
        }
    }
}

/** The first tag named [k]'s value, like the web chat's `tag(e, k)` (null when the tag has no value). */
internal fun Event.t(k: String): String? = tags.firstOrNull { it.isNotEmpty() && it[0] == k }?.getOrNull(1)
