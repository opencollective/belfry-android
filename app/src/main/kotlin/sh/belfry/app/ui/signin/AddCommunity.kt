package sh.belfry.app.ui.signin

import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import sh.belfry.app.AppState
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.OnboardingException
import sh.belfry.core.net.Community
import sh.belfry.core.net.InviteScan
import sh.belfry.core.net.LoginLink
import sh.belfry.core.net.MemberAddress

/** The words of the two steps (the web's hand-over, 29 Dec 2026; "this device" for its "this browser"). */
object AddText {
    const val HERO = "Connect to the internet of sovereign communities"
    const val WHICH = "Which community?"
    const val FIELD = "Address or invitation link"
    const val EXAMPLE = "yourcommunity.org"
    const val SCAN = "Scan a QR code"
    const val NO_CAMERA = "The camera isn’t available. Type the address instead."
    const val UNREAD = "This can’t be read as an address. Type one like yourcommunity.org, or paste the whole invitation link."
    const val NOBODY = "No community answers at this address."
    const val NOBODY_MAIL = "No community answers at this e-mail address."
    const val SPELLING = "Check the spelling, or ask a member for an invitation link."
    const val NOT_MAIL = "Type your community’s address instead, or ask a member for an invitation link."
    const val OFFLINE = "You’re offline. Try again when you’re connected."
    const val AGAIN = "Try again"
    const val USERNAME = "Your username"
    const val NO_ACCOUNT = "I don’t have an account yet"
    fun bad(domain: String) = "A username has letters, digits, dots, dashes, like sam. It stands before @$domain."
}

/** A community that was chosen, with the username typed before its address. */
class ChosenCommunity(val community: Community, val username: String = "")

/** What stands in the field: a community's address, or somebody's in it. Null: neither. */
internal fun addressIn(text: String): Pair<String, String>? {
    val t = text.trim()
    MemberAddress.parse(t)?.let { a -> return a.domain to t.lowercase().substringBefore('@') }
    return Community.cleanDomain(t).takeIf(Community::isDomain)?.let { it to "" }
}

/**
 * A community in two steps, the first one as every other (UI-122): which one, by its address, an invitation link or its QR code;
 * then who one is there. The code is asked for when the username is given, and its screen follows ([AppState.pendingCode]).
 */
