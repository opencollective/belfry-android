package sh.belfry.app.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import sh.belfry.app.ui.nav.LocalSession

/**
 * A private conversation (a DM, Notes, a private group) is on screen while ON (MSG-105; the lead, 2026-12-14): the
 * session asks a socket that has been quiet for 10 s whether it lives (25 s elsewhere), so a socket that died silently
 * is found within ~15-20 s and what was written meanwhile arrives.
 */
@Composable
fun PrivateOnScreen(on: Boolean = true) {
    if (!on) return
    val session = LocalSession.current
    DisposableEffect(session) {
        val done = session.privateOnScreen()
        onDispose { done() }
    }
}
