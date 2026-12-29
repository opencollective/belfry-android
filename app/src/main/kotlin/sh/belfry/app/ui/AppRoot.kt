package sh.belfry.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import sh.belfry.app.Adding
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.AccountsUi
import sh.belfry.app.ui.nav.LocalAccounts
import sh.belfry.app.ui.shell.AccountRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.rememberNavController
import sh.belfry.app.AppState
import sh.belfry.app.Phase
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.nav.AppNav
import sh.belfry.core.push.PushOpen
import sh.belfry.app.ui.nav.AppNavigator
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalSignOut
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.signin.JoinScreen
import sh.belfry.app.ui.signin.OpeningScreen
import sh.belfry.app.ui.people.GuestJoinHost
import sh.belfry.app.ui.signin.NoAccessScreen
import sh.belfry.app.ui.signin.Splash
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.AccessState
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.Invitation
import sh.belfry.core.engine.OnboardingException
import sh.belfry.core.engine.Session
import sh.belfry.core.net.InviteLink

/** The whole app under the theme: which of the four phases shows. */
@Composable
fun AppRoot(state: AppState) {
    val phase by state.phase.collectAsState()
    val adding by state.adding.collectAsState()
    val opening by state.opening.collectAsState()
    val notice by state.notice.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(notice) {
        notice?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show(); state.clearNotice() }
    }
    Box(Modifier.fillMaxSize()) {
        Phases(state, phase, adding)
        // A guest link being opened (SPEC 19.26): one loading screen over everything, from the link
        // until the channel can be drawn in full; nothing under it shows in between.
        opening?.let { o -> Over { OpeningScreen(o.channelName) } }
        // format 3 (SPEC 19.85, encrypted/removed-device): this account was wiped here; one screen says by whom and when
        val removed by state.removedDevice.collectAsState()
        removed?.let { r ->
            Over {
                sh.belfry.app.ui.people.RemovedDeviceScreen(r, System.currentTimeMillis() / 1000, java.time.ZoneId.systemDefault()) { state.removedSeen() }
            }
        }
        sh.belfry.app.update.UpdateSheetHost() // Update's sheet before Android's install setting
    }
}

@Composable
private fun Phases(state: AppState, phase: Phase, adding: Adding?) {
    when (val p = phase) {
        is Phase.Loading -> Splash()
        // no link (round 6 onboarding/no-link): find a belfry, its Welcome, log in or apply
        is Phase.SignedOut -> sh.belfry.app.ui.signin.SignedOutFlow(state)
        is Phase.Joining -> JoinScreen(state, p.link)
        is Phase.SignedIn -> Box(Modifier.fillMaxSize()) {
            // never keyed by the account in front: all are open, and what is on screen stays when another comes to the front
            SignedIn(state, p.session)
            val closed by state.closedOver.collectAsState()
            closed?.let { a ->
                androidx.activity.compose.BackHandler { state.leaveClosed() }
                Over { Closed(state, a, onBack = { state.leaveClosed() }) }
            }
            AddingOver(state, adding)
        }
        // the belfry ended this account here: closed until the same account signs in again (SPEC 19.85)
        is Phase.Closed -> Box(Modifier.fillMaxSize()) {
            Closed(state, p.account)
            AddingOver(state, adding)
        }
    }
}

/** A closed account's screen; with [onBack] the others are open under it, and it doesn't list them. */
@Composable
private fun Closed(state: AppState, a: sh.belfry.core.engine.AccountRecord, onBack: (() -> Unit)? = null) {
    val view by state.accounts.collectAsState()
    key(a.id) {
        sh.belfry.app.ui.people.ClosedAccountScreen(
            a, others = if (onBack != null) emptyList() else view.list.accounts.filter { it.id != a.id },
            waiting = { state.waiting(a) }, othersHold = { state.othersHold(a) }, onLogIn = { state.logInClosed() },
            onClear = { state.clearClosed(a) }, onOpen = { state.switchTo(it) }, onBack = onBack,
        )
    }
}

/** Adding another account: the sign-in screens over the app, which stays as it was under them. */
@Composable
private fun AddingOver(state: AppState, adding: Adding?) {
    when (val a = adding) {
        null -> Unit
        is Adding.SignIn -> Over { sh.belfry.app.ui.signin.AddCommunity(state, first = false, onBack = { state.cancelAdd() }) { state.homeWayIn(it, apply = true) } }
        is Adding.Join -> Over { JoinScreen(state, a.link) }
        // a guest told "This event is for members" (SPEC 19.71): this belfry's e-mail log-in or application
        is Adding.WayIn -> Over {
            androidx.activity.compose.BackHandler { state.cancelAdd() }
            sh.belfry.app.ui.signin.MemberWayIn(state, a.community, a.apply, onBack = { state.cancelAdd() }, pending = a.pending, onLeavePending = { state.leavePending() })
        }
        // a belfry's homepage QR code (the lead, 2026-12-14): its Welcome
        is Adding.Home -> Over { sh.belfry.app.ui.signin.ScannedHome(state, a.domain, a.community, onBack = { state.cancelAdd() }) }
    }
}

