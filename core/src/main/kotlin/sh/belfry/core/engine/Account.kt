package sh.belfry.core.engine

import sh.belfry.core.net.eventDoor
import sh.belfry.core.net.applyToJoin
import sh.belfry.core.net.publicCharter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import sh.belfry.core.crypto.Hex
import sh.belfry.core.model.CardError
import sh.belfry.core.model.CardFailed
import sh.belfry.core.model.CardForm
import sh.belfry.core.model.CardInfo
import sh.belfry.core.model.CardKind
import sh.belfry.core.model.CardLink
import sh.belfry.core.model.Cards
import sh.belfry.core.model.HashtagState
import sh.belfry.core.net.CardsApi
import sh.belfry.core.crypto.Keys
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.BelfryApi
import sh.belfry.core.net.BunkerSigner
import sh.belfry.core.net.BunkerUrl
import sh.belfry.core.net.Community
import sh.belfry.core.net.Discovery
import sh.belfry.core.net.InviteInfo
import sh.belfry.core.net.InviteLink
import sh.belfry.core.net.MemberAddress
import sh.belfry.core.net.NativeSignIn
import sh.belfry.core.net.SessionException
import sh.belfry.core.net.SessionFailure
import sh.belfry.core.net.SignIn
import sh.belfry.core.net.SignInException
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.SignerTimeout
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.unixNow
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.store.Store
import java.io.IOException
import java.time.ZoneId

/** What is wrong with the phone's secure storage: it can't be read just now (nothing is lost), or its key had to be replaced (signed out). */
enum class VaultTrouble { NONE, WAITING, REPLACED }

/**
 * Secure storage for the few secrets (the app implements it with its Keystore-encrypted
 * `Secrets`): the saved session (bunker URL + this device's session key) and the keys of flows
 * in progress. Values are never logged.
 */
interface Vault {
    /** How the phone's secure storage does, for the first screen. */
    fun trouble(): VaultTrouble = VaultTrouble.NONE
    /** One more try at what [trouble] is about. */
    fun tryAgain() {}
    /** They signed in again after [VaultTrouble.REPLACED]. */
    fun told() {}
    fun get(name: String): String?
    fun set(name: String, value: String)
    fun remove(name: String)
    /** Something is kept under NAME, readable or not ([get] says null for both). */
    fun has(name: String): Boolean = get(name) != null
    /** What is under NAME can never be read again, and the phone says so itself (its key is gone); false: it doesn't say. */
    fun lost(name: String): Boolean = false
    /** Written for good, or false (the sealed keys check before publishing what depends on them). */
    fun setChecked(name: String, value: String): Boolean = try { set(name, value); get(name) == value } catch (e: Exception) { false }
}

class MemoryVault : Vault {
    private val map = HashMap<String, String>()
    @Synchronized override fun get(name: String): String? = map[name]
    @Synchronized override fun set(name: String, value: String) { map[name] = value }
    @Synchronized override fun remove(name: String) { map.remove(name) }
}

/** What is kept between launches so the app opens offline. Lives in the [Vault]. */
data class SavedSession(
    val community: Community,
    /** Empty for the demo. */
    val bunkerUrl: String,
    /** This device's session key (the NIP-46 client key); the demo's own key in the demo. */
    val clientSecret: String,
    /** The member's public key. */
    val pubkey: String,
    val guest: GuestInfo? = null,
    val demo: Boolean = false,
) {
    fun toJsonString(): String = buildJsonObject {
        put("community", community.toJson())
        put("bunkerUrl", JsonPrimitive(bunkerUrl))
        put("clientSecret", JsonPrimitive(clientSecret))
        put("pubkey", JsonPrimitive(pubkey))
        if (guest != null) put("guest", buildJsonObject {
            put("channel", JsonPrimitive(guest.channel)); put("saved", JsonPrimitive(guest.saved))
            if (guest.coHost != null) put("cohost", JsonPrimitive(guest.coHost))
            if (guest.reading) put("reading", JsonPrimitive(true))
            if (guest.invite != null) put("invite", JsonPrimitive(guest.invite))
            if (guest.card != null) put("card", JsonPrimitive(guest.card))
            guest.member?.let { m ->
                put("member", buildJsonObject {
                    put("as", JsonPrimitive("member")); put("member_role", JsonPrimitive(m.role))
                    put("member_role_label", JsonPrimitive(m.label)); put("membership", JsonPrimitive(m.membership))
                })
            }
        })
        if (demo) put("demo", JsonPrimitive(true))
    }.toString()

    companion object {
        fun fromJsonString(text: String): SavedSession? {
            val o = parseJsonOrNull(text) as? JsonObject ?: return null
            val community = o["community"]?.let { Community.fromJsonString(it.toString()) } ?: return null
            val secret = o.s("clientSecret")?.takeIf(Hex::isKey) ?: return null
            val pubkey = o.s("pubkey")?.takeIf(Hex::isKey) ?: return null
            val g = o["guest"].obj()
            return SavedSession(
                community, o.s("bunkerUrl") ?: "", secret, pubkey,
                guest = g?.let { GuestInfo(it.s("channel") ?: "general", it["saved"].bool() ?: false, it.s("cohost")?.takeIf { t -> InviteLink.isToken(t) }, it["reading"].bool() ?: false, sh.belfry.core.net.MemberLink.of(it["member"].obj()), it.s("invite")?.takeIf { t -> InviteLink.isToken(t) }, sh.belfry.core.net.cardOf(it)) },
                demo = o["demo"].bool() ?: false,
            )
        }
    }
}

/** A failure before or while signing in. [message] is a fixed text, safe to show. */
class OnboardingException(val code: String, message: String) : Exception(message)

/** What a guest link leads to, for the join screen. */
data class Invitation(val link: InviteLink, val community: Community, val info: InviteInfo)

/**
 * Everything before a [Session] exists: finding the belfry, signing in (SPEC 2), joining through
 * a guest link (SPEC 19), reopening the saved session, the demo. Free of Android: the app gives
 * it a [Vault], its [Store] and an OkHttp client.
 */
