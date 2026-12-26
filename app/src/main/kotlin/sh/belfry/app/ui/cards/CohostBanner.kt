package sh.belfry.app.ui.cards

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.CohostText

/** Ignore hides an invitation on this device only (nothing is sent): kept per invitation id. */
object CohostIgnored {
    private const val PREFS = "cohost"
    private const val PREFIX = "ignored:"
    private val ids = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    @Volatile private var loadedFor: Context? = null

    /** The ids ignored here: one state for the banner, the Calendar's line and the list (events/cohost-list-open). */
    fun ids(c: Context): kotlinx.coroutines.flow.StateFlow<Set<String>> {
        val app = c.applicationContext
        if (loadedFor !== app) synchronized(this) {
            if (loadedFor !== app) {
                ids.value = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.keys.filter { it.startsWith(PREFIX) }.map { it.removePrefix(PREFIX) }.toSet()
                loadedFor = app
            }
        }
        return ids
    }
    fun has(c: Context, id: String): Boolean = id in ids(c).value
    fun add(c: Context, id: String) {
        ids(c)
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREFIX + id, true).apply()
        ids.value = ids.value + id
    }

    @Composable
    fun current(): Set<String> {
        val context = LocalContext.current
        return remember(context) { ids(context) }.collectAsState().value
    }
}

/**
 * The invitee's side of an invitation to co-host (docs/checkin.md "Inviting a member to co-host"; Events canvas
 * events/cohost-banner, -accepted): "<name> invited you to co-host this event" with Accept · Decline · Ignore under the event's
 * when and where. Accept and Decline go to the belfry (the buttons lock while it works); Ignore only hides it here. After
 * Accept: "You're a co-host".
 */
@Composable
fun CohostBanner(e: CalEvent, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val context = LocalContext.current
    val online = LocalStatus.current.online
    val c = Belfry.colors
    val remote by session.events.remote.collectAsState()
    val answered by session.events.answeredCohost.collectAsState()
    val listed by session.events.cohostInvites.collectAsState()
    // the invitation is in the belfry's `me`: asked once here (an event this device holds is not read from the belfry otherwise)
    LaunchedEffect(e.d, online) { if (!e.remote && !session.localOnly) try { session.events.fetch(e.link) } catch (x: Exception) { } }
    if (answered[e.d] == "accepted") {
        Row(modifier.fillMaxWidth().testTag("cohost-accepted"), verticalAlignment = Alignment.CenterVertically) {
            Icon(BelfryIcons.Check, contentDescription = null, tint = c.text, modifier = Modifier.size(20.dp))
            Text(CohostText.ACCEPTED, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(start = 8.dp))
        }
        return
    }
    val invite = remember(remote, answered, listed, e.d) { session.events.cohostInvite(e) } ?: return
    if (invite.id in CohostIgnored.current()) return
    var error by remember(invite.id) { mutableStateOf<String?>(null) }
    val accepting = rememberBusy()
    val declining = rememberBusy()
    val working = accepting.busy || declining.busy
    Column(
        modifier.fillMaxWidth().border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(14.dp).testTag("cohost-banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(CohostText.banner(invite.byName), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Text(CohostText.WHAT, fontSize = 14.sp, color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BusyButton(CohostText.ACCEPT, onClick = { error = null; session.events.answerCohost(e, true) }, small = true, busy = accepting,
                enabled = !working, onError = { error = it.message ?: CohostText.FAILED }, modifier = Modifier.testTag("cohost-accept"))
            BusyButton(CohostText.DECLINE, onClick = { error = null; session.events.answerCohost(e, false) }, kind = ButtonKind.Ghost, small = true,
                busy = declining, enabled = !working, onError = { error = it.message ?: CohostText.FAILED }, modifier = Modifier.testTag("cohost-decline"))
            TextButton(onClick = { CohostIgnored.add(context, invite.id) }, enabled = !working, modifier = Modifier.testTag("cohost-ignore")) {
                Text(CohostText.IGNORE, color = c.muted)
            }
        }
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.testTag("cohost-error")) }
    }
}