/** A full screen over the app that takes every touch (nothing under it can be tapped). */
@Composable
private fun Over(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Belfry.colors.bg).pointerInput(Unit) { detectTapGestures { } }.testTag("add-account")) { content() }
}

@Composable
private fun SignedIn(state: AppState, session: Session) {
    val controller = rememberNavController()
    val shell = remember { ShellState(session.guest.value?.channel ?: "general").also { s -> sh.belfry.app.Measure.place?.let { s.place = it } } }
    val nav = remember(session.accountId) { AppNavigator(controller, shell, session.accountId) }
    val signOut = remember { suspend { state.signOut() } }
    val sessions by state.sessions.collectAsState()
    val view by state.accounts.collectAsState()
    val pendingAt by state.pendingAt.collectAsState()
    val accounts = remember(view, session, pendingAt) {
        AccountsUi(
            others = view.list.accounts.filter { it.id != session.accountId },
            unread = view.unread,
            switchTo = { state.switchTo(it) },
            add = { state.addAccount() },
            discover = { state.discover(it) },
            charterOf = { state.publicCharter(it) },
            applyTo = { c, e, w, a -> state.applyToJoin(c, e, w, a) },
            wayIn = { event, apply -> state.wayInFor(event, apply) },
            pendingAt = pendingAt, openPending = { state.openPending() },
            home = view.list.accounts.firstOrNull { !it.isClosed }?.id, signOutAll = { state.signOutAll() },
        )
    }
    // A guest link just used: the loading screen stays until the relay has let this key in and sent
    // what it has (or said no), at most 10 s more.
    val openingAll by state.opening.collectAsState()
    val opening = openingAll?.takeIf { it.account == session.accountId }
    val status by session.status.collectAsState()
    LaunchedEffect(opening != null, status.access) {
        if (opening == null) return@LaunchedEffect
        if (session.localOnly || status.access != AccessState.UNKNOWN) state.doneOpening()
        else { kotlinx.coroutines.delay(10_000); state.doneOpening() }
    }
    var refusalSetAside by remember(session) { mutableStateOf(false) }
    // a member link just used: the name and username, once (canvas onboarding/member-link-name)
    var nameDue by remember(session) { mutableStateOf(session.nameDue()) }
    val cardWelcomed by state.cardWelcome.collectAsState()
    val cardWelcome = remember(cardWelcomed) { sh.belfry.app.ui.printed.CardWelcomeState(cardWelcomed) { state.clearCardWelcome() } }
    CompositionLocalProvider(
        LocalSignOut provides signOut, LocalAccounts provides accounts,
        sh.belfry.app.ui.nav.LocalSessions provides sessions,
        sh.belfry.app.ui.nav.LocalSignOutOf provides { s -> state.signOut(who = s) },
        sh.belfry.app.ui.people.LocalGuestSignedIn provides { s, a -> state.guestSignedIn(s, a) },
        sh.belfry.app.ui.printed.LocalCardWelcome provides cardWelcome,
    ) {
        SessionScope(session, nav) {
            val guestNow by session.guest.collectAsState()
            if (opening != null) {
                // under the loading screen: nothing is drawn (no empty channel, no home)
            } else if (guestNow?.memberInvite == true) {
                // a member link opened (SPEC 19.39): its own page until they are a member, no channel behind it
                sh.belfry.app.ui.people.MemberJoinPage(
                    session,
                    onSignIn = { email, channel, moved, nip05 -> state.signInInstead(email, channel, moved, nip05) },
                    onLogIn = { state.logInForInvite() },
                )
            } else if (nameDue) {
                sh.belfry.app.ui.signin.MemberNameScreen(
                    session.community.name, session.community.domain, null,
                    check = { session.usernameCheck(it) },
                    welcome = { n, u -> session.welcome(n, u) },
                    onDone = { session.clearNameDue(); nameDue = false },
                )
            } else if (sessions.size <= 1 && LocalStatus.current.access == AccessState.REFUSED && !refusalSetAside) {
                // only when the register confirms it; always a way back to what is on this device
                NoAccessScreen(onBack = if (session.world.collectAsState().value.groups.isNotEmpty()) ({ refusalSetAside = true }) else null)
            } else {
                AppNav(controller, shell)
                // each account's own questions, whichever is in front
                for (s in sessions) androidx.compose.runtime.key(s) {
                    sh.belfry.app.ui.nav.AccountScope(s.accountId) {
                        GuestJoinHost(onSignIn = { email, channel, moved, nip05 -> state.switchTo(s.accountId); state.signInInstead(email, channel, moved, nip05) })
                        sh.belfry.app.ui.people.SealAskHost()
                        sh.belfry.app.ui.people.FreshElsewhereHost()
                    }
                }
                // no first screen of devices (Xavier, 2026-11-24: "I'd just remove this message altogether"; Encrypted canvas v33)
                OpenAfterSignIn(state)
                JoinOffer(state)
                sh.belfry.app.ui.printed.CardHost(state) // a printed card's address (SPEC 19.72)
                ChooseAccount(state)
                AlsoSignedIn(state)
                EventLinkOpener(state)
                ProfileLinkOpener(state)
                PushOpener(state, shell)
            }
        }
    }
}

