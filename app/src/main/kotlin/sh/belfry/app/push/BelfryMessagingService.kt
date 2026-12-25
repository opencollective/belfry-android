package sh.belfry.app.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import sh.belfry.app.BelfryApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** FCM data-only messages from the push gateway: `data.b` = the encrypted notification. */
class BelfryMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val payload = message.data["b"] ?: return
        val app = application as? BelfryApp
        try {
            // for an account that is not open: its dot in the switcher
            val other = AndroidPush.show(applicationContext, payload)
            if (other != null) app?.accountsChanged()
        } catch (e: Exception) { /* never crash on a push */ }
    }

    /** A new FCM token: register it with the belfry now if signed in (else at the next start). */
    override fun onNewToken(token: String) {
        val app = application as? BelfryApp ?: return
        val open = app.openSessions().ifEmpty { return }
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            for (s in open) try { app.registerOpen(s) } catch (e: Exception) { }
            try { app.registerOtherAccounts() } catch (e: Exception) { }
        }
    }
}
