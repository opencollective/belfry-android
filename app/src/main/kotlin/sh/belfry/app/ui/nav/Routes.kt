package sh.belfry.app.ui.nav

import android.net.Uri
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.navArgument

/**
 * Every route of the app, in one place. A `const` is the pattern a screen is registered under;
 * the function of the same name builds the string to navigate to (ids are URL-encoded here and
 * decoded by navigation-compose: read them with [arg] / [optArg]).
 *
 * Owners: shell = ui/shell + ui/chat (ShellRoutes.kt); info = ui/info/InfoRoutes.kt;
 * people = ui/people/PeopleRoutes.kt; cards = ui/cards/CardsRoutes.kt.
 */
object Routes {
    private fun enc(s: String): String = Uri.encode(s)

    // ---- shell ----
    /** The drawer + the open channel. Switch channels with `LocalNav.current.openChannel(id)`, not by navigating. */
    const val HOME = "home"
    const val THREAD = "thread/{id}/{root}?m={m}"
    /** [focus]: a reply to scroll to and flash (a message link to a thread reply). */
    fun thread(channel: String, rootId: String, focus: String? = null) = "thread/${enc(channel)}/${enc(rootId)}" + if (focus != null) "?m=${enc(focus)}" else ""
    const val KIT = "kit"
    /** A channel pushed over a place (from a card, a link, search): with a back arrow. */
    const val CHAT = "chat/{id}?m={m}"
    fun chat(channel: String, messageId: String? = null) = "chat/${enc(channel)}" + if (messageId != null) "?m=${enc(messageId)}" else ""

    // ---- places (SPEC 19.31) ----
    /** To-dos on me and open ones, across the channels I'm in (Home's To-dos tile). */
    const val MY_TODOS = "my-todos"
    /** The charter: the agreements each person ticks (SPEC 19.32). */
    const val CHARTER = "charter"
    /** Who agreed to one agreement (stewards). */
    const val CHARTER_WHO = "charter-who/{id}"
    fun charterWho(id: String) = "charter-who/${enc(id)}"
    /** The archived channels and groups I can open (SPEC 19.30). */
    const val ARCHIVED = "archived"
    /** Every channel, by community (Town › "All channels ›"). */
    const val ALL_CHANNELS = "all-channels"
    /** Belfry settings (stewards): branding, roles, membership, channels. */
    const val BELFRY_SETTINGS = "belfry-settings"
    const val SETTINGS_CHANNELS = "settings/channels"
    const val SETTINGS_ROLES = "settings/roles"
    const val SETTINGS_MEMBERSHIP = "settings/membership"
    /** A guest asks to become a member (guestapply.py). */
    const val APPLY = "apply"
    /** A new member's first minutes: welcome, the charter, name and photo (SPEC 19.32). */
    const val WELCOME = "welcome"
    const val MENTIONS = "mentions"