/** Signed in after guest mode said "you have an account here": the channel they were reading. */
@Composable
private fun OpenAfterSignIn(state: AppState) {
    val open = state.openAfter.collectAsState().value ?: return
    val session = LocalSession.current
    val nav = LocalNav.current
    val guest by session.guest.collectAsState()
    if (open.first != session.community.domain || guest?.reading == true) return
    LaunchedEffect(open) {
        state.forgetOpenAfter()
        nav.openChannel(open.second)
    }
}

/** A card's claim finished at start while another account was open: said, with Switch; the open account stays (SPEC 19.73). */
@Composable
private fun AlsoSignedIn(state: AppState) {
    val a = state.alsoSignedIn.collectAsState().value ?: return
    BelfrySheet(onDismiss = { state.stayHere() }, title = "You're also signed in as ${a.who}") {
        Text("Your printed card on ${a.domain} was confirmed. That account is on this phone now; this one stays open.", fontSize = 15.sp, color = Belfry.colors.muted)
        Spacer(Modifier.height(16.dp))
        BusyButton("Switch", onClick = { state.switchToClaimed() }, modifier = Modifier.fillMaxWidth().testTag("also-switch"))
        Spacer(Modifier.height(8.dp))
        BusyButton("Stay here", onClick = { state.stayHere() }, modifier = Modifier.fillMaxWidth().testTag("also-stay"), kind = ButtonKind.Ghost)
    }
}

