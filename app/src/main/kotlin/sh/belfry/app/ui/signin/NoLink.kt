package sh.belfry.app.ui.signin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import sh.belfry.app.AppState
import sh.belfry.app.ui.kit.*
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.ApplyForm
import sh.belfry.core.net.Community
import sh.belfry.core.net.PublicAgreement

/** Where the signed-out flow is (round 6 no-link boards): find a belfry, its Welcome, log in, apply, sent. */
sealed interface NoLinkStep {
    data object Find : NoLinkStep
    data class Who(val c: Community) : NoLinkStep
    data class Apply(val c: Community) : NoLinkStep
    data class Sent(val c: Community) : NoLinkStep
    /** The older way, for a belfry without the new calls (409 unsupported, 404). */
    data class OldApply(val c: Community) : NoLinkStep
    /** A request waiting at this belfry, shown again on open. */
    data class Pending(val c: Community) : NoLinkStep
    /** Opened from the address of an event that is for members (SPEC 19.71). */
    data class MembersOnly(val c: Community) : NoLinkStep
    /** From that screen: the e-mail log-in or the application at once; back returns to it. */
    data class EventWayIn(val c: Community, val apply: Boolean) : NoLinkStep
}

/**
 * Signed out: a community in two steps ([AddCommunity]); no account there yet: applying (`POST /apply`, no account; the answer comes
 * by e-mail). An event's address, a printed card and a request that waits have their own screens first.
 */
@Composable
fun SignedOutFlow(state: AppState) {
    val pending by state.pendingCode.collectAsState()
    val finishing by state.finishing.collectAsState()
    var step by remember { mutableStateOf<NoLinkStep>(NoLinkStep.Find) }
    // a request waiting at a belfry: its pending screen again (only the domain was kept)
    LaunchedEffect(Unit) {
        val d = state.pendingApplication() ?: return@LaunchedEffect
        val c = try { state.discover(d) } catch (e: Exception) { null } ?: return@LaunchedEffect
        if (step == NoLinkStep.Find) step = NoLinkStep.Pending(c)
    }
    // an event's address opened signed out (SPEC 19.71): asked once whether it is for members; until
    // the belfry answered, "Opening the event…" in place of the first screen
    val eventLink by state.eventLink.collectAsState()
    var asking by remember { mutableStateOf(state.eventLink.value != null) }
    LaunchedEffect(eventLink) {
        val link = eventLink
        if (link == null) { asking = false; return@LaunchedEffect }
        if (step != NoLinkStep.Find && step !is NoLinkStep.Pending) { asking = false; return@LaunchedEffect }
        asking = true
        val c = try { state.membersOnlyEvent(link) } finally { asking = false }
        if (c != null && (step == NoLinkStep.Find || step is NoLinkStep.Pending)) step = NoLinkStep.MembersOnly(c)
    }
    // a printed card's address (SPEC 19.72, 19.73): its screen, with no account
    val card by state.card.collectAsState()
    card?.let { sh.belfry.app.ui.printed.VisitorCard(state, it); return }
    // a code on its way, a sign-in finishing, "Sign in instead" from guest mode: the two steps, wherever this was
    val prefilled = remember { state.hasPrefill() }
    val shown = if ((pending != null || finishing || prefilled) && step !is NoLinkStep.Who) NoLinkStep.Find else step
    if (asking && step == NoLinkStep.Find) { OpeningEvent(); return }
    when (val s = shown) {
        is NoLinkStep.MembersOnly -> {
            // nothing is under this screen: back leaves the event and shows the first screen
            BackHandler { state.forgetEventLink(); step = NoLinkStep.Find }
            MembersOnlyScreen(s.c.name, onSignIn = { step = NoLinkStep.EventWayIn(s.c, apply = false) }, onApply = { step = NoLinkStep.EventWayIn(s.c, apply = true) })
        }
        // the event's address stays kept (AppState.eventLink): the event opens once signed in to its belfry
        is NoLinkStep.EventWayIn -> MemberWayIn(state, s.c, s.apply, onBack = { step = NoLinkStep.MembersOnly(s.c) })
        NoLinkStep.Find -> AddCommunity(state, first = true) { step = NoLinkStep.Apply(it) }
        is NoLinkStep.Who -> androidx.compose.runtime.key(s.c.domain) { AddCommunity(state, first = true, start = ChosenCommunity(s.c), onBack = { step = NoLinkStep.Find }) { step = NoLinkStep.Apply(it) } }
        is NoLinkStep.Pending -> WayInFlow(
            s.c, WayInStart.PENDING, remember(s.c.domain) { state.wayIn(s.c) },
            charter = { state.publicCharter(s.c) },
            onSigned = { signed -> state.finishWayIn(s.c, signed) },
            onOlder = { step = NoLinkStep.Who(s.c) },
            onSignInInstead = { step = NoLinkStep.Who(s.c) },
            onPending = { on -> state.setPendingApplication(if (on) s.c.domain else null) },
            onBack = { step = NoLinkStep.Who(s.c) },
        )
        is NoLinkStep.Apply -> WayInFlow(
            s.c, WayInStart.APPLY, remember(s.c.domain) { state.wayIn(s.c) },
            charter = { state.publicCharter(s.c) },
            onSigned = { signed -> state.finishWayIn(s.c, signed) },
            onOlder = { step = NoLinkStep.OldApply(s.c) },
            onSignInInstead = { step = NoLinkStep.Who(s.c) },
            onPending = { on -> state.setPendingApplication(if (on) s.c.domain else null) },
            onBack = { step = NoLinkStep.Who(s.c) },
        )
        is NoLinkStep.OldApply -> {
            BackHandler { step = NoLinkStep.Who(s.c) }
            ApplyFlow(s.c, charter = { state.publicCharter(s.c) }, apply = { e, w, a -> state.applyToJoin(s.c, e, w, a) },
                onBack = { step = NoLinkStep.Who(s.c) }, onLogIn = { step = NoLinkStep.Who(s.c) }, onSent = { step = NoLinkStep.Sent(s.c) })
        }
        is NoLinkStep.Sent -> {
            BackHandler { step = NoLinkStep.Who(s.c) }
            SentContent(onDone = { step = NoLinkStep.Who(s.c) })
        }
    }
}

