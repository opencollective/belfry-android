package sh.belfry.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.belfry.core.engine.AccountList
import sh.belfry.core.engine.AccountRecord
import sh.belfry.core.engine.Invitation
import sh.belfry.core.engine.LinkAccounts
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.OnboardingException
import sh.belfry.core.engine.PendingCode
import sh.belfry.core.engine.Session
import sh.belfry.core.engine.Vault
import sh.belfry.core.model.CardForm
import sh.belfry.core.model.CardInfo
import sh.belfry.core.model.CardKind
import sh.belfry.core.model.CardLink
import sh.belfry.core.model.CardWelcome
import sh.belfry.core.model.HashtagState
import sh.belfry.core.model.WayIn
import sh.belfry.core.net.Community
import sh.belfry.core.net.EventLink
import sh.belfry.core.net.InviteLink
import sh.belfry.core.push.PushOpen

/** Where the app is: starting, signed out, looking at a guest link, or in. */
sealed interface Phase {
    data object Loading : Phase
    data object SignedOut : Phase
    /** Signed out and opened from a guest link: the join screen. */
    data class Joining(val link: InviteLink) : Phase
    data class SignedIn(val session: Session) : Phase
    /** The belfry ended this account's session on this phone: it is closed until the same account signs in again (SPEC 19.85). */
    data class Closed(val account: sh.belfry.core.engine.AccountRecord) : Phase
}

/** A request to join the belfry at [domain], and the answer as far as it is known. */
data class PendingRequest(val domain: String, val answer: WayIn.Peek = WayIn.Peek.WAITING)

/** Signed in and adding another account: the sign-in screens over the app (a back arrow returns). */
sealed interface Adding {
    data object SignIn : Adding
    /** A guest link for a belfry where this device has no account. */
    data class Join(val link: InviteLink) : Adding
    /** A guest told "This event is for members" (SPEC 19.71): the e-mail log-in of that belfry, or the application ([apply]), at once. */
    data class WayIn(val community: Community, val apply: Boolean, /** A request sent earlier: its pending screen. */ val pending: Boolean = false) : Adding
    /** A belfry's homepage QR code scanned (the lead, 2026-12-14): its Welcome; [community] null while it is looked up. */
    data class Home(val domain: String, val community: Community? = null) : Adding
}

/**
 * A guest link being opened (SPEC 19.26): one loading screen from the link to its channel.
 * [channelName] comes from the belfry's answer about the invite (null until it is in).
 */
data class Opening(
    val channelName: String? = null,
    /** The account the link made, once its session exists (only that session ends the loading screen). */
    val account: String? = null,
)

/** A group just started or joined from a printed card, in the belfry at [domain]: its first open welcomes. */
data class CardWelcomed(
    val domain: String, val group: String, val welcome: CardWelcome,
    /** The card it was started from, for "Card K7Q2MX: anyone who scans it joins here" (onb-group-done); null when not known. */
    val cardId: String? = null,
)

/** What the sign-in screen starts with after "Sign in instead" (guest mode, an address with an account). */
data class SignInPrefill(val address: String, val hint: String?)

/** What the switcher shows of an account that is not open (the open one is read from its session). */
data class AccountsView(val list: AccountList = AccountList.EMPTY, val unread: Set<String> = emptySet())

/**
 * The app's state above any screen: the session (or none), sign-in and guest-link flows.
 * Not tied to an Activity. Every message it exposes is a fixed text chosen by an error key,
 * never text from a URL or from the server.
 */
class AppState(private val onboarding: Onboarding, private val scope: CoroutineScope) {
    private val _phase = MutableStateFlow<Phase>(Phase.Loading)
    val phase: StateFlow<Phase> = _phase

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    /**
     * Every account that is open, all at the same time (Xavier, 2026-12-25: the app is about the person, across their
     * communities). [session] is the one in front: where a link, a new message or a sign-in goes when nothing says otherwise.
     */
    val sessions: StateFlow<List<Session>> = _sessions
    /** The open session of account ID, or null. */
    fun sessionOf(id: String): Session? = _sessions.value.firstOrNull { it.accountId == id }

    /** One account is opened or signed out at a time: an account never gets two sessions on its one store. */
    private val oneAtATime = kotlinx.coroutines.sync.Mutex()
    /** The app is in the background: what opens now is told so. */
    @Volatile private var away = false

    /** A fixed message for the sign-in screen (a sign-in that did not work), or null. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** A sign-in is being finished (the browser came back). */
    private val _finishing = MutableStateFlow(false)
    val finishing: StateFlow<Boolean> = _finishing

    /** The native sign-in is waiting for the 6-digit code (screen 2), also after the app was killed meanwhile. */
    private val _pendingCode = MutableStateFlow<PendingCode?>(null)
    val pendingCode: StateFlow<PendingCode?> = _pendingCode

    /** Signed in and opened from a guest link: offer to join as yourself. */
    private val _joinOffer = MutableStateFlow<InviteLink?>(null)
    val joinOffer: StateFlow<InviteLink?> = _joinOffer

    private val _opening = MutableStateFlow<Opening?>(null)
    /** Not null while a guest link is being opened: the loading screen is over everything (AppRoot). */
    val opening: StateFlow<Opening?> = _opening
    /** The channel can be drawn in full (the relay sent what it has, or said no, or 10 s went by). */
    fun doneOpening() { _opening.value = null }

    @Volatile private var prefill: SignInPrefill? = null
    /** Taken once by the sign-in screen. */
    fun takePrefill(): SignInPrefill? = prefill.also { prefill = null }
    /** A prefill waits (guest mode's "Sign in instead"): the sign-in screen shows first. */
    fun hasPrefill(): Boolean = prefill != null

    /** (domain, channel): opened once signed in to that belfry ("Sign in instead"). */
    private val _openAfter = MutableStateFlow<Pair<String, String>?>(null)
    val openAfter: StateFlow<Pair<String, String>?> = _openAfter
    fun forgetOpenAfter() { _openAfter.value = null }

    /** Opened from an event's address: the event page opens once signed in (kept until then). */
    private val _eventLink = MutableStateFlow<EventLink?>(null)
    val eventLink: StateFlow<EventLink?> = _eventLink

    /** Opened from a profile link (UI-68): the person's profile opens once signed in to that belfry (kept until then). */
    private val _profileLink = MutableStateFlow<sh.belfry.core.model.ProfileLink?>(null)
    val profileLink: StateFlow<sh.belfry.core.model.ProfileLink?> = _profileLink
    fun forgetProfileLink() { _profileLink.value = null }

    /** A profile link: opened in an account of that belfry when there is one (the open one first). */
    fun onProfileLink(link: sh.belfry.core.model.ProfileLink) {
        val s = _session.value
        val other = if (s == null || s.community.domain == link.domain) null else accountsNow().onDomain(link.domain).firstOrNull()
        if (other == null) { _profileLink.value = link; return }
        scope.launch { if (switchTo(other.id)) _profileLink.value = link }
    }

    /** An event's address: opened in an account of that belfry when there is one (the open one first). */
    fun onEventLink(link: EventLink) {
        val s = _session.value
        val other = if (s == null || s.community.domain == link.domain) null else accountsNow().onDomain(link.domain).firstOrNull()
        if (other == null) { _eventLink.value = link; return }
        scope.launch { if (switchTo(other.id)) _eventLink.value = link }
    }