/** A guest link for a belfry where this device has several accounts: which one joins? */
@Composable
private fun ChooseAccount(state: AppState) {
    val link = state.chooseFor.collectAsState().value ?: return
    val session = LocalSession.current
    val view by state.accounts.collectAsState()
    val here = view.list.onDomain(link.domain)
    val busy = rememberBusy()
    BelfrySheet(onDismiss = { state.forgetChoice() }, title = "Join with which account?") {
        Text("You have ${here.size} accounts in this community. The invitation adds a channel to the one you pick.", fontSize = 15.sp, color = Belfry.colors.muted)
        Spacer(Modifier.height(16.dp))
        ActionGroup {
            for (a in here) {
                AccountRow(
                    pubkey = a.pubkey, name = a.name.ifEmpty { "Account" }, line = a.line, picture = a.picture,
                    current = a.id == session.accountId, unread = false, busy = busy, onClick = { state.chooseAccount(a.id) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        BusyButton("Not now", onClick = { state.forgetChoice() }, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
    }
}

/**
 * Opened from an event's address (`https://chat.<domain>/events/<link>`): its page, which says
 * "There is no such event here." when the belfry doesn't know it. Another community's event: a
 * fixed message.
 */
@Composable
private fun EventLinkOpener(state: AppState) {
    val link = state.eventLink.collectAsState().value ?: return
    val session = LocalSession.current
    val nav = LocalNav.current
    if (link.domain == session.community.domain) {
        LaunchedEffect(link) {
            state.forgetEventLink()
            nav.go(Routes.event(link.link, link.code))
        }
        return
    }
    BelfrySheet(onDismiss = { state.forgetEventLink() }, title = "Another community’s event") {
        Text("This event is in a community you have no account in on this device. Add an account there to open it here, or open it in the browser.", fontSize = 15.sp, color = Belfry.colors.muted)
        Spacer(Modifier.height(16.dp))
        BusyButton("OK", onClick = { state.forgetEventLink() }, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Opened from a profile link (`https://chat.<domain>/u/<username>`, UI-68): the person found by username on this belfry
 * ([Routes.user]: "No one with that name here" when nobody is). Another community's: a fixed message.
 */
@Composable
private fun ProfileLinkOpener(state: AppState) {
    val link = state.profileLink.collectAsState().value ?: return
    val session = LocalSession.current
    val nav = LocalNav.current
    if (link.domain == session.community.domain) {
        LaunchedEffect(link) {
            state.forgetProfileLink()
            nav.go(Routes.user(link.username))
        }
        return
    }
    BelfrySheet(onDismiss = { state.forgetProfileLink() }, title = "Another community’s profile") {
        Text("This person is in a community you have no account in on this device. Add an account there to open it here, or open it in the browser.", fontSize = 15.sp, color = Belfry.colors.muted)
        Spacer(Modifier.height(16.dp))
        BusyButton("OK", onClick = { state.forgetProfileLink() }, modifier = Modifier.fillMaxWidth())
    }
}

/** A notification was tapped: the channel at the message, a thread, a to-do, an event, the conversation list, or home. */
@Composable
private fun PushOpener(state: AppState, shell: ShellState) {
    val open = state.pushOpen.collectAsState().value ?: return
    val targetAccount = state.pushOpenAccount.collectAsState().value
    val nav = LocalNav.current
    val session = sh.belfry.app.ui.nav.LocalSession.current
    if (targetAccount != null && targetAccount != session.accountId) return
    LaunchedEffect(open, session.accountId) {
        state.forgetPushOpen()
        when (open) {
            // Pass the raw id too: ChannelScreen / ThreadScreen resolve session.messageIdFor() reactively as 8572s decrypt
            is PushOpen.Channel -> nav.openChannel(open.channel, open.message?.let { session.messageIdFor(it) })
            is PushOpen.Thread -> { nav.openChannel(open.channel); nav.go(Routes.thread(open.channel, session.messageIdFor(open.root))) }
            is PushOpen.Todo -> { nav.openChannel(open.channel); nav.go(Routes.todo(open.channel, open.task)) }
            is PushOpen.Expense -> { nav.openChannel(open.channel); nav.go(Routes.expense(open.channel, open.id)) }
            // an invitation (cohost_invite, event_invite): the event, with Accept / Decline when I'm asked to co-host
            is PushOpen.Event -> nav.go(Routes.event(open.link))
            PushOpen.Dms -> { shell.place = ShellState.Place.MESSAGES; nav.openChannelRoot() }
            PushOpen.Home -> { shell.place = ShellState.Place.HOME; nav.openChannelRoot() }
        }
    }
}

/** Signed in and opened from a guest link: join that channel as yourself (no new account). */
@Composable
private fun JoinOffer(state: AppState) {
    val link: InviteLink = state.joinOffer.collectAsState().value ?: return
    val c = Belfry.colors
    val session = LocalSession.current
    val nav = LocalNav.current
    var invitation by remember(link) { mutableStateOf<Invitation?>(null) }
    var error by remember(link) { mutableStateOf<String?>(null) }
    val sameCommunity = link.domain == session.community.domain
    LaunchedEffect(link) {
        if (sameCommunity) {
            try {
                invitation = state.inviteInfo(link)
            } catch (e: OnboardingException) {
                error = e.message
            } catch (e: Exception) {
                error = "No connection to the belfry. Try again."
            }
        }
    }
    BelfrySheet(onDismiss = { state.forgetInvite() }, title = "Join with your account?") {
        val info = invitation?.info
        val amGuest = LocalWorld.current.amGuest
        val text = when {
            !sameCommunity -> "This invite is for another community."
            info == null -> if (error == null) "Opening the invite…" else ""
            info.closedMessage != null -> info.closedMessage ?: ""
            // a member link used by a guest of this belfry makes them a member; a member just gets the channel
            info.memberLink != null && amGuest ->
                "${info.inviter.ifEmpty { "A member" }} invited you to join ${info.community.ifEmpty { session.community.name }} as ${sh.belfry.core.model.GuestMode.asWho(info.memberLink?.label ?: "member")}. You join as yourself: no new account."
            else -> "${info.inviter.ifEmpty { "A member" }} invited you to # ${info.channelName}. You join as yourself: no new account."
        }
        if (text.isNotEmpty()) Text(text, fontSize = 15.sp, color = c.muted)
        error?.let { Text(it, fontSize = 14.sp, color = c.danger) }
        Spacer(Modifier.height(16.dp))
        BusyButton(
            if (info != null && info.isOpen) "Join # ${info.channelName}" else "Join",
            onClick = {
                error = null
                val joined = session.joinWithAccount(link.token)
                state.forgetInvite()
                nav.openChannel(joined.channel)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = sameCommunity && info != null && info.isOpen,
            onError = { error = (it as? ActionException)?.message ?: "Could not join. Try again." },
        )
        Spacer(Modifier.height(8.dp))
        BusyButton("Not now", onClick = { state.forgetInvite() }, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
    }
}
