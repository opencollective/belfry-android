package sh.belfry.core.enc

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.Nip44
import sh.belfry.core.nostr.Event

/**
 * Group keys (ENC-63) and thread keys (ENC-64), READING: open-belfry/server docs/event-applications.md §5, §6; a port of the web's
 * `src/core/enc/groupkeys.ts` (change both together), checked by `vectors/groupkeys.json` (the web's file, byte for byte). Pure: no
 * store, no network. Nothing here makes or wraps a key: the lead sees that part first (step 3, 2026-12-23).
 *
 * A hosts' group has one key G (its devices hold the secret); each application's thread has one key T, wrapped for G. Who wrote is
 * vouched for by a LABEL the belfry signs for one device of one member. Whatever fails a check is treated as not there.
 *
 * Never log a secret or a rumor's text: a [Why] says what failed, only.
 */
object SharedKeys {
    const val LABEL = 1985
    const val LABEL_NS = "belfry/device"
    const val LABEL_MEMBER = "member-device"
    /** A key this old is due for a new one. */
    const val ROTATE_AGE = 30 * 86_400L
    /** An announcement this old starts no thread; a label may be this much older than what it proves. */
    const val STALE = 37 * 86_400L
    const val ROLE_GROUP = "group"
    const val ROLE_THREAD = "thread"
    private const val G_ENTRY = "g:"
    private val N = Regex("^[1-9][0-9]{0,8}$")

    /** Why a check failed, by the vectors' names. */
    enum class Why { SHAPE, FUTURE, DECLARE, PROOF, PROOF_DEVICE, PROOF_ACCOUNT, PROOF_GROUP, PROOF_OLD, PROOF_BEHIND, NOT_MEMBER, ENTRY }

    /** Accepted ([OK]) or refused, and why. */
    sealed interface Checked<out T> {
        data class Ok<T>(val value: T) : Checked<T>
        data class No(val why: Why) : Checked<Nothing>
    }

    fun <T> Checked<T>.orNull(): T? = (this as? Checked.Ok)?.value

