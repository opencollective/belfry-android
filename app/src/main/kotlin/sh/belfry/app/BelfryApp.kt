package sh.belfry.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import sh.belfry.app.data.Secrets
import sh.belfry.app.push.AndroidPush
import sh.belfry.app.data.SqliteStores
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.net.Relay

class BelfryApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // the test app: nobody gets blue ticks from it; my own other devices hear what is read from now on, unless switched off
        if (BuildConfig.TEST_APP) sh.belfry.core.receipts.ReceiptGates.testApp(share = sh.belfry.app.ui.people.ShareReads.on(this))
        // §29 (ENC-17): the model as people know it on every session this phone makes, never the user-set device name
        // SRV-78: a plain ws:// relay from belfry.json only in a debug build (tests, a local belfry)
        sh.belfry.core.net.Community.plainRelaysAllowed = BuildConfig.DEBUG
        sh.belfry.core.net.DeviceModel.name = sh.belfry.core.net.DeviceModel.tidy(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
    }

    /** Built on first use (the launcher activity), so tests that never open it pay nothing. */
    val state: AppState by lazy { AppState(onboarding, scope).also { wire(it) } }

    /** Each account has its own database and its own names in the vault (SPEC 19.24). */
    private val onboarding: Onboarding by lazy {
        Onboarding(SecretsVault(Secrets(this)), SqliteStores(this), Relay.defaultClient(), scope).also { it.placeNames = true; it.hostApplications = BuildConfig.HOST_APPLICATIONS }
    }

    @Volatile private var built = false
    @Volatile private var othersRegistered = false
    private val readWatch = HashMap<String, kotlinx.coroutines.Job>()

    /** A notification came for an account that is not open: the switcher shows its dot. */
    fun accountsChanged() { if (built) state.refreshAccounts() }

    /** The accounts that could not be opened register this device for their pushes too (once per launch, and on a new token). */
    suspend fun registerOtherAccounts() {
        AndroidPush.registerOthers(this, onboarding, openSessions().map { it.accountId }.toSet())
    }

    /** One of the open accounts, when it is the one of its belfry that gets the notifications (a belfry keeps one owner per device). */
    suspend fun registerOpen(s: sh.belfry.core.engine.Session) {
        if (s.localOnly || try { onboarding.accounts.pushOwners().any { it.id == s.accountId } } catch (e: Exception) { true }) AndroidPush.register(this, s)
    }

    /** The open accounts, when the app's state exists already (for the push service). */
    fun openSessions(): List<sh.belfry.core.engine.Session> = if (built) state.sessions.value else emptyList()

    /** Foreground → wake the relays; connectivity → online / offline (SPEC 4). */
    private fun wire(state: AppState) {
        built = true
        // private files of accounts that left (earlier versions left them), and opened ones older than an hour
        scope.launch(Dispatchers.IO) {
            try {
                // a list that can't be read just now says nothing about who left: then nothing is touched
                val kept = Secrets(this@BelfryApp)
                val reads = if (kept.has(Onboarding.V_ACCOUNTS)) kept.get(Onboarding.V_ACCOUNTS) != null else !kept.has(Onboarding.V_SESSION) || kept.get(Onboarding.V_SESSION) != null
                if (reads) {
                    val ids = onboarding.accounts.accounts.map { it.id }
                    sh.belfry.app.data.PrivateFiles.sweep(this@BelfryApp, ids)
                    sh.belfry.app.rec.Recorder.sweep(this@BelfryApp, ids)
                }
            } catch (e: Exception) { }
        }
        // push: register on every start once allowed; remove this phone before signing out
        state.onSignedIn = { s ->
            // read elsewhere (SPEC 19.27): the delivered notifications of what is read go
            readWatch.remove(s.accountId)?.cancel()
            readWatch[s.accountId] = scope.launch(Dispatchers.Default) {
                kotlinx.coroutines.flow.combine(s.readState, s.dms) { r, d -> Triple(r, d.unreadTotal, d.lockedCount) }.collect { (r, n, l) ->
                    AndroidPush.clearRead(this@BelfryApp, s, r, n, l)
                }
            }
            scope.launch(Dispatchers.Default) {
                try { registerOpen(s) } catch (e: Exception) { }
            }
        }
        state.onAllOpen = {
            if (!othersRegistered) {
                othersRegistered = true
                scope.launch(Dispatchers.Default) { try { registerOtherAccounts() } catch (e: Exception) { } }
            }
        }
        // the colours of my communities' letters, in the order they were added: the later one gives way
        scope.launch(Dispatchers.Default) {
            state.accounts.collect { v -> sh.belfry.app.ui.panes.CommunityColours.see(this@BelfryApp, v.list.accounts.filter { !it.demo }.map { it.domain to it.community }) }
        }
        state.unreadAccounts = { AndroidPush.unread(this) }
        state.clearUnread = { id -> AndroidPush.clearUnread(this, id) }
        state.beforeSignOut = { s ->
            AndroidPush.unregister(this@BelfryApp, s)
            // what belongs to this account outside its store: decrypted files, recordings, pictures in memory
            try { sh.belfry.app.rec.Recorder.forget(this@BelfryApp, s.accountId) } catch (e: Exception) { }
            sh.belfry.app.data.PrivateFiles.forget(this@BelfryApp, s.accountId)
            sh.belfry.app.ui.kit.ImageBitmapCache.clear()
        }
        // the belfry ended an account here (SPEC 19.85): no push, no opened file, no picture of it; a closed one keeps the rest
        state.onEnded = { a, gone ->
            AndroidPush.forget(this@BelfryApp, a.id, a.slot, closed = !gone)
            scope.launch(Dispatchers.IO) {
                if (gone) try { sh.belfry.app.rec.Recorder.forget(this@BelfryApp, a.id) } catch (e: Exception) { }
                try { sh.belfry.app.data.PrivateFiles.forget(this@BelfryApp, a.id) } catch (e: Exception) { }
            }
            sh.belfry.app.ui.kit.ImageBitmapCache.clear()
        }
        // "Show others when I'm typing" belongs to the device (docs/typing.md §4): every session hears it
        scope.launch { state.sessions.collect { l -> val on = sh.belfry.app.ui.people.TypingSetting.on(this@BelfryApp); l.forEach { it.sendTyping = on }; AndroidPush.openSessions = l } }
        // two accounts in one belfry: its notifications go to the one last in front
        scope.launch(Dispatchers.Default) {
            state.session.collect { s -> if (s != null && openSessions().count { it.community.domain == s.community.domain } > 1) try { registerOpen(s) } catch (e: Exception) { } }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                AndroidPush.foreground = true; state.wake()
                scope.launch {
                    try { sh.belfry.app.update.Updater.resume(this@BelfryApp) } catch (e: Exception) { } // back from the install setting: go on
                    try { sh.belfry.app.update.Updater.check(this@BelfryApp) } catch (e: Exception) { } // a newer version? (at most hourly)
                }
            }
            override fun onStop(owner: LifecycleOwner) {
                AndroidPush.foreground = false
                state.background()
                for (s in state.sessions.value) try { s.flushRead() } catch (e: Exception) { } // what I read goes to my other devices now
            }
        })
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetworks = java.util.concurrent.ConcurrentHashMap.newKeySet<Network>()
            cm.activeNetwork?.let { activeNetworks.add(it) }
            state.setOnline(activeNetworks.isNotEmpty())
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                // On Wi-Fi <-> cellular handoff, onAvailable(new) fires before onLost(old):
                // track active networks so onLost(old) never falsely marks the app offline.
                override fun onAvailable(network: Network) {
                    val switched = activeNetworks.isNotEmpty() && network !in activeNetworks
                    activeNetworks.add(network)
                    state.setOnline(true, networkChanged = switched)
                }
                override fun onLost(network: Network) {
                    activeNetworks.remove(network)
                    if (activeNetworks.isEmpty() && cm.activeNetwork == null) state.setOnline(false)
                }
            })
        } catch (e: Exception) {
            // No connectivity service (or no permission): stay "online" and let the relays find out.
        }
    }
}
