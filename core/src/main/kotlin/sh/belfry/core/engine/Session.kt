package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.Random
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.enc.EncRules
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.DmFiles
import sh.belfry.core.dm.DmNewFile
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmCandidate
import sh.belfry.core.dm.DmException
import sh.belfry.core.dm.DmHost
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.dm.Report
import sh.belfry.core.mail.MailPart
import sh.belfry.core.model.memberKeys
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Buttons
import sh.belfry.core.model.MessageButton
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.Draft
import sh.belfry.core.model.Mentions
import sh.belfry.core.model.Message
import sh.belfry.core.model.NewEvent
import sh.belfry.core.model.NewProposal
import sh.belfry.core.model.People
import sh.belfry.core.model.Place
import sh.belfry.core.model.PodAccess
import sh.belfry.core.model.Proposal
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.Share
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.model.GroupLock
import sh.belfry.core.model.GroupPresence
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.lockedGroups
import sh.belfry.core.model.presenceAfter
import sh.belfry.core.model.presenceAskable
import sh.belfry.core.model.presenceCandidates
import sh.belfry.core.model.inviteText
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.everyonePins
import sh.belfry.core.model.eventTagsFor
import sh.belfry.core.model.ComposerDraft
import sh.belfry.core.model.FormDrafts
import sh.belfry.core.model.GuestMode
import sh.belfry.core.model.GuestTopic
import sh.belfry.core.net.GuestSignIn
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.net.Branding
import sh.belfry.core.net.Access
import sh.belfry.core.net.Reopen
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.BelfryApi
import sh.belfry.core.net.boundedTo
import sh.belfry.core.net.Backoff
import sh.belfry.core.net.BunkerSigner
import sh.belfry.core.net.Connections
import sh.belfry.core.net.ChannelGuest
import sh.belfry.core.net.Community
import sh.belfry.core.net.Discovery
import sh.belfry.core.net.Filters
import sh.belfry.core.net.Follows
import sh.belfry.core.net.GuestLink
import sh.belfry.core.net.JoinedAccount
import sh.belfry.core.net.MyAgent
import sh.belfry.core.net.MyAgents
import sh.belfry.core.net.Relay
import sh.belfry.core.net.Revalidated
import sh.belfry.core.net.RelayException
import sh.belfry.core.net.RelayState
import sh.belfry.core.net.SessionInfo
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.SignerTimeout
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import sh.belfry.core.nostr.unixNow
import sh.belfry.core.outbox.Attachment
import sh.belfry.core.outbox.ErrorClass
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Rebase
import sh.belfry.core.outbox.SendOutcome
import sh.belfry.core.outbox.SendProgress
import sh.belfry.core.outbox.SendState
import sh.belfry.core.outbox.SendTrace
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.Store
import sh.belfry.core.read.ReadState
import sh.belfry.core.read.Unread
import java.io.IOException
import java.time.ZoneId

/** Does the groups relay let this key in (SPEC 4)? */
/**
 * REFUSED = the belfry's register confirms I am no member, guest or agent (POST /whois): the
 * full screen. RELAY_REFUSED = only the relay said no (a restart, an AUTH race, a whitelist lag
 * after a role change): a line, the channels on this device stay (the lead's rule, 2026-11-19).
 */
enum class AccessState { UNKNOWN, IN, REFUSED, RELAY_REFUSED }

/**
 * What POST /whois says of my own key, and what that means when the relay refused me: the full
 * "Almost in" screen only for NO_ROLE (no role at all, or 401 / 403); a guest is let into their
 * channels and has "apply to become a member" on Home, so a guest, a member or no answer = the line.
 */
enum class RegisterAnswer {
    NO_ROLE, GUEST, MEMBER, NO_ANSWER;

    companion object {
        fun of(kind: String?): RegisterAnswer = when (kind) {
            null -> NO_ROLE
            "guest" -> GUEST
            "member", "agent" -> MEMBER
            else -> NO_ROLE
        }
        fun fullScreen(a: RegisterAnswer): Boolean = a == NO_ROLE
    }
}

/** Connection and outbox state, for the banner and the settings screen. */
data class Status(
    val online: Boolean = true,
    val groups: RelayState = RelayState.DOWN,
    val main: RelayState = RelayState.DOWN,
    val access: AccessState = AccessState.UNKNOWN,
    /** Outbox items waiting to go out. */
    val queued: Int = 0,
    /** Outbox items refused for good (they wait for Retry or Discard). */
    val failed: Int = 0,
    /** Messages written before this phone was signed out (§16.6): waiting for Try again, and going out now. Private ones that are sealed anew: [DmSnapshot]. */
    val unsent: Int = 0,
    val going: Int = 0,
    /** The remote signer did not answer the last time it was asked. */
    val signerTrouble: Boolean = false,
    /** The demo: everything stays on this device. */
    val localOnly: Boolean = false,
    /** A relay's sign-in came to nothing twice in a row (no answer, no signature): still connecting, whatever its socket says. */
    val signInFailing: Boolean = false,
) {
    /** The groups relay is connected and no sign-in keeps failing (or the demo, which needs none). */
    val connected: Boolean get() = localOnly || (!signInFailing && (groups == RelayState.UP || groups == RelayState.AUTH))

    /** One line for a banner; null when there is nothing to say. */
    val banner: String? get() = when {
        localOnly -> null
        access == AccessState.REFUSED -> "This belfry does not let you in (yet)."
        access == AccessState.RELAY_REFUSED -> "The belfry didn't let this phone in just now · showing what is on this device"
        !online -> if (queued > 0) "Offline · $queued waiting to be sent" else "Offline · showing what is on this device"
        !connected -> if (queued > 0) "Connecting… · $queued waiting to be sent" else "Connecting…"
        signerTrouble -> "Your signer is not answering. Messages wait on this device."
        else -> null
    }
}

/** Someone who came in through a guest link: the channel they joined, and whether they saved their account (e-mail). */
data class GuestInfo(
    val channel: String,
    val saved: Boolean,
    /** A co-host link (an event's) used before saving an e-mail: used again once the e-mail is proven. */
    val coHost: String? = null,
    /**
     * Guest mode (SPEC 19.26): only opened a link so far, no name. They read; nothing is sent
     * until they join with a name, an e-mail and the code mailed to it.
     */
    val reading: Boolean = false,
    /**
     * A member link (roles.py): joining with a name, an e-mail and the code makes them a member
     * with this role. While [reading], the app shows only the member invitation (no channel).
     */
    val member: sh.belfry.core.net.MemberLink? = null,
    /** The member link's token, kept so that "Log in instead" can use it with an account. */
    val invite: String? = null,
    /**
     * They came in through a printed card's guest link (docs/cards.md §3; SPEC 19.74): `group` or
     * `topic`, as the join answer said. Kept for the rule that lets a reading guest post in a topic
     * they reached by a card (SPEC 19.77, `GuestTopic`).
     */
    val card: String? = null,
) {
    /** A member link opened and not joined yet: the app shows the invitation, never the channel behind it. */
    val memberInvite: Boolean get() = member != null && reading
}

/** A photo or file to send with a message. */
class NewAttachment(val name: String, val mime: String, val bytes: ByteArray, val width: Int? = null, val height: Int? = null)

data class PlaceResults(val places: List<Place>, val attribution: String?)

/**
 * A failure of an action, with a fixed message that is safe to show ([message] is never text
 * from the server or from a URL). [code] is the server's error key when there is one
 * (`guest_not_saved`, `agent`, `not_member`, `last_admin`, `taken`, `network`…).
 */
open class ActionException(val code: String, message: String) : Exception(message)

/**
 * Joining from guest mode or saving a guest account did not work (SPEC 19.26). [code]: `invalid`,
 * `name_needed`, `too_many`, `wrong_code`, `expired`, `taken`, `not_guest`, `offline`, `failed`;
 * [moved] (with `taken`): the belfry gave the account with that address the channel.
 */
class GuestJoinException(
    code: String,
    val moved: Boolean = false,
    /** With `taken`: that account's name@domain as the belfry said it (use only through [GuestMode.signInPrefill]). */
    val nip05: String? = null,
    /** With `wrong_code`: tries left, when the belfry said. */
    val triesLeft: Int? = null,
) : ActionException(code, GuestMode.message(code, triesLeft))

/**
 * One signed-in member's connection to their belfry: the event log, the relays and their
 * subscriptions, the outbox, direct messages, and the belfry's HTTP API. The app talks only to
 * this. `localOnly = true` is the demo: no network at all, everything "published" on the device.
 *
 * Lifecycle: construct (loads the log from the store; [world] is valid at once) → [start] →
 * [wake] when the app comes to the foreground → [setOnline] on connectivity changes → [stop].
 * All suspend functions may be called from the main thread: they move work off it themselves.
 */
