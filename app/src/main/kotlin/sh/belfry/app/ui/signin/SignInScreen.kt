package sh.belfry.app.ui.signin

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.core.engine.PendingCode
import sh.belfry.core.net.Community
import sh.belfry.core.net.MemberAddress
import sh.belfry.core.net.NativeSignIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.AppState
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.OnboardingException

/** Opens an address in the system browser's Custom Tab (never an embedded web view: SPEC 2). */
fun openInBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    } catch (e: Exception) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e2: Exception) {
            // No browser on this device.
        }
    }
}

/**
 * A page of the belfry's web chat that this app also claims as its own link (`https://chat.<domain>/events/…`): always a browser,
 * never this app again. A Custom Tab in the browser that offers one, else any browser (the selector matches browsers only).
 */
fun openWebPage(context: Context, url: String) {
    val uri = Uri.parse(url)
    val pkg = try { androidx.browser.customtabs.CustomTabsClient.getPackageName(context, null) } catch (e: Exception) { null }
    try {
        if (pkg != null) {
            CustomTabsIntent.Builder().setShowTitle(true).build().apply { intent.setPackage(pkg) }.launchUrl(context, uri)
            return
        }
    } catch (e: Exception) { }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            selector = Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE).setData(Uri.fromParts("https", "", null))
        })
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "No browser on this device.", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/**
 * Signed out. Screen 1: the member's address (`name@domain`); the app finds the belfry at that
 * domain and asks it to mail a 6-digit code. Screen 2 ([CodeScreen]): the code. No browser. The
 * browser sign-in (the belfry's own page) stays as a second way, and is what an older belfry gets.
 */
@Composable
fun SignInScreen(
    state: AppState,
    onBack: (() -> Unit)? = null,
    /** From a belfry's Welcome (onboarding/no-link): its name in the title, `name@<domain>` as the example, a back arrow to the Welcome. */
    community: Community? = null,
    onLeave: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var offerBrowser by remember { mutableStateOf(false) }
    val message by state.message.collectAsState()
    val finishing by state.finishing.collectAsState()
    val pending by state.pendingCode.collectAsState()
    val waiting = pending
    var scanning by rememberSaveable { mutableStateOf(false) }
    // "Sign in instead" from guest mode: the address when it is one of this belfry, else a hint
    var hint by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { state.takePrefill()?.let { p -> if (p.address.isNotEmpty()) address = p.address; hint = p.hint } }
    if (scanning) {
        // a valid invitation goes where a link the app is opened with goes: the guest-join flow
        sh.belfry.app.scan.ScanScreen(onInvite = { scanning = false; state.onInviteLink(it) }, onClose = { scanning = false }, onLogin = { scanning = false; state.onLoginLink(it) }, onCard = { scanning = false; state.onCardLink(it) }, onHome = { scanning = false; state.onHomeLink(it) })
        return
    }
    // reopened while a code was on its way: the address comes back with it
    LaunchedEffect(waiting) { if (waiting != null && address.isBlank()) address = waiting.address }
    if (waiting != null) {
        CodeScreen(state, waiting)
        return
    }
    if (onBack != null) BackHandler(onBack = onBack)
    if (onLeave != null) BackHandler(onBack = onLeave)
    val browser: suspend () -> Unit = {
        error = null
        val typed = MemberAddress.complete(address.trim(), community?.domain)
        val domain = MemberAddress.parse(typed)?.domain ?: Community.cleanDomain(typed).takeIf(Community::isDomain) ?: community?.domain
        if (domain == null) {
            error = "Type your address first, like username@yourcommunity.tld."
        } else {
            try {
                openInBrowser(context, state.beginSignIn(state.discover(domain)))
            } catch (e: OnboardingException) {
                error = e.message
            }
        }
    }
    SignInContent(
        address = address,
        onAddress = { address = it.take(320); error = null; offerBrowser = false; state.clearMessage() },
        error = error ?: message,
        hint = hint,
        finishing = finishing,
        offerBrowser = offerBrowser,
        onContinue = {
            error = null
            // ONB-91: the field takes an invitation link too (the same links the scanner takes)
            if (!openTypedLink(state, address)) try {
                // ONB-103: here the belfry is known, a username alone is enough
                state.requestCode(MemberAddress.complete(address, community?.domain))
            } catch (e: OnboardingException) {
                error = e.message
                offerBrowser = e.code == "browser"
            } catch (e: Exception) {
                error = "Not signed in. Try again."
            }
        },
        onBrowser = browser,
        onDemo = { state.demo() },
        onScan = { scanning = true },
        onBack = onBack ?: onLeave,
        title = community?.let { "Log in to ${it.name}" },
        explain = community?.let { "Type your username or your address in ${it.name}. A 6-digit code goes to your e-mail; no password." },
        placeholder = community?.let { "username" } ?: "username@yourcommunity.tld",
        showDemo = community == null,
    )
}

