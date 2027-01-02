# Belfry for Android: notes for agents

Native Android client (Kotlin, Jetpack Compose, Material 3) for a community's belfry
(self-hosted community server). The protocol contract is [SPEC.md](SPEC.md) + `vectors/`
(copied from opencollective/belfry-ios at commit ca5fea3; additions made here are in SPEC.md's
"Additions since the iOS spec" section). The web chat (`village-app`, branch `belfry-chat`; also
`commonshub/collective-belfry` branch `chat-source`) is the reference implementation: read it,
don't guess. What is done and what is not: [PARITY.md](PARITY.md). What the server must add:
[SERVER-NEEDS.md](SERVER-NEEDS.md).

## Building (CI only)

The dev box has no Android SDK and little memory: **never run Gradle there**. Push and let GitHub
Actions build; poll `gh run view <id> --json status,conclusion,jobs` every 4–5 minutes (never
`gh run watch`), then `gh run view <id> --log-failed`. Two jobs:

- `core`: `./gradlew :core:test` (JVM unit tests, the shared vectors).
- `app`: `:app:assembleDebug`, `:app:lintDebug`, `:app:assembleMinified`, `:app:testDebugUnitTest`
  (Robolectric behaviour tests in demo mode, **no screenshots**; the debug APK is an artifact).
- **No full screenshot suite** (Xavier, 2026-11-24: "Stop this full screenshot… It takes too long").
  The `*ShotsTest` classes, which only take pictures, are left out of every run unless Gradle gets
  `-Pshots`. When a reviewer or Xavier needs to see screens a change touches: run CI by hand with a
  filter, `gh workflow run ci.yml --ref <branch> -f shots='*InviteSheet*'` (a `--tests` pattern;
  one pattern per run), then `gh run download <id> -n screenshots`.
  A new screen may still get a screenshot test (for that use); nobody runs them all.
  belfry.sh/android/screenshots is no longer kept up to date.