    /**
     * Signed out, an event's address (SPEC 19.71): its community when the belfry says the event is
     * for members (the web's unsigned read: 403), else null (an open event, no such event, no
     * answer within 8 s: the app goes on as it did).
     */
    suspend fun membersOnlyEvent(link: EventLink): Community? = try {
        kotlinx.coroutines.withTimeoutOrNull(8_000) {
            val c = onboarding.discover(link.domain)
            if (onboarding.eventDoor(c, link.link) == sh.belfry.core.net.EventDoor.MEMBERS_ONLY) c else null
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** The event that opens once the way in started by [wayInFor] made a session (a guest's: kept in memory only). */
    @Volatile private var eventAfter: EventLink? = null

    /**
     * A guest of this belfry was told an event is for members: the e-mail log-in (or the
     * application) of this belfry over the app, and EVENT (its link) opens once they are in.
     */
    fun wayInFor(event: String?, apply: Boolean) {
        val s = _session.value ?: return
        _message.value = null
        eventAfter = event?.let { EventLink(s.community.domain, it) }
        _adding.value = Adding.WayIn(s.community, apply)
    }

    companion object {
        private const val REOPEN_TRIES = 10
        private const val REOPEN_MS = 500L
        /** No belfry.json at a looked-up address (Find's words, also for a scanned homepage). */
        const val FIND_FAILED = "No belfry answered at this address. Check the address and your connection."
    }

    // ---- printed cards (SPEC 19.72–19.74) -------------------------------------------------------------

    private val _card = MutableStateFlow<CardLink?>(null)
    /**
     * A printed card's address was opened or scanned: its screen shows (signed out: in place of the
     * first screen; signed in: over the app) until it is dealt with.
     */
    val card: StateFlow<CardLink?> = _card

    private val _cardWelcome = MutableStateFlow<CardWelcomed?>(null)
    /** The group just started or joined from a card: its first open says welcome (in memory: once). */
    val cardWelcome: StateFlow<CardWelcomed?> = _cardWelcome
    fun clearCardWelcome() { _cardWelcome.value = null }

    /** A card's address: used in an account of that belfry when there is one (the open one first), else with no account. */
    fun onCardLink(link: CardLink) {
        // scanned from "Add an account": that screen goes, the card's shows
        if (_adding.value is Adding.SignIn) _adding.value = null
        // the e-mail's Confirm button (SPEC 19.89): its token stays in memory only and no account is switched to for it
        if (link.confirm != null) { _card.value = link; return }
        try { onboarding.pendingCard = link } catch (e: Exception) { }
        val s = _session.value
        val other = if (s == null || s.community.domain == link.domain) null else accountsNow().onDomain(link.domain).firstOrNull()
        if (other == null) { _card.value = link; return }
        scope.launch { switchTo(other.id); _card.value = link }
    }

    private val _homeLink = MutableStateFlow<String?>(null)
    /** Signed out: a scanned homepage's domain for the Find screen to look up as if typed (taken once). */
    val homeLink: StateFlow<String?> = _homeLink
    fun takeHomeLink(): String? = _homeLink.value.also { _homeLink.value = null }

    /**
     * A belfry's homepage QR code (`https://chat.<domain>/`, the lead 2026-12-14): its start, as if the domain had been
     * typed. Signed out: the Find screen looks it up (its Welcome, or its usual refusal). Signed in there: that account.
     * Otherwise: its Welcome over the app (Log in · Apply to join · invite code), looked up by the same [discover].
     */
    fun onHomeLink(domain: String) {
        // opened from the camera before the app knows whether an account opens: once it does
        if (_phase.value is Phase.Loading) { scope.launch { _phase.first { it !is Phase.Loading }; onHomeLink(domain) }; return }
        val s = _session.value
        if (s == null) { _homeLink.value = domain; return }
        _message.value = null
        if (s.community.domain.equals(domain, ignoreCase = true)) { _adding.value = null; return }
        val other = accountsNow().onDomain(domain).firstOrNull()
        if (other != null) { _adding.value = null; scope.launch { switchTo(other.id) }; return }
        _adding.value = Adding.Home(domain)
        scope.launch {
            val words = try {
                val c = discover(domain)
                if ((_adding.value as? Adding.Home)?.domain == domain) _adding.value = Adding.Home(domain, c)
                null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: OnboardingException) { e.message } catch (e: Exception) { FIND_FAILED }
            // the usual refusal, on the add-account screen
            if (words != null && (_adding.value as? Adding.Home)?.domain == domain) { _adding.value = Adding.SignIn; _message.value = words }
        }
    }

    /** From a scanned homepage's Welcome: its e-mail log-in, or its application. */
    fun homeWayIn(c: Community, apply: Boolean) { _adding.value = Adding.WayIn(c, apply) }

    /** The card is dealt with (or closed): nothing of it is kept but what was typed. */
    fun forgetCard() {
        _card.value = null
        try { onboarding.pendingCard = null } catch (e: Exception) { }
    }

    private val cardCommunities = java.util.concurrent.ConcurrentHashMap<String, Community>()
    suspend fun cardCommunity(domain: String): Community =
        cardCommunities[domain] ?: onboarding.cardCommunity(domain).also { cardCommunities[domain] = it }

    suspend fun cardInfo(link: CardLink): CardInfo = onboarding.cardInfo(cardCommunity(link.domain), link.id)
    suspend fun cardHashtag(link: CardLink, name: String): HashtagState = onboarding.cardHashtag(cardCommunity(link.domain), name)
    suspend fun cardForm(link: CardLink): CardForm? = withContext(Dispatchers.Default) { try { onboarding.cardForm(link) } catch (e: Exception) { null } }
    suspend fun keepCardForm(link: CardLink, f: CardForm) = withContext(Dispatchers.Default) { try { onboarding.keepCardForm(link, f) } catch (e: Exception) { } }
    suspend fun dropCardForm() = withContext(Dispatchers.Default) { try { onboarding.dropCardForm() } catch (e: Exception) { } }

    /** A visitor, step 1: the form to the belfry, the code and the Confirm button to its e-mail. Throws [sh.belfry.core.model.CardFailed]. */
    suspend fun cardStart(link: CardLink, kind: CardKind, f: CardForm) = onboarding.cardClaimStart(cardCommunity(link.domain), link.id, kind, f)

    /**
     * The waiting screen's ask (SPEC 19.89). True: this phone is in (the Confirm button was tapped on
     * another device: the group opens with its welcome), or it holds that claim's session another way
     * (stop asking, say nothing). False: still waiting. Throws [sh.belfry.core.model.CardFailed].
     */
    suspend fun cardPoll(link: CardLink): Boolean = when (val p = onboarding.cardClaimPoll(cardCommunity(link.domain), link.id)) {
        sh.belfry.core.engine.Onboarding.CardPoll.Waiting -> false
        sh.belfry.core.engine.Onboarding.CardPoll.Taken -> true
        is sh.belfry.core.engine.Onboarding.CardPoll.In -> { cardIn(p.session, p.group); true }
    }

    /**
     * The e-mail's Confirm button opened the app: true when this phone started the claim (it is
     * signed in now and the group opens), false when it was confirmed for another device's claim.
     */
    suspend fun cardConfirm(link: CardLink, token: String): Boolean =
        when (val r = onboarding.cardClaimConfirm(cardCommunity(link.domain), link.id, token)) {
            is sh.belfry.core.engine.Onboarding.CardConfirm.In -> { cardIn(r.session, r.group); true }
            is sh.belfry.core.engine.Onboarding.CardConfirm.Elsewhere -> false
        }

    /** Step 2: the right code makes the group and signs this phone in; the group opens with its welcome. */
    suspend fun cardVerify(link: CardLink, kind: CardKind, f: CardForm, code: String) {
        val (s, group) = onboarding.cardClaimVerify(cardCommunity(link.domain), link.id, kind, f, code)
        cardIn(s, group)
    }

    /** The code was right and the signer did not answer: once more, without a new code. False: nothing waits any more. */
    suspend fun cardRetry(): Boolean {
        val (s, group) = onboarding.resumeCardClaim() ?: return false
        cardIn(s, group)
        return true
    }

    /** A card's claim finished while another account was open: that account is on this phone too (SPEC 19.73). */
    data class AlsoSignedIn(val accountId: String, val who: String, val domain: String, val group: String)
    private val _alsoSignedIn = MutableStateFlow<AlsoSignedIn?>(null)
    val alsoSignedIn: StateFlow<AlsoSignedIn?> = _alsoSignedIn
    fun stayHere() { _alsoSignedIn.value = null }
    /** "Switch": the claimed account opens on the group it started, with its welcome. */
    suspend fun switchToClaimed() {
        val a = _alsoSignedIn.value ?: return
        _alsoSignedIn.value = null
        _cardWelcome.value = CardWelcomed(a.domain, a.group, CardWelcome.STARTED)
        _openAfter.value = a.domain to a.group
        if (!switchTo(a.accountId)) { _cardWelcome.value = null; _openAfter.value = null }
    }

    private fun cardIn(s: Session, group: String) {
        val card = _card.value
        _card.value = null
        _cardWelcome.value = CardWelcomed(s.community.domain, group, CardWelcome.STARTED, card?.id?.takeIf { card.domain == s.community.domain && card.known })
        _openAfter.value = s.community.domain to group
        enter(s, fresh = true)
    }

    /** Signed in: this account just started GROUP from a card. */
    fun cardStarted(domain: String, group: String, cardId: String? = null) {
        forgetCard()
        _cardWelcome.value = CardWelcomed(domain, group, CardWelcome.STARTED, cardId)
    }

    /** A claimed card is a guest link: its invite takes the usual way in (SPEC 19.74). */
    fun cardJoin(link: CardLink, group: String, invite: String) {
        forgetCard()
        if (!InviteLink.isToken(invite)) return
        _cardWelcome.value = CardWelcomed(link.domain, group, CardWelcome.JOINED)
        onInviteLink(InviteLink(link.domain, invite))
    }

    /** What the "taken" screen shows of the group someone started (the card's guest link says). Null: no answer. */
    suspend fun cardPreview(link: CardLink, invite: String): sh.belfry.core.net.InviteInfo? =
        try { kotlinx.coroutines.withTimeoutOrNull(8_000) { onboarding.inviteInfo(InviteLink(link.domain, invite)).info } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** A notification was tapped: what it opens, once signed in (kept until then). */
    private val _pushOpen = MutableStateFlow<PushOpen?>(null)
    val pushOpen: StateFlow<PushOpen?> = _pushOpen
    private val _pushOpenAccount = MutableStateFlow<String?>(null)
    /** Whose notification [pushOpen] belongs to (null: older notification without account). */
    val pushOpenAccount: StateFlow<String?> = _pushOpenAccount

    /** [account]: whose notification it was (an account id); that account is opened first. */
    fun onPushOpen(open: PushOpen, account: String? = null) {
        _adding.value = null
        val s = _session.value
        when {
            account == null || s?.accountId == account -> {
                _pushOpenAccount.value = account
                _pushOpen.value = open
            }
            s == null -> {
                wanted = account
                _pushOpenAccount.value = account
                _pushOpen.value = open // boot() opens that account
            }
            else -> scope.launch {
                if (switchTo(account)) {
                    _pushOpenAccount.value = account
                    _pushOpen.value = open
                }
            }
        }
    }
    fun forgetPushOpen() { _pushOpen.value = null; _pushOpenAccount.value = null }

    // ---- several accounts (SPEC 19.24) ----------------------------------------------------------------

    private val _accounts = MutableStateFlow(AccountsView())
    /** The accounts on this device, for the switcher. */
    val accounts: StateFlow<AccountsView> = _accounts

    private val _adding = MutableStateFlow<Adding?>(null)
    /** Not null while another account is being added over the open one. */
    val adding: StateFlow<Adding?> = _adding

    /** A guest link for a belfry where this device has several accounts: which one joins? */
    private val _chooseFor = MutableStateFlow<InviteLink?>(null)
    val chooseFor: StateFlow<InviteLink?> = _chooseFor

    /** The account a tapped notification belongs to, when it came before the app had started. */
    @Volatile private var wanted: String? = null
    /** The link whose account the person picked (or just signed in for): not asked again. */
    @Volatile private var picked: InviteLink? = null
    private val watchers = HashMap<String, Job>()

    // ---- format 3, part 5 (SPEC 19.85; docs/encrypted.md §16.6, §26): this device was removed by another of mine ----
    private val removedWatch = HashMap<String, Job>()
    private val _removedDevice = MutableStateFlow<sh.belfry.core.enc.RemovedHere?>(null)
    /** Set once this account was wiped because another of my devices removed this one: the screen encrypted/removed-device. */
    val removedDevice: StateFlow<sh.belfry.core.enc.RemovedHere?> = _removedDevice
    /** "Sign in again" on that screen. */
    fun removedSeen() { _removedDevice.value = null }

    /**
     * The belfry ended this account's session here ([Session.enc3Removed]). I removed this phone myself and it is proven:
     * the account is signed out without revoking, its store, keys and drafts deleted ([Onboarding.signOut]), and a screen
     * says so. Else it closes: everything stays, hidden, until the same account signs in again ([Phase.Closed]).
     */
    private fun watchRemoved(s: Session) {
        removedWatch.remove(s.accountId)?.cancel()
        removedWatch[s.accountId] = scope.launch {
            val r = s.enc3Removed.first { it != null } ?: return@launch
            if (sessionOf(s.accountId) !== s) return@launch
            if (r.clear) { _removedDevice.value = r; signOut(revoke = false, who = s); return@launch }
            closeHere(s, r)
        }
    }

    /** S's account closes; the others go on. In front was this one: another open one takes its place, or nothing is open. */
    private suspend fun closeHere(s: Session, r: sh.belfry.core.enc.RemovedHere) {
        oneAtATime.withLock {
            if (sessionOf(s.accountId) !== s) return@withLock
            val rec = withContext(Dispatchers.Default) { onboarding.close(s, r)?.also { onEnded?.invoke(it, false) } }
            drop(s)
            if (_session.value === s) {
                _session.value = null
                val next = _sessions.value.firstOrNull() ?: firstThatOpens()
                if (next != null) enter(next) else if (rec != null) showClosed(rec) else nothingOpen()
            }
            if (rec != null && _session.value != null) _notice.value = "You were signed out of ${rec.community.ifEmpty { rec.domain }} on this phone."
        }
        refreshAccounts()
        if (r.why == sh.belfry.core.enc.RemovedAnswer.YOU) lookForProof()
    }

    private val _closedOver = MutableStateFlow<sh.belfry.core.engine.AccountRecord?>(null)
    /** A closed account's screen, over the app while others are open (its row was tapped). */
    val closedOver: StateFlow<sh.belfry.core.engine.AccountRecord?> = _closedOver
    fun leaveClosed() { _closedOver.value = null }

    /** The account open last, or the first one that opens when that one is closed. (One that can't be read just now is waited for.) */
    private suspend fun firstThatOpens(): Session? {
        try { onboarding.resume() } catch (e: Exception) { null }?.let { return it }
        val list = withContext(Dispatchers.Default) { accountsNow() }
        if (list.currentAccount?.isClosed == true) for (a in list.accounts) try { onboarding.openBeside(a.id) } catch (e: Exception) { null }?.let { return it }
        return null
    }

    /** Told when the belfry ended an account on this phone: GONE, or closed (it keeps its things). */
    @Volatile var onEnded: ((sh.belfry.core.engine.AccountRecord, Boolean) -> Unit)? = null

    private fun showClosed(a: sh.belfry.core.engine.AccountRecord) {
        _joinOffer.value = null
        _adding.value = null
        _phase.value = Phase.Closed(a)
    }

    /** No session is open: the account that is current was closed, or nobody is signed in. */
    private suspend fun nothingOpen() {
        val a = withContext(Dispatchers.Default) { accountsNow() }.currentAccount
        if (a?.isClosed == true) showClosed(a) else _phase.value = Phase.SignedOut
    }

    private val looking = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * The accounts of this phone that aren't open are asked about too, at each start and each return to the front, so that a
     * lost phone loses them all and not only the open one ([Onboarding.checkEnded]).
     */
    internal suspend fun lookAtOthers() {
        if (!online || !looking.compareAndSet(false, true)) return
        try {
            val ended = try { onboarding.checkEnded { sessionOf(it) != null } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            // a guest's session runs no encryption and doesn't look for itself
            for (s in _sessions.value) (try { onboarding.endedWithoutLists(s) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null })?.let { r -> closeHere(s, r) }
            for (e in ended) {
                withContext(Dispatchers.Default) { try { onEnded?.invoke(e.account, e.removed.clear) } catch (x: Exception) { } }
                if (e.removed.clear) _removedDevice.value = e.removed
                if (e.removed.clear && _closedOver.value?.id == e.account.id) _closedOver.value = null
                if ((_phase.value as? Phase.Closed)?.account?.id == e.account.id && e.removed.clear) openNext()
            }
            if (ended.isNotEmpty()) refreshAccounts()
        } finally { looking.set(false) }
    }

    private var proof: Job? = null
    /** I removed this phone, and the belfry's next list was still on its way: asked again every 30 s for 5 minutes, then at each start. */
    private fun lookForProof() {
        proof?.cancel()
        proof = scope.launch { repeat(10) { kotlinx.coroutines.delay(30_000); lookAtOthers() } }
    }

    private suspend fun openNext() {
        oneAtATime.withLock { val next = _sessions.value.firstOrNull() ?: firstThatOpens(); if (next != null) enter(next) else nothingOpen() }
    }

    /** Whether another of my devices still has a closed account's messages (what "Clear everything here?" says). */
    suspend fun othersHold(a: sh.belfry.core.engine.AccountRecord): Boolean = try { onboarding.othersHold(a.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }

    /** How many of a closed account's messages haven't been sent. */
    suspend fun waiting(a: sh.belfry.core.engine.AccountRecord): Int = try { onboarding.waiting(a.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 0 }

    /** "Log in" on a closed account: the sign-in, its address empty. Another account signs in beside it; it stays closed. */
    fun logInClosed() {
        _message.value = null
        prefill = null // whoever finds the phone doesn't read the owner's address either
        _adding.value = Adding.SignIn
    }

    /** "Clear everything here", said yes to. */
    suspend fun clearClosed(a: sh.belfry.core.engine.AccountRecord) {
        scope.async {
            withContext(Dispatchers.Default) { try { onEnded?.invoke(a, true) } catch (e: Exception) { } }
            onboarding.forget(a.id)
            refreshAccounts()
            if (_session.value == null) openNext() else _closedOver.value = null
        }.await()
    }

    /** Which accounts have something new (a notification came while another was open); the app's push code tells. */
    @Volatile var unreadAccounts: (() -> Set<String>)? = null
    @Volatile var clearUnread: ((String) -> Unit)? = null

    private fun accountsNow(): AccountList = try { onboarding.accounts } catch (e: Exception) { AccountList.EMPTY }

    /** Reads the list again (the vault decrypts with the Keystore: off the main thread). */
    fun refreshAccounts() {
        scope.launch {
            _accounts.value = withContext(Dispatchers.Default) {
                AccountsView(accountsNow(), try { unreadAccounts?.invoke() } catch (e: Exception) { null } ?: emptySet())
            }
        }
    }

    /** "Add an account": the sign-in screen over the app. The open account stays as it is. */
    fun addAccount() {
        _message.value = null
        _adding.value = Adding.SignIn
    }

    /** The back arrow of "Add an account". */
    fun cancelAdd() {
        cancelCode()
        // a guest link that led here is dropped with it
        try { onboarding.pendingInvite = null } catch (e: Exception) { }
        _adding.value = null
        _message.value = null
        eventAfter = null
    }

    /**
     * Brings another account of this device to the front; the others stay open. One that isn't open
     * yet starts from what its own store holds. False when that account cannot be opened.
     */
    suspend fun switchTo(id: String): Boolean {
        if (_session.value?.accountId == id) return true
        // in the app's own scope: the screen that asked goes away with the account it showed
        return scope.async {
            if (_session.value?.accountId == id) return@async true
            oneAtATime.withLock {
                val open = sessionOf(id)
                if (open != null) onboarding.select(id)
                // a closed one: its screen comes over the app, everything else stays as it is
                val closed = if (open != null) null else withContext(Dispatchers.Default) { accountsNow()[id] }?.takeIf { it.isClosed }
                if (closed != null) { if (_session.value != null) _closedOver.value = closed else showClosed(closed); return@withLock true }
                val s = open ?: try { onboarding.resume(id) } catch (e: Exception) { null }
                if (s == null) { refreshAccounts(); false } else { enter(s); true }
            }
        }.await()
    }

    /** The person picked which account uses the guest link. */
    suspend fun chooseAccount(id: String) {
        val link = _chooseFor.value ?: return
        _chooseFor.value = null
        if (_session.value?.accountId == id) { _joinOffer.value = link; return }
        picked = link
        switchTo(id)
    }

    fun forgetChoice() {
        _chooseFor.value = null
        forgetInvite()
    }

    /**
     * A guest link while signed in: the account of that belfry uses it (opened first when it is not
     * the open one); several accounts there: ask which; none: the join flow adds an account.
     */
    private fun routeInvite(link: InviteLink) {
        val s = _session.value ?: return
        val chosen = picked == link
        picked = null
        when (val found = accountsNow().forLink(link.domain)) {
            LinkAccounts.None -> _adding.value = Adding.Join(link)
            is LinkAccounts.One ->
                if (found.account.id == s.accountId) _joinOffer.value = link
                else scope.launch { if (!switchTo(found.account.id)) _adding.value = Adding.Join(link) }
            is LinkAccounts.Several ->
                if (chosen && found.accounts.any { it.id == s.accountId }) _joinOffer.value = link else _chooseFor.value = link
        }
    }

    /** An open account's name, address and picture, kept for the list of accounts as its session learns them. */
    private fun watch(s: Session) {
        watchers.remove(s.accountId)?.cancel()
        watchers[s.accountId] = scope.launch(Dispatchers.Default) {
            s.world.map { w ->
                val me = w.profiles[w.me]
                val guest = s.guest.value != null || w.amGuest
                // the role and the belfry's mark for Today's accounts menu (SPEC 19.90): what this session knows, nothing asked of other belfries
                listOf(
                    w.realName(w.me), w.myAddress ?: "", w.ctx.communityName.ifEmpty { s.community.name }, me?.picture ?: "",
                    sh.belfry.core.model.TodayHeader.role(w.isCommunityAdmin, guest), s.branding.logo,
                )
            }.distinctUntilChanged().collect { v ->
                val (name, address, community, picture, role) = v
                try {
                    val list = onboarding.describe(s.accountId, name, address, community, picture, s.guest.value != null, role, v[5])
                    _accounts.update { it.copy(list = list) }
                } catch (e: Exception) { }
            }
        }
    }

    /** Told once every account that can be opened is open (the app registers the rest for push). */
    @Volatile var onAllOpen: (() -> Unit)? = null
    /** Told when a session starts (the app registers it for push). */
    @Volatile var onSignedIn: ((Session) -> Unit)? = null
    /** Runs before signing out, while the session can still sign (push: remove this phone). */
    @Volatile var beforeSignOut: (suspend (Session) -> Unit)? = null
    fun forgetEventLink() { _eventLink.value = null }

    private var booted = false
    @Volatile private var online = true

    private val _vaultTrouble = MutableStateFlow(sh.belfry.core.engine.VaultTrouble.NONE)
    /** Signed out, or looking so, because of the phone's secure storage: the first screen says why. */
    val vaultTrouble: StateFlow<sh.belfry.core.engine.VaultTrouble> = _vaultTrouble
    @Volatile internal var vaultRetryMs = 5_000L

    /** No session opened: while the phone's secure storage fails it is tried again, and the account opens by itself once it reads. */
    private fun watchVault() {
        scope.launch {
            while (true) {
                val t = withContext(Dispatchers.Default) { try { onboarding.vaultTrouble() } catch (e: Exception) { sh.belfry.core.engine.VaultTrouble.NONE } }
                val was = _vaultTrouble.value
                _vaultTrouble.value = t
                if (_phase.value is Phase.SignedIn) return@launch
                if (t != sh.belfry.core.engine.VaultTrouble.WAITING) {
                    if (was == sh.belfry.core.engine.VaultTrouble.WAITING && t == sh.belfry.core.engine.VaultTrouble.NONE)
                        (try { onboarding.resume() } catch (e: Exception) { null })?.let { if (_session.value == null) enter(it) else it.stop() }
                    return@launch
                }
                kotlinx.coroutines.delay(vaultRetryMs)
                withContext(Dispatchers.Default) { try { onboarding.tryVault() } catch (e: Exception) { } }
            }
        }
    }

    /** Opens the saved session, if any (works offline). Safe to call more than once. */
    fun boot() {
        if (booted) return
        booted = true
        scope.launch {
            // accounts that are one (same key, one belfry under two names): merged before any session opens
            try { if (onboarding.mergeDuplicates().isNotEmpty()) refreshAccounts() } catch (e: Exception) { }
            val target = wanted
            wanted = null
            var s = try { target?.let { onboarding.resume(it) } } catch (e: Exception) { null } ?: firstThatOpens()
            // A notification tap may have arrived while onboarding.resume() was running: honor it
            val late = wanted
            wanted = null
            if (late != null && late != s?.accountId) {
                val next = try { onboarding.resume(late) } catch (e: Exception) { null }
                if (next != null) {
                    try { s?.stop() } catch (e: Exception) { }
                    s = next
                }
            }
            // Never fire a pending notification against the wrong server/account if target failed to resume
            val expectedAccount = _pushOpenAccount.value
            if (expectedAccount != null && s?.accountId != expectedAccount) forgetPushOpen()
            if (s != null) enter(s) else {
                // the vault decrypts with the Keystore: not on the main thread
                val (invite, code) = withContext(Dispatchers.Default) {
                    (try { onboarding.pendingInvite } catch (e: Exception) { null }) to (try { onboarding.pendingCode } catch (e: Exception) { null })
                }
                _pendingCode.value = code
                if (invite != null) _phase.value = Phase.Joining(invite) else nothingOpen()
                if (_phase.value is Phase.Closed) { refreshAccounts(); if (code != null) _adding.value = Adding.SignIn } else watchVault()
            }
            scope.launch { lookAtOthers() }
            // a card that was being dealt with when the app stopped: its screen again
            if (_card.value == null) _card.value = withContext(Dispatchers.Default) { try { onboarding.pendingCard } catch (e: Exception) { null } }
            if (_phase.value is Phase.SignedIn || _phase.value is Phase.Closed) scope.launch { pendingAgain() }
            // a card's claim whose code was right when the app stopped (kept an hour): its session opens now
            // Another account is open: it stays open. The new one joins the list and a sheet offers to switch (never silently).
            try {
                val got = withContext(Dispatchers.Default) { onboarding.resumeCardClaim(keepCurrent = s?.accountId) }
                if (got != null) {
                    val (claimed, group) = got
                    if (s == null || claimed.accountId == s.accountId) cardIn(claimed, group) else {
                        oneAtATime.withLock { live(claimed) }
                        val rec = withContext(Dispatchers.Default) { accountsNow()[claimed.accountId] }
                        _alsoSignedIn.value = AlsoSignedIn(claimed.accountId, rec?.address?.ifEmpty { null } ?: rec?.name?.ifEmpty { null } ?: "another account", claimed.community.domain, group)
                        refreshAccounts()
                    }
                }
            } catch (e: Exception) { }
        }
    }

    /** Accounts opened again on a moved relay since the app started ([enter]). */
    private val relaysReopened: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Account S is open from here on: started, told apart from the others, watched. An earlier session of the SAME account stops. */
    private fun live(s: Session) {
        val was = sessionOf(s.accountId)
        if (was === s) return
        if (was != null) try { was.stop() } catch (e: Exception) { }
        s.onBecameMember = { channel -> reopenAsMember(s, channel) }
        // belfry.json moved a relay (SRV-78): the account opens again on the new one; outbox and store carry over
        // (once per account while the app runs: a record that failed to save never reopens it in a loop)
        s.onRelaysChanged = { if (relaysReopened.add(s.accountId)) reopenAsMember(s, null) }
        s.start()
        s.setOnline(online)
        if (away) s.background()
        _sessions.update { l -> if (was != null) l.map { if (it === was) s else it } else l + s }
        watch(s)
        watchRemoved(s)
        // its dot goes: what is new in it shows by itself (the vault decrypts with the Keystore: not on the main thread)
        scope.launch {
            withContext(Dispatchers.Default) { try { clearUnread?.invoke(s.accountId) } catch (e: Exception) { } }
            refreshAccounts()
        }
        try { onSignedIn?.invoke(s) } catch (e: Exception) { }
    }

    /** Account S is open no longer (signed out). */
    private fun drop(s: Session) {
        watchers.remove(s.accountId)?.cancel()
        _sessions.update { l -> l.filter { it !== s } }
    }

    /**
     * Opens every other account of this device beside the one in front, one after the other. One that can't be opened (its
     * session can't be read just now) holds nobody up and is tried again when the app comes to the front.
     */
    private fun openOthers() {
        scope.launch {
            for (a in withContext(Dispatchers.Default) { accountsNow() }.accounts) oneAtATime.withLock {
                if (sessionOf(a.id) != null || _session.value == null) return@withLock
                val s = try { onboarding.openBeside(a.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } ?: return@withLock
                // signed in to it, or signed out of everything, in the meantime: that one stays
                if (sessionOf(a.id) != null || _session.value == null) { s.stop(); return@withLock }
                live(s)
            }
            try { onAllOpen?.invoke() } catch (e: Exception) { }
        }
    }

    /** [fresh]: this session was just made by a sign-in or a join (not reopened, not switched to). S comes to the front. */
    private fun enter(s: Session, fresh: Boolean = false) {
        live(s)
        // signing in to an account that was here already opened it (one account, one session)
        if (fresh) onboarding.takeAlreadySignedIn()?.let { _notice.value = "You're already signed in as $it" }
        _session.value = s
        _joinOffer.value = null
        _adding.value = null
        _closedOver.value = null
        // signed in from "This event is for members" as a guest: that event opens in the new session
        eventAfter?.let { ev -> eventAfter = null; if (fresh && ev.domain == s.community.domain) _eventLink.value = ev }
        _phase.value = Phase.SignedIn(s)
        _vaultTrouble.value = sh.belfry.core.engine.VaultTrouble.NONE
        if (fresh) scope.launch(Dispatchers.Default) { try { onboarding.vaultTold() } catch (e: Exception) { } }
        openOthers()
        // (the vault decrypts with the Keystore: not on the main thread)
        scope.launch {
            val invite = withContext(Dispatchers.Default) { try { onboarding.pendingInvite } catch (e: Exception) { null } }
            if (invite != null && _session.value === s) {
                // signed in to use this link: this is the account, even when another one is in that belfry
                if (fresh && s.community.domain == invite.domain) picked = invite
                routeInvite(invite)
            }
            // an event's address that waited for the app to start: its belfry's account, when it is not this one
            val ev = _eventLink.value
            if (ev != null && _session.value === s && ev.domain != s.community.domain) {
                withContext(Dispatchers.Default) { accountsNow().onDomain(ev.domain).firstOrNull() }?.let { switchTo(it.id) }
            }
        }
    }

    /**
     * This guest became a member (a member link's code, a link used with the account, the
     * register): the account opens again, as the web reloads, so the relays see a member's key and
     * send every channel; CHANNEL opens once it is in. Also when belfry.json moved a relay (SRV-78; CHANNEL null).
     */
    private fun reopenAsMember(s: Session, channel: String?) {
        scope.launch {
            oneAtATime.withLock {
                if (sessionOf(s.accountId) !== s) return@withLock
                // the old one ends first, with what is being written: two on one store, and what the old one still writes is lost to the new
                // (a message held just then). From here a message stays in its box and its draft, for the session that comes
                s.finishWrites()
                if (sessionOf(s.accountId) !== s) return@withLock
                s.stop()
                var next: Session? = null
                for (i in 1..REOPEN_TRIES) {
                    next = try { onboarding.openBeside(s.accountId) } catch (e: Exception) { null }
                    if (next != null || sessionOf(s.accountId) !== s) break
                    delay(REOPEN_MS)
                }
                if (sessionOf(s.accountId) !== s) { next?.stop(); return@withLock }
                // only for the account in front: another one's channel never opens over what the person is doing
                val inFront = _session.value === s
                if (next != null) {
                    if (inFront) { if (!channel.isNullOrEmpty()) _openAfter.value = s.community.domain to channel; enter(next) } else live(next)
                } else { // the phone's storage can't be read: as at a start
                    drop(s)
                    if (inFront) { val other = _sessions.value.firstOrNull(); if (other != null) enter(other) else { _session.value = null; nothingOpen(); watchVault() } }
                }
            }
        }
    }

    /**
     * A member link's invitation, "Log in instead", after the link was opened on this device: the
     * placeholder guest goes (its session revoked), the sign-in starts, and the link waits to be
     * used with the account once signed in (the "Join with your account?" sheet).
     */
    suspend fun logInForInvite() {
        val s = _session.value ?: return
        val link = s.guest.value?.invite?.let { InviteLink(s.community.domain, it) }
        prefill = null
        signOut(revoke = true)
        if (link != null) withContext(Dispatchers.Default) { try { onboarding.pendingInvite = link } catch (e: Exception) { } }
        if (_session.value != null) _adding.value = Adding.SignIn
    }

    fun clearMessage() { _message.value = null }

    /** A short note shown once over everything ("Signed in as …"), then cleared. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice
    fun clearNotice() { _notice.value = null }

    /**
     * Guest mode: the right code for an address that is an account here signed that account in on
     * this phone (canvas onboarding/guest-code v41). Never a second address or code: the account's
     * session opens, the guest goes from this device, the channel opens as the member, and
     * "Signed in as <address>" shows. When the account's signer can't be reached: "Sign in instead".
     */
    suspend fun guestSignedIn(signIn: sh.belfry.core.net.GuestSignIn, address: String) {
        val guest = _session.value ?: return
        val community = guest.community
        val next = try {
            onboarding.openGuestSignIn(community, signIn)
        } catch (e: Exception) {
            signInInstead(address, signIn.channel ?: "", signIn.moved, signIn.nip05)
            return
        }
        // the guest account goes from this device (the belfry closed it when it moved the channel)
        withContext(Dispatchers.Default) {
            try { beforeSignOut?.invoke(guest) } catch (e: Exception) { }
            try { onboarding.signOut(guest, revoke = !signIn.moved) } catch (e: Exception) { }
        }
        drop(guest)
        signIn.channel?.takeIf { it.isNotEmpty() }?.let { _openAfter.value = community.domain to it }
        enter(next, fresh = true)
        _notice.value = "Signed in as " + sh.belfry.core.model.GuestSignInRule.addressToSay(signIn.nip05, address, community.domain)
    }

    /** The community at this address. Throws [OnboardingException] with a fixed message. */
    suspend fun discover(domain: String): Community = onboarding.discover(domain)

    /** No link (onboarding/no-link): a belfry's charter for someone with no account, and applying to join it. */
    suspend fun publicCharter(c: Community) = onboarding.charterFor(c)

    // ---- the way in (membership.md 2026-11-19) ----
    fun wayIn(c: Community): sh.belfry.core.net.WayInApi = onboarding.wayIn(c)

    /** A request waiting at this belfry (its domain), shown again when the app opens signed out. */
    fun pendingApplication(): String? = try { onboarding.pendingApplication } catch (e: Exception) { null }
    fun setPendingApplication(domain: String?) {
        try { onboarding.pendingApplication = domain } catch (e: Exception) { }
        _pendingAt.value = domain?.let { PendingRequest(it) }
    }

    private val _pendingAt = MutableStateFlow<PendingRequest?>(null)
    /** A request of mine that waits at another belfry, and what is known of its answer: a row under my accounts leads to its screen. */
    val pendingAt: StateFlow<PendingRequest?> = _pendingAt

    /** The app opened with an account in it and a request waiting elsewhere: its screen again, over the app, unless it was left with Back or something else was asked for. */
    private suspend fun pendingAgain() {
        val (d, aside) = withContext(Dispatchers.Default) { pendingApplication() to try { onboarding.pendingAside } catch (e: Exception) { false } }
        if (d == null) return
        _pendingAt.value = PendingRequest(d)
        if (!aside) {
            val c = try { discover(d) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } // the row stays
            val free = _adding.value == null && _card.value == null && _pushOpen.value == null && _eventLink.value == null && _joinOffer.value == null && _chooseFor.value == null
            if (c != null && free && _pendingAt.value?.domain == d && (_phase.value is Phase.SignedIn || _phase.value is Phase.Closed)) _adding.value = Adding.WayIn(c, apply = false, pending = true)
        }
        peek()
    }

    /** That row, tapped: the pending screen, which goes straight into the community once approved. */
    fun openPending() {
        val d = _pendingAt.value?.domain ?: return
        scope.launch {
            val c = try { discover(d) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { _notice.value = FIND_FAILED; return@launch }
            if (_adding.value == null) _adding.value = Adding.WayIn(c, apply = false, pending = true)
        }
    }

    /** Back on the pending screen: the app under it. The request goes on waiting. */
    fun leavePending() {
        scope.launch(Dispatchers.Default) { try { onboarding.pendingAside = true } catch (e: Exception) { } }
        cancelAdd()
        peek()
    }

    private var peeking: Job? = null
    internal var peekMs = 60_000L

    /**
     * While the pending screen isn't open: is there an answer? Asked at once and every minute with the app in front, with `peek`, which
     * uses nothing up. Said once, in the row and a short notice; no screen comes up by itself.
     */
    private fun peek() {
        peeking?.cancel()
        if (away || _pendingAt.value?.answer != WayIn.Peek.WAITING) return
        peeking = scope.launch {
            var c: Community? = null
            while (true) {
                val r = _pendingAt.value
                if (r == null || r.answer != WayIn.Peek.WAITING || _adding.value is Adding.WayIn || (_phase.value !is Phase.SignedIn && _phase.value !is Phase.Closed)) return@launch
                val at = c ?: try { discover(r.domain) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                c = at
                if (at != null) {
                    if (!at.applyPeek) return@launch // it would hand the session out
                    val got = withContext(Dispatchers.Default) { try { onboarding.wayIn(at).applyPeek() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } }
                    if (_pendingAt.value !== r || _adding.value is Adding.WayIn) return@launch
                    when (got) {
                        WayIn.Peek.IN -> { _pendingAt.value = r.copy(answer = got); _notice.value = "You're in: ${at.name}. Open it from your accounts." }
                        WayIn.Peek.DECLINED -> _pendingAt.value = r.copy(answer = got)
                        WayIn.Peek.NONE -> withContext(Dispatchers.Default) { setPendingApplication(null) }
                        else -> Unit
                    }
                }
                delay(peekMs)
            }
        }
    }

    /** Signed in by the way in: the session (bound to the applicant key) is saved and opened; the key is let go after the signer answered. */
    suspend fun finishWayIn(c: Community, signed: sh.belfry.core.model.WayIn.Signed) {
        val s = onboarding.openWayIn(c, signed)
        withContext(Dispatchers.Default) { try { onboarding.forgetApplicant(c.domain) } catch (e: Exception) { }; _pendingAt.value = pendingApplication()?.let { PendingRequest(it) } }
        enter(s, fresh = true)
    }
    suspend fun applyToJoin(c: Community, email: String, motivation: String, agreed: List<String>) = onboarding.applyTo(c, email, motivation, agreed)

    /** Starts a sign-in; returns the address to open in a Custom Tab. */
    fun beginSignIn(community: Community): String {
        _message.value = null
        return onboarding.beginSignIn(community)
    }

    /** The browser came back to sh.belfry.app://connect with these values (and nothing else is read). */
    fun onConnectCallback(code: String?, state: String?, error: String?) {
        if (_finishing.value) return
        _finishing.value = true
        scope.launch {
            try {
                enter(onboarding.finishSignIn(code, state, error), fresh = true)
            } catch (e: OnboardingException) {
                _message.value = e.message
            } catch (e: Exception) {
                _message.value = "Not signed in. Try again."
            } finally {
                _finishing.value = false
            }
        }
    }

    /**
     * Native sign-in, screen 1: ADDRESS is `name@domain`; a code goes to the member's e-mail and
     * [pendingCode] opens screen 2. Throws [OnboardingException] with a fixed message (code
     * `browser`: an older belfry, offer the browser).
     */
    /** The community of a "Link your phone" link being signed in to (its code screen shows it). */
    private val _loginCommunity = MutableStateFlow<sh.belfry.core.net.Community?>(null)
    val loginCommunity: StateFlow<sh.belfry.core.net.Community?> = _loginCommunity

    /**
     * "Link your phone" (canvas onboarding/scan-login; vectors/login-links.json): the web's QR or
     * link `https://chat.<domain>/login/<username>`. That account already on the phone: switched
     * to, no code. Else the native sign-in starts at once for that address (the code is mailed now)
     * and the code screen names the community; a new account is added beside the others.
     */
    fun onLoginLink(link: sh.belfry.core.net.LoginLink) {
        // the Link-a-phone code's one-time secret: kept in memory for the sign-in it starts, never stored (§5.2)
        onboarding.pendingLinkSecret = link.linkSecret
        scope.launch {
            val here = withContext(Dispatchers.Default) { accountsNow() }.accounts.firstOrNull { !it.demo && !it.guest && it.domain == link.domain && it.address.lowercase() == link.address }
            if (here != null) {
                val open = _session.value?.accountId == here.id
                if (switchTo(here.id)) _notice.value = if (open) "You're logged in as ${link.address}" else "Switched to ${link.address}"
                return@launch
            }
            _message.value = null
            _loginCommunity.value = try { withContext(Dispatchers.Default) { onboarding.discover(link.domain) } } catch (e: Exception) { null }
            if (_phase.value is Phase.SignedIn || _phase.value is Phase.Closed) _adding.value = Adding.SignIn else if (_phase.value !is Phase.Loading) _phase.value = Phase.SignedOut
            try {
                requestCode(link.address)
            } catch (e: OnboardingException) {
                _message.value = e.message
            } catch (e: Exception) {
                _message.value = "The code could not be sent. Try again."
            }
        }
    }

    suspend fun requestCode(address: String) {
        _message.value = null
        _pendingCode.value = onboarding.requestCode(address)
    }

    /** "Send a new code". */
    suspend fun resendCode() {
        _pendingCode.value = onboarding.resendCode()
    }

    /** Back to screen 1. */
    fun cancelCode() {
        try { onboarding.cancelCode() } catch (e: Exception) { }
        _pendingCode.value = null
    }

    /**
     * Screen 2: the six digits. In on success. A failure that ends the request (expired, another
     * key needed…) goes back to screen 1 with its fixed message; the others throw for screen 2.
     */
    suspend fun verifyCode(code: String) {
        try {
            enter(onboarding.verifyCode(code), fresh = true)
            _pendingCode.value = null
        } catch (e: OnboardingException) {
            val still = withContext(Dispatchers.Default) { try { onboarding.pendingCode } catch (x: Exception) { null } }
            if (still == null) {
                _message.value = e.message
                _pendingCode.value = null
            }
            throw e
        }
    }

    /** The app was opened with a guest link. */
    fun onInviteLink(link: InviteLink) {
        try { onboarding.pendingInvite = link } catch (e: Exception) { }
        when (_phase.value) {
            is Phase.SignedIn -> { _joinOffer.value = null; _chooseFor.value = null; routeInvite(link) }
            is Phase.Loading -> Unit // boot() picks the pending invite up
            else -> _phase.value = Phase.Joining(link)
        }
    }

    suspend fun inviteInfo(link: InviteLink): Invitation = onboarding.inviteInfo(link)

    /**
     * Opens a guest link with no account here (SPEC 19.26): no question; this device uses the link
     * in guest mode and the loading screen stays until the channel can be drawn. Throws
     * [OnboardingException] with a fixed message (the loading screen is gone then).
     */
    suspend fun openInvite(link: InviteLink) {
        if (_opening.value == null) _opening.value = Opening()
        val s = try {
            onboarding.openInvite(link) { info -> if (_opening.value != null) _opening.value = Opening(info.channelName) }
        } catch (e: Exception) {
            _opening.value = null
            throw e
        }
        forgetInvite()
        _opening.value?.let { _opening.value = it.copy(account = s.accountId) }
        enter(s, fresh = true)
    }

    /**
     * Guest mode, Join: the address typed has an account here already ([moved]: the belfry gave
     * it the channel and closed this guest). The guest account goes from this device, the native
     * sign-in starts (with [nip05], the account's name@domain the belfry named, or else the
     * address typed, when either is a `name@domain` of this belfry) and the channel opens once
     * signed in.
     */
    suspend fun signInInstead(email: String, channel: String, moved: Boolean, nip05: String? = null) {
        val s = _session.value ?: return
        val domain = s.community.domain
        val address = sh.belfry.core.model.GuestMode.signInPrefill(email, domain, nip05)
        prefill = SignInPrefill(address ?: "", if (address == null) "Sign in with your address here (name@$domain), or with the browser using the e-mail you typed." else null)
        if (channel.isNotEmpty()) _openAfter.value = domain to channel
        // a member link: once signed in, the account uses it (the "Join with your account?" sheet)
        val memberLink = s.guest.value?.invite?.let { InviteLink(domain, it) }
        signOut(revoke = !moved)
        if (memberLink != null) withContext(Dispatchers.Default) { try { onboarding.pendingInvite = memberLink } catch (e: Exception) { } }
        if (_session.value != null) _adding.value = Adding.SignIn
    }

    /** "Already have an account? Sign in": the link stays pending and is offered again after sign-in. */
    fun signInInstead() {
        if (_phase.value is Phase.SignedIn || _phase.value is Phase.Closed) _adding.value = Adding.SignIn else _phase.value = Phase.SignedOut
    }

    /** Drops the guest link (closed, or the person said no, or it was used). */
    fun forgetInvite() {
        try { onboarding.pendingInvite = null } catch (e: Exception) { }
        _joinOffer.value = null
        _chooseFor.value = null
        if (_adding.value is Adding.Join) _adding.value = null
        if (_phase.value is Phase.Joining) scope.launch { nothingOpen() }
    }

    /** [Measure] only: demo accounts side by side, each filled by [fill]; they open at the next start. */
    suspend fun demoAccounts(names: List<String>, fill: (Session, Int) -> Unit) {
        if (!BuildConfig.MEASURE) return
        withContext(Dispatchers.Default) { names.forEachIndexed { i, n -> val s = onboarding.demo(n); fill(s, i); s.stop() } }
    }

    suspend fun demo() {
        _message.value = null
        cancelCode()
        enter(onboarding.demo(), fresh = true)
    }

    /**
     * Signs out of one account only ([who]; the one in front when not said) and wipes this device's copy of it; the others
     * stay open, and one of them comes to the front. Returns the address that also ends the browser's
     * session with the belfry (null for the demo); the caller may open it. The work runs in the
     * app's own scope: the screen that asked goes away meanwhile.
     */
    suspend fun signOut(revoke: Boolean = true, who: Session? = null): String? {
        val s = who ?: _session.value ?: return null
        watchers.remove(s.accountId)?.cancel()
        if (_session.value === s) _phase.value = Phase.Loading
        return scope.async { oneAtATime.withLock {
            val url = withContext(Dispatchers.Default) {
                // the belfry forgets this phone's push device first (signed by the session), then the session is revoked
                try { beforeSignOut?.invoke(s) } catch (e: Exception) { }
                try { onboarding.signOut(s, revoke) } catch (e: Exception) { null }
            }
            drop(s)
            if (_session.value !== s) { refreshAccounts(); return@withLock url } // another one is in front: it stays there
            _session.value = null
            val current = withContext(Dispatchers.Default) { accountsNow() }.current
            val next = current?.let { sessionOf(it) } ?: _sessions.value.firstOrNull() ?: firstThatOpens()
            if (next != null) enter(next) else {
                refreshAccounts()
                nothingOpen()
            }
            url
        } }.await()
    }

    /** Out of every account that is open, the one in front last. In the app's own scope: the screen that asked goes away meanwhile. */
    suspend fun signOutAll() { scope.async { for (s in _sessions.value.sortedBy { it === _session.value }) signOut(who = s) }.await() }

    /** The app came to the foreground. */
    fun wake() {
        away = false
        for (s in _sessions.value) s.wake()
        if (_session.value != null) openOthers()
        if (booted) { scope.launch { lookAtOthers() }; peek() }
    }

    /** The app went to the background: quiet sockets are no longer asked (SPEC 19.50). */
    fun background() {
        away = true
        peeking?.cancel()
        for (s in _sessions.value) s.background()
    }

    fun setOnline(value: Boolean, networkChanged: Boolean = false) {
        online = value
        for (s in _sessions.value) s.setOnline(value, networkChanged)
    }
}

/** The Keystore-backed secrets as the core's [Vault]; a broken Keystore reads as "nothing saved". */
class SecretsVault(private val secrets: sh.belfry.app.data.Secrets) : Vault {
    override fun get(name: String): String? = try { secrets.get(name) } catch (e: Exception) { null }
    override fun set(name: String, value: String) { try { secrets.set(name, value) } catch (e: Exception) { } }
    override fun setChecked(name: String, value: String): Boolean = try { secrets.set(name, value); true } catch (e: Exception) { false }
    override fun has(name: String): Boolean = secrets.has(name)
    override fun trouble(): sh.belfry.core.engine.VaultTrouble = secrets.trouble()
    override fun tryAgain() = secrets.tryAgain()
    override fun told() = secrets.told()
    override fun lost(name: String): Boolean = secrets.lost(name)
    override fun remove(name: String) { try { secrets.remove(name) } catch (e: Exception) { } }
}