/** Screen 2 with its state: the digits typed, the 30 s lock of "Send a new code", what went wrong. */
@Composable
private fun CodeScreen(state: AppState, pending: PendingCode) {
    var digits by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var canRetry by remember { mutableStateOf(false) }
    var sends by remember { mutableIntStateOf(0) }
    var wait by remember { mutableIntStateOf(RESEND_SECONDS) }
    val busy = rememberBusy()
    LaunchedEffect(sends) {
        wait = RESEND_SECONDS
        while (wait > 0) { delay(1000); wait = (wait - 1).coerceAtLeast(0) }
    }
    BackHandler { state.cancelCode() }
    val submit: (String) -> Unit = { code ->
        busy.run(onError = { e ->
            val known = e as? OnboardingException
            error = known?.message ?: "Not signed in. Try again."
            // a wrong code: empty boxes; no connection or a slow signer: the same digits can go again
            canRetry = known != null && known.code != "wrong_code" && known.code != "signer_down"
            if (!canRetry) digits = ""
            // the belfry's signer is not answering: the code is spent, a new one can be asked at once
            if (known?.code == "signer_down") wait = 0
        }) {
            error = null; note = null
            state.verifyCode(code)
        }
    }
    // "Link your phone" (canvas onboarding/scan-login): the community, "Log in as …", the line to confirm
    val login by state.loginCommunity.collectAsState()
    CodeContent(
        to = pending.to,
        address = pending.address,
        linked = login?.takeIf { pending.address.lowercase().endsWith("@" + it.domain) },
        digits = digits,
        onDigits = { raw ->
            val d = NativeSignIn.digits(raw)
            if (d != digits && !busy.busy) {
                digits = d; error = null; canRetry = false
                if (d.length == 6) submit(d)
            }
        },
        verifying = busy.busy,
        error = error,
        note = note,
        resendIn = wait,
        onRetry = if (canRetry && digits.length == 6) ({ submit(digits) }) else null,
        onResend = {
            error = null; note = null
            try {
                state.resendCode()
                digits = ""; canRetry = false; sends += 1
                note = "A new code is on its way."
            } catch (e: OnboardingException) {
                error = e.message
            } catch (e: Exception) {
                error = "The code could not be sent. Try again."
            }
        },
        onBack = { state.cancelCode() },
    )
}

private const val RESEND_SECONDS = 30

/** A link typed or pasted in the address field: an invitation, a login or a card link goes where a scanned one goes. */
private fun openTypedLink(state: AppState, text: String): Boolean {
    val t = text.trim()
    if (!t.startsWith("https://")) return false
    sh.belfry.core.net.InviteScan.read(t)?.let { state.onInviteLink(it); return true }
    sh.belfry.core.net.LoginLink.parse(t)?.let { state.onLoginLink(it); return true }
    sh.belfry.core.net.InviteScan.card(t)?.let { state.onCardLink(it); return true }
    return false
}

/** The start screen's and Add an account's words (ONB-91, Xavier's own, 2026-12-14). */
object SignInText {
    /** The first screen's line when the phone's secure storage is why nobody is signed in (the lead, 2026-12-25). */
    const val VAULT_WAITING = "This phone’s secure storage can’t be read right now. Your accounts are still here. Restart your phone, then open Belfry again."
    /** What is gone with it: the local store starts empty, and a new session is a new device (its envelopes are another key's). */
    const val VAULT_REPLACED = "This phone lost the key to its secure storage, so you were signed out. Sign in again. Messages you hadn’t sent yet are gone, and older encrypted messages open only if another of your devices shares them."
    fun vault(t: sh.belfry.core.engine.VaultTrouble): String? = when (t) {
        sh.belfry.core.engine.VaultTrouble.NONE -> null
        sh.belfry.core.engine.VaultTrouble.WAITING -> VAULT_WAITING
        sh.belfry.core.engine.VaultTrouble.REPLACED -> VAULT_REPLACED
    }
    const val LOGO_TITLE = "Open Belfry"
    const val LOGO_SUB = "Connect with your community"
    const val ADD_TITLE = "Add an account"
    const val ADD_TEXT = "Scan the QR code to add your account or enter your address in your community or invitation link. A 6-digit code will be sent to the email associated with your account."
    const val ADD_FIELD = "Address or invitation link"
    const val ADD_BUTTON = "Send me a code"
    const val SCAN = "Scan a QR code"
    const val SCAN_SUB = "Scan a QR code to join a community or connect an existing account"
}