Toolchain (pinned, known to work together): Gradle 8.11.1 (wrapper jar checked against
gradle.org's sha256), AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, compileSdk/targetSdk 35,
minSdk 26, JDK 17.

## Layout

- `core/` — pure Kotlin (JVM), package `sh.belfry.core`. No Android imports. JSON is
  kotlinx.serialization **without the compiler plugin**: `JsonElement` trees and the small
  readers in `nostr/Event.kt` (`str()`, `obj()`, `s("key")`…).
  - `crypto/`: hex, sha256, base64, bech32; `Keys` (secp256k1 through fr.acinq.secp256k1-kmp:
    BIP-340, ECDH), NIP-44 v2, NIP-04 (read only).
  - `nostr/`: `Event`, `EventTemplate`, `Signer` (interface), `LocalSigner`, signature checks,
    NIP-98 headers.
  - `model/`: the derived state. One immutable snapshot class, **`World`** (the event log +
    queued outbox items + who I am + community settings), with every view of the web's
    `src/core/model.ts` as a lazily computed member (channels, messages, reactions, threads,
    feed, profiles, people, pods, events, proposals…). `Actions`: the events each action queues
    (pure functions returning `EventTemplate`s). `Text`: hashtags, mentions.
  - `markdown/`, `mail/` (MIME, mail threads), `outbox/` (items, error classes, one flush pass),
    `store/` (`Store` interface + `MemoryStore`), `dm/` (gift wraps, conversations),
    `net/` (OkHttp: `Relay` with NIP-42, `BunkerSigner` NIP-46, discovery, sign-in, the belfry's
    HTTP API), `engine/` (`Session`: relays + subscriptions + outbox + DMs behind one object that
    exposes `StateFlow`s and suspend actions; the app talks only to this).
- `app/` — the Compose app, package `sh.belfry.app`. `data/` (SQLite `Store`, Keystore-encrypted
  secrets), `ui/` (theme, kit, screens). The seeded demo community is `core/.../engine/Demo.kt`.
- `screenshots/` (git-ignored): the last CI screenshots, downloaded with `gh run download`.
- `app/src/test`: Robolectric screenshot tests (demo mode). PNGs land in
  `app/build/outputs/roborazzi/`.

## App structure and seams

`app/src/main/kotlin/sh/belfry/app/`:

- `BelfryApp` (one `Onboarding` + `AppState`, lifecycle and connectivity wiring), `AppState`
  (phase: loading / signed out / joining a guest link / signed in; fixed-message errors),
  `MainActivity` (the `sh.belfry.app://connect` callback and `https://chat.<domain>/join/<token>`
  links; reads only `code` / `state` / `error` and the link's domain + token; also `/login/`, `/events/`, a card's `/g/<id>`, a profile's `/u/<username>`).
- `ui/AppRoot.kt`: which phase shows; signed in → `SessionScope` + `AppNav` (+ the "join with
  your account" sheet, + the no-access screen when the relay refuses).
- `ui/nav/`: `Routes.kt` (EVERY route: pattern constants + builder functions), `Locals.kt`
  (`LocalSession`, `LocalWorld`, `LocalDms`, `LocalStatus`, `LocalNav`, `LocalSignOut`;
  `SessionScope` provides them), `AppNav.kt` (the graph; one registration function per owner),
  `NotBuiltYet` (placeholder screen).
- A screen is a `@Composable` that reads `LocalWorld.current` (derived state),
  `LocalSession.current` (suspend actions, `session.now()`), and moves with `LocalNav.current`:
  `nav.go(Routes.profile(pk))`, `nav.back()` (the only thing a back arrow does),
  `nav.openChannel(id, messageId?)` (shows a channel in Home; never pushes).
- Owners (a package and its routes file; nobody edits another owner's files):
  - shell: `ui/shell/` (Home = drawer + channel, `ShellRoutes.kt`), `ui/chat/` (channel screen,
    feed rows, composer, inline thread, thread screen, message menu and delete confirmation,
    photo viewer), `ui/signin/`.
  - info: `ui/info/InfoRoutes.kt` → search, channel info, invite, topics, files, drop link, follow.
  - people: `ui/people/PeopleRoutes.kt` → profile, me, sessions, members, messages,
    conversation, new conversation; and `ui/people/SaveAccountBar.kt` (shown above the composer).
  - cards: `ui/cards/CardsRoutes.kt` → events, event, pod, proposal, the create screens
    (`MeetingScreens.kt`: the meeting form and a meeting's people on its event page);
    `ui/cards/SpecialCards.kt` (`SpecialCard(groupId, message)`: what a card / e-mail post shows
    in the feed) and `ui/cards/ChannelBars.kt` (`ChannelBars(groupId)`: bars under a channel's
    top bar: Undo, a card's welcome, an event's bar; the Join / Ask to join bar, `JoinBar`, is drawn by `ChannelScreen` at the
    bottom where the composer would be, one wide button, the lead 2026-12-09; the summary line and its pull-down are `ui/chat/ChannelLineView.kt`).
- Shared pieces outside the kit gallery: `ui/kit/MarkdownText.kt` (`MarkdownText`,
  `LocalNetworkImages`, `isSafeLink`), `ui/chat/ChatFormat.kt` (`ChatFormat.time/day/short`,
  `World.face(pubkey)`, `Group.glyph()`), `ui/chat/MessageRow.kt` + `ChatState` +
  `MessageSheets` (reuse them to show messages anywhere), `ui/chat/Composer.kt`,
  `ui/signin/SignInScreen.kt` (`openInBrowser`, `SignedOutPage`, `Logo`).
- Tests: `app/src/test/.../DemoShots.kt` gives each test a seeded demo `session` (fixed clock,
  UTC, no network) and `demoShot(name) { Screen() }` / `demoScreenShot` (sheets, dialogs);
  `InDemo { }` for interaction tests; `myMessage(text)` posts as me; `started()` runs the outbox.

## Decisions

- Package / applicationId `sh.belfry.app`; sign-in redirect `sh.belfry.app://connect` (already
  approved server-side for the iPhone app); client tag `["client","belfry-android"]`.
- Sign-in is native by default (SPEC 19.20): `name@domain`, a 6-digit code by e-mail, `POST
  <api>/session` + `/session/verify` signed by this device's session key (`core/net/NativeSignIn`,
  `Onboarding.requestCode / verifyCode`, vault key `native-signin`). The browser flow (SPEC 2) is
  the second row and what an older belfry gets. Never call the live endpoints with a real
  member's name from a test or by hand: each call mails that person a code.
- Guest links `https://chat.<domain>/join/<token>` open in the app (App Links intent filter;
  `/.well-known/assetlinks.json` is served by chat.belfry.sh and chat.enspiral.eu for the release
  certificate: only the signed release APK verifies, not the debug APK; SERVER-NEEDS.md 1).
- Plain SQLite (`SQLiteOpenHelper`) rather than Room: three tables, no annotation processing.
- The session key (NIP-46 client key) and bunker URL are encrypted with an Android Keystore AES
  key; the member's identity key never leaves the belfry's signer.
- Relay events are signature-checked before storage; seals always.
- Never render text from a URL; server errors are mapped to fixed messages by their `error` code.
- Every call has a timeout (UI-76, "Local first"): `core/net/Timeouts.kt` `HttpTimeouts` (connect 10 s, a whole API call
  20 s, a file `transferMs` = the outbox's upload limit by size). The shared `Relay.defaultClient()` has no call / read
  timeout (relay sockets live on it): every HTTP call goes through `fetch` / `bounded` / `boundedTo`, never a bare
  `newCall`. A timeout is an IOException → code `network` and our fixed words. No button waits on retries while offline
  (`MeetingGuests`: no connection ends at once); "no such …" only for the belfry's own 404, never for no connection
  (`RemoteEvent.words`, `unreachable`; asked again when `LocalStatus.online` comes back).
- Forms keep a draft on the device (`ui/kit/FormDraft.kt`: `rememberFormDraft(key) { restore }`,
  `draft.Keep(…)`, `draft.clear()` once sent; keys in `core/model/Drafts.kt` `FormDrafts`). A new
  create screen should do the same.
- A count badge is `CountBadge` (kit); never draw one inside an `IconButton` (it clips to a 40 dp
  circle) and never give one a fixed size (`BadgeShotsTest` renders them at font scale 2).
- A `BelfryTextField`'s test tag is on its frame, not on the editable node: tests type with
  `compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)))`.
- Channel info opens on a tab with `Routes.channelInfo(id, InfoTab.KEY_…)`. The Log's words are
  `core/model/ChannelLog.kt` (the web's `logItem`): a new kind of event gets its line there.
- Meetings, second pass (SPEC 19.63): a meeting opens mid with `MeetingFaces` (status marks:
  `MeetingStatus`, `World.meetingStatus`); "Host" is only its maker (`World.meetingRole` goes by
  `eventRole`, never `e.hosts`, which holds the belfry's admins); a host removes before the start
  (`Meetings.uninvite`) and checks in from `Meetings.checkInOpen`; its link is sent by
  `createMeeting(announce = true)`, not handed to the composer. The handle's ⌃ ⌄ are for every event.
- Meetings are Belfry events with three extra kinds of tags (`core/model/Meetings.kt`, SPEC
  19.23); `EventActions.edit` keeps them. Audio attachments play in `ui/chat/AudioPlayer.kt`;
  recording is `core/audio/` (rules, ADTS, the .m4a writer) + `app/.../rec/` (`Recorder`, the thin
  `RecordingService`) + `ui/chat/RecorderSheet.kt` (SPEC 19.25). Record ADTS, never MP4; the
  .m4a is made at posting. A change to `M4a.kt` must keep `tools/adts2m4a.py` and the fixture in
  step (run the script, check with ffprobe, replace `sample.m4a`).
- Several accounts (SPEC 19.24): `core/engine/Accounts.kt` (`AccountList`, slots, `StoreProvider`),
  `Onboarding.accounts / resume(id) / asAccount`, `AppState.switchTo / addAccount / adding`,
  the switcher `ui/shell/AccountsSheet.kt`, `LocalAccounts`. A session knows its `accountId` and
  `slot`; anything kept outside its `Store` must be named with `Slots.key(name, slot)`. One
  session is live at a time. Never rename the empty slot's names (`session`, `belfry.db`,
  `push-key`): they are what a single-account install has.
- Guest mode (SPEC 19.26, web b2e968b): a guest link with no account here goes straight in
  (`Onboarding.openInvite`, `AppState.openInvite`; the loading screen is `AppState.opening`, drawn
  over everything by `AppRoot` and cleared by the joined session's SignedIn when the groups relay
  answered or after 10 s). `GuestInfo.reading` (saved with the session) = read-only: every write
  passes `Session.guard()` (`send`, `enqueueSigned`, `uploadPicture`, the API writes,
  `apiCall(write = true)`); a new write path must call it too. A refused write sets
  `Session.joinAsked`, which `GuestJoinHost` (`ui/people/GuestJoin.kt`) shows as the Join sheet;
  `GuestBar` stands where the composer would be. Others' reading guests are left out in `World`
  (`Group.reading`, `readingOnly`, `readingCount`; `core/model/GuestMode.kt` has the fixed texts).
  Never auto-send anything from a `LaunchedEffect` without a try: `guard()` throws.
- The invitation scanner is `app/.../scan/` (CameraX + ZXing, no Play services); it only hands
  over what `InviteScan.read` (= `InviteLink.parse`) takes.
- Push (SPEC 19.19, collective-belfry docs/push.md): FCM data-only messages decrypted in
  `app/.../push/` (`AndroidPush`, `BelfryMessagingService`), the device key in `Secrets`;
  `core/push/Push.kt` reads payloads. Firebase is optional: the google-services plugin is applied
  only when `app/google-services.json` exists (CI / release.yml write it from the
  `GOOGLE_SERVICES_JSON` secret when set); `BuildConfig.PUSH` says which. The permission is asked
  only from Me → Notifications or a channel's bell, never at launch.

- Read state (SPEC 19.27, vectors/readstate.json): the pure rules are `core/read/ReadState.kt`
  (a port of the web's `core/readcore.ts`; change both together), unread counts `core/read/Unread.kt`,
  the sync `core/engine/ReadSync.kt` (store keys `read-state`, `read-state-remote`; publishes only
  after the community relay's EOSE, 3 s debounce / 10 s gap, `Session.flushRead()` on background;
  guests, guest mode and the demo keep it local). `Session.readState`, `markChannelRead`,
  `markThreadRead`, `markMentionsSeen`; `markRead(conv)` goes through it. DM reactions never count
  or move a mark. Screens mark only while `rememberReading()`
  (`ui/kit/Started.kt`, core `PaneShow`, vectors/read-on-show.json): at once when opened, a second after being uncovered or
  the app coming back, never while sliding; a conversation and a thread only with their last row in view.

- Self-update (#issues 2026-11-13): `core/update/AppUpdate.kt` reads GitHub's releases of this
  repository (only its `releases/download/` links, versions compared as numbers, drafts skipped,
  403/429 → wait 6 h); `app/.../update/Updater.kt` checks on every start in the foreground (at
  most hourly, Me → "Check for updates" turns it off), downloads the APK, checks the release's
  .sha256 (a broken download, not a security check: Android only installs an update signed with
  the same key) and commits it through `PackageInstaller` (`UpdateReceiver` opens the system's
  confirmation). Release builds only (`Updater.enabled`). `UpdateBar` stands at the top of Home,
  `UpdateRows` in Me. Only the version number is shown, never a release's text.
  Update goes through `Updater.tap` (`AppUpdate.installStep`): install when Android lets Belfry
  install packages; else `UpdateSheetHost` (in `AppRoot`) says why before it opens Android's
  "Install unknown apps" setting, and `Updater.resume` (every start) goes on once the person is
  back with it on (the release waits in the preferences: the app may be killed meanwhile); still
  off, no such setting, or the installer failed → belfry.sh/android in the browser (`AppUpdate.WEB`).

- Parity with the iPhone app (2026-11-17, branch `parity`; SPEC 19.28–19.35, PARITY.md's first
  table). Core: `model/Archive.kt` (deleted / archived, `GroupLock`, presence questions),
  `Charter.kt` (**`PlaceNames`: every display name of the town in one table** — only
  general → "Townsquare" now; never write them back), `Categories.kt` (SPEC 19.34),
  `MailInbox.kt` + `World.mailThreads` (SPEC 19.33; `FeedItem.MailThread`), `GroupRoles.kt`
  (19.29), `Membership.kt` (vouches), `Places.kt` (Home / Calendar / Groups), `net/Members.kt`
  (roles, membership, requests, directory, member links `JoinsAs`, guest apply, public charter /
  events, group delete), `engine/Members.kt` (`Session.members`: those calls with stored copies,
  the charter's actions, categories, archiving, group roles, check-in; demo answers). Admins of a
  group = latest 39001 ∪ creator ∪ admins by role (`Group.relayAdmins` = who may moderate on the
  relay). `Session` takes `placeNames` (the app sets `Onboarding.placeNames = true`; tests keep ids).
- App structure: `ui/shell/HomeScreen.kt` = the five places (`ShellState.place`, `LocalShell`),
  `ChannelDrawer.kt` = the Town drawer (`DrawerActions`; `wide` = the tablet column), `PlaceCounts`;
  `ui/places/` (Home, Calendar, Groups, Create sheet, My to-dos, Archived); `ui/chat/ChannelMenu.kt`
  (the pull-down as rows) + `ChannelHeader.kt` (subtitle, archived bar, deleted screen);
  `ui/info/ChannelPlaceScreen.kt` (`Routes.channelPlace(id, ChannelPlaceKey.…)`: the screens the
  pull-down pushes; `Routes.channelInfo` maps onto them); `ui/cards/MailThreadScreen.kt`,
  `EventParts.kt` (event levels, viewer, ticket, tabs, check-in); `ui/people/ProfileRoles.kt`
  (Role, In <group>, Add an agent); `ui/belfry/` (Belfry settings, charter, apply, welcome).
  `openChannel` always switches to Town (Android's choice; iOS pushes a chat outside Town);
  `Routes.chat(id)` pushes a channel with a back arrow (archived groups, links).

- Round 5 (2026-11-17, SPEC 19.36 / 19.37): buttons on messages are `core/model/Buttons.kt` +
  `World.buttons / buttonState` + `Session.pressButton` (published at once, never queued) +
  `ui/chat/MessageButtons.kt` (in `MessageRow`). Links: `core/model/Links.kt` (finder, in-app
  chat links, Markdown masking); `ui/kit/LinkText.kt` (`LinkText` for plain text,
  `rememberOpenLink` — every link tap goes through it). Outbox items with `Target.API` are queued
  HTTP calls (`path` + `body`, `Session.queueApi`); `World.failedSettings` drives the header's
  error mark (`SettingsFailedMark`). The pull-down's rows hide by `ChannelCounts.showsRow`.
- Accept / Decline on a request to join is instant and offline (UI-71, SRV-67; docs/membership.md): `MembersService.decide`,
  `decideAgent`, `decideGroupRequest` queue `Target.API` items (`Outbox.DECIDE_APPLICATION / DECIDE_AGENT / DECIDE_GROUP`) and
  never wait. A belfry or agent request's item is kind `Outbox.DECIDE_KIND` with `d` = `application:<id>` / `agent-request:<id>`
  (its own lane, never in `World.all`); the row leaves at once and a refreshed list leaves out every QUEUED one
  (`withoutQueued`), except a row the belfry marks `failed` (only `/applications` answers before its work; its failure wins). A group's is its 9000 / 9001 with `h` + `p` (shown at once); a refused one shows nothing, the request is
  back. `decided` / `not_found` / `in_already` / `no_request` count as sent (`Outbox.httpOutcome(…, path)`). `BelfryRequest.failed`
  (the belfry could not carry it out) is read; its mark waits for the board.
- Requests as rows (UI-78, ONB-84; Home canvas row "Accept / Decline are instant", note n-home-instant; the web's
  src/core/requests.ts + src/ui/Requests.tsx at chat effd96a / bca4d9e): every rule and word in `core/model/Requests.kt` (`Req`,
  `ReqKind`, `RequestText`, `World.personReq / agentReq / groupReq / waitingReqs / groupReqs`, keys `p:<id>` / `a:<id>` /
  `g:<group>:<pubkey>`). No buttons in a list: `ui/people/Requests.kt` `RequestRow` (a `SwipeRow`: right = Accept / "Let in" green,
  left = Decline red, long press = both) opens `RequestScreen` (`Routes.request(key)`: Accept / Decline, the error line's space
  kept). **A decision is held 8 s for Undo** (`MembersService.decide(req, approve, now)` → `held`, `undo`, `flushHeld` on
  `Session.background()`; `undoMs` is the seam): only when Undo lapses does it go to the outbox (the UI-71 calls; an event's
  request = its own 9000 / 9001). Accepted people show at once (`acceptedHere`, `kept-accepted`, a day; `AcceptedRow`: no mark while
  held, clock while queued, one tick once sent). A refused decision = its FAILED outbox item (`refused()`): the red ! line, Try
  again (`now = true`) / Discard (`discardRefusal`). The 👍 chip = `vouch(req, on)` (belfry: `POST /applications {vouch}`; a group:
  its 1985 label), long press `VouchWhoSheet` from `vouches_by`. `UndoBar` at the bottom of Members / Pending requests and inline in a group's Members
  tab. **A closed group's requests are its own stewards'** (MOD-9…11, Xavier 2026-12-09; server checkin.GroupState.own, 2c39e2a
  answers 403 `not_allowed` otherwise): `Group.ownStewards` = its maker (the 9007's author, or the `by` / card key when the groups
  key made it) + admins by role (latest 9000 `["p", k, "admin"]` / 9001); **never the relay's 39001** (zooid lists every belfry admin
  there). `World.runsClosed(g)` (an event's group too: its creator + co-hosts by role, never a belfry steward as such; EV-14, the lead
  2026-12-09, board home/members-pending-event; the guest list's Approve / Decline read `decidesFor(e)`) drives `groupRequestsFor`, a group `Req`'s `canDecide`, the pod
  screen's and the pull-down's "Asking to join". A belfry steward alone sees none. The other closed-group
  controls are narrowed too, below ("Two-part stewards"). Tests make me
  a steward with `DemoShots.makeMeStewardOf(id)`. Tests `RequestsUndoTest` (core),
  `RequestsTest` (app), pictures `RequestsShotsTest` (by hand).
- Stage 2, a request is a message (ONB-85 / ONB-86; open-belfry/server docs/join-requests.md; the web's src/core/joining.ts at chat
  14e6efc): the belfry posts each request as a kind 9 in group **`joining`** (`Joining.ID`), signed as the person; a list row's
  `event` (`BelfryRequest.event`) names it. `World.requestThread(id)` → `ReqThread` (members' 👍 still there = vouchers, never the
  asker's, a guest's or an agent's; `Joining.emojiOf`: "+" / empty = 👍, skin tones left out; other emoji = `others`; replies; the
  outcome = the groups key's 1985 `belfry/request`, anyone else's ignored). `personReq` takes it (`withThread`: the chip never below
  the list's count adjusted for my change). With a message, `MembersService.vouch` is my own 👍 (`Session.toggleReaction`, the
  outbox), `react` any emoji, `reply` a 1111 in `joining`. `joining` is never a place: **`Charter.hidden(id)`** (charter + joining)
  wherever the charter was left out; `GroupFilters` asks `#h joining` whole. App: `OtherChips` + `RepliesChip` in `RequestRow`,
  `RequestReplies` / `RequestReplyBox` ("Reply to ‹first name›"; none once accepted) and the outcome line (no Accept / Decline then)
  in `RequestScreen`. Demo: Lina's request (13) with Maya's 👍 ☕ and Tomás's reply. Not built: the person asking's side (the
  waiting screen's thread, `POST /apply/comment`, the 503 `proof`), groups' and agents' requests as messages (§7). Tests
  `JoiningTest` (core and app).
- One line and a list, and a group's request is a message (ONB-89, Xavier 2026-12-09: "When opening a request anyone should be
  able to chat about it… limit to one line with number of pending requests and introduce a separate view"; Home canvas v46
  home/members-pending-line, -request-post, groups/request-post, -thread, -empty): Members shows `PendingRequestsLine` ("N pending
  requests", none at zero) → `Routes.PENDING_REQUESTS` = `PendingRequestsScreen` (the info bubble, dismissed for good on the device:
  `PendingInfo`; the same `RequestRow`s; `UndoBar`). A group's `Req.thread` = `World.groupRequestThread(g, a)` on the person's own
  9021 (`ReqThread.group` / `kind`): reactions kind 7 with `k` 9021, replies 1111 with `K` / `k` 9021, by the group's members through
  the outbox (`MembersService.react` / `reply` use `t.group` / `t.kind`). A vouch stays the 1985 label: in a group that asks for
  vouches the 👍 chip is the label and 👍 reactions don't count again; elsewhere 👍 is a reaction like any other. **Every member of a
  closed group sees its requests** (`groupRequestsFor`) and they count (`groupRequestCount`); only its own stewards decide
  (`canDecide`, `runsClosed`): a member's row only opens. The pod screen's "Requests to join" and the pull-down's "Asking to join ·
  Review" stay for those who decide. The person asking sees no replies on a group's request (nothing on the server). Agents'
  requests as messages: no go. Tests `GroupRequestThreadTest` (core), `RequestsTest` (app), pictures `RequestsShotsTest`.
- Two-part stewards (docs/checkin.md "Who runs a closed group", MOD-9…11; the lead's go 2026-12-09; Home canvas v49
  groups/steward-outside, -outside-hold, -outside-delete, -none): every rule and word in `core/model/Stewards.kt`. **Run controls
  read `World.runs(g)`** (a closed group, not an event's: its own stewards only; elsewhere `canAdmin` as before): Settings (the
  pull-down's row, `SettingsPlace`'s form, channel info's ⚙), announcing, the pod screen, a profile's role, the card section, the
  shared inbox's answers. **Safety controls read `keepsSafe` / `mayDeleteOthers` / `mayRemoveFrom`** (its stewards and the belfry's;
  never its creator removed). `stewardOutside(g)` = a belfry steward in a closed group they don't run: no Settings row; under the rows
  `StewardOutsideSection` (`ui/chat/StewardOutside.kt`): "No steward left" + Appoint a steward (only on `POST /group-powers`'s
  `appoint`, `MembersService.groupPowers`; the pick = `setGroupRole(… ADMIN)`), "As a steward of <community>" with Remove someone (→
  Members), Archive, Delete (greyed once anyone wrote), and who runs it. Their hold menu: Message <name>, Copy text, Copy link,
  Delete. Like anyone outside, they read only and get the Ask to join bar (`needsJoinBar` / `readOnlyClosed` go by `runs`; Xavier
  2026-12-09: a belfry steward applies like anyone). Deleting someone else's message (any steward) = `Session.deleteOthersMessage` (`/message-delete {channel, id}`, a queued
  call keyed `message-delete:<id>`, `deletingMessage`; the demo's belfry publishes the 9005), asked first (`chat.deletingOthers`,
  `StewardText.deleteTitle`). Not built: a card's retire for a belfry steward outside a closed group (its section is in Settings).
  Tests `StewardsTest` (core and app).
- An invitation to co-host, the invitee's side (docs/checkin.md "Inviting a member to co-host"; the lead's go 2026-12-09; Events
  canvas events/cohost-banner, -accepted): `me.cohost_invite` of `GET /events/<link>` → `ApiMe.cohostInvite` (`CohostInvite`: id,
  the inviter's name, at); words and refusals `CohostText` (core/model/Events.kt). `EventsService.cohostInvite(e)` (none once answered
  here: `answeredCohost`), `answerCohost(e, accept)` (`POST /events/<d>/cohost-invites/answer`, never queued; the demo writes the
  groups key's 9000; `demoCohostInvites` is the demo's belfry). App `ui/cards/CohostBanner.kt` under the event's when and where (mid
  and full): Accept · Decline lock each other while working, Ignore only hides it on this device (`CohostIgnored`, per invitation
  id); after Accept "You're a co-host". The banner asks the belfry for the event once (`fetch(e.link)`), and shows on an event
  this device only knows from the belfry too (an invitee outside the event's group; the lead 2026-12-15). Every pending invitation:
  `GET /me/cohost-invites` (server 167051e) → `PendingCohost.list` (field by field; a bad id or d drops the entry) →
  `EventsService.cohostInvites`, asked by `refreshCohostInvites()` at start, on wake and back online (not a guest, not offline; a
  refusal keeps the list); one answered here leaves it at once; the banner falls back to it while the event's own read is missing.
  A push with `#/events/<link>` (cohost_invite, event_invite) opens the event (`PushOpen.Event`, the link checked by
  `EventLinks.isLink`); `cohost_invite` has its own notification channel (`PushChannel.COHOST`). On screen (Events canvas v24, redrawn
  on Xavier's comment 2026-12-15: events/cohost-cal-many, -list, -list-swipe, -list-undo, -list-open; `ui/cards/CohostInvites.kt`):
  **no line on top of Calendar**; Calendar's Invited filter = `InvitedList`: "To co-host · N" (`CohostRow`s) then "Invited · N" (EV-4
  event invitations, `World.invitedBy` = who and when), each soonest first, no week strip. Invited's tab carries the number of
  invitations not shown yet (`InvitedNew`, co-host `c:<id>` + event `e:<coord>` keys; `EventsService.invitedSeen` /
  `markInvitedSeen`, store `invited-seen`, per account; opening Invited marks what it shows), the bar's Calendar a dot
  (`PlaceItem(dot =)`), the menu's Calendar row the number (`PlaceCounts.invitedNew`). Rows with no buttons (UI-78): a tap opens
  the event; a co-host row swipes right Accept / left Decline = `EventsService.holdCohost` (held 8 s, `cohostHeld`, `undoCohost`,
  `flushCohostHeld` on `Session.background()`, then the same answer as the banner; a refusal puts the row back with
  `cohostRefused`), `CohostUndoBar`. **Ignore is the device's**: `CohostIgnored` (one StateFlow per app, prefs `cohost`) is read by
  the banner and Invited; `CohostText.shown` filters. Words in `CohostText`. Not built: -list-byperson, home/today-cohost* (wait for
  Xavier), events/cohost-dm, invite-page, invite-cohost*. Tests `CohostInviteTest` (core), `CohostBannerTest`, `CohostInvitesTest`
  (app), `PushTest.anInvitationOpensTheEvent`, pictures `CohostShotsTest` (by hand).
- The person asking's side (docs/join-requests.md §2, §4; the web's direct.ts / Join.tsx at chat 14e6efc): `/apply/status`'s
  `thread` → `WayIn.ApplyThread` (`threadOf` / `commentOf`, field by field, names only) on `Outcome.thread`; `WayInPending` shows
  it with `ApplyThreadView` (emoji counts, "N replies", "You" for mine, a reply box). A reply = `WayInApi.applyComment(text,
  clientId)` (`POST /apply/comment`; one client_id per reply, the same on a retry, a new one once sent; refusals in our words,
  `WayIn.commentRefusal`). The 5 s poll refreshes the thread. A 503 with a `proof` on `/apply/verify` = `Screen.AGAIN_WITH_PROOF`:
  `WayInFlow` sends the form it kept (`SentForm`) to `/apply/start` with that proof, once; never the code again. Not a queued call
  (applying is not safe twice). Tests `WayInThreadTest` (core), `ApplyThreadTest` (app), picture `WayInShotsTest.pendingThread`.
  The pending screen goes on by itself (`WayInFlow`): an ask of `/apply/status` is never cut short (the session comes once), a
  session that couldn't be opened is tried again 5 times, and no answer or somebody else's page changes nothing. Test
  `PendingApprovalTest` (app). With an account open it comes back over the app at the next start (`AppState.pendingAgain`); left
  with Back (`Onboarding.pendingAside`) it is a row under the accounts (`AccountsUi.pendingAt`),
  and the app asks `/apply/status {"peek": true}` at once, every minute and on return (`AppState.peek`), ONLY where belfry.json says
  `apply_peek`: an older belfry would hand the one session out.
- The app never opens `#general`: the belfry does (a relay may only not show the channels yet). `Outbox.opensGeneral`: what
  versions up to 0.29.6 queued for it is dropped at start.
- §25, where an unencrypted copy leaves (`Session.plainGate`, `GuestFreshTest`): judged at its turn AND right before it goes, after every
  wait (`publish`'s gate: the connection, the relay's sign-in); it waits while the belfry's format or the signer's answer is missing.
- Two sessions on one store lose what the old one writes: end the old one first (`AppState.reopenAsMember`), and what moves a message
  between kept lists goes through `Host.takeOut` (whole, or not at all once closed). `Session.finishWrites()` (nothing new is taken,
  what is being written ends), then `stop()` (nothing is written any more: `Host.whileOpen`), then the next session is made. A private
  message, reaction or to-do is kept only once it is queued or held (`DirectMessages.unqueued`).
- ENC-114: a private group never becomes public again: `Actions.groupMeta` keeps it, `GroupJoin.choices`, 409 `always_private`.
- Kept lists (UI-72 "Local first"): what the belfry answers to a read a screen draws from is kept in the session's `Store`
  (per account already: no `Slots.key`) and the screen shows it at once, refreshing behind it; a refresh with no answer keeps
  it silently (an error shows only on an empty screen). `core/engine/Kept.kt` holds the keys and writes each list in the
  belfry's own shape, read back through the same parser (bad JSON = nothing kept; never a token, code or ticket):
  `kept-requests` / `kept-agent-requests` (`MembersService.requests` / `agentRequests`: stored after `withoutQueued`, again on
  each decide / vouch; a refusal `not_admin` / `not_vouching` / `not_here` stores empty, `REFUSED_FOR_ME`), `kept-sessions`
  (`Session.keptSessions`, `Enc3View.keptSessions`), `kept-my-agents` (`keptMyAgents`), `kept-remote-apps`
  (`RemoteAppsService.apps` starts from it), `kept-mail-forwards` (per channel, `keptMailForward`), `kept-group-cards` (per
  group, `GroupCardService.kept`), `kept-public-events` (without `me` / `viewer`), `kept-remote-events` (an event read by its link through the belfry's API, `EventsService.fetch`; without `me` / `viewer`, 100 kept, forgotten on 404 / members only: offline it opens from here, "No connection" only for one never read here), plus the older `public-charter`
  (`keptCharterToApply`), `notif-settings` (`keptNotificationSettings`) and `follows` (`keptFollows`). `KeptAnswer(value)`
  tells "none" from "never read". Not kept: the check-in attendee list (ticket codes; live at the door). A new read a screen
  draws from gets the same: a `kept-…` key, a `kept…()` reader, the copy stored on each success. Tests `KeptListsTest`.
- Local first (UI-72…76, open-belfry/server docs/requirements/ui-rules.md): an action that needs the belfry is recorded at once and
  sent from the outbox as a queued call: `Session.queueCall(path, body, key, h?)` = a `Target.API` item of `Outbox.CALL_KIND`
  (never in `World.all`), `d` = KEY (its own lane; a newer call for the same KEY replaces one queued or refused;
  `OutboxItem.callKey`), with `h` it is one of that channel's settings (`World.failedSettings`, the header's mark). What an answer
  brings is taken in `Session.callDone` (`/username` → my kind 0's `nip05`; `/mail-alias` → `MailAliasService.took`); a refusal
  something else can do instead in `callRefused` (an older belfry without `role: removed` → my own 9001). Refusal codes:
  `Outbox.refusalCode`. Built on it: `Session.claimUsername` / `pendingUsername` (Edit profile and Me save the rest at once;
  `UsernameRefused` shows a refusal), `MailAliasService.queueSet` / `pending` (channel Settings' Save no longer waits for the
  address), `MembersService.setGroupRole` / `removeFromGroup` / `pendingGroupRole` / `refusedGroupRole` (the profile's "In <group>"
  shows the new role at once). The visible pending-value pattern (the new value under the old one with its tick) waits for the
  "Local first" canvas.
- Queued since the lead's go (2026-12-05), each recorded at once in its kept copy: `Session.setNotifications` (key per switch /
  channel, the answer kept with what still waits on top), `setFollow` (`/me/follows` at its usual place; key `follow:<channel>`),
  `renameAgent`, `MembersService.setMembership` (`tookMembership`), `GroupCardService.retire`, `RemoteAppsService.disconnect`.
  Held as waiting calls on the lead's word until the canvas's clock mark: an agent's `reads`, revoking a session / removing a
  device, `/admins`. Not queued (not safe twice, or only the belfry can make it): invite links, applying, mail-forward set /
  resend, meeting guests without e-mail, guest save, card claim, roles create / delete, agents add / remove.
- `client_id` (docs/retries.md, SRV-69, server 0f668f9): `Session.sendApi` adds `Outbox.clientId(localId)` (the same on every
  try) to the body of a queued call whose path `Outbox.takesClientId` (the doc's list of writes only; never a path that also
  reads, never a call that sets a state, never a code step). 409 `in_progress` = try again later (`Outbox.httpOutcome`).
- A pass reads each item again at its turn (the lead, 2026-12-08; `vectors/outbox.json` from belfry-ios ee06571, copy as is):
  `Outbox.run(current =)`: gone from the store = skipped; changed = sent as stored; taken out while being sent and that try failed =
  kept nowhere; sent anyway = sent (the log says so). Every drop from the outbox (`discard`, `queueCall`'s replace, a DM's
  Discard) and the flush's write-back run under `enqueueLock`; the write-back touches only items still in the store.
- A relay's refusal of an event is said in fixed words chosen by its OK prefix (`core/outbox/RelayRefusal.kt`, the web's
  words, the lead 2026-12-10): duplicate / restricted + auth-required / invalid / rate-limited / blocked, else "Refused by
  the belfry"; a 9007 that exists "A group with this name already exists". Used by the send details' step, "Last attempt" and
  the sync log; the relay's own text only in Copy details (`SendWhy` "Its words").
- Devices added without a prompt here (sealed.md §5.2 2a) are ONE bubble (`AddedDeviceCards` → `SessionsOpenedBubble`, board
  messages/encryption-sessions-opened, web AddedBanner): newest first, a line per device, "Manage your sessions ›" → Devices,
  × = `Encryption.addedAllWereMe(ids listed at tap time)` (one 8563 each), said in words under the lines. Not on Devices itself.
- The sync log (UI-75): `core/outbox/SyncLog.kt` (`SyncLog`, `SyncRecord`, `SyncState`, every word in `SyncWords`: never content,
  a relay's reason only as fixed words) → `Session.sync` (newest first, 500 kept, store `sync-log`, saved at most every 5 s).
  Fed by `Session.rebuild` (every new outbox item: waiting), the flush (sent / confirmed, refused, retrying), `discard`
  (cancelled), `addToLog` (received, batches within 10 s merged) and the day rule: a change to a state queued over a day ago
  (`Outbox.tooOld`: `/group-meta`, `username`, `mail-alias:`, `group-role:`) is dropped, not sent. Receipts are never recorded.
  Try again / Cancel on a record = `Session.retry` / `discard` with its id (`SyncRecord.open`). The screen waits for the canvas.

- Round 6 (2026-11-18, SPEC 19.41 / 19.42): `core/model/Round6.kt` (visibility with periods,
  closed channels, `NotifyChoice`, proposal options / turnout / versions); `ui/info/NotifySheet.kt`
  (the pull-down's one row that opens a sheet); `ChannelSettingsForm` = Who can read it;
  `JoinBar` / `ApplySheet` for closed channels too (`needsJoinBar`, `readOnlyClosed`);
  `MailThreadScreen` (since one shape, SPEC 19.53: `MailLevel` three states, Reply all icon → `MailComposeSheet`,
  internal drafts, automatic Answered via `Session.answerOnDelivery`; no Reply / Comment switch);
  `ui/cards/ProposalTop.kt` inside `ChannelScreen` for proposal chats (`proposalStart`).
  Screenshots `R6ShotsTest`. Demo: closed `Demo.TOOLS`.

- No link (2026-11-18): signed out = `ui/signin/NoLink.kt` `SignedOutFlow` (Find → the belfry's
  Welcome → Log in / Apply / invite code → Thank you); `ApplyForm` + `BelfryApi.applyToJoin` /
  `plainPost` (core `net/Members.kt`), `Onboarding.charterFor / applyTo`. Closed requests:
  `Session.members.decideGroupRequest` (`POST /group-requests/decide`; the demo writes 9000 / 9001).

- About Belfry (2026-11-18): the account switcher's last row → `ui/shell/AboutScreen.kt` (version,
  `UpdateRows`, belfry.sh, the belfry of Belfry: switch to an account there, else `ApplyFlow` for
  belfry.sh through `AccountsUi.discover / charterOf / applyTo`). The updater downloads a newer APK
  ahead on an unmetered connection (`Updater.prefetch`), so Update opens the installer at once. The
  drawer has no search field (search is in each channel's header).

- Connections (SPEC 19.50, 2026-11-21): `core/net/Connections.kt` owns the session's sockets (groups,
  main, the signer's `BunkerSigner.relay`); `Session.wake / background / setOnline / sendNow /
  diagnostics`. `Relay.publish` asks a quiet socket first and drops one that gave no `OK`
  (`probeMs` / `sendQuietMs` are test seams). The outbox holds back by lane (`Outbox.lane`), not
  by relay. `SendTrace` = `Session.sending` (the lines under unsent messages, `rememberSendLine`)
  and About Belfry → Diagnostics. A new socket for a session goes through `Connections.add`.

- Sends that don't go (UI-66 / UI-69; Messages canvas v14 messages/send-*): the outbox's retry and classify rules are
  unchanged; only what people see changes. `SendState` (core/outbox/SendTrace.kt): a try has 30 s (`TRY_MS`; an upload
  2 min or 10 s per MB, `uploadMs`; the lead's ruling for the three apps, 2026-11-30), and after a try past it, two tries that did not go (`GIVE_UP_TRIES`), or 30 s with nothing working on it, the
  send counts as "Not sent" (the red ! mark, below) and stays so until Try again (`SendTrace.restart`) even while the outbox goes on
  in the background. `SendProgress` carries the facts (tries, round, first / this try's times and words). Why = `SendWhy`
  (core/outbox/SendWhy.kt; `Session.sendWhy` / `dmSendWhy`; `SendWhy.scrub`: details never carry the text, keys, ids,
  addresses or links). A plain item keeps the event it was first signed as (`OutboxItem.signedOnce`): every later try
  publishes that same event (never for a private group's format-3 writes, nor device-signed events). E-mail out:
  `MailOut` / `DmSnapshot.mailState` / `MailConfirm` ("Sent to the belfry, waiting for its answer" → 2 minutes with no report →
  "The belfry did not confirm"), `Session.retryMail` (the kept events again, same ids) / `discardMail` (warns first).
  `rememberSendLine` (app) still decides when a send counts as "Not sent"; no screen shows those words any more.

- Sending shown with ticks, step 1 (MSG-80…MSG-89; receipts.md §1, §4; Messages canvas messages/ticks-*): under each of MY
  messages (DMs, private groups, channels, Notes, e-mail; never cards, activity lines or others' messages) one mark after
  the time, no words: clock (not accepted by the relay yet) · one grey tick (the relay said OK) · two grey (delivered; for
  now only an e-mail whose 7679 says delivered) · first / both blue (read / opened: nothing feeds them yet) · red ! (UI-66's
  "Not sent": refused, past its time, never offline; a DM refused for good; an e-mail reported failed). An e-mail the belfry has not
  confirmed 2 minutes after the relay took it stays at one tick (the lead, receipts.md 439d45b): its Delivered step keeps its
  label, greyed, with "The belfry has not confirmed yet" under it, and Try again (the same events, `Session.retryMail`) and Discard (warns first). Notes: clock, one tick or !. An e-mail at one tick is titled "The belfry got it"; the Connection row shows only for
  a message not at the belfry yet. The rules and every word are pure core: `core/outbox/SendMark.kt` (`SendMark`,
  `MarkFacts`, `Recipient`, `SendMarks.of / label / title`) and `SendDetails.kt` (`DetailsFacts` → `SendDetailsBuilder.of` →
  steps, the second group Tries / Last try / Connection only after an error or tries, People / Recipients, whether Try
  again / Discard / Copy details show; `SendDetailsText` holds the words; refusals in plain words via `SendDetailsText.refusal`,
  scrubbed like `SendWhy.scrub`). Receipts (step 2/3) only have to fill `Recipient.deliveredAt / readAt / receiptsOff`,
  `MarkFacts.receiptsOn` and `large`. App: `ui/chat/SendMarks.kt` (`SendMarkGlyph` = the board's SVG paths, `SendMarkButton`
  = the only tap target, small glyph, Compose widens its touch area to 48 dp; `MailDiscardConfirm`), `ui/chat/SendDetailsSheet.kt`
  (`SendDetailsSheet` / `SendDetailsContent`, `connectionWords`), `ui/chat/ChannelSendMark.kt` (in `MessageRow`: after the
  time, or at the end of a grouped row), `ui/people/DmSendMark.kt` (`rememberDmMark`, `DmSendMark`; the bubble fades to .6 on
  clock / !), the shared inbox's `SentMailBar` and `MailSendMark` in `InboxReply.kt` (also on the sent card, `SentMail` in
  `MailThreadScreen`: the card's `["email-id", id]` = `MailItem.emailId`; `core/dm/MailMarks.facts` shows a mark only where
  this account has a report or a send for that id, so only on the sender's devices). Try again counts taps (`SendTrace.tappedTryAgain`,
  `Session.triesByYou`; e-mail: `MailOut.tries - 1`); `Session.tryAgainDm`; MSG-82: a DM with no send job left is written
  again on Try again (`DirectMessages.canRetry`; a file or e-mail without one offers only Discard). `Report.at` = the
  report's created_at. Tests `SendMarkTest`, `MailMarksTest`, `MailOneShapeTest` (core), `SendFailuresTest` (app), pictures `TicksShotsTest`.
  Receipts and the setting: step 3, below.

- Receipts, step 3 (receipts.md on open-belfry/server main: b3c1fc5, c8b006a, 439d45b; MSG-80…89): the pure rules are
  `core/receipts/Receipts.kt` (`markFor`, `receiptOf`, `merge`, `movesForward`, `triggers`, `conversation`, `hideWaitingCopy`,
  `recipients`, `Seen` = per author the values and when each was first reached), a port of the web's `src/core/receiptscore.ts`
  (open-belfry/chat): change both together. `vectors/receipts.json` is the web's file byte for byte (never edit it; a new copy =
  update the sha256 pinned in `ReceiptsVectorsTest`, which also checks every `marks` case through the step-1 `SendMarks`).
  Reading (always on): 38576 on the groups relay only for the set of receipts.md §2 (`receipts/ReceiptWatch`: the channels on
  screen — `WatchReceipts` in `ChannelScreen` / `ThreadScreen` → `Session.watchReceipts` — plus those where my newest message
  or my newest thread reply in some thread (9 / 1111, the lead 68f798d) of the last 7 days is not blue yet; never over 100 members): ONE subscription `receipts` with `{kinds:[38576], "#h":[…]}`,
  re-sent only when the set changes (`ReceiptWatcher`), none when it is empty, looked at again after each rebuild (at most once
  a second); a channel opened whose receipts aren't known yet is asked once (`queryAuthed`). A private group's opened 8576
  comes through the log; a people conversation's 8576 rumor through `DirectMessages.receiptRumor` (NIP-17, sealed, 8572; its p
  set + author must be an existing conversation, never Notes; never a message) → `Session.receiptBook` (`engine/ReceiptBook.kt`,
  store `receipts-seen`, places `g:<group>` / `d:<conv>`, the highest values ever seen; who counts is decided where it is read:
  `receipts/ReceiptPeople.kt` — members only, never reading guests, more than 100 = none; agents never in a group or channel,
  but in a people conversation whose other participants are all agents they count like people: MSG-109, `Receipts.counted`,
  `AgentReceiptsTest`). E-mail: 8577 opened reports
  in `DirectMessages.checkOpened` (with every `checkReports`; `DmSnapshot.opened`), a 7679's "Not delivered to a@b: …" lines =
  per-recipient refusals (`ReceiptPeople.email` / `reasonsIn` → `Recipient.reason`, `MailMarks.facts`); a refusal reads in
  plain words first, the server's in parentheses (`outbox/SmtpWords`: full / address doesn't exist / refused; on the step and
  in the Recipients rows). The marks and sheets feed `Recipient` (`deliveredAt`,
  `readAt`, `receiptsOff`, `writes` → "Not picked up yet" 2 minutes after the belfry took it, `SendDetailsText.NOT_PICKED_UP`).
  The sheet lists People only once the message is at the belfry (never on the clock or a failed one: a channel's every
  member as "Waiting" pushed Try again / Discard below the sheet's fold, where a test's click missed them).
  The setting: `engine/ReceiptSettings.kt` (30078 `belfry:settings`, NIP-44 to myself through the signer, unknown keys kept;
  guests / demo: device only) → `Session.readReceipts` / `setReadReceipts`, Me › Privacy (`PrivacyScreen`, words
  `ReceiptsText`); off = my writers send `["read","off"]`, my 1301s carry `["receipts","off"]` (`DirectMessages.receiptsOff`),
  no blue on my messages. Writers (`engine/SessionReceipts.kt` + `ReceiptWriter`: 3 s debounce, 10 s per place, 1 s between
  places, never equal to the last sent, kept in `receipts-sent-groups` / `receipts-sent-dms`; triggered only by others' 9 / 1111
  of the last 7 days and my reading): the group writer (38576; a private group: 8576 with `h`, sealed like its messages) and the
  people writer (`DirectMessages.sendReceipt`, nothing while held), **both behind `receipts/ReceiptGates`**: `groupWriter` ON
  since 2026-11-30 (the lead: verified live, receipts.md §8, server 164c5dc), `privateWriter` ON since 2026-12-04 (the 8576 gate lifted on
  Xavier's word; iPhone's `vectors/receipt-copies.json`, byte for byte, pinned in `ReceiptCopiesVectorsTest`): the only switches to flip
  (one commit turns either off). A receipt never makes a key (`Enc3.encryptPeople` / `Enc3Groups.seal` `newKey`), a private group's
  8576 carries no thread entries and is never sent in the clear, and a receipt in the outbox (`OutboxItem.isReceipt`) is silent: no
  trace, no mark, in no count, dropped when refused or after `Outbox.RECEIPT_TRIES` (20, as iPhone) tries (`PassResult.dropped`). Every 38576 carries `d` and `h`, equal (`Receipts.groupPlaceTags`); a 38576 whose `h` is missing or
  differs from its `d` is ignored (`Receipts.groupCopyCounts`, §2). Tests `ReceiptsVectorsTest`, `ReceiptsEngineTest`
  (writers with the gates on), `MailMarksTest`, `SendMarkTest`, `ReceiptWatchTest`; pictures `TicksShotsTest` (`setting`, `channelReadBy`).

- Typing indicators (SPEC 19.51, docs/typing.md): pure rules `core/typing/Typing.kt` (`TypingSender`
  when to send, `TypingBoard` who shows, `TypingState.who`), `engine/SessionTyping.kt` (subscriptions,
  ephemeral sends, `GiftWrap.wrapEphemeral`; typing events never reach the log: `Relay.onEvent` hands
  them over first). `Session.typing / watchTyping / typed / typingCleared / typingSent / sendTyping /
  showTyping` (demo and tests). App: `Composer(typingPlace =)`, `ui/chat/TypingLine.kt` (`TypingLine`,
  zero layout height, drawn over the feed: the writers' pictures (`faces`; none in a person's conversation) and a
  dots bubble, the words only spoken; `ChannelTyping`, `WatchTyping`), `ui/people/PrivacyScreen.kt` (`TypingSetting`, per device).
  The words are "writing…" (boards messages/writing-*, iOS 369cebe): `Typing.writing` ("Lina Moreau is writing…", "Lina and
  Ben are writing…", "3 people are writing…") in a channel's header in place of its counts (`channelWriters`, `writingItems`:
  the lead's blue, semi-bold), "writing…" under a person's name in a DM header and in the Messages row (a group's row:
  "Lina is writing…"). `Typing.line` keeps the shared vectors' "typing…" words (vectors/typing.json; iOS keeps them too).
- Messages filter (boards messages/filter-*): `MessagesFilter` All · Agents chips (`rememberSaveable`), `agentsOnlyConv`
  (every other person an agent, not e-mail, not Notes), my agents with no conversation as "No messages yet" rows, "No agents
  yet" / "Add an agent" (`AddAgentDialog`) for who may add; the "Agent" chip on a 1:1 row with an agent (`agentPeer`).
  Tests `MessagesFilterTest`, pictures `MessagesFilterShotsTest`.
  MSG-43: in a private group (`Group.isPrivate`, any write format, or `privateNow`) no 20100 is sent, asked for
  or shown (`SessionTyping.private`; `PrivateTypingTest`), nor a 21059 in a format-3 or version-1 sealed people conversation.
  Format 3 (typing.md §7 @a7f508c, SPEC 19.51): kind 28572 = the 20100 rumor framed as an 8572 (`core/enc/EncTyping.kt`,
  port of the web's `peopleTyping / groupTyping / readPeopleTyping / readGroupTyping`): people, one copy per OTHER person
  by one-time keys (`p` + `d` alias), community relay; a private group, one event by my account (`h` + `d` = K), groups
  relay. **Only under a key already held that a message would use now** (`Enc3.typingPeopleKey`, `Enc3Groups.typingKey`:
  from what the device knows, no read on this connection, never a new key, never one whose envelopes aren't out); readers
  open only with a held key (`Enc3.keyByAlias`, `Enc3Groups.heldKey`), accepted as a message (a wait is a drop) + 10 s.
  `SessionTyping.way` picks clear / encrypted / none; `#p` 28572 rides the `typing-dm` subscription (with format 3),
  `#h` 28572 the `typing` one for private groups on screen. Never the outbox. `vectors/typing-encrypted.json` is the
  web's file byte for byte (sha256 pinned in `TypingEncryptedVectorsTest`).
- The menu's Notifications row (`bellIcon`) always draws the stored level (Xavier 2026-12-07,
  iOS SPEC 19.73): filled = `all`, struck through (`BelfryIcons.BellOff`) = `off`, outline = the rest; `ChannelBellTest`.

- One shape, the to-do (SPEC 19.54): `core/model/TodoShape.kt` (due labels, `Actions.setTaskDue` = the
  author's 1010 keeping every tag, `World.todoLines` the conversation's words, `todoNeedsMe`, `todoDescription`);
  `Task.due` / `doneAt` read in `World.readTasks`. App: `ui/info/TodoScreen.kt` (`TodoLevel` tiny / mid / full,
  `DueSheet` with Material pickers). Screenshots `TodoShapeShotsTest`.
- To-do assigning (IOS-31; To-dos canvas v6 todos/todo-screen-iphone*, list-swipe-iphone*; wire format SPEC 19.39 / 19.40
  unchanged): words and rules in `core/model/TodoAssign.kt` (`TodoAssign.buttons`, `todoOnItLine`, `todoPeople`). `TodoScreen`: `WhoIsOnIt` under the header (every level), ⋯ `TodoOverflow` = Unassign / Delete,
  the description through `MarkdownText`. A row's swipe: `TodoSwipeRow` (CH-112). "Claim" is no longer a word on to-dos. Tests `TodoAssignTest` (core and app),
  pictures `TodoAssignShotsTest`.
- A done to-do (CH-87; To-dos canvas todos/done-android): `TodoScreen` shows `DoneCard` (who marked it done, "Did it on Friday,
  Nov 27") where `WhoIsOnIt` stands, no assign buttons, no Unassign (⋯ = Reopen / Delete), no due date; it opens Full: What we need,
  `TodoTimelineList` (newest first, "Friday, Nov 27 at 18:20"), the source row, then Discussion = comments only. Every rule and word in
  `core/model/TodoTimeline.kt` (`TodoTimeline.of` from the 2100 + 2101s + the author's 1010s, `World.todoTimelineLines`, `todoDoneBy`).
  The list's swipe and its accessibility actions were already off on done rows. Tests `TodoTimelineTest` (core), `TodoDoneTest` (app).

- Faces of e-mail correspondents (SPEC 19.60, canvas home/messages): `core/model/MailFace.kt` (hash, initials,
  colour, cache times) + `ui/people/MailFaces.kt` (`MailFaceView` with the envelope corner, `MailFaceCache`:
  `<api>/avatar/<hash>` in the cache dir). `ConvFace` uses it for e-mail threads. Screenshots `MailFacesShotsTest`.

- Groups: open, closed, private (SPEC 19.61): `core/model/GroupJoin.kt` (the three choices, their tags,
  `hides` — a Private group I'm not in is left out of `World`'s group index, so of everything; its 9021s
  are dropped), `ui/cards/NewGroupScreens.kt` (`CreatePodScreen` = New group in two steps, the face grid;
  `GroupJoinChoices` also in a group's Settings). Screenshots `GroupsShotsTest`. Demo: `Demo.POD_PRIVATE`
  (I'm in), `Demo.POD_SECRET` (I'm not: must never show).

- A channel's Settings (SPEC 19.62): Xavier's order in `ChannelSettingsForm` (Pin through its `pin` slot,
  `ui/shell/ChannelPinSettings.kt`); Posts = `core/model/ChannelPosts.kt` (`accepts` + the old `posts`);
  the channel's address comes from the belfry (`Session.mailAlias`, `core/net/MailAlias.kt`) into
  `WorldContext.mailAddresses`: read addresses through `World.mailAddress` / `mailLocal`, never build one.
  Screenshots `ChannelSettingsShotsTest`.

- Sealed, the waiting view and "It was me" once (SPEC 19.64; sealed.md §5.2 step 2b; canvas Messages v5): a device
  not added yet names who can unlock (`SealState.unlockers`, session names kept in the store for offline;
  `core/model/Sealed.kt` `Unlockers` + every word in `SealedText`, wording not final), says "Asked … · waiting"
  (`SealedEngine.lastAskedAt`, kept in the notes) and never mentions Allow; `WaitingLines` / `AddedHereBanner` /
  `WaitingKeysLines` in `ui/people/Encryption.kt`. Kind 8563: `Sealing.confirmRumor` / `acceptConfirm` (pure, the
  vectors' `confirm` section, `tools/sealed_confirm_vectors.py`), `SealedEngine.addedWasMe` sends it (owed until
  sent), `receive` settles it before anything else: an 8563 never reaches `DirectMessages`.

- Notes to myself (SPEC 19.66; docs/one-shape.md "Notes to myself"; canvas messages/notes-list, one-shape/notes-*): the
  conversation whose only participant is me (`n:<me>`, one `p` = me), always the first row (`DmSnapshot.messagesRows`,
  `NotesRow`), never unread. Words and the `p` rule in `core/model/Notes.kt`. Sealed without `ready` and never the old
  way on a device that can seal (`SealedEngine.planHere`, `makeChain`; held as `DirectMessages.NOTES_CHAIN` = "Sending…");
  `NotesLine` in `ConversationScreen`. Vectors `sealed.json` → `notes` (`tools/sealed_notes_vectors.py`), `NotesTest`,
  `NotesShotsTest`. Demo: `EncryptionService.demoNotSealed()` for the unsealed look.
- No "Not sealed" mark under a message (Messages canvas v34; Xavier 2026-12-07: "It should always be sealed. So remove that."):
  `Dm.notSealed` / `Seal.isNotSealed` are still read but drawn nowhere; `NotSealedMark` only says "Not encrypted" (§17.2, `Dm.clear`).
- In a one-to-one conversation only my own device lines (Messages canvas v35; ENC-26, the lead 2026-12-07): no amber
  "<name> signed in on a new device…", no "<name> added / removed a device". `ConversationScreen` keeps a `DeviceNotice`
  of someone else only when the conversation has more than one peer, so the share sheet opens only from a group. The group boards (Encrypted canvas v49) are DRAFT: not built.
- Version-1 sealed words (Messages v41; the lead 2026-12-07: words only, v1's sending and key hand-over never re-opened):
  held = `DmSnapshot.HELD_LONG` "Not sent yet: the belfry can't be reached."; a participant with no chain head stays held,
  `heldDevice` "Not sent yet: <name> can't receive encrypted messages yet." (ENC-29); Allow from a device without the key
  keeps waiting, `SealedText.allowWaiting(holder)` "Open Belfry on <device> to finish." (several: "one of your other
  devices", opens Devices); the "Shared by" line is not tappable (no why sheet).
- Silent wraps (SPEC 19.67; sealed.md §4): a wrap that addresses only its own sender carries `["silent","1"]` (no push):
  `GiftWrap.wrap(silent =)` / `Sealing.seal(silent =)`, set by the callers named in the SPEC. A new place that wraps to
  myself or to one of my devices must pass it; a wrap to anyone else never does. Vectors `sealed.json` → `silent`.
- Sealed, a device that added itself, reading side (SPEC 19.68; sealed.md §5.7): `Chain.of` follows a join only where
  seen on the anchored path and refuses an unendorsed joiner's rosters (`["endorse", device]`, `Chain.unendorsed`); any device IN
  the head without the head letterbox's secret is "a letterbox behind" (`SealedEngine.behind` / `waitingFor`): still `IN_HEAD`,
  everything works, only newer messages wait (`WaitingForLine`); `Mine.WAITING` is for a device outside the head only.
  `addedWasMe` and Allow on a joiner's card also publish the endorsement roster.
  Never date a join by its roster (`joinSeen`), never hand a joiner older keys outside `Follow.olderKeysWithoutPrompt`.
  Vectors `sealed.json` → `join` (`tools/sealed_join_vectors.py`; generators' order in `tools/README.md`). The WRITING
  side (a device adding itself) is not built.

- A members-only event opened by someone who is not a member (SPEC 19.71; canvas events/members-only-join,
  -login): `ui/signin/MembersOnly.kt` (`MembersOnlyScreen` / `MembersOnlyBody`, `MemberWayIn` = a belfry's e-mail
  log-in or application opened with no Welcome first). Signed out: `SignedOutFlow` asks `AppState.membersOnlyEvent`
  (`BelfryApi.eventDoor`, the web's unsigned read) for the kept `eventLink`. A guest: `EventScreen` → `LocalAccounts.wayIn`
  → `Adding.WayIn` over the app; `AppState.eventAfter` hands the event to the session made. Tests `MembersOnlyTest`.
- The invite sheet from Members (SPEC 19.70; canvas inviting/sheet-from-members): `ui/info/InviteSheet.kt`
  `InviteToCommunitySheet`, opened by the ＋ of `MembersScreen` (a sheet, no route). `InviteScreen` /
  `Routes.invite(id)` is only for a channel (people who are here first). Tests `InviteSheetTest`.
- Printed cards (SPEC 19.72–19.74; collective-belfry docs/cards.md; canvas "Belfry · Group cards"): `https://chat.<domain>/g/<id>`
  = `core/model/Cards.kt` (`CardLink`, every rule and word, a port of the web's `core/cards.ts`: change both together),
  `core/net/CardsApi.kt`, `core/engine/Cards.kt` (`Session.cards` for a signed-in claim, `DemoCards`). A visitor's claim is in
  `Onboarding` (`cardClaimStart` / `cardClaimVerify` / `resumeCardClaim`): signed by the applicant key, the answer kept in the
  vault (`card-claim`) until its session is open, opened by `open()` like the e-mail log-in; never a second key or a second
  way to open a session. App: `AppState.card` / `onCardLink`, `ui/printed/` (`CardScreen` talks to a `CardDoor`, so the same
  screens serve a visitor and an account; `VisitorCard` in `SignedOutFlow`, `CardHost` in `AppRoot`; `CardWelcomeBar` in
  `ChannelBars`). A claimed card is its guest link (`AppState.cardJoin` → `onInviteLink`); `GuestInfo.card` keeps
  `group` / `topic` for the rule that lets a reading guest post in a topic (SPEC 19.77, `GuestTopic`). Tests `CardsTest`,
  `NativeSignInTest` (the claim's key and session), `PrintedCardsTest` (screens `printed-card-*`, the flow's rules),
  `PrintedCardsStateTest`. The steward's card section and the Townsquare's cards: SPEC 19.75 / 19.76 below.
- The create flow, improved (SPEC 19.89; Cards canvas "Onboarding from a card, improved"; docs/cards.md §2.3 at Belfry 3ef7ff5):
  the words are all in `Cards` (`startTitle`, `chip`, `startFoot`, `codeLead`, `CODE_OR_CONFIRM`, `pollErrorText`,
  `confirmErrorText`, `welcomeTitle/Text`, `stewardFacts`, `cardFacts`); a topic is its hashtag (no title in any body).
  **Every hashtag / channel-slug field filters through `core/model/HashtagInput`** (`typed` on each edit, `done` on
  leaving and sending). Three ways a visitor's claim gets its session — the code, `claim-poll`'s 200 (the waiting screen,
  every 3 s while shown and started, stops on leave / 410 / 404 / 15 minutes / in), `claim-confirm`'s `same_device`
  (the Confirm link `/g/<id>?confirm=<token>`, `CardLink.confirm`, memory only) — and **one path**: kept in `card-claim`,
  then `finishCardClaim` → `open(expect)`. Never add a fourth way that opens a session differently. A poll that finds the
  claim's session here (`claimedHere`, `confirming`, a kept answer) is `CardPoll.Taken`: silent, never "expired".
  App: `CardDoor.start / poll / confirm / logOut / now`, `ConfirmFlow` in `CardScreen`, `CardConfirmedContent`,
  `CardWelcomeBar` = the done panel (`CardWelcomed.cardId`), `CardGroupCard` (town square, `Message.fromCard`). Tests
  `CardsTest`, `HashtagInputTest`, `NativeSignInTest` (poll / confirm / kept answer / no switch), `PrintedCardsTest`
  (polling stops, Confirm), `PrintedCardsStateTest`; pictures `CardsV2ShotsTest` (by hand).
- Today's header (SPEC 19.90; Home canvas home/today-belfry, -tap, switch-*): `ui/places/TodayHeader.kt` (`TodayHeaderBar` in
  `HomePlace`: mark, name ⌄, my address; `TodayAccountsMenu` in a focusable `Popup` over a scrim (a `DropdownMenu` drew its frame badly); `BelfryMarkView` = logo or the crest); words
  `core/model/TodayHeader.kt`. `AccountRecord.role` / `logo` are kept by `AppState.watch` (`Onboarding.describe`) from the open
  session only; the menu's dot is `AccountsUi.unread` (push). **Never ask another belfry anything to fill the menu.** A switch
  lands on Today because `SignedIn` is keyed by the session (a new `ShellState`): keep it so. Tests `TodayHeaderTest` (app and
  core), pictures `TodayHeaderShotsTest` (by hand; `TodayFixture`, `TwoAccountsApp`).

- Printed cards in the town (SPEC 19.75 / 19.76; collective-belfry docs/cards.md §2.2, §2.5, §2.6, §4; canvas
  "Belfry · Group cards": cards/townsquare-new-topic, cards/steward): **who wrote an event is `World.realAuthor(e)`**
  (`core/model/CardAuthors.kt`: the groups key's `["by", key]`, else a card line's claimer; `by` on anyone else's event
  is ignored). Use it (or `Message.author`, `Group.creator`, `World.logWho(group, event)`) wherever a name or face
  stands for who made something; `Message.pubkey` stays the signer (edit, delete), `Group.relayAdmins` the 9007's
  signer. `Special.TopicCard` + `ui/cards/TownCards.kt` (`TopicCard`, `CardStartedLine` drawn by `FeedRowView`,
  `StewardCardSection` in `ChannelSettingsForm`); `core/net/GroupCard.kt` + `Session.groupCards`
  (`GET /groups/<id>/card`, `POST /cards/<id>/retire`; 404 / 403 = no section). Demo: `Demo.POD_CARD`,
  `Demo.TOPIC_CARD`. Tests `CardAuthorsTest`, `GroupCardTest`, `TownCardsTest`.

- A topic card's guest (SPEC 19.77; docs/cards.md §3; canvas cards/contribute-*): `GuestInfo.card` (`group` / `topic`, from the
  join answer's `card`; `GuestTopic.card`), `core/model/GuestTopic.kt` (the one thing a reading guest may send: `mayPost`,
  checked in `Session.send` before `guard()`; every word), `Session.guestTopic / postGuestMessage`,
  `ui/people/GuestTopic.kt` `GuestTopicComposer` (in `ChannelScreen` where the `GuestBar` would be; `Composer(plain = true)`).
  The Join sheet of such a guest has `SummaryChoice` (Weekly | Monthly → `"summary"` in `/guest/save/verify`; `Session.guestVerify`
  drops it for anyone else; `Session.summarySent` for tests). Never widen `mayPost`: a new write path stays behind `guard()`. Demo: `demoGuestMode(channel, card = "topic")`. Tests `GuestTopicTest`.
- Followers, not members (SPEC 19.78): a channel's people are followers, a group's are members. Every such word comes from
  `core/model/Followers.kt` (`followsIt`, `peopleCount`, `title`, `asking`, `askLine`…): never write "member" or "Join" about a
  channel in a screen. The belfry's own members stay members. The log is "Activity log".
- Refusals that can pass (SPEC 19.79): `Access.aboutMembership` (only that sets the refused line / asks the register),
  `Reopen.how` (what a CLOSED leads to: never, soon, backed off 2 s → 2 min), `Outbox.notListed / notListedYet` (the community
  relay's "restricted: pubkey not in whitelist": a send is tried again for 10 minutes, `OutboxItem.notListedAt`),
  `BunkerSigner` (a rate-limited request is asked again, 4 in flight), `Session.wake` → `catchUpOnReturn` (a fresh
  subscription on each living socket, once per 2 s). `Access.isRefusal` is only the old word list `Reopen` still reads.
- Encrypted conversations, format 3, part 1 (SPEC 19.81; collective-belfry docs/encrypted.md §1–§26): the pure rules in
  `core/enc/` (`Enc`, `EncLists`, `EncKeys`, `EncMessages`, `EncPacks`, `EncRules`), a port of the web's `src/core/enc/core.ts`
  (branch enc-v3): change both together. `vectors/encrypted.json` is the web's file byte for byte (never edit it here; copy a new
  one and update the sha256 pinned in `EncryptedVectorsTest`, whose section list must name every section). "Which devices"
  is always one of three (`Devices.Listed / Service / Unknown`); tri-state checks return null for wait.
- Format 3, part 2 (SPEC 19.82): the format of a belfry is `EncFormatCache` (device-wide vault `enc-format:<domain>`,
  fed ONLY by a successful belfry.json read in `Session.readBelfryJson`; 3 for good; `EncFormatState.writeFormat`);
  what a write does is `Session.encWriteDm` / `encWriteGroup` → `EncWrite` (V1 | V3(plan) | Clear | Hold), the table
  in `core/enc/Writes.kt` `EncWrites` (port of the web's deliver / groupWriteMode: change both together). Every sender
  of part 3 / part 7 must ask it and obey a Hold (never fall back to v1 or clear). `Session.enc3` (`core/engine/Enc3.kt`):
  device lists on the live subscription, `devices(a)`, `here()` (the 60 s and the 21st device), `peopleReady` /
  `groupReady`, the key store (`EncKeyStore` in the vault per slot, wiped at sign-out; `putKey` declares once), the
  reads marker. Null in the demo, for a guest's session and without a device key. A device-signed event goes through
  the outbox as `OutboxItem.byDevice` (signed at sending by the device key, never the signer). The set-up line is
  `Enc3SetupLine` in Messages (only when the cached format is 3).
- Format 3, part 3 (SPEC 19.83): people conversations. Reading: `Enc3.offer` keeps envelopes (8571 to me), `takeEnvelopes`
  judges them, `Enc3.open(8572)` → `Opened3.Ok / Wait / Drop`; `DirectMessages.takeEnc3` hands the rumor on like a sealed one
  (`Dm.enc`), keeps waits (`dm-enc3-kept`, never seen), shows `Dm.opening` placeholders and the Messages counts. Writing:
  `deliver` asks `host.encWrite` FIRST; V3 → `Enc3.encryptPeople` (pick or make the key, kept with `unconfirmed` + `MadeKey`
  before queueing), envelopes queued alone, copies with `OutboxItem.encKey`, gated in `Session.sendOne` by
  `Enc3.envelopesFirst` (lost envelopes made again, same K). Holds: `heldWhy = enc3:<REASON>[:who]`, `DmSnapshot.enc3Hold`,
  Try again. E-mail out = an 8572 with `["p", belfry]` (the belfry key as one more person); 7679 reports unchanged. On
  format 3 `SessionSealedPorts(v1Writes)` publishes nothing of version 1. §17.2 `Dm.clear` / `plain` (re-judged when keys come);
  plain NIP-17 from a listed account dropped from `EncFormatState.since3`. Typing in encrypted conversations is a 28572
  (`Session.encryptedHere` → `SessionTyping.way`; the typing bullet). Tests `Enc3PeopleTest`. Never send anything of a people conversation around `encWrite`.
- Format 3, part 4 (SPEC 19.84): the screens. They read `Session.enc3View` (`core/engine/Enc3View.kt`: `Enc3View`, words
  `WhoText`, `WhoCanRead.of`; tests set `demoEnc3View` = `DemoEnc3View`, `demoEnc3State`). App: `ui/people/WhoCanRead.kt`
  (`Enc3Lock` next to the name, `WhoCanReadSheet` / `WhoCanReadPanel` beside the conversation from 1000 dp, `NotBeforeLine`);
  on format 3 the v1 lock never shows in a conversation (format 1 unchanged); other people are a count, never devices.
  Tests `Enc3ScreensTest`, pictures `Enc3ScreensShotsTest` (`Enc3Fixture`).
- Format 3, part 5 (SPEC 19.85): a new device, the card, the warnings, the first screen, the removed device. Rules and words
  `core/enc/Device.kt` (`EncDevice`, `EncDeviceText`, `Enc3DeviceState`); runtime `core/engine/Enc3Devices.kt`
  (`Session.enc3Devices`; hooked on `Enc3.onDeviceEvents` / `onCheck`; notes in the key store via `Enc3.note`). Asks, answers
  and pack seals are signed by the DEVICE key and queued signed. Packs are taken only with a whole chain from an older device
  of my current list, kept `mine = false`, never replacing a K; v1 secrets → `SealedEngine.takeV1Secrets`. Share / Remove /
  Ask / first screen through `Session.enc3Share / enc3Remove / enc3Ask / enc3RemoveFirst` (revoke with `by` =
  device key, `BelfryApi.revokeDevice`). The wipe: `Enc3Devices.checkRemoved` → `Session.enc3Removed` → `AppState.watchRemoved`
  (signOut without revoking) → `RemovedDeviceScreen` over `AppRoot`; ONLY on `removed: true` AND absent from my current list
  read whole here (`EncDevice.shouldWipe`): never weaken that. UI `ui/people/Enc3Device.kt` (`Enc3DeviceCards` on top of
  Messages, `Enc3EarlierLine` at its bottom and above an encrypted conversation, `Enc3FirstScreenHost`, `Enc3OnlyDeviceDialog`
  in Me). On format 3 (`Enc3DeviceState.on`) the v1 Allow / waiting / Start fresh screens never show. Demo: format 1; tests set
  `Session.demoEnc3Device`. Tests `Enc3DevicesTest`, `Enc3DeviceTest`, `Enc3DeviceShotsTest`. Readers' cards: part 6.
- Format 3, part 6 (SPEC 19.86): Me › Devices (`Routes.DEVICES` → `Enc3DevicesScreen` on format 3), One device
  (`Routes.device(key)`), my agent's access (`AgentAccess` on my own agent's profile), the reader card (`ReaderCard` in
  `Enc3DeviceCards`); UI `ui/people/Enc3Me.kt`. **Which devices exist and whether my agent reads come from my current list**
  (`Enc3DeviceState.devices / readers / added / here`), never from what this device sent. Every Remove of format 3 is
  `Enc3RemoveSheet` (card-remove's words; the agent's own); the trash calls `Session.enc3RemoveListed` (revoke with `by`, or
  `reads: false`), never on This device. Access: `Session.enc3AgentReads` (`POST /agents {pubkey, reads}`); reader card OK
  `Session.enc3ReaderOk`. Demo records `demoRevoked` / `demoAgentReads`. Tests `Enc3MeTest`, `Enc3MeShotsTest`.
- Format 3, part 7 (SPEC 19.88): private groups. Runtime `core/engine/Enc3Groups.kt` (`Session.enc3Groups`; ports to the groups
  relay): 8571 / 8572 by `#h` for my private groups, a key from my entry accepted by its maker's list, **adopted for sending only
  while its entry keys add up to its `set`** (judged again as envelopes arrive), declared once (a key opens only its own group),
  opened rumors (no signature) into the log as the group's events after `privileged` drops §16.9's kinds and `belfry/*` labels
  (pin, inbox, event-status, proposal-status, presses and service answers pass); §17.2's refusal in `Session.buildWorld`. Writing
  is decided in `Session.sendOne` (`encWriteGroup` → `Enc3Groups.ready` → `seal` → `sendGroupEncrypted`: envelopes by my account
  through the signer first, then the 8572; files sealed like DM files); a hold is the item's `error = "held: enc3:<REASON>"`,
  too many devices `"invalid: enc3:TOO_MANY"`: never clear. `Session.privateNow(h)` gates events / meetings / proposals, typing,
  a guest's composer. Buttons: `pressEncrypted` + `Buttons.pressCopy` to the groups key. UI `ui/people/Enc3Groups.kt` (lock, Who
  can read this, `FeedItem.EncLine` lines, waiting line, guest / removed bars, held words); `Media.sealed` + `Session.sealedMedia`.
  Tests set `DemoEnc3View(privateGroups = …)` (`Enc3GroupsFixture`, `Session.demoAddEvents`, `demoGuestMember`). Tests
  `Enc3GroupsTest` (core and app), `Enc3GroupsShotsTest`.
- Group metadata only from the groups relay's key (SPEC 19.94; the lead, 2026-11-26): 39000–39003 count only when signed by the
  groups relay's NIP-11 **`self`** (never `pubkey`: the operator). `core/net/RelayInfo.kt` (`RelayInfo.parse / fetch`, wss only;
  `RelayKeyCache`: store `relay-self:<url>`, daily, back-off) → `Session.groupsRelayKey` (read in the background, `refreshRelayKey`)
  → `WorldContext.groupsRelayKey`: known = others' 39000–39003 left out of `World.all`; unknown = shown as before,
  `World.groupMetaTrusted` false. Every private-group write decision goes through `enc/GroupTrust` (untrusted = unknown = held on
  format 3) and `Enc3Groups.ready` takes only a relay-signed 39002 (`relayKey()`, `relayMembers()` ports). Never weaken either.
  Demo: `Demo.relay` signs all metadata and is the demo's key. Tests `RelayKeyTest`, `RelayKeySessionTest`, `Enc3GroupsTest`.

- Link previews built by the sender (SPEC 19.87; docs/link-previews-v2.md; canvas channels/og-*): ONLY the sender's device fetches
  the page, once, while composing; readers never fetch anything but the picture, and only from the belfry's Blossom. Pure rules in
  `core/preview/` (`LinkPreviews`: which link, the tags, `read`; `PageMeta` + `Entities`; `SafeFetch` + `FetchRules`: the SSRF
  rules, every hop resolved and judged, then asked of exactly those addresses; `PreviewBuilder`; `PictureEncoder`, the app's
  `app/.../preview/AndroidPictureEncoder`; `OkPreviewNet`). Runtime `core/engine/LinkPreviewService.kt` (`Session.linkPreviews`:
  `build`, `read`, `picture`, `kept`; `net` / `resolver` are seams, `DemoPreviews` in the demo). The picture is stored the way the
  conversation's FILES are (`modeFor`): DMs always encrypted (`modeForDm`), groups in the clear (`modeForGroup`, the hook for format 3
  part 7). App: `ui/chat/LinkPreviewCard.kt` (`ComposerLinkPreview`, `LinkPreviewBox`, `MessageLinkPreview` in `MessageRow`,
  `DmLinkPreview` under a bubble); `Composer(linkPreview = mode)`, `ComposerState.previewTags` passed as `preview =` to
  `postMessage` / `replyInThread` / `sendDm`. A preview `imeta` (`purpose preview`) is never a photo: skip it wherever imeta is read
  (`LinkPreviews.isPreviewImeta`). `vectors/link-previews.json` is written by `tools/link_previews_vectors.py` (pinned sha256 in
  `LinkPreviewsVectorsTest`). Tests `SafeFetchTest`, `PreviewSendTest`, `PreviewsV2Test`, pictures `PreviewsV2ShotsTest`. Never fetch
  a real page from a test.

- The web after chat 6497883 (SPEC 19.91–19.93, branch `web-parity`, PARITY.md's section): **a one-shot relay read that
  must mean something goes through `Relay.queryAuthed`** (waits for NIP-42, only an EOSE after AUTH on the same socket;
  null = nothing known, never empty); a CLOSED is never a finished answer (`queryUntilEose` → null). Diagnostics shows
  each socket's sign-in (`Relay.signIn`, the prefix word only). Every version of an event comes by `#d` with no
  `authors` / `since`: `Session.askVersions` (event screen, Calendar, event cards; once per session), plus a missing
  39001; `GroupFilters` asks the metadata kind by kind. The event's own site is `["website", url]` after `r`
  (`CalEvent.website`, `EventDetails` holds the rules, words and the `event-details` reader); the event screen's
  `EventLinkRows` (Join online · Event website · Our page; the call only for people going, from 1 hour before:
  `EventShape.joinWord` / `JOIN_EARLY`); `QrSheet` = the code, the address on one line, `kit/CopyIconButton`.
  Pictures `WebParityShotsTest` (by hand).

- Pictures in one row (MSG-108, Xavier 2026-12-15; server docs/requirements/messages.md at 1a7f45c; boards
  one-shape/channel-pictures, messages/attach-thread, messages/email-pictures: One shape v19, Messages v82, E-mail v33): every
  place a message has pictures (channels, threads, e-mail threads, to-do comments, a request's message, DMs and Notes, older
  DM attachments, a channel message still in the outbox) draws them with `ui/kit/PictureRowView` (sizes and words in core
  `model/PictureRow`): ONE row, each picture in its own shape, one height (`ROW_H` 140, `ROW_H_DM` 150 in conversations), gap
  6, drawn whole (`ContentScale.Fit`, never a crop). The row runs past its column by `edge` (the room to the screen's edge,
  12 dp in conversations and inside an e-mail card, else 16) so the last picture is cut by the edge, and scrolls sideways;
  one picture alone fits `ONE_W` × `ONE_H` inside its column. The imeta's `dim` sizes a picture before it loads, else the
  loaded picture's own size (4:3 meanwhile). Screen readers: the row "N pictures, scroll sideways for more", each box
  "Picture i of N" (a cell draws no words of its own; the box carries the label and the tap). No grid and no "+N" anywhere;
  a tap opens it full size; a picture that can't be loaded leaves the row for its file row. Tests `PictureRowTest` (core
  and app).
- A charter tick is a reaction (ONB-102, Xavier 2026-12-15: "always reuse as much as possible existing kinds / nips";
  open-belfry/server docs/charter.md at edfbc79): ticking = a NIP-25 kind 7 `👍` with `e` = the agreement's 2100, `p` = its
  author, `k` 2100, `h` charter (`Charter.agree`); un-ticking = a kind 5 deleting my live reactions on it (`Charter.unagree`,
  `World.myCharterReactions` = `Agreement.reactions[me]`, my reactions not taken back; one counted only through an old 2101 `done`
  takes it back with a 2101 `undone`, as iOS and the server). The reaction's target is its LAST `e` tag. Writers never send a
  2101 `done` again; `Charter.parse` still reads them: per person the newest of 2101 `done` / `undone`, a 👍 or `+` reaction (`k`
  2100 or none), and a deletion of that reaction (read as un-ticked at its own time) decides. `GroupFilters.CHARTER_KINDS` asks
  7 and 5 in `charter` too. Tests `CharterKeepsTest.reactionsTickAndTheNewestDecides`, `ParityTest.charterVector` and `charterReactionCases`
  (vectors/charter.json = belfry-ios branch ios-onb102 = server 5b6549a tests/data/charter.json, sha256 aba5c6b8…, copied as is).
- Personal to-dos (CH-102, Xavier 2026-12-15 "yes for personal todos"; open-belfry/server docs/encrypted.md §30; boards
  todos/my-todos-justme, branding/wide-today-justme, -notes-justme; the web at chat 0b0c290): a "Just me" to-do is the usual
  2100 / 2101 / 2103 carried as a RUMOR in Notes to myself (the same copy as a note: sealed or format 3, silent), only `p` = me,
  no `h`, no `t`. Every rule and word in `core/model/PersonalTodos.kt` (`keeps`: mine, no `h`, no other `p`, else dropped;
  `of`: the newest action decides; writers `create` / `action` / `comment`). `DirectMessages.takeTodo` takes them on every
  read path (format 3, sealed, plain), kept in `dm-personal-todos`, `DmSnapshot.personalTodos`; never a message, never unread.
  Writing: `Session.addPersonalTodo` / `setPersonalTodoDone` / `deletePersonalTodo` / `commentPersonalTodo` →
  `DirectMessages.sendTodo` (through `deliver`, so the outbox and every hold). Builds before this one dropped those copies and
  marked them seen: `Session.rereadNotesOnce` (from `enc3CatchUp`, flag `dm-personal-todos-reread`, set only after a whole read)
  asks every 8572 / 1059 to my account again once and hands them to `DirectMessages.rereadForTodos`, which opens the SEEN ones
  for to-dos ONLY (the lead's condition: no message, reaction, count, "new" mark or notification may come of it; `seen`, items,
  the read state and the sealed engine's state untouched; `SealedEngine.openMineQuietly`). Test `PersonalTodosRereadTest`. App `ui/places/PersonalTodos.kt`: `PersonalTodoRow` first under "On you" in
  To-dos ("Just me", opens Notes), `PersonalTodoCard` in Notes at the 2100's time (ring, title, "Just me · To-do", comments),
  `TodoPlacePicker` in the Create sheet's New to-do (Just me first and chosen; not for a guest); `NewTodoContent(null)` = Just
  me. The channel's own + keeps its channel. Not built: moving one into a channel. `vectors/personal-todos.json` = open-belfry/chat
  main's file as is (sha256 0a583a86…, pinned in `PersonalTodosTest`). Tests `PersonalTodosTest` (core and app).
- Who reacted (MSG-23; Channels canvas channels/react-chip, react-sheet, react-dm-single): a tap on a reaction chip adds or
  takes back mine; a HOLD opens `ui/chat/WhoReactedSheet.kt` at once (no menu; `onLongClickLabel` "See who reacted"), in a
  channel (`MessageRow` `Reactions`) and a DM (`DmReactionChips`). Tabs per emoji ("👍 · 4") on the one held; one emoji =
  no tabs. Rows newest first, me "You"; words and order in `core/model/WhoReacted.kt` (`ago`: Just now / 12 min ago /
  2 h ago / Yesterday / Nov 27). Channel times are `Reaction.at` (each person's kind 7 created_at). Tests `WhoReactedTest`.
- E-mails assigned like to-dos (CH-92; SPEC "E-mails assigned like to-dos"; canvas one-shape/mail-assign-*): no Claim
  button anywhere. Rules and words `core/model/MailAssign.kt` (`World.mailHolder`, `mailAssignees`, `mailsOn`,
  `MailAssignText`); the wire stays `Actions.assignCard`. App: `ui/cards/MailAssignParts.kt` (`WhoHasIt` on top of the
  thread, `MailAssignSheet`, `World.mayAssignMail`), shared kit pieces `ui/kit/PeoplePicker.kt` (`PeoplePickerSheet`:
  Me first, search, "Assigning…" lock; for to-dos too) and `ui/kit/AssignSwipe.kt` (`AssignSwipeRow`: drag toward the
  end = Me / Someone else…, long press menu, accessibility actions). Tests `MailAssignTest` (core and app), pictures
  `MailAssignShotsTest` (by hand).
- E-mail thread rows swipe like the iPhone's (Xavier 2026-12-08: "swipe left and right on android like on iphone to assign or
  close or delete an email thread"; iOS App/Sources/MailSwipe.swift at ee06571): every rule and word in `core/model/MailSwipe.kt`
  (`leading`: Me — not when already mine — then Someone else…, never on a closed thread; `trailing`: Close / Reopen, then Delete
  for stewards and belfry admins; `chosen` / `stage` at 80 dp then 190 dp; Close / assign for anyone who `mayAssignMail` — also the thread screen's Close / Reopen, the lead 2026-12-08 —, as
  iOS). App: `ui/kit/SwipeRow.kt` (`SwipeRow` + `SwipeAct`: one or two stages per side, the word grey until chosen then its
  colour, haptic per stage, long-press menu and accessibility actions with each act's `label`, `leaves` = slides out) and
  `ui/chat/MailSwipeRow.kt` (the e-mail acts; the people list), on the feed's thread rows (`MailThreadRow(tappable = false)`
  inside) and the E-mails list (replacing `AssignSwipeRow` there; tags `emails-swipe-<id>` kept). Delete = CH-96's queued
  `/message-delete`, no question; **every list of threads reads `World.mailShown`** (= `shown` without `mailDeletes`, the
  deletes waiting in the outbox; the feed leaves them out too and `feedKey` carries `mailDeletes`, compared by value): a
  refused delete brings the row back. Tests `MailSwipeTest` (core and app), pictures `MailSwipeShotsTest` (by hand).
- Unverified senders (CH-96; Inbound e-mail canvas email/unverified-*; server docs/mail.md "Unverified senders"): a thread none
  of whose e-mails carries `belfry-auth` = `pass`, that the channel never answered by e-mail and that nobody who may has
  accepted is `InboxThread.unverified`. Accepted = the latest `belfry/mail-sender` label (`accepted` / `unverified`, any card of
  the thread, later created_at wins, lower id on a tie) by a steward of the channel, a belfry admin or the groups key
  (`MailInbox.accepted`; anyone else's is ignored; it passes `Enc3Groups.THROUGH`). The e-mail's own "Unverified sender" stays.
  `MailThreadIndex.list` keeps every thread; **what the channel shows reads `shown`** (feed, "E-mails N open", the E-mails list,
  `mailsOn`), the unread count skips `unverifiedIds`, and a push for one is dropped when the open session knows it
  (`Push.fromUnverified`, `AndroidPush.openSession`; the payload says nothing of the check). **Only the channel's stewards and
  belfry admins see any of it** (`World.seesUnverified`; Xavier 2026-12-08). App `ui/chat/UnverifiedMail.kt`: the menu row (gone
  at zero), `UnverifiedScreen` (`ChannelPlaceKey.UNVERIFIED`; a row swipes toward the end = Not spam, green; a full swipe toward
  the start = Delete, red, the row slides out; long press and accessibility actions give both), `UnverifiedMailScreen` (opened
  through `ThreadScreen`: the orange box, the e-mail, Not spam and Delete; no reply). No question anywhere (CH-98). Not spam =
  `Session.acceptMailSender` (`Actions.acceptMailSender`, the outbox); Delete = `Session.deleteMailThread` (`/message-delete`
  with `thread` and `also`, a queued call keyed per thread; the lists leave it out while it waits, `deletingMail`; the demo
  publishes the 9005). Not built: "Move to #channel". Vectors: `mailthreads.json` "senders" (belfry-ios 1bf18f9, sha256 4c4cc580…; copy as is), `ParityTest.unverifiedSendersVector`. Tests `UnverifiedMailTest` (core and app), pictures
  `UnverifiedShotsTest` (by hand).
- MSG-113 (Xavier, 2026-12-22): a message's buttons are never in a feed, only on the opened message (`MessageButtons(feed)`; once closed,
  its line of words stays; a press of mine that failed keeps `Buttons.failedLine`, no reason).
  A finished action's look goes by the button pressed (docs/actions.md, the end; `ButtonState.mark`, `closedLine`): green ✓, grey ×, or grey words
  when the press is not known here; opened, the time follows (`ChatFormat.closedAt`). A tap anywhere on a message in a feed opens its thread: `MessageRow(onOpenThread =)` = "this row is in a
  feed"; links, pictures, chips, cards keep their own tap; one still being sent does not open. In direct messages only one with
  buttons would open (the lead), and none shows any here: a tap does nothing. Test `MessageOpenTest`.
- While nobody has decided a message with `belfry:` buttons says "Waiting for a decision ⓘ" ("Open ⓘ" with only Close), feed and opened, to
  everyone; ⓘ = `DecidersSheet` (`World.deciders()`: belfry.json `admins` without agents). Its buttons go only when it is certain I can't
  press (`buttonsForMe`, `Session.stewardsRead`). `belfry:offer-decide` is a known action. Words `Waiting` (core/model/PublicPlace.kt).
- The message field since 31 Dec 2026 (Xavier; the web's docs/panes.md): text, and at the right a paper clip, the microphone, Send; no ＋ and no word
  for the kind. The clip (`Composer`, `photos` / `files`) opens the system's picker for several photos and files; documents wait in `ComposerState.files` and go with Send.
  What else can be made (to-do, expense, transaction, meeting, event, recording, a steward's announcement) is "Add…" in the menu under the bar: the chat on
  screen offers its sheet with `AddHere.Offer`, the menu shows the row with `AddHere.of` (channel, conversation, event). No proposal in any ＋.
  A drop box is made under "Add photos" (`FilesTab`), never in a private group. Older lines below that say "the composer's ＋" mean Add….
- The round plus (`ui/panes/Plus.kt`, core `model/Plus.kt`; the web's src/multi/Plus.tsx): Today (a to-do), Calendar (an event, on the day on show), Messages
  (a message); not in Groups and Town. `PlusState` holds it; `KeepPlus` keeps the draft in the storage of the account it goes to and moves it, no copy stays (a logout
  wipes it). Sent again as it was it makes one thing (`PlusDraft.again`, `madeTask`, the event's fixed id), changed it is a new one. One event is in one community;
  people of several get a to-do each. It looks as the web's (Xavier, 1 Jan 2027): a see-through
  `ModalBottomSheet` with one card, its title in the kind's colour (`tint`), the other kinds spread above it, the choices on one line under it, and an event's settings on
  its back (`flip`, `MoreIcons.Flip`, never a gear). Native on purpose: bottom right, the system's date and time pickers, a Slider for the length. Tests `PlusTest`, `PlusDraftTest`.
- UI-100 (Xavier, 2026-12-22, channels/composer-*): the Composer is ONE tall rounded box (`composer-box`): pictures and link preview inside, ＋ and
  Send beside a line of text, under it once written in (`ComposerPlaces`: one layout, so the field never loses its focus). No hairline above.
- PRIV-54 (channels/public-line*): `Composer(publicIn = group)` says "Public on <address> ⓘ" while the field has the focus, where the website shows
  it (`World.publicAddress`, as the header). Set for a channel, its threads and a topic guest; not for to-dos or an e-mail's team comments.
- A title or a one-line preview is `Markdown.plain` of the WHOLE text, cut afterwards (cut first, "**a long title" keeps its marks).
- Which to-do steps make a channel line, and its words: `vectors/activity.json` (belfry-ios 8d73c55, sha256 e0ec2b2b…; copy as is),
  `Previews.todoVerb` / `words` / `receiver`, `ActivityPreview.to` (a key or `Actions.EVERYBODY`): "Lina gave X to everybody". No
  line for undone or unassign, no merging. Under an open card the title is left out (`shortWords`). "Can't go" makes no line.
  Four or more joins in a row (`FeedItem.Join`, `BelfryJoined`) are one `FeedItem.Joins`, "5 people joined" (`JoinsRunRow`); a
  private group's `EncLine`s never fold. Test `ActivityVectorsTest`.
- Activity runs and reactions on activity lines (CH-85 / CH-86; Channels canvas v30 channels/activity-folded, -expanded,
  -react, -react-hold, -react-folded): `core/model/ActivityRuns.kt` (`ActivityRuns.fold`: FOUR or more similar lines in a
  row, same author + kind + verb, same day, are one `FeedItem.Run`; 1–3 stay plain; `phrase`, `sum`, `indexOf` / `runOf` for
  links to a line; `ActivityText` / `World.activityTitle`: a title never shows `nostr:…` or an address, a link as its site).
  Each `ActivityPreview` carries its event (`eventId`, `eventKind`, `signer`; `TaskStep.id` / `kind`): a reaction to a line is
  `Session.toggleReaction(g, eventId, signer, emoji, eventKind)` = SPEC 8's kind 7 with `k` = that kind. App:
  `ui/chat/ActivityRuns.kt` (`ActivityRunRow`: › / ⌄ at the start, the line toggles; open state in `ActivityLinesState`,
  per channel, never persisted; `LineReactions`, drawn like MessageRow's private `Reactions`; `ActivityLineSheet`: the
  reaction row, Open the to-do, Reply = the composer naming the author, Copy link). Tests `ActivityRunsTest` (core and
  app), pictures `ActivityRunsShotsTest` (by hand).
- Profiles (UI-62 / UI-64 / UI-65 / UI-68; Home canvas home/profile-android, profile-qr-android; iPhone PersonActivity.swift at
  23c6745): the rules and every word in `core/model/PersonActivity.kt` (`World.personTodos` / `personActivity` / `activeIn`,
  `Profiles`), **only from groups the viewer can read** (`readableForActivity`: never a closed or private group I'm not in, never a
  DM). `ProfileScreen` = header chips without labels (place, `RoleChip` — the steward's picker —, tags), Message · E-mail · QR code;
  To-dos, Agents, Recent activity (5 + `Routes.profileActivity`), Active in (5 + `Routes.profileChannels`), About; an agent's
  Remove at the end only (`AgentActions`; Rename is in my agent's "Only you see this" card, below; `RenameAgentSheet` → `Session.renameAgent`, `POST /agents {pubkey, name}`;
  the name shows from `Community.agentNames` = belfry.json `agent_names`, first in `World.realName`). Parts in
  `ui/people/ProfileParts.kt` (`ProfileQrSheet`: Profile link | E-mail). Profile links `https://chat.<domain>/u/<username>`
  (`core/model/ProfileLink.kt`, also `#/u/…`; `Links.InApp.Profile / Person`) open `Routes.user` → `ProfileByNameScreen`
  (`Session.findUsername`: profiles here, else NIP-05). Tests `PersonActivityTest`, `ProfilesTest`, pictures `ProfilesShotsTest`.

- Outside messages (open-belfry/server docs/outside-messages.md, MSG-95…103; the web's outsidecore.ts / outside.ts / dm.ts at
  chat 068f5a8; Messages canvas v75 messages/outside-*): someone on any Nostr app writes name@domain, the belfry hands it on as a
  format-3 kind 14 BY THE BELFRY KEY with `outside-from` / `outside` / `outside-id`. Every rule and word in `core/dm/Outside.kt`.
  **An `outside-from` counts only on a kind 14 whose author is the belfry key, read through format 3** (`takeEnc3Rumor` passes
  `belfry`; Enc3 accepts a service copy only when the seal's signer is its author); anywhere else any outside tag = dropped
  (`Outside.convOf` → ""). Never weaken that. The conversation is `x:<their hex key>`, text only; my answer is a kind 14 to the
  belfry key with `outside-to` (+ `["outside","nip04"]` only when their newest came as NIP-04, + `e` = its outside-id), through
  the outbox, format 3 only (never v1, never clear, never their key as a `p`). Ticks from the belfry's 7679 (r = rumor id,
  `SendPlace.OUTSIDE`: one = the belfry took it, two = "Sent to their relays", never read, ! = `Outside.failWords(code)`).
  ON only where belfry.json has `"outside": {"messages": true}` (`Community.outsideMessages`) and I'm a member, not a guest or
  an agent (`OutsideService.here`); off = `Outside.View.OFF`: nothing of it shows anywhere. Requests (Accept / Delete / Block)
  live in my `belfry:settings` `outside_people` (`ReceiptSettings.decideOutside`, merged per key: newer `at`, then blocked >
  deleted > accepted; 2000 kept). `vectors/outside-requests.json` is the web's file byte for byte (sha256 pinned in
  `OutsideRequestsVectorsTest`). Profiles / lookup / the switch only through the belfry's API (`net/OutsideApi.kt`; pictures
  only from its `/api/v1/link-preview/image/` proxy, `Outside.picture`); never ask a relay or fetch anything outside. App
  `ui/people/Outside.kt`: `BelfryLockButton` (`BelfryIcons.BelfryLock`, also on every e-mail header, MSG-103) + the plain
  `BelfryLockSheet` (the path sketch is a draft for Xavier), `MessageRequestsRow` / `MessageRequestsScreen`
  (`Routes.MESSAGE_REQUESTS`), `OutsideRequestBar` in place of the composer, `BlockOutsideSheet`, `OutsidePrivacy`; New
  message's "On Nostr" row (`OutsideFound`). Not built: the bunker-link side. Demo: `Session.demoOutsideOn / demoOutside /
  demoOutsideReport`. Tests `OutsideTest` (core and app), `OutsideRequestsVectorsTest`, pictures `OutsideShotsTest`.

- My agent's prompt (server docs/belfry-agents.md §12; Home canvas home/agent-prompt-*; the web's src/ui/AgentPrompt.tsx): only on the
  profile of MY agent (`World.agentOwner(pk) == me`). `core/net/AgentPrompt.kt` (`AgentPromptApi`: NIP-98 `GET` / `POST
  <api>/agents/<pubkey>/prompt` by the owner; 404 / 403 on the read = no Prompt part; `AgentPromptText` every word, the count and the
  Save rule), `core/engine/AgentPromptService.kt` (`Session.agentPrompt`: kept in memory for the session only, never the store or the
  outbox; Save waits for the answer; the demo runs every agent of mine). App `ui/people/AgentPrompt.kt`: `AgentOwnerCard` ("Only you see
  this": Name → `RenameAgentSheet`, Prompt → `AgentPromptScreen` = `Routes.agentPrompt`), `rememberAgentPrompt`; no Message on the profile
  of an agent the belfry runs. Tests `AgentPromptTest` (core and app), pictures `AgentPromptShotsTest` (by hand).
- Mail client (docs/imap.md; Home canvas home/mail-client-*; the web's src/core/imap.ts + src/ui/MailClient.tsx): only where
  belfry.json has `imap` (`Community.mailClients`) and I'm a member, not a guest or an agent (`MailClientsService.here`).
  `core/net/MailClients.kt` (`MailClientsApi`: one NIP-98 POST `<api>/imap` with `action` status / on / off / create {name,
  unlock} / delete; the web's words by error code; `MailClientText` every word), `core/engine/MailClientsService.kt`
  (`Session.mailClients`; the demo answers on the device). **An app password is shown once from the screen's state: never in the
  store, the outbox or a log** (`MailNewPassword.toString` hides it; copied with the clipboard's sensitive flag); these calls never
  go through the outbox. App `ui/people/MailClient.kt` (`MailClientScreen` = `Routes.MAIL_CLIENT`, Me's row under Community;
  `MailPasswordsSection` in Devices); a sent group e-mail with `["via","mail-client"]` says "Sent from a mail client · as …"
  (`MailCard`). Tests `MailClientsTest` (core), `MailClientTest` (app).

- Discount codes, the buyer's side (EV-73; open-belfry/server docs/sales.md §18.5 / §18.8; Events canvas events/code-checkout,
  -checking, -applied, -combine, -refusals, approved 16 Dec): Buy on a ticket pushes "Your order" (`Routes.order(key, ticket d)` → `ui/cards/OrderScreen.kt`, a screen with a back arrow,
  never a sheet: canvas 2026-12-17, EV-74 puts a Questions step after it; `buyable` merges the belfry's checkout links;
  how many, 1–20 and never more than are left; a Discount code field only when the event's read says `codes: true`; the total
  before and after; Pay = the checkout page with `count` and `code`, `EventCodes.checkoutUrl`). Every rule and word in
  `core/model/EventCodes.kt` (`parse`, `refusal` = the board's words by `error`, the ticket's own refusals in the events'
  words; `total`, `does`, `label`); `EventsApi.checkCode` (`POST <api>/codes/check`, a read, never queued) →
  `EventsService.checkCode` (offline: refused at once; the demo knows the board's codes, `EventCodes.demo`). A member's event
  read from the relay asks the belfry for its read too (`fetch(e.link)` in `EventView`) and takes each ticket's
  `checkout_url` and `codes` from it. Not built: the approved offer's line on -combine (only its refusal words; canvas: add
  it once approved offers reach Android), a day pass held at 1. Tests `EventCodesTest` (core and app), pictures
  `EventCodesShotsTest` (by hand).
- Discount codes, the hosts' side (EV-73; docs/sales.md §18.1–§18.3; Events canvas events/codes-menu, -empty, -list, -new,
  -new-saving, -detail, -paused, -delete; the lead 2026-12-17: "build them too, as iOS did", web no longer first): a port of the
  iPhone's `BelfryCore/Net/EventCodes.swift` (belfry-ios 9c2aa07) = `core/model/HostCodes.kt` (`EventCode`, `EventCodeUse`,
  `EventCodeDetail`, `CodeDraft` with `ready` / `body`, cents on the device and euros on the wire, every word); `EventsApi.eventCodes /
  eventCode / createEventCode / setEventCode / deleteEventCode`; `EventsService.codes` (kept as `kept-event-codes`, UI-72) /
  `codeDetails` (memory) / `loadCodes` / `loadCode` / `createCode` (one `client_id` per form) / `pauseCode` / `deleteCode`: **never
  queued**, the screen waits for each answer. Only the event's own hosts (`World.makesCodes`: creator and co-hosts by role, never a
  belfry steward as such, never a meeting). App `ui/cards/EventCodesScreens.kt`: the event's ⋯ menu and its quick menu → "Discount
  codes" under the co-host row (`Routes.codes`), Active · N then Ended · N (`CodeRow`: state, what it takes off, the nearest limit and
  a bar); "New code" is the last row of Active (no ＋ on top: one button per action, canvas 2026-12-17) or the empty state's button → New code (`Routes.newCode`, a screen; Create at the foot, Android's way; the
  form is kept as a draft, `FormDrafts.code`), a code (`Routes.code`: numbers, who used it, Pause / Resume, Delete asked first in a
  `ConfirmSheet`). Each use shows what the code took off that order at its end (`EventCodeUse.off`, the use's `off`, server 58b53fe; an older belfry sends none and nothing shows). Demo: the board's four codes
  (`HostCodes.demoCodes`; `TAKENCODE` is taken). Tests `HostCodesTest` (core), `EventCodesHostTest` (app), pictures
  `EventCodesHostShotsTest` (by hand).

- A conversation's header is two lines: the name with its lock, then its to-dos (the to-do icon and the open count; an agent's "2/5"), expenses, files and
  pictures, as a channel's (Xavier, 29 Dec 2026: "Todos x/y should be on the second line … instead of next to the locks. Use icon of todos."; until then on the
  name's line). While somebody writes, "writing…" stands there. Test `ConvTodosTest.theToDosAreOnTheSecondLine`.

- The To-dos column's header (Xavier 2026-12-17: "reuse the header of the other screens… sub header summary of number of them";
  todo-column/many, -phone-group): "To-dos" with `ConvTodoText.summary` ("8 open · 3 of 11 done today") under it, no ring total;
  on the channel's screen that is the top bar (`rememberChannelTodos`), pulled down in a conversation the column's own two lines.
  Pulled down in a conversation there is no "Add a to-do…" row (the lead 2026-12-17, as iOS): the composer's ＋ › To-do makes one.

- `belfry.<domain>` (SRV-129, open-belfry/server 8aead7e3; Xavier 2026-12-18 "teach the apps to also look in belfry.domain"):
  every read of `/.well-known/belfry.json` and `/.well-known/nostr.json` goes through `Discovery.revalidate` / `nip05Answer`,
  which ask the root first and `https://belfry.<domain>` only when the root gives no usable answer (offline, timeout, non-2xx,
  not JSON, belfry.json without `relays`, nostr.json without `names`). The host that answered is kept per domain in memory
  (`Discovery.hostFor`; a cold start asks the root again; a kept `belfry.` host that stops answering falls back to the root).
  The Community is always parsed for the DOMAIN, never the host, so the own-names checks (SRV-78) are unchanged. Never add a
  well-known read that bypasses `Discovery.fromEither`. Test `BelfryHostTest`.
- The To-dos column (`ConvTodosColumn`, CH-105) has no "Add a to-do…" row and no ＋ (Xavier 2026-12-17: "just reuse the add a
  new message input at the bottom… A new todo is like sending a new message in that view"; To-dos column canvas todo-column/add,
  -add-typed, -add-person, -many): a channel's To-dos screen ends with the one `Composer` (`todo-column-composer`, placeholder
  `ConvTodoText.newFor`: "New to-do", "New to-do for Ben" with a face tapped, `onlyState`); Send = `addChannelTodo` (the 2100
  with the files on it as `imeta`, never a first comment: CH-101, server a9b6920; then its assign to the face tapped). Pulled down in a conversation there is no composer of its own:
  the conversation's ＋ makes one. Test `TodoColumnTest.theComposerAtTheFootMakesAToDo`.
  Its header (Xavier 2026-12-17: "reuse the header of the other screens… sub header summary of number of them"): "To-dos" with
  `ConvTodoText.summary` ("8 open · 3 of 11 done today") under it, no ring total; on the channel's screen that is the top bar
  (`rememberChannelTodos`), pulled down in a conversation the column's own two lines.

- MSG-111 (SPEC 19.95): a message folds at its author's `---` line, at any length (no iOS "long before" exception): `AuthorFold.of` (core), `AuthorFoldText` around the text
  and `AuthorFoldButton` after the pictures (MessageRow, conversation bubbles but not e-mails); open state shared in
  `AuthorFolds`. A message link's box excerpts `AuthorFold.shown`. Pictures `AuthorFoldShotsTest`.
- To-dos CH-110…113 (the lead 2026-12-20, To-dos column canvas; branch todos-list): the column opens on Nobody (always the
  first face, then me, then the others; tapping the picked face again shows all: `ConvTodoText.faces / FIRST_PICK / tap`). The
  composer holds 300, a comment 2000 (`TextLimit`; the count from 50 before, Send off past it, nothing cut). A row shows the
  2100's first picture (`MediaThumb`) or a file tile (`TodoFiles.tile`); the open to-do lists its files. **A row swipes to the
  right** (`ui/people/TodoSwipeRow.kt`, rules and words `core/model/TodoSwipe.kt`): a little = Me (skipped when on me already);
  past half it stays open on the recent faces (`TodoSwipe.recent` from every 2101 `assign` and conversation step, newest first,
  me left out, 4 at most) and Other… = `Routes.todoGive` / `convTodoGive` (`ui/people/TodoGive.kt`: Give to, Search people,
  Recently, Everyone in <place>); the same choices as accessibility actions. A channel to-do's top bar is who is on it
  (`WhoBar`; dashed face for nobody; "Working on it · Garden crew") and a tap opens `TodoWhoSheet` (`core/model/TodoWho.kt`:
  Assign to me · Give to someone…; on me Start / Stop working on it · Mark as done · Give to someone… · Put it back to Nobody).
  A conversation's to-do has the same bar (`ConvWhoBar`, `ConvWhoSheet`; `Session.setConvTodoWorking`). **The open to-do is ONE feed** (Xavier
  2026-12-20; board phone-todo, iOS 25cb5e2): a channel's `TodoConversation` (done too: no separate timeline / Discussion), a
  conversation's `core/model/ConvTodoFeed` (steps with the channel's words, comments; ties keep arrival order) with no big
  buttons: the ring is the tick, ⋯ Delete for its author, the comment box at the foot. "Add a picture or a file" (with files:
  "Add" at the end of the pictures, before the other files, `MediaWithAdd`) opens the comment box's picker: what is added goes as a comment. Tests `TodoSwipeTest`, `TodoWhoTest` (core), `TodoColumnTest`, `TodoAssignTest` (app), pictures
  `TodoColumnShotsTest`.

- Round of 21 Dec (the lead, on Xavier's word; server main e1ab5d90 / 459c596b CH-115…120, UI-97, MSG-112, EV-94 naming, EV-96;
  iOS did the same on open-belfry/ios ios-round1221 154bb01: read it before changing any of this):
  - CH-115: a change of who is shown at once, its line DIMMED (alpha .45, stateDescription "Sending") until delivered:
    `ConvTodoStep.pending`, `ConvTodo.whoPending` (WHO_STEPS); a channel's from `World.isPending` (`TodoColumn.of(t, pending, me)`),
    a conversation's from `DirectMessages.sendingTodos` (cleared in `onSent` once no outbox item is left for that rumor).
  - CH-116: the open to-do's top bar is `ui/people/TodoTopBar.kt` ("To-do: <title>" over who · state · place, left aligned) with
    every action in ⋯: `TodoWho.menu(who, me, working, done, everybody)`, iOS `TodoWhoRows`' order and rules. Tags `todo-overflow` /
    `conv-todo-overflow`, items `todo-who-<choice>` / `conv-who-<choice>`.
  - CH-117: Give to (`TodoGive.kt`): Unassigned, Everybody (channels only), Me, then the place, each "<done> of <assigned> done"
    (`TodoSwipe.tally`). No Recently section.
  - CH-118 Everybody: 2101 `assign` with `["each","1"]` and no `p` (`Actions.assignEverybody`, off = `unassignEverybody`; a choice
    of the list = `Actions.giveTask`). Read in `World.readTasks`: `Task.everybody / doneBy / assignedBy`, `openFor(people)`,
    `doneForPlace(people)`; a person's own done / undone is theirs only; a p-assign, a claim or an each-unassign ends it. **Screens
    read `Task.forMe(me)`** (done = I did it). `vectors/todo-everybody.json` = belfry-ios's file as is (sha256 18c97fb7…, pinned in
    `TodoEverybodyVectorsTest`). Words `core/model/TodoEverybody.kt`. No "done for everyone".
  - CH-120: the drawer shows five groups / channels per section, then "Show more" (`MenuFold`; unread or open ones first). App
    groups (`pod-apply-…`, `pod-hosts-…`) are named from their records only (`core/model/AppGroups.kt`, a port of iOS: "Hosts of X",
    "Your application to X", "<who>’s application to X"; `Session.refreshAppGroups`: `/me/applications`, `/events/<link>/applications`
    for events I host, kept as `app-groups`); no record = no name. Never publish a renaming event.
  - EV-96: such a group opens straight to its chat (drawer, Groups) with `AppGroupContext` on top (`ChannelBars`; words
    `AppGroupWords`, "View event"; no "View application" yet, as iOS); its empty state has no Invite people. A group's count is its
    39002 members (+ 9000 / 9001), never the 39001 admin list.
  - UI-97: a profile's picture opens large (`profile-picture` → `ImageViewer`). MSG-112 held already (a conversation from a profile is pushed).
  - Follow-ups (the lead, 21 Dec): an open to-do's due date and place are ONE line under the who line, "Due <day> · in <place>"
    (`TodoWho.dueAndPlace`; tappable by the author to change the date; no separate due row); Everybody reads "2 of 4 done" in a closed
    or private group (39002 members, `TodoEverybody.total`), "2 done" in an open channel.
  - Everybody is one of the swipe's recent choices, like a person (Xavier, 2026-12-22): `Actions.EVERYBODY` in `TodoSwipe.recent` /
    `World.todoAssignments`, a channel's list only (`rememberRecentGiven(everybody =)`), not on a to-do that is everybody's already.
    Its face is `EverybodyFace`, never Nobody's dashed one. Every place that shows who has a to-do handles `Task.everybody` and ticks
    by `forMe` (rows, faces, the card in the feed, activity runs, `personTodos`): a new one must too.
  - CH-126 (Xavier, 2026-12-22): in one person's list (a face picked, To-dos, a profile) the ones given by name come first, then
    everybody's, inside each section: `ConvTodoText.sections(list, who)`, `World.myTodos` / `myDoneToday` / `personTodos`. An open
    everybody's is Up next (`ring`), Open is only nobody's. A face stays for whoever has or had a to-do shown by name (`named`).
    A face's count and list read everybody's by THAT person's own mark (`ConvTodo.seenBy`), done before today by me included (`all`).
  - One swipe for every to-do row (UI-84): `TodoSwipeRow` with `channelTodoSwipe`, `TodoListRow` (my To-dos) too; `AssignSheet` is gone.
  - A to-do row's swipe hands its accessibility actions to the row (`TodoSwipeRow { m -> Row(m…clickable) }`): a screen reader stops on
    the clickable row, never on the wrapper.
  - "Make a to-do" writes a mention as plain words, "@Sam Rivera" / "@Somebody" (`World.todoTitle`, `withNames`): no nostr: address, no p.
- A sent item goes into the log BEFORE it leaves the outbox (`Session.sent`), and `buildWorld` reads the outbox before the log, both under
  `rebuildLock`; one in both shows once (`outIds`). The other way round it was gone from the screen for a moment (2026-12-22, found through
  "flaky" tests: `SendSwapTest`). A flaky test is a question about the app first.
- What several threads compute and hand over (`Session.outsideChanged`) is read and handed over under one lock, or an older answer lands last
  (an accepted message request came back; `OutsideDecisionTest`, found through `OutsideTest`, 2026-12-22).
- The menu's order (nav2/drawer, as iPhone): Today, Messages, Mentions, Calendar, Members, Charter, the channels, Archived.
- CH-124 (Xavier, 2026-12-22): groups are on the Groups screen only, never in the menu (its badge without them); the bar's Groups (a wide
  window's row) counts the groups with something new. `World.pods(channel)` = created from it or shared in it (`Group.sharedIn`, a kind 9
  with its `pod` tag); a place only assumed (`parentAssumed`) is in no channel's list and is never said: read `knownParent`. A guest's
  menu keeps the groups they were let into: a guest has no Groups screen.
- Evening round of 21 Dec (server main 70a3176c, channels.md / events.md / ui-rules.md; canvas boards win on layout):
  - CH-121: every face in a thread opens the profile (`MessageRow` did; to-do comments, conversation to-do comments, request replies too).
  - UI-98: a bare address shows `Links.short` (no scheme, no www., one line, "…" at 34); opening and copying use the full one;
    a link with its own words is unchanged.
  - UI-99: a screen pushed from a channel's pull-down menu leaves the menu open (`ChannelMenu.go` no longer closes it; the screen
    keeps `lineKept` saveable and reopens it); `newestTick` only scrolls on a NEW tick, so coming back keeps the feed's place.
  - CH-122: `FilesScreen` / `FilesTab`: chips Images · Files (CH-127: no All, no list of drop box links), an edge-to-edge 3-column square grid with 1 dp gaps, the viewer
    gets every picture (`ViewerImage.more`) to swipe; the drop box is in the ⋯ (`FilesMenu`: New drop box link, Drop box links).
    Photos (`ChannelPlaceKey.PHOTOS`) is the same page on Images. In the info tab `FilesTab(scroll = false)`.
  - EV-93: a meeting's video link is a field (Jitsi proposed), any https link (`videoOk`); same storage as before. EV-98: behind one switch, "Video call"; the link typed is kept while it is off.
  - CH-123: a group's hashtags = `["t", w]` on its current 9002 / 39000 (`Group.tags`, `core/model/GroupTags.kt`: lower case, no #,
    spaces -, 30 chars, 10 at most). **Every 9002 goes through `Actions.groupMeta`, which keeps them** (`tagsNew` changes them); a
    steward by role sends `/group-meta` `tags`. Settings field "Tags", hint "Every member can see these tags." Groups chips:
    one row All · Applications (only if any) · #tags, one at a time, every group listed with mine first, no "My groups"
    (board home/groups-chips). An application's group carries none (EV-94).
  - EV-97: an application's or hosts' group is "in <event title>" from its record (`AppGroupWords.place`), else nothing; World
    no longer gives them the parent `general`.
- The channel's bell follows `Session.notificationsNow` (Xavier, 2026-12-22): every change and answer goes through
  `keepNotifications`; a read never undoes a change still in the outbox (`withQueuedNotifications`, `notificationsTurn`).
- The open to-do (Xavier, 2026-12-22; replaces the drawer, `TodoLevel` and the who line under the title): the top bar's second line
  is who · how far · where (`TodoWho.barLine`) and what is attached (`TodoFiles.counts` of `todoAttachments`), no face: **the tick
  is the only disc on the screen**, level with the title's first line. Under it ONE LazyColumn (`TodoFeed`): the to-do, "Show more"
  / "Show less", then the feed. A conversation's to-do has the same bar.
  - CH-106: ANYONE who may do a channel's to-do edits it (title, description, due date): `Actions.editTask` (kind 1010 from the
    newest version, `World.taskCurrent`; the web's wire, chat 6bb87df), read by `TodoShape.edits` (any author, this place only).
    Each change is a feed line (`TodoShape.changes`); a tap shows that version (`World.todoVersions`). Not built: removing files,
    editing a conversation's to-do (its rumor 1010s are not read here yet).
  - CH-118: an everybody's to-do is under "On you" on Home until I did it (`World.myTodos` reads `Task.forMe`).
  - A face always passes `picture = world.profiles[pk]?.picture`; `Avatar(pk, name)` alone shows only the letter.
- **Applications to an event** (docs/event-applications.md; the lead and Xavier, 2026-12-23): people apply on the web, not here. `core/model/ApplyOnWeb.kt`
  is the rule (belfry.json `event_applications`; unknown = the web), `EventsService.onWeb` asks it, `apply` / `takeTicket` refuse: no 9021
  and no `request` leaves on such a belfry (`ApplyOnWebTest`). `openWebPage` opens chat.<domain>/events/… in a BROWSER: this app claims
  that link itself. In `pod-apply-…` / `pod-hosts-…` nothing is written until the thread keys exist (`AppGroups.WRITES`): `isLocked`,
  `Session.send`, the outbox and `Enc3Groups.seal` / `typingKey` all refuse; the box says "Answer in the web chat for now".
  **Reading them (hosts), steps 1 and 2:** `core/enc/SharedKeys.kt` = the rules for the group key, the thread key and the belfry's device
  labels (port of the web's groupkeys.ts, READING only; `vectors/groupkeys.json`), `core/engine/AppGroupKeys.kt` opens these groups' 8572s
  inside `Enc3Groups.judge` (never an ordinary group's key or device lists; secrets in memory only, never the key store or a pack; a failed check = not
  there; members only from the relay-signed 39002), `core/model/QuestionForm.kt` (forms.ts; `vectors/event-forms.json` = the web's forms.json),
  `core/model/Applications.kt` (records, words, what is shown), `EventsService.applications / loadApplications / decideApplication / asked`. App
  `ui/cards/Applications.kt`: `ApplicationRows` (guest list › Asking), View application in `AppGroupContext`, `ApplicationDecideBar`. Only
  the event's own hosts (`World.hostsApplications`). What this phone can't open is said so (`Applications.CANT_READ`), never "hasn't answered".
  **One switch: `Session.hostApplications`** (the app's `BuildConfig.HOST_APPLICATIONS`: true in debug, false in release and minified; ci.yml and release.yml
  check it). Off = as 0.29.2 (`ApplicationsOffTest`, `AppGroupKeysTest.offNothingIsOpened`): every new piece of this asks it, so main can be released any day.
  Guest list: "Asking N" = who asks; holders after them (`Applications.HOLDERS_MISSING`); join requests of before are the shared `RequestRow` (UI-78), and
  `decideGroupRequest` keeps an event's ticket.
  **Making or rotating a key, and writing there (step 3): show the lead first; the switch stays off in releases until it is in.**
- Xavier's answers of 22 December 2026 (server channels.md CH-109, CH-127 … 130, ui-rules UI-103, UI-104, EV-98):
  - **Moving a to-do** (CH-109, SPEC 19.96): `core/model/TodoMove.kt` is the rule and every word (vectors/todo-move.json, the web's own
    file), `core/engine/TodoMoves.kt` sends: new 2100, its state (`["moved","1"]`: counts, no line), then the old place's `moved`. Into a
    channel or group the move is KEPT (store `todo-moves`) until the new 2100 is OUT, so a refused one can be taken back and one cut by a
    restart ends. A moved to-do is in no list: `World.tasks` / `DmSnapshot.convTodos` are the living ones, `movedTasks` / `movedTodos` the
    others; a screen or a line that may show either reads `taskOrMoved` / `convTodo`. Not FROM Just me (no screen for a personal to-do).
  - A conversation's to-do reads its edits (1010) and description (vectors/dm-todo-edits.json); builds before dropped them, so the
    copies are read once more (`K_TODO_EDITS_REREAD`). Editing one is still not here.
  - The open to-do (CH-130): the bar is who · due · where (`TodoWho.after`; short of room the title is cut, then who); mine has Start, or
    Pause and Done (`TodoSteps`), channel and conversation alike; both comment boxes are the one Composer.
    **Who is working on it: `World.working(t, now)`**, never `Task.isWorking` (an agent's 5-minute heartbeat rule only): a person stays on it
    until Pause, Done or a new assignee. The feed says "started it" / "stopped working on it" once (`TodoWho.workWords`), no line per heartbeat.
  - **One picture viewer** (UI-103): `ImageViewer` takes a list of `ViewerPicture`, each with `Posted` (who, when, the way there). Whatever
    draws pictures says whose they are with `LocalPosted`; never a second viewer.
  - `TimeAndCount` (UI-104) ends every row of a list with times: the time on the name's line, the count under it.
  - "Reachable by e-mail" (CH-128): `/mail-alias` answers `on` / `may_turn`; no `on` = an older belfry, the settings as before. Off:
    `World.mailReachable` hides the address and the e-mail reply.
- "Save picture" (Xavier, 2026-12-22): ⤓ next to ✕ in the full-screen viewer (`PictureSave`): the ORIGINAL file into
  Pictures/Belfry (MediaStore, no permission; Android 8 / 9: the system's "save as"). A `ViewerImage` shown from a bitmap (sealed,
  DM, mail, local) passes `original`, or only the shrunken bitmap could be saved.
- The v1 gate (the lead, 2026-12-22; encrypted.md §12, §17.13; iPhone and the web the same): version 1's KEY events (8560,
  the 30078 anchor, 8561 … 8564, the device name) leave only when a read of belfry.json IN THIS RUN said 1 or had no `encrypted`
  object (`Session.v1Stopped`, `formatReadThisRun`, `EncFormatState.v1KeysAllowed`); a kept 3 stops them without a read. A
  message waits (held, its Why?) while the format is unknown or a kept 1 not confirmed this run (`encWriteFormat`), never sent
  the old way before the read; `readSoon` reads in the background; `encRead` wakes what waited. On a 3 only the owed 8563s go
  (`SealedEngine.dropWaitingKeyWrites`); a person's message is never dropped. Tests can't read belfry.json: every non-demo
  Session in core tests starts with `formatKnownForTests()`; `formatReadForTests(doc)` is a read.

- **The menu under a bar** (CH-133, UI-127, UI-129; the web's ChannelMenu.tsx, docs/panes.md; 29 Dec 2026): ⌄ at the end of every bar
  (`OneHeader(arrow = true)`, tag `bar-menu`), a tap on the title or a drag opens it too; no handle, no bell in the bar. `ui/chat/ChannelMenu.kt`: about, "Group in …", who can
  read it (`World.whoReadsText`; a private group: `GroupLockSheet`), then the web's order, Leave last; `ui/people/ConvPlace.kt`: a private
  conversation's (`ConvMenu`) and its screens (`Routes.convPlace`: todos, photos, files, settings). No "Invite people" there: it is the ＋ on Members.
- **New message** is of every community (`ui/panes/NewMessage.kt`, rules `core/model/NewMessage.kt`): who is picked says which. An address is asked of ONE
  community only, the one it names when that is mine, else the one I write from (PRIV-56). Several people of one community = a group there.
- **The look is the web's** (Xavier, 1 Jan 2027: "Only differences should be using native components when possible."): app.openbelfry.org is the reference for what
  stands where, sizes, icons and words; compare pictures side by side (the web's: ~/agents/belfry/site/.shots/chat/multi*.png). Lists lie flat on the page
  (`PlaceCard`: no frame, no lines), headings 14 sp grey, bold only for unread, `PlaceChip` / `ChipsLine`, badges in the accent. Ours on purpose: NavigationBar, the
  plus at the bottom right, system pickers; the calendar of several communities shows its tabs only while there is an invitation.
- **The bar** (`placesFor(guest)`): Today · Calendar · Messages · Groups · Town. People are no place (UI-131): everyone is in the Town square's ⌄ › Members (`Routes.MEMBERS`). The own tab tapped again = `ShellState.again` (Town: everything, at its newest message).
- **Two panes** from 840 dp (`BESIDE_DP`, AppNav.kt): the lists left (`LISTS_DP`), what they open beside them (`ShellState.beside`), `NothingOpen` until then.
- **The first screen** (`ui/signin/`): `Globe.kt` is a port of the web's globe.ts; `FindStep`'s Continue comes only once a community has answered, and
  `knownLink` takes only links the app knows (a community's plain address is no invitation).
- **Town** (`ui/panes/TownFeed.kt`): one conversation of all channels. Of several communities the chips are NAMES, one for a name whoever has it, only where
  something was said (`chipsOf`); several communities: no field, the + on top asks which (under a name only where I may write). "All channels ›" shows every community on show.
- **Lines about to-dos** (CH-139, vectors/activity-comments.json = the web's file as is): a comment (2103) has a line too, `Previews.COMMENTED` with `ActivityPreview.said` (its first
  words). Town shows the to-do lines of its channels between the messages (`World.townDone`, `DoneRow`; never a group's or a private channel's), folded from four; a tap opens the
  to-do; never unread: `ReadWhatShows` and the counts know only messages.
- **An open event's card in the town square** (EV-125): made from no channel, `EventsService.create(town = true)` / `make` add a kind 9 with the event's address and `a` (`World.cardTown` says
  where, null: nowhere). `Draft.needs` / `OutboxItem.needs` = the event's coordinate: the card waits until the event is out (until then it shows nowhere: the event itself says "Not sent") and goes with it when that is discarded. The form says it only when `cardTown` does.
- **Xavier, 1 Jan 2027** (this overrides what older lines here say): one button at the right of a message's field, in one place and never off: the microphone while there is
  nothing to send, else Send (UI-138; `Composer` without a `limit`, the plus' Message card; tag `composer-send` / `plus-send` for both). The buttons stand beside the text, never under it.
  The round plus has no cross: outside, a swipe down and Back close it; the other kinds are `EDGE`-high strips of colour behind the card, spread by a tap on them or anywhere on the
  title (UI-137). An event is added by an address "or" new, no day at that step (EV-128). Event tabs on one line (EV-129). Messages never says a community, a person's profile does
  (`ProfileCommunities`, MSG-118). After Share earlier messages nothing asks for an OK; a failure is said on the card (ENC-120). Pictures: `January1ShotsTest`.
- **The plus' cards, 2 Jan 2027** (UI-141…143): the hour opens the picker at once; "All day" is on the back of an event's card. Turning: the others go behind it first (`away`), then it
  turns; back they come last. The cursor is in the first field by `Hands.write` alone, never by a field of its own; while a card's field goes, an unseen one (`keeper`) has the cursor, so the
  keyboard stays; the line under the card keeps its room (64 dp) with the keyboard too, until the names stand inside the card (UI-139): then it goes. An expense: the cursor in
  "What was it for?", not the amount (a number keyboard has another height). No real keyboard runs in the tests: that it stays up is only seen on a phone. Tests `PlusTest`, frames `PlusCardsShotsTest` (by hand).
- Known limit: two sends at the same moment in one conversation, while the phone's key storage refuses, can leave one message nobody can read (`Enc3.encryptPeople`; the cure needs both: `unsaved`
  set where the key is held, and `storeReady()` asked again after the key is picked).
- Search (UI-134): not on Today; in Town › All channels.
- **What is replaced whole** (SPEC 19.107, the web's rebase.ts, vectors/save.json): a clash is never merged: nothing is saved and the person is asked. A
  rare case more is refused with its reason, never built for (the lead, 29 Dec 2026).
  What the person sees (the web's ui/Conflict.tsx): `core/model/Conflict.kt` (`World.conflicts(h)`, `conflictOf`, every word), `ui/people/Conflict.kt`
  (`ConflictMark` on my picture in Me and by a channel's name, `ConflictDot` on my picture in every place, `ConflictSheet`), a row in Me. Closed without an
  answer the ! stays. Tests `ConflictTest`, `NewestFirstTest`; pictures `ConflictShotsTest`.
- **An open to-do** (Xavier, 29 Dec 2026): ⌄ at the end of its bar opens the menu under it, as on every screen (`TodoTopBar`, which holds the rest of the screen as its
  content; no ⋯). On the screen itself no Edit, no due date row and no "Add a picture or a file": they are in the menu, a file goes with a comment. "Show more"
  (`TodoMore`) only under a description that `TodoShape.folded` cuts. The microphone stays beside Send while no TEXT is written, a picture attached or not.
- A tap in a feed (`Modifier.onTapThrough`) and the menu under the bar opened put the keyboard and a new expense away (Xavier, 29 Dec 2026). What is in the expense
  stays: its fields as a form draft, its photos in `ExpenseInput`. Never while it is being sent. A scroll puts nothing away. Not around a text field.
- A test that waits for a screen after a tap: `waitOrSay` (DemoShots) says what is on the screen when it never comes.
- **Expenses** (open-belfry/server docs/expenses.md, EXP-…; the web's hand-over of 29 Dec 2026). `core/model/Expenses.kt` = the web's `expenses.ts`
  line by line (vectors/expenses.json, its file as is): change both together. A record is a 2110, an edit a 1010 with the WHOLE new
  version, a comment a 2103 with `k` 2110; never a kind 5 / 9005. `ExpensePlace` = one account, a channel or group or a private
  conversation (`n:…`): who is in it, who may do what, what waits; screens (`ui/expenses/`) and `SessionExpenses.kt` take its id and never
  ask which it is. Words and typed amounts: `ExpenseWords.kt` (`readAmount` never guesses: "1.250" is refused), what is being typed `ExpenseForm`.
  - The setting is `["expenses", who | "off", unit]`, read like `archived` (the newest that carries a valid one); **every 9002 says it again**
    (`Group.kept`, `Expenses.keptWith`; one a newer app wrote stays as it is). belfry.json `expenses` guards only turning it on.
  - An edit is dated after the version it changes, never more than 300 s ahead (`changeExpense`, `sendConvTodo`); one dated ahead of the
    8572 it came in is dropped when read (`Enc3Groups`, `DirectMessages.takeMoney`).
  - A private conversation's (rumors, format 3 only) are kept in `dm-expenses`, never as to-dos or messages; older builds had dropped them:
    read once more (`K_MONEY_REREAD`), a channel's too (`K_EXPENSES`). A record's title never gets its photos' addresses.
  - Known limits: one not out yet can only be taken back; of a form left, who has which part starts afresh.
  Tests `ExpenseWordsTest`, `ExpensesHereTest`, `Enc3PeopleTest.anExpense…` (core), `ExpensesTest` (app), pictures `ExpensesShotsTest`.

## UI rules (the owner's, not negotiable)

- Every button disables itself the moment it is tapped and shows progress until its work is done.
  Use the shared `BusyButton` / `rememberBusy` helpers; never a bare `Button(onClick = { launch… })`.
- Menus and sheets are Discord-style lists: grouped rows, a line icon on the left. Never stacked
  bordered buttons.
- Discord is the reference for layout and behaviour.
- No horizontal scrolling of a screen. A back arrow never pushes a screen.
- On a list screen "add one" is an icon top right (the ＋ of Groups, Members), never a first row.
- The Belfry look: near-black / white surfaces (`ui/theme`), dynamic colour off.

## Rules

- Push freely to `opencollective/belfry-android` (moving to `open-belfry/android`, Xavier 2026-11-30;
  the other new homes: `open-belfry/server`, `open-belfry/chat`, `open-belfry/ios`). The updater asks
  GitHub by repository id (1452303510, kept by a transfer) and follows downloads under both the old
  and the new address (`AppUpdate.DOWNLOADS`): never narrow that list before every installed app has
  a release that knows the new one. Ask before: GitHub secrets, store submissions,
  other repos, anything on the Belfry servers. Never write to the live communities (belfry.sh,
  enspiral.eu) from tests: use the demo mode.
- Never print or commit secrets. Commit messages end with the Co-Authored-By / Claude-Session
  lines.

## Known debt

- The owner runs it on an e-ink tablet since 2026-11-12, but nothing here was checked on a device by
  an agent: only JVM tests (core) and Robolectric renders (app). Written blind and waiting for his
  word: the camera scanner, switching accounts on a real belfry, the recorder (microphone, the
  foreground service, focus, the notification's buttons), push with several accounts.
- The toolchain is pinned to late-2024 versions (AGP 8.7.3, Kotlin 2.0.21, Compose BOM
  2024.12.01, target SDK 35) because they were known to work together without a local build.
  Upgrade in one step with CI before any store release (Play requires a recent target SDK).
- `World` is still made anew on each change (coalesced to one per 100 ms), but built on the
  snapshot before (SPEC 19.22): the per-channel views of untouched channels, profiles, calendar
  and proposals are taken over when only everyday events arrived; `tasks`, `pinned` and
  `webPage` read an index. Still whole-log work per snapshot: the indexes themselves (`byH`,
  `byKind`, the sort), `groups`, `deleted`, `edits`; `search` scans every message; `proposals`
  scans its channels when it is worked out. `core/.../model/PerfTest` times a 30 000-event log
  on every CI run (artifact `perf`; a runner's JVM, not a phone).
- The channel screen draws its rows from a snapshot held until `World.feedKey` changes
  (`rememberFeedWorld`): if a row ever shows something stale, the thing it reads is missing from
  the key (or from `World.isEveryday`). The thread screen and the other lists still redraw on
  every snapshot.
- The release APK is not minified. CI builds a `minified` variant (R8 + resource shrinking,
  `app/proguard-rules.pro`, debug-signed, artifact `belfry-minified-apk`) so the rules are
  checked on every push; nobody has run it on a phone. Turn minification on for `release` after
  that.
- The engine tests poll with time limits and could flake on a slow runner.
- App Links hosts are fixed in the manifest (`chat.belfry.sh`, `chat.enspiral.eu`, `chat.opensourcevillage.org`): a manifest
  placeholder cannot hold a list. Another community = another `<data>` line, or a per-community
  build.
- Day and time labels in the channel line are fixed English / 24 h, not the device locale.
- Push has never run end to end (no Firebase project yet; SERVER-NEEDS 3).
- `Secrets` (Keystore AES-GCM) cannot run under Robolectric; its test skips there.
- Gestures written blind: the photo viewer (pinch, double-tap, swipe down inside a pager) and the
  pull-down's handle. Robolectric drives a double-tap and a swipe; a real finger may differ.
- The audio player has never made a sound; `POST /meeting-guests` never met a belfry.

## The belfry ended this phone's session (SPEC 19.85, docs/encrypted.md §16.6)
`removed: true` CLEARS only with `why: you` and the signed lists' proof (`EncDevice.shouldWipe`); every other case CLOSES
(`AccountRecord.closed`, `Phase.Closed`): everything stays, nothing opens or connects. Never add a path that deletes an
account's things on a server's word alone. Anything that walks `accounts` must skip or name closed ones. What a closed
account shows carries no person's name. A new kind of write: decide its place in `Outbox.afterSignIn`.
