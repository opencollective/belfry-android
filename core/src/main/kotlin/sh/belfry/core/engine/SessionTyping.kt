package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncKeys
import sh.belfry.core.enc.EncTyping
import sh.belfry.core.model.World
import sh.belfry.core.model.isArchived
import sh.belfry.core.net.Relay
import sh.belfry.core.net.RelayException
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Signer
import sh.belfry.core.outbox.Target
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingBoard
import sh.belfry.core.typing.TypingPlace
import sh.belfry.core.typing.TypingSender
import sh.belfry.core.typing.TypingState

/**
 * A session's typing indicators (docs/typing.md): who types in the places I have open, and my
 * own typing events, best effort (never the outbox, never retried, the signer gets 3 s). The
 * groups relay is asked for kind 20100 in the groups on screen ([watch]); the community relay for
 * the 21059 wraps to me (always, for the conversations list). Encrypted conversations (format 3; typing.md §7 @a7f508c):
 * kind 28572 with a key this device already holds, `#p` = me on the community relay (with the wraps) and `#h` for the
 * private groups on screen; never a key made, an envelope fetched or a list read for typing.
 */
internal class SessionTyping(
    private val scope: CoroutineScope,
    private val me: String,
    private val signer: Signer,
    /** Seconds (event times, `since`). */
    private val clock: () -> Long,
    /** Seconds with fractions (who shows until when). */
    private val nowS: () -> Double,
    private val relay: (Target) -> Relay?,
    private val world: () -> World,
    /** False in guest mode (reading guests have no name), the demo, or after stop. */
    private val canSend: () -> Boolean,
    /** A sealed conversation (sealed.md): no typing events in it, sent or shown (the lead, 0.7.6). */
    private val isSealed: (String) -> Boolean = { false },
    /** A people conversation written in format 3 here (`Session.encryptedHere`): its typing is a 28572 (§7), never a 21059. */
    private val encDm: (String) -> Boolean = { false },
    /** Format 3 on this device (null: the demo, a guest, no device key): no encrypted typing then. */
    private val enc3: () -> Enc3? = { null },
    private val enc3Groups: () -> Enc3Groups? = { null },
    /** Brings [world] up to the log as it is now: asked right before an event goes. */
    private val upToDate: () -> Unit = {},
    /** A group's settings were read on the connection its events leave on now ([GroupsHere]). */
    private val groupRead: suspend (String) -> Boolean = { true },
    /** None of a group's settings came in that aren't kept yet. */
    private val groupSettled: (String) -> Boolean = { true },
) {
    private val board = TypingBoard(me)
    private val sender = TypingSender()
    private val _state = MutableStateFlow(TypingState())
    val state: StateFlow<TypingState> = _state

    /** The device's "Show others when I'm typing" (on by default). */
    @Volatile var enabled: Boolean = true

    private val watched = HashMap<String, Int>()
    private val pausedUntil = HashMap<Target, Long>()
    private var expiry: Job? = null

    // ---- subscriptions ----

    /** The groups relay sends typing events of [group] while at least one screen watches it. */
    fun watch(group: String): AutoCloseable {
        synchronized(watched) { watched[group] = (watched[group] ?: 0) + 1 }
        resubscribeGroups()
        return AutoCloseable {
            synchronized(watched) { val n = (watched[group] ?: 1) - 1; if (n <= 0) watched.remove(group) else watched[group] = n }
            resubscribeGroups()
        }
    }

    private fun resubscribeGroups() {
        val r = relay(Target.GROUPS) ?: return
        val (closed, clear) = synchronized(watched) { watched.keys.sorted() }.partition { private(it) }
        // MSG-43: a private group's typing is never a 20100; a 28572 by `#h` only with format 3 here (§7)
        val enc = if (enc3Groups() != null) closed else emptyList()
        val filters = buildList<JsonObject> {
            if (clear.isNotEmpty()) add(filter(Typing.KIND, "#h", clear))
            if (enc.isNotEmpty()) add(filter(EncTyping.KIND, "#h", enc))
        }
        if (filters.isEmpty()) { r.unsubscribe(SUB_GROUPS); return }
        r.subscribe(SUB_GROUPS, filters)
    }

    /** The community relay sends the typing wraps for me, and with format 3 the 28572s to me (called once the session starts). */
    fun start() {
        val filters = buildList<JsonObject> {
            add(filter(Typing.WRAP_KIND, "#p", listOf(me)))
            if (enc3() != null) add(filter(EncTyping.KIND, "#p", listOf(me)))
        }
        relay(Target.MAIN)?.subscribe(SUB_DMS, filters)
        resubscribeGroups()
    }

    private fun filter(kind: Int, tag: String, values: List<String>): JsonObject = buildJsonObject {
        put("kinds", buildJsonArray { add(JsonPrimitive(kind)) })
        put(tag, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
        put("since", clock() - Typing.SINCE_S)
    }

    // ---- reading ----

    /** An event from a relay: true when it was a typing event (handled here, never stored). */
    fun offer(e: Event): Boolean = when (e.kind) {
        Typing.KIND -> { onGroupEvent(e); true }
        Typing.WRAP_KIND -> { onWrap(e); true }
        EncTyping.KIND -> { onEncrypted(e); true }
        else -> false
    }

    /**
     * A 28572 (typing.md §7): opened only with a key held here (a people key by its alias, a group key by K for exactly
     * that group), accepted as a message would be, the 10 s rule; anything else dropped without a trace (never kept,
     * never an envelope asked for).
     */
    private fun onEncrypted(e: Event) {
        if (!Typing.fresh(e.createdAt, nowS())) return // replays cost nothing
        val h = Enc.one(e, "h")
        if (h == null && Enc.one(e, "p") != me) return
        val d = Enc.one(e, "d")?.takeIf { Enc.isKey(it) } ?: return
        scope.launch(Dispatchers.Default) {
            try {
                val place = if (h != null) {
                    val g = enc3Groups() ?: return@launch
                    if (!private(h)) return@launch
                    val k = g.heldKey(h, d) ?: return@launch
                    val seen = EncTyping.readGroup(e, k.secret, h, g.e3::devices, me, nowS()) ?: return@launch
                    seen to TypingPlace(group = h, root = seen.root)
                } else {
                    val e3 = enc3() ?: return@launch
                    val k = e3.keyByAlias(d)?.takeIf { !it.group } ?: return@launch
                    val keyPeople = EncKeys.peopleId(k.people.ifEmpty { listOf(me) })
                    val seen = EncTyping.readPeople(e, k.secret, keyPeople, e3::devices, me, nowS()) ?: return@launch
                    // the conversation of the author and the rumor's p (as for kind 14); none in Notes to myself
                    val conv = sh.belfry.core.mail.MailThreads.nostrConv(seen.from, seen.peers.orEmpty(), me)
                    if (Typing.recipients(conv, me).isEmpty()) return@launch
                    seen to TypingPlace.dm(conv)
                }
                val (seen, where) = place
                if (board.apply(where, seen.from, seen.at, seen.stop, nowS())) changed()
            } catch (x: kotlinx.coroutines.CancellationException) {
                throw x
            } catch (x: Exception) { /* dropped */ }
        }
    }

    private fun onGroupEvent(e: Event) {
        if (e.pubkey == me) return // any device of mine
        val place = Typing.placeOfGroupEvent(e) ?: return
        val w = world()
        val g = w.group(place.group!!) ?: return // a group I don't know
        if (private(g.id)) return // MSG-43: nothing in the clear is shown in a private group
        if (e.pubkey in w.readingOnly) return
        if (g.members.isNotEmpty() && g.closed && e.pubkey !in g.members) return
        if (board.apply(place, e.pubkey, e.createdAt, Typing.isStop(e.tags), nowS())) changed()
    }

    private fun onWrap(e: Event) {
        if (!e.hasTag("p", me) || !Typing.fresh(e.createdAt, nowS())) return // replays cost no signer call
        scope.launch(Dispatchers.Default) {
            try {
                val opened = withTimeout(Typing.SIGNER_MS) { GiftWrap.unwrap(e, signer) } ?: return@launch
                val r = opened.rumor
                if (r.pubkey == me) return@launch
                val place = Typing.placeOfRumor(r, me) ?: return@launch
                if (place.conv != null && isSealed(place.conv)) return@launch // old-way typing into a sealed conversation
                if (board.apply(place, r.pubkey, r.createdAt, Typing.isStop(r.tags), nowS())) changed()
            } catch (x: kotlinx.coroutines.CancellationException) {
                if (x is kotlinx.coroutines.TimeoutCancellationException) return@launch
                throw x
            } catch (x: Exception) { /* not for me, or broken */ }
        }
    }

    private fun changed() {
        val now = nowS()
        board.prune(now)
        _state.value = board.snapshot(now)
        val next = board.nextChange(now) ?: return
        synchronized(this) {
            expiry?.cancel()
            expiry = scope.launch(Dispatchers.Default) {
                delay(((next - nowS()).coerceAtLeast(0.0) * 1000).toLong() + 50)
                changed()
            }
        }
    }

    /** The demo and the screenshot tests: [pubkey] types in [place] now. */
    fun show(place: TypingPlace, pubkey: String) {
        if (board.apply(place, pubkey, clock(), stop = false, now = nowS())) changed()
    }

    // ---- writing ----

    /** A keystroke left [text] in the field of [place]; [restored] = a draft put back or an edit (never sent for). */
    fun typed(place: TypingPlace, text: String, restored: Boolean = false) {
        if (!allowed(place)) return
        if (sender.onText(place, text, nowS(), restored, enabled)) send(place, stop = false)
    }

    /** The field was emptied without sending. */
    fun cleared(place: TypingPlace) {
        if (sender.onCleared(place, nowS(), enabled) && allowed(place)) send(place, stop = true)
    }

    /** The message went: no stop needed. */
    fun sent(place: TypingPlace) = sender.onSent(place)

    internal fun allowed(place: TypingPlace): Boolean {
        if (!canSend()) return false
        val g = place.group
        if (g != null && world().isArchived(g)) return false
        if (place.conv != null && Typing.recipients(place.conv, me).isEmpty()) return false // e-mail, Notes to myself
        return way(place) != Way.NONE
    }

    private enum class Way { CLEAR, ENCRYPTED, NONE }

    /**
     * How typing goes in PLACE: a 20100 / 21059 in the clear; a 28572 in a format-3 conversation (§7: a private group with
     * format 3 here, a people conversation written in format 3); none in a private group without format 3 here (MSG-43:
     * never a 20100 there) or a version-1 sealed conversation (sealed.md, the lead, 0.7.6).
     */
    private fun way(place: TypingPlace): Way {
        val g = place.group
        if (g != null) return if (!private(g)) Way.CLEAR else if (enc3Groups() != null) Way.ENCRYPTED else Way.NONE
        val c = place.conv ?: return Way.NONE
        if (encDm(c)) return if (enc3() != null) Way.ENCRYPTED else Way.NONE
        if (isSealed(c)) return Way.NONE
        return Way.CLEAR
    }

    /**
     * MSG-43: everything in a private group is encrypted, so no kind 20100 (`h` in the clear) is sent, asked for or shown
     * there: a group marked Private (NIP-29 `private`, whatever its write format) or one written in format 3.
     */
    private fun private(group: String): Boolean = world().group(group)?.isPrivate == true || isSealed("g:$group")

    private fun send(place: TypingPlace, stop: Boolean) {
        if (way(place) == Way.ENCRYPTED) { sendEncrypted(place, stop); return }
        val target = if (place.isDm) Target.MAIN else Target.GROUPS
        scope.launch(Dispatchers.Default) {
            val now = clock()
            if ((pausedUntil[target] ?: 0) > now) return@launch
            val r = relay(target)?.takeIf { it.isUp } ?: return@launch // best effort: the socket is down
            try {
                val events = withTimeout(Typing.SIGNER_MS) {
                    if (place.isDm) {
                        val to = Typing.recipients(place.conv!!, me)
                        val rumor = Typing.dmRumor(me, to, stop, now)
                        to.map { GiftWrap.wrapEphemeral(rumor, it, signer, now) }
                    } else {
                        listOf(signer.sign(Typing.groupTemplate(place, stop, now)))
                    }
                }
                // the signer took its time, and the world drawn last may be behind the log: nothing in clear where it is private by now
                for (ev in events) r.publish(ev, timeoutMs = PUBLISH_MS, gate = { if (place.group?.let { groupRead(it) } == false) throw RelayException("held: not read yet"); upToDate(); if (way(place) != Way.CLEAR) throw RelayException("held: private now"); if (place.group?.let { groupSettled(it) } == false) throw RelayException("held: not read yet") })
            } catch (x: RelayException) {
                if (x.reason.startsWith("rate-limited")) pausedUntil[target] = clock() + Typing.PAUSE_S
            } catch (x: kotlinx.coroutines.CancellationException) {
                if (x !is kotlinx.coroutines.TimeoutCancellationException) throw x
            } catch (x: Exception) { /* dropped */ }
        }
    }

    /**
     * typing.md §7: the 20100 rumor framed as an 8572 under the key a message would use NOW (held already; none = nothing
     * sent), outer kind 28572 dated now. People: one copy per other person by one-time keys (no signer call). A private
     * group: one event signed by my account (the signer gets 3 s). Best effort as in the clear: never the outbox.
     */
    private fun sendEncrypted(place: TypingPlace, stop: Boolean) {
        val target = if (place.isDm) Target.MAIN else Target.GROUPS
        scope.launch(Dispatchers.Default) {
            val now = clock()
            if ((pausedUntil[target] ?: 0) > now) return@launch
            val r = relay(target)?.takeIf { it.isUp } ?: return@launch
            try {
                val events: List<Event> = if (place.isDm) {
                    val e3 = enc3() ?: return@launch
                    val to = Typing.recipients(place.conv!!, me)
                    val k = e3.typingPeopleKey(to) ?: return@launch
                    val rumor = EncTyping.rumor(me, to.map { listOf("p", it) }, now, stop)
                    EncTyping.people(e3.secret, rumor, k.pub, to, me, sh.belfry.core.enc.Fixed(at = now, sealAt = now))
                } else {
                    val g = enc3Groups() ?: return@launch
                    val h = place.group!!
                    upToDate()
                    val k = g.typingKey(h) ?: return@launch
                    val tags = buildList { add(listOf("h", h)); place.root?.let { add(listOf("e", it)) } }
                    val rumor = EncTyping.rumor(me, tags, now, stop)
                    val tpl = EncTyping.group(g.e3.secret, rumor, k.pub, h, sh.belfry.core.enc.Fixed(at = now, sealAt = now))
                    listOf(withTimeout(Typing.SIGNER_MS) { signer.sign(tpl) })
                }
                // a group's key as it was picked: not once someone was taken out or came in since
                for (ev in events) r.publish(ev, timeoutMs = PUBLISH_MS, gate = {
                    upToDate()
                    if (place.group != null && enc3Groups()?.typingKey(place.group)?.pub != ev.tag("d")) throw RelayException("held: who can read this changed")
                })
            } catch (x: RelayException) {
                if (x.reason.startsWith("rate-limited")) pausedUntil[target] = clock() + Typing.PAUSE_S
            } catch (x: kotlinx.coroutines.CancellationException) {
                if (x !is kotlinx.coroutines.TimeoutCancellationException) throw x
            } catch (x: Exception) { /* dropped */ }
        }
    }

    companion object {
        const val SUB_GROUPS = "typing"
        const val SUB_DMS = "typing-dm"
        const val PUBLISH_MS = 3_000L
    }
}
