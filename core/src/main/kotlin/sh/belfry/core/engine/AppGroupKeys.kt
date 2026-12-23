package sh.belfry.core.engine

import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.Opened
import sh.belfry.core.enc.SharedKeys
import sh.belfry.core.enc.SharedKeys.Checked
import sh.belfry.core.enc.SharedKeys.orNull
import sh.belfry.core.model.AppGroups
import sh.belfry.core.nostr.Event

/**
 * READING an application's thread (`pod-apply-…`) and a hosts' group (`pod-hosts-…`): docs/event-applications.md §5, §6; the
 * web's threadengine.ts `open`. Every rule is [SharedKeys]; here only which envelope opens which message. It makes no key and
 * writes nothing (step 3 waits for the lead).
 *
 * The secrets are worked out again from the envelopes in the log and stay in MEMORY: never in the key store, so never in a pack
 * for a new device either. Never log one, nor a rumor's text.
 */
internal class AppGroupKeys(private val e3: Enc3, private val ports: Enc3GroupPorts, private val envelopes: (group: String, key: String) -> List<Event>) {
    sealed interface Read {
        class Ok(val opened: Opened, val keyAt: Long) : Read
        /** Its members or its key's envelope aren't here yet: still opening. */
        data object Wait : Read
        /** The envelope of its key is here and this phone can't open it (yet): "can't read". */
        data object Sealed : Read
        /** A check failed for good: as if it weren't there. */
        data object No : Read
        /** Not a member, as known now: not there, judged again when the members change. */
        data object NotNow : Read
    }

    private val groups = HashMap<String, SharedKeys.GroupSecret>()
    private val threads = HashMap<String, Pair<SharedKeys.ThreadSecret, Long>>()

    /** The members are only ever the groups relay's own signed list; unknown = null, nothing is judged. */
    private fun trust(group: String): SharedKeys.Trust? {
        val belfry = ports.belfryKey()?.takeIf { Enc.isKey(it) } ?: return null
        val members = ports.relayMembers(group)?.second ?: return null
        return SharedKeys.Trust(belfry, members, knownListN = { account, at -> e3.chainOnly(account)?.lists?.filter { it.createdAt <= at }?.maxOfOrNull { it.n } })
    }

    /** The hosts' group's secret of public half GP, when an announcement here is valid and has an entry for this device. */
    private fun groupSecret(hosts: String, gp: String): SharedKeys.GroupSecret? {
        groups["$hosts/$gp"]?.let { return it }
        if (!AppGroups.isHosts(hosts)) return null
        val t = trust(hosts) ?: return null
        for (e in envelopes(hosts, gp)) {
            val a = SharedKeys.checkAnnouncement(e, hosts, t, e3.nowS()).orNull() ?: continue
            val g = SharedKeys.openAnnouncement(e3.secret, e, a).orNull() ?: continue
            groups["$hosts/$gp"] = g
            return g
        }
        return null
    }

    /** The thread's secret of public half TP: by this device's own entry, else through a hosts' key it holds. */
    private fun threadSecret(thread: String, tp: String, t: SharedKeys.Trust): Pair<SharedKeys.ThreadSecret, Long>? {
        threads["$thread/$tp"]?.let { return it }
        val hosts = ports.hostsOf(thread)
        for (e in envelopes(thread, tp)) {
            val v = SharedKeys.checkThreadEnvelope(e, thread, t, e3.nowS()).orNull() ?: continue
            val k = SharedKeys.openThread(e, v, e3.secret).orNull()
                // only through THIS thread's hosts' group, where the belfry's record names it here (one wrapped for another event's
                // hosts is not this thread's key); the record not here yet: any hosts' key this phone holds
                ?: v.forGroup?.takeIf { hosts == null || it.group == hosts }?.let { f -> groupSecret(f.group, f.Gp) }?.let { SharedKeys.openThread(e, v, it).orNull() } ?: continue
            return (k to v.at).also { threads["$thread/$tp"] = it }
        }
        return null
    }

    /** What would open GROUP's KEY isn't here yet: no envelope of it, or (a host) one through a hosts' key whose announcement hasn't come. */
    private fun stillComing(group: String, key: String, t: SharedKeys.Trust): Boolean {
        val here = envelopes(group, key)
        if (here.isEmpty()) return true
        // the applicant never gets the hosts' announcements: nothing more is coming for them
        if (AppGroups.isHosts(group) || ports.isApplicant(group)) return false
        val hosts = ports.hostsOf(group)
        return here.mapNotNull { SharedKeys.checkThreadEnvelope(it, group, t, e3.nowS()).orNull()?.forGroup }
            .any { (hosts == null || it.group == hosts) && AppGroups.isHosts(it.group) && envelopes(it.group, it.Gp).isEmpty() }
    }

    /** MSG (an 8572 of GROUP under KEY). */
    fun read(group: String, key: String, msg: Event): Read {
        val t = trust(group) ?: return Read.Wait
        val (secret, at) = (if (AppGroups.isHosts(group)) groupSecret(group, key)?.let { it.secret to msg.createdAt } else threadSecret(group, key, t)?.let { (k, at) -> k.secret to at })
            ?: return if (stillComing(group, key, t)) Read.Wait else Read.Sealed
        return when (val r = SharedKeys.readThreadMessage(secret, msg, group, t)) {
            is Checked.Ok -> Read.Ok(r.value, at)
            is Checked.No -> if (r.why == SharedKeys.Why.NOT_MEMBER) Read.NotNow else Read.No
        }
    }
}