    // ---- info (U1) ----
    const val SEARCH = "search?channel={channel}"
    /** Search one channel, or all of them (null). */
    fun search(channel: String? = null) = if (channel == null) "search" else "search?channel=${enc(channel)}"
    const val CHANNEL_INFO = "info/{id}?tab={tab}"
    /** A channel's page; TAB opens it on Members, Todos, Files or its Log (`InfoTab.KEY_…`). */
    fun channelInfo(channel: String, tab: String? = null) = "info/${enc(channel)}" + if (tab != null) "?tab=${enc(tab)}" else ""
    /** One of a channel's screens from its pull-down (SPEC: the pull-down is a menu of rows that each push a screen). */
    const val CHANNEL_PLACE = "place/{id}/{key}"
    fun channelPlace(channel: String, key: String) = "place/${enc(channel)}/${enc(key)}"
    /** One to-do of a channel: tick it, claim / assign / unassign it, discuss it (SPEC 19.40). */
    /** Expenses of a channel or group, and one of them (docs/expenses.md §7). */
    const val EXPENSES = "expenses/{id}"
    fun expenses(group: String) = "expenses/${enc(group)}"
    const val EXPENSE = "expense/{id}/{expense}"
    fun expense(group: String, id: String) = "expense/${enc(group)}/${enc(id)}"
    const val TODO = "todo/{id}/{task}"
    fun todo(channel: String, taskId: String) = "todo/${enc(channel)}/${enc(taskId)}"
    /** CH-112's Other…: Give to, everyone (todo-column/swipe-other-android). */
    /** CH-109: Move to, a channel's to-do and a conversation's. */
    const val TODO_MOVE = "todo-move/{id}/{task}"
    fun todoMove(channel: String, taskId: String) = "todo-move/${enc(channel)}/${enc(taskId)}"
    const val CONV_TODO_MOVE = "conv-todo-move/{conv}/{id}"
    fun convTodoMove(conv: String, id: String) = "conv-todo-move/${enc(conv)}/${enc(id)}"
    const val TODO_GIVE = "todo-give/{id}/{task}"
    fun todoGive(channel: String, taskId: String) = "todo-give/${enc(channel)}/${enc(taskId)}"
    /** Invite to a channel. To the belfry itself (the ＋ of Members) it is a sheet, not a route: `InviteToCommunitySheet`. */
    const val INVITE = "invite/{id}"
    fun invite(channel: String) = "invite/${enc(channel)}"
    const val TOPICS = "topics/{id}"
    fun topics(channel: String) = "topics/${enc(channel)}"
    /** A channel's files and its drop box links. */
    const val FILES = "files/{id}"
    fun files(channel: String) = "files/${enc(channel)}"
    /** New drop box link for a channel. */
    const val DROP = "drop/{id}"
    fun drop(channel: String) = "drop/${enc(channel)}"
    const val FOLLOW = "follow/{id}"
    fun follow(channel: String) = "follow/${enc(channel)}"