class Onboarding(
    private val vault: Vault,
    private val stores: StoreProvider,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val clock: () -> Long = ::unixNow,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** belfry.json of a domain (a seam for tests). Throws IOException when there is none. */
    private val discovery: suspend (String) -> Community = { Discovery.fetch(it, http) },
) {
    /** One account's store given: the first account lives in it, others in memory (tests, the demo). */
    constructor(
        vault: Vault, store: Store, http: OkHttpClient, scope: CoroutineScope,
        clock: () -> Long = ::unixNow, zone: ZoneId = ZoneId.systemDefault(),
        discovery: suspend (String) -> Community = { Discovery.fetch(it, http) },
    ) : this(vault, MemoryStores(store), http, scope, clock, zone, discovery)

    /** Sessions show the town's default places by their on-brand names (SPEC 19.31): the app sets it. */
    @Volatile var placeNames: Boolean = false
    /** [Session.hostApplications] of the sessions made: the app sets it from its build (off in a release). */
    @Volatile var hostApplications: Boolean = false

    /** The open session of an account (id) while it is connected: signing in to that account again opens this one ([open]). The app says. */
    @Volatile var running: (String) -> Session? = { null }

    /** Is there a saved session ([resume] will open it)? */
    val hasSession: Boolean get() = accounts.current != null

    private fun saved(slot: String): SavedSession? = vault.get(Slots.key(V_SESSION, slot))?.let(SavedSession::fromJsonString)
    private fun save(slot: String, s: SavedSession) = vault.set(Slots.key(V_SESSION, slot), s.toJsonString())

    // ---- the accounts on this device (SPEC 19.24) ---------------------------------------------------

    private val accountsLock = Any()

    /** Something is kept under NAME and can't be read just now: nothing may be decided on it being missing. */
    private fun unreadableNow(name: String): Boolean = vault.get(name) == null && vault.has(name) && !vault.lost(name)

    fun vaultTrouble(): VaultTrouble = vault.trouble()
    fun tryVault() = vault.tryAgain()
    fun vaultTold() = vault.told()

    /**
     * The accounts on this device and which one is open. A device that had one account before
     * accounts existed gets its list here, the first time it is read: that account in the first
     * slot, where its saved session, store and outbox already are (nothing moves; see
     * [AccountList.migrated]). An entry without a readable saved session is dropped.
     */
    val accounts: AccountList
        get() = synchronized(accountsLock) {
            val stored = vault.get(V_ACCOUNTS)?.let(AccountList::fromJsonString)
            if (stored != null) return@synchronized stored
            val legacy = saved("") ?: return@synchronized AccountList.EMPTY
            AccountList.migrated(legacy).also { vault.set(V_ACCOUNTS, it.toJsonString()) }
        }

    private fun changeAccounts(f: (AccountList) -> AccountList): AccountList = synchronized(accountsLock) {
        val before = accounts
        val after = f(before)
        // the list there can't be read just now: never written over with one that forgot it
        if (after != before && !unreadableNow(V_ACCOUNTS)) vault.set(V_ACCOUNTS, after.toJsonString())
        after
    }

    /** What the switcher shows about an account (its session tells, when it learns it). */
    fun describe(id: String, name: String, address: String, community: String, picture: String, guest: Boolean, role: String? = null, logo: String? = null): AccountList =
        changeAccounts { it.described(id, name, address, community, picture, guest, role, logo) }

    /**
     * Something to do as an account that is not open (register this device for its pushes): its
     * belfry's API and its signer, connected for the time of [block]. Null when it has no session.
     */
    suspend fun <T> asAccount(id: String, block: suspend (BelfryApi, sh.belfry.core.nostr.Signer) -> T): T? = withContext(Dispatchers.Default) {
        val rec = accounts[id]?.takeIf { !it.demo && !it.isClosed } ?: return@withContext null
        val s = saved(rec.slot) ?: return@withContext null
        val bunker = BunkerUrl.parse(s.bunkerUrl) ?: return@withContext null
        val signer = BunkerSigner(bunker, s.clientSecret, s.pubkey, http, scope)
        try { block(BelfryApi(s.community, http), signer) } finally { signer.disconnect() }
    }

    // ---- finding the belfry ---------------------------------------------------------------------

    /** The community at DOMAIN (what the person typed). Throws [OnboardingException] `not_a_domain` / `not_found`. */
    suspend fun discover(domain: String): Community {
        val d = Community.cleanDomain(domain)
        if (!Community.isDomain(d)) throw OnboardingException("not_a_domain", "Type your community's address, like yourcommunity.tld.")
        return try {
            discovery(d)
        } catch (e: IOException) {
            throw OnboardingException("not_found", "No belfry answered at this address. Check the address and your connection.")
        }
    }

    // ---- no link: a belfry's Welcome, its charter, applying (onboarding/no-link, apply-form) ----

    /** The charter of community C for someone with no account (`GET /charter`). Throws [sh.belfry.core.net.ApiException]. */
    suspend fun charterFor(c: Community): List<sh.belfry.core.net.PublicAgreement> = with(sh.belfry.core.net.BelfryApi(c, http)) { publicCharter() }

    /** Signed out, an event's address in C: open, for members only, or no such event (SPEC 19.71; unsigned, as the web). */
    suspend fun eventDoor(c: Community, link: String): sh.belfry.core.net.EventDoor = sh.belfry.core.net.BelfryApi(c, http).eventDoor(link)

    /** Applies to join C (no auth). Throws [sh.belfry.core.net.ApiException] with words to show. */
    suspend fun applyTo(c: Community, email: String, motivation: String, agreed: List<String>): Unit =
        with(sh.belfry.core.net.BelfryApi(c, http)) { applyToJoin(email, motivation, agreed) }

    // ---- sign-in (OAuth code + PKCE → NIP-46) -----------------------------------------------------

    /**
     * Starts a sign-in: returns the address to open in a Custom Tab. The flow is kept in the vault
     * (the app may be killed while the browser is open). The answer comes back to
     * `sh.belfry.app://connect?code=…&state=…` (or `error=…`): pass those three to [finishSignIn].
     */
    fun beginSignIn(community: Community): String {
        val flow = SignIn.start(community)
        vault.set(V_FLOW, flow.toJsonString())
        return flow.authorizeUrl()
    }

    /** Is a sign-in waiting for its answer? */
    val signInPending: Boolean get() = vault.get(V_FLOW) != null

    /** The person closed the browser: forget the flow. */
    fun cancelSignIn() = vault.remove(V_FLOW)

    /**
     * The redirect came back. Exchanges the code, makes this device's session key, connects to the
     * signer and returns a ready [Session] (not started). Throws [OnboardingException] (codes:
     * `no_flow`, `cancelled`, `wrong_state`, `refused`, `not_approved`, `own_key`, `expired`,
     * `network`, `signer`, `unknown`).
     */
    suspend fun finishSignIn(code: String?, state: String?, error: String?): Session = withContext(Dispatchers.Default) {
        val flow = vault.get(V_FLOW)?.let(SignIn::fromJsonString) ?: throw OnboardingException("no_flow", "This sign-in did not start here. Please try again.")
        vault.remove(V_FLOW)
        val token = try {
            flow.finish(code, state, error, http)
        } catch (e: SignInException) {
            throw OnboardingException(e.failure.name.lowercase(), e.failure.message)
        }
        open(flow.community, token.bunkerUrl, Keys.generateSecretHex(), token.pubkey, null)
    }

    // ---- native sign-in (SPEC 19.20: name@domain → a code by e-mail → NIP-46) ----------------------

    /** A native sign-in waiting for its code (kept in the vault: reading the e-mail may kill the app). */
    val pendingCode: PendingCode?
        get() = nativeFlow()?.takeIf { it.sentAt > 0 && clock() - it.sentAt < CODE_SECONDS }?.let { PendingCode(it.address.toString(), it.to, it.community) }

    private fun nativeFlow(): NativeFlow? = vault.get(V_NATIVE)?.let(NativeFlow::fromJsonString)

    /**
     * Screen 1: ADDRESS is `name@domain`. Finds the belfry at that domain, makes this device's
     * session key (the same key for a resend or a second try) and asks the belfry to mail a code.
     * Throws [OnboardingException]: `not_an_address`, `no_belfry`, `browser` (an older belfry:
     * offer the browser sign-in), or a [SessionFailure]'s name in lower case.
     */
    suspend fun requestCode(address: String): PendingCode = withContext(Dispatchers.Default) {
        val a = MemberAddress.parse(address) ?: throw OnboardingException("not_an_address", "Type your address like username@yourcommunity.tld.")
        val community = try {
            discovery(a.domain)
        } catch (e: IOException) {
            // the domain is what the person typed, checked as a hostname by MemberAddress.parse
            throw OnboardingException("no_belfry", "There is no belfry at ${a.domain}. Check the address and your connection.")
        }
        // belfry.json says where the apps sign in (`sign_in.sessions.api`); a belfry that does not
        // say so is an older one: the browser. (A 404 from one that says so means the same.)
        if (community.sessionApi == null) throw OnboardingException("browser", SessionFailure.UNSUPPORTED.message)
        val kept = nativeFlow()?.takeIf { it.address == a && it.bunkerUrl == null }
        val secret = kept?.secret ?: Keys.generateSecretHex()
        // kept before asking, so a retry after a lost answer signs with the same key
        vault.set(V_NATIVE, NativeFlow(community, a, secret, kept?.to, kept?.sentAt ?: 0).toJsonString())
        val sent = try {
            NativeSignIn(community, http, clock).request(a, secret)
        } catch (e: SessionException) {
            if (e.failure == SessionFailure.KEY_TAKEN) vault.remove(V_NATIVE)
            throw e.toOnboarding()
        }
        vault.set(V_NATIVE, NativeFlow(community, a, secret, sent.to, clock()).toJsonString())
        PendingCode(a.toString(), sent.to, community)
    }

    /** "Send a new code": the first request again, signed by the same key. */
    suspend fun resendCode(): PendingCode {
        val flow = nativeFlow() ?: throw OnboardingException("expired", SessionFailure.EXPIRED.message)
        return requestCode(flow.address.toString())
    }

    /** Back to screen 1, or the code expired: forget the request (the address is the screen's to keep). */
    fun cancelCode() = vault.remove(V_NATIVE)

    /**
     * Screen 2: the six digits. With the right code the belfry opens a NIP-46 session bound to
     * this device's session key; the app connects, checks the signer's key is the one the belfry
     * named, and returns a ready [Session] (not started). Throws [OnboardingException]:
     * `wrong_code` (message says how many tries are left), `expired` and `key_taken` (start again
     * from screen 1), `own_key`, `mismatch`, `not_approved`, `too_many`, `network`, `signer`
     * (the session is open, this phone could not reach the signer: the same digits again),
     * `signer_down` (the belfry's signer is not answering; the code is spent: a new code).
     */
    suspend fun verifyCode(code: String): Session = withContext(Dispatchers.Default) {
        var flow = nativeFlow() ?: throw OnboardingException("expired", SessionFailure.EXPIRED.message)
        if (flow.bunkerUrl == null || flow.pubkey == null) {
            val opened = try {
                NativeSignIn(flow.community, http, clock).verify(code, flow.secret)
            } catch (e: SessionException) {
                if (e.failure in ENDS_THE_REQUEST) vault.remove(V_NATIVE)
                throw e.toOnboarding()
            }
            // kept until the signer answered: the code is spent, a retry must not need another
            flow = flow.copy(bunkerUrl = opened.bunkerUrl, pubkey = opened.pubkey)
            vault.set(V_NATIVE, flow.toJsonString())
        }
        val s = try {
            open(flow.community, flow.bunkerUrl!!, flow.secret, null, null, expect = flow.pubkey)
        } catch (e: OnboardingException) {
            if (e.code == "mismatch") vault.remove(V_NATIVE)
            throw e
        }
        vault.remove(V_NATIVE)
        s
    }

    /** The guest's code signed an existing account in (canvas onboarding/guest-code v41): its session, opened with the key the phone made. */
    // ---- the way in (membership.md 2026-11-19; vectors/way-in.json) -------------------------------

    /**
     * This phone's applicant key for the belfry at DOMAIN (made once, kept in the vault): it signs
     * every way-in call and becomes the session's client key once signed in. Let go only after the
     * saved session answered its relay ([forgetApplicant]).
     */
    fun applicantSecret(domain: String): String {
        val k = "$V_APPLICANT:$domain"
        vault.get(k)?.takeIf { sh.belfry.core.crypto.Hex.isKey(it) }?.let { return it }
        val fresh = sh.belfry.core.crypto.Keys.generateSecretHex()
        vault.set(k, fresh)
        return fresh
    }

    fun forgetApplicant(domain: String) {
        vault.remove("$V_APPLICANT:$domain")
        if (pendingApplication == domain) pendingApplication = null
    }

    /** A request waiting at this belfry (only its domain is kept): shown again on open. */
    var pendingApplication: String?
        get() = vault.get(V_APPLY_PENDING)?.takeIf { Community.isDomain(it) }
        set(v) { vault.remove(V_APPLY_ASIDE); if (v == null) vault.remove(V_APPLY_PENDING) else vault.set(V_APPLY_PENDING, v) }

    /** Its screen was left with Back while another account is open: a start doesn't show it over the app again. */
    var pendingAside: Boolean
        get() = vault.get(V_APPLY_ASIDE) != null
        set(v) { if (v) vault.set(V_APPLY_ASIDE, "1") else vault.remove(V_APPLY_ASIDE) }

    fun wayIn(community: Community): sh.belfry.core.net.WayInApi =
        sh.belfry.core.net.WayInApi(community, http, applicantSecret(community.domain), clock)

    /** Signed in by the way in: the session on the account, its client key = the applicant key. */
    suspend fun openWayIn(community: Community, s: sh.belfry.core.model.WayIn.Signed): Session = withContext(Dispatchers.Default) {
        open(community, s.bunkerUrl, applicantSecret(community.domain), null, null, expect = s.pubkey)
    }

    suspend fun openGuestSignIn(community: Community, s: sh.belfry.core.net.GuestSignIn): Session = withContext(Dispatchers.Default) {
        open(community, s.bunkerUrl, s.secret, null, null, expect = s.pubkey)
    }

    private fun SessionException.toOnboarding() =
        OnboardingException(if (failure == SessionFailure.UNSUPPORTED) "browser" else failure.name.lowercase(), display)

    /**
     * Connects to the signer with this device's key, saves the session and builds it over a clean
     * store. With EXPECT the signer is asked for its key (`get_public_key`), which must be that one.
     */
    private suspend fun open(community: Community, bunkerUrl: String, clientSecret: String, pubkey: String?, guest: GuestInfo?, expect: String? = null): Session {
        val bunker = BunkerUrl.parse(bunkerUrl) ?: throw OnboardingException("signer", "The belfry sent a signer link this app does not understand.")
        val signer = BunkerSigner(bunker, clientSecret, pubkey?.takeIf(Hex::isKey), http, scope)
        val me = try {
            signer.ensurePubkey()
        } catch (e: SignerTimeout) {
            signer.disconnect()
            throw OnboardingException("signer", "The belfry's signer did not answer. Check your connection and try again.")
        } catch (e: Exception) {
            signer.disconnect()
            throw OnboardingException("signer", "The belfry's signer refused this session. Please sign in again.")
        }
        if (expect != null && me != expect) {
            signer.disconnect()
            throw OnboardingException("mismatch", SessionFailure.MISMATCH.message)
        }
        // Accounts are keyed by key + belfry; two names are one belfry when belfry.json `domains` lists the other.
        // Signing in to an account that is here already opens it: one account, one session. The new session is
        // kept (it works now) under the account's own domain; the one it replaces is ended with the belfry.
        val had = alreadyHere(community, me)
        val old = had?.let { saved(it.slot) }?.takeIf { !it.demo }
        // it is open and works: "You're already signed in as …", and that one goes on. Beside it a new one would share its store, and what
        // the old one was writing just then would be lost. The session made now is ended, unless it is the open one's own (the same answer
        // given again: a claim cut short, /apply/status within 15 minutes) or that isn't known: never the open one
        if (had != null && !had.isClosed && guest == null) running(had.id)?.takeIf { it.guest.value == null }?.let { r ->
            signer.disconnect()
            alreadySignedIn = shownName(community, had)
            val its = old?.let { BunkerUrl.parse(it.bunkerUrl)?.remotePubkey }
            if (its != null && its != bunker.remotePubkey && old.clientSecret != clientSecret)
                scope.launch { try { withTimeoutOrNull(10_000) { r.revokeSession(bunker.remotePubkey) } } catch (e: Exception) { /* it can be ended from Devices */ } }
            return r
        }
        // before the account opens again: cut short here, it is still closed, with everything
        if (had != null && old != null && old.clientSecret != clientSecret) newDevice(had.slot, me)
        val rec = account(had?.domain ?: community.domain, me, demo = false, guest = guest != null)
        val kept = if (rec.domain == community.domain.lowercase()) community else community.copy(domain = rec.domain)
        save(rec.slot, SavedSession(kept, bunkerUrl, clientSecret, me, guest))
        alreadySignedIn = had?.takeIf { !it.isClosed }?.let { shownName(community, it) }
        val s = session(rec, kept, signer, guest, localOnly = false)
        val replaced = old?.let { BunkerUrl.parse(it.bunkerUrl)?.remotePubkey }?.takeIf { it != bunker.remotePubkey && had?.isClosed != true } // (a closed one ended long ago)
        if (replaced != null) scope.launch { try { withTimeoutOrNull(10_000) { s.revokeSession(replaced) } } catch (e: Exception) { /* offline: it can be ended from Devices */ } }
        return s
    }

    /**
     * The account in SLOT signs in here with a new device key (§16.6): the old key is never used again. Everything that waited
     * goes, asks or is dropped by [sh.belfry.core.outbox.Outbox.afterSignIn] (a group made in the same outbox takes all
     * its settings and people with it). What the old key sealed or signed goes in any case: the private messages take that over from their
     * kept text ([sh.belfry.core.dm.DirectMessages.K_RESEAL]), a group's are sealed when they leave. The notes about the old key
     * go too. Messages, keys and drafts stay. Cut short anywhere nothing is lost: what waited is noted before its sealed copies
     * go, every step can be done again, and the account stays closed until this is through.
     */
    internal fun newDevice(slot: String, me: String) {
        val store = stores.open(slot)
        val now = clock()
        val log = sh.belfry.core.outbox.SyncLog(store.get(Session.K_SYNC_LOG), { store.set(Session.K_SYNC_LOG, it) })
        val dms = sh.belfry.core.dm.DirectMessages
        val ofDevice = sh.belfry.core.enc.Enc.KEY..sh.belfry.core.enc.Enc.ANSWER
        val box = store.outbox()
        val made = store.get(Session.K_MADE)?.split(',').orEmpty().filter { it.isNotEmpty() }.toSet() +
            box.filter { it.kind == 9007 }.mapNotNull(sh.belfry.core.outbox.Outbox::groupOf)
        val oldKeys = box.filter { it.byDevice || it.signed?.kind in ofDevice }
        val waited = store.get(dms.K_RESEAL)?.split(',').orEmpty().filter { it.isNotEmpty() }.toMutableList()
        for ((rid, copies) in oldKeys.filter { it.signed?.kind == sh.belfry.core.enc.Enc.MSG && !it.isReceipt && it.dm != null }.groupBy { it.dm!! })
            waited += (if (copies.all { it.signed!!.tag("p") == me }) dms.OWN_COPY else "") + rid
        val going = store.get(Session.K_GOING)?.split(',').orEmpty().filter { it.isNotEmpty() }.toMutableList()
        val rest = box - oldKeys.toSet()
        // a private message's copies in an older format, or its file still to go: by the message
        for (o in rest.filter { it.dm != null && !it.isReceipt }) {
            if (sh.belfry.core.outbox.Outbox.afterSignIn(14, o.createdAt, now) == sh.belfry.core.outbox.Outbox.Waited.GOES) going += o.localId
            else waited += o.dm!!
        }
        for (o in rest) if (o.dm == null && o.kind in sh.belfry.core.outbox.Outbox.SAID && now - o.createdAt <= sh.belfry.core.outbox.Outbox.SET_MAX_AGE_S) going += o.localId
        if (waited.isNotEmpty()) store.set(dms.K_RESEAL, waited.distinct().joinToString(","))
        if (going.isNotEmpty()) store.set(Session.K_GOING, going.distinct().joinToString(","))
        for (o in oldKeys) store.dropOutbox(o.localId)
        for (o in rest) {
            val again = if (o.signedOnce?.kind in ofDevice) o.copy(signedOnce = null) else o
            val what = when {
                o.isReceipt -> sh.belfry.core.outbox.Outbox.Waited.DROPPED
                (sh.belfry.core.outbox.Outbox.setsUpGroup(o) && sh.belfry.core.outbox.Outbox.groupOf(o) in made) || o.path == "/message-delete" -> sh.belfry.core.outbox.Outbox.Waited.GOES
                else -> sh.belfry.core.outbox.Outbox.afterSignIn(if (o.dm != null) 14 else o.kind, o.createdAt, now)
            }
            when (what) {
                sh.belfry.core.outbox.Outbox.Waited.GOES -> if (again !== o) store.putOutbox(again)
                sh.belfry.core.outbox.Outbox.Waited.ASKS -> store.putOutbox(again.copy(status = sh.belfry.core.outbox.OutboxStatus.FAILED, error = sh.belfry.core.enc.EncDeviceText.NOT_SENT))
                sh.belfry.core.outbox.Outbox.Waited.DROPPED -> { log.dropped(o, sh.belfry.core.outbox.SyncWords.TOO_OLD, now); store.dropOutbox(o.localId) }
            }
        }
        log.saveIfDue(now, force = true)
        store.remove(Session.K_DEVICE_NAMED)
        val kept = EncKeyStore(vault, Slots.key(EncKeyStore.V_KEYS, slot), me)
        val l = kept.load()
        if (l.read && l.notes.keys.any { it in Enc3Devices.OF_DEVICE }) kept.save(l.keys, l.convs, l.notes - Enc3Devices.OF_DEVICE, l.aside)
    }

    // ---- the belfry ended this phone's session (§16.6) -----------------------------------------------

    /** An account the belfry ended here: [removed] says whether it was cleared or closed. */
    data class Ended(val account: AccountRecord, val removed: sh.belfry.core.enc.RemovedHere)

    /** SESSION's account closes: it stops, everything it keeps stays, and it opens only when the same account signs in again. */
    fun close(session: Session, r: sh.belfry.core.enc.RemovedHere): AccountRecord? {
        session.stop()
        return close(session.accountId, r)
    }

    private fun close(id: String, r: sh.belfry.core.enc.RemovedHere): AccountRecord? {
        val list = changeAccounts { it.closed(id, r.why) }
        val rec = list[id] ?: return null
        // the newest list is kept: it says which other devices have the messages, and proves the removal when asked again
        r.list?.takeIf { l -> saved(rec.slot)?.community?.belfryPubkey?.let { sh.belfry.core.enc.EncLists.parseList(l, it) }?.account == rec.pubkey }
            ?.let { stores.open(rec.slot).addEvents(listOf(it)) }
        return rec
    }

    /**
     * Every account of this phone that isn't open ([isOpen]) is asked about with its own device key, no session needed: one
     * that ended is cleared or closed here and now, not when somebody opens it. A closed one is asked about again: the proof
     * that I removed it may have come. Offline: nothing changes.
     */
    suspend fun checkEnded(isOpen: (String) -> Boolean): List<Ended> = withContext(Dispatchers.Default) {
        val out = ArrayList<Ended>()
        for (rec in accounts.accounts) {
            if (rec.demo || isOpen(rec.id)) continue
            val s = saved(rec.slot)?.takeIf { !it.demo } ?: continue
            val device = LocalSigner(s.clientSecret)
            val a = BelfryApi(s.community, http).sessionsRemoved(device)?.takeIf { it.removed } ?: continue
            // opened or signed in again while it was asked: that session looks for itself
            if (isOpen(rec.id) || saved(rec.slot)?.clientSecret != s.clientSecret) continue
            val r = sh.belfry.core.enc.RemovedHere(a.at, a.byName, a.why, sh.belfry.core.enc.EncDevice.shouldWipe(a, removalChain(rec, s, a.list, device.pubkey), device.pubkey), a.list)
            if (r.clear) forget(rec.id) else { if (rec.isClosed) continue; close(rec.id, r) }
            out += Ended(accounts[rec.id] ?: rec, r)
        }
        out
    }

    /** An open session that runs no encryption (a guest's) doesn't look for itself ([Enc3Devices.checkRemoved]): asked for it. */
    suspend fun endedWithoutLists(s: Session): sh.belfry.core.enc.RemovedHere? = withContext(Dispatchers.Default) {
        if (s.localOnly || s.enc3 != null) return@withContext null
        val rec = accounts[s.accountId] ?: return@withContext null
        val kept = saved(rec.slot) ?: return@withContext null
        val a = BelfryApi(kept.community, http).sessionsRemoved(LocalSigner(kept.clientSecret))?.takeIf { it.removed } ?: return@withContext null
        sh.belfry.core.enc.RemovedHere(a.at, a.byName, a.why, clear = false, list = a.list)
    }

    /** [Enc3.removalChain] for an account without a session; without a note (an earlier version's), from all lists held here. */
    private fun removalChain(rec: AccountRecord, s: SavedSession, extra: sh.belfry.core.nostr.Event?, device: String): sh.belfry.core.enc.Chain? {
        val kept = EncKeyStore(vault, Slots.key(EncKeyStore.V_KEYS, rec.slot), rec.pubkey).load()
        if (!kept.read) return null
        val key = Enc3.listedKey(kept.notes[Enc3.N_LISTED_KEY], device) ?: Enc3.firstListedKey(stores.open(rec.slot).allEvents(), rec.pubkey, device)
        return if (key == null || key != s.community.belfryPubkey) null else chainOf(rec, s, extra)
    }

    private fun chainOf(rec: AccountRecord, s: SavedSession, extra: sh.belfry.core.nostr.Event? = null): sh.belfry.core.enc.Chain? {
        val b = s.community.belfryPubkey ?: return null
        val held = stores.open(rec.slot).allEvents().filter { it.kind == sh.belfry.core.enc.Enc.LIST }
        return sh.belfry.core.enc.EncLists.chainOf(if (extra == null) held else held + extra, b, rec.pubkey)
    }

    /** Whether another device of this account still has its messages, by the newest list known here. */
    suspend fun othersHold(id: String): Boolean = withContext(Dispatchers.Default) {
        val rec = accounts[id] ?: return@withContext false
        val s = saved(rec.slot) ?: return@withContext false
        val notes = EncKeyStore(vault, Slots.key(EncKeyStore.V_KEYS, rec.slot), rec.pubkey).load().notes
        Enc3Devices.othersHold(chainOf(rec, s), LocalSigner(s.clientSecret).pubkey, notes)
    }

    /** How many messages of a closed account wait here: written, and the others don't have them. */
    suspend fun waiting(id: String): Int = withContext(Dispatchers.Default) {
        val rec = accounts[id] ?: return@withContext 0
        val store = stores.open(rec.slot)
        val said = sh.belfry.core.outbox.Outbox.SAID
        val enc = store.enc()
        val ids = HashSet<String>()
        for (o in store.outbox()) {
            if (o.isReceipt) continue
            val dm = o.dm
            if (dm == null) { if (o.kind in said) ids += o.localId; continue }
            // a private message by its kept text: a to-do's step or a reaction is none, nor is a copy only for my own devices
            val h = enc[dm]
            if (h != null && h.first !in said) continue
            if (o.signed != null && o.signed.tag("p") == rec.pubkey && h?.second != true) continue
            ids += dm
        }
        parseJsonOrNull(store.get(sh.belfry.core.dm.DirectMessages.K_HELD) ?: "").obj()?.forEach { (rid, v) -> if ((v.obj()?.get("rumor").obj()?.get("kind") as? JsonPrimitive)?.content?.toIntOrNull() in said) ids += rid }
        ids.size
    }

    /** The private messages whose copies wait: id → the kind inside, and whether it is a note to myself. */
    private fun Store.enc(): Map<String, Pair<Int?, Boolean>> =
        parseJsonOrNull(get(sh.belfry.core.dm.DirectMessages.K_ENCOUT) ?: "").obj()?.mapValues { (_, v) ->
            val r = v.obj()?.get("rumor").obj()
            val me = r?.s("pubkey") ?: ""
            (r?.get("kind") as? JsonPrimitive)?.content?.toIntOrNull() to sh.belfry.core.model.Notes.isNotes(v.obj()?.s("conv") ?: "", me)
        }.orEmpty()

    /** Everything this phone keeps of account ID goes; nothing is asked of the belfry (its session there ended). Not for an open one. */
    suspend fun forget(id: String) = withContext(Dispatchers.Default) {
        val rec = accounts[id] ?: return@withContext
        for (n in listOf(V_SESSION) + Slots.NAMES) vault.remove(Slots.key(n, rec.slot))
        SealedKeyStore.forget(vault, Slots.key(SealedKeyStore.V_KEYS, rec.slot))
        EncKeyStore.forget(vault, Slots.key(EncKeyStore.V_KEYS, rec.slot))
        try { stores.open(rec.slot).wipe() } catch (e: Exception) { }
        try { stores.delete(rec.slot) } catch (e: Exception) { }
        changeAccounts { it.without(id) }
        Unit
    }

    /**
     * Set by the last sign-in when that account was here already ([open]): how it is named in the switcher, for
     * "You're already signed in as <name>". Read once by the app ([takeAlreadySignedIn]).
     */
    @Volatile private var alreadySignedIn: String? = null

    /** The last sign-in's "already signed in" name, once. */
    fun takeAlreadySignedIn(): String? = alreadySignedIn.also { alreadySignedIn = null }

    /** This key's account in this belfry, under any of its names (its saved belfry.json `domains`, or the new one's). */
    private fun alreadyHere(community: Community, me: String): AccountRecord? = accounts.accounts.firstOrNull { r ->
        !r.demo && r.pubkey.equals(me, ignoreCase = true) &&
            (r.domain == community.domain.lowercase() || community.isOwnDomain(r.domain) || saved(r.slot)?.community?.sameBelfry(community) == true)
    }

    private fun shownName(c: Community, h: AccountRecord): String = c.shownAddress(h.address) ?: h.name.ifEmpty { null } ?: (h.pubkey.take(8) + "…")

    /**
     * Accounts that are one (same key, same belfry under two names, from an older build): merged into the first in the
     * list, unless the other's outbox still holds items (then on a later boot, once it has drained: a merge never loses an
     * unsent message). The other's session is ended with the belfry (through the one kept) and its store wiped; the current
     * account follows. Returns the kept accounts' ids that absorbed another (for the switcher to refresh). Call it before
     * any session is open (a merged account's store is wiped). Two records are seen as one belfry once a build that reads
     * belfry.json `domains` has saved it in either.
     */
    suspend fun mergeDuplicates(): List<String> = withContext(Dispatchers.Default) {
        val list = accounts.accounts.filter { !it.demo && !it.isClosed }
        val merged = ArrayList<String>()
        for ((i, a) in list.withIndex()) {
            val sa = saved(a.slot) ?: continue
            for (b in list.drop(i + 1)) {
                if (!b.pubkey.equals(a.pubkey, ignoreCase = true) || accounts[b.id] == null || accounts[a.id] == null) continue
                val sb = saved(b.slot) ?: continue
                if (!sa.community.sameBelfry(sb.community)) continue
                // never lose an unsent message: an outbox still holding items waits for a later boot (it stays switchable)
                if (try { stores.open(b.slot).outbox().isNotEmpty() } catch (e: Exception) { true }) continue
                val gone = BunkerUrl.parse(sb.bunkerUrl)?.remotePubkey
                val keep = BunkerUrl.parse(sa.bunkerUrl)
                if (gone != null && keep != null && gone != keep.remotePubkey) scope.launch {
                    // in the background: the merge itself never waits for the network
                    val signer = BunkerSigner(keep, sa.clientSecret, sa.pubkey, http, scope)
                    try { withTimeoutOrNull(10_000) { BelfryApi(sa.community, http).revokeSession(signer, gone) } } catch (e: Exception) { /* offline: Devices can end it */ }
                    try { signer.disconnect() } catch (e: Exception) { }
                }
                val wasCurrent = accounts.current == b.id
                vault.remove(Slots.key(V_SESSION, b.slot))
                for (n in Slots.NAMES) vault.remove(Slots.key(n, b.slot))
                SealedKeyStore.forget(vault, Slots.key(SealedKeyStore.V_KEYS, b.slot))
                EncKeyStore.forget(vault, Slots.key(EncKeyStore.V_KEYS, b.slot))
                changeAccounts { l -> l.without(b.id).let { if (wasCurrent) it.select(a.id) else it } }
                try { stores.delete(b.slot) } catch (e: Exception) { }
                merged.add(a.id)
            }
        }
        merged
    }

    /**
     * The account of this identity in this belfry, added to the list when it is new and made the
     * current one. Signing in again to an account that is here keeps its store (the log, the
     * outbox, drafts); a new account starts on an empty one. Other accounts are not touched.
     */
    private suspend fun account(domain: String, pubkey: String, demo: Boolean, guest: Boolean): AccountRecord {
        var out: AccountRecord? = null
        var fresh = false
        changeAccounts { list -> list.signedIn(domain, pubkey, demo, guest).also { out = it.second; fresh = it.third }.first }
        val rec = out!!
        if (fresh) withContext(Dispatchers.IO) {
            stores.open(rec.slot).wipe()
            // the first slot is given again after its account left: nothing of that one stays under its names (a merge or a cut-short sign-out)
            for (n in Slots.NAMES) vault.remove(Slots.key(n, rec.slot))
            SealedKeyStore.forget(vault, Slots.key(SealedKeyStore.V_KEYS, rec.slot))
            EncKeyStore.forget(vault, Slots.key(EncKeyStore.V_KEYS, rec.slot))
        }
        return rec
    }

    private fun session(rec: AccountRecord, community: Community, signer: sh.belfry.core.nostr.Signer, guest: GuestInfo?, localOnly: Boolean): Session {
        val s = Session(community, stores.open(rec.slot), signer, http, scope, localOnly, clock, guest, zone, placeNames, hostApplications,
            vault = vault, slot = rec.slot) // from the start: the first world already looks at the keys kept there
        s.accountId = rec.id
        s.linkSecret = pendingLinkSecret.also { pendingLinkSecret = null }
        s.onRecordChanged = { c, g -> saved(rec.slot)?.let { save(rec.slot, it.copy(community = c, guest = g)) } }
        return s
    }

    /** The one-time secret of the Link-a-phone code this sign-in came from (memory only, sealed.md §5.2). */
    @Volatile var pendingLinkSecret: String? = null

    // ---- guest links ----------------------------------------------------------------------------

    /**
     * A guest link the app was opened with (or that was scanned), kept while the person decides or
     * signs in first. Set it from `InviteLink.parse(uri)`; null clears it.
     */
    var pendingInvite: InviteLink?
        get() = vault.get(V_INVITE)?.let { v ->
            val parts = v.split(" ")
            if (parts.size == 2 && Community.isDomain(parts[0]) && InviteLink.isToken(parts[1])) InviteLink(parts[0], parts[1]) else null
        }
        set(value) { if (value == null) vault.remove(V_INVITE) else vault.set(V_INVITE, value.domain + " " + value.token) }

    /** What the link leads to (no sign-in needed). Throws [OnboardingException] (`not_found`, `network`, `http`). */
    suspend fun inviteInfo(link: InviteLink): Invitation = withContext(Dispatchers.Default) {
        val community = try { Discovery.fetch(link.domain, http) } catch (e: IOException) { Community.defaults(link.domain) }
        try {
            Invitation(link, community, BelfryApi(community, http).inviteInfo(link.token))
        } catch (e: ApiException) {
            throw OnboardingException(e.code, e.message ?: "The invite could not be read just now. Try again.")
        }
    }

    /**
     * Joins as a new guest: this device makes its session key, signs the request with it, and the
     * belfry answers with the account's session. NAME null = guest mode (SPEC 19.26: no name, the
     * guest reads until they join). ONE key per invite is kept in the vault until the join
     * succeeds, so a retry gets the same account. `session_taken` (the key is another account's):
     * once more with a fresh key. Returns a ready [Session] (not started);
     * `session.guest.value.channel` is where to go.
     */
    suspend fun joinAsNew(invitation: Invitation, name: String? = null): Session =
        joinAsNew(invitation.link, invitation.community, name)

    private suspend fun joinAsNew(link: InviteLink, community: Community, name: String?, retried: Boolean = false): Session = withContext(Dispatchers.Default) {
        val token = link.token
        // by belfry AND token: another belfry naming the same token must never be given this one's key
        val whose = community.domain.lowercase()
        val kept = vault.get(V_JOIN_KEY)?.split(" ")?.takeIf { it.size == 3 && it[0] == whose && it[1] == token && Hex.isKey(it[2]) }?.get(2)
        val secret = kept ?: Keys.generateSecretHex().also { vault.set(V_JOIN_KEY, "$whose $token $it") }
        val joined = try {
            BelfryApi(community, http).joinAsNew(token, name, secret)
        } catch (e: ApiException) {
            // this device's key is another account's in the signer: a fresh key, once more
            if (e.code == "session_taken") {
                vault.remove(V_JOIN_KEY)
                if (!retried) return@withContext joinAsNew(link, community, name, retried = true)
            }
            throw OnboardingException(e.code, e.message ?: "Joining did not work just now. Try again.")
        }
        // a co-host link is used again once the e-mail is saved; a member link needs no second use
        // (saving the e-mail makes them a member: the web's setCoHostToken)
        val guest = GuestInfo(joined.channel, false, if (joined.emailNeeded && joined.member == null) token else null, reading = joined.reading, member = joined.member, invite = if (joined.member != null) token else null, card = joined.card)
        val s = open(community, joined.bunkerUrl, secret, joined.pubkey, guest)
        vault.remove(V_JOIN_KEY)
        pendingInvite = null
        s
    }

    /**
     * Opening a guest link with no account here (SPEC 19.26): no question asked. The invite's info
     * is read alongside (ON_INFO gets it, for the loading line) while this device uses the link
     * in guest mode. A link that can't be used throws [OnboardingException] with the reason (a
     * closed invite says why).
     */
    suspend fun openInvite(link: InviteLink, onInfo: (InviteInfo) -> Unit = {}): Session = withContext(Dispatchers.Default) {
        val community = try { discovery(link.domain) } catch (e: IOException) { Community.defaults(link.domain) }
        coroutineScope {
            val info = async {
                try { BelfryApi(community, http).inviteInfo(link.token).also { if (it.isOpen) onInfo(it) } } catch (e: Exception) { null }
            }
            try {
                joinAsNew(link, community, null).also { info.cancel() }
            } catch (e: OnboardingException) {
                val closed = info.await()?.closedMessage
                if (closed != null) throw OnboardingException("closed", closed)
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw OnboardingException("network", "No connection to the belfry. Try again.")
            }
        }
    }

    // ---- printed cards (SPEC 19.72–19.74; collective-belfry docs/cards.md) ---------------------------

    /** A card the app was opened with (or that was scanned), kept until it is dealt with (the web's `pendingCard`). */
    var pendingCard: CardLink?
        get() = vault.get(V_CARD)?.split(" ")?.takeIf { it.size == 2 && Community.isDomain(it[0]) && (it[1].isEmpty() || Cards.isId(it[1])) }?.let { CardLink(it[0], it[1]) }
        set(value) { if (value == null) vault.remove(V_CARD) else vault.set(V_CARD, value.domain + " " + value.id) }

    /** What was typed for this card, kept between the code's two steps and a killed app (the vault: a name and an address are in it). */
    fun cardForm(link: CardLink): CardForm? {
        val o = vault.get(V_CARD_FORM)?.let { parseJsonOrNull(it) } as? JsonObject ?: return null
        if (o.s("domain") != link.domain || o.s("id") != link.id) return null
        return CardForm.of(o)
    }

    fun keepCardForm(link: CardLink, f: CardForm) = vault.set(V_CARD_FORM, JsonObject(f.toJson() + mapOf("domain" to JsonPrimitive(link.domain), "id" to JsonPrimitive(link.id))).toString())
    fun dropCardForm() = vault.remove(V_CARD_FORM)

    /** The community a card belongs to (belfry.json; the defaults of its domain when that can't be read). */
    suspend fun cardCommunity(domain: String): Community =
        if (domain == Demo.DOMAIN) Community.defaults(Demo.DOMAIN).copy(name = Demo.NAME)
        else try { discovery(domain) } catch (e: IOException) { Community.defaults(domain) }

    /** What the belfry says about a card, asked with no account. Throws [CardFailed]. */
    suspend fun cardInfo(c: Community, id: String): CardInfo = withContext(Dispatchers.Default) {
        if (c.domain == Demo.DOMAIN) DemoCards.info(id) else CardsApi(BelfryApi(c, http)).info(id)
    }

    suspend fun cardHashtag(c: Community, name: String): HashtagState = withContext(Dispatchers.Default) {
        if (c.domain == Demo.DOMAIN) DemoCards.hashtag(name) else CardsApi(BelfryApi(c, http)).hashtag(name)
    }

    /**
     * A visitor starts a card's group, step 1: the form goes to the belfry (kept there 15 minutes)
     * and a 6-digit code and a Confirm button to its e-mail (SPEC 19.89). Signed by this phone's
     * applicant key for that belfry ([applicantSecret]: the key of the e-mail log-in and of
     * applying, kept in the vault), which becomes the session's key whichever way the address is
     * proven. `key_taken`: that key is let go, so the next code is asked with a new one. Throws [CardFailed].
     */
    suspend fun cardClaimStart(c: Community, id: String, kind: CardKind, f: CardForm): Unit = withContext(Dispatchers.Default) {
        if (c.domain == Demo.DOMAIN) { DemoCards.start(id); return@withContext }
        cardCall(c) { CardsApi(BelfryApi(c, http)).claimStart(id, kind, f, applicantSecret(c.domain)) }
    }

    /**
     * Step 2, the code: the belfry makes the group and answers with a session bound to the
     * applicant key. That answer (the signer's address, the account's public key, the group) is
     * kept in the vault before the signer is asked, as the native sign-in does: the code is spent,
     * so a signer that does not answer, or a killed app, must not need another ([resumeCardClaim]).
     * Then the session is opened and saved exactly as the e-mail log-in's ([open], the signer's key
     * checked against the one the belfry named), and the applicant key is let go: it is the
     * session's now. Returns the session (not started) and the group to open. Throws [CardFailed]
     * (the belfry's refusals) or [OnboardingException] (`signer`: try again, no new code; `mismatch`).
     */
    suspend fun cardClaimVerify(c: Community, id: String, kind: CardKind, f: CardForm, code: String): Pair<Session, String> = withContext(Dispatchers.Default) {
        if (c.domain == Demo.DOMAIN) return@withContext demoCardClaim(id, kind, f, code)
        var kept = cardClaim()?.takeIf { it.community.domain == c.domain && it.id == id }
        if (kept == null) {
            val got = cardCall(c) { CardsApi(BelfryApi(c, http)).claimVerify(id, kind, f, code, applicantSecret(c.domain)) }
            kept = KeptCardClaim(c, id, got.signed.bunkerUrl, got.signed.pubkey, got.group, clock())
            vault.set(V_CARD_CLAIM, kept.toJsonString())
        }
        finishCardClaim(kept)
    }

    /** What one ask of `claim-poll` says (SPEC 19.89). */
    sealed interface CardPoll {
        /** Still waiting: ask again in a few seconds. */
        data object Waiting : CardPoll
        /** The Confirm button was tapped on another device: the session, opened here (not started), and the group. */
        data class In(val session: Session, val group: String) : CardPoll
        /**
         * This phone has (or is opening) the session of this claim another way (its own Confirm
         * link, the code): stop asking and say nothing; that way goes into the group (the lead's rule:
         * the 410 that follows a same-device confirm is never "expired").
         */
        data object Taken : CardPoll
    }

    /** Cards whose Confirm link is being sent from this phone right now (memory only): a 410 of their poll is no expiry. */
    private val confirming = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Cards whose claim opened a session on this phone (memory only, this run): their later 410s say nothing. */
    private val claimedHere = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun claimKey(c: Community, id: String) = c.domain + " " + id

    /**
     * The waiting screen, every few seconds: was the e-mail's Confirm button tapped elsewhere? A kept
     * answer of this card (a same-device confirm whose signer did not answer yet) is finished instead
     * of asking. 200 → the answer is kept in the vault before the signer is asked, then opened exactly
     * as the code's ([finishCardClaim]: `open(expect = pubkey)`); one way to open a session. Throws
     * [CardFailed] (`EXPIRED` 410, `UNKNOWN` 404: the waiting ends; anything else: ask again) or
     * [OnboardingException] (`signer`: kept, Try again; `mismatch`).
     */
    suspend fun cardClaimPoll(c: Community, id: String): CardPoll = withContext(Dispatchers.Default) {
        val key = claimKey(c, id)
        if (key in claimedHere || key in confirming) return@withContext CardPoll.Taken
        cardClaim()?.takeIf { it.community.domain == c.domain && it.id == id }?.let { kept ->
            val (s, group) = finishCardClaim(kept)
            return@withContext CardPoll.In(s, group)
        }
        if (c.domain == Demo.DOMAIN) return@withContext CardPoll.Waiting // the demo mails nothing: nobody taps Confirm
        // no applicant key: this phone asked no code for that belfry (or it was let go): nothing to ask with
        val secret = vault.get("$V_APPLICANT:${c.domain}")?.takeIf(Hex::isKey) ?: throw CardFailed(CardError.UNKNOWN)
        val answer: sh.belfry.core.net.CardClaimed? = try {
            cardCall(c) { CardsApi(BelfryApi(c, http)).claimPoll(id, secret) }
        } catch (e: CardFailed) {
            // the same-device confirm (or the code) won the race: this phone holds that session, the 410 is no expiry
            if (e.code == CardError.EXPIRED && (key in claimedHere || key in confirming || cardClaim()?.let { it.community.domain == c.domain && it.id == id } == true)) return@withContext CardPoll.Taken
            throw e
        }
        val got = answer ?: return@withContext CardPoll.Waiting
        if (key in claimedHere) return@withContext CardPoll.Taken
        val kept = KeptCardClaim(c, id, got.signed.bunkerUrl, got.signed.pubkey, got.group, clock())
        vault.set(V_CARD_CLAIM, kept.toJsonString())
        val (s, group) = finishCardClaim(kept)
        CardPoll.In(s, group)
    }

    /** `claim-confirm`'s outcome on this phone. */
    sealed interface CardConfirm {
        /** This phone started the claim: its session, opened here (not started), and the group. */
        data class In(val session: Session, val group: String) : CardConfirm
        /** Confirmed for a claim started elsewhere: it opens there ("Confirmed", onb-confirmed-elsewhere). */
        data class Elsewhere(val group: String) : CardConfirm
    }

    /**
     * The e-mail's Confirm button opened the app (`/g/<id>?confirm=<token>`, SPEC 19.89). Signed by
     * this phone's applicant key for that belfry when it has one (it may be the key that started the
     * claim), else by a key made for this one request and never kept. `same_device` → the answer is
     * kept in the vault, then opened as the code's is ([finishCardClaim], `open(expect = pubkey)`).
     * Throws [CardFailed] or [OnboardingException] (`signer`: kept, Try again; `mismatch`).
     */
    suspend fun cardClaimConfirm(c: Community, id: String, token: String): CardConfirm = withContext(Dispatchers.Default) {
        if (c.domain == Demo.DOMAIN) throw CardFailed(CardError.EXPIRED) // the demo mails no button (the web's demo says the same)
        val key = claimKey(c, id)
        confirming += key
        try {
            val secret = vault.get("$V_APPLICANT:${c.domain}")?.takeIf(Hex::isKey)
            val got = cardCall(c) { CardsApi(BelfryApi(c, http)).claimConfirm(id, token, LocalSigner(secret ?: sh.belfry.core.crypto.Keys.generateSecretHex())) }
            val claimed = got.claimed ?: return@withContext CardConfirm.Elsewhere(got.group)
            // same_device without our key would be the belfry's mistake: nothing can open it here
            if (secret == null) throw CardFailed(CardError.FAILED)
            val kept = KeptCardClaim(c, id, claimed.signed.bunkerUrl, claimed.signed.pubkey, claimed.group, clock())
            vault.set(V_CARD_CLAIM, kept.toJsonString())
            val (s, group) = finishCardClaim(kept)
            CardConfirm.In(s, group)
        } finally {
            confirming -= key
        }
    }

    /** Is a claim waiting for its signer (the code was right, the session is not open yet)? */
    val cardClaimWaiting: Boolean get() = cardClaim() != null

    /**
     * A claim whose code was right when the app stopped (or whose signer did not answer): its
     * session, opened now. Null when there is none; one older than an hour is forgotten (the
     * e-mail log-in opens that account). Throws [OnboardingException] `signer` when the signer
     * still does not answer (kept for the next try). [keepCurrent]: the account that is open and
     * stays the current one: the claimed account is only added to the list (never a silent switch).
     */
    suspend fun resumeCardClaim(keepCurrent: String? = null): Pair<Session, String>? = withContext(Dispatchers.Default) {
        val kept = cardClaim() ?: return@withContext null
        val got = finishCardClaim(kept)
        // another account is open (the lead's rule, 2026-11-24): the new one joins the list, the open one stays the current one
        if (keepCurrent != null && got.first.accountId != keepCurrent) changeAccounts { it.select(keepCurrent) }
        got
    }

    private fun cardClaim(): KeptCardClaim? {
        val k = vault.get(V_CARD_CLAIM)?.let(KeptCardClaim::fromJsonString)
        if (k == null || clock() - k.at > CARD_CLAIM_SECONDS) { vault.remove(V_CARD_CLAIM); return null }
        return k
    }

    private suspend fun finishCardClaim(k: KeptCardClaim): Pair<Session, String> {
        val domain = k.community.domain
        val s = try {
            open(k.community, k.bunkerUrl, applicantSecret(domain), null, null, expect = k.pubkey)
        } catch (e: OnboardingException) {
            if (e.code == "mismatch") vault.remove(V_CARD_CLAIM)
            throw e
        }
        vault.remove(V_CARD_CLAIM)
        claimedHere += claimKey(k.community, k.id)
        forgetApplicant(domain)
        pendingCard = null
        dropCardForm()
        return s to k.group
    }

    /** `key_taken`: one key, one identity: the applicant key goes, the next request makes a new one (the web's `dropApplicantKey`). */
    private suspend fun <T> cardCall(c: Community, block: suspend () -> T): T = try {
        block()
    } catch (e: CardFailed) {
        if (e.code == CardError.KEY_TAKEN) vault.remove("$V_APPLICANT:${c.domain}")
        throw e
    }

    /** The demo: code 123456 opens the demo as that person and makes the group there; nothing leaves the device. */
    private suspend fun demoCardClaim(id: String, kind: CardKind, f: CardForm, code: String): Pair<Session, String> {
        DemoCards.start(id)
        if (code.trim() != DemoCards.CODE) throw CardFailed(CardError.WRONG_CODE, triesLeft = 2)
        val s = demo(Cards.plainLabel(f.name).ifEmpty { Demo.DEFAULT_NAME })
        val group = s.cards.claim(id, kind, f)
        pendingCard = null
        dropCardForm()
        return s to group
    }

    // ---- reopening --------------------------------------------------------------------------------

    /**
     * An account's saved session, opened without the network and not started: the current account,
     * or the one named (which becomes the current one: switching). Null when there is none. An
     * account whose saved session cannot be read is taken off the list and the next one opens.
     */
    suspend fun resume(id: String? = null): Session? = withContext(Dispatchers.Default) {
        if (id != null && accounts[id] == null) return@withContext null
        var list = if (id != null) changeAccounts { it.select(id) } else accounts
        var found: Session? = null
        while (found == null) {
            val rec = list.currentAccount ?: break
            if (rec.isClosed) break // it stays an account; the app shows that it was signed out
            found = reopen(rec)
            if (found == null) {
                // its session is there and can't be read just now: it stays an account (a hiccup must not sign anyone out)
                if (unreadableNow(Slots.key(V_SESSION, rec.slot))) {
                    // another account that does read opens meanwhile; which one was open last is not changed
                    if (id == null) for (other in list.accounts) if (other.id != rec.id && !other.isClosed && found == null) found = reopen(other)
                    break
                }
                list = changeAccounts { it.without(rec.id) }
                if (id != null) break
            }
        }
        found
    }

    /**
     * An account opened beside the others (all accounts are open together): not started, and which one is the current one is not
     * changed. Null when it isn't on the list or can't be read just now; the list is never changed for it.
     */
    suspend fun openBeside(id: String): Session? = withContext(Dispatchers.Default) { accounts[id]?.let { reopen(it) } }

    /** An account that is open already becomes the current one (the one that opens first next time). */
    suspend fun select(id: String) { withContext(Dispatchers.Default) { changeAccounts { it.select(id) } } }

    private suspend fun reopen(rec: AccountRecord): Session? {
        if (rec.isClosed) return null // no way around it: a closed account has no session (§16.6)
        val s = saved(rec.slot) ?: return null
        if (AccountList.id(s.community.domain, s.pubkey) != rec.id) return null
        if (s.demo) {
            val store = stores.open(rec.slot)
            if (store.allEvents().isEmpty()) Demo.seed(store, clock(), LocalSigner(s.clientSecret))
            return session(rec, s.community, LocalSigner(s.clientSecret), null, localOnly = true)
        }
        val bunker = BunkerUrl.parse(s.bunkerUrl) ?: return null
        return session(rec, s.community, BunkerSigner(bunker, s.clientSecret, s.pubkey, http, scope), s.guest, localOnly = false)
    }

    /**
     * The demo: a made-up community seeded on this device, nothing leaves it. NAME is the
     * person's name in it. It is an account like another (seeded again when it was here already).
     */
    suspend fun demo(name: String = Demo.DEFAULT_NAME): Session = withContext(Dispatchers.Default) {
        val me = Demo.me(name)
        val community = Demo.community(me.pubkey)
        val rec = account(community.domain, me.pubkey, demo = true, guest = false)
        val store = stores.open(rec.slot)
        store.wipe()
        Demo.seed(store, clock(), me, name)
        save(rec.slot, SavedSession(community, "", me.secretHex, me.pubkey, demo = true))
        session(rec, community, me, null, localOnly = true)
    }

    /**
     * Signs out of this account only: ends its session with the belfry (best effort), wipes its
     * store and forgets its saved session; it leaves the list and [accounts]`.current` is the
     * next one, if any ([resume] opens it). Returns the address that also ends the browser's
     * session with the belfry (open it in a Custom Tab if the person wants to switch accounts),
     * null for the demo.
     */
    suspend fun signOut(session: Session, revoke: Boolean = true): String? {
        val community = session.community
        val demo = session.localOnly
        val slot = session.slot
        session.signOut(revoke)
        vault.remove(Slots.key(V_SESSION, slot))
        SealedKeyStore.forget(vault, Slots.key(SealedKeyStore.V_KEYS, slot))
        EncKeyStore.forget(vault, Slots.key(EncKeyStore.V_KEYS, slot)) // format 3's conversation keys (the device's format cache stays)
        changeAccounts { it.without(session.accountId) }
        try { stores.delete(slot) } catch (e: Exception) { }
        vault.remove(V_FLOW)
        vault.remove(V_JOIN_KEY)
        vault.remove(V_NATIVE)
        vault.remove(V_CARD_CLAIM)
        return if (demo) null else SignIn.logoutUrl(community)
    }

    companion object {
        const val V_SESSION = "session"
        /** The list of accounts ([AccountList]); each account's session is `session` / `session@<slot>`. */
        const val V_ACCOUNTS = "accounts"
        const val V_FLOW = "signin-flow"
        const val V_INVITE = "pending-invite"
        const val V_JOIN_KEY = "join-key"
        const val V_NATIVE = "native-signin"
        const val V_APPLICANT = "applicant"
        const val V_APPLY_PENDING = "apply-pending"
        const val V_APPLY_ASIDE = "apply-pending-aside"
        /** Printed cards: the card being dealt with, what was typed for it, and a claim whose code was right (SPEC 19.73). */
        const val V_CARD = "pending-card"
        const val V_CARD_FORM = "card-form"
        const val V_CARD_CLAIM = "card-claim"
        const val CARD_CLAIM_SECONDS = 3600L
        /** The belfry keeps a request for 15 minutes (a code for 10): after that, screen 1 again. */
        const val CODE_SECONDS = 900L
        private val ENDS_THE_REQUEST = setOf(
            SessionFailure.EXPIRED, SessionFailure.KEY_TAKEN, SessionFailure.OWN_KEY, SessionFailure.MISMATCH, SessionFailure.NOT_APPROVED,
        )
    }
}