/** The apply form for community C with its charter: the no-link flow, and About → the belfry of Belfry. */
@Composable
fun ApplyFlow(
    c: Community,
    charter: suspend () -> List<PublicAgreement>,
    apply: suspend (email: String, why: String, agreed: List<String>) -> Unit,
    onBack: () -> Unit, onLogIn: () -> Unit, onSent: () -> Unit,
) {
    var agreements by remember(c.domain) { mutableStateOf<List<PublicAgreement>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var email by rememberSaveable { mutableStateOf("") }
    var why by rememberSaveable { mutableStateOf("") }
    var ticked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        loadError = null
        try { agreements = charter().sortedBy { it.order ?: Int.MAX_VALUE } } catch (e: CancellationException) { throw e } catch (e: Exception) {
            loadError = (e as? ApiException)?.takeIf { it.code != "network" }?.message ?: ApplyForm.NETWORK
        }
    }
    LaunchedEffect(c.domain) { if (agreements == null) load() }
    ApplyContent(
        email, { email = it.take(200); error = null }, why, { why = it.take(4000); error = null },
        agreements, ticked, { id -> ticked = if (id in ticked) ticked - id else ticked + id }, error ?: loadError,
        onRetry = if (loadError != null) ({ load() }) else null,
        onSend = {
            error = null
            val list = agreements ?: return@ApplyContent
            if (email.isBlank() || why.isBlank()) { error = ApplyForm.MISSING; return@ApplyContent }
            try { apply(email, why, list.map { it.id }); onSent() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = (e as? ApiException)?.message ?: ApplyForm.OTHER
            }
        },
        onBack = onBack, onLogIn = onLogIn,
    )
}