    // ---- people (U2) ----
    const val PROFILE = "profile/{pubkey}?group={group}"
    /** A person; GROUP: opened from that channel's, group's or event's people (their role there shows). */
    fun profile(pubkey: String, group: String? = null) = "profile/${enc(pubkey)}" + if (group != null) "?group=${enc(group)}" else ""
    /** UI-68: a person's whole activity (View all under Recent activity). */
    const val PROFILE_ACTIVITY = "profile-activity/{pubkey}"
    fun profileActivity(pubkey: String) = "profile-activity/${enc(pubkey)}"
    /** UI-68: every channel a person is active in (View all under Active in). */
    const val PROFILE_CHANNELS = "profile-channels/{pubkey}"
    fun profileChannels(pubkey: String) = "profile-channels/${enc(pubkey)}"
    /** UI-68: a profile link (`https://chat.<domain>/u/<username>`): the person found by username on this belfry. */
    const val USER = "user/{username}"
    fun user(username: String) = "user/${enc(username)}"
    /** My settings in one community. */
    const val ME = "me"
    /** Me, over all my communities; of no single account. */
    const val ME_ALL = "me-all?one={one}"
    fun meAll(one: String? = null) = "me-all" + if (one != null) "?one=${enc(one)}" else ""
    const val APP_SETTINGS = "app-settings"
    const val ALL_DEVICES = "all-devices"
    const val EDIT_PROFILE = "edit-profile?copy={copy}"
    /** [copy]: with my home base's profile filled in. */
    fun editProfile(copy: Boolean = false) = "edit-profile" + if (copy) "?copy=1" else ""
    /** canvas home/link-device: the open account's login QR, for another phone or tablet. */
    const val LINK_DEVICE = "link-device"
    /** Sign in to another app (SPEC 19.47): its code scanned or pasted, then Connect. */
    const val REMOTE_APP_SCAN = "remote-app-scan"
    /** The apps this account is signed in to through the belfry. */
    const val REMOTE_APPS = "remote-apps"
    const val SESSIONS = "sessions"
    /** Me → Devices: the devices that read my sealed conversations (canvas messages/encryption-remove-device, v87). */
    const val DEVICES = "devices"
    /** One to-do of a people conversation (CH-103; todos/todo-screen). */
    const val CONV_TODO = "conv-todo/{conv}/{id}"
    fun convTodo(conv: String, id: String) = "conv-todo/${enc(conv)}/${enc(id)}"
    /** A screen behind a private conversation's menu: `ConvPlaceKey`. */
    const val CONV_PLACE = "conv-place/{conv}/{key}"
    fun convPlace(conv: String, key: String) = "conv-place/${enc(conv)}/${enc(key)}"
    const val CONV_TODO_GIVE = "conv-todo-give/{conv}/{id}"
    fun convTodoGive(conv: String, id: String) = "conv-todo-give/${enc(conv)}/${enc(id)}"
    /** Me › Mail client (docs/imap.md). */
    const val MAIL_CLIENT = "mail-client"
    /** My agent's prompt (docs/belfry-agents.md §12). */
    const val AGENT_PROMPT = "agent-prompt/{pubkey}"
    fun agentPrompt(pubkey: String) = "agent-prompt/${enc(pubkey)}"
    /** Me → Notifications (push). */
    const val NOTIFICATIONS = "notifications"
    /** Me → Privacy: "Show others when I'm typing" (canvas v110 messages/typing-setting). */
    const val PRIVACY = "privacy"
    /** Me → Branding (admins of the belfry): its logo, cover and colours. */
    const val BRANDING = "branding"
    /** Everyone in the community. */
    const val MEMBERS = "members"
    /** A request to join on its own (UI-78, board home/members-request-open): [key] is its `Req.key` (`p:<id>`, `a:<id>`, `g:<group>:<pubkey>`). */
    const val REQUEST = "request/{key}"
    const val PENDING_REQUESTS = "pending-requests"
    fun request(key: String) = "request/${enc(key)}"
    /** Direct messages and e-mail: the list. */
    const val MESSAGES = "messages"
    const val CONVERSATION = "conversation/{conv}"
    /** [conv] is a DmSnapshot conversation key: `n:<pubkeys>`, `m:<address>|<subject key>` or `m:<address>`. */
    fun conversation(conv: String) = "conversation/${enc(conv)}"
    /** … at its message [rid]. */
    const val CONVERSATION_AT = "conversation-at/{conv}/{rid}"
    fun conversationAt(conv: String, rid: String) = "conversation-at/${enc(conv)}/${enc(rid)}"
    /** A link into a private conversation (CH-135): [what] is "m" or "todo". */
    const val PRIVATE_LINK = "private-link/{what}/{id}"
    fun privateLink(t: sh.belfry.core.model.RefTarget) = when (t) { is sh.belfry.core.model.RefTarget.DmTodo -> "private-link/todo/${t.task}"; is sh.belfry.core.model.RefTarget.DmMessage -> "private-link/m/${t.id}"; else -> "private-link/m/-" }
    const val NEW_CONVERSATION = "new-conversation"
    /** Message requests: first messages from people outside the belfry (MSG-99, messages/outside-requests). */
    const val MESSAGE_REQUESTS = "message-requests"
    /** A direct message's thread (docs/one-shape.md 3): [root] is the message's rumor id. */
    const val DM_THREAD = "dm-thread/{conv}/{root}"
    fun dmThread(conv: String, root: String) = "dm-thread/${enc(conv)}/${enc(root)}"
    /** A sealed conversation's Encryption screen: only these devices can read it (canvas messages/encryption-devices). */
    const val ENCRYPTION = "encryption/{conv}"
    fun encryption(conv: String) = "encryption/${enc(conv)}"
    /** On a new device: how to unlock earlier messages with another one (canvas messages/encryption-new-device). */
    const val UNLOCK_STEPS = "unlock-steps"