/**
 * A card's claim whose code was right, in the [Vault] until its session is open: the signer's
 * address the belfry answered with, the account's public key and the group that was made.
 */
internal data class KeptCardClaim(val community: Community, val id: String, val bunkerUrl: String, val pubkey: String, val group: String, val at: Long) {
    fun toJsonString(): String = buildJsonObject {
        put("community", community.toJson())
        put("id", JsonPrimitive(id)); put("bunkerUrl", JsonPrimitive(bunkerUrl)); put("pubkey", JsonPrimitive(pubkey))
        put("group", JsonPrimitive(group)); put("at", JsonPrimitive(at))
    }.toString()

    companion object {
        fun fromJsonString(text: String): KeptCardClaim? {
            val o = parseJsonOrNull(text) as? JsonObject ?: return null
            return KeptCardClaim(
                community = o["community"]?.let { Community.fromJsonString(it.toString()) } ?: return null,
                id = o.s("id")?.takeIf(Cards::isId) ?: return null,
                bunkerUrl = o.s("bunkerUrl")?.takeIf { BunkerUrl.parse(it) != null } ?: return null,
                pubkey = o.s("pubkey")?.takeIf(Hex::isKey) ?: return null,
                group = o.s("group")?.takeIf(Cards::isGroup) ?: return null,
                at = (o["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0,
            )
        }
    }
}

/** What screen 2 of the native sign-in shows: the address typed and, when the belfry gave a well-formed one, the masked e-mail. */
data class PendingCode(val address: String, val to: String?, val community: Community)

/** The native sign-in in progress, in the [Vault]: this device's session key and, once the code was right, the session to connect to. */
internal data class NativeFlow(
    val community: Community,
    val address: MemberAddress,
    val secret: String,
    val to: String? = null,
    val sentAt: Long = 0,
    val bunkerUrl: String? = null,
    val pubkey: String? = null,
) {
    fun toJsonString(): String = buildJsonObject {
        put("community", community.toJson())
        put("address", JsonPrimitive(address.toString()))
        put("secret", JsonPrimitive(secret))
        if (to != null) put("to", JsonPrimitive(to))
        put("sentAt", JsonPrimitive(sentAt))
        if (bunkerUrl != null) put("bunkerUrl", JsonPrimitive(bunkerUrl))
        if (pubkey != null) put("pubkey", JsonPrimitive(pubkey))
    }.toString()

    companion object {
        fun fromJsonString(text: String): NativeFlow? {
            val o = parseJsonOrNull(text) as? JsonObject ?: return null
            return NativeFlow(
                community = o["community"]?.let { Community.fromJsonString(it.toString()) } ?: return null,
                address = o.s("address")?.let(MemberAddress::parse) ?: return null,
                secret = o.s("secret")?.takeIf(Hex::isKey) ?: return null,
                to = o.s("to")?.takeIf(NativeSignIn::isMaskedAddress),
                sentAt = (o["sentAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0,
                bunkerUrl = o.s("bunkerUrl")?.takeIf { BunkerUrl.parse(it) != null },
                pubkey = o.s("pubkey")?.takeIf(Hex::isKey),
            )
        }
    }
}