    private fun tagsOf(e: Event, name: String) = e.tags.filter { it.isNotEmpty() && it[0] == name }
    /** The value of tag NAME when the event has exactly one. */
    private fun one(e: Event, name: String): String? = tagsOf(e, name).let { if (it.size == 1) it[0].getOrNull(1) else null }
    private fun str(el: JsonElement?): String? = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun num(el: JsonElement?): Long? = (el as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun pubOf(secret: String): String? = try { Enc.pub(Hex.decode(secret)) } catch (e: Exception) { null }
    private fun body(e: Event): JsonObject? = EncJson.parse(e.content) as? JsonObject

    // ---- the proof: a label of the belfry's naming one device of one member ------------------------------

    data class Proof(val id: String, val account: String, val device: String, val group: String, val listN: Int, val at: Long)

    fun readProof(label: Event?, belfry: String): Proof? {
        if (label == null || !Enc.valid(label) || label.kind != LABEL || label.pubkey != belfry) return null
        if (one(label, "L") != LABEL_NS || label.tags.none { it.size >= 3 && it[0] == "l" && it[1] == LABEL_MEMBER && it[2] == LABEL_NS }) return null
        val account = one(label, "p"); val device = one(label, "device"); val group = one(label, "h")
        val l = tagsOf(label, "list")
        if (!Enc.isKey(account) || !Enc.isKey(device) || group.isNullOrEmpty() || l.size != 1 || l[0].getOrNull(1) != account || !N.matches(l[0].getOrNull(2) ?: "")) return null
        return Proof(label.id, account!!, device!!, group, l[0][2].toInt(), label.createdAt)
    }

    private fun proofOf(e: Event): Event? = tagsOf(e, "proof").let { if (it.size == 1) it[0].getOrNull(1)?.let { s -> EncJson.event(s) } else null }

    /** GROUP's members from its 39002 (or 39001) signed by the groups relay's own key (RELAY, its NIP-11 `self`), else null. */
    fun membersOf(e: Event, relay: String, group: String): Set<String>? {
        if (!Enc.valid(e) || (e.kind != 39002 && e.kind != 39001) || e.pubkey != relay || one(e, "d") != group) return null
        return tagsOf(e, "p").mapNotNull { it.getOrNull(1) }.filter { Enc.isKey(it) }.toSet()
    }

    /**
     * BELFRY: the key that signs device lists and labels. MEMBERS: the group's ([membersOf]). KNOWN_LIST_N: the newest list number
     * known here of an account, among its lists dated at or before AT (a list made later never makes an older message unreadable).
     * MEMBERS_COUNT: the one switch for "its writer must be a member now" (the lead, 2026-12-23: the label alone will do for reading,
     * once the contract's final text and vectors say so).
     */
    class Trust(val belfry: String, val members: Set<String>, val membersCount: Boolean = true, val knownListN: (account: String, at: Long) -> Int? = { _, _ -> null })

    /** §5: DEVICE writes for ACCOUNT in GROUP at AT (the date of what the label proves). */
    fun checkProof(label: Event?, device: String, account: String, group: String, at: Long, t: Trust): Checked<Proof> {
        val p = readProof(label, t.belfry) ?: return Checked.No(Why.PROOF)
        val known = t.knownListN(account, at)
        return when {
            p.device != device -> Checked.No(Why.PROOF_DEVICE)
            p.account != account -> Checked.No(Why.PROOF_ACCOUNT)
            p.group != group -> Checked.No(Why.PROOF_GROUP)
            p.at > at + Enc.FUTURE || at - p.at > STALE -> Checked.No(Why.PROOF_OLD)
            known != null && p.listN < known -> Checked.No(Why.PROOF_BEHIND)
            t.membersCount && account !in t.members -> Checked.No(Why.NOT_MEMBER)
            else -> Checked.Ok(p)
        }
    }

    // ---- §5 the group's key ---------------------------------------------------------------------------------

    data class Announcement(val id: String, val group: String, val Gp: String, val n: Int, val prev: String?, val maker: String, val account: String, val at: Long, val devices: List<String>)

    /** §5 checks 1 and 2, for anyone. */
    fun checkAnnouncement(e: Event, group: String, t: Trust, now: Long): Checked<Announcement> {
        val shape = Checked.No(Why.SHAPE)
        if (!Enc.valid(e) || e.kind != Enc.KEY || one(e, "role") != ROLE_GROUP) return shape
        val gp = one(e, "d"); val nS = one(e, "n") ?: ""; val prev = one(e, "prev"); val maker = one(e, "maker")
        if (one(e, "h") != group || !Enc.isKey(gp) || !N.matches(nS) || !Enc.isKey(maker) || (prev != null && !Enc.isKey(prev))) return shape
        val n = nS.toInt()
        if ((n == 1) != (prev == null)) return shape
        if (e.createdAt > now + Enc.FUTURE) return Checked.No(Why.FUTURE)
        val c = body(e) ?: return shape
        if (str(c["maker"]) != maker) return shape
        val d = EncJson.event(c["declare"])
        if (d == null || !Enc.valid(d) || d.kind != Enc.KEY || d.pubkey != maker || one(d, "h") != group || one(d, "d") != gp || one(d, "n") != nS ||
            one(d, "prev") != prev || d.createdAt > now + Enc.FUTURE) return Checked.No(Why.DECLARE)
        return when (val p = checkProof(proofOf(e), maker!!, e.pubkey, group, d.createdAt, t)) {
            is Checked.No -> p
            is Checked.Ok -> Checked.Ok(Announcement(e.id, group, gp!!, n, prev, maker, e.pubkey, d.createdAt, c.keys.filter { Enc.isKey(it) }.sorted()))
        }
    }

    /** The name of DEVICE's entry in an announcement or envelope: the one place to change when entries are keyed by a hash. */
    fun entryName(device: String): String = device

    /** §5 check 3 (members): wrapped for exactly DEVICES, every member's current ones. */
    fun entriesMatch(a: Announcement, devices: Collection<String>): Boolean = devices.map(::entryName).distinct().sorted() == a.devices

    /** The group's secret, held in memory and the key store only. */
    class GroupSecret(val secret: String, val Gp: String, val group: String, val n: Int) { override fun toString() = "GroupSecret($group, $n)" }

    /** This device's own entry of E (checked: A): Ok(null) = no entry for it; an entry that isn't what it says = [Why.ENTRY]. */
    fun openAnnouncement(device: ByteArray, e: Event, a: Announcement): Checked<GroupSecret?> {
        val no = Checked.No(Why.ENTRY)
        val entry = str((body(e) ?: return no)[entryName(Enc.pub(device))]) ?: return Checked.Ok(null)
        val x = open(entry, device, a.maker) ?: return no
        val k = str(x["k"])
        if (k == null || !Enc.isKey(k) || str(x["K"]) != a.Gp || str(x["h"]) != a.group || num(x["n"]) != a.n.toLong() || pubOf(k) != a.Gp) return no
        return Checked.Ok(GroupSecret(k, a.Gp, a.group, a.n))
    }

    private fun open(entry: String, secret: ByteArray, maker: String): JsonObject? =
        try { EncJson.parse(Nip44.decrypt(entry, Enc.conv(secret, maker))) as? JsonObject } catch (e: Exception) { null }

    /**
     * §5: the current key among VALID announcements: those chaining to n = 1 or to one HELD here (by id); of them the highest n, then
     * the lowest id. Nothing chains: the highest n, then the lowest id.
     */
    fun currentGroupKey(valid: List<Announcement>, held: Set<String> = emptySet()): Announcement? {
        if (valid.isEmpty()) return null
        val ok = LinkedHashMap<String, Announcement>()
        for (a in valid) if (a.n == 1 || a.id in held) ok[a.id] = a
        do {
            var grew = false
            for (a in valid) {
                if (a.id in ok || a.prev == null) continue
                val p = ok[a.prev]
                // a key held here chains its successor even when the relay no longer serves it
                if (if (p != null) p.n == a.n - 1 else a.prev in held) { ok[a.id] = a; grew = true }
            }
        } while (grew)
        val pool = if (ok.isNotEmpty()) ok.values.toList() else valid
        val top = pool.maxOf { it.n }
        return pool.filter { it.n == top }.minByOrNull { it.id }
    }

    fun isStale(a: Announcement, now: Long): Boolean = now - a.at > STALE

    enum class Due { NO_KEY, OLD, DEVICE_ADDED, DEVICE_REMOVED }

    /** §5: why a new key is due (empty: it isn't). DEVICES: every member's current ones. */
    fun rotationDue(current: Announcement?, devices: Collection<String>, now: Long): List<Due> {
        if (current == null) return listOf(Due.NO_KEY)
        val want = devices.map(::entryName).toSet(); val have = current.devices.toSet()
        return listOfNotNull(
            Due.OLD.takeIf { now - current.at >= ROTATE_AGE },
            Due.DEVICE_ADDED.takeIf { !have.containsAll(want) },
            Due.DEVICE_REMOVED.takeIf { !want.containsAll(have) },
        )
    }

    // ---- §6 the thread's key ----------------------------------------------------------------------------------

    data class ForGroup(val group: String, val Gp: String, val n: Int)
    data class ThreadEnvelope(val id: String, val thread: String, val Tp: String, val maker: String, val account: String, val at: Long, val forGroup: ForGroup?, val prevThread: String?, val devices: List<String>)

    /** §6, every reader. T.members: the THREAD group's. */
    fun checkThreadEnvelope(e: Event, thread: String, t: Trust, now: Long): Checked<ThreadEnvelope> {
        val shape = Checked.No(Why.SHAPE)
        if (!Enc.valid(e) || e.kind != Enc.KEY || one(e, "role") != ROLE_THREAD) return shape
        val tp = one(e, "d"); val maker = one(e, "maker"); val prev = one(e, "prev-thread")
        if (one(e, "h") != thread || !Enc.isKey(tp) || !Enc.isKey(maker) || (prev != null && !Enc.isKey(prev))) return shape
        val fr = tagsOf(e, "for")
        if (fr.size > 1) return shape
        val f = fr.firstOrNull()?.let {
            if (it.getOrNull(1).isNullOrEmpty() || !Enc.isKey(it.getOrNull(2)) || !N.matches(it.getOrNull(3) ?: "")) return shape
            ForGroup(it[1], it[2], it[3].toInt())
        }
        if (e.createdAt > now + Enc.FUTURE) return Checked.No(Why.FUTURE)
        val c = body(e) ?: return shape
        if (str(c["maker"]) != maker) return shape
        // at most one g: entry, there exactly when `for` is, and for that key
        if (c.keys.filter { it.startsWith(G_ENTRY) } != listOfNotNull(f?.let { G_ENTRY + it.Gp })) return shape
        return when (val p = checkProof(proofOf(e), maker!!, e.pubkey, thread, e.createdAt, t)) {
            is Checked.No -> p
            is Checked.Ok -> Checked.Ok(ThreadEnvelope(e.id, thread, tp!!, maker, e.pubkey, e.createdAt, f, prev, c.keys.filter { Enc.isKey(it) }.sorted()))
        }
    }

    class ThreadSecret(val secret: String, val Tp: String, val thread: String) { override fun toString() = "ThreadSecret($thread)" }

    /** E (checked: V) opened by this device's own entry. Ok(null): nothing for it. */
    fun openThread(e: Event, v: ThreadEnvelope, device: ByteArray): Checked<ThreadSecret?> = openThread(e, v, entryName(Enc.pub(device)), device)

    /** E (checked: V) opened with the hosts' group's secret. Ok(null): not wrapped for that key. */
    fun openThread(e: Event, v: ThreadEnvelope, g: GroupSecret): Checked<ThreadSecret?> =
        if (v.forGroup?.Gp != g.Gp || v.forGroup?.group != g.group) Checked.Ok(null) else openThread(e, v, G_ENTRY + g.Gp, Hex.decode(g.secret))

    private fun openThread(e: Event, v: ThreadEnvelope, name: String, secret: ByteArray): Checked<ThreadSecret?> {
        val no = Checked.No(Why.ENTRY)
        val entry = str((body(e) ?: return no)[name]) ?: return Checked.Ok(null)
        val x = open(entry, secret, v.maker) ?: return no
        val k = str(x["k"])
        if (k == null || !Enc.isKey(k) || str(x["K"]) != v.Tp || str(x["h"]) != v.thread || pubOf(k) != v.Tp) return no
        return Checked.Ok(ThreadSecret(k, v.Tp, v.thread))
    }

    /** §6: the thread's current key among valid envelopes: from the first one (no `prev-thread`) along each change; a tie: the lowest id. */
    fun currentThreadKey(all: List<ThreadEnvelope>): String? {
        var cur = all.filter { it.prevThread == null }.minByOrNull { it.id }?.Tp ?: return null
        repeat(all.size) {
            cur = all.filter { it.prevThread == cur && it.Tp != cur }.minByOrNull { it.id }?.Tp ?: return cur
        }
        return cur
    }

    /** §6: a thread's 8572 opened with TS and checked: its seal's device is vouched for as the author's, who is the outer event's. */
    fun readThreadMessage(ts: String, msg: Event, thread: String, t: Trust): Checked<Opened> {
        if (!Enc.valid(msg) || msg.kind != Enc.MSG || one(msg, "h") != thread) return Checked.No(Why.SHAPE)
        val o = try { EncMessages.openGroupMessage(ts, msg) } catch (e: Exception) { return Checked.No(Why.ENTRY) }
        if (msg.pubkey != o.rumor.pubkey || one(o.rumor, "h") != thread || o.rumor.createdAt > msg.createdAt + Enc.SKEW) return Checked.No(Why.SHAPE)
        return when (val p = checkProof(proofOf(msg), o.seal.pubkey, o.rumor.pubkey, thread, msg.createdAt, t)) {
            is Checked.No -> p
            is Checked.Ok -> Checked.Ok(o)
        }
    }
}
