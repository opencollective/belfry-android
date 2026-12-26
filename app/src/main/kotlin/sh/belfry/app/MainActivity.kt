package sh.belfry.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.launch
import sh.belfry.app.push.AndroidPush
import sh.belfry.app.ui.AppRoot
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.net.EventLink
import sh.belfry.core.net.InviteLink
import sh.belfry.core.net.SignIn

class MainActivity : ComponentActivity() {
    private val state: AppState get() = (application as BelfryApp).state

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        if (Measure.on) Measure.take(intent, state) { f -> kotlinx.coroutines.MainScope().launch { f() } }
        state.boot()
        setContent {
            BelfryTheme { AppRoot(state) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /**
     * Two kinds of links open the app. Only fixed, named values are read from them and none of
     * their text is ever shown: the sign-in answer (`code`, `state`, `error`) and a guest link
     * (its domain and token, checked by [InviteLink.parse]), an event's address (its domain and
     * link, checked by [EventLink.parse]), a printed card's address (its domain and id, [sh.belfry.core.model.CardLink.parse]), a profile link (its domain and
     * username, [sh.belfry.core.model.ProfileLink.parse]).
     */
    private fun handle(intent: Intent?) {
        AndroidPush.openOf(intent)?.let { state.onPushOpen(it, AndroidPush.accountOf(intent)); return }
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme == SignIn.REDIRECT_SCHEME && uri.host == SignIn.REDIRECT_HOST) {
            val q = { name: String -> try { uri.getQueryParameter(name) } catch (e: Exception) { null } }
            state.onConnectCallback(q("code"), q("state"), q("error"))
        } else if (uri.scheme == "https") {
            val url = uri.toString()
            InviteLink.parse(url)?.let { state.onInviteLink(it) }
                ?: sh.belfry.core.net.LoginLink.parse(url)?.let { state.onLoginLink(it) }
                ?: EventLink.parse(url)?.let { state.onEventLink(it) }
                // a printed card (SPEC 19.72): only its domain and its 6-character id are read
                ?: sh.belfry.core.model.CardLink.parse(url)?.let { state.onCardLink(it) }
                // a profile link (UI-68): only its domain and username are read
                ?: sh.belfry.core.model.ProfileLink.parse(url)?.let { state.onProfileLink(it) }
                // a belfry's homepage QR code (https://chat.<domain>/start): only its domain is read, looked up as if typed
                ?: sh.belfry.core.net.InviteScan.home(url)?.let { state.onHomeLink(it) }
        }
    }
}
