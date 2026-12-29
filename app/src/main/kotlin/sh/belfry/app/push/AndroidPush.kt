package sh.belfry.app.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import sh.belfry.app.BuildConfig
import sh.belfry.app.MainActivity
import sh.belfry.app.R
import sh.belfry.app.data.Secrets
import sh.belfry.core.engine.AccountList
import sh.belfry.core.engine.AccountRecord
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.Slots
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.SavedSession
import sh.belfry.core.engine.Session
import sh.belfry.core.push.Push
import sh.belfry.core.push.PushChannel
import sh.belfry.core.push.PushNote
import sh.belfry.core.push.PushOpen
import kotlin.coroutines.resume

/** This phone's push state, as Me → Notifications shows it. */
enum class PushState(val line: String) {
    /** This build has no Firebase config (google-services.json): no push at all. */
    NOT_IN_BUILD("This build of the app has no notifications."),
    DEMO("The demo sends no notifications."),
    NEEDS_PERMISSION("Notifications are off for this app."),
    REGISTERING("Turning on notifications…"),
    ON("This phone gets notifications."),
    /** The belfry did not take the registration (or no push on it, or offline). */
    FAILED("This phone could not be registered. It tries again next time the app opens."),
}

/**
 * Push on Android (collective-belfry docs/push.md, SPEC 19.19): Firebase Cloud Messaging data-only
 * messages, decrypted here with the device key K and posted by the app. Everything degrades to
 * "off" without Firebase (a build without google-services.json) or without the permission.
 * The device key and the registered token live in the Keystore-encrypted [Secrets].
 */
object AndroidPush {
    const val ACTION_OPEN = "sh.belfry.app.OPEN_NOTIFICATION"
    const val EXTRA_KIND = "kind"
    const val EXTRA_CHANNEL = "channel"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_LINK = "link"
    /** Whose notification it is: an account id (`<pubkey>@<domain>`), SPEC 19.24. */
    const val EXTRA_ACCOUNT = "account"
    // Per account (Slots.key): the first account keeps the names from before accounts.
    private const val S_KEY = Slots.PUSH_KEY
    private const val S_TOKEN = Slots.PUSH_TOKEN
    private const val S_UNREAD = Slots.PUSH_UNREAD
    private val ACCOUNT_ID = Regex("^[0-9a-f]{64}@[a-z0-9.-]{4,253}$")

    /** The app is in the foreground (BelfryApp's lifecycle observer). */
    @Volatile var foreground = false
    /** The open accounts (BelfryApp keeps them): what a session knows drops an unverified sender's e-mail (CH-96). */
    @Volatile var openSessions: List<Session> = emptyList()
    /** Account → how many of its message screens show (Messages, a conversation). */
    private val dmShown = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun dmShown(account: String, on: Boolean) { dmShown.merge(account, if (on) 1 else -1) { a, b -> (a + b).takeIf { it > 0 } } }
    /** The channel on screen, if any (no alert for it): its account AND its id, since every belfry has a `general`. */
    private val activeChannel = java.util.concurrent.atomic.AtomicReference<Pair<String, String>?>(null)
    fun channelShown(account: String, group: String) = activeChannel.set(account to group)
    fun channelGone(account: String, group: String) { activeChannel.updateAndGet { if (it == account to group) null else it } }

    private val states = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<PushState>>()
    private fun held(account: String) = states.getOrPut(account) { MutableStateFlow(PushState.NEEDS_PERMISSION) }
    /** How this account's notifications stand (each belfry takes the registration on its own). */
    fun stateOf(session: Session): StateFlow<PushState> = held(session.accountId)

    /** Is Firebase configured in this build and started? */
    fun available(context: Context): Boolean =
        BuildConfig.PUSH && try { FirebaseApp.getApps(context).isNotEmpty() } catch (e: Throwable) { false }