@Composable
fun Logo(sub: String = SignInText.LOGO_SUB) {
    val c = Belfry.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(c.accent), contentAlignment = Alignment.Center) {
            Icon(BelfryIcons.Shield, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(SignInText.LOGO_TITLE, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(sub, fontSize = 13.sp, color = c.muted)
        }
    }
}

/** The page frame of the signed-out screens: scrolls, keeps a readable width on tablets. */
@Composable
fun SignedOutPage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Belfry.colors.bg).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp)) {
            content()
        }
    }
}

@Composable
fun SignInContent(
    address: String,
    onAddress: (String) -> Unit,
    error: String?,
    finishing: Boolean,
    offerBrowser: Boolean,
    onContinue: suspend () -> Unit,
    onBrowser: suspend () -> Unit,
    onDemo: suspend () -> Unit,
    onScan: (() -> Unit)? = null,
    /** Given while adding an account to a device that has one: a back arrow that returns to it. */
    onBack: (() -> Unit)? = null,
    /** A fixed line under the explanation (after "Sign in instead" in guest mode). */
    hint: String? = null,
    title: String? = null,
    explain: String? = null,
    placeholder: String = "username@yourcommunity.tld",
    showDemo: Boolean = true,
    /** Add an account over the app (onboarding/add-account): its field and button words, no logo, no demo. */
    adding: Boolean = onBack != null && title == null,
) {
    val c = Belfry.colors
    val busy = rememberBusy()
    SignedOutPage {
        if (onBack != null) {
            Box(Modifier.padding(bottom = 12.dp).testTag("signin-back")) { sh.belfry.app.ui.kit.BackButton(onBack) }
        }
        if (!adding) {
            Logo()
            Spacer(Modifier.height(40.dp))
        }
        Text(title ?: if (onBack != null) SignInText.ADD_TITLE else "Sign in to your community", fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text(
            explain ?: if (onBack != null) SignInText.ADD_TEXT
            else "Type your address in your community. A 6-digit code goes to your e-mail; no password.",
            fontSize = 15.sp, color = c.muted,
        )
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            Text(hint, fontSize = 15.sp, color = c.text, modifier = Modifier.testTag("signin-hint"))
        }
        Spacer(Modifier.height(24.dp))
        if (finishing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner()
                Spacer(Modifier.width(10.dp))
                Text("Signing you in…", fontSize = 15.sp, color = c.text)
            }
        } else {
            val main = if (offerBrowser) onBrowser else onContinue
            BelfryTextField(
                address, onAddress, Modifier.fillMaxWidth(),
                label = if (adding) SignInText.ADD_FIELD else "Your address", placeholder = placeholder, error = error,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (address.isNotBlank()) busy.run(block = main) }),
            )
            Spacer(Modifier.height(16.dp))
            BusyButton(
                if (offerBrowser) "Sign in with the browser" else if (adding) SignInText.ADD_BUTTON else "Continue",
                onClick = main, modifier = Modifier.fillMaxWidth(), enabled = address.isNotBlank(), busy = busy,
            )
            Spacer(Modifier.height(32.dp))
            ActionGroup {
                if (!offerBrowser) BusyRow("Sign in with the browser instead", onClick = onBrowser, icon = BelfryIcons.Globe, sub = "On your community’s own sign-in page")
                if (onScan != null) ActionRow(SignInText.SCAN, onClick = onScan, icon = BelfryIcons.Qr, sub = SignInText.SCAN_SUB, modifier = Modifier.testTag("signin-scan"))
                if (showDemo && !adding) BusyRow("Try the demo", onClick = onDemo, icon = BelfryIcons.Users, sub = "A made-up community. Everything in it stays on this device.")
            }
        }
    }
}

/**
 * Screen 2: six boxes for the code. [to] is the masked e-mail address when the belfry gave a
 * well-formed one (never other server text). The sixth digit submits ([onDigits] gets whatever
 * was typed or pasted). [resendIn] seconds until "Send a new code" unlocks.
 */
