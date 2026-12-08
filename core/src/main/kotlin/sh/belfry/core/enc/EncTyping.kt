package sh.belfry.core.enc

import sh.belfry.core.crypto.Keys
import sh.belfry.core.crypto.Nip44
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.Tag
import kotlin.math.abs

/**
 * Typing in an encrypted conversation (collective-belfry docs/typing.md §7 @a7f508c; SPEC 19.51): the kind 20100 rumor
 * of typing.md §1, framed exactly as an 8572 ([EncMessages]), outer kind 28572 (ephemeral), dated now. Port of the web's
 * `typingRumor / peopleTyping / groupTyping / readPeopleTyping / readGroupTyping` (src/core/enc/core.ts, chat f70f79d);
 * vectors/typing-encrypted.json. A typing event never makes a key, never publishes an envelope, never waits for a list:
 * the caller hands in a key it already holds (or sends nothing).
 */
object EncTyping {
    /** The outer kind (ephemeral: relays forward it and don't keep it). */
    const val KIND = 28572
    /** The rumor's kind: typing.md §1's 20100. */
    const val RUMOR = 20100
    /** |rumor.created_at - now| at most this (typing.md §3). */
    const val SKEW = 10L

    private val STOP: Tag = listOf("status", "stop")

    /** The rumor (its id computed): empty content; people: `p` for every other person; group: `h` (+ `e` = the thread's root); a stop last. */
    fun rumor(author: String, tags: List<Tag>, at: Long, stop: Boolean = false): Event =
        Enc.withId(Event("", author, at, RUMOR, if (stop) tags + listOf(STOP) else tags, ""))

    /**
     * People: one 28572 per OTHER person (never one to ME), each under its own one-time key, tags `p` then `d` = the
     * alias of K for that account, content the seal (by this DEVICE) encrypted to K, dated now.
     */
    fun people(device: ByteArray, rumor: Event, K: String, others: List<String>, me: String, f: Fixed? = null): List<Event> {
        val seal = EncJson.signedJson(EncMessages.sealFor(device, Enc.withId(rumor), K, f, 0))
        return others.distinct().filter { it != me }.mapIndexed { i, a ->
            val once = f?.oneTime ?: Keys.generateSecret()
            Enc.signWith(once, KIND, f?.at ?: Enc.now(), listOf(listOf("p", a), listOf("d", EncKeys.alias(K, a))),
                Nip44.encrypt(seal, Enc.conv(once, K), f.nonceOf(100 + i)), f?.aux)
        }
    }

    /** Group: one 28572 by my account (unsigned: the signer signs it), tags `h` then `d` = K, content the seal JSON. */
    fun group(device: ByteArray, rumor: Event, K: String, group: String, f: Fixed? = null): EventTemplate =
        EventTemplate(KIND, EncJson.signedJson(EncMessages.sealFor(device, Enc.withId(rumor), K, f, 0)), listOf(listOf("h", group), listOf("d", K)), f?.at ?: Enc.now())

    /**
     * What a typing event says once read: who ([from]), when ([at], the rumor's), whether it is a stop, and where: a
     * group [h] (and a thread [root]) or the other people of a people conversation ([peers]: the author and the rumor's
     * `p`, me left out, sorted). The web's `TypingSeen`.
     */
    data class Seen(val from: String, val at: Long, val stop: Boolean, val h: String? = null, val root: String? = null, val peers: List<String>? = null)

    private fun says(rumor: Event, me: String, now: Double): Boolean =
        rumor.kind == RUMOR && rumor.pubkey != me && abs(rumor.createdAt - now) <= SKEW

    private fun isStop(r: Event): Boolean = r.tags.any { it.size >= 2 && it[0] == "status" && it[1] == "stop" }

    /**
     * A people 28572 with K_SECRET (the key its alias names, held already: never an envelope fetched for it), accepted as
     * a message is (KEY_PEOPLE, the seal's signer a device of the author: [EncMessages.acceptPeopleMessage] OK, a wait is
     * a drop) plus the 10 s rule; anything else: null, dropped without a trace.
     */
    fun readPeople(outer: Event, kSecret: String, keyPeople: String, devices: (String) -> Devices, me: String, now: Double): Seen? {
        val o = try { EncMessages.openPeopleMessage(kSecret, outer, KIND) } catch (e: Exception) { return null }
        if (!says(o.rumor, me, now)) return null
        if (EncMessages.acceptPeopleMessage(outer, o.seal, o.rumor, keyPeople, devices(o.rumor.pubkey)) != Verdict.OK) return null
        val ps = Enc.values(o.rumor, "p")
        if (me !in ps) return null
        val peers = (listOf(o.rumor.pubkey) + ps).distinct().filter { it != me }.sorted()
        return Seen(o.rumor.pubkey, o.rumor.createdAt, isStop(o.rumor), peers = peers)
    }

    /** A group 28572 of GROUP with K_SECRET: the outer event is the author's, the rumor's `h` the group's ([EncMessages.acceptGroupMessage] OK). */
    fun readGroup(outer: Event, kSecret: String, group: String, devices: (String) -> Devices, me: String, now: Double): Seen? {
        val o = try { EncMessages.openGroupMessage(kSecret, outer, KIND) } catch (e: Exception) { return null }
        if (!says(o.rumor, me, now)) return null
        if (EncMessages.acceptGroupMessage(outer, o.seal, o.rumor, group, devices(o.rumor.pubkey)) != Verdict.OK) return null
        return Seen(o.rumor.pubkey, o.rumor.createdAt, isStop(o.rumor), h = group, root = Enc.one(o.rumor, "e"))
    }
}