/** onboarding/apply-form: e-mail, why, the charter in round ticks; the button counts the ticks until all are. */
@Composable
fun ApplyContent(
    email: String, onEmail: (String) -> Unit, why: String, onWhy: (String) -> Unit,
    agreements: List<PublicAgreement>?, ticked: List<String>, onTick: (String) -> Unit,
    error: String?, onRetry: (suspend () -> Unit)?, onSend: suspend () -> Unit, onBack: (() -> Unit)?, onLogIn: () -> Unit,
    /** Logged in already (the "Almost in" screen): its own heading and line, the e-mail the belfry knows locked, its own buttons under the form. */
    heading: String = "Apply to join",
    intro: String? = null,
    emailLocked: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
) {
    val c = Belfry.colors
    SignedOutPage {
        if (onBack != null) Box(Modifier.padding(bottom = 12.dp)) { BackButton(onBack) }
        Text(heading, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = c.text)
        if (intro != null) { Spacer(Modifier.height(8.dp)); Text(intro, fontSize = 16.sp, lineHeight = 22.sp, color = c.muted) }
        Spacer(Modifier.height(20.dp))
        BelfryTextField(email, onEmail, Modifier.fillMaxWidth().testTag("apply-email"), label = "Your e-mail", placeholder = "you@example.org", enabled = !emailLocked,
            trailing = if (emailLocked) ({ Icon(BelfryIcons.Lock, contentDescription = "Your account’s e-mail", tint = c.muted, modifier = Modifier.size(18.dp)) }) else null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email))
        Spacer(Modifier.height(14.dp))
        BelfryTextField(why, onWhy, Modifier.fillMaxWidth().testTag("apply-why"), label = "Why would you like to join?", singleLine = false, minLines = 3, maxLines = 8)
        Spacer(Modifier.height(18.dp))
        Text("Our charter: tick each agreement", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.muted)
        Spacer(Modifier.height(8.dp))
        when {
            agreements == null && onRetry == null -> Row { Spinner(); Spacer(Modifier.width(10.dp)); Text("Loading the charter…", fontSize = 15.sp, color = c.muted) }
            agreements != null && agreements.isEmpty() -> Text("This belfry has no charter yet.", fontSize = 15.sp, color = c.muted)
            agreements != null -> ActionGroup(Modifier.testTag("apply-charter")) {
                agreements.forEachIndexed { i, a ->
                    if (i > 0) Hairline()
                    val on = a.id in ticked
                    Row(
                        Modifier.fillMaxWidth().semantics { selected = on }.clickable(role = Role.Checkbox) { onTick(a.id) }.padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("apply-tick-$i"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // a round tick: filled with a check when ticked, an outline when not (e-ink: shape, not shade)
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).then(if (on) Modifier.background(c.text) else Modifier.border(2.dp, c.muted, CircleShape)),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(BelfryIcons.Check, contentDescription = "Ticked", tint = c.bg, modifier = Modifier.size(16.dp)) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            AgreementText(a.title, a.about)
                        }
                    }
                }
            }
        }
        if (error != null) {
            Spacer(Modifier.height(12.dp))
            Text(error, fontSize = 15.sp, color = c.danger, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.danger.copy(alpha = 0.1f)).padding(12.dp).testTag("apply-error"))
        }
        if (onRetry != null) { Spacer(Modifier.height(10.dp)); BusyButton("Try again", onClick = onRetry, kind = ButtonKind.Ghost, small = true) }
        Spacer(Modifier.height(20.dp))
        val n = agreements?.size ?: 0
        val all = agreements != null && agreements.all { it.id in ticked }
        BusyButton(
            if (agreements != null && !all) "Tick each agreement (${agreements.count { it.id in ticked }} of $n)" else "Send my request",
            onClick = onSend, modifier = Modifier.fillMaxWidth().testTag("apply-send"),
            enabled = all && email.isNotBlank() && why.isNotBlank(),
        )
        Spacer(Modifier.height(12.dp))
        if (footer != null) footer() else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton(onClick = onLogIn) { Text("I’m a member: log in", fontSize = 16.sp, color = c.text, fontWeight = FontWeight.SemiBold) } }
    }
}

/** onboarding/apply-sent. */
@Composable
fun SentContent(onDone: () -> Unit) {
    val c = Belfry.colors
    SignedOutPage {
        Column(Modifier.fillMaxWidth().padding(top = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(c.text), contentAlignment = Alignment.Center) {
                Icon(BelfryIcons.Check, contentDescription = null, tint = c.bg, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("Thank you", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.testTag("apply-sent"))
            Spacer(Modifier.height(10.dp))
            Text("Your request is in. You get a confirmation by e-mail now, and the answer by e-mail too.", fontSize = 16.sp, lineHeight = 22.sp, color = c.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(28.dp))
            BusyButton("Done", onClick = onDone, kind = ButtonKind.Ghost, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The Belfry shield, as the boards show it above a belfry's name. */
@Composable
internal fun BelfryMark(size: Int = 52) {
    val c = Belfry.colors
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)).background(c.accent), contentAlignment = Alignment.Center) {
        Icon(BelfryIcons.Shield, contentDescription = null, tint = c.onAccent, modifier = Modifier.size((size * 0.55f).dp))
    }
}

/** Signed in, a community's own QR code scanned for one with no account here: while it is looked up, a line; then step 2. */
@Composable
fun ScannedHome(state: sh.belfry.app.AppState, domain: String, c: Community?, onBack: () -> Unit) {
    if (c != null) { AddCommunity(state, first = false, start = ChosenCommunity(c), onBack = onBack) { state.homeWayIn(it, apply = true) }; return }
    BackHandler { onBack() }
    val colors = sh.belfry.app.ui.theme.Belfry.colors
    Box(Modifier.fillMaxSize().background(colors.bg).systemBarsPadding().testTag("home-looking"), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            sh.belfry.app.ui.kit.Spinner()
            Spacer(Modifier.width(10.dp))
            Text("Looking for $domain…", fontSize = 16.sp, color = colors.muted)
        }
    }
}