@Composable
fun AddCommunity(state: AppState, first: Boolean, start: ChosenCommunity? = null, onBack: (() -> Unit)? = null, onApply: (Community) -> Unit) {
    val context = LocalContext.current
    val pending by state.pendingCode.collectAsState()
    val finishing by state.finishing.collectAsState()
    var chosen by remember { mutableStateOf(start) }
    var hint by rememberSaveable { mutableStateOf<String?>(null) }
    var typed by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<ChosenCommunity?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    // Continue is there for a community that has answered, nothing else (Xavier, 29 Dec 2026): asked as one types
    var again by remember { mutableIntStateOf(0) }
    var wants by remember { mutableStateOf(false) } // Go before the answer isn't lost: on once it is found
    var long by remember { mutableStateOf(false) } // still asked, longer than usual
    val isLink = remember(typed) { knownLink(typed) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    val message by state.message.collectAsState()

    suspend fun find(text: String): ChosenCommunity? {
        val (domain, name) = addressIn(text) ?: run { said = AddText.UNREAD; return null }
        return try {
            ChosenCommunity(state.discover(domain), name)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: OnboardingException) {
            said = if (!state.online) AddText.OFFLINE else if (name.isNotEmpty()) AddText.NOBODY_MAIL else AddText.NOBODY
            null
        } catch (e: Exception) { said = if (state.online) AddText.NOBODY else AddText.OFFLINE; null }
    }
    // the community's own QR code, and "Sign in instead" from guest mode: as if its address had been typed
    val home by state.homeLink.collectAsState()
    LaunchedEffect(home) {
        val d = home ?: return@LaunchedEffect
        state.takeHomeLink(); typed = d; find(d)?.let { chosen = it }
    }
    LaunchedEffect(Unit) {
        state.takePrefill()?.let { p -> hint = p.hint; if (p.address.isNotEmpty()) { typed = p.address; find(p.address)?.let { chosen = it } } }
    }
    LaunchedEffect(typed, again) {
        found = null; said = null; long = false
        val now = wants
        if (typed.isBlank() || isLink) { wants = false; return@LaunchedEffect }
        // what is wrong is said only when one stops typing, or asked for it
        val rest = launch { if (!now) delay(1500) }
        if (addressIn(typed) == null) { rest.join(); wants = false; said = AddText.UNREAD; return@LaunchedEffect }
        val slow = launch { delay(500); long = true }
        if (!now) delay(150)
        repeat(3) { n ->
            if (n > 0) delay(3000) // (a line that fell away for a moment)
            val c = find(typed)
            val wrong = said
            said = null; slow.cancel(); long = false
            if (c != null) { rest.cancel(); if (wants) { wants = false; chosen = c } else found = c; return@LaunchedEffect }
            rest.join(); wants = false; said = wrong
        }
    }

    if (scanning) {
        sh.belfry.app.scan.ScanScreen(
            onInvite = { scanning = false; state.onInviteLink(it) }, onClose = { scanning = false }, onLogin = { scanning = false; state.onLoginLink(it) },
            onCard = { scanning = false; state.onCardLink(it) }, onHome = { scanning = false; typed = it; state.onHomeLink(it) },
        )
        return
    }
    val waiting = pending
    if (waiting != null) { CodeScreen(state, waiting); return }
    if (finishing) {
        SignedOutPage { Row(verticalAlignment = Alignment.CenterVertically) { Spinner(); Spacer(Modifier.width(10.dp)); Text("Signing you in…", fontSize = 15.sp, color = Belfry.colors.text) } }
        return
    }
    val who = chosen
    if (who != null) {
        val leave = { state.clearMessage(); if (who === start && onBack != null) onBack() else chosen = null }
        BackHandler { leave() }
        UserNameStep(who.community, who.username, message, hint, onBack = leave, onNone = { onApply(who.community) }, onBrowser = { openInBrowser(context, state.beginSignIn(who.community)) }) { user ->
            state.requestCode("$user@${who.community.domain}")
        }
        return
    }
    if (onBack != null) BackHandler { onBack() }
    val trouble by state.vaultTrouble.collectAsState()
    FindStep(
        typed, { typed = it.take(400); wants = false; state.clearMessage() }, found?.community, said ?: message, first,
        may = found != null || isLink, looking = long, onContinue = { if (isLink) { if (!openTypedLink(state, typed)) said = AddText.UNREAD } else found?.let { chosen = it } },
        onAsk = { wants = true; again++ }, onScan = { scanning = true }, onBack = onBack, why = SignInText.vault(trouble), onDemo = if (first) ({ state.demo() }) else null,
    )
}

/**
 * Step 1: which community. [may]: one answered at the address, so Continue goes on; before that Go on the keyboard asks at once
 * ([onAsk]). Few words (Xavier, 29 Dec 2026): the title, the globe, the field with the code's icon in it, Continue.
 */
@Composable
fun FindStep(
    typed: String, onTyped: (String) -> Unit, found: Community?, said: String?, first: Boolean,
    may: Boolean, looking: Boolean, onContinue: suspend () -> Unit, onAsk: () -> Unit, onScan: () -> Unit, onBack: (() -> Unit)? = null, why: String? = null, onDemo: (suspend () -> Unit)? = null,
) {
    val c = Belfry.colors
    val busy = rememberBusy()
    SignedOutPage {
        if (onBack != null) Box(Modifier.padding(bottom = 12.dp).testTag("signin-back")) { BackButton(onBack) }
        if (why != null) Text(why, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.padding(bottom = 20.dp).testTag("vault-trouble"))
        Text(if (first) AddText.HERO else AddText.WHICH, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = c.text, textAlign = if (first) TextAlign.Center else TextAlign.Start, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        if (first) {
            Globe(Modifier.fillMaxWidth(0.86f).align(Alignment.CenterHorizontally).testTag("globe"))
            Spacer(Modifier.height(20.dp))
        }
        BelfryTextField(
            typed, onTyped, Modifier.fillMaxWidth().testTag("find-address").semantics { contentDescription = AddText.FIELD }, placeholder = AddText.EXAMPLE,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (may) busy.run(block = onContinue) else onAsk() }),
            trailing = { Icon(BelfryIcons.Qr, contentDescription = AddText.SCAN, tint = c.text, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onScan).padding(6.dp).size(24.dp).testTag("signin-scan")) },
        )
        Spacer(Modifier.height(12.dp))
        BusyButton(if (looking) "Looking…" else "Continue", onClick = onContinue, modifier = Modifier.fillMaxWidth().testTag("find-continue"), busy = busy, enabled = may)
        Spacer(Modifier.height(12.dp))
        if (said != null) {
            Text(said, fontSize = 15.sp, color = c.danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("find-said"))
            (if (said == AddText.NOBODY) AddText.SPELLING else if (said == AddText.NOBODY_MAIL) AddText.NOT_MAIL else null)?.let { Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp)) }
            if (said in setOf(AddText.NOBODY, AddText.NOBODY_MAIL, AddText.OFFLINE)) BusyButton(AddText.AGAIN, onClick = { onAsk() }, kind = ButtonKind.Ghost, small = true, modifier = Modifier.padding(top = 10.dp).testTag("find-again"))
        } else if (found != null) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).clickable(role = Role.Button) { busy.run(block = onContinue) }.padding(12.dp).testTag("find-found"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FoundMark(found, 36)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(found.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(found.shownDomain, fontSize = 13.sp, color = c.muted)
            }
            Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
        }
        if (onDemo != null) BusyButton("Try the demo", onClick = onDemo, kind = ButtonKind.Ghost, small = true, modifier = Modifier.padding(top = 20.dp).align(Alignment.CenterHorizontally).testTag("find-demo"))
    }
}