    fun permitted(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Android 13+ asks; earlier versions have notifications on by default. */
    val needsRuntimePermission: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** The state for this session without registering (the screen's first look). */
    fun refreshState(context: Context, session: Session) {
        val state = held(session.accountId)
        val now = state.value
        state.value = when {
            session.localOnly -> PushState.DEMO
            !available(context) -> PushState.NOT_IN_BUILD
            !permitted(context) -> PushState.NEEDS_PERMISSION
            now == PushState.ON || now == PushState.FAILED -> now
            else -> PushState.REGISTERING
        }
    }

    /** The device key K, made on first use (base64 of 32 random bytes). */
    private fun deviceKey(secrets: Secrets, slot: String): String =
        secrets.get(Slots.key(S_KEY, slot)) ?: Push.newDeviceKey().also { secrets.set(Slots.key(S_KEY, slot), it) }

    /** The accounts on this device, read from the vault (also before the app's state exists). */
    private fun accounts(secrets: Secrets): AccountList =
        secrets.get(Onboarding.V_ACCOUNTS)?.let(AccountList::fromJsonString)
            ?: secrets.get(Onboarding.V_SESSION)?.let(SavedSession::fromJsonString)?.let(AccountList::migrated)
            ?: AccountList.EMPTY

    /**
     * The accounts that are not open register this device too, each with its own belfry and its
     * own key K (the same FCM token), so their notifications keep coming: once per launch, after
     * the open ones ([open], account ids). One account per belfry ([AccountList.pushOwners]: a belfry keeps one owner
     * per device token), so a second identity in one belfry is skipped.
     */
    suspend fun registerOthers(context: Context, onboarding: Onboarding, open: Set<String>) {
        if (!available(context) || !permitted(context)) return
        val secrets = Secrets(context)
        val owners = try { onboarding.accounts.pushOwners().filter { it.id !in open } } catch (e: Exception) { emptyList() }
        if (owners.isEmpty()) return
        val token = withTimeoutOrNull(20_000) { fcmToken() } ?: return
        for (a in owners) {
            try {
                val key = deviceKey(secrets, a.slot)
                withTimeoutOrNull(20_000) { onboarding.asAccount(a.id) { api, signer -> api.addPushDevice(signer, token, key, deviceName()) } }
                    ?.let { secrets.set(Slots.key(S_TOKEN, a.slot), token) }
            } catch (e: Exception) {
                // offline, or that belfry has no push: next launch
            }
        }
    }

    /** Accounts something came for while another one was open (the switcher's dot). */
    fun unread(context: Context): Set<String> = try {
        val secrets = Secrets(context)
        accounts(secrets).accounts.filter { secrets.has(Slots.key(S_UNREAD, it.slot)) }.map { it.id }.toSet()
    } catch (e: Exception) { emptySet() }

    /** That account was opened: its dot goes, and its notifications. */
    fun clearUnread(context: Context, id: String) {
        try {
            val secrets = Secrets(context)
            val a = accounts(secrets)[id] ?: return
            secrets.remove(Slots.key(S_UNREAD, a.slot))
        } catch (e: Exception) { }
    }

    /**
     * Registers this phone with the belfry (`POST /push/devices` add), on every start once the
     * permission is there, so the belfry keeps the device (it forgets devices silent for 60 days).
     */
    suspend fun register(context: Context, session: Session) {
        ensureChannels(context)
        refreshState(context, session)
        val state = held(session.accountId)
        if (session.localOnly || !available(context) || !permitted(context)) return
        state.value = PushState.REGISTERING
        val secrets = Secrets(context)
        val token = withTimeoutOrNull(20_000) { fcmToken() }
        if (token == null) { state.value = PushState.FAILED; return }
        state.value = try {
            session.registerPush(token, deviceKey(secrets, session.slot), deviceName())
            secrets.set(Slots.key(S_TOKEN, session.slot), token)
            PushState.ON
        } catch (e: ActionException) {
            PushState.FAILED
        } catch (e: Exception) {
            PushState.FAILED
        }
    }

    /**
     * Sign-out of one account, before its session is revoked: its belfry forgets this phone, its
     * key and its notifications go. The FCM token itself is deleted only with the last account
     * (the others use the same one).
     */
    suspend fun unregister(context: Context, session: Session) {
        val secrets = Secrets(context)
        val slot = session.slot
        val token = try { secrets.get(Slots.key(S_TOKEN, slot)) } catch (e: Exception) { null }
        if (token != null && !session.localOnly) try { withTimeoutOrNull(5_000) { session.unregisterPush(token) } } catch (e: Exception) { } // whatever it said: the key and what is shown go
        forget(context, session.accountId, slot)
    }

    /**
     * This phone's side only: the account's push key goes (a push for it opens no more) and its notifications. Also for an
     * account the belfry ended here (SPEC 19.85): CLOSED, it stays an account, and signing in again makes a new key.
     */
    fun forget(context: Context, accountId: String, slot: String, closed: Boolean = false) {
        val secrets = Secrets(context)
        try { for (n in listOf(S_TOKEN, S_KEY, S_UNREAD)) secrets.remove(Slots.key(n, slot)) } catch (e: Exception) { }
        val last = !closed && try { accounts(secrets).accounts.none { it.id != accountId } } catch (e: Exception) { true }
        if (last && available(context)) try { FirebaseMessaging.getInstance().deleteToken() } catch (e: Throwable) { }
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (last) nm?.cancelAll() else nm?.activeNotifications?.forEach { if (it.tag?.startsWith("$slot|") == true) nm.cancel(it.tag, it.id) }
        } catch (e: Exception) { }
        states.remove(accountId)
    }

    /**
     * Read on this or another device (SPEC 19.27): this account's delivered notifications of a
     * channel whose mark has passed them go, and the direct-message one once no conversation is unread.
     * (A notification's post time is never before its event's, so post time <= mark means read.)
     */
    fun clearRead(context: Context, session: Session, read: sh.belfry.core.read.ReadState, dmsUnread: Int, dmsLocked: Int = 0) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val prefix = session.slot + "|"
            val now = session.now()
            for (n in nm.activeNotifications) {
                val tag = n.tag ?: continue
                if (!tag.startsWith(prefix)) continue
                val collapse = tag.removePrefix(prefix)
                val done = if (collapse == "dm") Push.dmsRead(dmsUnread, dmsLocked) else n.postTime / 1000 <= read.readUpTo('c', collapse, now)
                if (done) nm.cancel(tag, n.id)
            }
        } catch (e: Exception) {
            // no notification service: nothing to clear
        }
    }

    private suspend fun fcmToken(): String? = suspendCancellableCoroutine { cont ->
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { t ->
                cont.resume(if (t.isSuccessful) t.result?.takeIf { it.isNotEmpty() } else null)
            }
        } catch (e: Throwable) {
            cont.resume(null)
        }
    }

    private fun deviceName(): String = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.distinct()
        .joinToString(" ").replaceFirstChar { it.uppercase() }.ifEmpty { "Android phone" }

    /** The five channels (the person can turn each off in Android's settings). */
    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        for (c in PushChannel.entries) {
            val importance = if (c == PushChannel.MESSAGES) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH
            nm.createNotificationChannel(NotificationChannel(c.id, c.title, importance))
        }
    }

    /**
     * A data message arrived: decrypt data.b and post it. Each account registered its own key K
     * with its belfry, so the key that opens the payload says whose notification it is (the
     * tap rule of SPEC 19.19 is then applied with that account's belfry). Nothing is shown for a payload no account's
     * key opens, or when signed out. Returns the account it was for when that one is not open (its dot in the list).
     */
    fun show(context: Context, payload: String): String? {
        val secrets = Secrets(context)
        val list = accounts(secrets)
        for (a in list.accounts) {
            if (a.demo) continue
            val key = secrets.get(Slots.key(S_KEY, a.slot)) ?: continue
            val note = Push.open(payload, key) ?: continue
            if (!note.domain.equals(a.domain, ignoreCase = true)) continue
            val session = openSessions.firstOrNull { it.accountId == a.id }
            // my own copy of a DM I just sent (NIP-17), or my messages / active channel are on screen: nothing to tell
            if (session != null && Push.quiet(note, System.currentTimeMillis(), session.lastDmSentMs, foreground && dmShown.containsKey(a.id))) return null
            if (foreground && note.type != "dm" && note.channel != null && activeChannel.get() == (a.id to note.channel)) return null
            // CH-96: never a notification for an unverified sender's e-mail (older belfries still push them)
            session?.let { s -> if (Push.fromUnverified(note, s.world.value, s::messageIdFor)) return null }
            if (session == null) try { secrets.set(Slots.key(S_UNREAD, a.slot), "1") } catch (e: Exception) { }
            post(context, note, Push.target(note, a.domain), a, several = list.accounts.size > 1)
            return if (session != null) null else a.id
        }
        return null
    }

    @SuppressLint("MissingPermission") // checked just below (permitted), and notify catches SecurityException
    private fun post(context: Context, note: PushNote, open: PushOpen, account: AccountRecord, several: Boolean) {
        if (!permitted(context)) return
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_ACCOUNT, account.id)
            when (open) {
                is PushOpen.Channel -> { putExtra(EXTRA_KIND, "channel"); putExtra(EXTRA_CHANNEL, open.channel); open.message?.let { putExtra(EXTRA_MESSAGE, it) } }
                is PushOpen.Thread -> { putExtra(EXTRA_KIND, "thread"); putExtra(EXTRA_CHANNEL, open.channel); putExtra(EXTRA_MESSAGE, open.root) }
                is PushOpen.Todo -> { putExtra(EXTRA_KIND, "todo"); putExtra(EXTRA_CHANNEL, open.channel); putExtra(EXTRA_MESSAGE, open.task) }
                is PushOpen.Expense -> { putExtra(EXTRA_KIND, "expense"); putExtra(EXTRA_CHANNEL, open.channel); putExtra(EXTRA_MESSAGE, open.id) }
                is PushOpen.Event -> { putExtra(EXTRA_KIND, "event"); putExtra(EXTRA_LINK, open.link) }
                PushOpen.Dms -> putExtra(EXTRA_KIND, "dms")
                PushOpen.Home -> putExtra(EXTRA_KIND, "home")
            }
        }
        // one notification per conversation of an account (tag = its slot + dm or the group id), the newest on top
        val tag = account.slot + "|" + note.collapse
        val requestCode = (account.id + note.collapse + (note.event ?: "")).hashCode()
        val pi = PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // an address of this belfry in the text reads as its generic word, never the address (SPEC 19.44 plain)
        val body = sh.belfry.core.model.NoKeys.line(sh.belfry.core.model.References.plain(note.body, account.domain, npub = null) { null }) { null }
        // Stack unread lines per conversation tag so a new message doesn't erase earlier unread previews
        val priorLines = try {
            val nm = context.getSystemService(NotificationManager::class.java)
            val prev = nm?.activeNotifications?.firstOrNull { it.tag == tag && it.id == 1 }?.notification?.extras
            val lines = prev?.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }
            if (!lines.isNullOrEmpty()) lines else prev?.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()?.let { listOf(it) } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        val stacked = (priorLines + body).filter { it.isNotBlank() }.takeLast(5)
        val style: NotificationCompat.Style = if (stacked.size > 1) {
            NotificationCompat.InboxStyle().also { s -> stacked.forEach { s.addLine(it) } }
        } else {
            NotificationCompat.BigTextStyle().bigText(body)
        }
        val b = NotificationCompat.Builder(context, note.androidChannel.id)
            .setSmallIcon(R.drawable.ic_stat_belfry)
            .setContentTitle(note.title)
            .setContentText(body)
            .setStyle(style)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(if (note.type == "dm") NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_SOCIAL)
            .setGroup(tag)
        // several accounts: say which one (its address, or its community, as this device knows them)
        if (several) b.setSubText(account.address.ifEmpty { account.community.ifEmpty { account.domain } })
        try {
            NotificationManagerCompat.from(context).notify(tag, 1, b.build())
        } catch (e: SecurityException) {
            // the permission was taken back meanwhile
        }
    }

    /** The account a tapped notification belongs to (checked as an id), or null (an older notification). */
    fun accountOf(intent: Intent?): String? =
        if (intent?.action == ACTION_OPEN) intent.getStringExtra(EXTRA_ACCOUNT)?.takeIf { ACCOUNT_ID.matches(it) } else null

    /** Reads what a tap on our own notification asks to open (fixed names; ids checked). */
    fun openOf(intent: Intent?): PushOpen? {
        if (intent?.action != ACTION_OPEN) return null
        return when (intent.getStringExtra(EXTRA_KIND)) {
            "channel" -> {
                val ch = intent.getStringExtra(EXTRA_CHANNEL)?.takeIf { Regex("^[A-Za-z0-9_.-]{1,64}$").matches(it) } ?: return PushOpen.Home
                val m = intent.getStringExtra(EXTRA_MESSAGE)?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) }
                PushOpen.Channel(ch, m)
            }
            "thread" -> {
                val ch = intent.getStringExtra(EXTRA_CHANNEL)?.takeIf { Regex("^[A-Za-z0-9_.-]{1,64}$").matches(it) } ?: return PushOpen.Home
                val root = intent.getStringExtra(EXTRA_MESSAGE)?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) } ?: return PushOpen.Channel(ch, null)
                PushOpen.Thread(ch, root)
            }
            "todo", "expense" -> {
                val ch = intent.getStringExtra(EXTRA_CHANNEL)?.takeIf { Regex("^[A-Za-z0-9_.-]{1,64}$").matches(it) } ?: return PushOpen.Home
                val task = intent.getStringExtra(EXTRA_MESSAGE)?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) } ?: return PushOpen.Channel(ch, null)
                if (intent.getStringExtra(EXTRA_KIND) == "expense") PushOpen.Expense(ch, task) else PushOpen.Todo(ch, task)
            }
            "event" -> intent.getStringExtra(EXTRA_LINK)?.takeIf(sh.belfry.core.model.EventLinks::isLink)?.let { PushOpen.Event(it) } ?: PushOpen.Home
            "dms" -> PushOpen.Dms
            else -> PushOpen.Home
        }
    }
}