    // ---- cards (U3) ----
    const val EVENTS = "events?channel={channel}"
    /** A channel's events, or every channel's (null). */
    fun events(channel: String? = null) = if (channel == null) "events" else "events?channel=${enc(channel)}"
    const val EVENT = "event/{coord}?t={t}"
    /** An event by its coordinate, or by the last part of its URL (`https://<domain>/events/<link>`). */
    fun event(coord: String, ticket: String? = null) = "event/${enc(coord)}" + if (ticket != null) "?t=${enc(ticket)}" else ""
    /** "Your order" for one ticket (EV-73): KEY = the event's coordinate, or its link for an event only the belfry told us of. */
    const val ORDER = "order/{coord}/{ticket}"
    fun order(key: String, ticket: String) = "order/${enc(key)}/${enc(ticket)}"
    /** An event's discount codes (its hosts; EV-73): the list, New code, one code. */
    const val CODES = "codes/{coord}"
    fun codes(coord: String) = "codes/${enc(coord)}"
    const val NEW_CODE = "new-code/{coord}"
    fun newCode(coord: String) = "new-code/${enc(coord)}"
    const val CODE = "code/{coord}/{code}"
    fun code(coord: String, code: String) = "code/${enc(coord)}/${enc(code)}"
    /** Checking people in at an event (hosts, co-hosts, Door). */
    const val CHECK_IN = "check-in/{coord}"
    fun checkIn(coord: String) = "check-in/${enc(coord)}"
    const val EDIT_EVENT = "edit-event/{coord}"
    fun editEvent(coord: String) = "edit-event/${enc(coord)}"
    /** [createEvent] from All events: no channel (from a channel's ＋, the event's URL goes into its composer). */
    const val NO_CHANNEL = "-"
    const val POD = "pod/{id}"
    fun pod(id: String) = "pod/${enc(id)}"
    const val PROPOSAL = "proposal/{id}"
    /** [groupId] is the proposal's own group (`prop-…`). */
    fun proposal(groupId: String) = "proposal/${enc(groupId)}"
    /** Navigation v2: the ＋ on CHANNELS (nav2/channel-new): find a channel or create one. */
    const val ADD_CHANNEL = "add-channel"
    const val CREATE_CHANNEL = "create-channel?category={category}"
    /** A new channel; CATEGORY (a belfry admin's ＋ on a category of the drawer): it goes at its end (SPEC 19.34). */
    fun createChannel(category: String? = null) = "create-channel" + if (category != null) "?category=${enc(category)}" else ""
    const val CREATE_POD = "create-pod/{parent}"
    fun createPod(parent: String) = "create-pod/${enc(parent)}"
    const val CREATE_EVENT = "create-event/{channel}"
    /** From an empty day of the calendar (EV-121). */
    const val CREATE_EVENT_ON = "create-event-on/{day}"
    fun createEventOn(day: java.time.LocalDate) = "create-event-on/$day"
    fun createEvent(channel: String) = "create-event/${enc(channel)}"
    /** A new meeting made from a channel's ＋ (web 2026-11-12). */
    const val CREATE_MEETING = "create-meeting/{channel}"
    fun createMeeting(channel: String) = "create-meeting/${enc(channel)}"
    const val CREATE_PROPOSAL = "create-proposal/{parent}?from={from}&in={in}"
    /** FROM: a request (message id in channel FROMCHANNEL) the proposal starts from. */
    fun createProposal(parent: String, from: String? = null, fromChannel: String? = null) =
        "create-proposal/${enc(parent)}" + if (from != null && fromChannel != null) "?from=${enc(from)}&in=${enc(fromChannel)}" else ""

    /** Declares an optional query argument (`?name={name}`), null when absent. */
    fun optional(name: String): NamedNavArgument = navArgument(name) {
        type = NavType.StringType
        nullable = true
        defaultValue = null
    }
}

/** A required path argument, decoded. */
fun NavBackStackEntry.arg(name: String): String = arguments?.getString(name) ?: ""

/** An optional query argument, decoded; null when absent. */
fun NavBackStackEntry.optArg(name: String): String? = arguments?.getString(name)?.takeIf { it.isNotEmpty() }

/** The screens a channel's pull-down pushes (Routes.channelPlace). */
object ChannelPlaceKey {
    const val PINNED = "pinned"
    const val DECIDE = "decide"
    const val TODOS = "todos"
    const val PHOTOS = "photos"
    const val GROUPS = "groups"
    const val MEMBERS = "members"
    const val LOG = "log"
    const val SETTINGS = "settings"
    /** A channel that takes e-mails: its threads as a list (one-shape/inbox-emails). */
    const val EMAILS = "emails"
    /** CH-96: the e-mails of senders that couldn't be checked (email/unverified-list). */
    const val UNVERIFIED = "unverified"
}