/** Step 2: who one is there. */
@Composable
fun UserNameStep(
    community: Community, name: String, error: String? = null, hint: String? = null, onBack: () -> Unit, onNone: () -> Unit, onBrowser: () -> Unit = {},
    onGo: suspend (String) -> Unit,
) {
    val c = Belfry.colors
    val domain = community.shownDomain
    var typed by rememberSaveable { mutableStateOf(name) }
    var said by remember { mutableStateOf<String?>(null) }
    var browser by remember { mutableStateOf(false) }
    val busy = rememberBusy()
    val go: suspend () -> Unit = {
        // (the whole address there is fine too)
        val user = typed.trim().lowercase().removeSuffix("@$domain").removeSuffix("@${community.domain}")
        said = null
        if (!USERNAME.matches(user)) said = if (typed.isBlank()) "Type your username there." else AddText.bad(domain)
        else try { onGo(user) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: OnboardingException) { said = e.message; browser = e.code == "browser" }
        catch (e: Exception) { said = "Not signed in. Try again." }
    }
    SignedOutPage {
        Box(Modifier.padding(bottom = 12.dp).testTag("who-back")) { BackButton(onBack) }
        FoundMark(community, 64)
        Spacer(Modifier.height(16.dp))
        Text(community.name, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.testTag("who-community"))
        Text(domain, fontSize = 14.sp, color = c.muted)
        if (hint != null) Text(hint, fontSize = 15.sp, color = c.text, modifier = Modifier.padding(top = 10.dp).testTag("signin-hint"))
        Spacer(Modifier.height(22.dp))
        BelfryTextField(
            typed, { typed = it.take(120); said = null; browser = false }, Modifier.fillMaxWidth().testTag("who-username"), label = AddText.USERNAME, error = said ?: error,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { busy.run(block = go) }),
            trailing = if ('@' in typed) null else ({ Text("@$domain", fontSize = 15.sp, color = c.muted, maxLines = 1) }), autoFocus = true,
        )
        Spacer(Modifier.height(20.dp))
        if (browser) BusyButton("Sign in with the browser", onClick = { onBrowser() }, modifier = Modifier.fillMaxWidth().testTag("who-browser"))
        else BusyButton("Continue", onClick = go, modifier = Modifier.fillMaxWidth().testTag("who-continue"), busy = busy)
        Text(
            AddText.NO_ACCOUNT, fontSize = 16.sp, color = c.text, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).align(Alignment.CenterHorizontally).clickable(role = Role.Button, onClick = onNone).padding(12.dp).testTag("who-none"),
        )
    }
}

private val USERNAME = Regex("[a-z0-9._-]{1,64}")

/** Community C's logo, else its first letter on its own colour. */
@Composable
internal fun FoundMark(c: Community, size: Int) {
    val logo = c.brandLogo?.takeIf { it.startsWith("https://") }
    val shape = RoundedCornerShape((size / 5).dp)
    if (logo != null && LocalNetworkImages.current) { AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size.dp).clip(shape)); return }
    Box(Modifier.size(size.dp).clip(shape).background(sh.belfry.app.ui.panes.CommunityLetter.colour(c.domain)), contentAlignment = Alignment.Center) {
        Text(c.name.trim().take(1).uppercase(), fontSize = (size * 0.45f).sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFF1A231D))
    }
}

/** An invitation, a login or a card link; "https://yourcommunity.org" is an address. */
internal fun knownLink(text: String): Boolean = text.trim().let { it.startsWith("https://") && (InviteScan.read(it) != null || LoginLink.parse(it) != null || InviteScan.card(it) != null) }

/** A link typed or pasted in the address field: an invitation, a login or a card link goes where a scanned one goes. */
private fun openTypedLink(state: AppState, text: String): Boolean {
    val t = text.trim()
    if (!t.startsWith("https://")) return false
    InviteScan.read(t)?.let { state.onInviteLink(it); return true }
    LoginLink.parse(t)?.let { state.onLoginLink(it); return true }
    InviteScan.card(t)?.let { state.onCardLink(it); return true }
    return false
}