@Composable
fun CodeContent(
    to: String?,
    address: String,
    digits: String,
    onDigits: (String) -> Unit,
    verifying: Boolean,
    error: String?,
    note: String?,
    resendIn: Int,
    onRetry: (() -> Unit)?,
    onResend: suspend () -> Unit,
    onBack: () -> Unit,
    /** Opened from a "Link your phone" QR or link: its community's logo and name head the screen. */
    linked: sh.belfry.core.net.Community? = null,
) {
    val c = Belfry.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (e: Exception) { } }
    SignedOutPage {
        if (linked != null) {
            val logo = linked.brandLogo?.takeIf { it.startsWith("https://") }
            if (logo != null && sh.belfry.app.ui.kit.LocalNetworkImages.current) {
                coil.compose.AsyncImage(model = logo, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.size(64.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)))
            } else BelfryMark(56)
            Spacer(Modifier.height(12.dp))
            Text(linked.name, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.testTag("login-community"))
            Spacer(Modifier.height(4.dp))
            Text("Log in as $address", fontSize = 16.sp, color = c.text, modifier = Modifier.testTag("login-as"))
            Spacer(Modifier.height(16.dp))
            // highlighted: the mailed code is the proof that it is them
            Text(
                "Please confirm the 6-digit code sent to your e-mail" + (to?.let { " ($it)" } ?: "") + ".",
                fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(c.surface).border(1.dp, c.text, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(12.dp).testTag("login-confirm"),
            )
        } else {
        Logo()
        Spacer(Modifier.height(40.dp))
        Text("Enter the code", fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(8.dp))
        // ONB-103: the belfry never says whose mailbox, nor whether the name exists; an older one still sends its mask
        Text((if (to != null) "We sent a 6-digit code to $to to sign in as $address." else "We sent a 6-digit code by e-mail to the address ${address.substringBefore('@')} uses here.") + " It works for 10 minutes.", fontSize = 15.sp, color = c.muted)
        }
        Spacer(Modifier.height(24.dp))
        CodeBoxes(digits, onDigits, enabled = !verifying, error = error != null, focus = focus)
        Spacer(Modifier.height(12.dp))
        when {
            verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner()
                Spacer(Modifier.width(10.dp))
                Text("Signing you in…", fontSize = 15.sp, color = c.text)
            }
            error != null -> Text(error, fontSize = 14.sp, lineHeight = 19.sp, color = c.danger)
            note != null -> Text(note, fontSize = 14.sp, lineHeight = 19.sp, color = c.muted)
        }
        if (onRetry != null && !verifying) {
            Spacer(Modifier.height(12.dp))
            BusyButton("Try again", onClick = { onRetry() }, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(28.dp))
        ActionGroup {
            BusyRow(
                if (resendIn > 0) "Send a new code (in $resendIn s)" else "Send a new code",
                onClick = onResend, icon = BelfryIcons.Mail, enabled = resendIn <= 0 && !verifying,
            )
            ActionRow("Use another address", onClick = onBack, icon = BelfryIcons.Back, enabled = !verifying)
        }
    }
}

/**
 * Six digit boxes over one number field: typing moves on by itself, backspace goes back, a pasted
 * code fills them. 24 sp digits (a field under 16 sp makes some keyboards zoom).
 */
@Composable
fun CodeBoxes(digits: String, onDigits: (String) -> Unit, enabled: Boolean, error: Boolean, focus: FocusRequester, modifier: Modifier = Modifier) {
    val c = Belfry.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(Belfry.buttonRadius)
    BasicTextField(
        value = TextFieldValue(digits, selection = TextRange(digits.length)),
        onValueChange = { onDigits(sh.belfry.core.net.NativeSignIn.next(digits, it.text)) }, // a pasted code fills all six, also over a full row
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(fontSize = 24.sp, color = c.text),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().focusRequester(focus).testTag("code-boxes").semantics { contentDescription = "6-digit code" },
        decorationBox = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(6) { i ->
                    val here = focused && enabled && i == digits.length.coerceAtMost(5)
                    val border = when {
                        error -> c.danger
                        here -> c.text
                        else -> c.line
                    }
                    Box(
                        Modifier.weight(1f).height(56.dp).clip(shape).background(c.bg).border(if (here || error) 1.5.dp else 1.dp, border, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(digits.getOrNull(i)?.toString() ?: "", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) c.text else c.muted)
                    }
                }
            }
        },
    )
}

@Composable
fun Splash() {
    Box(Modifier.fillMaxSize().background(Belfry.colors.bg), contentAlignment = Alignment.Center) { Logo() }
}
