package sh.belfry.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.core.crypto.Keys
import sh.belfry.core.engine.AccountList
import sh.belfry.core.engine.MemoryStores
import sh.belfry.core.engine.MemoryVault
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.SavedSession
import sh.belfry.core.engine.Slots
import sh.belfry.core.net.Community
import sh.belfry.core.net.InviteLink
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.push.PushOpen
import java.io.IOException
import java.time.ZoneOffset

/**
 * The app's state with several accounts (SPEC 19.24), on the plain JVM: switching, signing out of
 * one, where a guest link and a tapped notification go. No network: the made-up domains do not
 * exist and every HTTP call is refused.
 */
class AppStateTest {
    /**
     * One thread, as the app's main thread: [AppState] works on it and so does each test's body. On several, a test could look
     * between two lines of `enter` (the session open, the phase not yet), which nothing on a phone can.
     */
    private val main = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "main-of-the-test").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("no network in tests") }).build()
    private val vault = MemoryVault()
    private val stores = MemoryStores()
    private val onboarding = Onboarding(vault, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC)
    private val state = AppState(onboarding, scope)

    @After fun tearDown() { state.sessions.value.forEach { it.stop() }; scope.cancel(); main.close() }

    /** Waits without holding the thread: the app's own work goes on meanwhile. */
    private suspend fun until(what: String, test: () -> Boolean) {
        repeat(400) { if (test()) return; kotlinx.coroutines.delay(25) }
        throw AssertionError("never: $what")
    }

    private fun key(n: Int) = LocalSigner(n.toString(16).padStart(64, '0')).pubkey
    private fun id(n: Int, domain: String) = AccountList.id(domain, key(n))
    private fun link(domain: String) = InviteLink(domain, "abcdefghijklmnopqrstuvwxyz012345")

    /** Three accounts as three sign-ins would leave them: 1 and 3 in one.example, 2 in two.example (open). */
    private fun threeAccounts() {
        var list = AccountList.EMPTY
        for ((domain, n) in listOf("one.example" to 1, "two.example" to 2, "one.example" to 3)) {
            val (l, rec, _) = list.signedIn(domain, key(n))
            list = l
            val saved = SavedSession(Community.defaults(domain), "bunker://${key(100 + n)}?relay=wss://bunker.$domain", Keys.generateSecretHex(), key(n))
            vault.set(Slots.key(Onboarding.V_SESSION, rec.slot), saved.toJsonString())
        }
        vault.set(Onboarding.V_ACCOUNTS, list.select(id(2, "two.example")).toJsonString())
    }

    /** The phone's secure storage fails at the start: nobody is signed out by it, the first screen says why, and the account opens once it reads. */
    @Test
    fun aHiccupOfTheSecureStorageSignsNobodyOut() = runBlocking<Unit>(main) {
        threeAccounts()
        var reads = false
        var trouble = sh.belfry.core.engine.VaultTrouble.WAITING
        val sick = object : sh.belfry.core.engine.Vault by vault {
            // the list reads, the sessions don't: the case where an account used to be taken off the list
            override fun get(name: String): String? = if (!reads && name.startsWith(Onboarding.V_SESSION)) null else vault.get(name)
            override fun has(name: String): Boolean = vault.get(name) != null
            override fun trouble() = if (reads) sh.belfry.core.engine.VaultTrouble.NONE else trouble
        }
        val before = vault.get(Onboarding.V_ACCOUNTS)
        val sickState = AppState(Onboarding(sick, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC), scope)
        sickState.vaultRetryMs = 50
        sickState.boot()
        until("says why") { sickState.phase.value is Phase.SignedOut && sickState.vaultTrouble.value == sh.belfry.core.engine.VaultTrouble.WAITING }
        assertEquals(before, vault.get(Onboarding.V_ACCOUNTS))
        reads = true
        until("the account opens by itself") { sickState.phase.value is Phase.SignedIn }
        assertEquals(id(2, "two.example"), sickState.session.value!!.accountId)
        assertEquals(sh.belfry.core.engine.VaultTrouble.NONE, sickState.vaultTrouble.value)
        sickState.sessions.value.forEach { it.stop() }
    }

    private fun open() = state.sessions.value.map { it.accountId }.toSet()

    /** Every account opens, beside the one in front; bringing another to the front stops none, signing out of one leaves the rest. */
    @Test
    fun allAccountsAreOpenTogether() = runBlocking<Unit>(main) {
        threeAccounts()
        val all = setOf(id(1, "one.example"), id(2, "two.example"), id(3, "one.example"))
        state.boot()
        until("all three are open") { open() == all }
        assertEquals("the one open last is in front", id(2, "two.example"), state.session.value!!.accountId)
        assertEquals("opening the others changes nothing about which was last", id(2, "two.example"), onboarding.accounts.current)
        val before = state.sessions.value
        assertTrue(state.switchTo(id(3, "one.example")))
        assertEquals(id(3, "one.example"), state.session.value!!.accountId)
        assertEquals("kept for the next start", id(3, "one.example"), onboarding.accounts.current)
        assertTrue("the same sessions, none opened again", before.size == state.sessions.value.size && before.zip(state.sessions.value).all { (a, b) -> a === b })
        // one that is not in front signs out: nothing moves
        val one = state.sessionOf(id(1, "one.example"))!!
        state.signOut(who = one)
        assertEquals(setOf(id(2, "two.example"), id(3, "one.example")), open())
        assertEquals(id(3, "one.example"), (state.phase.value as Phase.SignedIn).session.accountId)
        // the one in front signs out: the other comes to the front, the session it had
        val two = state.sessionOf(id(2, "two.example"))!!
        state.signOut()
        until("the other is in front") { (state.phase.value as? Phase.SignedIn)?.session === two }
        assertEquals(listOf(two), state.sessions.value)
        state.signOut()
        until("signed out") { state.phase.value is Phase.SignedOut }
        assertTrue(state.sessions.value.isEmpty())
    }

    /** What is written in one community is in that community's store alone, whichever is in front. */
    @Test
    fun whatIsWrittenStaysInItsAccount() = runBlocking<Unit>(main) {
        threeAccounts()
        state.boot()
        until("all three are open") { state.sessions.value.size == 3 }
        state.sessionOf(id(1, "one.example"))!!.store.set("draft", "for one")
        assertNull(state.sessionOf(id(2, "two.example"))!!.store.get("draft"))
        assertNull("another account in the same belfry", state.sessionOf(id(3, "one.example"))!!.store.get("draft"))
    }

    /** An account whose session can't be read holds nobody up, stays on the list, and opens when the app comes back to the front. */
    @Test
    fun oneThatCannotOpenHoldsNobodyUp() = runBlocking<Unit>(main) {
        threeAccounts()
        var reads = false
        val lost = Slots.key(Onboarding.V_SESSION, "")
        val sick = object : sh.belfry.core.engine.Vault by vault {
            override fun get(name: String): String? = if (!reads && name == lost) null else vault.get(name)
            override fun has(name: String): Boolean = vault.get(name) != null
        }
        val st = AppState(Onboarding(sick, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC), scope)
        var told = 0
        st.onAllOpen = { told++ }
        st.boot()
        until("gone through all") { told == 1 }
        assertEquals(setOf(id(2, "two.example"), id(3, "one.example")), st.sessions.value.map { it.accountId }.toSet())
        assertEquals(3, onboarding.accounts.accounts.size)
        reads = true
        st.wake()
        until("the third too") { st.sessionOf(id(1, "one.example")) != null }
        assertEquals(id(2, "two.example"), st.session.value!!.accountId)
        st.sessions.value.forEach { it.stop() }
    }

    /** The belfry ended an account here (SPEC 19.85): it shows closed, the others open from there, and clearing takes only it. */
    @Test
    fun aClosedAccountShowsSoAndTheOthersGoOn() = runBlocking<Unit>(main) {
        threeAccounts()
        val two = id(2, "two.example")
        fun close(id: String) = vault.set(Onboarding.V_ACCOUNTS, AccountList.fromJsonString(vault.get(Onboarding.V_ACCOUNTS)!!)!!.closed(id, "belfry").toJsonString())
        close(two)
        val told = ArrayList<Pair<String, Boolean>>()
        state.onEnded = { a, gone -> told += a.id to gone }
        state.boot()
        until("the two others are open") { state.sessions.value.map { it.accountId }.toSet() == setOf(id(1, "one.example"), id(3, "one.example")) }
        assertTrue(state.phase.value is Phase.SignedIn)
        val front = state.session.value!!
        // its row: the closed screen over the app, which stays as it is
        assertTrue(state.switchTo(two))
        assertEquals(two, state.closedOver.value?.id)
        assertEquals(front, state.session.value)
        state.logInClosed()
        assertFalse("the address stays empty", state.hasPrefill())
        assertEquals(Adding.SignIn, state.adding.value)
        state.cancelAdd()
        state.clearClosed(state.closedOver.value!!)
        assertNull(state.closedOver.value)
        assertEquals(listOf(two to true), told)
        until("off the list") { state.accounts.value.list.accounts.size == 2 && state.accounts.value.list[two] == null }
        assertEquals(2, state.sessions.value.size)
    }

    /** One account reads, the one open last doesn't: the first opens, the other stays on the list and is the one opened once it reads. */
    @Test
    fun oneAccountReadsAndOneDoesnt() = runBlocking<Unit>(main) {
        threeAccounts()
        var reads = false
        val lost = Slots.key(Onboarding.V_SESSION, "a2")
        val sick = object : sh.belfry.core.engine.Vault by vault {
            override fun get(name: String): String? = if (!reads && name == lost) null else vault.get(name)
            override fun has(name: String): Boolean = vault.get(name) != null
        }
        val before = vault.get(Onboarding.V_ACCOUNTS)
        val on = Onboarding(sick, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC)
        val s = on.resume()!!
        assertEquals(id(1, "one.example"), s.accountId)
        s.stop()
        assertNull("asked for by name it doesn't open", on.resume(id(2, "two.example")))
        assertEquals(before, vault.get(Onboarding.V_ACCOUNTS))
        reads = true
        val next = on.resume()!!
        assertEquals(id(2, "two.example"), next.accountId)
        next.stop()
    }

    @Test
    fun addingSwitchingAndSigningOut() = runBlocking<Unit>(main) {
        state.boot()
        until("signed out") { state.phase.value is Phase.SignedOut }
        state.demo()
        val first = state.session.value!!
        until("the list shows one") { state.accounts.value.list.accounts.size == 1 }
        // add an account: the sign-in screen over the app, the open account untouched; back returns
        state.addAccount()
        assertEquals(Adding.SignIn, state.adding.value)
        assertTrue(state.phase.value is Phase.SignedIn)
        assertTrue(state.session.value === first)
        state.cancelAdd()
        assertNull(state.adding.value)
        // a second account (another demo identity): it opens, the first stays on the device
        state.addAccount()
        val second = onboarding.demo("Sam").also { it.stop() }
        onboarding.resume(first.accountId)!!.stop() // (the list's "current" back to the open one, as the app has it)
        assertEquals(2, onboarding.accounts.accounts.size)
        assertTrue(state.switchTo(second.accountId))
        assertNull(state.adding.value)
        assertEquals(second.accountId, state.session.value!!.accountId)
        assertEquals(second.accountId, onboarding.accounts.current)
        // and back
        assertTrue(state.switchTo(first.accountId))
        assertEquals(first.me, state.session.value!!.me)
        assertTrue(state.switchTo(first.accountId))
        assertTrue(!state.switchTo("nobody@nowhere.example"))
        assertEquals(first.accountId, state.session.value!!.accountId)
        // signing out leaves the other account open, not the sign-in screen
        assertNull(state.signOut())
        until("the other account is open") { (state.phase.value as? Phase.SignedIn)?.session?.accountId == second.accountId }
        assertEquals(listOf(second.accountId), onboarding.accounts.accounts.map { it.id })
        // the last one: signed out
        state.signOut()
        until("signed out") { state.phase.value is Phase.SignedOut }
        assertTrue(onboarding.accounts.accounts.isEmpty())
    }

    /** Became a member, or a relay moved: the account opens anew, and only once its old session has ended (what that one writes would be lost). */
    @Test
    fun theSameAccountOpensAnewAfterItsOldSessionEnded() = runBlocking<Unit>(main) {
        threeAccounts()
        var old: sh.belfry.core.engine.Session? = null
        val ended = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        var refuse = 0
        val written = java.util.concurrent.CopyOnWriteArrayList<String?>()
        val slot = AccountList.fromJsonString(vault.get(Onboarding.V_ACCOUNTS)!!)!!.currentAccount!!.slot
        val watched = object : sh.belfry.core.engine.Vault by vault {
            override fun get(name: String): String? {
                val o = old
                if (o != null && name == Slots.key(Onboarding.V_SESSION, slot)) {
                    ended += o.isStopped
                    // the screen is still the old session's: what is written there now is refused, its text kept as the draft
                    written += runCatching { runBlocking { o.sendDm("n:" + key(9), "between the two") } }.exceptionOrNull()?.message
                    written += runCatching { runBlocking { o.postMessage("general", "between the two") } }.exceptionOrNull()?.message
                    o.saveDraft("dm:x", "between the two")
                    Thread.sleep(100)
                    if (refuse-- > 0) return null
                }
                return vault.get(name)
            }
            override fun has(name: String): Boolean = vault.get(name) != null
        }
        val state = AppState(Onboarding(watched, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC), scope)
        try {
            state.boot()
            until("open") { state.session.value != null }
            old = state.session.value
            refuse = 4 // and the phone's storage hiccups twice (asked twice each time)
            old!!.onBecameMember!!(null)
            until("opened anew") { state.session.value.let { it != null && it !== old } }
            assertTrue(ended.isNotEmpty() && ended.all { it })
            assertEquals(old!!.accountId, state.session.value!!.accountId)
            val next = state.session.value!!
            assertTrue(written.toString(), written.size >= 10 && written.all { it == sh.belfry.core.engine.Session.CLOSING_TEXT })
            assertTrue("shown nowhere as waiting", next.dms.value.items.none { it.text == "between the two" } && next.store.outbox().none { it.content == "between the two" })
            assertEquals("back in the box", "between the two", next.draft("dm:x")?.text)
        } finally { state.session.value?.stop() }
    }

    /** SPEC 19.71: a guest told "This event is for members" signs in over the app; the event opens in the new session. */
    @Test
    fun aGuestsWayInKeepsTheEvent() = runBlocking<Unit>(main) {
        state.boot()
        until("signed out") { state.phase.value is Phase.SignedOut }
        state.demo()
        val guest = state.session.value!!
        val domain = guest.community.domain
        // the e-mail log-in of this belfry over the app; back leaves it and forgets the event
        state.wayInFor("members-supper", apply = false)
        assertEquals(Adding.WayIn(guest.community, apply = false), state.adding.value)
        assertTrue(state.session.value === guest)
        state.cancelAdd()
        assertNull(state.adding.value)
        state.demo()
        assertNull(state.eventLink.value)
        // the application; once a sign-in made a session in that belfry, the event's address is handed to it
        state.wayInFor("members-supper", apply = true)
        assertEquals(Adding.WayIn(state.session.value!!.community, apply = true), state.adding.value)
        state.demo()
        assertNull(state.adding.value)
        assertEquals(sh.belfry.core.net.EventLink(domain, "members-supper"), state.eventLink.value)
    }

    /** A request sent to a second community: its screen is back after the app was closed; left with Back, only the row under the accounts. */
    @Test
    fun aRequestElsewhereComesBackOverTheOpenAccount() = runBlocking<Unit>(main) {
        threeAccounts()
        onboarding.pendingApplication = "riverside.example"
        val key = onboarding.applicantSecret("riverside.example")
        val states = ArrayList<AppState>()
        fun start() = AppState(Onboarding(vault, stores, http, scope, { 1_800_000_000L }, ZoneOffset.UTC, discovery = { Community.defaults(it) }), scope).also { states += it; it.boot() }
        try {
            val first = start()
            until("its screen") { first.adding.value == Adding.WayIn(Community.defaults("riverside.example"), apply = false, pending = true) }
            assertEquals(id(2, "two.example"), first.session.value?.accountId)
            first.leavePending()
            assertNull(first.adding.value)
            until("kept") { onboarding.pendingAside }
            assertEquals("the request still waits", "riverside.example", first.pendingAt.value?.domain)

            val second = start()
            until("the row") { second.pendingAt.value?.domain == "riverside.example" }
            kotlinx.coroutines.delay(300)
            assertNull("not over the app again", second.adding.value)
            second.openPending()
            until("from the row") { (second.adding.value as? Adding.WayIn)?.pending == true }
            assertEquals("asked with the same key", key, onboarding.applicantSecret("riverside.example"))
            // decided: nothing is left of it
            second.setPendingApplication(null)
            assertNull(second.pendingAt.value)
            assertFalse(onboarding.pendingAside)
        } finally { states.forEach { it.session.value?.stop() } }
    }

    /** After Back the app asks with `peek` only, and only a belfry that says it knows it; the answer is told in the row and a notice, no screen comes up. */
    @Test
    fun afterBackTheAnswerIsPeekedAt() = runBlocking<Unit>(main) {
        threeAccounts()
        onboarding.pendingApplication = "riverside.example"
        onboarding.pendingAside = true
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        var answer = """{"state":"pending"}"""
        val net = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            if (!req.url.encodedPath.endsWith("/apply/status")) throw IOException("no network in tests")
            asked += okio.Buffer().also { req.body!!.writeTo(it) }.readUtf8()
            okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("test").body(okhttp3.ResponseBody.create(null, answer)).build()
        }).build()
        fun app(peek: Boolean) = AppState(Onboarding(vault, stores, net, scope, { 1_800_000_000L }, ZoneOffset.UTC, discovery = { Community.defaults(it).copy(name = "Riverside", applyPeek = peek) }), scope).also { it.peekMs = 100 }

        val old = app(peek = false)
        old.boot()
        until("the row") { old.pendingAt.value != null }
        kotlinx.coroutines.delay(500)
        assertTrue("an older belfry would hand the session out: never asked", asked.isEmpty())
        old.session.value?.stop()

        val state = app(peek = true)
        try {
            state.boot()
            until("asked again and again") { asked.size >= 3 }
            assertEquals(sh.belfry.core.model.WayIn.Peek.WAITING, state.pendingAt.value?.answer)
            state.background()
            kotlinx.coroutines.delay(300)
            val n = asked.size
            kotlinx.coroutines.delay(400)
            assertEquals("not while the app is away", n, asked.size)
            answer = """{"state":"approved","ready":true}"""
            state.wake()
            until("told in the row") { state.pendingAt.value?.answer == sh.belfry.core.model.WayIn.Peek.IN }
            assertEquals("You're in: Riverside. Open it from your accounts.", state.notice.value)
            assertNull("no screen by itself", state.adding.value)
            val m = asked.size
            kotlinx.coroutines.delay(400)
            assertEquals("answered: not asked again", m, asked.size)
            assertTrue("only ever a peek", asked.all { it == """{"peek":true}""" })
            state.openPending()
            until("opened by the tap") { (state.adding.value as? Adding.WayIn)?.pending == true }
        } finally { state.session.value?.stop() }
    }

    /** No connection at the start: the row is there, and tapping it says why it can't open. */
    @Test
    fun aRequestElsewhereWithNoConnectionKeepsItsRow() = runBlocking<Unit>(main) {
        threeAccounts()
        onboarding.pendingApplication = "riverside.example"
        state.boot()
        until("the row") { state.pendingAt.value?.domain == "riverside.example" }
        state.openPending()
        until("said") { state.notice.value == AppState.FIND_FAILED }
        assertNull(state.adding.value)
    }

    @Test
    fun aGuestLinkFindsItsAccount() = runBlocking<Unit>(main) {
        threeAccounts()
        state.boot()
        until("the open account") { state.session.value?.accountId == id(2, "two.example") }

        // its own belfry, one account there: offered to the open account
        state.onInviteLink(link("two.example"))
        until("offered") { state.joinOffer.value == link("two.example") }
        state.forgetInvite()
        assertNull(state.joinOffer.value)

        // a belfry with two accounts here: ask which, then that account opens and is offered the link
        state.onInviteLink(link("one.example"))
        until("asked which") { state.chooseFor.value == link("one.example") }
        assertNull(state.joinOffer.value)
        state.chooseAccount(id(3, "one.example"))
        until("the picked account is open and offered") { state.session.value?.accountId == id(3, "one.example") && state.joinOffer.value == link("one.example") }
        assertNull(state.chooseFor.value)
        state.forgetInvite()

        // one account in that belfry, not the open one: it opens by itself
        state.onInviteLink(link("two.example"))
        until("switched and offered") { state.session.value?.accountId == id(2, "two.example") && state.joinOffer.value == link("two.example") }
        state.forgetInvite()

        // a belfry with no account here: the join flow adds one, over the app
        state.onInviteLink(link("three.example"))
        until("joining over the app") { state.adding.value == Adding.Join(link("three.example")) }
        assertTrue(state.phase.value is Phase.SignedIn)
        state.signInInstead()
        assertEquals(Adding.SignIn, state.adding.value)
        state.cancelAdd()
        assertNull(state.adding.value)
        assertEquals(id(2, "two.example"), state.session.value?.accountId)
    }

    @Test
    fun aTappedNotificationOpensItsAccount() = runBlocking<Unit>(main) {
        threeAccounts()
        // tapped before the app started: boot opens that account
        state.onPushOpen(PushOpen.Dms, id(1, "one.example"))
        state.boot()
        until("its account") { state.session.value?.accountId == id(1, "one.example") }
        assertEquals(PushOpen.Dms, state.pushOpen.value)
        state.forgetPushOpen()
        // tapped while another account is open: switch, then open
        state.onPushOpen(PushOpen.Channel("general", null), id(3, "one.example"))
        until("switched") { state.session.value?.accountId == id(3, "one.example") && state.pushOpen.value == PushOpen.Channel("general", null) }
        state.forgetPushOpen()
        // the open account's own, or an old notification without an account: just open
        state.onPushOpen(PushOpen.Home, id(3, "one.example"))
        assertEquals(PushOpen.Home, state.pushOpen.value)
        assertEquals(id(3, "one.example"), state.pushOpenAccount.value)
        // tapping a notification dismisses any open "Add account" overlay
        state.addAccount()
        assertEquals(Adding.SignIn, state.adding.value)
        state.onPushOpen(PushOpen.Dms)
        assertNull(state.adding.value)
        assertEquals(PushOpen.Dms, state.pushOpen.value)
        assertNull(state.pushOpenAccount.value)
    }

    @Test
    fun aNotificationForAMissingAccountNeverFiresOnTheWrongServer() = runBlocking<Unit>(main) {
        threeAccounts()
        // notification targets an account that no longer exists on this phone
        state.onPushOpen(PushOpen.Channel("secret", null), id(99, "gone.example"))
        state.boot()
        until("booted fallback account") { state.session.value != null }
        // boot must drop the stale push so it never opens #secret on the wrong server
        assertNull(state.pushOpen.value)
        assertNull(state.pushOpenAccount.value)
    }

    @Test
    fun aScannedHomepageOpensThatBelfrysStart() = runBlocking<Unit>(main) {
        // the lead, 2026-12-14: https://chat.<domain>/start = the domain, as if typed. From the camera before the app has
        // booted: held until it knows there is no account, then the Find screen looks it up
        state.onHomeLink("one.example")
        assertNull(state.homeLink.value)
        state.boot()
        until("signed out") { state.phase.value is Phase.SignedOut }
        until("signed out: the Find screen looks it up") { state.homeLink.value == "one.example" }
        assertEquals("one.example", state.takeHomeLink())
        assertNull(state.homeLink.value)
    }

    @Test
    fun aScannedHomepageWhileSignedIn() = runBlocking<Unit>(main) {
        threeAccounts()
        state.boot()
        until("the open account") { state.session.value?.accountId == id(2, "two.example") }
        // its own belfry: stays there
        state.addAccount()
        state.onHomeLink("two.example")
        assertNull(state.adding.value)
        assertEquals(id(2, "two.example"), state.session.value?.accountId)
        // a belfry with an account here: that account
        state.onHomeLink("one.example")
        until("switched") { state.session.value?.community?.domain == "one.example" }
        assertNull(state.adding.value)
        // a belfry with none: its Welcome over the app; belfry.json can't be read here, so the usual refusal on Add an account
        state.onHomeLink("three.example")
        until("refused on Add an account") { state.adding.value == Adding.SignIn && state.message.value != null }
        assertTrue(state.phase.value is Phase.SignedIn)
        assertNull(state.homeLink.value)
    }
}