class Session(
    community: Community,
    val store: Store,
    val signer: Signer,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    val localOnly: Boolean = false,
    private val clock: () -> Long = ::unixNow,
    guest: GuestInfo? = null,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Show the town's default places by their on-brand names (SPEC 19.31): the app's choice; tests and vectors keep the ids. */
    private val placeNames: Boolean = false,
    /**
     * THE ONE SWITCH for reading event applications here: their keys ([AppGroupKeys]) and the hosts' screens. Off (every release until
     * this app can answer there too): such a group is as in 0.29.2, nothing of it is opened, asked for or shown.
     */
    val hostApplications: Boolean = false,
    /** Tests only: [deviceKeyOverride] from the start (a real session's signer has its device key when it is made; format 3 looks then). */
    testDevice: sh.belfry.core.nostr.LocalSigner? = null,
    /** Where this account's secrets are kept, and its slot there. Needed from the start: what is built here already reads them. */
    vault: Vault? = null,
    slot: String = "",
) {
    @Volatile var community: Community = community
        private set

    /** Demo and tests: which agents the belfry runs; null = this device never read it (MSG-110). Nothing in a real session. */
    fun demoAgentsRun(run: sh.belfry.core.model.AgentsRun?) { if (localOnly) community = community.copy(agentsRun = run) }
    /** For lookups someone waits on (New message's NIP-05): 6 s at most. */
    private val quickHttp: OkHttpClient by lazy { http.newBuilder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build() }

    /** My public key (hex). */
    val me: String = signer.pubkey

    /** Which account on this device this is (SPEC 19.24): its id and where its things are kept. Set by [Onboarding]. */
    @Volatile var accountId: String = ""
    val slot: String = slot

    /** Where this account's secrets are kept (null: no encrypted conversations). Real sessions have it when made; set later only by tests. */
    @Volatile internal var keyVault: Vault? = vault
    /** How often the sealed side looks at requests and its own state (tests shorten it). */
    @Volatile internal var sealedPollMs = 120_000L
    @Volatile internal var storeRetryMs = 10_000L

    /** Tests only: a device key when the signer is no bunker (the sealed side needs one). */
    @Volatile internal var deviceKeyOverride: sh.belfry.core.nostr.LocalSigner? = testDevice

    /** This device's own name and kind for sealed conversations (the app sets them: Build.MODEL, phone / tablet). */
    @Volatile var deviceName: String = "Android phone"
    @Volatile var deviceKind: String = "phone"
    /** The Link-a-phone secret this sign-in came from: proves it in the request (§5.2); memory only. */
    @Volatile var linkSecret: String? = null

    private val sealedKeys: SealedKeyStore? by lazy { keyVault?.let { SealedKeyStore(it, Slots.key(SealedKeyStore.V_KEYS, slot), me) } }

    /**
     * Sealed conversations on this device (sealed.md): null in the demo, for a guest, without a
     * bunker session (no device key) or a key store. Started once the community relay authenticated.
     */
    val sealed: sh.belfry.core.sealed.SealedEngine? by lazy {
        val device = (signer as? BunkerSigner)?.device ?: deviceKeyOverride
        val ks = sealedKeys
        if (localOnly || device == null || ks == null || _guest.value != null) null
        else sh.belfry.core.sealed.SealedEngine(
            SessionSealedPorts({ mainRelay }, { t -> signer.sign(t) }, { api().sessions(signer) }, { b -> api().revokeSession(signer, b) }, ks,
                // pins and sealed conversations beside the conversation data (wiped with the account), one value
                { store.get(K_SEALED_STATE) } to { v -> if (!stopped) store.set(K_SEALED_STATE, v) }, // never after sign-out's wipe
                v1Writes = { !v1Stopped() }),
            device, me, clock = clock, guest = false,
        ).also { e ->
            // a note to myself written while I have no chain: the first-device path, now (SPEC 19.66)
            e.makeChain = { withContext(Dispatchers.Default) { sealedStart() } }
        }
    }

    // ---- encrypted conversations, format 3 (SPEC 19.82) -----------------------------------------------

    /** This device's key: the NIP-46 client key (tests: [deviceKeyOverride]). Signs format 3's device events locally. */
    private fun deviceKey(): LocalSigner? = (signer as? BunkerSigner)?.device ?: deviceKeyOverride

    /** Whether every key and encrypted message for me was read whole; set once its stream exists. */
    @Volatile private var peopleRead: (() -> Boolean)? = null

    /** This belfry's `encrypted.format` as this device knows it: device-wide per belfry, outside every account slot. */
    private val encFormat: EncFormatCache by lazy { EncFormatCache(keyVault, community.domain) }

    private val enc3Keys: EncKeyStore? by lazy { keyVault?.let { EncKeyStore(it, Slots.key(EncKeyStore.V_KEYS, slot), me) } }

    /**
     * Format 3 on this device (lists, keys, the device's set-up): null in the demo, for a guest's session (§25:
     * it runs no encryption at all), without a device key, and without a place to keep its keys (then what would be encrypted waits).
     */
    val enc3: Enc3? by lazy {
        val device = deviceKey()
        val kept = enc3Keys
        if (localOnly || device == null || kept == null || _guest.value != null) null
        else Enc3(device, me, object : Enc3Ports {
            override fun belfryKey(): String? = community.belfryPubkey
            override fun groupsKey(): String? = community.groupsKey ?: groupsKey
            override fun connection(): Int? = mainRelay?.takeIf { it.isUp }?.socketsMade
            override suspend fun query(filter: JsonObject, pageMs: Long): sh.belfry.core.sealed.SealedEngine.Answer? {
                val r = mainRelay ?: return null
                return Paging.all { f -> r.queryKnown(listOf(f), pageMs) }(filter).takeIf { it.complete || it.events.isNotEmpty() }
            }
            override fun addEvents(events: List<Event>) = addToLog(events)
            override suspend fun chatSessions(): Int? = try { api().sessions(signer).count { it.chat } } catch (e: Exception) { null }
            override suspend fun enqueueByDevice(kind: Int, tags: List<Tag>, content: String) { this@Session.enqueueByDevice(kind, tags, content) }
            override fun resubscribe() { mainRelay?.let { r -> if (r.isUp) subscribeLive(Target.MAIN, r) } }
            override fun later(block: suspend () -> Unit) = launchSafely(block)
            override fun nowMs(): Long = System.currentTimeMillis()
            override fun keptEnvelopes(): List<Event> = synchronized(logLock) { log.filter { it.kind == sh.belfry.core.enc.Enc.KEY } }
            override fun runningMs(): Long = System.nanoTime() / 1_000_000
            override fun after(ms: Long, block: suspend () -> Unit) = launchSafely { delay(ms); block() }
        }, kept)
    }

    /** A member's phone whose kept keys (and "once encrypted") aren't known: no place to keep them, or what is there can't be read. Tries to read it again (and to write what waits) first. */
    private fun pastUnknown(): Boolean = !localOnly && _guest.value == null && deviceKey() != null && enc3.let { it == null || (!it.storeRead && !it.storeReady()) }

    private val noEnc3 = MutableStateFlow(Enc3State())
    /** This device's format-3 set-up for the screens (the Messages line); nothing to say in the demo or for a guest. */
    val enc3State: StateFlow<Enc3State> get() = enc3?.state ?: noEnc3

    /** Tests and screenshots only (SPEC 19.84): the set-up state a session without format 3 shows (the 21st device line). */
    fun demoEnc3State(st: Enc3State) { noEnc3.value = st }

    /** Tests and screenshots only (SPEC 19.84): a made-up format-3 view ([DemoEnc3View]); the demo itself stays format 1. */
    @Volatile var demoEnc3View: Enc3View? = null

    private val realEnc3View: Enc3View? by lazy { enc3?.let { e -> RealEnc3View(e, { encFormat.state().format == 3 }, { sessions() }, { enc3Groups }, { privateNow(it) }, { keptSessions() }) } }

    /** What the format-3 conversation screens read (SPEC 19.84): the lock, Who can read this; null in the demo and for a guest. */
    val enc3View: Enc3View? get() = demoEnc3View ?: realEnc3View

    /** "Try again" on the set-up line: my list read again. */
    suspend fun enc3TryAgain() = withContext(Dispatchers.Default) { enc3?.tryAgain(); Unit }

    // ---- format 3, part 5 (SPEC 19.85): a new device, the card on my other devices, the removed device --------------

    /** Part 5 on this device (null wherever [enc3] is: the demo, a guest's session, no device key). */
    val enc3Devices: Enc3Devices? by lazy {
        val e = enc3 ?: return@lazy null
        Enc3Devices(e, object : Enc3DevicePorts {
            override suspend fun sessions(): List<SessionInfo>? = try { api().sessions(signer) } catch (x: Exception) { null }
            override suspend fun revoke(device: String, bunker: String?, by: String) {
                guard()
                if (!call { it.revokeDevice(signer, bunker, device, by) }) throw ActionException("not_yet", sh.belfry.core.enc.EncDeviceText.NOT_YET)
            }
            override suspend fun agentReads(agent: String, reads: Boolean) {
                guard()
                if (!call { it.agentReads(signer, agent, reads) }) throw ActionException("not_yet", sh.belfry.core.enc.EncDeviceText.NOT_YET)
            }
            override suspend fun enqueueSigned(e: Event) { this@Session.enqueueSigned(Target.MAIN, e) }
            override suspend fun removedAnswer(): sh.belfry.core.enc.RemovedAnswer? =
                if (!_status.value.online) null else try { api().sessionsRemoved(e.device) } catch (x: Exception) { null }
            override fun v1Secrets(): Map<String, String> = sealed?.keys?.toMap() ?: emptyMap()
            override fun takeV1(secrets: Map<String, String>) { sealed?.takeV1Secrets(secrets) }
            override fun missing(): Int = dm.snapshot.value.let { it.unreadableCount + it.lockedCount } +
                privateSubscribed.sumOf { enc3Groups?.waiting(it)?.second ?: 0 }
            override fun since3(): Long = encFormat.state().since3
            override fun takeAside(): Set<String> = enc3Groups?.takeAside() ?: emptySet()
            override suspend fun inGroups(groups: Set<String>): Map<String, sh.belfry.core.enc.InGroup> = enc3Groups?.inGroups(groups) ?: super.inGroups(groups)
            override fun later(block: suspend () -> Unit) = launchSafely(block)
        })
    }

    // ---- format 3, part 7 (SPEC 19.88): private groups ------------------------------------------------------

    /** Private groups on this device (null wherever [enc3] is: the demo, a guest's session, no device key). */
    val enc3Groups: Enc3Groups? by lazy {
        val e = enc3 ?: return@lazy null
        Enc3Groups(e, object : Enc3GroupPorts {
            override fun groupsKey(): String? = community.groupsKey ?: groupsKey
            override fun belfryKey(): String? = community.belfryPubkey
            override fun connection(): Int? = groupsRelay?.takeIf { it.isUp }?.socketsMade
            override suspend fun query(filter: JsonObject, pageMs: Long): sh.belfry.core.sealed.SealedEngine.Answer? {
                val r = groupsRelay ?: return null
                return Paging.all { f -> r.queryKnown(listOf(f), pageMs) }(filter).takeIf { it.complete || it.events.isNotEmpty() }
            }
            override fun addEvents(events: List<Event>) = addToLog(events)
            override fun asking(): Long = relayCopies.asking()
            override fun answered(events: List<Event>, asked: Long) = addToLog(events, asked)
            override fun membersOpen(h: String): Boolean = groupsRelayKey?.let { relayCopies.membersOpen(h, it) || listsComing.open(h, it) } == true
            override suspend fun membersKept(h: String) { groupsRelayKey?.let { listsComing.wait(h, it, GroupsHere.WAIT_MS) } }
            override fun privateMeta(h: String): Boolean = _world.value.group(h)?.isPrivate == true
            override fun members(h: String): Set<String>? = _world.value.group(h)?.members
            override fun relayKey(): String? = groupsRelayKey
            override fun relayMembers(h: String): Pair<Long, Set<String>>? = _world.value.relayMembers(h)
            override fun relayMembersNow(h: String): Pair<Long, Set<String>>? = groupsNow().relayMembers(h)
            override fun keptEnvelopes(h: String): List<Event> = synchronized(logLock) { log.filter { it.kind == sh.belfry.core.enc.Enc.KEY && it.sig.isNotEmpty() && it.tag("h") == h } }
            override fun hostsOf(thread: String): String? = appGroups.let { all -> all[thread]?.let { t -> all.entries.firstOrNull { (_, g) -> g.kind == sh.belfry.core.model.AppGroup.Kind.HOSTS && g.d == t.d }?.key } }
            override fun readsApplications(): Boolean = hostApplications
            override fun isApplicant(thread: String): Boolean = appGroups[thread]?.applicant == me
            override fun isGuest(account: String): Boolean = _world.value.isGuest(account)
            override fun opened(rumors: List<Event>) = addToLog(rumors)
            override fun later(block: suspend () -> Unit) = launchSafely(block)
            override fun nowMs(): Long = System.currentTimeMillis()
        })
    }

    /**
     * SPEC 19.88 (the web's `groupWriteMode` → `privateNow`): GROUP_ID is a private group in format 3 here (encrypted,
     * or held until it can be): no events, meetings, proposals or tickets made from it, no typing, a guest can't post.
     * Tests set [demoEnc3View] (its `groupPrivate`).
     */
    fun privateNow(groupId: String): Boolean {
        demoEnc3View?.let { return it.groupPrivate(groupId) }
        if (localOnly) return false
        val w0 = _world.value
        val g = w0.group(groupId)
        // shown private (trusted or not): the screens' gates stay on; the table gets only trusted metadata (SPEC 19.94)
        val privateMeta = g?.isPrivate == true // the word alone: whatever its id looks like, closed or not
        val trusted = w0.groupMetaTrusted
        val ever = enc3?.everEncrypted(Enc3.groupConv(groupId)) == true
        val f = sh.belfry.core.enc.EncWrites.Facts(localOnly, _guest.value != null, encWriteFormat())
        val w = sh.belfry.core.enc.GroupTrust.write(f, ever, trusted, privateMeta, g != null, false)
        return w is sh.belfry.core.enc.EncWrite.V3 || (w is sh.belfry.core.enc.EncWrite.Hold && privateMeta)
    }

    /**
     * SPEC 19.87 + 19.88 (the lead: the preview picture always follows the message): how a link preview's picture is
     * stored for a message of GROUP_ID: encrypted like that group's files whenever its messages are written format 3.
     */
    fun previewModeForGroup(groupId: String): sh.belfry.core.preview.PreviewMode =
        LinkPreviewService.modeForGroup(_world.value, groupId, groupFilesEncrypted = privateNow(groupId))

    /** §26: creating events, meetings, proposals and tickets is not offered in a private group yet. */
    internal fun refuseExtras(groupId: String) {
        if (privateNow(groupId)) throw ActionException("private", sh.belfry.core.model.GroupEncText.NO_EXTRAS)
    }

    /** A push names a private group's outer 8572: the message it carried, once opened here. */
    fun messageIdFor(id: String): String = enc3Groups?.rumorFor(id) ?: id

    private val demoEnc3 = MutableStateFlow(sh.belfry.core.enc.Enc3DeviceState())
    private val noRemoved = MutableStateFlow<sh.belfry.core.enc.RemovedHere?>(null)

    /** What the screens show of part 5 (the demo: what a test set with [demoEnc3Device]). */
    val enc3Device: StateFlow<sh.belfry.core.enc.Enc3DeviceState> get() = enc3Devices?.state ?: demoEnc3

    /** §16.6 + §26: this device was removed by another of mine (both conditions met); the app wipes this account. */
    val enc3Removed: StateFlow<sh.belfry.core.enc.RemovedHere?> get() = enc3Devices?.removed ?: noRemoved

    /** Tests and screenshots only: the demo's part-5 state (the demo stays format 1: there is no runtime). */
    fun demoEnc3Device(st: sh.belfry.core.enc.Enc3DeviceState) { if (localOnly) demoEnc3.value = st }

    /** The demo's "removed" answer (tests: the wipe and its screen). */
    fun demoEnc3Removed(r: sh.belfry.core.enc.RemovedHere?) { if (localOnly) noRemoved.value = r }

    /** The demo's conversations shown as encrypted here (tests). */
    @Volatile var demoEncConvs: Set<String> = emptySet()

    /** Demo counters for the behaviour tests: Share and Remove reached the session this often. */
    @Volatile var demoShares = 0
        private set
    @Volatile var demoRemovals = 0
        private set
    @Volatile var demoAsks = 0
        private set

    /** CONV (a people conversation) was seen encrypted here: the earlier-messages line may stand above its history. */
    fun encConvHere(conv: String): Boolean = enc3?.everEncrypted(conv) == true || (localOnly && conv in demoEncConvs)

    /** "Ask for them" (§7.3): an 8574 signed by this device; again only after 24 h or a new device of mine. */
    suspend fun enc3Ask() {
        // the demo's state changes on the caller's thread (a screen's): tests resume composition where it was written
        if (localOnly) { demoAsks++; demoEnc3.value = demoEnc3.value.copy(askedAt = now()); return }
        withContext(Dispatchers.Default) { guard(); enc3Devices?.ask() }
    }

    /** Share earlier messages with the card's device (§7.5): key packs, then the answer. PROGRESS: packs queued of all. */
    suspend fun enc3Share(card: sh.belfry.core.enc.DeviceCard, progress: (Int, Int) -> Unit = { _, _ -> }) {
        if (localOnly) {
            demoShares++
            for (i in 1..3) { kotlinx.coroutines.delay(150); progress(i, 3) }
            val st = demoEnc3.value
            demoEnc3.value = st.copy(cards = st.cards.filter { it.device != card.device }, notices = st.notices + sh.belfry.core.enc.EncDeviceText.shared(card.name))
            return
        }
        withContext(Dispatchers.Default) {
            guard()
            (enc3Devices ?: throw ActionException("not_set_up", sh.belfry.core.enc.EncDeviceText.FAILED)).share(card, progress)
        }
    }

    /** Remove the card's device (§7.6), after the person confirmed: its session revoked (by = this device), then the answer. */
    suspend fun enc3Remove(card: sh.belfry.core.enc.DeviceCard) {
        if (localOnly) {
            demoRemovals++
            if (card.reader) demoAgentReads += card.device to false else demoRevoked += card.device
            val st = demoEnc3.value
            val said = if (card.reader) sh.belfry.core.enc.EncDeviceText.agentOff(card.name ?: sh.belfry.core.enc.EncDeviceText.AGENT) else sh.belfry.core.enc.EncDeviceText.removed(card.name)
            demoEnc3.value = st.copy(cards = st.cards.filter { it.device != card.device }, notices = st.notices + said)
            return
        }
        withContext(Dispatchers.Default) { (enc3Devices ?: throw ActionException("not_set_up", sh.belfry.core.enc.EncDeviceText.FAILED)).remove(card) }
    }

    /** Remove on the first screen (§18.3). */
    suspend fun enc3RemoveFirst(row: sh.belfry.core.enc.FirstRow) {
        if (localOnly) {
            demoRemovals++
            demoEnc3.value = demoEnc3.value.let { it.copy(firstScreen = it.firstScreen.filter { r -> r.device != row.device }) }
            return
        }
        withContext(Dispatchers.Default) { (enc3Devices ?: throw ActionException("not_set_up", sh.belfry.core.enc.EncDeviceText.FAILED)).removeFirst(row) }
    }

    // ---- format 3, part 6 (SPEC 19.86): Me › Devices, my agent's access, the reader card ------------------------

    /** Demo records for the behaviour tests: who was revoked (by this device), and each access call (agent, reads). */
    val demoRevoked: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
    val demoAgentReads: MutableList<Pair<String, Boolean>> = java.util.Collections.synchronizedList(ArrayList())

    /**
     * The trash icon on another device of my list (revoked, `by` = this device's key) or on my agent (its access off), after
     * the person confirmed. Never this device. The demo changes its made-up list at once (the belfry's new list).
     */
    suspend fun enc3RemoveListed(key: String, reader: Boolean) {
        if (localOnly) {
            val st = demoEnc3.value
            if (key == st.here) throw ActionException("this_device", sh.belfry.core.enc.EncDeviceText.FAILED)
            demoRemovals++
            if (reader) demoAgentReads += key to false else demoRevoked += key
            demoEnc3.value = st.copy(devices = st.devices - key, readers = st.readers - key, cards = st.cards.filter { it.device != key })
            return
        }
        withContext(Dispatchers.Default) { guard(); (enc3Devices ?: throw ActionException("not_set_up", sh.belfry.core.enc.EncDeviceText.FAILED)).removeListed(key, reader) }
    }

    /**
     * My agent's access (§11): `POST /agents {pubkey, reads}` by me, its owner. On or off is read from my list afterwards
     * ([sh.belfry.core.enc.Enc3DeviceState.readers]), never kept from this call. The demo records the call and leaves its
     * list as it was (a test plays the belfry's new list).
     */
    suspend fun enc3AgentReads(agent: String, reads: Boolean) {
        if (localOnly) { demoAgentReads += agent to reads; return }
        withContext(Dispatchers.Default) {
            guard()
            val d = enc3Devices
            if (d != null) d.agentReads(agent, reads)
            else if (!call { it.agentReads(signer, agent, reads) }) throw ActionException("not_yet", sh.belfry.core.enc.EncDeviceText.NOT_YET)
        }
    }

    /** OK on my agent's card (§17.9): answered for every device; access stays on. CARD's name is the agent's. */
    suspend fun enc3ReaderOk(card: sh.belfry.core.enc.DeviceCard) {
        if (localOnly) {
            val st = demoEnc3.value
            demoEnc3.value = st.copy(cards = st.cards.filter { it.device != card.device }, notices = st.notices + sh.belfry.core.enc.EncDeviceText.readerOk(card.name ?: sh.belfry.core.enc.EncDeviceText.AGENT))
            return
        }
        withContext(Dispatchers.Default) { guard(); (enc3Devices ?: throw ActionException("not_set_up", sh.belfry.core.enc.EncDeviceText.FAILED)).readerOk(card) }
    }

    fun enc3NoticeSeen(text: String) {
        if (localOnly) demoEnc3.value = demoEnc3.value.let { it.copy(notices = it.notices - text) } else enc3Devices?.noticeSeen(text)
    }

    fun enc3LostOk() { if (localOnly) demoEnc3.value = demoEnc3.value.copy(lostOk = true) else enc3Devices?.lostOk() }

    fun enc3FirstScreenOk() { if (localOnly) demoEnc3.value = demoEnc3.value.copy(firstScreen = emptyList()) else enc3Devices?.firstScreenOk() }

    /** My devices' names again (the cards, the earlier line, the first screen). */
    suspend fun enc3Names() = withContext(Dispatchers.Default) { enc3Devices?.readNames(); Unit }

    @Volatile private var removedLookMs = 0L

    /** §16.6: asked of the belfry when the app starts, comes to the front, every 5 minutes, and when a relay refuses me. */
    private fun lookRemoved(force: Boolean = false) {
        val d = enc3Devices ?: return
        removedLookMs = System.currentTimeMillis()
        launchSafely { d.checkRemoved(force) }
    }

    /** The format a write uses now ([sh.belfry.core.enc.EncFormatState.writeFormat]); in the demo 1. */
    fun encWriteFormat(): Int? = if (localOnly) 1 else encFormat.state().let { st ->
        // a kept 1 counts only once a read of THIS run confirmed it (the belfry may have switched): until then the message
        // waits, shown at once, and goes right after the read (the lead, 2026-12-22); a kept 3 needs no read
        if (st.format != 3 && !formatReadThisRun) null else st.writeFormat(clock())
    }

    private suspend fun encFacts(readIfStale: Boolean): sh.belfry.core.enc.EncWrites.Facts {
        val st = encFormat.state()
        // not confirmed by a read of this run (never read here, or a kept 1): no wait (the write is held, its clock shows)
        // and a read now; it goes after the read ([encRead]). A failing read leaves it held with its Why?, tried again.
        if (readIfStale && !localOnly && st.format != 3 && !formatReadThisRun) readSoon()
        else if (readIfStale && !localOnly && st.wantsRead(clock())) withTimeoutOrNull(3_000) { readBelfryJson() }
        return sh.belfry.core.enc.EncWrites.Facts(localOnly, _guest.value != null, encWriteFormat())
    }

    /**
     * What a write in the people conversation or e-mail thread CONV (`n:` / `m:`) does now (SPEC 19.82): the table
     * ([sh.belfry.core.enc.EncWrites.people]); a format that matters and is stale is read again first (3 s), still
     * unknown = held; V3 only once the lists are checked ([Enc3.peopleReady], which carries the plan).
     */
    suspend fun encWriteDm(conv: String): sh.belfry.core.enc.EncWrite = withContext(Dispatchers.Default) {
        val e = enc3
        if (e != null && !e.storeRead) e.storeReady() // what was kept is read first: "once encrypted" below comes from it
        // e-mail out (SPEC 19.83; §10): the belfry key is the one other person of that message (service: its own device)
        val mail = conv.startsWith("m:")
        val peers = if (mail) listOfNotNull(community.belfryPubkey) else sh.belfry.core.mail.MailThreads.peers(conv)
        val w0 = _world.value
        val taken = peers.filterTo(LinkedHashSet()) { it != me && w0.isGuest(it) }
        val guestIn = taken.isNotEmpty()
        val ever = e?.everEncrypted(conv) == true
        var w = sh.belfry.core.enc.EncWrites.people(conv, encFacts(false), ever, guestIn)
        if (w is sh.belfry.core.enc.EncWrite.Hold && w.reason == sh.belfry.core.enc.HoldReason.FORMAT) w = sh.belfry.core.enc.EncWrites.people(conv, encFacts(true), ever, guestIn)
        // §25: unencrypted because somebody is taken for a guest, only on the belfry's word of the last minute. What the relay has to
        // say first (it can take seconds) is asked before that word, not after it
        var never: Boolean? = null
        if (w is sh.belfry.core.enc.EncWrite.Clear) {
            if (e != null && !pastUnknown()) never = e.neverEncrypted(conv)
            val meGuest = _guest.value != null
            if (meGuest) taken.add(me)
            val roles = rolesNow(taken)
            w = when {
                roles == null || (meGuest && roles[me] != "guest") -> sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.FORMAT) // no answer; or I am a member now: the account opens anew
                else -> sh.belfry.core.enc.EncWrites.people(conv, encFacts(false), ever, taken.any { it != me && roles[it] == "guest" })
            }
        }
        if (w is sh.belfry.core.enc.EncWrite.V3) w = when {
            mail && peers.isEmpty() -> sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.NO_LIST) // no belfry key known yet
            else -> e?.peopleReady(if (mail) Enc3.peopleConv(peers, me) else conv, peers + me) ?: sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.NOT_LISTED)
        }
        // §17.2 / §25: unencrypted (a guest in it, or over 100 devices) only when it was never encrypted, from a complete
        // read, never from this device's memory alone (a new device has none); else held with the reason
        if (w is sh.belfry.core.enc.EncWrite.Clear && pastUnknown()) w = sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.STORE)
        if (w is sh.belfry.core.enc.EncWrite.Clear && e != null && !(never ?: e.neverEncrypted(conv)))
            w = sh.belfry.core.enc.EncWrite.Hold(if (guestIn) sh.belfry.core.enc.HoldReason.GUEST else sh.belfry.core.enc.HoldReason.TOO_MANY)
        if (w is sh.belfry.core.enc.EncWrite.Hold && w.reason == sh.belfry.core.enc.HoldReason.NO_LIST) listsRetrySoon()
        w
    }

    /** What the register said of somebody, and when, by both clocks (one stands still while the phone sleeps, the other can be set). */
    private class RoleSaid(val role: String?, val wallMs: Long, val runMs: Long)
    private val rolesSaid = java.util.concurrent.ConcurrentHashMap<String, RoleSaid>()
    private val rolesLock = Mutex()
    @Volatile internal var roleFreshMs = 60_000L

    /**
     * §25: what KEYS (people of this community taken for guests) are, by the belfry's `/whois` of the last minute; one the answer
     * leaves out is missing here: no guest. Null: no answer, and then nobody is a guest by what the join events or an older
     * answer said.
     */
    private suspend fun rolesNow(keys: Set<String>): Map<String, String>? = rolesLock.withLock {
        fun fresh(k: String) = rolesSaid[k]?.let { System.currentTimeMillis() - it.wallMs in 0 until roleFreshMs && Relay.nowMs() - it.runMs in 0 until roleFreshMs } == true
        val ask = keys.filterNot(::fresh)
        if (ask.isNotEmpty()) withTimeoutOrNull(10_000) { askRegister(ask) } ?: return@withLock null
        keys.mapNotNull { k -> rolesSaid[k]?.role?.let { k to it } }.toMap()
    }

    /**
     * §25, where it leaves the phone: ITEM is an unencrypted copy of a private message on a format-3 belfry (decided a while ago,
     * or by an earlier version). Decided again now. Nothing of the message has left yet: it waits, or is made encrypted
     * instead, from my own copy. Some copy has left: it finishes the old way and says "Not encrypted" for good; it is never
     * made again. An e-mail or an outside message never comes here. Null: it may go.
     */
    private suspend fun plainGate(item: OutboxItem): SendOutcome? {
        val rid = item.dm ?: return null
        val wrap = item.signed ?: return null
        if (localOnly || wrap.kind != 1059 || encWriteFormat() == 1 || sh.belfry.core.sealed.Sealing.isSealed(wrap)) return null
        val box = store.outbox().filter { it.dm == rid && it.signed?.kind == 1059 }
        // whom a reaction is for is in my own copy, which the signer opens; without it nothing is known, and it waits
        val p = try { dm.plainQueued(rid, box) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: SignerTimeout) { return SendOutcome.Error("timeout: the signer did not answer") } catch (e: Exception) { return SendOutcome.Error("waiting: the signer could not open it") } ?: return null
        // which format the belfry has isn't known (nothing kept that can be read, or a 1 kept from another day): asked, and it waits
        if (encWriteFormat() == null && encFacts(true).format.let { f -> if (f == 1) return null; f == null }) return SendOutcome.Error("waiting: the belfry's settings weren't read yet")
        if (item.isReceipt) return if (encWriteDm(p.conv).let { it is sh.belfry.core.enc.EncWrite.Clear || it is sh.belfry.core.enc.EncWrite.V1 }) null else SendOutcome.Error("invalid: not sent unencrypted") // gone, in silence
        return when (val w = encWriteDm(p.conv)) {
            is sh.belfry.core.enc.EncWrite.Clear, is sh.belfry.core.enc.EncWrite.V1 -> null
            // with the held ones, which say why they wait and are decided again
            is sh.belfry.core.enc.EncWrite.Hold -> if (p.left) null else { dm.encryptInstead(rid, box); countOutbox(); SendOutcome.Error(heldError(w)) }
            is sh.belfry.core.enc.EncWrite.V3 -> if (p.left) { dm.staysPlain(rid); null } else { dm.encryptInstead(rid, box); countOutbox(); SendOutcome.Error("waiting: made encrypted instead") }
        }
    }

    /**
     * The lists read before a send failed or was not complete (MSG-105; the lead, 2026-12-14): held sends are decided
     * again [LISTS_RETRY_MS] later, at most [LISTS_RETRIES] times per connection; then the held tick as before.
     */
    private fun listsRetrySoon() {
        val conn = mainRelay?.socketsMade
        synchronized(listsRetry) {
            if (conn != listsRetryConn) { listsRetryConn = conn; listsRetries = 0 }
            if (listsRetryArmed || listsRetries >= LISTS_RETRIES) return
            listsRetryArmed = true
            listsRetries++
        }
        launchSafely {
            try { delay(LISTS_RETRY_MS) } finally { synchronized(listsRetry) { listsRetryArmed = false } }
            if (dm.hasHeld()) dm.process()
        }
    }
    private val listsRetry = Any()
    private var listsRetryConn: Int? = null
    private var listsRetries = 0
    private var listsRetryArmed = false
    /** How many 2 s retries after a failed lists read were started (tests). */
    internal val listsRetriesStarted: Int get() = synchronized(listsRetry) { listsRetries }

    /** A private conversation is on screen: sockets are asked after 10 s of quiet instead of 25 s. Call the result when it goes. */
    fun privateOnScreen(): () -> Unit = connections.privateOnScreen()

    /**
     * No version-1 key event leaves (8560, 30078 anchors, 8561 … 8564) unless the belfry is KNOWN as format 1 FROM A READ
     * OF THIS RUN: a 1 kept in the vault can be old (a phone last opened before the belfry switched); a kept 3 needs no read.
     */
    internal fun v1Stopped(): Boolean = !localOnly && !(formatReadThisRun && encFormat.state().v1KeysAllowed)
    private val formatReading = java.util.concurrent.atomic.AtomicBoolean(false)
    /** One read of belfry.json at a time, at most every 15 s, in the background (a held write never waits for it). */
    private fun readSoon() {
        if (clock() - belfryJsonAskedAt < 15 || !formatReading.compareAndSet(false, true)) return
        launchSafely { try { readBelfryJson() } finally { formatReading.set(false) } }
    }
    /** belfry.json was read successfully since this session started (a 1 counts for version 1's key events only then). */
    @Volatile private var formatReadThisRun = false

    /** belfry.json was read in this run: its stewards' list is today's, not a copy kept from before. */
    val stewardsRead: Boolean get() = localOnly || formatReadThisRun

    /** One message's events as outbox items: the other people's copies first, mine last ([Outbox.ownLast]), so theirs never wait for mine. */
    private fun queueItems(list: List<DmHost.Queued>): List<OutboxItem> {
        val of = list.associateBy { it.event.id }
        return Outbox.ownLast(list.map { it.event }, me).map { e ->
            val q = of.getValue(e.id)
            inLine(OutboxItem(newLocalId(), Target.MAIN, e.kind, e.content, e.tags, e.createdAt, signed = e, dm = q.dm, encKey = q.key))
        }
    }
    /** A wrapped copy gets its place in line: when it is queued, never its own (random) date. */
    private fun inLine(item: OutboxItem): OutboxItem = if (Outbox.isWrapped(item.kind)) item.copy(queuedAt = clock() * 1000, seq = Outbox.nextSeq()) else item

    private fun afterQueued(items: List<OutboxItem>) {
        // MSG-105: a note's copy is timed from its writing to the relay's OK (Diagnostics)
        for (i in items) if (i.encKey != null) dm.snapshot.value.items.firstOrNull { it.rid == i.dm }?.let { d -> if (sh.belfry.core.model.Notes.isNotes(d.conv, me)) liveDiag.noteQueued(i.localId, d.at) }
        countOutbox()
        requestFlush()
    }

    /** Queues a people 8572 (format 3) of message DM under key KEY: it goes once the key's envelopes are out. */
    internal suspend fun enqueueEnc(event: Event, dm: String, key: String): String = withContext(Dispatchers.Default) {
        guardKept()
        val item = OutboxItem(newLocalId(), Target.MAIN, event.kind, event.content, event.tags, event.createdAt, signed = event, dm = dm, encKey = key)
        store.putOutbox(item)
        // MSG-105: a note's copy is timed from its writing to the relay's OK (Diagnostics)
        this@Session.dm.snapshot.value.items.firstOrNull { it.rid == dm }?.let { d -> if (sh.belfry.core.model.Notes.isNotes(d.conv, me)) liveDiag.noteQueued(item.localId, d.at) }
        countOutbox()
        requestFlush()
        item.localId
    }

    /**
     * Format 3 (SPEC 19.83; §5): an 8572 goes only after its key's envelopes are confirmed out ([Enc3.envelopesFirst]);
     * lost or refused ones are made again and queued first. Null: it may go.
     */
    private fun envelopesFirst(item: OutboxItem): SendOutcome? {
        val K = item.encKey ?: return null
        if (item.kind != sh.belfry.core.enc.Enc.MSG) return null
        val e = enc3 ?: return null
        return when (val g = e.envelopesFirst(K, store.outbox())) {
            Enc3.EnvGate.Go -> null
            Enc3.EnvGate.Refuse -> SendOutcome.Error("invalid: the conversation key could not be stored at the belfry")
            is Enc3.EnvGate.Wait -> {
                g.drop.forEach { store.dropOutbox(it) }
                for (env in g.queue) store.putOutbox(OutboxItem(newLocalId(), Target.MAIN, env.kind, env.content, env.tags, env.createdAt, signed = env))
                if (g.queue.isNotEmpty() || g.drop.isNotEmpty()) countOutbox()
                SendOutcome.Error("waiting: the conversation key goes first")
            }
        }
    }

    /** "Try again" on a message format 3 holds: decided again now. */
    suspend fun retryHeldDms() = withContext(Dispatchers.Default) { heldRetries.incrementAndGet(); dm.retryHeldNow() }

    /** How many times Try again asked for held messages (tests). */
    val heldRetries = java.util.concurrent.atomic.AtomicInteger()

    /**
     * What a write of KIND (with TAGS) in the group GROUP_ID does now (SPEC 19.82; the web's `groupWriteMode` and its
     * guest guard): private = its metadata (a group, closed + private) or a key of it seen here; V3 once its members'
     * lists are checked ([Enc3.groupReady]).
     */
    suspend fun encWriteGroup(groupId: String, kind: Int, tags: List<Tag> = emptyList()): sh.belfry.core.enc.EncWrite {
        val w = groupWrite(groupId, kind, tags)
        if (w !is sh.belfry.core.enc.EncWrite.Clear && w !is sh.belfry.core.enc.EncWrite.V1) return w
        if (EncRules.clearInGroup(Event("", me, 0, kind, tags, ""), community.groupsKey ?: groupsKey)) return w
        // it would go readable: only on settings read on this connection, whoever writes, a member or a guest; then decided on those
        repeat(3) {
            when (groupHere(groupId)) {
                GroupsHere.Look.READ -> {}
                GroupsHere.Look.WAIT -> return sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.GROUP_NOT_READ)
                GroupsHere.Look.ABSENT -> return sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.GROUP_ABSENT)
            }
            val now = groupWrite(groupId, kind, tags)
            if (now !is sh.belfry.core.enc.EncWrite.Clear && now !is sh.belfry.core.enc.EncWrite.V1) return now
            if (groupSettled(groupId)) return now // (newer settings came in while this was decided: once more)
        }
        return sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.GROUP_NOT_READ)
    }

    /** Which groups' settings were read, and are kept up to date by the live subscription ([filters]: every 39000, whatever its group). */
    internal val groupsHere = GroupsHere(scope, { groupsRelay.takeIf { !stopped } }, { l, asked -> addToLog(l, asked) }, { requestFlush() },
        asking = { groupsRelay?.asking(SUB) }, standing = { groupsRelay?.standing(SUB) }, kept = { synchronized(logLock) { log.filter { it.kind == 39000 } } },
        waiting = { store.outbox().filter { it.target == Target.GROUPS && it.status == OutboxStatus.QUEUED }.mapNotNullTo(LinkedHashSet()) { Outbox.groupOf(it) } }, justMade = { groupJustMade(it) }, number = { relayCopies.asking() })
    /** When a group's making or change (9007, 9002) went out from here. */
    private val groupSentAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Its making or change still waits here, or went less than two minutes ago: the relay may not have its settings yet. */
    private fun groupJustMade(h: String): Boolean {
        val since = clock() - GroupsHere.JUST_MADE_S
        if ((groupSentAt[h] ?: 0) > since) return true
        if (store.outbox().any { it.target == Target.GROUPS && it.status == OutboxStatus.QUEUED && (it.kind == 9007 || it.kind == 9002) && Outbox.groupOf(it) == h }) return true
        return synchronized(logLock) { log.any { it.createdAt > since && (it.kind == 9007 || it.kind == 9002) && it.pubkey == me && it.tag("h") == h } } // (the app started again meanwhile)
    }
    /** (Where nothing is ever encrypted, format 1, a group's settings change nothing about how it is written.) */
    private suspend fun groupHere(groupId: String): GroupsHere.Look = if (localOnly || encWriteFormat() == 1) GroupsHere.Look.READ else groupsHere.has(groupId, groupsRelayKey)
    /** No settings of the group came in that aren't kept yet. */
    private fun groupSettled(groupId: String): Boolean = localOnly || encWriteFormat() == 1 || !groupsHere.coming(groupId, groupsRelayKey)
    /** How long the settings of all groups took to read on this connection (null: not read yet). */
    internal val groupsReadMs: Long? get() = groupsHere.lastReadMs

    private suspend fun groupWrite(groupId: String, kind: Int, tags: List<Tag>): sh.belfry.core.enc.EncWrite = withContext(Dispatchers.Default) {
        val e = enc3
        if (e != null && !e.storeRead) e.storeReady() // what was kept is read first: "once encrypted" below comes from it
        val w0 = groupsNow()
        // SPEC 19.94: the metadata counts only when the groups relay's key is known (else unknown: format 3 holds)
        val trusted = w0.groupMetaTrusted || localOnly
        if (!trusted) launchSafely { refreshRelayKey() }
        val g = w0.group(groupId)
        val privateMeta = g?.isPrivate == true // the word alone: whatever its id looks like, closed or not
        val clearKind = EncRules.clearInGroup(Event("", me, 0, kind, tags, ""), community.groupsKey ?: groupsKey)
        if (e != null && !clearKind && !privateMeta && encWriteFormat() == 3 && !e.mayBeClear(Enc3.groupConv(groupId))) enc3Groups?.readWhetherEncrypted(groupId)
        val ever = e?.everEncrypted(Enc3.groupConv(groupId)) == true
        fun decide(f: sh.belfry.core.enc.EncWrites.Facts) = sh.belfry.core.enc.GroupTrust.write(f, ever, trusted, privateMeta, g != null, clearKind)
        var w = decide(encFacts(false))
        if (w is sh.belfry.core.enc.EncWrite.Hold && w.reason == sh.belfry.core.enc.HoldReason.FORMAT) w = decide(encFacts(true))
        // what this phone kept can't be read: whether the group was ever encrypted here isn't known, so nothing goes in clear on its word
        if (w is sh.belfry.core.enc.EncWrite.Clear && !clearKind && (pastUnknown() || e?.mayBeClear(Enc3.groupConv(groupId)) == false)) w = sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.STORE)
        // SPEC 19.88: the members from a 39002 read on this connection (≤ 3 s), their lists read whole, then the plan
        if (w is sh.belfry.core.enc.EncWrite.V3) w = enc3Groups?.ready(groupId) ?: sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.NOT_LISTED)
        w
    }

    /**
     * A write in group H was decided (PLAN: encrypted for these devices; null: in clear), then files went up and the signer signed,
     * which can take minutes: is it still so? Asked again before each file and right before the event goes ([Relay.publish]'s gate).
     * Null: yes. Else the error that keeps it in the outbox: the next try decides anew and encrypts for who is there then, files
     * included (the lead and belfry-ios, 2026-12-23).
     */
    private suspend fun groupMoved(h: String, kind: Int, tags: List<Tag>, plan: sh.belfry.core.enc.EncPlan.Group?): String? = when (val w = encWriteGroup(h, kind, tags)) {
        is sh.belfry.core.enc.EncWrite.Hold -> heldError(w)
        is sh.belfry.core.enc.EncWrite.V3 -> if (plan != null && (w.plan as? sh.belfry.core.enc.EncPlan.Group)?.set == plan.set) null else GROUP_MOVED
        else -> if (plan == null) null else GROUP_MOVED
    }

    /** Queues an event the DEVICE key signs when it is sent (format 3's device events; [OutboxItem.byDevice]). */
    internal suspend fun enqueueByDevice(kind: Int, tags: List<Tag>, content: String): String = withContext(Dispatchers.Default) {
        guardKept()
        val item = enqueueLock.withLock {
            lastCreatedAt = Outbox.nextCreatedAt(lastCreatedAt, clock())
            OutboxItem(newLocalId(), Target.MAIN, kind, content, tags, lastCreatedAt, byDevice = true).also { store.putOutbox(it) }
        }
        countOutbox()
        requestFlush()
        item.localId
    }

    /**
     * Format 3 (SPEC 19.83): CONV is (or will be written) encrypted here: seen encrypted, or a people conversation on a
     * belfry this device knows as format 3. Its typing is a 28572 (docs/typing.md §7 @a7f508c), never a 21059.
     */
    private fun encryptedHere(conv: String): Boolean =
        enc3?.everEncrypted(conv) == true || (conv.startsWith("n:") && !localOnly && encFormat.state().format == 3)

    /** My conversations' people: their lists on the live subscription. */
    private fun encPartners() {
        val e = enc3 ?: return
        e.setPartners(dm.snapshot.value.threads.flatMap { sh.belfry.core.mail.MailThreads.peers(it.conv) })
    }

    /** Keys arrived: kept wraps tried again, and every wrap to me read again from 0, paged (§5.5). */
    private suspend fun rereadWraps(joined: Set<String> = emptySet()) {
        dm.retryKept()
        val r = mainRelay ?: return
        val all = Paging.all { f -> r.queryKnown(listOf(f)) }(Filters.of(kinds = listOf(1059), tags = mapOf("p" to listOf(me))))
        // the letterboxes of devices that added themselves, first followed now (sealed.md §5.7): their wraps are
        // read again even when an earlier build settled them as not for me
        if (joined.isNotEmpty()) dm.forgetSeen(all.events.filter { it.kind == 1059 && it.tag("lb") in joined }.map { it.id })
        addToLog(all.events)
        dm.offer(all.events)
        dm.process()
        try { encryption.refresh() } catch (x: Exception) { }
    }

    @Volatile private var nameWritten = false

    /** My device name record, once per run once this device is in my head (also after keys arrived later). */
    private suspend fun writeNameOnce(e: sh.belfry.core.sealed.SealedEngine) {
        if (nameWritten) return
        val own = try { api().sessions(signer).firstOrNull { it.clientPubkey == e.device.pubkey }?.device } catch (x: Exception) { null }
        e.writeMyName(sh.belfry.core.sealed.DeviceNames.myName(own, deviceName), deviceKind)
        nameWritten = true
    }

    private val chainReads = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A live roster / anchor of WHO: their chain read again (at most every 5 s each). */
    private val chainReadDue = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** A live roster / anchor of WHO: their chain read again, at most every 5 s each; one that comes sooner is deferred, not lost. */
    private fun sealedChainMoved(who: String) {
        val now = System.currentTimeMillis()
        val last = chainReads[who] ?: 0L
        val wait = if (now - last >= 5_000) 1_000L else 5_000L - (now - last)
        if (!chainReadDue.add(who)) return // one read already scheduled covers this one
        launchSafely {
            delay(wait)
            chainReadDue.remove(who)
            chainReads[who] = System.currentTimeMillis()
            sealed?.refresh(who)
        }
    }

    private val upkeepRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile private var subscribedPeers: Set<String> = emptySet()

    /** The sealed set gained a person: the community relay's live subscription is sent again to cover them (N3). */
    private fun resubscribeIfSealedGrew() {
        val now = sealedPeers().toSet()
        if ((now - subscribedPeers).isEmpty()) return
        subscribedPeers = now
        mainRelay?.let { r -> if (r.isUp) subscribeLive(Target.MAIN, r) }
    }

    /** A sealed conversation opened: its people's chains asked again, kept wraps tried again (§4; the review's 1). */
    fun sealedOpened(conv: String) {
        val e = sealed ?: return
        launchSafely {
            for (p in sh.belfry.core.mail.MailThreads.peers(conv)) if (p != me) e.refresh(p)
            dm.retryKept(); dm.process()
        }
    }

    /** After a roster change ended "not done": upkeep again in 10 s, 1 min and 5 min (not the 6-hour timer). */
    fun sealedFollowUps() {
        if (sealed == null) return
        for (ms in longArrayOf(10_000, 60_000, 300_000)) scope.launch(Dispatchers.Default) {
            delay(ms)
            try { if (!stopped) { sealed?.upkeep(); encryption.refresh() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    /** This device's name for its record (§3.5): the session row's, else the platform's. */
    internal suspend fun sealedMyName(): String {
        val e = sealed
        val own = if (e == null) null else try { api().sessions(signer).firstOrNull { it.clientPubkey == e.device.pubkey }?.device } catch (x: Exception) { null }
        return sh.belfry.core.sealed.DeviceNames.myName(own, deviceName)
    }

    /**
     * Format 3 (SPEC 19.83): once per authenticated connection, my envelopes and messages since the last whole read ([readBehind]),
     * paged: the live subscription's limit never hides older ones.
     */
    private suspend fun enc3CatchUp() {
        val r = mainRelay ?: return
        readBehind(encAlways = true) // private messages first, from where the last whole read ended (MSG-115)
        dm.process()
        dm.drawAgain() // the keys are read: what could not be told until now
        rereadNotesOnce()
        secondLookOnce()
        plainAgainOnce()
        // SPEC 19.85: asks and answers of my account and packs for me, whole (few, and an answer settles a card for good)
        if (enc3Devices != null) {
            val dev = Paging.all { f -> r.queryKnown(listOf(f), 8_000) }(Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.PACK, sh.belfry.core.enc.Enc.ASK, sh.belfry.core.enc.Enc.ANSWER), tags = mapOf("p" to listOf(me))))
            addToLog(dev.events)
            enc3Devices?.offer(dev.events)
        }
    }

    /** §28, once after the update: the encrypted messages of the last 30 days this phone had marked seen are judged again. */
    private suspend fun secondLookOnce() {
        if (localOnly || enc3 == null || store.get(sh.belfry.core.dm.DirectMessages.K_SECOND_LOOK) != null) return
        val r = mainRelay ?: return
        val since = clock() - sh.belfry.core.dm.DirectMessages.SECOND_LOOK_DAYS * 86_400
        val got = Paging.all { f -> r.queryKnown(listOf(f), 8_000) }(Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.MSG), since = since, tags = mapOf("p" to listOf(me))))
        dm.secondLook(got.events)
        if (got.complete) store.set(sh.belfry.core.dm.DirectMessages.K_SECOND_LOOK, "1")
    }

    /** §25 "Reading", once after the update ([sh.belfry.core.dm.DirectMessages.plainAgain]): the unencrypted copies to me since this phone knows format 3. A wrap is dated up to two days back. */
    private suspend fun plainAgainOnce() {
        val since3 = encFormat.state().format3Since ?: return
        if (localOnly || store.get(sh.belfry.core.dm.DirectMessages.K_PLAIN_AGAIN) != null) return
        val r = mainRelay ?: return
        val got = Paging.all { f -> r.queryKnown(listOf(f), 8_000) }(Filters.of(kinds = listOf(1059, 4), since = maxOf(0, since3 - 3 * 86_400), tags = mapOf("p" to listOf(me))))
        addToLog(got.events) // kept here: the rest is looked at after a restart too
        dm.plainAgain(got.events)
        if (got.complete) { store.set(sh.belfry.core.dm.DirectMessages.K_PLAIN_AGAIN, "1"); dm.drawAgain() }
    }

    /**
     * Personal to-dos (CH-102; encrypted.md §30): builds before this one dropped a to-do's rumor in Notes to myself and
     * marked its copy seen (`dm-seen`). The first build that reads them asks every copy to my account again, whole and
     * paged (8572 and 1059), and opens the seen ones once more for to-dos ONLY (`DirectMessages.rereadForTodos`: no
     * message, count, mark or notification can come of it); set for good once the read was whole.
     */
    private suspend fun rereadNotesOnce() {
        // CH-103 asked once more (a new flag): conversation to-dos sent before that build were dropped and seen too; so were
        // their edits (CH-106) until this one
        if (localOnly || store.get(sh.belfry.core.dm.DirectMessages.K_MONEY_REREAD) != null) return
        val r = mainRelay ?: return
        val got = Paging.all { f -> r.queryKnown(listOf(f), 8_000) }(Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.MSG, 1059), tags = mapOf("p" to listOf(me))))
        dm.rereadForTodos(got.events.filter { it.tag("h") == null })
        if (got.complete) { store.set(sh.belfry.core.dm.DirectMessages.K_MONEY_REREAD, "1"); store.set(sh.belfry.core.dm.DirectMessages.K_TODOS_REREAD, "1"); store.set(sh.belfry.core.dm.DirectMessages.K_CONV_TODOS_REREAD, "1"); store.set(sh.belfry.core.dm.DirectMessages.K_TODO_EDITS_REREAD, "1") }
    }

    /** Starts (or retries, after a late AUTH) the sealed side; then the upkeep. Never throws. */
    private suspend fun sealedStart() {
        val e = sealed ?: return
        e.trace("sealedStart mine=${e.mine} headNoKey=${e.inHeadWithoutKey}")
        if (e.onKeys == null) e.onKeys = { launchSafely { rereadWraps() } }
        // "It was me" on another of my devices (8563, §5.2 step 2b): the notice goes here too
        if (e.onConfirmed == null) e.onConfirmed = { launchSafely { encryption.refresh() } }
        // my chain gained a device that added itself (sealed.md §5.7): wraps again from 0 (onChain, right after, looks at its session)
        if (e.onJoin == null) e.onJoin = { lbs -> launchSafely { rereadWraps(lbs) } }
        // a correspondent's (or my own) chain moved: the wraps kept for it are tried again (§4; the review's 1)
        if (e.onChain == null) e.onChain = { who ->
            launchSafely { dm.retryKept(); dm.process(); resubscribeIfSealedGrew() }
            // my own head moved (a rotation): my device name record again under the new letterbox (re-review (16))
            if (who == me) { nameWritten = false; launchSafely { if (e.mine == sh.belfry.core.sealed.SealedEngine.Mine.IN_HEAD) writeNameOnce(e) } }
            // a device that added itself and is no live chat session is removed at once (sealed.md §5.7)
            if (who == me) launchSafely { e.checkJoiners(); encryption.refresh() }
        }
        // format 3 (§12): version 1 is read only: no first roster, no request, no upkeep, no name record
        if (v1Stopped()) { launchSafely { dm.process() }; return }
        if (e.mine == sh.belfry.core.sealed.SealedEngine.Mine.UNKNOWN && !e.firstRefused) {
            val own = try { api().sessions(signer).firstOrNull { it.clientPubkey == e.device.pubkey }?.device } catch (x: Exception) { null }
            e.start(sh.belfry.core.sealed.DeviceNames.myName(own, deviceName), deviceKind, link = linkSecret)
            if (e.mine != sh.belfry.core.sealed.SealedEngine.Mine.UNKNOWN) linkSecret = null
            if (e.mine == sh.belfry.core.sealed.SealedEngine.Mine.IN_HEAD) e.writeMyName(sh.belfry.core.sealed.DeviceNames.myName(own, deviceName), deviceKind)
        }
        // a waiting device (or one in the head without the key) asks again once per connection (N2, N4);
        // start() just asked when it was the one to decide WAITING
        if (e.mine == sh.belfry.core.sealed.SealedEngine.Mine.WAITING || e.inHeadWithoutKey) e.askAgain(linkSecret, force = true)
        if (e.mine == sh.belfry.core.sealed.SealedEngine.Mine.IN_HEAD) {
            writeNameOnce(e)
            // the post-AUTH flush first, then the partners' chains (N6)
            requestFlush()
            // one partner upkeep at a time, however many AUTHs (P6)
            if (upkeepRunning.compareAndSet(false, true)) launchSafely { try { delay(2_000); e.upkeep() } finally { upkeepRunning.set(false) } }
        }
        // a first roster made in this run: read once more 5 s later (a race lost late; re-review (7))
        if (e.createdFirst) { e.createdFirst = false; launchSafely { delay(5_000); e.askAgain(linkSecret, force = true) } }
        try { encryption.refresh() } catch (x: Exception) { }
        launchSafely { dm.process() }
    }

    /** Told when the community document was refreshed or the guest state changed (the app saves them). */
    @Volatile var onRecordChanged: ((Community, GuestInfo?) -> Unit)? = null

    private val logLock = Any()
    private val rebuildLock = Any()
    /** Counts what says who is in a group and whether it is private (events in the log, the groups relay's key, who is a guest). */
    private val groupsMoved = java.util.concurrent.atomic.AtomicLong()
    /** [groupsMoved] as [world] has it. */
    @Volatile private var groupsDrawn = 0L
    private val log = ArrayList<Event>()
    /** The ids in [log] (under [logLock]): the relays skip these before checking a signature. */
    private val logIds = HashSet<String>()
    /** Which of the relay's own copies counts where two have the same second. */
    private val listsComing = ListsComing({ l -> synchronized(logLock) { l.map { it.id }.filterTo(HashSet()) { it in logIds } } }, { requestFlush() })
    private val relayCopies = RelayCopies({ store.get(K_COPIES) }, { store.set(K_COPIES, it) })
    @Volatile private var extraAdmins: Set<String> = emptySet()
    @Volatile private var bridge: String? = null
    @Volatile private var groupsKey: String? = null
    /**
     * SPEC 19.94: the groups relay's own key (its NIP-11 `self`): only 39000–39003 it signed count. Null: not known
     * (yet): the metadata is shown as before but a private group's writes hold. Stored per relay URL ([relayKeys]).
     */
    @Volatile private var groupsRelayKey: String? = null
    /** EV-94: the application / hosts' groups' records kept on this device (store [sh.belfry.core.model.AppGroups.KEY], per account): display only, never written to a group. */
    @Volatile private var appGroups: Map<String, sh.belfry.core.model.AppGroup> = emptyMap()
    private var appGroupsAt = 0L
    private val appGroupsAsked = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val appGroupsBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val relayKeys = sh.belfry.core.net.RelayKeyCache(store, { System.currentTimeMillis() }) { url -> relayInfoRead(url) }
    /** Tests only: how the NIP-11 document is read (default: an HTTPS GET with the session's client). */
    @Volatile internal var relayInfoRead: suspend (String) -> sh.belfry.core.net.RelayInfo.Read = { url -> sh.belfry.core.net.RelayInfo.fetch(url, http) }
    /** Deleted by absence (SPEC 19.30): what the groups relay said it has no metadata for. Stored. */
    @Volatile private var groupsAbsent: Map<String, Long> = emptyMap()
    @Volatile private var lastPresence = 0L
    /** Groups made on this device → when (never asked about in their first two minutes). */
    private val createdHere = HashMap<String, Long>()
    private var lastCreatedAt = 0L

    private val _world: MutableStateFlow<World>
    /** Everything the screens show (a new immutable snapshot after every change). */
    val world: StateFlow<World> get() = _world

    private val _status = MutableStateFlow(Status(localOnly = localOnly))
    val status: StateFlow<Status> = _status

    private val _guest = MutableStateFlow(guest)
    /** Not null while I am here as a guest of one channel. */
    val guest: StateFlow<GuestInfo?> = _guest

    /** Guest mode (SPEC 19.26): reading only; every write is refused here and opens the Join sheet. */
    val reading: Boolean get() = _guest.value?.reading == true

    /**
     * Told once when this guest became a member (a member link's code, a link used with the
     * account, the register saying so). The app opens the account again, as the web reloads: the
     * relays then see a member's key and send every channel. CHANNEL: where to land, when known.
     */
    @Volatile var onBecameMember: ((channel: String?) -> Unit)? = null
    @Volatile private var becameMemberTold = false

    private val _joinAsked = MutableStateFlow(false)
    /** Something that writes was tried in guest mode (or Join was tapped): the Join sheet is open. */
    val joinAsked: StateFlow<Boolean> = _joinAsked
    fun askToJoin() { if (reading) _joinAsked.value = true }
    fun closeJoin() { _joinAsked.value = false }

    /**
     * Reading in GROUP_ID, a topic this device reached through a topic card (SPEC 19.77): the one
     * place where a reading guest has a composer ([postGuestMessage]).
     */
    fun guestTopic(groupId: String): Boolean = _guest.value.let { GuestTopic.here(it?.reading == true, it?.channel, it?.card, groupId) }

    /** Every write goes through here first: in guest mode it is refused and the Join sheet opens. */
    private fun guard() {
        if (closes) throw ActionException("closing", CLOSING_TEXT)
        guardKept()
    }

    /** Where a write that began already queues what it made: only once the session is closed is it refused ([finishWrites] waits for it). */
    private fun guardKept() {
        if (stopped && !localOnly) throw ActionException("closing", CLOSING_TEXT)
        if (!reading) return
        _joinAsked.value = true
        throw ActionException(GuestMode.REFUSED, GuestMode.REFUSED_TEXT)
    }

    private val dm: DirectMessages
    /** Direct messages and e-mail. */
    val dms: StateFlow<DmSnapshot> get() = dm.snapshot

    private val readSync: ReadSync
    /** What I have read, on all my devices (SPEC 19.27): unread counts derive from it (`sh.belfry.core.read.Unread`). */
    val readState: StateFlow<ReadState> get() = readSync.state

    private val receipts: SessionReceipts
    /** Every receipt seen (receipts.md): place (`g:<group>` / `d:<conversation>`) → author → what they reached and when. */
    val receiptBook: StateFlow<Map<String, Map<String, sh.belfry.core.receipts.Seen>>> get() = receipts.book.state
    /** My Read receipts (Me › Privacy, receipts.md §5; on by default). */
    val readReceipts: StateFlow<Boolean> get() = receipts.readReceipts

    /** Me › Privacy › Read receipts: kept on this device at once, on my other devices through `belfry:settings` (guests: here only). */
    suspend fun setReadReceipts(on: Boolean) = receipts.settings.set(on)

    // receipts.md §2: the groups relay sends 38576 live only for the channels on screen and those where a recent message of
    // mine is not blue yet ([sh.belfry.core.receipts.ReceiptWatch]), one filter, re-sent only when that set changes
    private val receiptScreens = HashMap<String, Int>()
    private val receiptWatchWanted = Channel<Unit>(Channel.CONFLATED)
    private val receiptWatcher = sh.belfry.core.receipts.ReceiptWatcher { hs ->
        val r = groupsRelay
        if (r != null) {
            if (hs == null) r.unsubscribe(SUB_RECEIPTS)
            else r.subscribe(SUB_RECEIPTS, listOf(Filters.of(kinds = listOf(sh.belfry.core.receipts.Receipts.KIND_GROUP), tags = mapOf("h" to hs))))
        }
    }

    /** The 38576 groups subscribed now (tests). */
    internal val receiptsWatched: Set<String> get() = receiptWatcher.now()

    /**
     * While a channel (or one of its threads) is on screen, the groups relay sends its receipts (receipts.md §2). Its
     * receipts not known yet: asked once now.
     */
    fun watchReceipts(groupId: String): AutoCloseable {
        synchronized(receiptScreens) { receiptScreens[groupId] = (receiptScreens[groupId] ?: 0) + 1 }
        receiptWatchWanted.trySend(Unit)
        val r = groupsRelay
        val g = _world.value.group(groupId)
        if (r != null && g != null && g.members.size <= sh.belfry.core.receipts.Receipts.MAX_MEMBERS && receipts.book.of(ReceiptBook.group(groupId)).isEmpty()) launchSafely {
            val got = r.queryAuthed(listOf(Filters.of(kinds = listOf(sh.belfry.core.receipts.Receipts.KIND_GROUP), tags = mapOf("h" to listOf(groupId)))), 8_000)
            if (got != null) addToLog(got)
        }
        return AutoCloseable {
            synchronized(receiptScreens) { val n = (receiptScreens[groupId] ?: 1) - 1; if (n <= 0) receiptScreens.remove(groupId) else receiptScreens[groupId] = n }
            receiptWatchWanted.trySend(Unit)
        }
    }

    /** The receipts subscription for the set §2 asks for now (sent only when the set changed). */
    internal fun refreshReceiptWatch() {
        if (localOnly || stopped) return
        val screens = synchronized(receiptScreens) { receiptScreens.keys.toSet() }
        val set = sh.belfry.core.receipts.ReceiptWatch.groups(_world.value, screens, receipts.book.state.value, !receipts.readReceipts.value, clock())
        receiptWatcher.update(set)
    }

    /** Test seams: the writers' timing (debounce 3 s, 10 s per place, 1 s between places). */
    internal val groupReceiptWriter: ReceiptWriter get() = receipts.groupWriter
    internal val dmReceiptWriter: ReceiptWriter get() = receipts.dmWriter

    private val pinSync: PinSync
    /** The channels I pinned for myself, on all my devices (docs/one-shape.md §1; newest wins). */
    val pins: StateFlow<PinSync.Pins> get() = pinSync.state

    /** The one owner of this session's sockets: groups, main and the signer's (SPEC 19.50). */
    internal val connections = Connections(scope)
    private val groupsRelay: Relay? = if (localOnly) null else connections.add("groups", Relay(community.groupsRelay, http, scope))
    private val mainRelay: Relay? = if (localOnly) null else connections.add("main", Relay(community.mainRelay, http, scope))

    /** Each send's steps and timing, the last 20 (About Belfry → Diagnostics; SPEC 19.50). No content. */
    val trace = SendTrace({ Relay.nowMs() }, zone = zone)
        /**
     * The devices on my CURRENT list (Notes' ticks count only these, MSG-106): null without format 3 (not filtered),
     * empty while my list isn't known (nothing counts).
     */
    fun myDevicesNow(): List<String>? {
        val e = enc3 ?: return null
        return e.chainOnly(me)?.current?.devices ?: emptyList()
    }

    /** Diagnostics of the live subscriptions, encrypted arrivals and notes sent (MSG-105). */
    internal val liveDiag = LiveDiagnostics(zone = zone)

    /** UI-75: what this app sent and received and how each one went (newest first), for the log screen. */
    /** Messages that waited when this account signed in here again and go by themselves ([Onboarding.newDevice]). */
    private val goingIds: Set<String> = store.get(K_GOING)?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    internal val syncLog = sh.belfry.core.outbox.SyncLog(store.get(K_SYNC_LOG), { store.set(K_SYNC_LOG, it) })
    val sync: StateFlow<List<sh.belfry.core.outbox.SyncRecord>> get() = syncLog.records
    /** Sends not out yet: since when and what they are doing (by direct message id, else outbox local id). */
    val sending: StateFlow<Map<String, SendProgress>> get() = trace.progress

    init {
        val b = signer as? BunkerSigner
        if (b != null && !localOnly) {
            connections.add("signer", b.relay)
            b.onRequest = { m, ms -> if (ms >= SLOW_SIGNER_MS) trace.note("signer $m ${SendTrace.secs(ms)}") }
        }
    }
    /** The relay a target publishes to; none for [Target.API] (HTTP calls). It must stay none: every per-target
     *  loop below (callbacks, subscriptions, status) would otherwise set up the main relay a second time as "API",
     *  overwriting its handlers (since 0d1cc0f the main relay's EOSE came as API and the read state never published). */
    private fun relay(t: Target): Relay? = when (t) {
        Target.GROUPS -> groupsRelay
        Target.MAIN -> mainRelay
        Target.API -> null
    }
    /** Tests: what the main relay's client saw (drops handled / ignored / before open, sockets made). */
    /** Tests: a send asks the community relay's socket first, for PROBEMS (a phone whose connection has to come back). */
    internal fun askSocketFirstForTests(probeMs: Long) { mainRelay?.let { it.sendQuietMs = 0; it.probeMs = probeMs } }
    internal val mainRelayStats: String get() = mainRelay?.let { "drops ${it.dropCounts.toList()}, sockets ${it.socketsMade}, up ${it.isUp}" } ?: "none"

    private sealed interface Incoming {
        class Ev(val e: Event) : Incoming
        /** [authed]: the relay had accepted our NIP-42 (or asks for none) when it said EOSE. */
        /** MANY: so many events that the relay may have cut its answer at its own limit. */
        class Eose(val target: Target, val authed: Boolean = true, val many: Boolean = false) : Incoming
    }
    private val incoming = Channel<Incoming>(Channel.UNLIMITED)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val flushWanted = Channel<Unit>(Channel.CONFLATED)
    // (declared before init, which starts its reader)
    private val draftWrites = Channel<Pair<String, String?>>(Channel.UNLIMITED) // store key → what to keep (null: forget)
    // nullable: a null element was seen in CI's teardown (stop() → NPE in EngineTest, 2026-12-15, twice); skipped, never cancelled
    private val jobs = ArrayList<Job?>()
    @Volatile private var started = false
    @Volatile private var stopped = false
    /** [stop] was called: nothing more is written. */
    val isStopped: Boolean get() = stopped
    /** What moves a message from one kept list to another is done whole or not at all when the session closes ([stop]). */
    private val closing = Any()
    /** Nothing new is taken any more ([finishWrites]); under [closing], as the count of private messages being written. */
    @Volatile private var ending = false
    /** (The demo opens nothing anew: what is tapped as it closes just ends with it.) */
    private val closes: Boolean get() = ending && !localOnly
    private var writing = 0
    /** Signed out: nothing of this account is written any more, not even a draft. */
    private var wiped = false

    private val typingEngine = SessionTyping(scope, signer.pubkey, signer, clock, { if (localOnly) clock().toDouble() else System.currentTimeMillis() / 1000.0 }, { relay(it) }, { _world.value }, { !reading && !localOnly && !stopped }, { c -> if (c.startsWith("g:")) privateNow(c.removePrefix("g:")) else sealed?.sealedSince?.containsKey(c) == true || encryptedHere(c) },
        encDm = { c -> encryptedHere(c) }, enc3 = { enc3 }, enc3Groups = { enc3Groups }, upToDate = { groupsNow() }, groupRead = { groupHere(it) == GroupsHere.Look.READ }, groupSettled = { groupSettled(it) })

    /** Who is typing where (docs/typing.md; SPEC 19.51): for the line above the composer and the DM list. */
    val typing: StateFlow<sh.belfry.core.typing.TypingState> get() = typingEngine.state

    /** The device's "Show others when I'm typing" (the app keeps it, per device; on by default). */
    var sendTyping: Boolean
        get() = typingEngine.enabled
        set(v) { typingEngine.enabled = v }

    /** While a screen shows [group] (a channel or one of its threads): its typing events are asked for. Close when it goes. */
    fun watchTyping(group: String): AutoCloseable = typingEngine.watch(group)

    /** A keystroke in the composer of [place]; [restored] = a draft put back on open or an edit of an older message. */
    fun typed(place: sh.belfry.core.typing.TypingPlace, text: String, restored: Boolean = false) = typingEngine.typed(place, text, restored)

    /** The composer of [place] was emptied without sending. */
    fun typingCleared(place: sh.belfry.core.typing.TypingPlace) = typingEngine.cleared(place)

    /** A message went from [place]. */
    fun typingSent(place: sh.belfry.core.typing.TypingPlace) = typingEngine.sent(place)

    /** The demo and tests: PUBKEY types in PLACE now (shows for 6 s). */
    fun showTyping(place: sh.belfry.core.typing.TypingPlace, pubkey: String) = typingEngine.show(place, pubkey)
    private val enqueueLock = Mutex()
    private val flushLock = Mutex()
    @Volatile private var again = false
    // declared before init: the first world is built there

    /**
     * An item queued right after another that names it (a new to-do, then its assign: `["e", <local id>]`) names the local
     * id, the only one known then; once the first is signed its real id is noted here (store `outbox-ids`, 300 kept) and
     * a later item is sent naming that (`relinked`). Without it the assign pointed at nothing once the to-do was out.
     */
    private val OUT_IDS = "outbox-ids"
    private val outIds: LinkedHashMap<String, String> by lazy {
        val m = LinkedHashMap<String, String>()
        try {
            store.get(OUT_IDS)?.let { (kotlinx.serialization.json.Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject)?.forEach { (k, v) -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { m[k] = it } } }
        } catch (e: Exception) { }
        m
    }

    /** The register's answers this session (key → member | agent | guest). */
    private val kinds = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Each channel's e-mail address as the belfry answered it (`POST /mail-alias`, SPEC 19.60); kept in the store. */
    private val mailAddresses = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** CH-128: those the belfry says are not reachable by e-mail; kept in the store. */
    private val mailOff: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val askedWhois: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** An old belfry without `/whois` (404): join and label events decide. */
    @Volatile private var noWhois = false
    @Volatile private var lastRecheck = 0L
    /** The live groups subscription asked for the whole history ([K_GROUPS_FULL] is set at its EOSE). */
    @Volatile private var groupsFullAsked = false

    private val uploaded = HashMap<String, String>() // blobKey → URL, so a retry does not upload twice
    /** SPEC 19.88: a private group's file, encrypted and uploaded once, kept over a restart (a retry reuses both). */
    private val sealedUploads = SealedUploads(store)
    private val demoFollows = HashMap<String, String>()

    init {
        val all = store.allEvents()
        log.addAll(all)
        all.mapTo(logIds) { it.id }
        relayCopies.load(all)
        extraAdmins = parseJsonOrNull(store.get(K_ADMINS) ?: "").arr()?.mapNotNull { it.str() }?.filter(Hex::isKey)?.toSet() ?: emptySet()
        bridge = store.get(K_BRIDGE)?.takeIf(Hex::isKey)
        groupsKey = store.get(K_GROUPS_KEY)?.takeIf(Hex::isKey)
        groupsRelayKey = if (localOnly) Demo.relayKey else relayKeys.known(community.groupsRelay)
        groupsAbsent = parseJsonOrNull(store.get(K_ABSENT) ?: "").obj()?.mapNotNull { (k, v) -> v.long()?.let { k to it } }?.toMap() ?: emptyMap()
        parseJsonOrNull(store.get(K_MAIL_ADDRESSES) ?: "").obj()?.forEach { (k, v) -> v.str()?.let { mailAddresses[k] = it } }
        parseJsonOrNull(store.get(K_MAIL_OFF) ?: "").arr()?.forEach { v -> v.str()?.let { mailOff.add(it) } }
        appGroups = sh.belfry.core.model.AppGroups.fromJson(store.get(sh.belfry.core.model.AppGroups.KEY))
        lastCreatedAt = maxOf(
            all.filter { it.pubkey == me }.maxOfOrNull { it.createdAt } ?: 0,
            store.outbox().filter { it.signed == null }.maxOfOrNull { it.createdAt } ?: 0,
        )
        // the belfry opens #general itself: what an earlier version queued for it goes, said nowhere
        if (!localOnly) for (o in store.outbox()) if (Outbox.opensGeneral(o)) store.dropOutbox(o.localId)
        _world = MutableStateFlow(buildWorld())
        if (enc3?.encGroups().orEmpty().isNotEmpty()) _world.value = buildWorld(_world.value) // the groups encrypted before, from the keys kept
        dm = DirectMessages(store, Host())
        for (r in dm.droppedAtSignIn) syncLog.dropped(OutboxItem(r.id, Target.MAIN, r.kind, "", emptyList(), r.createdAt, dm = null), sh.belfry.core.outbox.SyncWords.TOO_OLD, clock())
        dm.myAddressProvider = { _world.value.myAddress }
        dm.offer(all)
        readSync = ReadSync(store, me, clock, scope, ReadHost(), seedD = { dm.legacyMarks() }, floorOnFirstRun = !localOnly)
        dm.setReadState(readSync.state.value)
        readSync.onChange = { dm.setReadState(it) }
        dm.onRead = { conv, at -> readSync.mark('d', conv, at); receipts.readConv(conv) }
        dm.onShown = { conv, at -> receipts.shownHere(conv, at) }
        receipts = SessionReceipts(store, scope, me, clock, ReceiptHost(), SettingsHost())
        receipts.settings.outsideOn = { outside.here() }
        receipts.offer(all, trigger = false)
        outsideChanged()
        jobs += scope.launch(Dispatchers.Default) { receipts.settings.outsidePeople.collect { outsideChanged() } }
        dm.onReceipt = { conv, author, tags, at -> receipts.dmReceipt(conv, author, tags, at) }
        dm.receiptsOff = { !receipts.readReceipts.value }
        jobs += receipts.launchDms(dm.snapshot)
        pinSync = PinSync(store, me, clock, scope, PinHost())
        pinSync.offer(all)
        countOutbox()
        jobs += scope.launch(Dispatchers.Default) { for (u in dirty) { try { rebuild() } catch (e: Exception) { /* the phone refused a write: drawn again with the next change */ }; receiptWatchWanted.trySend(Unit); delay(REBUILD_MS) } }
        jobs += scope.launch(Dispatchers.Default) { for (u in receiptWatchWanted) { try { refreshReceiptWatch() } catch (e: Exception) { }; delay(RECEIPT_WATCH_MS) } }
        jobs += scope.launch(Dispatchers.Default) { intake() }
        jobs += scope.launch(Dispatchers.Default) { for (u in flushWanted) flush() }
        jobs += scope.launch(Dispatchers.IO) { writeDrafts() }
    }

    // ---- the world ---------------------------------------------------------------------------------

    private fun ctx(): WorldContext = WorldContext(
        me = me, domain = community.domain, communityName = community.name,
        communityAdmins = community.admins.toSet() + extraAdmins, groupsKey = community.groupsKey ?: groupsKey, bridgeKey = bridge, zone = zone,
        groupsRelay = community.groupsRelay, agents = community.agents, agentNames = community.agentNames, agentsRun = community.agentsRun, kinds = HashMap(kinds),
        groupsAbsent = groupsAbsent, placeNames = placeNames, belfryKey = community.belfryPubkey,
        mailAddresses = HashMap(mailAddresses), mailOff = HashSet(mailOff), groupsRelayKey = groupsRelayKey,
        ownDomains = community.ownDomains, shownDomain = community.shownDomain, appGroups = appGroups, relayCopies = relayCopies.winners(),
    )

    // ---- EV-94: the names of application threads and hosts' groups --------------------------------


    /** One of my groups of these kinds has no record here yet. */
    private fun appGroupsMissing(w: World): Boolean = w.allGroups.any {
        sh.belfry.core.model.AppGroups.isAppGroup(it.id) && it.id !in appGroups && (me in it.members || me in it.admins)
    }

    /**
     * EV-94 (as iOS AppModel+AppGroups): while one of my application / hosts' groups has no name here, ask the belfry for the
     * records: mine (`GET /me/applications`, every 5 minutes at most) and the lists of the events I host (every 10 minutes).
     * Kept in the store so they read offline. Never for the demo, a guest, or offline.
     */
    internal suspend fun refreshAppGroups() {
        if (localOnly || stopped || guest.value != null || !_status.value.online) return
        val w = _world.value
        if (!appGroupsMissing(w) || !appGroupsBusy.compareAndSet(false, true)) return
        try {
            val now = clock()
            var found = appGroups
            if (now - appGroupsAt > 300) {
                appGroupsAt = now
                val body = try { apiCall(write = false) { sh.belfry.core.net.EventsApi(it, signer).myApplications() } } catch (e: Exception) { null }
                found = sh.belfry.core.model.AppGroups.takeAll(body, listOf("applications"), mine = true, me = me, known = found)
            }
            for (e in w.calendar.filter { me in it.hosts }) {
                if (now - (appGroupsAsked[e.link] ?: 0L) <= 600) continue
                appGroupsAsked[e.link] = now
                val body = try { apiCall(write = false) { sh.belfry.core.net.EventsApi(it, signer).eventApplications(e.link) } } catch (x: Exception) { null } ?: continue
                found = sh.belfry.core.model.AppGroups.takeAll(body, listOf("applications", "holders", "earlier"), mine = false, me = me,
                    event = sh.belfry.core.model.AppGroups.EventRef(e.d, e.link, e.title), known = found)
            }
            if (found == appGroups) return
            appGroups = found
            store.set(sh.belfry.core.model.AppGroups.KEY, sh.belfry.core.model.AppGroups.toJson(found))
            markDirty()
        } finally { appGroupsBusy.set(false) }
    }

    /** Tests: the records as if the belfry had answered them. */
    fun demoAppGroups(all: Map<String, sh.belfry.core.model.AppGroup>) { appGroups = all; markDirty() }

    /**
     * SPEC 19.94: the groups relay's NIP-11 `self` read again when due (once a day; after a failure, with a back-off),
     * in the background only. A new answer rebuilds the world (its metadata judged by that key).
     */
    internal suspend fun refreshRelayKey(force: Boolean = false): String? {
        if (localOnly) return groupsRelayKey
        val url = community.groupsRelay
        val k = withContext(Dispatchers.IO) { relayKeys.refresh(url, force) }
        if (k != groupsRelayKey) { groupsRelayKey = k; groupsMoved.incrementAndGet(); markDirty() }
        return k
    }


    /** The belfry said channel CHANNEL's address is ADDRESS (null: it can't say; the app works it out). */
    internal fun setMailOff(channel: String, off: Boolean) {
        if (!(if (off) mailOff.add(channel) else mailOff.remove(channel))) return
        store.set(K_MAIL_OFF, kotlinx.serialization.json.JsonArray(mailOff.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString())
        markDirty()
    }

    internal fun setMailAddress(channel: String, address: String?) {
        val was = if (address == null) mailAddresses.remove(channel) else mailAddresses.put(channel, address)
        if (was == address) return
        store.set(K_MAIL_ADDRESSES, kotlinx.serialization.json.JsonObject(mailAddresses.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString())
        markDirty()
    }

    /**
     * The next snapshot; what PREV worked out for the channels nothing arrived in is taken over (see [World]).
     * The outbox is read BEFORE the log, and a sent item goes into the log before it leaves the outbox ([sent]): no snapshot is
     * without it. One in both (just sent, or its relay echoed it before saying OK) shows once, as the sent event ([outIds]).
     */
    private fun buildWorld(prev: World? = null): World {
        val queued = store.outbox()
        val outAs = queued.mapNotNull { o -> if (o.signed != null || o.status != OutboxStatus.QUEUED) null else outId(o)?.let { o.localId to it } }.toMap()
        val (events, box) = synchronized(logLock) {
            ArrayList(log) to if (outAs.isEmpty()) queued else queued.filter { o -> outAs[o.localId]?.let { it in logIds } != true }
        }
        // §17.2 (SPEC 19.88): a signed event in a private group after its first key, outside §16.9's clear list, never counts
        // (the very first world is made without: what the keys ask for looks at the world)
        val g = if (prev == null) null else enc3Groups
        val ids = if (g != null) enc3?.encGroups().orEmpty() else emptyList()
        val first = if (g != null && ids.isNotEmpty() && encFormat.state().format == 3) g.firstKeys(ids) else emptyMap()
        // (the demo's own log is made here, all of it in clear)
        val key = community.groupsKey ?: groupsKey
        val shown = if (localOnly || (!hostApplications && first.isEmpty())) events
            else events.filterNot { (hostApplications && Enc3Groups.saidInClear(it, key)) || (first.isNotEmpty() && g!!.refuses(it, first)) }
        return World(shown, onNewest(shown, box), ctx(), prev)
    }

    /** BOX as it is shown: a waiting change of something replaced whole stands on the newest copy that is HERE, as it will be written. */
    private fun onNewest(here: List<Event>, box: List<OutboxItem>): List<OutboxItem> {
        if (box.none { it.base != null && !Rebase.toMe(it) }) return box
        val made = ArrayList<OutboxItem>()
        for (o in box.sortedBy { it.createdAt }) {
            if (o.base == null || Rebase.toMe(o)) { made.add(o); continue }
            val (before, at) = made.lastOrNull { Rebase.same(it, o) && it.base != null }?.let { it.content to it.createdAt } ?: newestCopy(here, o)?.let { it.content to it.createdAt } ?: (null to 0L)
            // (dated after what it is put on, as it will be when it goes: else a copy written meanwhile would hide it)
            made.add(o.copy(content = Rebase.content(o.base, o.content, before, o.fills), createdAt = maxOf(o.createdAt, at + 1)))
        }
        return made
    }

    /** The newest copy in EVENTS of what ITEM replaces, by those whose copies count. */
    private fun newestCopy(events: List<Event>, item: OutboxItem): Event? {
        val d = item.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)
        return events.filter { it.kind == item.kind && (it.pubkey == me || it.pubkey in item.authors) && (d == null || it.tag("d") == d) }
            .maxWithOrNull(compareBy<Event> { it.createdAt }.thenByDescending { it.id })
    }

    private class NotNow(val said: String) : Exception(said)

    /** What is there now: the newest copy (null: none), its CONTENT opened, and the ids of all the relay gave. */
    private class There(val copy: Event?, val content: String?, val ids: Set<String>)

    /**
     * The newest copy of what ITEM replaces, as its relay gives it, read now, signed in and to the end (one that came live proves
     * nothing: the groups relay also sends round what it didn't keep). "None" is an answer; no answer: [NotNow], it waits in the outbox.
     * Where the event is ENCRYPTED for a private group the relay can't say which one it is: the copy held here counts.
     */
    private suspend fun newestThere(item: OutboxItem, encrypted: Boolean): There {
        val got = if (encrypted) synchronized(logLock) { ArrayList(log) } else {
            val r = relay(item.target) ?: throw NotNow("timeout: no relay")
            val d = item.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)
            val f = Filters.of(kinds = listOf(item.kind), authors = (item.authors + me).distinct(), tags = if (d == null) emptyMap() else mapOf("d" to listOf(d)))
            var refused: String? = null
            // (a relay that refuses this account says so, as it would to the write: a member just let in is listed within minutes, SPEC 19.79)
            r.queryAuthed(listOf(f), GroupsHere.READ_MS, tries = 1) { why -> refused = why.takeIf { it.startsWith("restricted") || it.startsWith("blocked") } }
                ?.also { addToLog(it) } ?: throw NotNow(refused ?: MINE_NOT_READ)
        }
        val there = newestCopy(got, item)
        return There(there, there?.let { if (Rebase.toMe(item)) signer.nip44Decrypt(me, it.content) else it.content }, if (encrypted) emptySet() else got.mapTo(HashSet()) { it.id })
    }

    private fun dateAfter(item: OutboxItem, there: There): Long = Rebase.date(item.createdAt, there.copy?.createdAt, clock()) ?: throw NotNow(DATED_AHEAD)

    /** What a whole item is by now, as [sendWhole] left it: written back with it at the end of the pass. */
    private val wholeNow = java.util.concurrent.ConcurrentHashMap<String, OutboxItem>()
    private fun asWhole(o: OutboxItem, now: OutboxItem) = o.copy(content = now.content, base = now.base, onto = now.onto, written = now.written, writtenAt = now.writtenAt)
    private suspend fun keepWhole(item: OutboxItem) {
        wholeNow[item.localId] = item
        enqueueLock.withLock { store.getOutbox(item.localId)?.let { store.putOutbox(asWhole(it, item)) } }
    }

    /**
     * ITEM, replaced whole and written in the clear ([Rebase]): what it changed is put on the newest copy, sent, and read again. Somebody
     * may have written between the read and the write: then the relay keeps the newer one, and says "duplicate:" or even OK.
     * What changed there since the copy this was put on is newer than this change and stands ([Rebase.left]); only what is left of
     * this one goes on it, [WHOLE_ROUNDS] times, and then it waits. Out: the relay has it, or nothing is left.
     *
     * When it isn't known what became of an earlier try (no answer, the app closed): the relay gives that event, it had arrived. It
     * gives a newer one and something of mine is missing there: never arrived, or undone by somebody? Then nothing goes by itself:
     * "Not sent", and Try again puts it on what is there. My pins and settings show no such words anywhere: what is left goes on it.
     */
    private suspend fun sendWhole(given: OutboxItem, signedNow: MutableMap<String, Event>, still: suspend () -> String?, step: (String) -> Unit): SendOutcome {
        var item = given
        var last: Event? = null
        var accepted = false
        try {
            // (an earlier build queued it encrypted)
            if (item.base == null && Rebase.toMe(item)) item = item.copy(content = signer.nip44Decrypt(me, item.content), base = "{}")
            for (round in 0..WHOLE_ROUNDS) {
                step(SendState.STEP_SIGN)
                val there = newestThere(item, encrypted = false)
                val before = item.written.takeIf { last == null } // of an earlier try
                val earlier = there.copy == null || there.copy.createdAt < item.writtenAt
                if (before != null && before in there.ids) { wholeNow.remove(item.localId); return SendOutcome.Ok(null) }
                last?.let { ev ->
                    // (OK, and it isn't readable yet: no newer one is there)
                    if (there.copy?.id == ev.id || (accepted && earlier)) {
                        signedNow[item.localId] = ev; noteOutId(item.localId, ev.id); wholeNow.remove(item.localId)
                        return SendOutcome.Ok(ev)
                    }
                }
                if (before != null && earlier) item = item.copy(onto = null) // it never arrived, and nothing newer did: as the first time
                item.onto?.let { onto ->
                    val left = Rebase.left(Rebase.fields(item.base), Rebase.fields(item.content), Rebase.fields(onto), Rebase.fields(there.content))
                    if (left == null || (there.content != null && Rebase.fields(Rebase.content(item.base, left.toString(), there.content, item.fills)) == Rebase.fields(there.content))) {
                        wholeNow.remove(item.localId)
                        return SendOutcome.Ok(null)
                    }
                    item = item.copy(content = left.toString(), base = item.base ?: "{}", onto = there.content ?: "{}", written = null)
                    if (before != null && !Rebase.toMe(item)) { keepWhole(item.copy(onto = null)); return SendOutcome.Error(CHANGED_MEANWHILE) }
                    keepWhole(item)
                }
                if (round == WHOLE_ROUNDS) break
                val at = dateAfter(item, there)
                val made = Rebase.content(item.base, item.content, there.content, item.fills).let { if (Rebase.toMe(item)) signer.nip44Encrypt(me, it) else it }
                val ev = signer.sign(EventTemplate(item.kind, made, relinked(item.tags), at)).also { setStatus { s -> if (s.signerTrouble) s.copy(signerTrouble = false) else s } }
                item = item.copy(onto = there.content ?: "{}", written = ev.id, writtenAt = ev.createdAt)
                keepWhole(item) // before it goes: the app may be closed before the answer is read
                val out = publish(item.target, ev, step, still)
                if (out is SendOutcome.Error && Outbox.classify(out.message) != ErrorClass.DUPLICATE) {
                    // refused, or it never left: it isn't there
                    if (out.message != "connection closed" && out.message != "timeout: the relay did not answer") keepWhole(item.copy(onto = null, written = null))
                    return out
                }
                last = ev
                accepted = out is SendOutcome.Ok
            }
            keepWhole(item)
            return SendOutcome.Error(NEWER_THERE)
        } catch (e: NotNow) {
            return SendOutcome.Error(e.said)
        } catch (e: SignerTimeout) {
            setStatus { it.copy(signerTrouble = true) }
            return SendOutcome.Error("timeout: the signer did not answer")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return SendOutcome.Error(MINE_NOT_READ) // the copy there can't be opened now: never written over
        }
    }

    /**
     * ITEM went out: its fields leave every older change of the same event that waits or was refused, so that Try again brings back
     * only what nothing newer replaced. One with nothing left is dropped, without a word.
     */
    private suspend fun replacedBy(item: OutboxItem) {
        val base = item.base ?: return
        val dropped = enqueueLock.withLock {
            store.outbox().filter { it.localId != item.localId && it.createdAt < item.createdAt && it.base != null && it.signed == null && Rebase.same(it, item) }.filter { old ->
                val was = Rebase.fields(old.content)
                val left = Rebase.left(Rebase.fields(old.base), was, Rebase.fields(base), Rebase.fields(item.content), item.fills)
                if (left == null) store.dropOutbox(old.localId) else if (left != was) store.putOutbox(old.copy(content = left.toString()))
                left == null
            }
        }
        for (o in dropped) { syncLog.cancelled(o, clock()); trace.forget(o.localId) }
    }

    /**
     * The world with every change to a group that is in the log: [world] is drawn again some 100 ms after something arrives, and a
     * write must not be decided on the one before.
     */
    private fun groupsNow(): World {
        if (groupsDrawn < groupsMoved.get()) rebuild()
        return _world.value
    }

    private fun rebuild() {
        val box = store.outbox()
        val now = clock()
        for (o in box) syncLog.waiting(o, now)
        syncLog.saveIfDue(now)
        // everything is read under the lock: an older reading must never be shown after a newer one
        val w = synchronized(rebuildLock) {
            val moved = groupsMoved.get()
            buildWorld(_world.value).also { _world.value = it; groupsDrawn = moved }
        }
        countOutbox(box)
        askWhoisAbout(w)
        groupsJoined(w)
        privateGroupsMoved(w)
        enc3Groups?.membersMoved()
        if (!localOnly && appGroupsMissing(w)) launchSafely { refreshAppGroups() }
    }

    /** SPEC 19.88: the private groups I'm in (their 8571 / 8572 are asked on the groups relay by `#h`). */
    private fun myPrivateGroups(w: World): List<String> =
        if (enc3Groups == null) emptyList() else w.groups.filter { it.isPrivate && me in it.members }.map { it.id }.sorted()

    @Volatile private var privateSubscribed: List<String> = emptyList()
    private val encSeenLock = Any()
    /** Counts the times groups I came into were forgotten as read ([groupsJoined]). */
    @Volatile private var joinRound = 0
    /** The private groups being read from their start now. */
    private val encGroupReads = java.util.concurrent.ConcurrentHashMap<String, Stream>()

    /** The set changed: the live subscription again, and a group new here read from its start once. */
    /**
     * MSG-115: a closed or private group I came into (again): what was read before says nothing about it, I didn't see it then. It is
     * forgotten as read, and asked from its beginning ([catchUpNewGroups], [privateGroupsMoved]).
     */
    private fun groupsJoined(w: World) {
        if (!started || localOnly || !groupsRead.at.whole) return // (the first whole read brings everything anyway)
        val now = w.allGroups.filter { (it.closed || it.isPrivate) && me in it.members }.map { it.id }.toSet()
        val before = store.get(K_GROUPS_IN)?.split(',')?.filter { it.isNotEmpty() }?.toSet()
        if (now == before) return
        store.set(K_GROUPS_IN, now.joinToString(","))
        val joined = now - (before ?: return)
        if (joined.isEmpty()) return
        // a read of theirs still under way saves neither that it is done nor how far it got: the next one starts at the beginning
        synchronized(encSeenLock) {
            joinRound++
            for (h in joined) { encGroupReads.remove(h)?.at?.reset(); store.remove("$K_CATCH_UP:enc-group:$h") }
            store.set(K_ENC_GROUPS_SEEN, encGroupsSeen().filter { it !in joined }.joinToString(","))
            store.get(K_GROUPS_SEEN)?.let { s -> store.set(K_GROUPS_SEEN, s.split(',').filter { it.isNotEmpty() && it !in joined }.joinToString(",")) }
        }
        privateSubscribed = privateSubscribed - joined
        launchSafely { catchUpNewGroups() }
    }

    private fun privateGroupsMoved(w: World) {
        if (!started || localOnly || enc3Groups == null) return
        val now = myPrivateGroups(w)
        if (now == privateSubscribed) return
        privateSubscribed = now
        enc3Groups?.poke() // messages of a group that just became known as private are judged now
        val r = groupsRelay ?: return
        // also before the relay is up: what is asked then goes out with the connection. Left for later, a world drawn between the start
        // and the connection would leave these groups out of the live subscription until something else asks again
        subscribeLive(Target.GROUPS, r)
        val fresh = now - encGroupsSeen().toSet()
        if (fresh.isEmpty()) return
        launchSafely {
            for (h in fresh) {
                // from its start, page by page; a break goes on where it stopped, at the next look or start (MSG-115)
                val x = Stream("enc-group:$h", Target.GROUPS, 3600, { encIn(listOf(h)) }) { isEnc(it) && it.tag("h") == h }
                synchronized(encSeenLock) { encGroupReads[h] = x }
                var whole = false
                for (wait in listOf(0L, 2_000L, 5_000L, BEHIND_AGAIN_MS, BEHIND_AGAIN_MS)) { // (the first ones: it may not be signed in yet)
                    delay(wait)
                    if (encGroupReads[h] !== x) break // forgotten meanwhile: another read has it
                    if (r.isAuthenticated && readStream(x)) { whole = true; break }
                }
                synchronized(encSeenLock) {
                    if (whole && encGroupReads.remove(h, x)) {
                        store.set(K_ENC_GROUPS_SEEN, (encGroupsSeen() + h).distinct().joinToString(","))
                        store.remove("$K_CATCH_UP:enc-group:$h")
                    }
                }
            }
        }
    }

    // ---- who is who (whois.py): the register says member / agent / guest ------------------------------

    /** New people brought in by a link or as an agent: asked once per session, in one batch. */
    private fun askWhoisAbout(w: World) {
        if (localOnly || noWhois || !started) return
        val fresh = w.guestJoinKeys.filter { askedWhois.add(it) }
        if (fresh.isNotEmpty()) launchSafely { refreshWhois(fresh) }
    }

    /**
     * Asks the register what KEYS are (batched by 500). A key left out holds no active pass: its
     * events decide again. Offline or refused: the answers so far stay, events decide the rest.
     */
    suspend fun refreshWhois(keys: Collection<String>) {
        if (localOnly || noWhois || keys.isEmpty()) return
        askRegister(keys)
    }

    /** [refreshWhois], and whether it answered; what it said is kept with its time ([rolesNow]). */
    private suspend fun askRegister(keys: Collection<String>): Boolean? {
        val wall = System.currentTimeMillis(); val run = Relay.nowMs() // as of the asking, not of the answer
        val got = try {
            api().whois(signer, keys)
        } catch (e: ApiException) {
            if (e.status == 404) noWhois = true
            return null
        } catch (e: IOException) {
            return null
        }
        for (k in keys) rolesSaid[k] = RoleSaid(got[k], wall, run)
        var changed = false
        for (k in keys) {
            val v = got[k]
            if (v == null) { if (kinds.remove(k) != null) changed = true } else if (kinds.put(k, v) != v) changed = true
        }
        if (changed) { groupsMoved.incrementAndGet(); markDirty() }
        // the register says this guest of the device is a member now (a member link, an admin's
        // decision, an accepted request): the guest state goes
        if (kinds[me] == "member" && _guest.value != null) becameMember(null)
        return true
    }

    /**
     * A profile or a members list opened: what the register says about these people now, and
     * belfry.json revalidated (at most every 30 s; agents and admins live there).
     */
    suspend fun recheckPeople(keys: Collection<String>) {
        if (localOnly) return
        val ask = keys.filter { it in _world.value.guestJoinKeys || kinds.containsKey(it) }
        refreshWhois(ask)
        val now = System.currentTimeMillis()
        if (now - lastRecheck > RECHECK_MS) { lastRecheck = now; refreshCommunity() }
    }

    private fun markDirty() { dirty.trySend(Unit) }

    private fun countOutbox(box: List<OutboxItem> = store.outbox()) {
        // a receipt is in no unsent count (receipts.md §3: a failure is silent)
        val queued = box.count { it.status == OutboxStatus.QUEUED && !it.isReceipt }
        val failed = box.count { it.status == OutboxStatus.FAILED && !it.isReceipt }
        val unsent = box.count { it.dm == null && it.status == OutboxStatus.FAILED && it.error == sh.belfry.core.enc.EncDeviceText.NOT_SENT }
        val going = if (goingIds.isEmpty()) 0 else box.count { it.localId in goingIds && it.status == OutboxStatus.QUEUED }
        setStatus { it.copy(queued = queued, failed = failed, unsent = unsent, going = going) }
    }

    private fun setStatus(f: (Status) -> Status) {
        while (true) {
            val old = _status.value
            if (_status.compareAndSet(old, f(old))) return
        }
    }

    /** The current time (Unix seconds) as this session sees it; pass it to `World` functions that take `now`. */
    fun now(): Long = clock()

    /** ASKED: how they came, for the relay's own copies ([RelayCopies.came]). */
    private fun addToLog(events: List<Event>, asked: Long = RelayCopies.EARLIER) {
        try { putInLog(events, asked) } catch (e: Exception) { groupsHere.refused(events); listsComing.refused(events); throw e }
    }

    private fun putInLog(events: List<Event>, asked: Long) {
        if (events.isEmpty()) return
        val fresh = store.addEvents(events)
        // the groups' settings also when the store has them and the log doesn't (yet: another thread is just putting them there)
        val metas = events.filter { it.kind == 39000 || it.kind == 39002 }
        val moved = synchronized(logLock) {
            val added = (fresh + metas).filter { logIds.add(it.id) }
            log.addAll(added)
            val decided = relayCopies.came(events.filter { it.id in logIds }, asked)
            (added.any { it.kind in GROUP_STATE_KINDS } || decided).also { if (it) groupsMoved.incrementAndGet() }
        }
        groupsHere.stored(metas)
        events.filter { it.kind == 39002 }.let { l -> if (l.isNotEmpty()) listsComing.stored(synchronized(logLock) { l.filter { it.id in logIds } }) }
        if (moved && events.any { it.kind in RelayCopies.KINDS }) askWhichCopy()
        if (fresh.isEmpty()) { if (moved) markDirty(); return }
        syncLog.received(fresh, clock())
        liveDiag.received(fresh)
        dm.offer(fresh)
        readSync.offer(fresh)
        pinSync.offer(fresh)
        receipts.offer(fresh)
        // a correspondent's (or my own) roster or anchor arrived live: that person's chain read again, debounced (N3)
        if (sealed != null) for (e in fresh) {
            val who = when {
                e.kind == sh.belfry.core.sealed.Roster.KIND -> e.tag("p")
                e.kind == 30078 && e.tag("d") == sh.belfry.core.sealed.Anchor.D -> e.pubkey
                else -> null
            } ?: continue
            sealedChainMoved(who)
        }
        // a key hand-over to this device (sealed §5.5)
        val device = sealed?.device?.pubkey
        if (device != null) for (w in fresh) if (w.kind == 1059 && w.hasTag("p", device)) launchSafely { sealed?.onDeviceWrap(w) }
        // format 3: device lists kept (regular events, never pruned) and this device's place on mine looked at again
        // a held send is decided again the moment new lists arrive (the lead, 2026-12-14)
        enc3?.let { e -> if (e.offer(fresh)) launchSafely { e.check(); if (dm.hasHeld() || dm.hasKept3()) dm.process() } }
        // format 3, private groups (SPEC 19.88): their envelopes and messages judged; new lists may settle waits
        enc3Groups?.let { g -> if (!g.offer(fresh) && fresh.any { it.kind == sh.belfry.core.enc.Enc.LIST }) g.poke() }
        if (fresh.any { e -> e.kind != sh.belfry.core.receipts.Receipts.KIND_GROUP && e.kind != sh.belfry.core.receipts.Receipts.KIND_PRIVATE && !(e.kind == 30078 && e.tag("d")?.startsWith("belfry:receipt:") == true) }) {
            markDirty()
        }
        if (fresh.any { it.kind == 1059 || it.kind == 4 || it.kind == sh.belfry.core.enc.Enc.MSG }) launchSafely { dm.process(); resubscribeIfSealedGrew(); encPartners() }
    }

    /** What the relay was asked to decide on, on which connection: once each ([Enc3Groups.ready] asks again itself). */
    private val copiesAsked = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Set<String>>>()
    private val copiesAsking = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Two copies of one second: the relay is asked which one it holds. */
    private fun askWhichCopy() {
        val key = groupsRelayKey ?: return
        val r = groupsRelay ?: return
        if (localOnly || relayCopies.undecided(key).isEmpty() || !copiesAsking.compareAndSet(false, true)) return
        launchSafely {
            try {
                while (r.isAuthenticated) {
                    delay(COPIES_MS) // (what comes in the same moment is asked for together)
                    val on = r.socketsMade
                    val now = relayCopies.undecided(key).filter { (h, ids) -> copiesAsked[h] != on to ids }
                    if (now.isEmpty()) break
                    for (some in now.entries.chunked(100)) {
                        val asked = relayCopies.asking()
                        val got = r.queryAuthed(listOf(Filters.of(kinds = RelayCopies.KINDS.toList(), tags = mapOf("d" to some.map { it.key }))), PAGE_MS, tries = 1) ?: return@launchSafely
                        addToLog(got, asked)
                        for ((h, ids) in some) copiesAsked[h] = on to ids
                    }
                }
            } finally { copiesAsking.set(false) }
            // (one that came in just as this ended)
            if (r.isAuthenticated && relayCopies.undecided(key).any { (h, ids) -> copiesAsked[h] != r.socketsMade to ids }) askWhichCopy()
        }
    }

    /** Background work that stop() cancels (the review's 9: a task asleep must not write after sign-out). */
    private fun launchSafely(block: suspend () -> Unit) {
        if (stopped) return
        val job = scope.launch(Dispatchers.Default) {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* next wake-up tries again */ }
        }
        synchronized(jobs) { jobs += job }
        job.invokeOnCompletion { synchronized(jobs) { jobs.remove(job) } }
    }

    /** The people of my sealed conversations (their chains on the live subscription). */
    private fun sealedPeers(): List<String> = sealed?.sealedSince?.keys?.flatMap { sh.belfry.core.mail.MailThreads.peers(it) }?.filter { it != me }?.distinct().orEmpty()

    private suspend fun intake() {
        while (scope.isActive) {
            val first = incoming.receive()
            val batch = arrayListOf(first)
            while (batch.size < 1000) batch.add(incoming.tryReceive().getOrNull() ?: break)
            // the phone may refuse a write (its storage is full): nothing of it is held in memory either, no mark moves over it, and it
            // is asked for again; the app goes on taking in what comes
            try { addToLog(batch.filterIsInstance<Incoming.Ev>().map { it.e }, RelayCopies.LIVE) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { notKept = true }
            val groupsEose = batch.filterIsInstance<Incoming.Eose>().filter { it.target == Target.GROUPS }
            if (groupsEose.isNotEmpty()) onGroupsEose(groupsEose.any { it.authed })
            // (an answer given before the sign-in the relay wants shows only what is public: never "no read state there")
            if (batch.any { it is Incoming.Eose && it.target == Target.MAIN && (it.authed || mainRelay?.wantsSignIn != true) }) { readSync.relayAnswered(); pinSync.relayAnswered() }
            for (e in batch.filterIsInstance<Incoming.Eose>()) if (e.authed && !localOnly) liveAnswered(e.target, e.many)
            if (notKept && !localOnly) launchSafely { delay(BEHIND_AGAIN_MS); readBehind() }
        }
    }

    // ---- nothing is missed by a break (MSG-115) -----------------------------------------------------------

    /** One stream read whole once, then from where the last finished read ended. */
    private inner class Stream(val key: String, val target: Target, val overlap: Long, val filter: () -> JsonObject?, val mine: (Event) -> Boolean) {
        val at = CatchUp(overlap, { store.get("$K_CATCH_UP:$key") }, { if (!stopped) store.set("$K_CATCH_UP:$key", it) })
    }

    private fun isEnc(e: Event) = e.kind == sh.belfry.core.enc.Enc.KEY || e.kind == sh.belfry.core.enc.Enc.MSG
    private fun encIn(h: List<String>): JsonObject = Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.KEY, sh.belfry.core.enc.Enc.MSG), tags = mapOf("h" to h))

    /** My encrypted messages with people, and their keys. */
    private val encPeople by lazy { Stream("enc-people", Target.MAIN, 3600, { if (enc3 == null) null else Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.KEY, sh.belfry.core.enc.Enc.MSG), tags = mapOf("p" to listOf(me))) }) { isEnc(it) && it.tag("h") == null && it.hasTag("p", me) } }
    init { peopleRead = { encPeople.at.whole } }
    /** The private groups read from their start already ([K_ENC_GROUPS_SEEN]). */
    private val encGroupsRead by lazy { Stream("enc-groups", Target.GROUPS, 3600, { encGroupsSeen().filter { it in privateSubscribed }.takeIf { it.isNotEmpty() && enc3Groups != null }?.let { encIn(it) } }) { isEnc(it) && it.sig.isNotEmpty() && it.tag("h") != null } }
    private val groupsRead by lazy { Stream("groups", Target.GROUPS, 3600, { Filters.of(kinds = KINDS_GROUPS) }) { it.kind in KINDS_GROUPS } }
    private val mainRead by lazy {
        listOf(
            Stream("main", Target.MAIN, 3600, { Filters.of(kinds = KINDS_MAIN) }) { it.kind in KINDS_MAIN },
            Stream("profiles", Target.MAIN, 3600, { Filters.of(kinds = listOf(30078), tags = mapOf("d" to listOf(World.PROFILE_D))) }) { it.kind == 30078 && it.hasTag("d", World.PROFILE_D) },
            Stream("wraps", Target.MAIN, 3 * 86400L, { Filters.of(kinds = listOf(1059), tags = mapOf("p" to listOf(me))) }) { it.kind == 1059 && it.hasTag("p", me) },
            Stream("old-in", Target.MAIN, 3600, { Filters.of(kinds = listOf(4), tags = mapOf("p" to listOf(me))) }) { it.kind == 4 && it.hasTag("p", me) },
            Stream("old-out", Target.MAIN, 3600, { Filters.of(kinds = listOf(4), authors = listOf(me)) }) { it.kind == 4 && it.pubkey == me },
        )
    }
    /** What the live subscription of T can bring up to date by itself (its filters start at these streams' [CatchUp.since]). */
    private fun liveStreams(t: Target): List<Stream> = if (t == Target.GROUPS) listOf(groupsRead) else mainRead

    private fun encGroupsSeen(): List<String> = store.get(K_ENC_GROUPS_SEEN)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()

    /** The live subscription of T answered whole: its streams are up to date, unless the answer may be cut or one was never read whole: read then. */
    private fun liveAnswered(t: Target, many: Boolean) {
        if (notKept) { liveStreams(t).forEach { behindCut.add(it.key) }; readBehind(); return }
        val now = clock()
        for (x in liveStreams(t)) if (!many && x.at.since() != null) x.at.answered(minOf(latest(x.mine), now))
        if (many || liveStreams(t).any { !it.at.whole }) readBehind()
    }

    private val readingBehind = java.util.concurrent.atomic.AtomicBoolean(false)
    private val readBehindAgain = java.util.concurrent.atomic.AtomicBoolean(false)
    /** After a break: no new try before this ([Relay.nowMs]), but for a new sign-in. */
    @Volatile private var behindHold = 0L
    private val behindTimer = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * What is missing of each stream, private messages first, one read at a time with a pause between pages (every device of a
     * person starts after an update). What broke off goes on where it stopped, a minute later or at the next sign-in.
     */
    private fun readBehind(encAlways: Boolean = false) {
        if (localOnly || stopped) return
        if (encAlways) { encDue = true; behindHold = 0 } // a new sign-in
        val hold = behindHold - Relay.nowMs()
        if (hold > 0) {
            if (behindTimer.compareAndSet(false, true)) launchSafely { try { delay(behindHold - Relay.nowMs()) } finally { behindTimer.set(false) }; readBehind() }
            return
        }
        readBehindAgain.set(true)
        if (!readingBehind.compareAndSet(false, true)) return
        launchSafely {
            var ok = true
            try {
                while (readBehindAgain.getAndSet(false)) {
                    ok = true
                    val lost = notKept
                    if (lost) { encDue = true; (listOf(groupsRead) + mainRead).forEach { behindCut.add(it.key) } }
                    val enc = encDue
                    encDue = false
                    if (enc || !encPeople.at.whole) { if (!readStream(encPeople)) { ok = false; encDue = true } }
                    if (enc || !encGroupsRead.at.whole) { if (!readStream(encGroupsRead)) { ok = false; encDue = true } }
                    for (x in listOf(groupsRead) + mainRead) if (!x.at.whole || behindCut.remove(x.key)) if (!readStream(x)) { ok = false; behindCut.add(x.key) }
                    if (lost && ok) notKept = false
                }
            } finally { readingBehind.set(false) }
            // a read that broke off isn't started again by what it has just stored (new groups, new subscriptions): only after a pause,
            // or on a new sign-in
            if (!ok) behindHold = Relay.nowMs() + BEHIND_AGAIN_MS
            if (!ok || readBehindAgain.get()) readBehind()
        }
    }
    @Volatile private var encDue = false
    /** Something live could not be written on this phone: no live answer moves a mark until every stream was read again. */
    @Volatile private var notKept = false
    /** Streams whose live answer may have been cut. */
    private val behindCut: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** True: read whole (or nothing to read here). */
    private suspend fun readStream(x: Stream): Boolean {
        val r = relay(x.target) ?: return true
        val f = x.filter() ?: return true
        if (!r.isAuthenticated) return true // its sign-in starts it
        // what a hole held is unread only when newer than my own read mark there; nothing here ever notifies
        return try { x.at.run(clock, { since, until -> r.queryKnown(listOf(JsonObject(f + buildMap<String, kotlinx.serialization.json.JsonElement> { put("since", JsonPrimitive(since)); if (until != null) put("until", JsonPrimitive(until)); put("limit", JsonPrimitive(Paging.PAGE)) })), PAGE_MS) },
            { events -> addToLog(events) }, { delay(BEHIND_PAUSE_MS) }) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false } // (not written here: the mark and the place stay)
    }

    private suspend fun onGroupsEose(authed: Boolean) {
        setStatus { it.copy(access = AccessState.IN) }
        // Only an answer given after NIP-42 is the member's whole view (chat 458704e): an earlier one
        // holds only public events, and taking its newest as "caught up" left out every older
        // members-only event (other channels' 39000s, an old agreement) on the next catch-up.
        if (authed) {
            if (groupsFullAsked) { groupsFullAsked = false; store.set(K_GROUPS_FULL, "1") }
            val kinds = KINDS_GROUPS.toSet()
            store.set(K_GROUPS_MARK, latest { it.kind in kinds }.toString())
            // absence counts only against the member's whole view, never a public-only answer
            launchSafely { checkPresence() }
            launchSafely { catchUpNewGroups() }
            launchSafely { readExpenses() }
        }
    }

    /** The version that knows expenses asks for them once from the beginning: the reading mark has moved past them (docs/expenses.md §8). */
    private suspend fun readExpenses() {
        val r = groupsRelay ?: return
        if (store.get(K_EXPENSES) != null) return
        val got = Paging.all { f -> r.queryKnown(listOf(f), PAGE_MS) }(Filters.of(kinds = listOf(sh.belfry.core.model.Expenses.RECORD)))
        addToLog(got.events)
        if (got.complete) store.set(K_EXPENSES, "1")
    }

    /**
     * SPEC 19.30: asks the groups relay whether it still has the channels and groups this device
     * knows (at most once a minute; never as a guest or in guest mode: the relay shows a guest only
     * their own channels). An answer counts only when it names #general.
     */
    suspend fun checkPresence(force: Boolean = false, extra: List<String> = emptyList()) {
        val r = groupsRelay ?: return
        if (reading || _world.value.amGuest) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPresence < 60_000) return
        lastPresence = now
        val w0 = _world.value
        val made = synchronized(createdHere) { HashMap(createdHere) }
        val ids = (w0.presenceCandidates() + extra).distinct().filter { w0.presenceAskable(it, clock(), made) }
        var absent = groupsAbsent
        var changed = false
        for (q in GroupPresence.questions(ids)) {
            // its metadata and its own 9007 / 9002 / 9008; only an answer that ends with EOSE after AUTH counts
            // (SPEC 19.91: a REQ before AUTH holds only the public part, and a CLOSED is no answer: never "absent")
            // each question page by page: the groups relay cuts an answer at 1000 events, and a quiet group left out of a cut one
            // would look deleted (MSG-115)
            val there = pagesAuthed(r, Filters.of(kinds = listOf(39000), tags = mapOf("d" to q))) ?: continue
            val told = pagesAuthed(r, Filters.of(kinds = listOf(9007, 9002, 9008), tags = mapOf("h" to q.filter { it != "general" }))) ?: continue
            val answer = there + told
            val next = _world.value.presenceAfter(q, answer, absent) ?: continue
            addToLog(answer)
            if (next != absent) { absent = next; changed = true }
        }
        if (!changed) return
        groupsAbsent = absent
        store.set(K_ABSENT, JsonObject(absent.mapValues { JsonPrimitive(it.value) }).toString())
        rebuild()
    }

    /** Everything R holds for FILTER, page by page to an empty one ([Relay.queryAuthed]: signed in, ended by the relay); null: not known. */
    private suspend fun pagesAuthed(r: Relay, filter: JsonObject): List<Event>? {
        val got = LinkedHashMap<String, Event>()
        var until: Long? = null
        while (true) {
            val page = r.queryAuthed(listOf(JsonObject(filter + buildMap<String, kotlinx.serialization.json.JsonElement> { put("limit", JsonPrimitive(Paging.PAGE)); until?.let { put("until", JsonPrimitive(it)) } })), tries = 2) ?: return null
            if (page.isEmpty()) return got.values.toList()
            val fresh = page.count { got.put(it.id, it) == null }
            val oldest = page.minOf { it.createdAt }
            until = if (fresh == 0 && oldest == until) oldest - 1 else oldest // (several can share a second)
        }
    }

    /** Waits until everything that arrived is decrypted and [world] is rebuilt (tests, screenshots, the demo). */
    suspend fun settle() = withContext(Dispatchers.Default) {
        dm.process()
        rebuild()
    }

    // ---- lifecycle ---------------------------------------------------------------------------------

    /** Connects (or, in the demo, makes sure there is a #general) and starts sending the outbox. Call once. */
    private val namedThisStart = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * docs/encrypted.md §29 (ENC-17): my session carries the phone's model ("Pixel 8"). Once per app start, when the name
     * the belfry last took differs: `POST /sessions/device` signed by this device's client key, always with my account
     * key. Kept on 200, and on answers that won't change (422; 409 unsupported, e.g. a belfry on Odoo's register; 409
     * not_chat); 404, 429, 503 or no answer are tried again at the next start. Silent.
     */
    private suspend fun nameMySession() {
        val want = sh.belfry.core.net.DeviceModel.name ?: return
        val device = deviceKey() ?: return
        if (localOnly || stopped || store.get(K_DEVICE_NAMED) == want) return
        if (!namedThisStart.compareAndSet(false, true)) return
        val api = try { api() } catch (e: Exception) { return }
        val answer = try { api.nameSession(device, want, me) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 0 to "" }
        if (api.nameSettled(answer) && !stopped) store.set(K_DEVICE_NAMED, want)
    }

    fun start() {
        if (started || stopped) return
        started = true
        if (todoMoves.waiting.isNotEmpty()) launchSafely { todoMoves.finish() } // CH-109: a move this device was in the middle of
        if (!localOnly) launchSafely { _format3Here.value = encFormat.state().format == 3 } // the vault: off the main thread
        // SPEC 19.94: the groups relay's key from its NIP-11 document, now and whenever due (never blocks a screen)
        if (!localOnly) launchSafely { while (!stopped) { refreshRelayKey(); delay(RELAY_KEY_LOOK_MS) } }
        if (!localOnly) launchSafely { events.refreshCohostInvites() } // my pending invitations to co-host (docs/checkin.md)
        // format 3: wire enc3 and offer stored lists/keys BEFORE the first dm.process() so stored
        // 8572s open immediately without firing spurious missing-key queries on startup
        // what is kept couldn't be read at the first look: tried again, and for good after a while (Enc3.readStore)
        if (enc3?.storeRead == false) launchSafely { while (!stopped && enc3?.storeRead == false) { delay(storeRetryMs); enc3?.storeReady() }; requestFlush() }
        enc3?.let { e ->
            e.onKeys = { launchSafely { dm.keysArrived(); enc3Groups?.poke() } }
            val d = enc3Devices // SPEC 19.85: its hooks on Enc3 before the first offer
            e.offer(synchronized(logLock) { log.filter { it.kind == sh.belfry.core.enc.Enc.LIST || it.kind == sh.belfry.core.enc.Enc.KEY || it.kind in sh.belfry.core.enc.Enc.PACK..sh.belfry.core.enc.Enc.ANSWER } })
            e.setFormat3(encFormat.state().format == 3)
            e.check() // before belfry.json is read again: under which key this device is listed (§16.6)
            // SPEC 19.88: the private groups' envelopes and messages kept in the store, judged again
            enc3Groups?.offer(synchronized(logLock) { log.filter { (it.kind == sh.belfry.core.enc.Enc.KEY || it.kind == sh.belfry.core.enc.Enc.MSG) && it.sig.isNotEmpty() && it.tags.any { t -> t.isNotEmpty() && t[0] == "h" } } })
            d?.refresh()
        }
        launchSafely { dm.process() }
        if (localOnly) {
            setStatus { it.copy(access = AccessState.IN) }
            launchSafely {
                if (synchronized(logLock) { log.none { it.kind == 39000 } }) send(Actions.createGeneral(community.name))
                flush()
            }
            return
        }
        for (t in Target.entries) {
            val r = relay(t) ?: continue
            r.authSigner = signer
            r.signInExpected = r.url.startsWith("wss://") // the belfry's own relays always ask (a test's plain ws:// one is believed once it did)
            r.redialWhenRefused = true // a refused sign-in is tried again after 30 s, 2 min, then every 5 min (never the signer's relay)
            r.onEvent = { _, e -> if (!typingEngine.offer(e)) incoming.trySend(Incoming.Ev(e)) } // typing: live only, never stored
            if (t == Target.GROUPS) {
                r.onReceipt = { e -> if (e.kind == 39000) groupsHere.arrived(listOf(e)) else listsComing.arrived(e) }
                r.onInvalid = { e -> if (e.kind == 39000) groupsHere.dropped(e) else listsComing.dropped(e) }
            }
            r.known = { id -> synchronized(logLock) { id in logIds } }
            r.onEose = { sub ->
                if (isLiveSub(sub)) {
                    if (r.received(sub) >= CUT_FROM) manyHere[t.ordinal].set(true)
                    // every chunk must have answered; "authed" only when every chunk's answer came after NIP-42
                    val authedAll = liveChunks[t.ordinal].eose(sub, r.isAuthenticated || r.authSigner == null || localOnly)
                    if (authedAll != null) {
                        reopens[t.ordinal] = 0; refusals[t.ordinal] = 0
                        // (as many as this on one of its questions: the relay may have stopped at its own limit)
                        val many = manyHere[t.ordinal].getAndSet(false)
                        if (many) liveStreams(t).forEach { behindCut.add(it.key) }
                        incoming.trySend(Incoming.Eose(t, authedAll, many))
                    }
                }
            }
            r.onClosed = { sub, reason ->
                if (t == Target.GROUPS) noteRefusal(reason)
                if (reason.startsWith("auth-required") || reason.startsWith("restricted")) lookRemoved() // SPEC 19.85
                if (isLiveSub(sub)) { liveDiag.closedLive(t.key, reason); reopen(t, reason, sub) }
            }
            r.onAuthRefused = { reason ->
                if (t == Target.GROUPS) noteRefusal(reason)
                lookRemoved() // a relay refused my session: was this device removed? (SPEC 19.85)
            }
            r.onAuthenticated = {
                behindHold = 0L // (a new connection: what broke off may go on now)
                if (t == Target.GROUPS && encWriteFormat() != 1) groupsHere.ask()
                if (t == Target.GROUPS) askWhichCopy()
                // sealed: first device / request again when AUTH lands late (64a07fa); chains before the flush
                if (t == Target.MAIN) sealed?.trace("auth (session)")
                if (t == Target.MAIN && sealed != null) launchSafely { sealedStart(); requestFlush() } else requestFlush()
                if (t == Target.MAIN && enc3 != null) launchSafely { enc3CatchUp() }
                if (t == Target.GROUPS && enc3 != null) readBehind(encAlways = true)
                if (t == Target.MAIN) lookRemoved(force = true) // SPEC 19.85: my list can be read whole now
                if (t == Target.MAIN && dm.hasHeld()) launchSafely { dm.process() }
                if (t == Target.MAIN) launchSafely { nameMySession() } // §29: the phone's model on my session
            }
            r.onConnected = { requestFlush() }
            r.onDisconnect = {
                if (t == Target.MAIN) { sealed?.trace("disconnect (session)"); sealed?.connectionLost() } // knowledge needs a live connection (c233eec)
                subscribeLive(t, r) // catch up from the last event seen
            }
            subscribeLive(t, r)
            jobs += scope.launch { r.state.collect { s ->
                val failing = Target.entries.any { relay(it)?.signInFailing == true }
                setStatus { (if (t == Target.GROUPS) it.copy(groups = s) else it.copy(main = s)).copy(signInFailing = failing) }
            } }
            if (_status.value.online) r.keepConnected()
        }
        connections.start()
        typingEngine.start()
        jobs += scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(WATCHDOG_MS)
                if (_status.value.online) for (t in Target.entries) relay(t)?.let { if (!it.isUp) it.wake() }
                if (store.outbox().any { it.status != OutboxStatus.FAILED }) requestFlush()
                // a guest's session has no format-3 look of its own: what waits for the belfry's word (§25) is decided again here
                if (enc3 == null && _status.value.online && dm.hasHeld()) try { dm.process() } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { }
            }
        }
        launchSafely { refreshCommunity() }
        // format 3 (SPEC 19.82): my place on my list, looked at every 5 s for the
        // first 70 s (the 60 s of §3) and every 30 s after
        enc3?.let { e ->
            val d = enc3Devices
            launchSafely { encPartners() }
            launchSafely { d?.readNames() }
            lookRemoved(force = true) // the app starts
            jobs += scope.launch(Dispatchers.Default) {
                var n = 0
                while (isActive) {
                    delay(if (n++ < 14) 5_000L else 30_000L)
                    try { if (_status.value.online) e.tick() else e.check() } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { }
                    // SPEC 19.85: asked again (24 h, a new device of mine), packs waiting for whole lists; removed? every 5 minutes
                    try { if (_status.value.online) d?.tick() } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { }
                    if (_status.value.online && System.currentTimeMillis() - removedLookMs > 5 * 60_000L) lookRemoved(force = true)
                    // format 3: held messages and waiting incoming 8572s decided again (a person's device came, my list arrived…)
                    try { if (_status.value.online && (dm.hasHeld() || dm.hasKept3())) dm.process() } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { }
                    enc3Groups?.poke() // SPEC 19.88: group messages waiting on lists judged again
                }
            }
        }
        // sealed conversations: the 6-hour upkeep (gone sessions, ready, my unanchored roster)
        if (sealed != null) jobs += scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(SEALED_UPKEEP_MS)
                try { if (!v1Stopped() && sealed?.mine == sh.belfry.core.sealed.SealedEngine.Mine.IN_HEAD) sealed?.upkeep() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
            }
        }
        // requests from my new devices (the Allow prompt) and device lines: looked at every two minutes
        if (sealed != null) jobs += scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(sealedPollMs)
                try {
                    if (_status.value.online && !v1Stopped()) {
                        val e = sealed
                        when (e?.mine) {
                            sh.belfry.core.sealed.SealedEngine.Mine.UNKNOWN -> sealedStart()
                            sh.belfry.core.sealed.SealedEngine.Mine.WAITING -> { e.askAgain(linkSecret, force = false); encryption.refresh() } // every 24 h (§5.2); AUTH asks once per connection
                            sh.belfry.core.sealed.SealedEngine.Mine.IN_HEAD -> {
                                resubscribeIfSealedGrew()
                                // in the head but a rotation's hand-over missed: ask too (N4); my chain read first
                                e.refresh(me)
                                if (e.inHeadWithoutKey) e.askAgain(linkSecret, force = true)
                                e.checkJoiners()
                                writeNameOnce(e); encryption.refresh()
                            }
                            else -> {}
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
            }
        }
        // a guest on this device: is that still so? (a member link, an admin, an accepted request)
        if (_guest.value != null) launchSafely { refreshWhois(listOf(me)) }
        requestFlush()
    }

    private val reopens = IntArray(Target.entries.size)
    /** Refusals that can pass (a rate limit, the community relay's whitelist) since the last whole answer, per relay. */
    private val refusals = IntArray(Target.entries.size)

    /**
     * The relay ended the live subscription: without a new one nothing arrives until a restart
     * (web sync.ts, 2026-11-11). What happens is [Reopen.how] (SPEC 19.79): an ordinary close is
     * opened again while the socket lives, 2 s later (then 4, 8… up to a minute if the relay keeps
     * closing it); a rate limit, and the community relay's "restricted: pubkey not in whitelist",
     * after 2 s doubling to 2 minutes; a refusal about membership never (the groups relay's: the
     * register is asked, [noteRefusal]). `auth-required` is not handled here: the relay asks for
     * NIP-42 and the subscriptions are sent again after it.
     */
    private fun reopen(t: Target, reason: String, sub: String = SUB) {
        val ms = when (Reopen.how(t == Target.MAIN, reason)) {
            Reopen.How.NEVER -> return
            Reopen.How.SOON -> Reopen.soonMs(reopens[t.ordinal].also { reopens[t.ordinal] = minOf(it + 1, 5) })
            Reopen.How.BACKED_OFF -> Reopen.backedOffMs(refusals[t.ordinal].also { refusals[t.ordinal] = minOf(it + 1, 6) })
        }
        scope.launch(Dispatchers.Default) {
            delay(ms)
            val r = relay(t) ?: return@launch
            if (!stopped && r.isUp && _status.value.access != AccessState.REFUSED) { reopenLivePart(t, r, sub); liveDiag.reopened(t.key) }
        }
    }

    /**
     * Every socket (groups, main, the signer's) is asked at once; the dead are dropped and opened
     * again now; then the signer is said hello to ahead of the next send, and what waits goes.
     */
    private fun checkConnections(catchUp: Boolean = false) {
        launchSafely {
            connections.checkAll()
            if (catchUp) catchUpOnReturn()
            requestFlush()
            (signer as? BunkerSigner)?.warm()
        }
    }

    /** A wake-up: the app is back in the foreground. Checks every socket, reconnects now and sends what waits. */
    fun wake() {
        connections.foreground = true
        if (!started || stopped || localOnly) return
        if (_status.value.online) {
            checkConnections(catchUp = true)
            readSync.wake()
            pinSync.wake()
            receipts.settings.wake()
        }
        launchSafely { dm.process() }
        lookRemoved() // back in the foreground (SPEC 19.85)
        requestFlush()
        if (_status.value.online) launchSafely { events.refreshCohostInvites() }
        // belfry.json again, at most every 5 minutes (SRV-78: a moved relay is seen without a restart)
        if (_status.value.online && clock() - belfryJsonAskedAt >= BELFRY_JSON_EVERY_S) launchSafely { if (readBelfryJson()) markDirty() }
    }

    /**
     * Back in the foreground (SPEC 19.79; web af8e002, Xavier 2026-11-23): whatever the socket check
     * said, each relay whose socket lives gets a fresh subscription from the last event received
     * (the catch-up mark of [filters]; an hour's overlap, gift wraps three days), so what came while
     * the app slept arrives even when the socket survived and the relay dropped or never delivered
     * the live one. A dead socket was dropped by the check: it subscribes again when it reconnects.
     * Once per 2 s (a foreground, a network change and "Check again" can come together).
     */
    private fun catchUpOnReturn() {
        val now = Relay.nowMs()
        if (caughtUp && now - caughtUpAt < CATCH_UP_GAP_MS) return
        caughtUpAt = now
        caughtUp = true
        for (t in Target.entries) { val r = relay(t) ?: continue; if (r.isUp) subscribeLive(t, r) }
        if (mainRelay?.isUp == true && enc3 != null) launchSafely { enc3CatchUp() }
    }
    @Volatile private var caughtUpAt = 0L
    @Volatile private var caughtUp = false

    /** The app went to the background: quiet sockets are no longer asked (the system decides now). */
    fun background() { connections.foreground = false; members.flushHeld(); events.flushCohostHeld() }

    /** Work that outlives a screen (a decision held for Undo, UI-78), on the session's scope. */
    internal fun launch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): kotlinx.coroutines.Job = scope.launch(block = block)

    /**
     * The device's connectivity changed (online or not; also a new network while online, Wi-Fi to
     * mobile: the old sockets are dead then). Offline drops the sockets (they are dead anyway).
     */
    fun setOnline(online: Boolean, networkChanged: Boolean = false) {
        val was = _status.value.online
        if (was && !online) offlineSince = now() else if (online) offlineSince = null
        if (was != online) setStatus { it.copy(online = online) }
        if (!started || stopped || localOnly) return
        if (!online) {
            if (was) {
                for (t in Target.entries) relay(t)?.stop()
                (signer as? BunkerSigner)?.relay?.stop()
            }
            return
        }
        if (!was) {
            for (t in Target.entries) { val r = relay(t) ?: continue; subscribeLive(t, r); r.keepConnected() }
            (signer as? BunkerSigner)?.relay?.keepConnected()
            launchSafely { events.refreshCohostInvites() }
        } else if (networkChanged) {
            // Wi-Fi <-> cellular handoff: drop stale sockets immediately instead of waiting for probe timeouts
            for (e in connections.all) if (e.relay.isUp) e.relay.drop()
        }
        trace.restart()
        readSync.wake()
        pinSync.wake()
        receipts.settings.wake()
        checkConnections()
        requestFlush()
    }

    /**
     * "Retry" on a message that is not out after 30 s: every socket checked now, the backoff
     * forgotten, a fresh 30 s, and a pass at once.
     */
    suspend fun sendNow() {
        if (stopped) return
        retryStep = 0
        trace.restart()
        if (!localOnly && _status.value.online) {
            connections.checkAll()
            (signer as? BunkerSigner)?.warm()
        }
        flush()
    }

    /** What About Belfry → Diagnostics shows (copyable): each socket's state, then the last sends' timing. No content, no keys. */
    fun diagnostics(): String = buildString {
        append("Connections\n")
        if (localOnly) append("demo: no network\n")
        for (e in connections.all) {
            val q = e.relay.quietMs()
            append("${e.role}: ${e.relay.state.value.name.lowercase()}" + (if (q > 0) ", quiet ${SendTrace.secs(q)}" else "") + ", " + signInWords(e.relay) + "\n")
        }
        append("online: ${_status.value.online}, foreground: ${connections.foreground}\n")
        groupsReadMs?.let { append("groups' settings read on this connection in ").append(it).append(" ms\n") }
        if (!localOnly && _guest.value == null) append(enc3?.storeWords() ?: "encryption keys: no place to keep them on this phone").append('\n')
        store.get(sh.belfry.core.dm.DirectMessages.K_BACK_COUNT)?.let { append("private messages hidden by an earlier version that came back: ").append(it).append('\n') }
        if (caughtUp) append("caught up on return: ${SendTrace.secs(Relay.nowMs() - caughtUpAt)} ago\n")
        // MSG-105 (the lead, 2026-12-14): the live subscriptions' CLOSED, what arrived encrypted and when, my notes' sends
        for (l in liveDiag.lines(listOf(Target.MAIN.key, Target.GROUPS.key))) append(l).append('\n')
        append("\nLast sends\n")
        val l = trace.lines()
        if (l.isEmpty()) append("none yet\n") else l.forEach { append(it).append('\n') }
    }

    /** A relay's NIP-42 state for Diagnostics (SPEC 19.91; web c8703b4): signed in or not, and the relay's last answer. */
    private fun signInWords(r: Relay): String {
        val n = r.signIn
        val ago = n?.let { " " + SendTrace.secs(maxOf(0, System.currentTimeMillis() - it.atMs)) + " ago" }.orEmpty()
        return when {
            r.isAuthenticated -> "signed in" + ago
            n == null -> "not signed in"
            n.ok -> "not signed in on this connection (last$ago)"
            n.why == Relay.NO_ANSWER -> "the relay did not answer our sign-in$ago"
            n.why == Relay.NO_SIGNATURE -> "the signer did not sign our sign-in$ago"
            else -> "sign-in refused (${n.why})$ago"
        }
    }

    // ---- every version of the events on screen (SPEC 19.92; web fa38d50, 9640d99, 8343fd6) ------------

    private val versionsAsked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val adminsAsked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** The versions asked, newest call last (tests). */
    internal val versionAsks = java.util.concurrent.CopyOnWriteArrayList<List<String>>()

    /**
     * Every version of these events, by `#d`, any author, no `since` (once each per session): the catch-up asks only
     * for what is newer than this device's last sync, so a co-host's version made elsewhere and dated before it never
     * came (Xavier, OSV chaosscon2027, 25 Nov). `World.calendar` picks the newest host version as they arrive. Asked
     * on a signed-in socket only; no whole answer → asked again (5 tries, 4 s × n apart). An event with versions by
     * others whose group's admin list (39001) never came asks for that list too (then they are judged).
     */
    fun askVersions(ds: Collection<String>) {
        if (localOnly || stopped) return
        val fresh = ds.filter { sh.belfry.core.model.EventLinks.D.matches(it) && versionsAsked.add(it) }
        if (fresh.isEmpty()) return
        launchSafely { readVersions(fresh) }
    }

    private suspend fun readVersions(ds: List<String>) {
        val r = mainRelay ?: return
        for (batch in ds.chunked(100)) {
            versionAsks.add(batch)
            var got: List<Event>? = null
            for (n in 0..5) {
                if (n > 0) kotlinx.coroutines.delay(4_000L * n)
                got = pagesAuthed(r, Filters.of(kinds = listOf(31922, 31923), tags = mapOf("d" to batch)))
                if (got != null) break
            }
            if (got == null) { versionsAsked.removeAll(batch.toSet()); continue }
            addToLog(got)
            askMissingAdmins(batch)
        }
    }

    private suspend fun askMissingAdmins(ds: List<String>) {
        val r = groupsRelay ?: return
        val ids = synchronized(logLock) {
            val have = log.filter { it.kind == 39001 }.mapNotNull { it.tag("d") }.toSet()
            val creators = HashMap<String, String>()
            for (e in log.filter { it.kind == 9007 }.sortedBy { it.createdAt }) { val h = e.tag("h") ?: continue; if (h !in creators) creators[h] = e.pubkey }
            ds.map { "ev-$it" }.filter { g ->
                if (g in have || g in adminsAsked) return@filter false
                val versions = log.filter { (it.kind == 31922 || it.kind == 31923) && it.tag("d") == g.removePrefix("ev-") }
                val creator = creators[g] ?: versions.minByOrNull { it.createdAt }?.pubkey
                versions.any { it.pubkey != creator }
            }
        }
        if (ids.isEmpty()) return
        adminsAsked.addAll(ids)
        val got = r.queryAuthed(listOf(Filters.of(kinds = listOf(39001), tags = mapOf("d" to ids))), 6_000)
        if (got == null) { adminsAsked.removeAll(ids.toSet()); return }
        addToLog(got)
    }

    /** Closes the connections and stops the background work. The outbox stays in the store. */
    fun stop() {
        synchronized(closing) { ending = true; stopped = true }
        enc3?.close() // its keys are one record: never written over the next session's
        receipts.stop()
        connections.stop()
        val all = synchronized(jobs) { jobs.toList().also { jobs.clear() } }
        all.forEach { it?.cancel() } // outside the lock: a finished job removes itself
        (signer as? BunkerSigner)?.disconnect()
    }

    /**
     * The same account opens anew: from now on nothing new is taken (the text stays in the box, [CLOSING_TEXT]), and what is being
     * written ends first, so all of it is kept, for at most LIMITMS (a signer that never answers). Then [stop]; only then may the next
     * session read what is kept. What was still being written then queues nothing: its text is in its box and its draft.
     */
    suspend fun finishWrites(limitMs: Long = FINISH_MS) {
        synchronized(closing) { ending = true }
        withTimeoutOrNull(limitMs) { while (synchronized(closing) { writing > 0 }) delay(20) }
    }

    /** Ends this device's session with the belfry (best effort, 3 s; not when REVOKE is false: the belfry closed it), stops, and wipes everything stored. */
    suspend fun signOut(revoke: Boolean = true) {
        if (!localOnly && revoke) {
            val b = signer as? BunkerSigner
            if (b != null) withTimeoutOrNull(3_000) {
                try { api().revokeSession(signer, b.bunker.remotePubkey) } catch (e: Exception) { /* offline: an admin or the member can end it later */ }
            }
        }
        synchronized(closing) { wiped = true }
        stop()
        sealedKeys?.wipe() // the letterbox secrets go with the session; a late write is refused
        enc3?.wipe() ?: enc3Keys?.wipe() // format 3's conversation keys too (the format cache is the device's: it stays)
        withContext(Dispatchers.IO) { store.wipe() }
    }

    /**
     * The relay's refusal alone never locks a member out: the register has the last word. Only a
     * refusal about membership counts ([Access.aboutMembership], SPEC 19.79): a rate limit, a
     * connection or a timeout in the relay's words changes nothing here ([reopen] tries again).
     */
    private fun noteRefusal(reason: String) {
        if (!Access.aboutMembership(reason) || _status.value.access == AccessState.REFUSED) return
        setStatus { it.copy(access = AccessState.RELAY_REFUSED) }
        launchSafely { confirmRefusal() }
    }

    private suspend fun confirmRefusal() {
        val a = registerAnswer()
        if (RegisterAnswer.fullScreen(a) && _status.value.access == AccessState.RELAY_REFUSED) setStatus { it.copy(access = AccessState.REFUSED) }
    }

    /** "Check again": reconnect, and ask the register again (a member let in since, or a wrong reading). */
    suspend fun checkAccess() {
        val a = registerAnswer()
        if (!RegisterAnswer.fullScreen(a) && _status.value.access == AccessState.REFUSED) setStatus { it.copy(access = AccessState.RELAY_REFUSED) }
        wake()
    }

    /** The register's word on my own key (POST /whois). */
    internal suspend fun registerAnswer(): RegisterAnswer {
        if (localOnly) return RegisterAnswer.MEMBER
        val got = try {
            api().whois(signer, listOf(me))
        } catch (e: ApiException) {
            return if (e.status == 401 || e.status == 403) RegisterAnswer.NO_ROLE else RegisterAnswer.NO_ANSWER
        } catch (e: Exception) {
            return RegisterAnswer.NO_ANSWER
        }
        return RegisterAnswer.of(got[me])
    }

    /**
     * A group this device learns of after its first whole answer (admitted to a closed one, a new
     * channel) has history older than the catch-up mark: asked once on its own, from 0 (the lead's
     * rule of 2026-11-19, from iOS to-do 587ba310). Marked as caught up only once its answer came.
     */
    private suspend fun catchUpNewGroups() {
        val r = groupsRelay ?: return
        val present = synchronized(logLock) { log.filter { it.kind == 39000 }.mapNotNull { it.tag("d") }.toSet() }
        fun stored() = store.get(K_GROUPS_SEEN)?.split(',')?.filter { it.isNotEmpty() }?.toSet()
        val seen = stored()
        if (seen == null) { store.set(K_GROUPS_SEEN, present.joinToString(",")); return }
        for (id in present - seen) {
            // only a whole answer on a signed-in socket (SPEC 19.91); none, or nothing back: asked again after the next whole answer
            val round = joinRound
            // paged: the relay cuts an answer at its own limit (MSG-115)
            val got = Paging.all { f -> r.queryKnown(listOf(f), PAGE_MS) }(Filters.of(kinds = KINDS_GROUPS, tags = mapOf("h" to listOf(id))))
            addToLog(got.events)
            if (!got.complete || got.events.isEmpty()) continue
            // (what is stored NOW, never the copy from before the read: a group forgotten meanwhile stays forgotten)
            synchronized(encSeenLock) { if (round == joinRound) store.set(K_GROUPS_SEEN, (stored().orEmpty() + id).joinToString(",")) }
        }
    }

    private fun latest(pred: (Event) -> Boolean): Long = synchronized(logLock) {
        var at = 0L
        for (e in log) if (e.createdAt > at && pred(e)) at = e.createdAt
        at
    }

    /** The live subscription's chunks per target (PR #2 review, the lead's 2b). */
    private val liveChunks = Array(Target.entries.size) { LiveChunks() }
    private val manyHere = Array(Target.entries.size) { java.util.concurrent.atomic.AtomicBoolean(false) }

    /** A CLOSED on one chunk: only that chunk is asked again (the whole subscription when the chunks changed meanwhile). */
    private fun reopenLivePart(t: Target, r: Relay, sub: String) {
        val parts = chunkFilters(filters(t))
        val i = liveChunks[t.ordinal].reopening(sub, parts.size)
        if (i == null) subscribeLive(t, r) else r.subscribe(sub, parts[i])
    }

    /**
     * Subscribes R to [filters](T) split into chunks of at most [MAX_FILTERS_PER_REQ] filters per REQ
     * (rnostr community relay enforces max_filters = 10; matches web sync.ts MAX_FILTERS).
     */
    private fun subscribeLive(t: Target, r: Relay) {
        val parts = chunkFilters(filters(t))
        val ids = parts.indices.map { liveSubId(it) }
        val prev = liveChunks[t.ordinal].start(ids)
        manyHere[t.ordinal].set(false)
        parts.forEachIndexed { i, part -> r.subscribe(ids[i], part) }
        for (i in parts.size until prev) r.unsubscribe(liveSubId(i))
    }

    private fun filters(t: Target): List<JsonObject> {
        if (t == Target.GROUPS) {
            val kinds = KINDS_GROUPS.toSet()
            // a member who has never had the whole groups relay on this device (a guest until now:
            // the relay showed them only their own channels) asks for everything once
            val full = !localOnly && _guest.value == null && store.get(K_GROUPS_FULL) == null
            if (full) groupsFullAsked = true
            // catch up from the newest event of the last answer given after NIP-42, never from the
            // log's newest (a public answer before AUTH would move it past what was never asked)
            // (MSG-115: from the last read that finished, once there was one)
            val mark = groupsRead.at.since()?.let { it + 3600 } ?: store.get(K_GROUPS_MARK)?.toLongOrNull() ?: 0L
            val enc = privateSubscribed.takeIf { it.isNotEmpty() && enc3Groups != null }?.let { ids ->
                // SPEC 19.88 (§6): my private groups' envelopes and messages, ordinary catch-up (§17.11)
                val since = encGroupsRead.at.since() ?: maxOf(0, latest(encGroupsRead.mine) - 3600)
                listOf(Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.KEY, sh.belfry.core.enc.Enc.MSG), since = since, limit = 2000, tags = mapOf("h" to ids)))
            }.orEmpty()
            // receipts in groups (38576) are not here: their own subscription, only for the groups of receipts.md §2 (watchReceipts)
            return GroupFilters.of(KINDS_GROUPS, if (localOnly) latest { it.kind in kinds } else mark, full) + enc
        }
        val kinds = KINDS_MAIN.toSet()
        // MSG-115: each from its last read that finished; before there was one, from the newest here (what lies before is read apart)
        fun from(i: Int, newest: Long, overlap: Long) = mainRead[i].at.since() ?: maxOf(0, newest - overlap)
        val since = from(0, latest { it.kind in kinds }, 3600)
        val extras = from(1, latest { it.kind == 30078 && it.hasTag("d", World.PROFILE_D) }, 3600)
        val wraps = from(2, latest { it.kind == 1059 }, 3 * 86400L)
        val old = minOf(from(3, latest { it.kind == 4 }, 3600), from(4, latest { it.kind == 4 }, 3600))
        return listOf(
            Filters.of(kinds = KINDS_MAIN, since = since, limit = 2000),
            Filters.of(kinds = listOf(30078), since = extras, limit = 2000, tags = mapOf("d" to listOf(World.PROFILE_D))),
            // my read state (SPEC 19.27): one replaceable event, always the exact d
            Filters.of(kinds = listOf(ReadState.KIND), authors = listOf(me), limit = 5, tags = mapOf("d" to listOf(ReadState.READ_D))),
            // my settings (receipts.md §5): the same pattern
            Filters.of(kinds = listOf(ReceiptSettings.KIND), authors = listOf(me), limit = 5, tags = mapOf("d" to listOf(ReceiptSettings.D))),
            // the admins' channel order with its pins for everyone (SPEC 19.34, docs/one-shape.md §1): published here
            Filters.of(kinds = listOf(30078), limit = 20, tags = mapOf("d" to listOf(World.ORDER_D))),
            // my own pins (docs/one-shape.md §1): the same pattern
            Filters.of(kinds = listOf(PinSync.KIND), authors = listOf(me), limit = 5, tags = mapOf("d" to listOf(sh.belfry.core.model.OneShape.PINS_D))),
            Filters.of(kinds = listOf(1059), since = wraps, limit = 300, tags = mapOf("p" to listOf(me))), // the relay's max limit
        ) + listOfNotNull(
            // sealed: key hand-overs come to this DEVICE's key (§5.5), not to the account
            sealed?.device?.pubkey?.let { Filters.of(kinds = listOf(1059), limit = 300, tags = mapOf("p" to listOf(it))) },
            // sealed: my correspondents' rosters and anchors on the live subscription (§4; the review's 1)
            sealedPeers().also { subscribedPeers = it.toSet() }.takeIf { it.isNotEmpty() && sealed != null }?.let { Filters.of(kinds = listOf(sh.belfry.core.sealed.Roster.KIND), limit = 300, tags = mapOf("p" to it)) },
            sealedPeers().takeIf { it.isNotEmpty() && sealed != null }?.let { Filters.of(kinds = listOf(30078), authors = it, limit = 300, tags = mapOf("d" to listOf(sh.belfry.core.sealed.Anchor.D))) },
        ) + enc3?.filters().orEmpty() + listOfNotNull(
            // format 3, people (SPEC 19.83; §6, §18.1): envelopes and messages for me, ordinary catch-up (§17.11)
            // scoped to #p: me (excluding private-group #h events) so group activity never advances DM since
            enc3?.let { Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.KEY, sh.belfry.core.enc.Enc.MSG), since = encPeople.at.since() ?: maxOf(0, latest(encPeople.mine) - 3600), limit = 300, tags = mapOf("p" to listOf(me))) },
            // SPEC 19.85: packs to me, asks and answers of my account (live; the catch-up reads them whole)
            enc3?.let { Filters.of(kinds = listOf(sh.belfry.core.enc.Enc.PACK, sh.belfry.core.enc.Enc.ASK, sh.belfry.core.enc.Enc.ANSWER), limit = 300, tags = mapOf("p" to listOf(me))) },
        ) + listOf(
            Filters.of(kinds = listOf(4), since = old, limit = 500, tags = mapOf("p" to listOf(me))),
            Filters.of(kinds = listOf(4), authors = listOf(me), since = old, limit = 500),
        )
    }

    /** belfry.json again (admins, name) and the well-known keys; the cached copies are used offline. */
    suspend fun refreshCommunity() {
        if (localOnly) return
        readBelfryJson()
        try {
            Discovery.bridgeKey(community.domain, http)?.let { bridge = it; store.set(K_BRIDGE, it) }
            // belfry.json names it now (`groups_key`); nostr.json `_groups` for a belfry not yet updated
            if (community.groupsKey == null) Discovery.groupsKey(community.domain, http)?.let { groupsKey = it; store.set(K_GROUPS_KEY, it) }
        } catch (e: IOException) {
            // offline: the stored ones
        }
        markDirty()
    }

    /**
     * belfry.json asked again (no-cache; 304 when the copy here is the belfry's current one). A successful read feeds
     * this device's format cache (SPEC 19.82); a 304 on a copy that doesn't say its `encrypted` is asked again whole.
     * False: no answer (offline: what we have).
     */
    private suspend fun readBelfryJson(): Boolean {
        belfryJsonAskedAt = clock()
        try {
            var etag = store.get(K_DISCOVERY_ETAG)
            for (attempt in 0 until 2) {
                when (val got = Discovery.revalidate(community.domain, http, etag, community.mainRelay, community.groupsRelay)) {
                    is Revalidated.NotModified -> {
                        val doc = community.encrypted
                        if (doc == null || community.agentsRun == null) { etag = null; continue } // a copy from an older build (nothing about `encrypted` or `agents_run`): read it whole once
                        encRead(doc)
                    }
                    is Revalidated.Fresh -> {
                        val belfryChanged = got.community.belfryPubkey != community.belfryPubkey
                        if (got.community != community) {
                            community = got.community
                            onRecordChanged?.invoke(got.community, _guest.value)
                            outsideChanged()
                        }
                        if (got.etag != null) store.set(K_DISCOVERY_ETAG, got.etag) else store.remove(K_DISCOVERY_ETAG)
                        extraAdmins = emptySet()
                        store.remove(K_ADMINS)
                        got.community.encrypted?.let { encRead(it) }
                        if (belfryChanged && enc3 != null) mainRelay?.let { r -> if (r.isUp) subscribeLive(Target.MAIN, r) }
                        relaysMaybeMoved()
                    }
                }
                return true
            }
        } catch (e: IOException) {
            // offline: what we have
        }
        return false
    }

    /** When belfry.json was last asked (seconds), for [wake]'s throttle. */
    @Volatile private var belfryJsonAskedAt = 0L

    /**
     * belfry.json names other relays than this session's sockets (SRV-78: the members relay moved to
     * relay.members.<domain>): the community is saved already, so the account opens again on them ([onRelaysChanged]),
     * once. The outbox and everything read stay in the store: the new session sends and reads on from there.
     */
    private fun relaysMaybeMoved() {
        if (localOnly || relaysMoved) return
        val main = mainRelay?.url ?: return
        val groups = groupsRelay?.url ?: return
        if (community.mainRelay == main && community.groupsRelay == groups) return
        relaysMoved = true
        try { onRelaysChanged?.invoke() } catch (e: Exception) { }
    }
    @Volatile private var relaysMoved = false

    /** belfry.json names other relays than this session uses: open the account again ([relaysMaybeMoved]). */
    @Volatile var onRelaysChanged: (() -> Unit)? = null

    private fun encRead(doc: String) {
        val before = encFormat.state().format
        val firstThisRun = !formatReadThisRun
        val st = encFormat.record(doc, clock())
        formatReadThisRun = true
        if (!localOnly && st.format == 3 && before != 3) launchSafely { sealed?.dropWaitingKeyWrites() }
        // the first read of this run, or the first known format: what waited for it goes now (held messages; version 1's
        // set-up only on a 1)
        if ((firstThisRun || before == null) && st.format != null && !localOnly) launchSafely {
            if (st.format == 1 && sealed != null) sealedStart()
            dm.process()
            requestFlush()
        }
        enc3?.setFormat3(st.format == 3)
        _format3Here.value = !localOnly && st.format == 3
    }

    /** Tests: this device read belfry.json once already (its `encrypted` was DOC), recorded only: call before [start]. */
    internal fun formatKnownForTests(doc: String = sh.belfry.core.enc.EncFormatState.DOC_NONE, thisRun: Boolean = true): Session {
        encFormat.record(doc, clock()); formatReadThisRun = thisRun; return this
    }
    /** Tests: a successful read of belfry.json whose `encrypted` was DOC, as [readBelfryJson] feeds it (what waited goes). */
    internal fun formatReadForTests(doc: String) = encRead(doc)

    private val _format3Here = MutableStateFlow(false)
    /**
     * This device knows the belfry as format 3 (its cached format, SPEC 19.82; 3 for good). The ONE switch for every
     * version-1 lock screen (the locked banner, the locked thread, waiting lines, Allow, Start fresh, the Notes lock):
     * none of them shows while it is true, whether the format-3 runtime is up yet or not (the web showed v1's
     * "Messages are locked on this device" on belfry.sh while its format-3 runtime ran, 2026-11-24). Read from the
     * cache when the session starts, then from each read of belfry.json. Tests: [demoFormat3Here].
     */
    val format3Here: StateFlow<Boolean> get() = _format3Here
    /** Tests and screenshots only. */
    fun demoFormat3Here(on: Boolean) { _format3Here.value = on }

    // ---- drafts (unsent text per channel / thread, on this device) -----------------------------------

    /** The draft kept for KEY ([ComposerDraft.channel], [ComposerDraft.thread]), or null. */
    suspend fun draft(key: String): ComposerDraft? = withContext(Dispatchers.IO) {
        ComposerDraft.parse(store.get(ComposerDraft.storeKey(key)), clock())
    }

    /** Keeps (blank text: forgets) the draft of KEY. Returns at once; writes happen in order off the caller's thread. */
    fun saveDraft(key: String, text: String, picked: List<Pair<String, String>> = emptyList(), channels: List<Pair<String, String>> = emptyList()) {
        val d = if (text.isBlank()) null else ComposerDraft(text, picked.filter { text.contains("@" + it.first) }, channels.filter { text.contains(it.first) }, clock())
        // typed while the account opens anew: the writer has ended, the next session's box reads it from here
        if (stopped) synchronized(closing) { if (!wiped) try { if (d == null) store.remove(ComposerDraft.storeKey(key)) else store.set(ComposerDraft.storeKey(key), d.toJsonString()) } catch (e: Exception) { } }
        else draftWrites.trySend(ComposerDraft.storeKey(key) to d?.toJsonString())
    }

    /** The fields kept for the form KEY ([FormDrafts]), or null. */
    suspend fun formDraft(key: String): Map<String, String>? = withContext(Dispatchers.IO) {
        FormDrafts.parse(store.get(FormDrafts.storeKey(key)), clock())
    }

    /** Keeps the fields of the form KEY (null: forgets them, once it is sent). Returns at once. */
    fun saveFormDraft(key: String, fields: Map<String, String>?) {
        if (stopped) return
        draftWrites.trySend(FormDrafts.storeKey(key) to fields?.let { FormDrafts.toJsonString(it, clock()) })
    }

    private suspend fun writeDrafts() {
        for ((key, d) in draftWrites) {
            try {
                if (d == null) store.remove(key) else store.set(key, d)
            } catch (e: Exception) {
                // a full disk: no draft
            }
        }
    }

    // ---- branding (admins) ---------------------------------------------------------------------------

    /** The belfry's logo, cover and colours as this device knows them. */
    val branding: Branding get() = community.branding

    /** An admin of the belfry sets its branding ("" clears a value). Throws [ActionException] (`not_admin`, `invalid`, `no_key`). */
    suspend fun saveBranding(b: Branding): Branding {
        guard()
        val saved = if (localOnly) b else call { it.saveBranding(signer, b) }
        community = community.withBranding(saved)
        onRecordChanged?.invoke(community, _guest.value)
        rebuild()
        return saved
    }

    // ---- writing: the outbox (SPEC 5) ---------------------------------------------------------------

    private fun newLocalId(): String = "local-" + Random.hex(8)

    /**
     * Queues events: saved on this device BEFORE anything goes on the network, shown at once,
     * published when the relay answers. ATTACHMENTS go with the first draft. Returns the local ids
     * (the event ids while they are pending). Never throws for network reasons.
     */
    suspend fun send(drafts: List<Draft>, attachments: List<NewAttachment> = emptyList()): List<String> = withContext(Dispatchers.Default) {
        // guest mode: nothing is queued, but a plain message in a topic reached through a card (SPEC 19.77)
        val g = _guest.value
        val guestPost = drafts.size == 1 && drafts[0].let { GuestTopic.mayPost(g?.reading == true, g?.channel, g?.card, it.target, it.kind, it.tags, attachments.map { a -> a.mime }) }
        if (!guestPost) guard() else if (closes) throw ActionException("closing", CLOSING_TEXT)
        // nothing is queued for an archived or deleted group, whatever a screen forgot to hide (SPEC 19.30)
        val locked = _world.value.lockedGroups
        if (drafts.any { GroupLock.refuses(it, locked) }) throw ActionException("archived", ARCHIVED_TEXT)
        if (drafts.any { it.target == Target.GROUPS && threadKeyed(it.tags) }) throw ActionException("answer_on_web", sh.belfry.core.model.AppGroupWords.ANSWER_ON_WEB)
        val ids = ArrayList<String>()
        enqueueLock.withLock {
            drafts.forEachIndexed { i, d ->
                val atts = if (i == 0) attachments.map { a ->
                    val key = Random.hex(8)
                    store.putBlob(key, a.bytes)
                    Attachment(key, a.name, a.mime.ifEmpty { "application/octet-stream" }, a.bytes.size.toLong(), a.width, a.height)
                } else emptyList()
                lastCreatedAt = Outbox.nextCreatedAt(maxOf(lastCreatedAt, d.notBefore - 1), clock())
                val item = OutboxItem(
                    localId = newLocalId(), target = d.target, kind = d.kind, content = d.content,
                    tags = d.tags + listOf(Actions.CLIENT_TAG), createdAt = lastCreatedAt, attachments = atts,
                    base = d.base, fills = d.fills, authors = d.authors,
                )
                store.putOutbox(item)
                ids.add(item.localId)
            }
        }
        rebuild()
        requestFlush()
        ids
    }

    suspend fun send(draft: Draft, attachments: List<NewAttachment> = emptyList()): String = send(listOf(draft), attachments).first()

    /** Saves an event that is signed already (a gift wrap) and publishes it when the relay answers. */
    suspend fun enqueueSigned(target: Target, event: Event, dm: String? = null): String = withContext(Dispatchers.Default) {
        guardKept()
        val item = inLine(OutboxItem(newLocalId(), target, event.kind, event.content, event.tags, event.createdAt, signed = event, dm = dm))
        store.putOutbox(item)
        countOutbox()
        requestFlush()
        item.localId
    }

    /** "Retry" on a message that was refused: back in the queue. */
    suspend fun retry(localId: String) = withContext(Dispatchers.Default) {
        val item = store.outbox().firstOrNull { it.localId == localId } ?: return@withContext
        store.putOutbox(item.copy(status = OutboxStatus.QUEUED, error = null))
        rebuild()
        requestFlush()
    }

    /** Gives up on a queued or refused item: it is removed from the outbox (and from the feed). */
    suspend fun discard(localId: String) = withContext(Dispatchers.Default) {
        // under the enqueue lock, like the flush's write-back: a pass in flight never brings it back. If that send goes
        // through anyway, the log says sent (what really happened), not cancelled.
        val item = enqueueLock.withLock {
            store.outbox().firstOrNull { it.localId == localId }?.also { store.dropOutbox(localId) }
        } ?: return@withContext
        syncLog.cancelled(item, clock())
        trace.forget(item.dm ?: item.localId)
        item.attachments.forEach { store.dropBlob(it.blobKey); sealedUploads.forget(it.blobKey) }
        rebuild()
        if (item.tags.any { it.size >= 2 && it[0] == "_conv" }) dm.pendingTodosChanged()
    }

    /**
     * Try again on a send that says "Not sent" (UI-66): a refused item goes back in the queue ([retry]), and every
     * waiting send gets a fresh time limit and a pass at once ([sendNow]). What goes out is the SAME event as before:
     * a pre-signed item as it is, a plain one as signed for its first try ([OutboxItem.signedOnce]).
     */
    suspend fun tryAgain(localId: String) {
        val item = store.outbox().firstOrNull { it.localId == localId }
        trace.tappedTryAgain(item?.dm ?: localId)
        if (item?.status == OutboxStatus.FAILED) retry(localId)
        sendNow()
    }

    /** Since when this phone has been offline (seconds; null: online, or not known). The send details' "No connection since". */
    @Volatile var offlineSince: Long? = null
        private set

    /** How many times the person tapped Try again on a send (ID: a direct message's id, else the outbox item's local id). */
    fun triesByYou(id: String): Int = trace.triesByYou(id)

    /** What the trace knows of the send ID (a direct message's id, else the outbox item's local id), also after it was refused. */
    fun sendProgress(id: String): sh.belfry.core.outbox.SendProgress? = trace.last(id)

    /** My outbox items for direct message RID (its wraps; empty when it has no send job left). */
    fun dmOutbox(rid: String): List<OutboxItem> = store.outbox().filter { it.dm == rid }

    /** What "Why" says about the outbox item LOCAL_ID (UI-66; null: it is out). No content, no key. */
    fun sendWhy(localId: String, app: String): sh.belfry.core.outbox.SendWhy? {
        val item = store.outbox().firstOrNull { it.localId == localId } ?: return null
        val id = item.dm ?: item.localId
        val p = trace.last(id)
        val nowMs = Relay.nowMs()
        val online = _status.value.online || localOnly
        val failed = item.status == OutboxStatus.FAILED || (online && SendState.notSent(p, nowMs)) // offline is not a failure
        val what = if (item.attachments.isNotEmpty()) sh.belfry.core.outbox.SendWhat.FILE else sh.belfry.core.outbox.SendWhat.MESSAGE
        val f = sh.belfry.core.outbox.SendFacts(what, failed, item.error, p, item.tries, online, item.createdAt, item.target == Target.API, item.content)
        return sh.belfry.core.outbox.SendWhy.of(f, nowMs, System.currentTimeMillis(), zone, app)
    }

    /** What "Why" says about my direct message RID (UI-66). */
    fun dmSendWhy(rid: String, app: String): sh.belfry.core.outbox.SendWhy? {
        val d = dms.value.items.firstOrNull { it.rid == rid } ?: return null
        val p = trace.last(rid)
        val nowMs = Relay.nowMs()
        val q = store.outbox().filter { it.dm == rid }
        val online = _status.value.online || localOnly
        val failed = d.failed != null || (online && (SendState.notSent(p, nowMs) || (q.isEmpty() && d.pending)))
        val what = if (d.isFile) sh.belfry.core.outbox.SendWhat.FILE else sh.belfry.core.outbox.SendWhat.DM
        val error = d.failed ?: q.firstOrNull { it.error != null }?.error
        val f = sh.belfry.core.outbox.SendFacts(what, failed, error, p, q.maxOfOrNull { it.tries } ?: 0, online, d.at, text = d.text)
        return sh.belfry.core.outbox.SendWhy.of(f, nowMs, System.currentTimeMillis(), zone, app)
    }

    /** Discard on my direct message RID that did not go (UI-66): its waiting wraps and its row, here only. */
    suspend fun discardDm(rid: String) {
        dm.discard(rid)
        trace.forget(rid)
        countOutbox()
        rebuild()
    }

    /** Try again on an e-mail the belfry did not confirm (UI-69): the SAME events published again (same ids). */
    suspend fun retryMail(emailId: String) {
        guard()
        dm.retryMail(emailId)
    }

    /** Discard on an e-mail of mine (UI-69): it may have gone out already; this only removes it here. */
    suspend fun discardMail(emailId: String) {
        dm.discardMail(emailId)
        countOutbox()
        rebuild()
    }

    /** The bytes of an attachment still waiting in the outbox (`world.pending(id).attachments[i].blobKey`). */
    fun blob(blobKey: String): ByteArray? = store.blob(blobKey)

    /** The bytes behind a demo-only picture address (`https://blob.local/<key>`), else null. */
    fun localBlob(url: String): ByteArray? = if (url.startsWith(LOCAL_BLOB)) store.blob(url.removePrefix(LOCAL_BLOB)) else null

    private fun requestFlush() { flushWanted.trySend(Unit) }

    /** One run of the flush loop (normally triggered by itself; public for tests and "send now"). */
    suspend fun flush() {
        again = true
        // asked while another run is ending: that run looks at [again] once more after it let go of the lock, so no ask is lost
        while (!stopped && again && flushLock.tryLock()) try { flushLocked() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { retrySoon(); return } // the phone refused a write (its storage is full): the loop goes on, a little later
    }

    /** Went out, but the phone couldn't keep that: item → its event. Never sent again; noted at the next pass that can. */
    private val outNotKept = java.util.concurrent.ConcurrentHashMap<String, SendOutcome.Ok>()

    /** ITEM is out as OUT says: kept, or [NOT_KEPT], and the other items go on. */
    private fun keepSent(item: OutboxItem, out: SendOutcome.Ok): SendOutcome = try {
        sent(item, out.event ?: item.signed)
        outNotKept.remove(item.localId)
        out
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        outNotKept[item.localId] = out
        SendOutcome.Error(NOT_KEPT)
    }

    /** Groups made from this outbox whose settings still wait ([Outbox.tooOldIn]); kept, for the making may go before a restart and they after it. */
    @Volatile private var madeHere: Set<String> = store.get(K_MADE)?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
    private fun madeFrom(box: List<OutboxItem>) {
        val waiting = box.mapNotNull { Outbox.groupOf(it) }.toSet()
        val next = (madeHere + box.filter { it.kind == 9007 }.mapNotNull { Outbox.groupOf(it) }).filter { it in waiting }.toSet()
        if (next != madeHere) { madeHere = next; store.set(K_MADE, next.joinToString(",")) }
    }

    /** With [flushLock] held; lets go of it. */
    private suspend fun flushLocked() {
        try {
            val stalledTargets = HashSet<Target>()
            do {
                again = false
                // a change to a state queued over a day ago is not sent: it would undo newer ones (the lead, 2026-12-05)
                val waitingNow = store.outbox()
                madeFrom(waitingNow)
                for (o in Outbox.tooOldIn(waitingNow, madeHere, clock())) {
                    store.dropOutbox(o.localId)
                    syncLog.dropped(o, sh.belfry.core.outbox.SyncWords.TOO_OLD, clock())
                }
                val queued = store.outbox().filter { !held(it) && it.target !in stalledTargets }
                if (queued.none { it.status == OutboxStatus.QUEUED }) break
                if (!localOnly && !_status.value.online) break
                // sealed wraps whose recipient's head moved are sealed again first (§9), under this lock; and
                // only once the community relay is authenticated (a refresh before AUTH learns nothing; the review's 8)
                val authed = mainRelay?.isAuthenticated == true
                val items = if (sealed == null) queued else dm.resealQueued(queued.filter { authed || !dm.isSealedQueued(it) }).also { again ->
                    val before = queued.associateBy { it.localId }
                    for (b in again) if (before[b.localId]?.signed?.id != b.signed?.id) store.putOutbox(b)
                }
                val before = items.associateBy { it.localId }
                val signedNow = HashMap<String, Event>()
                val signedPlain = HashMap<String, Event>() // signed for a first try: kept for every later one (UI-66)
                val handled = HashSet<String>()
                val result = Outbox.run(items, clock(), current = { id -> store.getOutbox(id) }) { item -> if (item.isReceipt) {
                    // a receipt leaves no trace: no "Not sent" line, no diagnostics row (receipts.md §3: a failure is silent)
                    var outcome = outNotKept[item.localId] ?: sendOne(item, signedNow, signedPlain)
                    if (outcome is SendOutcome.Ok) { handled.add(item.localId); outcome = keepSent(item, outcome) }
                    outcome
                } else {
                    val id = item.dm ?: item.localId
                    val label = SendTrace.label(item)
                    var outcome = outNotKept[item.localId] ?: sendOne(item, signedNow, signedPlain) { step -> trace.step(id, label, step) }
                    if (outcome is SendOutcome.Ok) { handled.add(item.localId); outcome = keepSent(item, outcome); if (outcome is SendOutcome.Ok) replacedBy(item) }
                    val cls = (outcome as? SendOutcome.Error)?.let { Outbox.classify(it.message, item, clock()) }
                    val said = when (cls) {
                        null, ErrorClass.DUPLICATE -> "OK"
                        ErrorClass.FAILED -> "refused"
                        ErrorClass.RETRY -> "retry (" + (outcome as SendOutcome.Error).message.substringBefore(':').take(24) + ")"
                    }
                    val others = item.dm != null && store.outbox().any { it.dm == item.dm && it.localId != item.localId && it.status == OutboxStatus.QUEUED }
                    trace.end(id, said, left = cls == ErrorClass.RETRY || others, said = (outcome as? SendOutcome.Error)?.message)
                    outcome
                } }
                for (s in result.sent) if (s.item.localId !in handled) sent(s.item, signedNow[s.item.localId] ?: s.item.signed ?: s.item.signedOnce) // duplicates: out already
                // under the enqueue lock, and only items still there: one dropped meanwhile (a newer call for the same key,
                // Discard) must not come back, or it would be sent again (QueuedCallsTest's flake, 2026-12-08)
                val present = enqueueLock.withLock {
                    val stored = store.outbox().associateBy { it.localId }
                    val present = stored.keys.toSet()
                    for (tried in result.items) {
                        // (a newer change that went out in this pass took its fields out of this one: [replacedBy])
                        val left0 = (stored[tried.localId] ?: continue).let { if (it.base != null) tried.copy(content = it.content) else tried }
                        // a plain item signed in this pass keeps that event for its next tries (never signed again, UI-66)
                        val left = signedPlain[left0.localId]?.takeIf { left0.signedOnce == null && left0.signed == null }?.let { left0.copy(signedOnce = it) }
                            ?: wholeNow.remove(left0.localId)?.let { asWhole(left0, it) } ?: left0
                        if (before[left.localId] != left) store.putOutbox(left)
                    }
                    present
                }
                // the sync log says what really happened: out is out (even if Discard came meanwhile); a try that failed for
                // an item dropped meanwhile changes nothing (it stays cancelled / replaced), and its send line goes
                val logNow = clock()
                for (s in result.sent) syncLog.sent(s.item, logNow)
                for (f in result.failed) if (f.localId in present) syncLog.refused(f, f.error, logNow)
                for (left in result.items) if (left.localId in present && left.status == OutboxStatus.QUEUED && left.tries > (before[left.localId]?.tries ?: 0)) syncLog.retrying(left, left.error, logNow)
                for (left in result.items + result.failed) if (left.localId !in present) trace.forget(left.dm ?: left.localId)
                for (d in result.dropped) store.dropOutbox(d.localId) // receipts given up: silently
                for (f in result.failed) {
                    if (f.localId !in present) continue // dropped meanwhile: nothing to mark
                    dm.onFailed(f)
                    // format 3: an envelope refused for good goes; the copies under its key make it again (envelopesFirst)
                    if (f.kind == sh.belfry.core.enc.Enc.KEY && f.dm == null && f.signed != null) store.dropOutbox(f.localId)
                }
                val receiptOnly = result.sent.all { it.item.isReceipt } && result.failed.all { it.isReceipt } && result.dropped.all { it.isReceipt } && result.items.all { before[it.localId] == it }
                if (receiptOnly) countOutbox() else rebuild()
                if (result.sent.isNotEmpty()) retryStep = 0
                if (result.stalled.isNotEmpty()) {
                    stalledTargets.addAll(result.stalled)
                    retrySoon()
                    if (!again) break
                }
            } while (again)
        } finally {
            flushLock.unlock()
        }
    }

    // A send that failed for now (a dropped socket, a signer that was reconnecting) is tried again
    // within seconds, not at the next watchdog tick: 1 s, 2 s, 4 s, 8 s, 16 s, then every 30 s (SPEC 19.50).
    @Volatile private var retryStep = 0
    private val retryPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun retrySoon() {
        if (stopped || !retryPending.compareAndSet(false, true)) return
        val ms = Backoff.delayMs(retryStep + 1) // 1 s, 2 s, 4 s, 8 s, 16 s, then 30 s (SPEC 19.50)
        retryStep += 1
        scope.launch(Dispatchers.Default) {
            try { delay(ms) } finally { retryPending.set(false) }
            if (!stopped) requestFlush()
        }
    }

    /** The demo keeps one seeded item "waiting for connection" so that state can be seen. */
    private fun held(item: OutboxItem): Boolean = localOnly && item.tags.any { it.size >= 2 && it[0] == "demo" && it[1] == "hold" }

    private fun sent(item: OutboxItem, event: Event?) {
        // into the log first, then out of the outbox: between the two it is in both, never in neither ([buildWorld])
        if (item.signed == null && event != null) {
            addToLog(listOf(event))
            if (localOnly) synthesizeRelayEvents(event)
        }
        if (item.kind == 9007 || item.kind == 9002) Outbox.groupOf(item)?.let { groupSentAt[it] = clock() } // before it leaves the outbox
        store.dropOutbox(item.localId)
        liveDiag.sent(item.localId)
        if (item.kind == sh.belfry.core.enc.Enc.KEY) item.signed?.let { enc3?.envelopeSent(it.id) } // format 3: confirmed out
        // a direct message's file stays on the device: it is what my message shows (never uploaded in clear)
        if (!localOnly && item.kind != DmFiles.KIND) item.attachments.forEach { store.dropBlob(it.blobKey); sealedUploads.forget(it.blobKey); synchronized(uploaded) { uploaded.remove(it.blobKey) } }
        dm.onSent(item)
        if (!item.isReceipt) markDirty()
        if (todoMoves.waiting.isNotEmpty()) launchBg { todoMoves.finish() }
    }

    private fun noteOutId(localId: String, id: String) {
        if (localId == id) return
        synchronized(outIds) {
            outIds[localId] = id
            while (outIds.size > 300) outIds.remove(outIds.keys.first())
            store.set(OUT_IDS, kotlinx.serialization.json.JsonObject(outIds.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString())
        }
    }

    /** The id an outbox item (LOCAL_ID) was sent as, once known: a screen opened on a pending to-do follows it. */
    fun sentAs(localId: String): String? = synchronized(outIds) { outIds[localId] }

    internal fun relinked(tags: List<Tag>): List<Tag> = synchronized(outIds) {
        if (outIds.isEmpty()) tags else tags.map { t -> if (t.size > 1 && (t[0] == "e" || t[0] == "q")) outIds[t[1]]?.let { listOf(t[0], it) + t.drop(2) } ?: t else t }
    }

    /** The id ITEM was signed as, once known (kept with it before it is published, and in [outIds]). */
    private fun outId(item: OutboxItem): String? = item.signedOnce?.id ?: sentAs(item.localId)

    /** The event ITEM went out as, when the log has it: only a relay's OK or its own echo puts it there. */
    private fun outAlready(item: OutboxItem): Event? = outId(item)?.let { id -> synchronized(logLock) { if (id in logIds) log.lastOrNull { it.id == id } else null } }

    /** An event in an application's or hosts' group, which this build doesn't write in ([sh.belfry.core.model.AppGroups.WRITES]). */
    private fun threadKeyed(tags: List<Tag>): Boolean =
        !sh.belfry.core.model.AppGroups.WRITES && tags.any { it.size >= 2 && it[0] == "h" && sh.belfry.core.model.AppGroups.isAppGroup(it[1]) }

    /** Tests: EVENTS as they arrive from a relay. */
    internal fun arrivedForTests(events: List<Event>) = addToLog(events)
    internal suspend fun sendOneForTests(item: OutboxItem): SendOutcome = sendOne(item, HashMap())

    private suspend fun sendOne(item: OutboxItem, signedNow: MutableMap<String, Event>, signedPlain: MutableMap<String, Event>? = null, step: (String) -> Unit = {}): SendOutcome {
        if (item.target == Target.API) { step(SendState.STEP_SIGN); return sendApi(item) }
        // an application queued by an older build: its answer never goes into the event's group where applications are threads
        // ([sh.belfry.core.model.ApplyOnWeb]); while it isn't known which way this belfry has, it waits
        if (item.kind == 9021 && !localOnly && item.tags.any { it.size >= 2 && it[0] == "ticket" }) when (community.eventApplications) {
            sh.belfry.core.model.ApplyOnWeb.NONE -> {}
            null -> return SendOutcome.Error("waiting: how this belfry takes applications isn't known yet")
            else -> return SendOutcome.Error("invalid: " + sh.belfry.core.model.ApplyOnWeb.WORDS)
        }
        // queued by an older build: it never leaves under an ordinary key (its words stay, "Not sent")
        if (item.target == Target.GROUPS && threadKeyed(item.tags)) return SendOutcome.Error("invalid: " + sh.belfry.core.model.AppGroupWords.ANSWER_ON_WEB)
        // out already: its event is in the log (the app was killed before the item left the outbox, or the relay echoed it): never again
        if (item.signed == null) outAlready(item)?.let { signedNow[item.localId] = it; return SendOutcome.Ok(it) }
        envelopesFirst(item)?.let { return it }
        plainGate(item)?.let { return it }
        if (item.kind == DmFiles.KIND && item.dm != null && item.signed == null) return sendDmFile(item, step)
        if (item.signed == null && item.tags.any { it.size >= 2 && it[0] == "_conv" }) return sendConvTodoFiles(item, step)
        // format 3's device events (SPEC 19.82): signed here by the device key, dated now; never through the signer
        if (item.byDevice && item.signed == null) {
            val d = deviceKey() ?: return SendOutcome.Error("invalid: no device key")
            step(SendState.STEP_SIGN)
            val ev = d.signNow(EventTemplate(item.kind, item.content, item.tags, maxOf(clock(), item.createdAt)))
            signedNow[item.localId] = ev
            if (localOnly) return SendOutcome.Ok(ev)
            return publish(item.target, ev, step)
        }
        item.signed?.let { ev ->
            if (localOnly) return SendOutcome.Ok(ev)
            // §25: asked again right before it goes, after the wait for the connection and the relay's sign-in
            return publish(item.target, ev, step) { (plainGate(item) as? SendOutcome.Error)?.message }
        }
        // format 3, a private group (SPEC 19.88): decided before anything is uploaded or signed; never clear when it holds
        val gh = if (item.target == Target.GROUPS && !localOnly) item.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1) else null
        var plan: sh.belfry.core.enc.EncPlan.Group? = null
        if (gh != null) when (val w = encWriteGroup(gh, item.kind, item.tags)) {
            is sh.belfry.core.enc.EncWrite.V3 -> plan = w.plan as? sh.belfry.core.enc.EncPlan.Group ?: return SendOutcome.Error(heldError(sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.GROUP_UNKNOWN)))
            is sh.belfry.core.enc.EncWrite.Hold -> return SendOutcome.Error(heldError(w))
            else -> {}
        }
        // signed for an earlier try (UI-66): the very same event again, never signed anew (same id, same signature);
        // only once the group's write decision above still says clear (never in clear where format 3 now holds or seals)
        val decided = plan
        val still: suspend () -> String? = { if (gh == null) null else groupMoved(gh, item.kind, item.tags, decided) }
        val whole = !localOnly && Rebase.isWhole(item) // written anew on what is there now, never the event of an earlier try
        if (plan == null && !whole) item.signedOnce?.let { ev ->
            signedNow[item.localId] = ev
            if (localOnly) return SendOutcome.Ok(ev)
            return publish(item.target, ev, step, still)
        }
        if (whole && plan == null) return sendWhole(item, signedNow, still, step)
        var content = item.content
        var at = item.createdAt
        if (whole) try {
            step(SendState.STEP_SIGN)
            val there = newestThere(item, encrypted = true)
            content = Rebase.content(item.base, item.content, there.content, item.fills)
            at = dateAfter(item, there)
        } catch (e: NotNow) {
            return SendOutcome.Error(e.said)
        } catch (e: SignerTimeout) {
            setStatus { it.copy(signerTrouble = true) }
            return SendOutcome.Error("timeout: the signer did not answer")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return SendOutcome.Error(MINE_NOT_READ) // the copy there can't be opened now: never written over
        }
        val tags = ArrayList<Tag>(relinked(item.tags))
        for (a in item.attachments) {
            val bytes = store.blob(a.blobKey) ?: continue
            still()?.let { return SendOutcome.Error(it) } // the file before this one may have taken minutes
            step(SendState.STEP_UPLOAD)
            // §23: in a private group the file is encrypted first (AES-256-GCM as a kind 15's); the rumor's imeta opens it
            var sealedFile: DmFiles.Sealed? = null
            val url = if (localOnly) LOCAL_BLOB + a.blobKey else try {
                if (plan != null) {
                    val (u, sf) = sealedUploads.once(a.blobKey, bytes) { ct ->
                        api().upload(signer, ct, a.name, "application/octet-stream") { sent, total -> step(SendState.uploading(sent, total)) }
                    }
                    sealedFile = sf
                    u
                } else
                synchronized(uploaded) { uploaded[a.blobKey] } ?: api().upload(signer, bytes, a.name, a.mime) { sent, total -> step(SendState.uploading(sent, total)) }.also { u -> synchronized(uploaded) { uploaded[a.blobKey] = u } }
            } catch (e: SignerTimeout) {
                setStatus { it.copy(signerTrouble = true) }
                return SendOutcome.Error("timeout: the signer did not answer")
            } catch (e: Exception) {
                // BelfryApi.upload says "upload failed (<status>)": kept as is, the outbox reads the status
                val said = e.message.orEmpty()
                return SendOutcome.Error(if (said.startsWith("upload failed")) said else "upload failed" + (said.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""))
            }
            val imeta = arrayListOf("imeta", "url $url", "m ${a.mime}", "size ${a.size}")
            val sf = sealedFile
            if (sf != null) imeta.addAll(listOf("x ${sf.x}", "ox ${sf.ox}", "encryption-algorithm ${DmFiles.ALGORITHM}", "decryption-key ${sf.key}", "decryption-nonce ${sf.nonce}"))
            else if (!localOnly) imeta.add("x ${sha256Hex(bytes)}")
            if (a.width != null && a.height != null) imeta.add("dim ${a.width}x${a.height}")
            imeta.add("alt ${a.name}")
            tags.add(imeta)
            // an expense's content is its title, its photos are only in the imeta (docs/expenses.md §2)
            if (!sh.belfry.core.model.Expenses.isRecord(Event("", "", 0, item.kind, item.tags, "")))
            content = if (content.isNotEmpty()) content + "\n" + url else url
        }
        if (item.attachments.isNotEmpty()) still()?.let { return SendOutcome.Error(it) }
        if (plan != null && gh != null) return sendGroupEncrypted(item, gh, plan, EventTemplate(item.kind, content, tags, at), signedNow, step)
        // a private group's receipt (8576) is only ever sent sealed: a group that no longer seals gets none (dropped)
        if (item.kind == sh.belfry.core.enc.Enc.RECEIPT_KIND && !localOnly) return SendOutcome.Error("invalid: a receipt is never sent in the clear")
        step(SendState.STEP_SIGN)
        val ev = try {
            signer.sign(EventTemplate(item.kind, content, tags, at)).also { setStatus { s -> if (s.signerTrouble) s.copy(signerTrouble = false) else s } }
        } catch (e: SignerTimeout) {
            setStatus { it.copy(signerTrouble = true) }
            return SendOutcome.Error("timeout: the signer did not answer")
        } catch (e: Exception) {
            return SendOutcome.Error(e.message ?: "the signer refused")
        }
        signedNow[item.localId] = ev
        signedPlain?.put(item.localId, ev)
        noteOutId(item.localId, ev.id)
        // Persist signedOnce immediately before publishing so an OS kill mid-flush never loses the signed event
        if (!localOnly && item.signed == null && item.signedOnce == null) {
            try { store.putOutbox(item.copy(signedOnce = ev)) } catch (e: Exception) { }
        }
        if (localOnly) return SendOutcome.Ok(ev)
        var kept = false
        val out = publish(item.target, ev, step) { still().also { kept = it != null && it != GROUP_NOT_READ } } // (not read yet: the signed one stays, it may well go)
        if (kept) {
            // it never went and never will: the next try makes the encrypted one, from the words and files as they were written
            signedNow.remove(item.localId)
            signedPlain?.remove(item.localId)
            enqueueLock.withLock { if (store.getOutbox(item.localId) != null) store.putOutbox(item) }
        }
        return out
    }

    /** SPEC 19.88: a held group write's error: `held: enc3:<REASON>[:<who>]` is tried again; too many devices is refused for good (never clear). */
    private fun heldError(h: sh.belfry.core.enc.EncWrite.Hold): String =
        if (h.reason == sh.belfry.core.enc.HoldReason.TOO_MANY) "invalid: " + HELD_PREFIX + "TOO_MANY"
        else if (h.reason == sh.belfry.core.enc.HoldReason.GROUP_NOT_READ) GROUP_NOT_READ // (a connection that isn't there yet: said as one)
        else if (h.reason == sh.belfry.core.enc.HoldReason.GROUP_ABSENT) GROUP_ABSENT
        else "held: " + HELD_PREFIX + h.reason.name + (h.who?.let { ":$it" } ?: "")

    /**
     * SPEC 19.88 (§5, §6, §16.1): TPL of the private group H encrypted for PLAN ([Enc3Groups.seal]): the key's envelopes
     * (signed by my account through the signer, outer 8571 with h) published BEFORE the message, then the 8572 (my account
     * through the signer, h, d = K, p per mention; its seal by this device). Its rumor goes into the log as the group's event.
     */
    private suspend fun sendGroupEncrypted(item: OutboxItem, h: String, plan: sh.belfry.core.enc.EncPlan.Group, tpl: EventTemplate, signedNow: MutableMap<String, Event>, step: (String) -> Unit): SendOutcome {
        val g = enc3Groups ?: return SendOutcome.Error(heldError(sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.NOT_LISTED)))
        val mentions = Mentions.tags(tpl.content).mapNotNull { it.getOrNull(1) }
        val sealed = try { g.seal(h, tpl, plan, mentions) } catch (e: sh.belfry.core.enc.EncException) {
            if (e.message == Enc3.NOT_KEPT) return SendOutcome.Error(heldError(sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.STORE)))
            if (e.message == Enc3Groups.LISTS_MOVE) return SendOutcome.Error(heldError(sh.belfry.core.enc.EncWrite.Hold(sh.belfry.core.enc.HoldReason.GROUP_UNKNOWN)))
            return SendOutcome.Error("invalid: " + (e.message ?: "the message can't be encrypted"))
        }
        step(SendState.STEP_SIGN)
        suspend fun sign(t: EventTemplate): Event? = try {
            signer.sign(t).also { setStatus { s -> if (s.signerTrouble) s.copy(signerTrouble = false) else s } }
        } catch (e: SignerTimeout) {
            setStatus { it.copy(signerTrouble = true) }
            null
        }
        try {
            for (b in sealed.before) {
                val env = sign(b) ?: return SendOutcome.Error("timeout: the signer did not answer")
                val out = publish(Target.GROUPS, env, step) { groupMoved(h, tpl.kind, tpl.tags, plan) }
                if (out is SendOutcome.Error && Outbox.classify(out.message) != ErrorClass.DUPLICATE) {
                    // a refused envelope never lets the message go; the next try makes them again (same K)
                    return if (Outbox.classify(out.message) == ErrorClass.FAILED) SendOutcome.Error("waiting: the group's key goes first (" + out.message.take(60) + ")") else out
                }
                addToLog(listOf(env))
            }
            if (sealed.before.isNotEmpty()) g.envelopesOut(sealed.key)
            val outer = sign(sealed.message) ?: return SendOutcome.Error("timeout: the signer did not answer")
            signedNow[item.localId] = outer
            noteOutId(item.localId, sealed.rumor.id)
            // someone taken out while the signer signed gets no key to it: held, and sealed anew for who is there
            val out = publish(Target.GROUPS, outer, step) { groupMoved(h, tpl.kind, tpl.tags, plan) }
            if (out is SendOutcome.Ok || (out is SendOutcome.Error && Outbox.classify(out.message) == ErrorClass.DUPLICATE)) {
                g.sent(outer, sealed.rumor)
                addToLog(listOf(sealed.rumor.copy(sig = "")))
            }
            return out
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return SendOutcome.Error(e.message?.takeIf { it.startsWith("timeout") } ?: "timeout: the signer refused")
        }
    }

    /**
     * A file for a direct message (vectors/dm-files.json): encrypted, uploaded and wrapped now
     * ([DirectMessages.prepareFile]); its wraps take its place in the outbox and go like any
     * message's. A refused upload (4xx but 401 / 408 / 429) fails it.
     */
    private suspend fun sendDmFile(item: OutboxItem, step: (String) -> Unit): SendOutcome {
        val wraps = try {
            dm.prepareFile(item, step)
        } catch (e: SignerTimeout) {
            setStatus { it.copy(signerTrouble = true) }
            return SendOutcome.Error("timeout: the signer did not answer")
        } catch (e: sh.belfry.core.dm.DirectMessages.FileWaits) {
            return SendOutcome.Error(e.message ?: "waiting") // not "invalid:": tried again
        } catch (e: IllegalStateException) {
            return SendOutcome.Error(e.message?.takeIf { it.startsWith("invalid:") } ?: "invalid: the file")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val said = e.message.orEmpty()
            return SendOutcome.Error(if (said.startsWith("upload failed")) said else "upload failed" + (said.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""))
        }
        val rid = dm.idOf(item.localId) ?: item.localId
        val key = dm.encKeyOf(rid)
        val items = queueItems(wraps.map { w ->
            when {
                key != null && w.kind == sh.belfry.core.enc.Enc.KEY -> DmHost.Queued(w, null) // format 3: the key's envelopes first
                key != null && w.kind == sh.belfry.core.enc.Enc.MSG -> DmHost.Queued(w, rid, key)
                else -> DmHost.Queued(w, rid)
            }
        })
        // all of them, or the file waits for the next session
        if (synchronized(closing) { if (!stopped || localOnly) items.forEach { store.putOutbox(it) }; stopped && !localOnly }) return SendOutcome.Error("waiting: closed")
        afterQueued(items)
        return SendOutcome.Ok(null)
    }

    /**
     * A file of a direct message, decrypted (null: "This file can't be opened"). Mine not sent yet
     * comes from the device; another is downloaded once, checked (x, GCM, ox) and kept on the device
     * (the app's private store) by its ox.
     */
    suspend fun dmFile(d: Dm): ByteArray? = withContext(Dispatchers.IO) {
        val f = d.file ?: return@withContext null
        f.localBlob?.let { k -> store.blob(k)?.let { return@withContext it } }
        val ox = f.ox ?: return@withContext null
        store.blob("dmf:$ox")?.let { return@withContext it }
        val got = try {
            if (f.url.startsWith(LOCAL_BLOB)) store.blob(f.url.removePrefix(LOCAL_BLOB)) else fetchCapped(f.url, DmFiles.MAX.toLong() + 1024)
        } catch (e: Exception) { null } ?: return@withContext null
        val plain = DmFiles.open(f.tags, got) ?: return@withContext null
        store.putBlob("dmf:$ox", plain)
        plain
    }

    /**
     * SPEC 19.88 (§23): a private group's file, decrypted (null: "This file can't be opened"): downloaded once, checked
     * (x, GCM, ox) and kept on the device by its ox.
     */
    suspend fun sealedMedia(m: sh.belfry.core.model.Media): ByteArray? = withContext(Dispatchers.IO) {
        val s = m.sealed ?: return@withContext null
        store.blob("gf:${s.ox}")?.let { return@withContext it }
        val got = try {
            if (m.url.startsWith(LOCAL_BLOB)) store.blob(m.url.removePrefix(LOCAL_BLOB)) else fetchCapped(m.url, DmFiles.MAX.toLong() + 1024)
        } catch (e: Exception) { null } ?: return@withContext null
        val plain = DmFiles.open(s.tags(), got) ?: return@withContext null
        store.putBlob("gf:${s.ox}", plain)
        plain
    }

    private fun fetchCapped(url: String, max: Long): ByteArray? =
        http.boundedTo(Request.Builder().url(url).build(), sh.belfry.core.net.HttpTimeouts.transferMs(max)).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body ?: return null
            if (body.contentLength() > max) return null
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) return null
                }
            }
            out.toByteArray()
        }

    /** Sends files (pictures, documents, a recording) in a direct message (or a DM thread when [root] is set), with an optional caption after them. */
    suspend fun sendDmFiles(conv: String, files: List<DmNewFile>, caption: String? = null, root: String? = null) {
        guard()
        lastDmSentMs = System.currentTimeMillis()
        dmCall { dm.sendFiles(conv, files, caption, root) }
    }

    /** A queued API call (SPEC 19.37): NIP-98 signed now, POSTed; the answer's status decides. */
    private suspend fun sendApi(item: OutboxItem): SendOutcome {
        // the demo plays the belfry: it publishes what the call asked for (a 9002 as its groups key)
        if (localOnly) return SendOutcome.Ok(Demo.groups.signNow(demoApiEvent(item) ?: EventTemplate(item.kind, item.content, item.tags, clock())))
        val path = item.path ?: return SendOutcome.Error("invalid: no path")
        val body0 = parseJsonOrNull(item.body ?: "{}") as? JsonObject ?: return SendOutcome.Error("invalid: body")
        // docs/retries.md: one client_id per item, the same on every try (a repeat gets the first answer)
        val body = if (Outbox.takesClientId(path) && "client_id" !in body0) JsonObject(body0 + ("client_id" to JsonPrimitive(Outbox.clientId(item.localId)))) else body0
        return try {
            val (status, answer) = api().signedFetch(signer, community.apiBase + path, "POST", body)
            val out = Outbox.httpOutcome(status, answer?.s("error"), path)
            if (status in 200..299 && item.isCall) callDone(item, answer)
            if (item.isCall && out is SendOutcome.Error && Outbox.classify(out.message) == sh.belfry.core.outbox.ErrorClass.FAILED && callRefused(item, out.message)) SendOutcome.Ok(null) else out
        } catch (e: ApiException) {
            SendOutcome.Error("timeout: the signer did not answer")
        } catch (e: IOException) {
            SendOutcome.Error("timeout: no connection")
        }
    }

    /** What the demo's belfry publishes for a call, when it is more than the item itself: `/message-delete`'s 9005 (CH-96). */
    private fun demoApiEvent(item: OutboxItem): EventTemplate? {
        if (item.path != "/message-delete") return null
        val body = parseJsonOrNull(item.body ?: "{}") as? JsonObject ?: return null
        val g = body.s("channel") ?: return null
        val ids = listOfNotNull(body.s("id")) + ((body["also"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        return EventTemplate(9005, "", listOf(listOf("h", g)) + ids.map { listOf("e", it) }, clock())
    }

    /**
     * Queues a call to the belfry's API (`POST <api base><path>` with BODY) in the outbox: kept
     * through restarts and offline, sent in order, signed when it goes. KIND + TAGS are how it
     * shows meanwhile (a 9002 shows its new name and description at once, SPEC 19.37).
     */
    internal suspend fun queueApi(path: String, body: JsonObject, kind: Int, tags: List<Tag>): String = withContext(Dispatchers.Default) {
        guard()
        val id = enqueueLock.withLock {
            lastCreatedAt = Outbox.nextCreatedAt(lastCreatedAt, clock())
            val item = OutboxItem(newLocalId(), Target.API, kind, "", tags, lastCreatedAt, path = path, body = body.toString())
            store.putOutbox(item)
            item.localId
        }
        rebuild()
        requestFlush()
        id
    }

    /**
     * UI-73: a call to the belfry recorded at once and sent from the outbox ([Outbox.CALL_KIND]). KEY names what it changes
     * (`username`, `mail-alias:<channel>`…): a newer call for the same KEY replaces one still queued or refused. With H it
     * counts as one of that channel's settings (the header's mark when refused). What the answer brings is taken in
     * [callDone]. Returns the item's local id.
     */
    internal suspend fun queueCall(path: String, body: JsonObject, key: String, h: String? = null): String {
        guard()
        enqueueLock.withLock { for (o in store.outbox()) if (o.callKey == key) store.dropOutbox(o.localId) }
        return queueApi(path, body, Outbox.CALL_KIND, listOf(listOf("d", key)) + (h?.let { listOf(listOf("h", it)) } ?: emptyList()))
    }

    /** The queued call for KEY still waiting or refused, else null (its `error` says why it was refused). */
    fun queuedCall(key: String): OutboxItem? = _world.value.outboxItems.firstOrNull { it.callKey == key }

    /** What a queued call's answer brings (UI-73): my new address goes into my profile, a channel's address is kept. */
    private fun callDone(item: OutboxItem, answer: JsonObject?) {
        when (item.path) {
            "/username" -> answer?.s("nip05")?.let { nip05 ->
                launchSafely { send(Actions.setNip05(_world.value.myProfileJson, nip05)) }
            }
            "/mail-alias" -> mailAlias.took(answer)
            "/notifications" -> if (answer != null) {
                // the belfry's word, with what is still queued on top of it
                val got = try { sh.belfry.core.push.NotificationSettings.parse(answer) } catch (e: Exception) { null }
                if (got != null) {
                    notificationsTurn++
                    keepNotifications(withQueuedNotifications(got, except = item.localId))
                }
            }
            "/me/follows" -> {
                val channel = parseJsonOrNull(item.body ?: "").obj()?.s("channel")
                if (channel != null && answer != null && store.outbox().none { it.localId != item.localId && it.callKey == "follow:$channel" }) {
                    val f = answer.s("frequency")
                    keepFollow(channel, if (answer.s("state") == "active" && f in setOf("asap", "daily", "weekly", "monthly")) f else null)
                }
            }
            "/agents" -> launchSafely { refreshCommunity() }
            "/membership" -> members.tookMembership(answer)
        }
    }

    /**
     * A queued call refused for good, where something else does the job (true: the call counts as done). An older belfry
     * that can't take someone out of a group through `/group-roles`: my own 9001, as before; a removal sent twice (409
     * `not_in_group`): done.
     */
    private fun callRefused(item: OutboxItem, error: String): Boolean {
        if (item.path != "/group-roles") return false
        val b = parseJsonOrNull(item.body ?: "").obj() ?: return false
        if (b.s("role") != "removed") return false
        // the same removal again (the answer was lost): they are out already
        if (Outbox.refusalCode(error) == "not_in_group") return true
        if (!sh.belfry.core.net.EventsApi.roleUnsupported(error)) return false
        val g = b.s("channel") ?: return false
        val p = b.s("pubkey") ?: return false
        launchSafely { send(Actions.decline(g, p)) }
        return true
    }

    /** Try again every refused change to GROUP_ID's settings ([World.failedSettings]). */
    suspend fun retrySettings(groupId: String) {
        for (item in _world.value.failedSettings(groupId)) retry(item.localId)
    }

    /** Gives up on them: what the relay has shows again. */
    suspend fun discardSettings(groupId: String) {
        for (item in _world.value.failedSettings(groupId)) discard(item.localId)
    }

    /** STILL is asked right before EV goes: an error keeps it here (nothing is sent) and is the outcome. */
    private suspend fun publish(target: Target, ev: Event, step: (String) -> Unit = {}, still: suspend () -> String? = { null }): SendOutcome {
        val r = relay(target) ?: return SendOutcome.Error("timeout: no relay")
        return try {
            // a quiet socket is asked first; no answer in time drops it (Relay, SPEC 19.50): its
            // onDisconnect subscribes again from the last event seen, it reconnects within a second
            r.publish(ev, PUBLISH_TIMEOUT_MS, step = step, gate = { val moved = still(); if (moved != null) throw RelayException(moved) })
            SendOutcome.Ok(ev)
        } catch (e: RelayException) {
            if (e.reason.startsWith("restricted") && target == Target.GROUPS) noteRefusal(e.reason)
            if (e.reason == "timeout: the relay did not answer") trace.note("${target.key}: no answer in ${PUBLISH_TIMEOUT_MS / 1000}s, socket dropped")
            SendOutcome.Error(e.reason)
        } catch (e: SignerTimeout) {
            SendOutcome.Error("timeout: the signer did not answer")
        }
    }

    // In the demo there is no relay to turn 9007/9002 into 39000 metadata and member lists.
    private fun synthesizeRelayEvents(ev: Event) {
        val h = ev.tag("h") ?: return
        if (ev.kind != 9007 && ev.kind != 9002) return
        val meta = ev.tags.filter { it.isNotEmpty() && it[0] in setOf("name", "about", "picture", "closed", "open", "prompt", "private", "public") }
        val out = ArrayList<Event>()
        // signed (in effect) by the demo relay's key: the only author of 39000–39003 the demo's world takes (SPEC 19.94);
        // one replaceable 39000 per group then, so the change is laid over the relay's last one (as a relay would)
        if (ev.kind == 9002 || meta.isNotEmpty()) {
            val before = synchronized(logLock) { log.filter { it.kind == 39000 && it.pubkey == Demo.relayKey && it.tag("d") == h }.maxByOrNull { it.createdAt } }
            val tags = ArrayList(before?.tags?.filter { it.isNotEmpty() && it[0] != "d" }.orEmpty())
            for (t in meta) {
                val same = when (t[0]) { "closed", "open" -> setOf("closed", "open"); "private", "public" -> setOf("private", "public"); else -> setOf(t[0]) }
                tags.removeAll { it[0] in same }
                tags.add(t)
            }
            out.add(Event("meta-" + ev.id, Demo.relayKey, maxOf(ev.createdAt, (before?.createdAt ?: 0) + 1), 39000, listOf(listOf("d", h)) + tags, ""))
        }
        if (ev.kind == 9007) out.add(Event("members-" + ev.id, Demo.relayKey, ev.createdAt, 39002, listOf(listOf("d", h), listOf("p", ev.pubkey)), ""))
        addToLog(out)
    }

    // ---- the common actions ---------------------------------------------------------------------------

    /**
     * Posts a message. PICKED are the people picked with @ in the composer (name → pubkey): each
     * "@Name" becomes a mention. ANNOUNCE only counts from a channel admin. Returns the local id.
     */
    suspend fun postMessage(
        groupId: String, text: String, files: List<NewAttachment> = emptyList(), topic: String? = null, announce: Boolean = false, picked: List<Pair<String, String>> = emptyList(),
        /** The link preview's tags (SPEC 19.87: [LinkPreview.tags] or `["preview","none"]`), from the composer. */
        preview: List<Tag> = emptyList(),
    ): String {
        val d = Actions.postMessage(groupId, Mentions.substitute(text, picked).trim(), topic, announce)
        // an event's URL in the text: its `a` tag too, so every client shows the card
        val a = _world.value.eventTagsFor(d.content, community.mainRelay) { events.knownCoord(it) }
        return send(d.copy(tags = d.tags + a + LinkPreviewService.onSend(preview)), files)
    }

    /**
     * A comment on to-do TASK_ID (kind 2103, CH-101): the composer's picks as `nostr:npub…` + `p`, its files as `imeta`
     * (uploaded by the outbox like a message's), through the outbox.
     */
    suspend fun commentTask(
        groupId: String, taskId: String, text: String, files: List<NewAttachment> = emptyList(), picked: List<Pair<String, String>> = emptyList(),
        /** The link preview's tags from the composer, exactly as a kind 9's (SPEC 19.87; CH-101, the lead 2026-12-14). */
        preview: List<Tag> = emptyList(),
    ): String = send(Actions.commentTask(groupId, taskId, Mentions.substitute(text, picked).trim()).let { d -> d.copy(tags = d.tags + LinkPreviewService.onSend(preview)) }, files)

    /**
     * A reading guest's message in the topic they reached through a card (SPEC 19.77; the web's
     * `postGuestMessage`): kind 9 with `[["h", T]]` only, its photos as `imeta`. Anywhere else, or
     * with a file that is not a picture, it is refused like every guest-mode write (the Join sheet).
     */
    suspend fun postGuestMessage(groupId: String, text: String, files: List<NewAttachment> = emptyList()): String =
        send(GuestTopic.post(groupId, text), files)

    /**
     * Presses BUTTON on message M in GROUP_ID (SPEC 19.36): signed and published on the groups
     * relay at once, never through the outbox; kept in the log so the state survives a restart.
     * Throws [ActionException] `not_sent` when it can't be sent (the button unlocks), and the
     * guest-mode refusal (the Join sheet opens). The demo answers a `belfry:` action itself.
     */
    suspend fun pressButton(groupId: String, m: Message, button: MessageButton): Event = withContext(Dispatchers.Default) {
        guard()
        val d = Buttons.press(m.id, m.pubkey, groupId, button.id)
        if (threadKeyed(d.tags)) throw ActionException("not_sent", sh.belfry.core.model.AppGroupWords.ANSWER_ON_WEB)
        val at = enqueueLock.withLock { Outbox.nextCreatedAt(lastCreatedAt, clock()).also { lastCreatedAt = it } }
        // format 3, a private group (SPEC 19.88, §24): the press encrypted into the group, never in clear
        if (!localOnly) when (val w = encWriteGroup(groupId, d.kind, d.tags)) {
            is sh.belfry.core.enc.EncWrite.V3 -> return@withContext pressEncrypted(groupId, m, button, EventTemplate(d.kind, d.content, d.tags + listOf(Actions.CLIENT_TAG), at), w)
            is sh.belfry.core.enc.EncWrite.Hold -> throw ActionException("not_sent", sh.belfry.core.enc.EncText.held(w, { _world.value.displayName(it) }, group = true))
            else -> {}
        }
        val ev = try {
            withTimeout(PUBLISH_TIMEOUT_MS) { signer.sign(EventTemplate(d.kind, d.content, d.tags + listOf(Actions.CLIENT_TAG), at)) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) throw ActionException("not_sent", Buttons.NOT_SENT) else throw e
        } catch (e: Exception) {
            throw ActionException("not_sent", Buttons.NOT_SENT)
        }
        if (!localOnly) {
            val out = publish(Target.GROUPS, ev) { groupMoved(groupId, d.kind, d.tags, null) }
            if (out is SendOutcome.Error && Outbox.classify(out.message) != ErrorClass.DUPLICATE) throw ActionException("not_sent", Buttons.NOT_SENT)
        }
        addToLog(listOf(ev))
        if (localOnly && (button.action == Buttons.WEBSITE_PUBLISH || button.action == Buttons.REQUEST_CLOSE)) {
            val key = Demo.groups
            val name = _world.value.realName(me).ifEmpty { "you" }
            val said = if (button.action == Buttons.REQUEST_CLOSE) "Closed by $name." else "Published by $name."
            scope.launch(Dispatchers.Default) {
                delay(DEMO_ANSWER_MS)
                if (stopped) return@launch
                addToLog(listOf(key.signNow(EventTemplate(1985, said, listOf(
                    listOf("L", Buttons.RESULT_NS), listOf("l", "ok", Buttons.RESULT_NS), listOf("e", m.id), listOf("press", ev.id),
                    listOf("p", me), listOf("h", groupId), listOf("closed", "1"),
                ), clock()))))
            }
        }
        ev
    }

    /**
     * §24 in a private group: the press (TPL) encrypted into the group like any of its events (envelopes first), and for
     * a `belfry:` button a second rumor as a people-conversation message to the groups key (a service key: its own
     * device): L belfry/action, l, h, `["e", press, "", "press"]`, `["p", groups key]` only, the button, `["k", kind]`,
     * the message rumor as its content with no `decryption-key` / `decryption-nonce` in any imeta. The answer comes back
     * into the group from the groups key; its key is never adopted (a service key's).
     */
    private suspend fun pressEncrypted(groupId: String, m: Message, button: MessageButton, tpl: EventTemplate, w: sh.belfry.core.enc.EncWrite.V3): Event {
        val g = enc3Groups ?: throw ActionException("not_sent", Buttons.NOT_SENT)
        val e3 = enc3 ?: throw ActionException("not_sent", Buttons.NOT_SENT)
        val plan = w.plan as? sh.belfry.core.enc.EncPlan.Group ?: throw ActionException("not_sent", Buttons.NOT_SENT)
        val gk = community.groupsKey ?: groupsKey
        // the copy is checked first: nothing goes when it can't
        val copyPlan = if (button.belfry) {
            if (gk == null) throw ActionException("not_sent", Buttons.NOT_SENT)
            when (val pw = e3.peopleReady(Enc3.peopleConv(listOf(gk, me), me), listOf(gk))) {
                is sh.belfry.core.enc.EncWrite.V3 -> pw.plan as? sh.belfry.core.enc.EncPlan.People ?: throw ActionException("not_sent", Buttons.NOT_SENT)
                is sh.belfry.core.enc.EncWrite.Hold -> throw ActionException("not_sent", sh.belfry.core.enc.EncText.held(pw, { _world.value.displayName(it) }))
                else -> throw ActionException("not_sent", Buttons.NOT_SENT)
            }
        } else null
        val sealed = try { g.seal(groupId, tpl, plan) } catch (e: sh.belfry.core.enc.EncException) { throw ActionException("not_sent", Buttons.NOT_SENT) }
        suspend fun signed(t: EventTemplate): Event = try {
            withTimeout(PUBLISH_TIMEOUT_MS) { signer.sign(t) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) throw ActionException("not_sent", Buttons.NOT_SENT) else throw e
        } catch (e: Exception) {
            throw ActionException("not_sent", Buttons.NOT_SENT)
        }
        suspend fun out(target: Target, ev: Event) {
            val o = publish(target, ev, still = { if (target == Target.GROUPS) groupMoved(groupId, tpl.kind, tpl.tags, plan) else null })
            if (o is SendOutcome.Error && Outbox.classify(o.message) != ErrorClass.DUPLICATE) throw ActionException("not_sent", Buttons.NOT_SENT)
        }
        for (b in sealed.before) { val env = signed(b); out(Target.GROUPS, env); addToLog(listOf(env)) }
        if (sealed.before.isNotEmpty()) g.envelopesOut(sealed.key)
        val outer = signed(sealed.message)
        out(Target.GROUPS, outer)
        g.sent(outer, sealed.rumor)
        val press = sealed.rumor.copy(sig = "")
        addToLog(listOf(press))
        if (copyPlan != null && gk != null) {
            val copy = Buttons.pressCopy(press.id, groupId, button, m.ev, gk, me, tpl.createdAt)
            val enc = try { e3.encryptPeople(copy, copyPlan, self = false) } catch (e: sh.belfry.core.enc.EncException) { throw ActionException("not_sent", Buttons.NOT_SENT) }
            for (env in enc.envelopes) { out(Target.MAIN, env); e3.envelopeSent(env.id) }
            for (x in enc.messages) out(Target.MAIN, x)
        }
        return press
    }

    /** A reply in the thread under ROOT (a channel message). */
    suspend fun replyInThread(groupId: String, root: Event, text: String, files: List<NewAttachment> = emptyList(), picked: List<Pair<String, String>> = emptyList(), preview: List<Tag> = emptyList()): String =
        send(Actions.postThreadReply(groupId, root, Mentions.substitute(text, picked).trim()).let { d -> d.copy(tags = d.tags + LinkPreviewService.onSend(preview)) }, files)

    /** Edits my own message or reply (kind 1010); its photos and files are kept. */
    suspend fun editMessage(groupId: String, m: Message, text: String, picked: List<Pair<String, String>> = emptyList()): String =
        send(Actions.editMessage(groupId, m, Mentions.substitute(text, picked).trim()))

    /** Deletes my message: one still in the outbox is simply dropped. */
    suspend fun deleteMessage(groupId: String, id: String) {
        if (_world.value.isPending(id)) discard(id) else send(Actions.deleteMessage(groupId, id))
    }

    /**
     * A steward deletes someone else's message for everyone (`POST /message-delete {channel, id}`, moderation.md; a belfry
     * steward in a closed group they don't run too: checkin.md "Who runs a closed group"), from the outbox; the belfry's 9005
     * removes it (the demo publishes it at once).
     */
    suspend fun deleteOthersMessage(groupId: String, id: String) {
        queueCall("/message-delete", buildJsonObject { put("channel", JsonPrimitive(groupId)); put("id", JsonPrimitive(id)) }, "message-delete:$id")
    }

    /** The deletion of someone else's message [id] waits in the outbox (not refused). */
    fun deletingMessage(id: String): Boolean = queuedCall("message-delete:$id")?.let { it.status != OutboxStatus.FAILED } == true

    /**
     * CH-96: deletes an unverified sender's e-mail thread for everyone (a steward of the channel or a belfry admin):
     * `POST /message-delete` with its first e-mail, `thread`, and its other e-mails in `also` (moderation.md), from the
     * outbox. Its relay 9005 removes it; meanwhile [deletingMail] says it is on its way.
     */
    suspend fun deleteMailThread(groupId: String, t: sh.belfry.core.model.InboxThread) {
        queueCall("/message-delete", mailDeleteBody(groupId, t), mailDeleteKey(t.id))
    }

    /** CH-96 "Not spam": the thread's sender is accepted (a `belfry/mail-sender` label, from the outbox; shown at once). */
    suspend fun acceptMailSender(groupId: String, t: sh.belfry.core.model.InboxThread) {
        send(sh.belfry.core.model.Actions.acceptMailSender(groupId, t.id))
    }

    /** CH-96: the deletion of thread [threadId] waits in the outbox (not refused): the lists leave it out. */
    fun deletingMail(threadId: String): Boolean = queuedCall(mailDeleteKey(threadId))?.let { it.status != OutboxStatus.FAILED } == true

    /** CH-96: why the deletion of thread [threadId] was refused, or null. */
    fun mailDeleteRefused(threadId: String): String? = queuedCall(mailDeleteKey(threadId))?.takeIf { it.status == OutboxStatus.FAILED }?.error

    private fun mailDeleteKey(threadId: String) = sh.belfry.core.model.MailSwipe.deleteKey(threadId)

    /** CH-96: `/message-delete`'s body for a whole e-mail thread: its first e-mail, `thread`, the others in `also`. */
    fun mailDeleteBody(groupId: String, t: sh.belfry.core.model.InboxThread): JsonObject = buildJsonObject {
        put("channel", JsonPrimitive(groupId)); put("id", JsonPrimitive(t.id)); put("thread", JsonPrimitive(true))
        val also = t.ids.filter { it != t.id }
        if (also.isNotEmpty()) put("also", JsonArray(also.map { JsonPrimitive(it) }))
    }

    /** Adds my reaction, or takes it back when I reacted with this emoji already. */
    suspend fun toggleReaction(groupId: String, messageId: String, author: String, emoji: String, kind: Int = 9) {
        val w = _world.value
        val mine = w.reactionsOf(groupId, messageId).firstOrNull { it.emoji == emoji }?.mine
        if (mine != null && w.isPending(mine.id)) { discard(mine.id); return }
        Actions.toggleReaction(groupId, messageId, author, emoji, mine, false, kind)?.let { send(it) }
    }

    /** Opening a channel tells the others I was there, at most every 6 hours per channel (SPEC 11). */
    suspend fun markSeen(groupId: String) {
        if (reading) return // guest mode: reading leaves no trace
        val w = _world.value
        if (w.group(groupId) == null || !w.maySee(groupId) || w.isLocked(groupId)) return
        val key = K_SEEN_SENT + groupId
        val lastHere = store.get(key)?.toLongOrNull() ?: 0
        val now = clock()
        if (!Actions.shouldMarkSeen(now, w.mySeen(groupId), lastHere)) return
        store.set(key, now.toString())
        sendByItself(Actions.seen(groupId))
    }

    /**
     * D, which no person asked for (a screen or the app started it): a refusal (archived, deleted, an application's group, guest mode)
     * is "not sent", never an error thrown into the screen that happened to be open (0.29.1 crashed that way). Whatever starts a
     * write by itself goes through here.
     */
    private suspend fun sendByItself(d: Draft): Boolean = try { send(listOf(d)); true } catch (e: ActionException) { false }

    /** A new channel; returns its id. */
    suspend fun createChannel(name: String, about: String): String {
        val id = Actions.newChannelId(name)
        synchronized(createdHere) { createdHere[id] = clock() }
        send(Actions.createChannel(id, name.trim(), about.trim()))
        return id
    }

    /** A new pod under PARENT (a channel or a pod), ADD put in by me right after its 9007 (SPEC 19.59); returns its id. */
    suspend fun createPod(name: String, about: String, parent: String, access: PodAccess = PodAccess(), add: List<String> = emptyList()): String {
        val id = Actions.newPodId(name)
        synchronized(createdHere) { createdHere[id] = clock() }
        send(Actions.createPod(id, name.trim(), about.trim(), parent, access, add.filter { it != me }))
        return id
    }

    /** A new event posted in CHANNEL; returns its coordinate (`world.calEvent(coord)`). */
    suspend fun createEvent(n: NewEvent, channel: String): String {
        refuseExtras(channel)
        val (coord, drafts) = Actions.createEvent(n, channel, me, community.groupsRelay, community.mainRelay)
        send(drafts)
        return coord
    }

    suspend fun rsvp(e: CalEvent, status: Rsvp) {
        send(Actions.rsvp(e, status, me, _world.value.isPending(e.ev.id)))
    }

    /** A new proposal under PARENT; returns its chat's id. */
    suspend fun createProposal(n: NewProposal, parent: String): String {
        refuseExtras(parent)
        val (id, drafts) = Actions.createProposal(n, parent, me, community.groupsRelay, community.mainRelay, clock())
        send(drafts)
        return id
    }

    suspend fun reviseProposal(p: Proposal, title: String, summary: String, text: String, note: String) {
        send(Actions.reviseProposal(p, title, summary, text, note, community.groupsRelay, community.mainRelay, clock()))
    }

    /** A drop box link for a channel (DAYS 1, 7 or 30; LOGIN: uploaders must sign in). Returns the address to share. */
    suspend fun createDropLink(groupId: String, days: Int, login: Boolean): String {
        val (token, draft) = Actions.createDropLink(groupId, days.toDouble(), login, clock())
        send(draft)
        return _world.value.dropUrl(token)
    }

    /** My name and about (kind 0), the rest of my profile kept. */
    suspend fun saveProfile(name: String, about: String, nip05: String? = null) {
        send(Actions.saveProfile(_world.value.myProfileJson, name, about, nip05))
    }

    /** My tags and place (kind 30078 `belfry:profile`). */
    suspend fun saveExtras(tags: List<String>, share: Share, place: Place?) {
        send(Actions.saveExtras(tags, share, place, _world.value.myExtrasJson))
    }

    /**
     * A new profile picture: BYTES are the picture already resized by the app (JPEG, 512 px at
     * most); it is uploaded to the file server, then my profile is republished with it.
     */
    suspend fun setAvatar(bytes: ByteArray, mime: String = "image/jpeg") {
        val url = uploadPicture(bytes, "avatar.jpg", mime)
        send(Actions.setAvatar(_world.value.myProfileJson, url))
    }

    /** Uploads a picture (resized by the app) to the file server and returns its URL; the demo keeps it on the device. */
    suspend fun uploadPicture(bytes: ByteArray, name: String, mime: String = "image/jpeg"): String = withContext(Dispatchers.Default) {
        guard()
        if (localOnly) {
            val key = Random.hex(8)
            store.putBlob(key, bytes)
            LOCAL_BLOB + key
        } else try {
            api().upload(signer, bytes, name, mime)
        } catch (e: Exception) {
            throw ActionException("upload", "The picture could not be uploaded. Check your connection and try again.")
        }
    }

    // ---- direct messages and e-mail ------------------------------------------------------------------

    /**
     * Sends TEXT in a conversation (see [DmSnapshot]); SUBJECT is needed for a new e-mail
     * ("m:<address>"). Returns the conversation it is in now. Throws [ActionException].
     */
    /** Cancels a message held undecided (sealed.md §6): its text, for the composer. */
    /** The line about messages that came back was read. */
    fun backSaid() = dm.backSaid()
    suspend fun cancelHeldDm(rid: String): String? = dm.cancelHeld(rid)

    /** A conversation's sealed messages, for Share history (§8). */
    fun sealedRumors(conv: String): List<sh.belfry.core.nostr.Event> = dm.sealedRumorsOf(conv)

    suspend fun sendDm(conv: String, text: String, subject: String? = null, root: String? = null, preview: List<Tag> = emptyList()): String { lastDmSentMs = System.currentTimeMillis(); return dmCall { dm.send(conv, text, subject, root = root, preview = LinkPreviewService.onSend(preview)) } }

    // ---- personal to-dos (CH-102; encrypted.md §30): rumors in Notes to myself, never on a channel ----

    /** A new personal to-do TITLE (a 2100 in Notes to myself). Returns its id. */
    suspend fun addPersonalTodo(title: String): String {
        guard()
        val (k, t, c) = sh.belfry.core.model.PersonalTodos.create(me, title.trim())
        return dmCall { dm.sendTodo(k, t, c) }
    }

    /** Ticks personal to-do ID off (DONE) or back on: a 2101 done / undone. */
    suspend fun setPersonalTodoDone(id: String, done: Boolean) {
        guard()
        val (k, t, c) = sh.belfry.core.model.PersonalTodos.action(me, id, if (done) "done" else "undone")
        dmCall { dm.sendTodo(k, t, c) }
    }

    /** Deletes personal to-do ID: a 2101 delete. */
    suspend fun deletePersonalTodo(id: String) {
        guard()
        val (k, t, c) = sh.belfry.core.model.PersonalTodos.action(me, id, "delete")
        dmCall { dm.sendTodo(k, t, c) }
    }

    /** A comment TEXT on personal to-do ID: a 2103. */
    suspend fun commentPersonalTodo(id: String, text: String) {
        guard()
        val (k, t, c) = sh.belfry.core.model.PersonalTodos.comment(me, id, text.trim())
        dmCall { dm.sendTodo(k, t, c) }
    }

    // ---- to-dos in a people conversation (CH-103; encrypted.md §30b): format 3 only ----

    /** Whether to-dos can be written in people conversation CONV here. */
    suspend fun convTodosHere(conv: String): Boolean = dm.todosHere(conv)

    private fun convPeople(conv: String): List<String> =
        sh.belfry.core.model.ConvTodos.people(conv, me) ?: throw sh.belfry.core.dm.DmException("To-dos are for conversations with other people.")

    /**
     * CH-111 (vectors/dm-todos.json "files"): a conversation's to-do or comment with FILES is queued at once (an outbox item
     * of its kind, `_conv` = the conversation, one `_key<i>` / `_nonce<i>` per file chosen now so a retry uploads the same
     * ciphertext); at its turn each file is encrypted (AES-256-GCM) and uploaded, then the rumor goes with one `imeta` per
     * file ([sendConvTodoFiles]); a new to-do's `_to` is given right after. It shows once the files are up.
     */
    private suspend fun queueConvTodoFiles(conv: String, kind: Int, text: String, more: List<List<String>>, files: List<NewAttachment>): String {
        guard()
        convPeople(conv)
        if (!dm.todosHere(conv)) throw sh.belfry.core.dm.DmException(sh.belfry.core.dm.DirectMessages.TODOS_NEED_ENC)
        if (files.size > sh.belfry.core.model.ConvTodoFiles.MAX) throw ActionException("too_many", "At most ${sh.belfry.core.model.ConvTodoFiles.MAX} files at a time.")
        if (files.any { it.bytes.size > DmFiles.MAX }) throw ActionException("too_big", "A file is too big (25 MB at most).")
        val id = enqueueLock.withLock {
            val atts = files.map { a ->
                val key = Random.hex(8)
                store.putBlob(key, a.bytes)
                Attachment(key, a.name, a.mime.ifEmpty { "application/octet-stream" }, a.bytes.size.toLong(), a.width, a.height)
            }
            val keys = files.indices.flatMap { listOf(listOf("_key$it", Random.hex(32)), listOf("_nonce$it", Random.hex(12))) }
            lastCreatedAt = Outbox.nextCreatedAt(lastCreatedAt, clock())
            val item = OutboxItem(newLocalId(), Target.MAIN, kind, text.trim(), listOf(listOf("_conv", conv)) + more + keys, lastCreatedAt, attachments = atts)
            store.putOutbox(item)
            item.localId
        }
        rebuild()
        dm.pendingTodosChanged()
        requestFlush()
        return id
    }

    private suspend fun sendConvTodoFiles(item: OutboxItem, step: (String) -> Unit): SendOutcome {
        fun t(n: String) = item.tags.firstOrNull { it.size >= 2 && it[0] == n }?.get(1)
        val conv = t("_conv") ?: return SendOutcome.Error("invalid: no conversation")
        val people = try { convPeople(conv) } catch (e: Exception) { return SendOutcome.Error("invalid: not a conversation with people") }
        if (!dm.todosHere(conv)) return SendOutcome.Error("waiting: " + sh.belfry.core.dm.DirectMessages.TODOS_NEED_ENC)
        val imetas = ArrayList<List<String>>()
        for ((i, a) in item.attachments.withIndex()) {
            val plain = store.blob(a.blobKey) ?: return SendOutcome.Error("invalid: the file is gone")
            val sealed = DmFiles.seal(plain, t("_key$i") ?: return SendOutcome.Error("invalid: no key"), t("_nonce$i") ?: return SendOutcome.Error("invalid: no nonce"))
            step(SendState.STEP_UPLOAD)
            val url = try {
                synchronized(uploaded) { uploaded["ct:" + sealed.x] } ?: (if (localOnly) ("dmc:" + sha256Hex(sealed.ciphertext)).let { k -> store.putBlob(k, sealed.ciphertext); LOCAL_BLOB + k }
                    else api().upload(signer, sealed.ciphertext, "file", "application/octet-stream") { sent, total -> step(SendState.uploading(sent, total)) })
                    .also { u -> synchronized(uploaded) { uploaded["ct:" + sealed.x] = u } }
            } catch (e: SignerTimeout) {
                setStatus { it.copy(signerTrouble = true) }
                return SendOutcome.Error("timeout: the signer did not answer")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                val said = e.message.orEmpty()
                return SendOutcome.Error(if (said.startsWith("upload failed")) said else "upload failed" + (said.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""))
            }
            imetas.add(sh.belfry.core.model.ConvTodoFiles.imeta(url, a.mime, a.size, sealed.x, sealed.ox, sealed.key, sealed.nonce, a.width, a.height, a.name))
        }
        val (k, tags, c) = if (sh.belfry.core.model.Expenses.concerns(Event("", "", 0, item.kind, item.tags, "")))
            Triple(item.kind, sh.belfry.core.model.ConvTodos.tags(people, item.tags.filter { !it[0].startsWith("_") } + imetas), item.content)
        else if (item.kind == sh.belfry.core.model.ConvTodos.TODO)
            sh.belfry.core.model.ConvTodos.create(people, item.content, t("due")?.toLongOrNull(), imetas)
        else sh.belfry.core.model.ConvTodos.comment(people, t("e") ?: return SendOutcome.Error("invalid: no to-do"), item.content, imetas)
        val id = try { dm.sendConvTodo(conv, k, tags, c, replaces = item.localId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            return SendOutcome.Error("waiting: " + (e.message ?: "the to-do could not be saved"))
        }
        noteOutId(item.localId, id)
        t("_to")?.let { to -> try { assignConvTodo(conv, id, to) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { } }
        return SendOutcome.Ok(null)
    }

    /** A new to-do TITLE in CONV (due DUE, unix seconds), then given to TO (null = nobody): a 2100, and a 2101 assign. */
    suspend fun addConvTodo(conv: String, title: String, to: String? = null, due: Long? = null, files: List<NewAttachment> = emptyList()): String {
        if (files.isNotEmpty()) return queueConvTodoFiles(
            conv, sh.belfry.core.model.ConvTodos.TODO, title,
            listOfNotNull(due?.let { listOf("due", it.toString()) }, to?.let { listOf("_to", it) }), files,
        )
        guard()
        val people = convPeople(conv)
        val (k, t, c) = sh.belfry.core.model.ConvTodos.create(people, title.trim(), due)
        val id = dmCall { dm.sendConvTodo(conv, k, t, c) }
        if (to != null) assignConvTodo(conv, id, to)
        return id
    }

    internal suspend fun outboxItem(localId: String): OutboxItem? = withContext(Dispatchers.IO) { store.getOutbox(localId) }

    /** An expense of CONV, a version of one, a comment on one, or its switch (docs/expenses.md §3): TAGS without the `p`s. */
    internal suspend fun sendConvMoney(conv: String, kind: Int, text: String, tags: List<List<String>>, files: List<NewAttachment>) {
        if (files.isNotEmpty()) { queueConvTodoFiles(conv, kind, text, tags, files); return }
        guard()
        dmCall { dm.sendConvTodo(conv, kind, sh.belfry.core.model.ConvTodos.tags(convPeople(conv), tags), text.trim()) }
    }

    /** Gives to-do ID of CONV to TO (me: a claim), or takes it off its assignee FROM (TO null: an unassign). */
    suspend fun assignConvTodo(conv: String, id: String, to: String?, from: String? = null) {
        guard()
        val people = convPeople(conv)
        val (k, t, c) = when {
            to == me -> sh.belfry.core.model.ConvTodos.action(people, id, "claim")
            to != null -> sh.belfry.core.model.ConvTodos.action(people, id, "assign", to)
            from != null -> sh.belfry.core.model.ConvTodos.action(people, id, if (from == me) "unclaim" else "unassign", if (from == me) null else from)
            else -> return
        }
        dmCall { dm.sendConvTodo(conv, k, t, c) }
    }

    /** Marks to-do ID of CONV done or open again. */
    suspend fun setConvTodoDone(conv: String, id: String, done: Boolean) {
        guard()
        val (k, t, c) = sh.belfry.core.model.ConvTodos.action(convPeople(conv), id, if (done) "done" else "undone")
        dmCall { dm.sendConvTodo(conv, k, t, c) }
    }

    /** I start (or stop) working on to-do ID of CONV (CH-113): `working` / `idle`. */
    suspend fun setConvTodoWorking(conv: String, id: String, working: Boolean) {
        guard()
        val (k, t, c) = sh.belfry.core.model.ConvTodos.action(convPeople(conv), id, if (working) "working" else "idle")
        dmCall { dm.sendConvTodo(conv, k, t, c) }
    }

    /** Deletes to-do ID of CONV (only its author's delete counts). */
    suspend fun deleteConvTodo(conv: String, id: String) {
        guard()
        val (k, t, c) = sh.belfry.core.model.ConvTodos.action(convPeople(conv), id, "delete")
        dmCall { dm.sendConvTodo(conv, k, t, c) }
    }

    /** A comment TEXT on to-do ID of CONV. */
    suspend fun commentConvTodo(conv: String, id: String, text: String, files: List<NewAttachment> = emptyList()) {
        if (files.isNotEmpty()) { queueConvTodoFiles(conv, sh.belfry.core.model.ConvTodos.COMMENT, text, listOf(listOf("e", id)), files); return }
        guard()
        val (k, t, c) = sh.belfry.core.model.ConvTodos.comment(convPeople(conv), id, text.trim())
        dmCall { dm.sendConvTodo(conv, k, t, c) }
    }

    /** My personal to-dos as a move reads them ([ConvTodos.moveWhat]). */
    fun personalForMove(): List<sh.belfry.core.model.ConvTodo> = dm.personalAsConv()

    /** Moving a to-do to another place (CH-109). */
    val todoMoves: TodoMoves by lazy {
        TodoMoves(object : TodoMoves.Host {
            override val me: String get() = this@Session.me
            override val world: World get() = _world.value
            override fun get(key: String): String? = store.get(key)
            override fun set(key: String, value: String) = store.set(key, value)
            override fun outboxItem(localId: String): OutboxItem? = store.getOutbox(localId)
            override fun outAs(localId: String): String? = sentAs(localId)?.takeIf { id -> synchronized(logLock) { id in logIds } }
            override suspend fun send(d: Draft): String = this@Session.send(d)
            override suspend fun discard(localId: String) = this@Session.discard(localId)
            override suspend fun tryAgain(localId: String) = this@Session.tryAgain(localId)
            override suspend fun sendPersonal(kind: Int, tags: List<Tag>, content: String): String { guard(); return dmCall { dm.sendTodo(kind, tags, content) } }
            override suspend fun sendConv(conv: String, kind: Int, tags: List<Tag>, content: String): String { guard(); return dmCall { dm.sendConvTodo(conv, kind, tags, content) } }
            override fun convPeople(conv: String): List<String> = this@Session.convPeople(conv)
            override fun convTodos(conv: String): List<sh.belfry.core.model.ConvTodo> = dms.value.convTodos[conv].orEmpty()
            override fun personalTodos(): List<sh.belfry.core.model.ConvTodo> = dm.personalAsConv()
            override suspend fun convTodosHere(conv: String): Boolean = dm.todosHere(conv)
        })
    }

    /** When this phone last sent a DM or e-mail (ms): a "dm" push right after it is my own copy (SPEC 19.19). */
    @Volatile var lastDmSentMs: Long = 0L
        private set

    // ---- a member link's last step: the name and username (POST /welcome, membership.md 2026-11-19) ----

    /** The name-and-username screen is due (a member link was just used on this device). */
    fun nameDue(): Boolean = !localOnly && store.get(K_NAME_DUE) == "1"
    fun clearNameDue() = store.remove(K_NAME_DUE)

    /** POST /welcome signed by my own key; SIGNED_IN (set, or nothing to pick) = to the chat. */
    suspend fun welcome(name: String, username: String): sh.belfry.core.model.WayIn.Outcome = withContext(Dispatchers.Default) {
        val body = buildJsonObject { put("name", JsonPrimitive(name.trim().take(100))); put("username", JsonPrimitive(username.trim().lowercase())) }
        val (status, obj) = try { api().signedFetch(signer, community.apiBase + "/welcome", "POST", body) } catch (e: Exception) {
            return@withContext sh.belfry.core.model.WayIn.Outcome(sh.belfry.core.model.WayIn.Screen.STAY, "No connection. Try again.")
        }
        sh.belfry.core.model.WayIn.next("welcome", status, obj, community.domain)
    }

    /** POST /username/check signed by my key: the line under "Pick a username:" and up to three suggestions. */
    suspend fun usernameCheck(username: String): Pair<String, List<String>>? = withContext(Dispatchers.Default) {
        val (status, obj) = try { api().signedFetch(signer, community.apiBase + "/username/check", "POST", buildJsonObject { put("username", JsonPrimitive(username.trim())) }) } catch (e: Exception) { return@withContext null }
        if (status != 200 || obj == null) null else sh.belfry.core.model.WayIn.usernameLine(obj, community.domain) to sh.belfry.core.model.WayIn.usernameOffers(obj)
    }

    /** A chip's tap under a direct message: add EMOJI, or take mine back (canvas home/conversation). */
    suspend fun toggleDmReaction(d: sh.belfry.core.dm.Dm, emoji: String) { lastDmSentMs = System.currentTimeMillis(); dmCall { dm.toggleReaction(d, emoji) } }

    /** Puts a refused direct message or e-mail back in the outbox. */
    suspend fun retryDm(rid: String) { lastDmSentMs = System.currentTimeMillis(); trace.tappedTryAgain(rid); dmCall { dm.retry(rid) } }

    /**
     * Try again on my direct message RID from its details (MSG-82): refused copies back in the queue, a message with no
     * send job left gets one ([DirectMessages.retry]); then every waiting send a fresh limit and a pass at once.
     */
    suspend fun tryAgainDm(rid: String) {
        val q = store.outbox().filter { it.dm == rid }
        if (q.isEmpty() || q.any { it.status == OutboxStatus.FAILED } || dms.value.items.any { it.rid == rid && it.failed != null }) retryDm(rid)
        else trace.tappedTryAgain(rid)
        sendNow()
    }

    /** Whether Try again can do anything for my direct message RID (MSG-82): else the details offer only Discard. */
    fun dmCanRetry(rid: String): Boolean = dm.canRetry(rid)

    fun markRead(conv: String) = dm.markRead(conv)

    // ---- read state (SPEC 19.27) ---------------------------------------------------------------------

    /** The channel is on screen, scrolled to the newest message, app in the foreground: read up to its newest message. */
    fun markChannelRead(groupId: String) {
        Unread.channelMark(_world.value, groupId)?.let { readSync.mark('c', groupId, it); receipts.readGroup(groupId) }
    }

    /** Town's mixed feed: channel GROUP_ID is read up to AT, what stood on show there ([sh.belfry.core.read.OnShow]); never to its newest by itself. */
    fun markChannelReadUpTo(groupId: String, at: Long) { readSync.mark('c', groupId, at); receipts.readGroup(groupId) }

    /** A thread is on screen: read up to its newest reply (the message itself when there is none). */
    fun markThreadRead(groupId: String, rootId: String) {
        Unread.threadMark(_world.value, groupId, rootId)?.let { readSync.mark('t', rootId, it); receipts.readGroup(groupId) }
    }

    /** The @Mentions list was opened: seen up to its newest mention. */
    fun markMentionsSeen(at: Long) = readSync.mark('m', "", at)

    /** The app goes to the background: what waits is published now. */
    fun flushRead() = readSync.flush()

    // ---- pins (docs/one-shape.md §1) ------------------------------------------------------------------

    /** Pins [channel] at the top of my own menu, or unpins it. Guests, guest mode and the demo keep it on this device. */
    fun togglePin(channel: String) = pinSync.toggle(channel)

    /** A belfry admin pins [channel] for everyone, or unpins it: `pinned` in the channel-order event, every other key kept. */
    suspend fun setEveryonePin(channel: String, on: Boolean) {
        val w = _world.value
        val cur = w.everyonePins()
        val next = if (on) (if (channel in cur) cur else cur + channel) else cur.filter { it != channel }
        send(Actions.everyonePins(w.channelOrderContent, next, w.ctx.communityAdmins))
    }

    private inner class PinHost : PinSync.Host {
        override fun shared(): Boolean = !localOnly && !reading && !stopped && !(_guest.value != null && _world.value.amGuest)
        override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(me, payload)
        override suspend fun publish(content: String, minCreatedAt: Long, base: String) = withContext(Dispatchers.Default) {
            enqueueLock.withLock {
                // the newest list replaces one still waiting
                for (o in store.outbox()) if (o.kind == PinSync.KIND && o.status == OutboxStatus.QUEUED && o.tags.any { it.size >= 2 && it[0] == "d" && it[1] == sh.belfry.core.model.OneShape.PINS_D }) store.dropOutbox(o.localId)
                lastCreatedAt = Outbox.nextCreatedAt(maxOf(lastCreatedAt, minCreatedAt - 1), clock())
                store.putOutbox(OutboxItem(
                    localId = newLocalId(), target = Target.MAIN, kind = PinSync.KIND, content = content,
                    tags = listOf(listOf("d", sh.belfry.core.model.OneShape.PINS_D), Actions.CLIENT_TAG), createdAt = lastCreatedAt, base = base,
                ))
            }
            countOutbox()
            requestFlush()
        }
    }

    private inner class ReceiptHost : SessionReceipts.Host {
        override fun world(): World = _world.value
        override fun dms(): DmSnapshot = dm.snapshot.value
        override fun read(): ReadState = readSync.state.value
        // guests write theirs like members; reading guests, guest mode and the demo write none (receipts.md §2)
        override fun writes(): Boolean = !localOnly && !reading && !stopped
        override fun privateGroup(groupId: String): Boolean = privateNow(groupId)
        override fun newestIn(groupId: String): Long = synchronized(logLock) {
            var best = 0L
            for (e in log) {
                if (e.kind == sh.belfry.core.receipts.Receipts.KIND_GROUP || e.kind == sh.belfry.core.receipts.Receipts.KIND_PRIVATE) continue
                if (e.createdAt > best && e.tag("h") == groupId) best = e.createdAt
            }
            best
        }
        override suspend fun enqueueGroup(groupId: String, kind: Int, tags: List<List<String>>): Boolean = withContext(Dispatchers.Default) {
            if (_world.value.isLocked(groupId)) return@withContext false // not sent: nothing is written there from here
            enqueueLock.withLock {
                // a newer receipt replaces mine still waiting for that group (only one counts)
                for (o in store.outbox()) if (o.kind == kind && o.status == OutboxStatus.QUEUED && o.tags.any { it.size >= 2 && it[0] == "h" && it[1] == groupId }) store.dropOutbox(o.localId)
                lastCreatedAt = Outbox.nextCreatedAt(lastCreatedAt, clock())
                store.putOutbox(OutboxItem(localId = newLocalId(), target = Target.GROUPS, kind = kind, content = "", tags = tags + listOf(Actions.CLIENT_TAG), createdAt = lastCreatedAt))
            }
            countOutbox()
            requestFlush()
            true
        }
        override suspend fun sendDm(conv: String, tags: List<List<String>>): Boolean = dm.sendReceipt(conv, tags)
        override fun device(): String? = enc3?.device?.pubkey
    }

    private inner class SettingsHost : ReceiptSettings.Host {
        override fun shared(): Boolean = !localOnly && !reading && !stopped && !(_guest.value != null && _world.value.amGuest)
        override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(me, payload)
        override suspend fun publish(content: String, minCreatedAt: Long, base: String) = withContext(Dispatchers.Default) {
            enqueueLock.withLock {
                for (o in store.outbox()) if (o.kind == ReceiptSettings.KIND && o.status == OutboxStatus.QUEUED && o.tags.any { it.size >= 2 && it[0] == "d" && it[1] == ReceiptSettings.D }) store.dropOutbox(o.localId)
                lastCreatedAt = Outbox.nextCreatedAt(maxOf(lastCreatedAt, minCreatedAt - 1), clock())
                store.putOutbox(OutboxItem(
                    localId = newLocalId(), target = Target.MAIN, kind = ReceiptSettings.KIND, content = content,
                    tags = listOf(listOf("d", ReceiptSettings.D), Actions.CLIENT_TAG), createdAt = lastCreatedAt, base = base,
                ))
            }
            countOutbox()
            requestFlush()
        }
    }

    private inner class ReadHost : ReadSync.Host {
        override fun shared(): Boolean = !localOnly && !reading && !stopped && !(_guest.value != null && _world.value.amGuest)
        override suspend fun encryptToSelf(text: String): String = signer.nip44Encrypt(me, text)
        override suspend fun decryptFromSelf(payload: String): String = signer.nip44Decrypt(me, payload)
        override suspend fun publish(content: String, minCreatedAt: Long) = withContext(Dispatchers.Default) {
            enqueueLock.withLock {
                // a newer read state replaces one still waiting (only one counts on the relay anyway)
                for (o in store.outbox()) if (o.kind == ReadState.KIND && o.status == OutboxStatus.QUEUED && o.tags.any { it.size >= 2 && it[0] == "d" && it[1] == ReadState.READ_D }) store.dropOutbox(o.localId)
                lastCreatedAt = Outbox.nextCreatedAt(maxOf(lastCreatedAt, minCreatedAt - 1), clock())
                store.putOutbox(OutboxItem(
                    localId = newLocalId(), target = Target.MAIN, kind = ReadState.KIND, content = content,
                    tags = listOf(listOf("d", ReadState.READ_D), Actions.CLIENT_TAG), createdAt = lastCreatedAt,
                ))
            }
            countOutbox()
            requestFlush()
        }
    }

    /** Where a new conversation with INPUT goes (a name, name@domain, key, npub or e-mail address); null = not understood. */
    suspend fun convFor(input: String): String? {
        val w = _world.value
        return dm.convFor(input, w.people.map { (pk, name) -> DmCandidate(pk, name, w.profiles[pk]?.nip05) })
    }

    /**
     * Answers an e-mail card as the shared inbox channel (its admins only). Returns the email-id for
     * `dms.value.report(id)`. Reply all (docs/one-shape.md 4): [to] = the sender, [cc] = the others,
     * one `rcpt-to` each; [draftId] = the internal draft it sends. Once the bridge reports it
     * delivered, this device labels [threadId] (the thread's first card) `answered`, once.
     */
    suspend fun sendAsChannel(
        channel: String, to: String, subject: String, text: String, inReplyTo: String?, cardId: String, references: List<String> = emptyList(),
        cc: List<String> = emptyList(), draftId: String? = null, threadId: String = cardId,
    ): String = dmCall {
        guard()
        val w = _world.value
        val name = w.group(channel)?.name ?: channel
        // SPEC 19.33: from the channel's plain alias; References = the thread's other ids (last 10) then In-Reply-To
        val refs = (references.filter { it != inReplyTo }.takeLast(10) + listOfNotNull(inReplyTo)).joinToString(" ").ifEmpty { null }
        val id = dm.sendAsChannel(channel, name, to, subject, text, inReplyTo, cardId, w.mailLocal(channel), refs, cc, draftId)
        if (localOnly) {
            // the demo plays the bridge: the answer shows in the channel, with who it went to
            val key = groupsKey
            val copied = cc.filter { !it.equals(to, ignoreCase = true) }.distinct()
            // the names the card it answers gave (the bridge keeps them the same way)
            val card = w.all.firstOrNull { it.id == cardId }
            val names = HashMap<String, String>()
            if (card != null) {
                for (t in card.tags) if (t.size >= 3 && (t[0] == "to" || t[0] == "cc")) names[t[1].lowercase()] = t[2]
                card.tag("mail-from")?.let { a -> names[a.lowercase()] = card.tag("mail-name").orEmpty() }
            }
            fun named(a: String) = names[a.lowercase()].orEmpty()
            if (key != null) addToLog(listOf(Event("out-" + Random.hex(8), key, clock(), 9,
                listOf(listOf("h", channel), listOf("subject", subject), listOf("mail-to", to), listOf("to", to, named(to))) + copied.map { listOf("cc", it, named(it)) } +
                    listOf(listOf("sent-by", me), listOf("e", cardId, "", "reply"), listOf("client", "belfry-mail-out")) + listOfNotNull(draftId?.let { listOf("draft", it) }),
                text)))
        }
        answerOnDelivery(id, channel, threadId)
        id
    }

    private val answeredSent = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** docs/one-shape.md 4: after the delivery report says delivered, the thread's first card gets `answered` (once per e-mail). */
    private fun answerOnDelivery(emailId: String, channel: String, threadId: String) {
        scope.launch(Dispatchers.Default) {
            val r = withTimeoutOrNull(ANSWER_WAIT_MS) {
                dm.snapshot.first { it.report(emailId)?.status.let { s -> s == Report.DELIVERED || s == Report.FAILED } }.report(emailId)
            } ?: return@launch
            if (r.status != Report.DELIVERED || !answeredSent.add(emailId) || stopped) return@launch
            try { send(Actions.markAnswered(channel, threadId)) } catch (e: Exception) { /* guest mode or stopped: nothing to label */ }
        }
    }

    /** An e-mail's attachments with their bytes. */
    suspend fun attachmentsOf(d: Dm): List<MailPart> = withContext(Dispatchers.Default) { dm.attachmentsOf(d) }

    /** Asks the bridge again how my e-mails fared (also runs by itself after a send). */
    suspend fun checkReports() = try { dm.checkReports() } catch (e: Exception) { }

    private suspend fun <T> dmCall(block: suspend () -> T): T = withContext(Dispatchers.Default) {
        synchronized(closing) { if (closes) throw ActionException("closing", CLOSING_TEXT); writing++ }
        try { block() } catch (e: DmException) { throw ActionException("dm", e.message ?: "That did not work. Try again.") }
        finally { synchronized(closing) { writing-- } }
    }

    private inner class Host : DmHost {
        override val sealed: sh.belfry.core.sealed.SealedEngine? get() = this@Session.sealed
        override fun belfryKey(): String? = community.belfryPubkey
        override val me: String get() = this@Session.me
        override val domain: String get() = community.domain
        override fun isOwnDomain(d: String): Boolean = community.isOwnDomain(d)
        override val blossom: String get() = community.blossom
        override val localOnly: Boolean get() = this@Session.localOnly
        override val signer: Signer get() = this@Session.signer
        override fun now(): Long = clock()
        override fun bridgeKey(): String? = bridge
        override fun realName(pubkey: String): String = _world.value.realName(pubkey)
        override fun outbox(): List<OutboxItem> = store.outbox()
        override suspend fun enqueueSigned(target: Target, event: Event, dm: String?): String = this@Session.enqueueSigned(target, event, dm)
        override fun preparing(id: String) { if (!localOnly) trace.step(id, "DM", SendState.STEP_PREPARE) }
        override fun notPrepared(id: String) { trace.end(id, "not prepared", left = false) }
        override val isGuest: Boolean get() = _guest.value != null
        override fun outsideHere(): Boolean = outside.here()
        override fun putBlob(key: String, bytes: ByteArray) { store.putBlob(key, bytes) }
        override fun blob(key: String): ByteArray? = store.blob(key)
        override suspend fun enqueue(item: OutboxItem) {
            guardKept()
            store.putOutbox(item)
            countOutbox()
            requestFlush()
        }
        override suspend fun uploadSealed(bytes: ByteArray, progress: (Long, Long) -> Unit): String {
            // the demo plays the storage: the ciphertext stays on the device under a local address
            if (localOnly) { val k = "dmc:" + sha256Hex(bytes); progress(bytes.size.toLong(), bytes.size.toLong()); store.putBlob(k, bytes); return LOCAL_BLOB + k }
            return api().upload(signer, bytes, "file", "application/octet-stream", progress)
        }
        override fun renamed(from: String, to: String) { trace.rename(from, to) }
        override val enc3: Enc3? get() = this@Session.enc3
        override suspend fun encWrite(conv: String): sh.belfry.core.enc.EncWrite = encWriteDm(conv)
        // (asked while this session is being built too: then as it was kept)
        override fun keysWhole(): Boolean = enc3 == null || peopleRead?.invoke() ?: store.get("$K_CATCH_UP:enc-people")?.let { "\"top\"" in it && "\"gaps\":[]" in it } == true
        override suspend fun enqueueEnc(event: Event, dm: String, key: String): String = this@Session.enqueueEnc(event, dm, key)
        override suspend fun dropOutbox(localId: String) { enqueueLock.withLock { store.dropOutbox(localId) }; countOutbox() } // never brought back by a pass in flight
        override suspend fun takeOut(localIds: List<String>, keep: (drop: () -> Unit) -> Unit) {
            enqueueLock.withLock { keep { for (id in localIds) store.dropOutbox(id) } }
            countOutbox()
        }
        override fun whileOpen(block: () -> Unit) = synchronized(closing) { if (!stopped || localOnly) block() }
        override suspend fun queueAll(list: List<DmHost.Queued>, run: (put: () -> Unit) -> Unit) {
            guardKept()
            val items = queueItems(list)
            run { items.forEach { store.putOutbox(it) } }
            afterQueued(items)
        }
        override fun format3Since(): Long? = if (localOnly) null else encFormat.state().format3Since
        override suspend fun requeue(items: List<OutboxItem>) {
            for (o in items) store.putOutbox(o.copy(status = OutboxStatus.QUEUED, error = null))
            countOutbox()
            requestFlush()
        }
        override fun addLocalEvents(events: List<Event>) = addToLog(events)
        // (SPEC 19.91: on a signed-in socket; no whole answer = nothing this time, asked again at the next check)
        override suspend fun queryMain(filter: JsonObject): List<Event> = mainRelay?.queryAuthed(listOf(filter)) ?: emptyList()
        override suspend fun fetchBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
            http.boundedTo(Request.Builder().url(url).build(), sh.belfry.core.net.HttpTimeouts.transferMs(0)).execute().use { res ->
                if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
                res.body?.bytes() ?: ByteArray(0)
            }
        }
        // "no answer" is not "nobody" (fourth review 1): convFor never turns a member into e-mail in clear on a failed lookup
        override suspend fun nip05(name: String): String? = when (val a = Discovery.nip05Answer(name, community.domain, http)) {
            is Discovery.Nip05Answer.Key -> a.pubkey
            Discovery.Nip05Answer.None -> null
            Discovery.Nip05Answer.Failed -> throw java.io.IOException("no NIP-05 answer")
        }
        // someone waits on Next: an answer in 6 s or none (iOS DirectMessages.quick)
        override suspend fun nip05At(name: String, domain: String): Discovery.Nip05Answer = Discovery.nip05Answer(name, domain, quickHttp)
        // known on this device first (the register's answers, the members), else the belfry's register (POST /whois)
        override suspend fun accountKind(pubkey: String): String {
            val w = _world.value
            w.ctx.kinds[pubkey]?.let { return it }
            if (pubkey in w.memberKeys() || members.directory.value.any { it.pubkey == pubkey }) return "member"
            return api().whois(signer, listOf(pubkey))[pubkey].orEmpty()
        }
        override fun later(delayMs: Long, block: suspend () -> Unit) {
            scope.launch(Dispatchers.Default) {
                delay(delayMs)
                if (!stopped) try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
            }
        }
    }

    // ---- the belfry's HTTP API (signed as me) ----------------------------------------------------------

    private fun api(): BelfryApi = BelfryApi(community, http)

    /** Belfry events: tickets, applications, the belfry's API (engine/Events.kt). */
    val events: EventsService by lazy { EventsService(this) }

    /** Membership: roles, requests, the directory, the charter, a guest's request (engine/Members.kt). */
    val members: MembersService by lazy { MembersService(this) }
    /** Channels' e-mail addresses through the belfry (SPEC 19.60). */
    val mailAlias: MailAliasService by lazy { MailAliasService(this) }
    /** The printed card a group was started from, for its stewards (SPEC 19.76). */
    val groupCards: GroupCardService by lazy { GroupCardService(this) }

    /** Link previews built on this device (SPEC 19.87; engine/LinkPreviewService.kt). */
    val linkPreviews: LinkPreviewService by lazy { LinkPreviewService(this) }
    internal val httpClient: OkHttpClient get() = http
    internal fun previewUploadApi(): BelfryApi = api()
    internal fun guardWrite() = guard()

    /** Sign in to another app with this account through the belfry (engine/RemoteApps.kt, SPEC 19.47). */
    val remoteApps: RemoteAppsService by lazy { RemoteAppsService(this) }
    /** My agent's prompt (docs/belfry-agents.md §12). */
    val agentPrompt: AgentPromptService by lazy { AgentPromptService(this) }
    /** Mail client (docs/imap.md): IMAP / SMTP passwords for this member. */
    val mailClients: MailClientsService by lazy { MailClientsService(this) }

    // ---- outside messages (docs/outside-messages.md; MSG-95…103) ----
    /** Outside messages: on for me here, profiles, the lookup, the switch, the decisions. */
    // not `by lazy`: the init block reaches it (receipts' settings, outsideChanged) before a delegate declared here exists
    val outside: OutsideService get() = outsideService ?: synchronized(this) { outsideService ?: OutsideService(this).also { outsideService = it } }
    @Volatile private var outsideService: OutsideService? = null
    /** What I decided about outside people (Message requests), from my settings on every device. */
    val outsidePeople: StateFlow<Map<String, sh.belfry.core.dm.Outside.Entry>> get() = receipts.settings.outsidePeople
    internal fun guestSession(): Boolean = _guest.value != null
    internal fun launchBg(block: suspend () -> Unit) { scope.launch(Dispatchers.Default) { block() } }
    internal suspend fun decideOutside(key: String, state: sh.belfry.core.dm.Outside.State, upto: Long?) = receipts.settings.decideOutside(key, state, upto)
    /** belfry.json, my decisions or a profile changed: the Messages screens get the outside view again. */
    // read and handed over in one go: a view read before a decision, handed over after it, brought an accepted request back
    internal fun outsideChanged() { synchronized(dm) { dm.setOutside(outside.view(receipts.settings.outsidePeople.value)) } }
    /** An answer to someone outside, or a message to them (New message): the usual send ([sendDm]) on `x:<key>`. */
    fun outsideConv(key: String): String = sh.belfry.core.dm.Outside.conv(key)

    /** Demo only (tests): outside messages on; the demo's people known. */
    fun demoOutsideOn() { if (!localOnly) return; outside.demoOn(); outsideChanged() }

    /**
     * Demo only (tests): FROM (an outside key) writes TEXT as the belfry hands it to me (§3): a kind 14 by the belfry key
     * with `outside-from`, read through the same reader as a real copy. SEALER: a forged copy, "by" another key.
     */
    fun demoOutside(from: String, text: String, at: Long = clock(), nip04: Boolean = false, id: String = sh.belfry.core.crypto.sha256Hex(java.util.UUID.randomUUID().toString()), by: String? = null) {
        if (!localOnly) return
        dm.demoOutside(from, text, at, nip04, id, by)
    }

    /** Demo only (tests): the belfry's report on my outside answer RID: "delivered", or "failed" with its code. */
    fun demoOutsideReport(rid: String, status: String, code: String = "") = dm.demoOutsideReport(rid, status, code)
    /** End-to-end encrypted conversations: screens only, the demo fills them (canvas "Messages · encryption"). */
    val encryption: EncryptionService by lazy { EncryptionService(this) }

    /** For the services: refuses a write in guest mode (opens the Join sheet). */
    internal fun checkWrite() = guard()

    /** For the services: belfry.json again after a change it reflects (admins, agents); best effort. */
    internal suspend fun refreshCommunityQuietly() { try { refreshCommunity() } catch (e: Exception) { } }

    /** For the services: build the world again now (after a local change that is not an event). */
    internal fun rebuildNow() = rebuild()

    /** For the services: the demo's own events, as if a relay had sent them. */
    internal fun addLocalEvents(events: List<Event>) = addToLog(events)

    /** WRITE: it changes something at the belfry (refused in guest mode). */
    internal suspend fun <T> apiCall(write: Boolean, block: suspend (BelfryApi) -> T): T { if (write) guard(); return call(block) }
    /** The zone times are set in on this device (a new version of an event keeps it). */
    internal val zoneId: String get() = zone.id
    /** The demo: events "published" by others (the belfry's groups key issuing a ticket). */
    internal fun addLocal(events: List<Event>) = addToLog(events)

    private suspend fun <T> call(block: suspend (BelfryApi) -> T): T = withContext(Dispatchers.Default) {
        try {
            block(api())
        } catch (e: ApiException) {
            throw ActionException(e.code, e.message ?: "That did not work. Try again.")
        } catch (e: IOException) {
            throw ActionException("network", "No connection to the belfry. Check your connection and try again.")
        }
    }

    // The belfry refuses a NIP-98 authorization it has seen: two identical signed GETs in the same
    // second share an event id. Same-URL GETs are spaced out.
    private val getLock = Mutex()
    private val lastGet = HashMap<String, Long>()
    private suspend fun <T> spaced(url: String, block: suspend () -> T): T = getLock.withLock {
        val wait = (lastGet[url] ?: 0) + 1100 - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        try { block() } finally { lastGet[url] = System.currentTimeMillis() }
    }

    /**
     * A guest link for a channel. PEOPLE 1 or 50; LINK_DAYS 1, 7 or 30. AGENT: a link for one AI
     * agent that joins as my own (show its [GuestLink.agentUrl]). Throws [ActionException].
     */
    suspend fun createGuestLink(channel: String, people: Int = 1, linkDays: Int = 1, agent: Boolean = false): GuestLink {
        guard()
        if (localOnly) {
            val token = "demo-" + Random.hex(12)
            return GuestLink("https://chat.${community.domain}/join/$token", "https://belfry.${community.domain}/invite/$token.md", if (agent) 0 else 30, if (people == 50 && !agent) 50 else 1, linkDays, null, agent)
        }
        return call { it.createGuestLink(signer, channel, people, linkDays, agent) }
    }

    /** What inviting someone who is here already did. */
    enum class Invited { ADMITTED, ASKED, SENT, GUEST }

    /**
     * Brings someone who is here already into GROUP_ID (the web's inviteMember): a guest of another
     * channel becomes this one's guest (`POST /channel-guests`, no message); a member gets one direct
     * message with the channel's link, and in a closed pod I administer is admitted first (9000);
     * a closed pod I don't administer: the message says it takes an application. Throws [ActionException].
     */
    suspend fun inviteMember(groupId: String, pubkey: String): Invited {
        guard()
        val w = _world.value
        if (w.isGuest(pubkey)) {
            val got = if (localOnly) ChannelGuest(added = true, already = false, member = false) else call { it.addChannelGuest(signer, groupId, pubkey) }
            if (!got.member) return Invited.GUEST
        }
        val g = w.group(groupId)
        var state = Invited.SENT
        if (g != null && g.closed && pubkey !in g.members) {
            if (w.canAdmin(g)) { send(Actions.admit(groupId, pubkey)); state = Invited.ADMITTED } else state = Invited.ASKED
        }
        sendDm("n:$pubkey", w.inviteText(groupId, state == Invited.ASKED))
        return state
    }

    // ---- push notifications (docs/push.md) ----------------------------------------------------------

    private var demoNotifications = sh.belfry.core.push.NotificationSettings()

    private val _notifications by lazy { MutableStateFlow(keptNotificationSettings()) }
    /** My notification settings as they stand here, live: a change shows everywhere at once (the bell; Xavier, 2026-12-22). */
    val notificationsNow: StateFlow<sh.belfry.core.push.NotificationSettings?> get() = _notifications
    /** Counts the changes made or answered here: a read that began before one is out of date. */
    @Volatile private var notificationsTurn = 0

    private fun keepNotifications(n: sh.belfry.core.push.NotificationSettings) {
        if (localOnly) demoNotifications = n
        else try { store.set(K_NOTIF_SETTINGS, n.toJson().toString()) } catch (e: Exception) { }
        _notifications.value = n
    }

    /** GOT with my changes still in the outbox on top (not [except]'s: it was just answered). */
    private fun withQueuedNotifications(got: sh.belfry.core.push.NotificationSettings, except: String? = null): sh.belfry.core.push.NotificationSettings {
        var out = got
        for (o in store.outbox()) if (o.localId != except && o.callKey?.startsWith("notifications:") == true) {
            parseJsonOrNull(o.body ?: "").obj()?.get("set").obj()?.let { out = out.merged(it) }
        }
        return out
    }

    /** Registers this phone (FCM [token], device key, name) for push. Throws [ActionException]. */
    suspend fun registerPush(token: String, keyB64: String, name: String): String {
        if (localOnly) return "demo"
        return call { it.addPushDevice(signer, token, keyB64, name) }
    }

    /** Stops pushes to [token]; best effort (sign-out goes on offline). */
    suspend fun unregisterPush(token: String) {
        if (localOnly) return
        try { call { it.removePushDevice(signer, token) } } catch (e: ActionException) { }
    }

    /** My notification settings (cached locally for offline use). Throws [ActionException] if unreachable and uncached. */
    suspend fun notificationSettings(): sh.belfry.core.push.NotificationSettings {
        if (localOnly) return demoNotifications
        return try {
            val turn = notificationsTurn
            val got = call { api -> spaced(community.apiBase + "/notifications") { api.notifications(signer) } }
            // changed here meanwhile: the answer may be from before it
            val kept = if (turn != notificationsTurn) keptNotificationSettings() else null
            kept ?: withQueuedNotifications(got).also { keepNotifications(it) }
        } catch (e: ActionException) {
            val cached = parseJsonOrNull(store.get(K_NOTIF_SETTINGS) ?: "").obj()?.let { sh.belfry.core.push.NotificationSettings.parse(it) }
            if (e.code == "network" && cached != null) cached else throw e
        }
    }

    /** UI-72: my notification settings as last read here (null: never read on this device; the demo: its own). */
    fun keptNotificationSettings(): sh.belfry.core.push.NotificationSettings? =
        if (localOnly) demoNotifications else parseJsonOrNull(store.get(K_NOTIF_SETTINGS) ?: "").obj()?.let { try { sh.belfry.core.push.NotificationSettings.parse(it) } catch (e: Exception) { null } }

    /** Changes them ([set]: one switch or one channel's level) and returns them as now. Throws [ActionException]. */
    suspend fun setNotifications(set: kotlinx.serialization.json.JsonObject): sh.belfry.core.push.NotificationSettings {
        guard()
        if (localOnly) return demoNotifications.merged(set).also { keepNotifications(it) }
        // UI-73: recorded at once (the kept copy), sent from the outbox; the belfry's answer is kept when it comes
        val next = (keptNotificationSettings() ?: sh.belfry.core.push.NotificationSettings()).merged(set)
        notificationsTurn++
        keepNotifications(next)
        queueCall("/notifications", buildJsonObject { put("set", set) }, notificationsKey(set))
        return next
    }

    /** One queued notifications change per switch or channel: a newer one for the same replaces it. */
    private fun notificationsKey(set: kotlinx.serialization.json.JsonObject): String =
        "notifications:" + set.entries.sortedBy { it.key }.joinToString(",") { (k, v) -> (v as? kotlinx.serialization.json.JsonObject)?.keys?.sorted()?.joinToString(",") { "$k.$it" } ?: k }

    /** My own agents and how many I may have (kept for [keptMyAgents]). Throws [ActionException]. */
    suspend fun myAgents(): MyAgents {
        if (localOnly) return MyAgents(community.agents.filterValues { it == me }.keys.map { MyAgent(it, _world.value.realName(it), "") }, 1)
        return call { it.myAgents(signer) }.also { Kept.put(store, Kept.MY_AGENTS, Kept.myAgentsJson(it)) }
    }

    /** UI-72: my agents as last answered here; null when never read on this device (the demo: its own answer). */
    fun keptMyAgents(): MyAgents? =
        if (localOnly) MyAgents(community.agents.filterValues { it == me }.keys.map { MyAgent(it, _world.value.realName(it), "") }, 1)
        else Kept.read(store, Kept.MY_AGENTS, Kept::myAgents)

    /**
     * MINE: a guest agent becomes my own (a member for as long as I am one); else my agent (or, for
     * an admin, anyone's) is removed. belfry.json's `agents` follows at once here, then from the
     * belfry. Codes: not_member, unknown, taken, not_guest_agent, not_inviter, limit (refused on
     * older belfries), not_agent, not_yours.
     */
    suspend fun setMyAgent(pubkey: String, mine: Boolean): MyAgents {
        guard()
        val out = if (localOnly) null else call { it.setMyAgent(signer, pubkey, mine) }
        if (out != null) Kept.put(store, Kept.MY_AGENTS, Kept.myAgentsJson(out))
        community = community.copy(agents = if (mine) community.agents + (pubkey to me) else community.agents - pubkey)
        rebuild()
        if (!localOnly) launchSafely { refreshCommunity() }
        return out ?: myAgents()
    }

    /**
     * UI-65: its member renames an agent of theirs (1 to 60 characters; `POST /agents {pubkey, name}`). The name shows here at
     * once (belfry.json's `agent_names` follows from the belfry). Throws [ActionException] with the words to show.
     */
    suspend fun renameAgent(pubkey: String, name: String) {
        guard()
        val n = name.trim()
        if (!sh.belfry.core.model.Profiles.nameOk(n)) throw ActionException("invalid_name", sh.belfry.core.model.Profiles.NAME_LIMIT)
        // UI-73: the name shows at once; `POST /agents {pubkey, name}` from the outbox, belfry.json follows its answer
        if (!localOnly) queueCall("/agents", buildJsonObject { put("pubkey", JsonPrimitive(pubkey)); put("name", JsonPrimitive(n)) }, "agent-name:$pubkey")
        community = community.copy(agentNames = community.agentNames + (pubkey to n))
        rebuild()
    }

    /** Who USERNAME is on this belfry (a profile link, UI-68). */
    sealed interface Username {
        data class Found(val pubkey: String) : Username
        data object NoOne : Username
        /** No answer (offline, an error): ask again later. */
        data object NoAnswer : Username
    }

    /** USERNAME@<this belfry> as a key: from the profiles held here first, else NIP-05 (the demo: only the profiles). */
    suspend fun findUsername(username: String): Username {
        val u = username.lowercase()
        val w = _world.value
        w.profiles.entries.firstOrNull { sh.belfry.core.model.ProfileLink.username(it.value.nip05, community.domain) == u }?.let { return Username.Found(it.key) }
        if (localOnly) return Username.NoOne
        return when (val a = withContext(Dispatchers.IO) { Discovery.nip05Answer(u, community.domain, http) }) {
            is Discovery.Nip05Answer.Key -> Username.Found(a.pubkey)
            Discovery.Nip05Answer.None -> Username.NoOne
            Discovery.Nip05Answer.Failed -> Username.NoAnswer
        }
    }

    /** A guest link opened while signed in: this account gets the channel (no second account). */
    suspend fun joinWithAccount(token: String): JoinedAccount {
        if (localOnly) return JoinedAccount("general", true, false)
        val joined = call { it.joinWithAccount(signer, token) }
        if (joined.member) { becameMember(joined.channel); return joined }
        if (joined.guest && _guest.value == null) setGuest(GuestInfo(joined.channel, false, card = joined.card))
        relay(Target.GROUPS)?.let { subscribeLive(Target.GROUPS, it) } // the new channel's history
        return joined
    }

    /** The belfry just made a group for me (a printed card's claim, SPEC 19.72): the groups relay is asked again, for it and its history. */
    internal suspend fun groupsAgain() {
        if (localOnly) return
        try { relay(Target.GROUPS)?.let { subscribeLive(Target.GROUPS, it) } } catch (e: Exception) { }
    }

    /**
     * Join from guest mode, or save a guest account (SPEC 19.26): a 6-digit code goes by e-mail to
     * EMAIL. NAME: in guest mode (required there), else null. Throws [GuestJoinException].
     */
    suspend fun guestSave(email: String, name: String? = null) {
        val n = name?.let(GuestMode::cleanName)
        if (reading && n.isNullOrEmpty()) throw GuestJoinException("name_needed")
        if (!GuestMode.isEmail(email)) throw GuestJoinException("invalid")
        if (localOnly) { delay(300); return } // demo: no mail; the code is 123456
        guestCall { it.guestSave(signer, email.trim(), n) }
    }

    /**
     * The code from the e-mail: the account is saved under that address (and, in guest mode, that
     * name: the channel then gets the join line). Guest mode ends. Throws [GuestJoinException]
     * (`taken` with [GuestJoinException.moved]: sign in with that address instead).
     */
    /**
     * The guest's code. Returns a [GuestSignIn] when the address is another account's here and the
     * belfry opened a session for it on this phone's new key (canvas onboarding/guest-code v41):
     * the caller swaps this guest for that account. Null otherwise (saved, or a member now).
     */
    suspend fun guestVerify(email: String, code: String, name: String? = null, summary: String? = null): GuestSignIn? {
        val n = name?.let(GuestMode::cleanName)?.takeIf { it.isNotEmpty() }
        val g = _guest.value
        // SUMMARY (the e-mail summary, `weekly` or `monthly`) goes only when a topic card's reading guest
        // follows that topic with a name and an e-mail (SPEC 19.77); nowhere else, whatever a screen passed
        val sum = if (summary != null && n != null && g != null && GuestTopic.here(g.reading, g.channel, g.card, g.channel)) GuestTopic.summary(summary) else null
        summarySent = sum
        if (localOnly) { // demo: what the belfry would do
            delay(300)
            if (email.trim().lowercase() == GuestMode.DEMO_TAKEN) throw GuestJoinException("taken", moved = true, nip05 = "ana@${community.domain}")
            if (code != GuestMode.DEMO_CODE) throw GuestJoinException("wrong_code", triesLeft = 4)
            if (g?.reading == true && n != null) addToLog(GuestMode.demoJoined(g.channel, me, n, clock()))
            if (g?.member != null) { becameMember(g.channel); return null }
        } else {
            // a guest of this device: a new session key, the one an account's session would be bound to
            var key = if (g != null) LocalSigner.random() else null
            val saved = try {
                guestCall { it.guestVerify(signer, email.trim(), code.trim(), n, key?.pubkey, sum) }
            } catch (e: GuestJoinException) {
                // 422 invalid with a session key: the key was refused, the code is not spent: another key, the same code
                if (key == null || e.code != "invalid") throw e
                key = LocalSigner.random()
                guestCall { it.guestVerify(signer, email.trim(), code.trim(), n, key.pubkey, sum) }
            }
            saved.signedIn?.let { return it.copy(secret = key!!.secretHex) }
            // a member link: a member now (`"member": true`). Never a guest any more on this device
            if (GuestMode.afterVerify(saved.member, saved.joined) == GuestMode.AfterVerify.MEMBER) {
                // a member link (canvas onboarding/member-link-name): the name and username come next, once
                store.set(K_NAME_DUE, "1")
                becameMember(g?.channel); return null
            }
        }
        if (g == null) return null
        setGuest(g.copy(saved = true, reading = false))
        _joinAsked.value = false
        rebuild()
        // the co-host link waiting for this: now it makes them a host of the event
        val token = g.coHost ?: return null
        joinWithAccount(token)
        _guest.value?.let { setGuest(it.copy(coHost = null)) }
        return null
    }

    /**
     * This device's guest became a member: no guest record, the register's answer for me is
     * "member" (so [World.amGuest] is false at once), the whole groups relay is asked for again,
     * and the app is told (once) to open the account anew.
     */
    internal fun becameMember(channel: String?) {
        kinds[me] = "member"
        setGuest(null)
        _joinAsked.value = false
        store.remove(K_GROUPS_FULL)
        store.remove(K_GROUPS_MARK)
        // what a guest was shown is no measure of what a member sees: everything once more (MSG-115)
        groupsRead.at.reset()
        encGroupsRead.at.reset()
        encPeople.at.reset()
        mainRead.forEach { it.at.reset() }
        store.remove(K_GROUPS_SEEN)
        rebuild()
        if (becameMemberTold) return
        becameMemberTold = true
        try { onBecameMember?.invoke(channel) } catch (e: Exception) { }
    }

    /**
     * Asks the register what I am. True: a member (or a member's agent); false: it answered and I
     * am a guest or hold no pass; null: no answer (offline, an old belfry, refused).
     */
    internal suspend fun registerSaysMember(): Boolean? {
        if (localOnly) return _guest.value == null && !_world.value.amGuest
        val got = try {
            api().whois(signer, listOf(me))
        } catch (e: ApiException) {
            // refused: this key holds no active pass at all (not a member)
            return if (e.status == 401 || e.status == 403) false else null
        } catch (e: Exception) {
            return null
        }
        val k = got[me]
        if (k != null) kinds[me] = k else kinds.remove(me)
        return k == "member" || k == "agent"
    }

    private suspend fun <T> guestCall(block: suspend (BelfryApi) -> T): T = withContext(Dispatchers.Default) {
        try {
            block(api())
        } catch (e: ApiException) {
            throw GuestJoinException(if (e.code in GuestMode.CODES) e.code else if (e.code == "network") "offline" else "failed", e.moved, e.nip05, e.triesLeft)
        } catch (e: IOException) {
            throw GuestJoinException("offline")
        }
    }

    /** The `summary` the last [guestVerify] sent (null: none): the demo and tests. */
    @Volatile var summarySent: String? = null
        private set

    /** The demo (and screenshots): this device as a guest of CHANNEL in guest mode. */
    fun demoGuestMode(channel: String, card: String? = null) {
        if (localOnly) setGuest(GuestInfo(channel, saved = false, reading = true, card = GuestTopic.card(card)))
    }

    /** Tests and screenshots only (SPEC 19.88): a guest member's session (not reading), for the private-group bar. */
    fun demoGuestMember(channel: String) {
        if (localOnly) setGuest(GuestInfo(channel, saved = true, reading = false))
    }

    /** Tests and screenshots only: the demo's community by another name (two of them side by side). */
    fun demoCommunityName(name: String) {
        if (!localOnly) return
        community = community.copy(name = name)
        rebuild()
    }

    /** Tests and screenshots only (SPEC 19.88): events into the demo's log as if they had arrived (opened rumors, a 9000…), the world rebuilt. */
    fun demoAddEvents(events: List<Event>) {
        if (!localOnly) return
        addToLog(events)
        rebuild()
    }

    private fun setGuest(g: GuestInfo?) {
        _guest.value = g
        onRecordChanged?.invoke(community, g)
    }

    /** Cities whose name starts with QUERY (2 characters at least). */
    suspend fun searchPlaces(query: String): PlaceResults {
        if (localOnly) return PlaceResults(People.demoPlaces(query), null)
        val r = call { it.searchPlaces(query) }
        return PlaceResults(r.places.map { Place(it.country, it.id, it.name, it.region, it.lat, it.lon, it.near) }, r.attribution)
    }

    /** A place that is not in the list: it takes the point of NEAR (a listed city). */
    suspend fun addPlace(name: String, country: String, near: Place): Place {
        guard()
        if (localOnly) return Place(country, "b:demo", name, null, near.lat, near.lon, near.name)
        val nearId = near.id ?: throw ActionException("invalid", "Pick the nearest city from the list first.")
        val p = call { it.addPlace(signer, name, country, nearId) }
        return Place(p.country, p.id, p.name, p.region, p.lat, p.lon, p.near)
    }

    /**
     * Makes someone an admin of the belfry, or not any more (belfry admins only). Codes:
     * `not_admin`, `not_member`, `guest_not_saved`, `agent`, `last_admin`.
     */
    suspend fun setAdmin(pubkey: String, admin: Boolean) {
        guard()
        if (!localOnly) call { it.setAdmin(signer, pubkey, admin) }
        val now = (community.admins.toSet() + extraAdmins).let { if (admin) it + pubkey else it - pubkey }
        if (localOnly) {
            community = community.copy(admins = now.toList())
        } else {
            extraAdmins = if (admin) extraAdmins + pubkey else extraAdmins - pubkey
            community = community.copy(admins = community.admins.filter { admin || it != pubkey })
            store.set(K_ADMINS, kotlinx.serialization.json.JsonArray(extraAdmins.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString())
            launchSafely { refreshCommunity() }
        }
        rebuild()
    }

    /** The channels I follow by e-mail (channel → `asap`, `weekly` or `monthly`) and the address they go to (cached locally for offline use). */
    suspend fun follows(): Follows {
        if (localOnly) return Follows("you@example.org", HashMap(demoFollows))
        return try {
            val got = call { api -> spaced(community.follows) { api.follows(signer) } }
            try {
                store.set(K_FOLLOWS, buildJsonObject {
                    put("email", JsonPrimitive(got.email))
                    put("by", buildJsonObject { got.byChannel.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }.toString())
            } catch (e: Exception) { }
            got
        } catch (e: ActionException) {
            val kept = keptFollows()
            if (e.code == "network" && kept != null) kept else throw e
        }
    }

    /** UI-72: my e-mail follows as last read here (null: never read on this device; the demo: its own). */
    fun keptFollows(): Follows? {
        if (localOnly) return Follows("you@example.org", HashMap(demoFollows))
        val o = parseJsonOrNull(store.get(K_FOLLOWS) ?: "").obj() ?: return null
        val email = (o["email"] as? JsonPrimitive)?.content ?: ""
        val by = o["by"].obj()?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap() ?: emptyMap()
        return Follows(email, by)
    }

    /** CHOICE: `asap`, `weekly`, `monthly` or `stop`. Returns what is in force now (null = not following). */
    suspend fun setFollow(channel: String, choice: String): String? {
        guard()
        if (localOnly) {
            if (choice == "stop") demoFollows.remove(channel) else demoFollows[channel] = choice
            return demoFollows[channel]
        }
        // UI-73: from the outbox when the belfry takes follows at its usual place; recorded at once
        if (community.follows == community.apiBase + "/me/follows") {
            val now = if (choice == "stop") null else choice
            keepFollow(channel, now)
            queueCall("/me/follows", buildJsonObject { put("channel", JsonPrimitive(channel)); put("frequency", JsonPrimitive(choice)) }, "follow:$channel")
            return now
        }
        val res = call { it.setFollow(signer, channel, choice) }
        keepFollow(channel, res)
        return res
    }

    /** CHANNEL's follow in the kept copy (null = not following). */
    private fun keepFollow(channel: String, res: String?) {
        try {
            val o = parseJsonOrNull(store.get(K_FOLLOWS) ?: "").obj()
            if (o != null) {
                val email = (o["email"] as? JsonPrimitive)?.content ?: ""
                val by = (o["by"].obj()?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap() ?: emptyMap()).toMutableMap()
                if (res == null) by.remove(channel) else by[channel] = res
                store.set(K_FOLLOWS, buildJsonObject {
                    put("email", JsonPrimitive(email))
                    put("by", buildJsonObject { by.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }.toString())
            }
        } catch (e: Exception) { }
    }

    /**
     * Claims a new username (UI-73): recorded at once, `POST /username` from the outbox, then the address goes into my
     * profile when the belfry answers. A name that can't be one is refused here (`invalid`). The demo does it at once.
     */
    suspend fun claimUsername(username: String) {
        val u = username.trim().lowercase()
        if (!USERNAME_RE.matches(u)) throw ActionException("invalid", "A username is 1 to 30 lowercase letters, digits, dots, dashes or underscores.")
        if (localOnly) { setUsername(u); return }
        queueCall("/username", kotlinx.serialization.json.buildJsonObject { put("username", JsonPrimitive(u)) }, "username")
    }

    /** The username waiting for the belfry (queued or refused), else null. */
    fun pendingUsername(): String? = queuedCall("username")?.body?.let { parseJsonOrNull(it).obj()?.s("username") }

    /** Changes my address here (`<username>@<domain>`) and puts it in my profile. Codes: `taken`, `invalid`, `not_member`, `own_key`. */
    suspend fun setUsername(username: String): String {
        guard()
        val nip05 = if (localOnly) "${username.trim().lowercase()}@${community.domain}" else call { it.setUsername(signer, username.trim().lowercase()) }
        send(Actions.setNip05(_world.value.myProfileJson, nip05))
        return nip05
    }

    /** Every session open on my key (this app on this phone is one of them), kept for [keptSessions]. */
    suspend fun sessions(): List<SessionInfo> {
        if (localOnly) return emptyList()
        return call { api -> spaced(community.apiBase + "/me/sessions") { api.sessions(signer) } }.also { Kept.put(store, Kept.SESSIONS, Kept.sessionsJson(it)) }
    }

    /** UI-72: my sessions as last read here (names, keys, dates: no token); null when never read on this device. */
    fun keptSessions(): List<SessionInfo>? = if (localOnly) null else Kept.read(store, Kept.SESSIONS, Kept::sessions)

    /** True when this row is the session this app runs on. */
    fun isThisSession(s: SessionInfo): Boolean = (signer as? BunkerSigner)?.bunker?.remotePubkey == s.bunkerPubkey

    /** Ends S: a session in the signer, or a sign-in on the community's website (only its key, ENC-112). */
    suspend fun endSession(s: SessionInfo) {
        if (localOnly) return
        if (s.website == null) return revokeSession(s.bunkerPubkey)
        val by = deviceKey()?.pubkey ?: return
        if (!call { it.revokeDevice(signer, null, s.clientPubkey ?: return@call false, by) }) throw ActionException("not_yet", sh.belfry.core.enc.EncDeviceText.FAILED)
    }

    suspend fun revokeSession(bunkerPubkey: String) {
        if (localOnly) return
        call { it.revokeSession(signer, bunkerPubkey) }
    }

    /** Admins: make the site a message links to (an nsite reference) the community's website. */
    suspend fun publishWebsite(ref: String, messageId: String) {
        guard()
        if (localOnly) return
        call { it.publishWebsite(signer, ref, messageId) }
    }

    companion object {
        const val SUB_RECEIPTS = "receipts"
        private const val COPIES_MS = 300L
        /** The receipts subscription is looked at again at most this often. */
        const val RECEIPT_WATCH_MS = 1_000L
        /** Today's kinds on the groups relay (the web chat's KINDS_GROUPS). */
        val KINDS_GROUPS = listOf(0, 39000, 39001, 39002, 9, 1111, 1010, 7, 9007, 9002, 9008, 9000, 9001, 9005, 9021, 9022, 1068, 1018, 5, 1985, 30078, 2100, 2101, 2102, 2103, 2110, 31925, 8534, 8535, 8536, 8538)
        val KINDS_MAIN = listOf(0, 31922, 31923, 31925, 30023, 30402, 5)
        /** Demo-only picture addresses: `https://blob.local/<blob key>` (see [localBlob]). */
        const val LOCAL_BLOB = "https://blob.local/"
        const val K_BRIDGE = "bridge-key"
        /** UI-75: the sync log ([sh.belfry.core.outbox.SyncLog]). */
        const val K_SYNC_LOG = "sync-log"
        const val K_GOING = "outbox-going"
        const val K_MADE = "outbox-made-groups"
        const val K_GROUPS_KEY = "groups-key"
        /** Set once the groups relay sent everything it shows a member (see [GroupFilters]). */
        const val K_EXPENSES = "expenses-read"
        const val K_GROUPS_FULL = "groups-full-1"
        /** The groups relay's catch-up mark: the newest event this device had at an authenticated EOSE. */
        const val K_GROUPS_MARK = "groups-mark"
        /** `catch-up:<stream>`: how far each stream was read whole ([CatchUp]). */
        const val K_CATCH_UP = "catch-up"
        /** This many events on one live question: its answer may have been cut (the community relay's limit is 300 a filter). */
        const val CUT_FROM = 100
        private const val PAGE_MS = 10_000L
        /** Between two pages of a long read. */
        internal const val BEHIND_PAUSE_MS = 400L
        internal const val BEHIND_AGAIN_MS = 60_000L
        const val K_NAME_DUE = "welcome-name-due"
        /** §29: the model the belfry last took for my session. */
        const val K_DEVICE_NAMED = "session-device-named"
        const val K_GROUPS_SEEN = "groups-seen"
        /** SPEC 19.88: an outbox item's error while format 3 holds a group write (`held: enc3:<REASON>[:who]`). */
        const val HELD_PREFIX = "enc3:"
        /** A group became private, or who is in it changed, while a message was on its way out: tried again at once. */
        internal const val NOT_KEPT = "waiting: sent, but this phone could not keep it (is its storage full?)"
        internal const val GROUP_NOT_READ = "waiting: the group's settings weren't read on this connection yet"
        /** Something of mine that is replaced whole: what is there now isn't known, so nothing is written over it ([Rebase]). */
        /** Something newer was there each time ([sendWhole]). */
        internal const val NEWER_THERE = "waiting: something newer was written meanwhile"
        private const val WHOLE_ROUNDS = 3
        /** An earlier try may have arrived and been undone, or not ([sendWhole]). */
        internal const val CHANGED_MEANWHILE = "invalid: This was changed on another device meanwhile. Try again puts your change on it."
        internal const val MINE_NOT_READ = "waiting: the relay did not say what is there now"
        internal const val DATED_AHEAD = "waiting: what is there now carries a later date than the relay takes yet"
        internal const val GROUP_ABSENT = "invalid: the server says this group isn't there"
        internal const val GROUP_MOVED = "waiting: who can read this group changed"
        /** What says who is in a group and whether it is private. */
        private val GROUP_STATE_KINDS = setOf(9000, 9001, 9002, 9007, 9008, 9022, 39000, 39001, 39002, 39003)
        /** SPEC 19.88: private groups whose 8571 / 8572 were read from their start once. */
        const val K_ENC_GROUPS_SEEN = "enc-groups-seen"
        /** The closed and private groups I was in at the last look ([groupsJoined]). */
        /** What [RelayCopies] decided. */
        const val K_COPIES = "relay-copies"
        const val K_GROUPS_IN = "groups-in"
        const val K_ADMINS = "extra-admins"
        const val K_ABSENT = "groups-absent"
        const val K_MAIL_ADDRESSES = "mail-addresses"
        const val K_MAIL_OFF = "mail-off"
        const val K_NOTIF_SETTINGS = "notif-settings"
        const val K_FOLLOWS = "follows"
        const val ARCHIVED_TEXT = "This group is archived or deleted: nothing can be posted in it."
        const val K_DISCOVERY_ETAG = "belfry-json-etag"
        /** belfry.json is asked again on a return to the foreground once this long (seconds) after the last time. */
        const val BELFRY_JSON_EVERY_S = 300L
        const val LISTS_RETRY_MS = 2_000L
        const val LISTS_RETRIES = 3
        private const val RECHECK_MS = 30_000L
        /** How often the session looks whether the groups relay's NIP-11 key is due (SPEC 19.94; the cache decides). */
        private const val RELAY_KEY_LOOK_MS = 60_000L
        private const val K_SEEN_SENT = "seen-sent:"
        internal const val MAX_FILTERS_PER_REQ = 10
        internal fun chunkFilters(fs: List<JsonObject>, max: Int = MAX_FILTERS_PER_REQ): List<List<JsonObject>> =
            if (fs.isEmpty()) emptyList() else fs.chunked(maxOf(1, max))
        internal fun liveSubId(part: Int): String = if (part == 0) SUB else "$SUB-${part + 1}"
        internal fun isLiveSub(sub: String): Boolean = sub == SUB || sub.startsWith("$SUB-")
        private const val SUB = "main"
        private const val REBUILD_MS = 100L
        private const val WATCHDOG_MS = 15_000L
        private const val CATCH_UP_GAP_MS = 2_000L
        const val SEALED_UPKEEP_MS = 6 * 3600 * 1000L
        const val K_SEALED_STATE = "sealed-state"
        /** The session names of my head's devices as last read (device key → name): the waiting view offline. */
        const val K_SEALED_HEAD_NAMES = "sealed-head-names"
        /** Tests shorten it. */
        const val CLOSING_TEXT = DirectMessages.CLOSED
        const val FINISH_MS = 30_000L
        @Volatile var PUBLISH_TIMEOUT_MS = 15_000L
        /** A signer request at least this slow gets a line of its own in the send trace. */
        const val SLOW_SIGNER_MS = 1_000L
        /** How long the demo's belfry takes to answer a button. */
        @Volatile var DEMO_ANSWER_MS = 900L
        /** How long a reply sent as a channel waits for its delivery report before it is no longer labelled answered. */
        const val ANSWER_WAIT_MS = 24 * 3600 * 1000L
    }
}

/** A username the belfry can take (docs/membership.md): 1 to 30 of a-z 0-9 . _ -, letters or digits at both ends. */
private val USERNAME_RE = Regex("^[a-z0-9](?:[a-z0-9._-]{0,28}[a-z0-9])?$")
