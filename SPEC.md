# Belfry chat client specification

Version 0.1 (2026-11-09). Platform-neutral: what any client (iOS, Android, web) must do to be a
correct chat client for a **belfry**, a community's self-hosted server. Derived from the web chat
(the reference implementation: `village-app`, branch `belfry-chat`, files named below) and the
belfry's server code (`collective-belfry`, `services/onboarding/belfry_onboarding/`).

Conformance is checked with the shared test vectors in [`vectors/`](vectors/) (section 17).
Where the web pattern and a platform's conventions differ, section 16 lists the choice each
native app made; the protocol rules (sections 1 to 15) are the same everywhere.

Words: MUST / SHOULD / MAY as in RFC 2119. "Group" and "channel" mean the same thing (a NIP-29
group). Times are Unix seconds. Keys are 64-char lowercase hex unless written `npub…`.

Open questions are collected in section 18 and marked **(Q n)** where they arise.

---

## 1. Discovery

A client asks the person for one thing: the community's **domain** (e.g. `belfry.sh`). An app
built for one community MAY ship with its domain.

1. `GET https://<domain>/.well-known/belfry.json` (no auth; CORS open). Cache it; on failure use
   the cached copy (the app MUST open offline). Android also asks it again on a return to the foreground, at most every
   5 minutes (with the ETag); when it names other relays than the session uses, the account opens again on them at once
   (outbox and store carried over; SRV-78).
2. Endpoints, with the fallback when a field is missing (`src/config.ts`):

| What | belfry.json | Fallback |
|---|---|---|
| Community name | `name` | the domain |
| Groups relay (NIP-29) | `relays.groups`: the same rule as `relays.community` (SRV-78) | `wss://groups-relay.<domain>` |
| Community (members) relay | `relays.community`: `wss://` on the belfry's own names only (the domain, `domains`, their subdomains), no user info, no path beyond `/`, no query or fragment, taken as `wss://host[:port]`; anything else is ignored and the relay in use kept (SRV-78) | `wss://relay.members.<domain>` (SRV-78, 2026-12-14; was `relay.<domain>`; `belfry.sh`: `wss://relay.belfry.sh`) |
| Signer (bunker) relays | `relays.signer[]` | `wss://bunker.<domain>` |
| File server (Blossom) | `blossom` | `https://blossom.<domain>` |
| API base (NIP-98) | `api.base` | `https://belfry.<domain>/api/v1` |
| Guest links | `api.channel_invites` | `<api base>/channel-invites` |
| Sign-in authorize | `sign_in.connect.authorize` | `https://belfry.<domain>/connect/authorize` |
| Sign-in token | `sign_in.connect.token` | `https://belfry.<domain>/connect/token` |
| Sign-in logout | `sign_in.connect.logout` | `https://belfry.<domain>/connect/logout` |
| Community admins | `admins[]` (64-hex only; drop anything else) | none |
| The chat on the web | `apps[]` entry named `Chat` → `url` | `https://<domain>/chat/` |

   Today's live documents (belfry.sh, enspiral.eu) have no `api.base` or `api.channel_invites`
   and their `api.*` entries point at `pass.<domain>/api`. The web chat uses
   `https://belfry.<domain>/api/v1` regardless; clients SHOULD do the same until `api.base`
   is published **(Q1)**.
3. Well-known keys, from NIP-05 on the apex (`https://<domain>/.well-known/nostr.json?name=…`),
   cached, refreshed at start:
   - `_smtp`: the **mail bridge** key (sends/receives e-mail as Nostr Mail, section 10).
   - `_groups`: the **groups key**, which posts e-mail cards in shared inboxes and guest joins.
   - `<username>`: a member's key (resolving `name@<domain>` when starting a DM).

## 2. Sign-in (OAuth 2.0 code + PKCE → NIP-46)

The member's secret key never lives on the device. Sign-in yields a **bunker URL**: a NIP-46
remote signer session on the belfry's signer (Keycast) that signs as the member.
(`src/core/auth.ts`, server `connect.py`.)

1. Make `state` (24 random bytes) and `code_verifier` (48 random bytes), both base64url without
   padding. `code_challenge = base64url(SHA-256(ASCII(code_verifier)))`, method `S256` (the
   server rejects challenges shorter than 43 chars).
2. Open, in the system browser session (not an embedded web view):
   `GET <authorize>?client_id=<id>&redirect_uri=<uri>&scope=policy:belfry-event&state=<state>&code_challenge=<challenge>&code_challenge_method=S256`
   Optional `prompt=none` for a silent attempt (the server answers `error=login_required`).
3. The person types their e-mail and a mailed 6-digit code (or is already signed in to
   `belfry.<domain>` in that browser). The server redirects to
   `<redirect_uri>?code=…&state=…` or `?error=…&state=…`.
4. Check `state` equals the one sent. `error=access_denied` → "Sign-in was cancelled."; any
   other error → a fixed "Not signed in" message (never echo the URL's text).
5. `POST <token>` with JSON `{grant_type:"authorization_code", code, client_id, redirect_uri,
   code_verifier}`. `client_id` and `redirect_uri` MUST be byte-identical to step 2.
   Answer: `{"bunker_url":"bunker://<signer pubkey>?relay=wss://…&secret=…", "token_type":"bunker",
   "pubkey":"<member hex>", "npub":"…"}`. Errors: `{"error":"invalid_grant" | "app_not_approved"
   | "own_key" | …}` with 4xx; map each to a fixed message.
6. Generate a **client key** (random secp256k1 secret) for this device, kept in secure storage
   and reused for this session. Connect to the bunker (NIP-46, section 3).
7. Cache the member's pubkey (`pubkey` from the token answer, else `get_public_key`) so the
   app opens offline.

**Which apps may sign in.** `connect.py` gives a session only to approved apps: the belfry's own
web apps (`https://<domain>/<app>/`) and addresses an admin approved. A return address MUST be
`https://` (or `http://localhost`). A native app's custom-scheme redirect is therefore refused
today: see `SERVER-NEEDS.md` **(Q2)**.

**Sign-out**: forget the bunker URL and client key, `POST <revoke>` `{token, client_id}` (best
effort, 3 s; the connect endpoint just answers ok), wipe all local data (events, outbox,
decrypted messages), optionally open `<logout>?return_to=<redirect_uri>` to end the browser
session.

## 3. The remote signer (NIP-46)

- Parse `bunker://<remote-signer-pubkey>?relay=<wss>&relay=…&secret=<s>`.
- Requests are kind 24133 events from the client key, `p`-tagged to the remote signer, content
  = NIP-44 v2 encrypted JSON-RPC `{"id","method","params"}`; answers likewise
  `{"id","result"|"error"}`. Subscribe on the bunker relays to `{kinds:[24133], "#p":[client
  pubkey]}`. (nostr-tools' `BunkerSigner` also accepts NIP-04 answers; clients SHOULD try
  NIP-44 first and MAY fall back to NIP-04 for decrypting answers.)
- First `connect` with params `[remote-signer-pubkey, secret]`; answer `"ack"` (or the secret).
- Methods used: `get_public_key`, `sign_event` (param: the unsigned event JSON as a string, with
  `pubkey` = member), `nip44_encrypt [peer, plaintext]`, `nip44_decrypt [peer, payload]`,
  `nip04_decrypt [peer, payload]` (old DMs only).
- Every request has a **20 s timeout**. On a timeout the connection is rebuilt and the request
  fails (the outbox retries later). A phone that slept may hold a dead socket without knowing.

## 4. Relays

Two relays carry the chat (`src/core/sync.ts`):

- **groups** (NIP-29, zooid): channels and everything in them.
- **main** = the community relay (members only): profiles (kind 0), calendar, proposals' texts,
  and the member's DMs and e-mail (gift wraps), delivery reports.

Connection rules:

- NIP-42: when a relay sends `["AUTH", challenge]`, sign kind 22242 with tags
  `[["relay", url], ["challenge", c]]` and send `["AUTH", event]`; after `["OK", id, true]`
  re-send the subscriptions. A publish answered `auth-required:` → authenticate, publish once more.
- Reconnect with backoff `min(30 s, 0.8 s × 2^attempt)`; reset attempts on wake-ups. (Android since 19.50: 1 s, 2 s, 4 s, 8 s, 16 s, then 30 s; dead sockets: 19.50.)
- Wake-ups: network back online, app back in the foreground, a **15 s watchdog** while signed
  in (reconnect closed relays; flush if anything is queued). Going offline drops the sockets.

Subscriptions (resent after every (re)connect and AUTH; `since` overlaps to catch late events):

| Relay | Filter |
|---|---|
| groups | `{kinds: KINDS_GROUPS, since: latest(KINDS_GROUPS) − 3600, limit: 2000}` |
| main | `{kinds: [0, 31922, 31923, 31925, 30023, 5], since: latest − 3600, limit: 2000}` |
| main | `{kinds: [1059], "#p": [me], since: latest(1059) − 3 days, limit: 1000}` (wraps are back-dated up to 2 days) |
| main | `{kinds: [4], "#p": [me], since: latest(4) − 3600, limit: 500}` and the same with `authors: [me]` |

`KINDS_GROUPS = [0, 39000, 39001, 39002, 9, 1111, 7, 9007, 9002, 9008, 9000, 9001, 9005, 9021, 9022, 1068, 1018, 5, 1985, 30078, 2100, 2101, 2102, 2103, 8534, 8535, 8536, 8538]`.
A chat-only client MUST subscribe at least to `0, 39000-39002, 9, 1111, 7, 5, 9000, 9001, 9002, 9005, 9007, 9008, 9021, 9022, 1985, 30078`.

Access: the groups relay decides whether someone is in. A `CLOSED` or refusal whose reason starts
with `restricted` or `blocked`, or mentions `pass`/`member`, means "no access (yet)"; after the
groups relay's first EOSE the person is in. Guests (section 13) are in on the groups relay and
refused by the community relay: only the groups relay's verdict counts.

First channel: if after the groups relay's EOSE there is no 39000 at all, the client creates
`general` (9007 then 9002 `name=general`, `about="Everything about <name>. Say hi 👋"`), once.

Events are stored locally by id (dedupe) and every view is derived from the local log (section 6).

## 5. The outbox

Every write is saved locally **before** anything goes on the network, and shows at once
(`src/core/sync.ts`, `store.ts`):

- An outbox item: `localId`, `target` (`groups` | `main`), `kind`, `content`, `tags`,
  `created_at`, attachments, `status` (`queued` | `failed`), `tries`, `error`, optionally a
  pre-signed event (`signed`, gift wraps) and the DM it carries (`dm`).
- `created_at` MUST strictly increase per client: `max(last + 1, now)`.
- Every queued event gets the client tag appended: web `["client","osv-village"]`; native apps
  `["client","belfry-ios"]` / `["client","belfry-android"]`.
- Unsent items show in the feed as if published, marked: "Sending…" (never tried), "Waiting for
  connection…" (tried), or "Not sent: <reason> · Retry" (failed). Retry → `queued`, flush.
- **Flush** (one at a time; a request during a flush runs it again after): walk items by
  `created_at`; skip `failed`; skip items whose target is **stalled** in this pass; sign (if not
  pre-signed), upload attachments, publish (15 s for the connection, 15 s for `OK`).
  - `OK true` → remove the item; the signed event joins the log.
  - Error starting `duplicate:` → counts as sent; remove.
  - **Permanent** (`^(blocked|invalid|restricted|pow|duplicate|error):` or
    `/not allowed|denied|unauthori[sz]ed/i`) → `failed`, `tries+1`, keep the reason; does not
    block later items.
  - Anything else (timeouts, `auth-required:`, `rate-limited:`, no connection, upload errors) →
    stays `queued`, `tries+1`, and its target is stalled for this pass (order kept per relay;
    other relays continue).
    (Android since 19.50: only its lane waits, see there.)
- Flush runs on: enqueue, relay connected, online, foreground, and every 15 s while something is
  queued. The outbox and its attachments MUST survive app restarts.
- Pre-signed gift wraps (DMs, e-mail) go through the same outbox (`enqueueSigned`). A DM counts
  as sent once no wrap for **someone else** is left (the self-copy may follow).
- The copies' order (28 Dec 2026, `outbox.json` "copies"): a wrap's `created_at` is random, so a
  1059 / 21059 stands in line by when it was **queued** (`queued_at`, `seq` within a second), the
  other people's copies before my own, one line per recipient. One stored by an older build without
  `queued_at` stands by its date, before the new ones. A copy refused for now holds only later
  copies to the same person; no answer holds the relay as in 19.50.
- A group's event that would leave readable goes only once that group's settings (39000) were read,
  signed in, on the connection it leaves on (`GroupsHere`; one read of them all per connection).
  A group counts only when its 39000 was IN the answer; one missing is asked for by name (cut
  answers). No answer: it waits. A complete answer by name without the group: "Not sent" with Try
  again, but a group whose 9007 / 9002 waits here or went less than 2 minutes ago is asked for
  again. Not where the format is 1.
  The read lasts while the live subscription asked for beside it (every 39000, no `#d`) stands,
  answered with EOSE. While none does (ended by the relay, or just asked again), a read serves only
  the send that asked for it. Nothing counts for a group while a 39000 of it came in that isn't
  kept yet (from its receipt on) or that the phone couldn't keep, and an answer older than the
  newest one kept counts for nothing. The same for typing, and for the look right before it goes.
- Whether a group is private: of two 39000s of one second the one with `private` counts; `private`
  in a 9007 / 9002 counts at once, and over a `public` of the same second. Once the newest 39000
  says `private`, only a later 39000 undoes it, never a 9002 / 9007 (sent, waiting or refused; its
  name still shows). For the rest, within a second the 39000 comes after the 9007 / 9002.
- Two 39000-39003 of the relay's key, same kind, `d` and second (`RelayCopies`): the relay keeps the one it made last, whatever its id. Its
  answer to a question sent after both were here decides, also with one held already; kept over a restart. Until then the last that came
  live is shown, before one from an answer (of two answers, the one asked later). A 39000 with `private` always counts. While two member
  lists wait for that, a private group's messages, keys and packs wait (asked first), typing is dropped. The same while one came in that isn't kept yet, or that the phone
  couldn't keep (`ListsComing`).
- Attachments (Blossom BUD-02): `PUT <blossom>/upload` with the bytes, `Content-Type`, and
  `Authorization: Nostr base64(kind 24242 {content:"Upload <name>", tags:[["t","upload"],
  ["x",sha256hex],["expiration",now+600]]})`. Then add
  `["imeta","url <url>","m <mime>","size <n>","x <sha256>","dim <w>x<h>","alt <name>"]` and
  append the URL on its own line to the content.

Vectors: `outbox.json` (error classes, a multi-round sequence, a message's copies).

## 6. Event log and derived state

Everything is a pure function of the local event log plus queued outbox items.
Ordering everywhere: `created_at` ascending, ties by `id` ascending (string compare).

**Deletion** (`deleted()` in `model.ts`): an event id is deleted if a kind 5 by **the same
author** lists it in an `e` tag (or its address in an `a` tag, `kind:pubkey:d`), or a kind 9005
(moderator removal; the relay only accepts those from moderators) lists it in an `e` tag.

**Profiles** (kind 0, latest per pubkey): `name = display_name || name`, `picture`, `nip05`.
A guest's name comes from the 9000 that admitted them (`name` tag, ≤100 chars) until they have
a profile. Display name: "You" for me; else name, else the nip05's local part, else the first 12
chars of the npub + "…". `realName` (for e-mail From lines and mentions): never "You".

## 7. Channels (NIP-29)

Derivation (`groups()`), processing events in log order; the group id is the `d` tag for
39000-39003, the `h` tag otherwise:

- Metadata `name`, `about`, `picture` from 9007, 9002 and 39000: per field, the latest wins.
  Access `closed` / `open` tags and `prompt` likewise. Default name = the id.
- Admins: the author of any 9007 (the creator; Belfry's relay patch) plus every `p` of 39001.
- Members: the `p` tags of the latest-processed 39002 replace the set; then 9000 adds `p`, 9001
  removes `p`; any kind 9 author is added; 9021 adds its author (open group) or files an
  application (closed group); 9022 removes its author.
- Applications (closed groups): the latest 9021 per person, unless they are a member or a 9000 /
  9001 for them is at least as recent.
- Type by id prefix: `ws-` or `ev-` = event, `pod-` = pod, `prop-` = proposal, else channel.
- Parent (pods, proposals): the `h` of the first kind 9 carrying `["pod", id]` or
  `["proposal", id]` outside the group itself; default `general`.
- `lastActivity` = latest kind 9 in it (else its first event).
- A 9008 (delete group) with that `h` removes the group.
- Order: `general` first, then by `lastActivity` descending.

Actions (vectors `actions.json`): create = 9007 `[["h",id]]` then 9002 `[["h",id],["name",…],
["about",…]]`, id = `slug(name) + "-" + 4 hex`; edit = 9002; join = 9021 (content = answer to
the prompt for a closed group); leave = 9022.

Vectors: `groups.json`.

## 8. Messages, reactions, threads

**Messages**: kind 9 with `["h", group]`, not deleted, by log order. Media: each `imeta` tag
(fields `"key value"`); keep only `url` starting with `http:`/`https:`; the URLs are cut out of
the text, which is then trimmed. Topics: `t` tags, lowercased, deduplicated.
Special posts: a message with an `a` tag of a calendar event (31922/31923) is an event card; with
`["pod",id]` a pod card; with `["proposal",id]` a proposal card; `["client","belfry-mail"]` is a
member's e-mail posted by the bridge ("via e-mail", `subject`, the leading `**<subject>**` line
removed from the text); from the groups key with `mail-from` an inbox card; from the groups key
with `["client","belfry-mail-out"]` an answer sent as the channel. A native client MAY show
cards as plain messages at first (they carry readable text).

**Posting** (`postMessage`): `kind 9`, content = text, tags `["h",g]`, then `["t",x]` for: the
open topic (if any), `announcement` (admins only), and each hashtag in the text (deduplicated,
in that order); then mention `p` tags (section 9).

**Day separators**: a separator before the first message and whenever the local calendar day
changes. **Grouping**: a message starts a new block (avatar + name + time) after a day change, a
different author, or more than 300 s since the previous message.

**Reactions** (NIP-25): kind 7 in the group, `["h",g],["e",message],["p",author],["k","9"]`,
content = the emoji. Interpretation: target = the **last** `e` tag; `+` or empty = 👍;
content longer than 16 UTF-16 code units is ignored; per message, per emoji, the set of
reacting keys; sorted by count descending (ties: first seen first). Tapping my reaction again
removes it: kind 5 `[["h",g],["e",<my reaction id>],["k","7"]]` (if my reaction is still in the
outbox, it is not sent at all). Default emoji row `👍 ❤️ 😂 🎉 🙏 👀`, the person's most used first.
Vectors: `reactions.json`.

**Threads** (NIP-22, `postThreadReply`): kind 1111 in the group:
`["h",g],["E",root.id,"",root.pubkey],["K","9"],["P",root.pubkey],["e",root.id,"",root.pubkey],
["k","9"],["p",root.pubkey]`, then hashtags, then mention `p` tags (skipping the root author).
A reply belongs to the root named by its **`E`** tag. Replies never show as channel messages.
Per root: count, latest time, distinct authors in order.

- **Inline thread**: long-press a message → react or **Reply**. Reply unfolds the thread under
  the message: the **latest 3 replies**, "Show N earlier replies" for the rest, a reply box, and
  Hide. A message with replies shows a chip: up to 3 faces, "N replies", time of the latest.
- **Resurfacing**: an older thread shows again in the feed **at its latest reply** when at least
  one channel message came strictly between the root and that latest reply: a line "<last
  author> replied to <root author>: “<root snippet, 80 chars>”" with the reply's first 140 chars.
  Tapping it unfolds the thread there. Feed order: by time; at equal times messages first.
- Guest joins (section 13) are feed items too.

Vectors: `threads.json`, `messages.json`.

**Delete my message**: kind 5 `[["h",g],["e",id]]`.

## 9. Mentions, hashtags, Markdown

**Mentions** (NIP-27): in the text as `nostr:npub1…`. On send, every valid npub in the text
becomes a `["p",hex]` tag (deduplicated, first appearance order; invalid ones skipped).
Belfry e-mails mentioned people (`mentions.py`). Composer: typing `@` plus up to 30
letters/digits/`_.-` right after a space or at the start opens a picker of people whose name has
a word starting with the query; a pick inserts `@Name ` and on send each picked `@Name` (longest
names first) becomes `nostr:<npub>`. Shown as `@<realName>` (highlighted when it is me).

**Hashtags**: `(^|[^\p{L}\p{N}_&/])#([\p{L}\p{N}_][\p{L}\p{N}_-]{0,48})`, lowercased,
deduplicated. Pinned topics of a channel: the latest kind 1985 with `["L","#t"]` in the group;
its `["l",topic,"#t"]` tags in order.

**Markdown subset** (never rendered as HTML): blocks = paragraphs (single newlines are line
breaks), `#`..`###` headings, `-`/`*`/`+` and `1.`/`1)` lists, `>` quotes, ``` fences; inline =
`**bold**` `__bold__` `*italic*` `_italic_` `` `code` `` `~~strike~~` `[text](url)` (only
`https?://` and `mailto:` become links; others stay literal) and bare `https?://` URLs (trailing
`.,;:!?'")` not included). The exact algorithm (regexes, precedence, the quirks it keeps, e.g. a
fence right after a paragraph line stays text, `snake_case` italicizes) is pinned by
`markdown.json`; compare after merging adjacent text nodes. Plain text nodes in chat messages
are further split into mentions and #topics (same file).

Vectors: `mentions.json`, `markdown.json`.

## 10. Direct messages and e-mail

(`src/core/dm.ts`, `mime.ts`.) All on the **community relay**; decrypted messages are kept on
the device only and wiped at sign-out.

**Receiving**: for each kind 1059 `p`-tagged to me: decrypt the content with NIP-44
(`peer = wrap.pubkey`) → a seal (kind 13; MUST verify its signature) → decrypt its content
(`peer = seal.pubkey`) → the rumor. Drop it if `rumor.pubkey ≠ seal.pubkey`. Kind 4 (NIP-04,
read only) from or to me: peer = the other side. Remember processed wrap ids. If decryption
times out (signer away) stop and try again later; other failures mark the wrap as seen.

**Conversations** (`Conv` key):
- Nostr: `n:` + the sorted pubkeys of everyone in the rumor (author + `p` tags) minus me,
  comma-joined (`n:<me>` for notes to self).
- E-mail: `m:<address>|<subject key>`; `m:<address>` alone = a new e-mail not yet sent.

**NIP-17 send** (kind 14 rumor: `pubkey=me`, `tags=[["p",peer]…]`, `content=text`, id computed,
unsigned): seal = kind 13 signed by me (through the signer), content =
`nip44_encrypt(recipient, rumor JSON)`, `created_at` random up to 2 days in the past, no tags;
wrap = kind 1059 signed by a fresh one-time key, `["p",recipient]`, content = NIP-44 of the seal
with the one-time key, `created_at` back-dated likewise. One wrap per recipient **and one for
me** (other devices see what I sent). All wraps go to the outbox (target main); the message
shows at once as pending.

**E-mail (Nostr Mail)**, through the bridge (`_smtp` key):
- Incoming: a 1301 rumor from the bridge with `mail-from` (sender address), `email-id`,
  `subject`, `belfry-auth` (`pass` = DKIM/SPF aligned, shown as verified), content = the RFC 2822
  message, or empty with `x`, `url`, `decryption-key`, `decryption-nonce` for a large one stored
  on Blossom (AES-256-GCM; key and nonce base64).
- Text = the new part of the mail (section 10.1); `fromName` from the `From` header.
- **Thread key**: base subject = the subject with leading `re fw fwd aw sv tr wg antw rif r`
  prefixes removed (case-insensitive, optional `[n]`, any spaces before `:`, repeated); subject
  key = `encodeURIComponent(lowercase(base) with whitespace runs → one space)`, or `-` when
  empty. A mail joins the thread that its `In-Reply-To` (first) or `References` (last to first)
  names among known mails **with the same address**; else the thread of its subject key.
- Sending: needs my address (`<username>@<domain>`, from my nip05) and the bridge key. Build the
  mail (section 10.1); rumor kind 1301 tags `[["email-id",uuid],["mail-from",me@domain],
  ["rcpt-to",to],["subject",s]]`, content = the raw mail; wrap to the bridge and to me. In a
  thread: answer its last mail with `Re: <base subject>`, `In-Reply-To` = that mail's
  Message-ID, `References` = its references + its id. A new mail needs a subject and becomes
  the thread `mailThreadOf(to, subject)`.
- Delivery reports: kind 7679 from the bridge on the community relay, `["r", email-id]`,
  `ephemeral-pubkey` tag; content = NIP-44 (with that ephemeral key as peer) of
  `{status: delivered|failed|delayed|queued, details?, smtp_response?}`. Query
  `{kinds:[7679], authors:[bridge], "#r":[open ids]}` 3, 10, 30 and 90 s after a send is out.
- Unread: per conversation, messages not mine newer than the last read time (local only).
- Starting a conversation: a member's name or nip05, a 64-hex key, `name@<domain>` (resolved
  by NIP-05; else e-mail), or any other address (e-mail).

### 10.1 MIME

Reading: headers (first occurrence wins, folded lines joined), RFC 2047 encoded words (B and
Q), `base64` / `quoted-printable`, `multipart/*` (depth ≤ 8), attachments (a disposition of
`attachment`, or a name on a non-text part). Text = the plain part, else the HTML part as text;
then the new part only: stop at a line `On … wrote:`, `Le … a écrit :` or `----- Original
Message -----`, drop lines starting with `>`, collapse 3+ newlines. Writing: UTF-8,
`multipart/alternative` with the text as written (`text/plain`) and the Markdown rendered as
escaped HTML (`text/html`), both base64 (76-char lines); headers `From: "<name>" <addr>`,
`To: <addr>`, `Subject` (encoded word if not ASCII), `Date`, `Message-ID: <uuid@domain>`,
optional `In-Reply-To`/`References`, `MIME-Version: 1.0`.

Vectors: `mail-threads.json`, `mime.json`, `events.json` (gift wraps).

## 11. Seen events and "active this month"

Opening a channel publishes, **at most every 6 hours per channel** (checked against my latest
seen event and the last one sent from this device), kind 30078 `[["d","seen:<id>"],["h",<id>]]`,
empty content. A closed pod I'm not a member of is not marked.

`recentlyActive(id)`: the people with a seen event for that channel, or a kind 9, 1111 or 7 in
it, in the **last 30 days**; with each one's latest time; most recent first; if the channel has a
member list (members ∪ admins non-empty) only those people. The channel header shows "N active
members this month" (or "Nobody active this month yet") and their avatars. Vectors:
`recently-active.json`. See **(Q4)** about card-posting keys counting as members.

## 12. Admin rights and channel settings

`canAdmin(channel)` = I am one of its admins (section 7) **or** a community admin: a key in
belfry.json `admins` (64-hex only) or in `access.admins`. Unknown channel → false. Vectors:
`can-admin.json`.

Admins see **Settings**: name and description (9002 with `name`, `about`), and the **shared
inbox** switch: kind 30078 `[["d","belfry:inbox:<id>"],["h",id]]` content `{"on":true|false}`; the
setting counts only from the channel's own admins (latest wins). Until 2026-11-21 the `d` was
`belfry:inbox` alone, so one admin's switch for a channel replaced theirs for every other (a 30078
is keyed on kind + author + `d`; OSV's #hello lost its inbox): readers take the new `d`, or the old
`d` whose `h` is the channel, latest wins; writers write only the new `d` (docs/mail.md @73a414f). Per author + kind + `d` only the newest copy counts, and only then its `h`: a stale copy kept locally (old `d`, h=hello) after the relay replaced it (h=sponsors) leaves #hello off (OSV, 2026-11-22). This holds for every replaceable and addressable event (kinds 0, 3, 10000–19999 per author + kind; 30000–39999 per author + kind + `d`; NIP-01 ties: the lowest id), except calendar events, proposals and RSVPs, whose versions are their history; a per-channel setting always carries the channel in its `d` (Xavier, 2026-11-22: settings for different channels never override each other). Save sends the switch whenever it was touched. With it on, anyone can e-mail
`<id>@<domain>`; otherwise members can, and their mail shows as their message.
Announcements: admins may tag a message `["t","announcement"]` ("📣 Announcement", e-mailed to
followers); the tag counts only from the channel's admins.

## 13. Guests and invites

- **Member link**: the web chat's address for the channel, `<chat url>#/c/<encoded id>`. Shown
  as text, QR code and share sheet.
- **Guest link** (30 days, this channel only): `POST <api base>/channel-invites` with JSON
  `{"channel": id}` and a NIP-98 header (`Authorization: Nostr base64(kind 27235 event)`, tags
  `[["u", exact url], ["method","POST"], ["payload", sha256hex(body)]]`, `created_at` now).
  Answer `{url, days, expires_at}`; errors `{error, message}` with `error` in `invalid`,
  `unsupported`, `guest` (guests can't invite), `no_channel`, `not_allowed`, `refused`,
  `unauthorized`: show a fixed message per `error`. Any member may make one (Belfry checks).
- **Guest joins**: a kind 9000 in the group with `invited-by` (from the groups key, `guests.py`),
  tags `["p",guest,"member"]`, `["name",…]`, `["guest",<end date>]`. The feed shows "<name>
  joined as a guest, invited by <inviter>" at its time. A 9001 with `["guest","ended"]` removes
  them.
- An empty channel shows "<name> is new · No messages yet. Bring the people who belong here,
  then say hi." with an **Invite people** button.

## 14. Search

Every word of the query (accents and case folded) must appear in the message text, the author's
display name or an attachment name. Scope: this channel or all channels. Newest first, at most
200. A result opens its channel on that message.

## 15. Errors, privacy, security

- **Never render text taken from a URL** (query, fragment, redirect parameters): show fixed
  messages chosen by a key. Server error bodies are mapped by their `error` code too.
- Never log or display secrets (bunker URL secret, client key, codes).
- The client key and bunker URL live in the platform's secure storage (Keychain / Keystore).
- Verify signatures of relay events before storing them (a relay could forge); verify seals
  always.
- Links in messages: only `http(s)` and `mailto` open; everything else stays text.
- Images from `imeta` load only over `https` (http allowed for local development).

## 16. Platform choices (where native differs from the web)

| Web chat | iOS app | Why |
|---|---|---|
| Hash routes, ☰ drawer, laptop sidebar ≥ 900 px | `NavigationSplitView`: channel list (sidebar) → feed; on iPhone a stack with swipe-back | System navigation |
| Custom pull-down header (peek / full) | Tapping the title opens a **sheet with medium and large detents** (about, active members, members, settings) | Sheets with detents are the iOS idiom |
| Long-press opens a bottom sheet with emojis | `.contextMenu` with a reaction row and Reply / Copy / Delete | System menu, haptics |
| "Search" screen | `.searchable` on the channel list (all channels) and on a channel | System search field |
| Copy / `navigator.share` | `ShareLink`, `UIPasteboard`, CoreImage QR | System share sheet |
| Redirect back to the page | `ASWebAuthenticationSession` with the app's URL scheme | Needs SERVER-NEEDS item 1 |
| IndexedDB | SQLite (SwiftData not used: plain tables, testable) | Offline, survives restarts |
| Enter sends on keyboards | Return adds a line; the send button sends | iOS messaging convention |
| Pull to refresh: none (live) | `.refreshable` reconnects and re-subscribes | Expected gesture |

Android should make its own platform choices against the same protocol rules.

## 17. Test vectors

`vectors/*.json` are generated from the web chat's own code by
`tools/vectors/build.mjs` (needs a village-app checkout); where the logic lives in a component
or private state, `tools/vectors/gen.ts` copies it line for line. Each file has `about`,
`people` (names → pubkey, secret, npub; deterministic test keys) and cases:

| File | Checks |
|---|---|
| `nip44.json` | the official NIP-44 v2 vectors (sha256 `269ed0f6…5040`) |
| `events.json` | event id, BIP-340 verify, bech32, NIP-59 unwrap (DM, e-mail, forged rumor) |
| `groups.json` | channel derivation |
| `messages.json` | feed, deletion, media |
| `reactions.json` | reaction aggregation and undo |
| `threads.json` | thread grouping, inline window, feed with resurfacing and guest joins |
| `mail-threads.json` | base subjects, thread keys, thread assignment by references |
| `mentions.json` | mention tags, picker, substitution, hashtags |
| `actions.json` | the exact events each action queues |
| `recently-active.json` | active this month, my seen |
| `can-admin.json` | admin rights |
| `outbox.json` | error classes (refused uploads: 19.17, an Android addition), per-relay order, retry, duplicate |
| `markdown.json` | the Markdown subset as a tree |
| `mime.json` | reading e-mails |
| `channel-refs.json` | naddr encode / decode, channel references in previews (19.14; Android addition, made by `tools/vectors/channel-refs.mjs` with the web's nostr-tools) |

Rules for comparing: ids and keys are hex; sets are given sorted; `_label` fields are for humans.

## 18. Open questions

1. **API base.** Live `belfry.json` documents have no `api.base`/`api.channel_invites`; the web
   chat hard-codes `https://belfry.<domain>/api/v1`. Will belfry.json publish `api.base`, and is
   `pass.<domain>/api` still valid for `channel-invites`?
2. **Native redirect URI.** `/connect` accepts only `https://` return addresses of approved apps.
   A native app needs either a custom scheme (`belfry://connect`) approved by default, or a
   universal link on a domain Belfry controls. See `SERVER-NEEDS.md`.
3. **Refresh / expiry.** The token answer has no refresh token and no expiry; the web stores
   `refresh_token` if present. How long does a bunker session live, and how does a client learn
   it was revoked (signer answers an error? which one)?
4. **Card keys as members.** `recentlyActive` says it excludes "the keys that post e-mail or
   drop-box cards", but `groups()` adds every kind 9 author to the members, so the groups key
   counts as an active member once it posted a card (`recently-active.json` pins today's
   behaviour). Should 9 authors who are the groups key or bridge be excluded?
5. **Member link for native apps.** The member invite link is the web chat's URL. Should a native
   app claim it (universal links on `<domain>/chat/`) so links open in the app?
6. **Markdown quirks.** `snake_case_word` renders italic and a fence right after a paragraph
   line stays text. Keep (all clients identical) or fix in all clients?
7. **Push notifications.** None today. A native app needs a push relay (APNs/FCM) fed by the
   belfry for mentions, DMs and e-mail. See `SERVER-NEEDS.md`.
8. **NIP-46 encryption.** Does Keycast answer in NIP-44 only, or may it answer NIP-04?
9. **Client tag.** Should native apps send `["client","belfry-ios"]` or reuse the web's value?

---

## 19. Additions since the iOS spec

Written for the Android app (2026-11-10) from the web chat's source at `belfry-chat` 85ccbd4
(`src/core/model.ts`, `actions.ts`, `people.ts`, `ui/Chat.tsx`, `ui/MailPost.tsx`). Everything
here is protocol, not layout, and is meant to be ported back into sections 7 to 13. The Android
core implements it in `core/src/main/kotlin/sh/belfry/core/model/` (`World`, `Actions`).

`KINDS_GROUPS` (section 4) now also has **1010** (edits).

### 19.1 Message edits (kind 1010)

- Edit **my own** message (kind 9) or thread reply (kind 1111): a kind 1010 event in the group,
  `[["h",g],["e",<message id>],["k","<kind of the message>"], <kept imeta tags…>, ["t",topic]…,
  <mention p tags of the new text>]`, content = the new text, then the kept media URLs, one per
  line (`[text, ...urls].filter(non-empty).join("\n")`).
  - Kept from the **original** event: every `imeta` tag, and every `t` tag that the text shown
    before the edit did not spell as a #hashtag (the topic it was sent in, `announcement`).
    `t` tags = those kept ones, then the hashtags of the new text (deduplicated, lowercased).
- Reading: per message id, the edit with the greatest `created_at` (ties: greatest id) that is
  not deleted and **whose author is the message's author**. The message is then shown with the
  edit's content, `imeta` and `t` tags (parsed exactly like a message), keeps its own id, author
  and time (reactions, threads and links hang off the original id), and is marked "edited"
  (with the edit's time). Clients that do not know kind 1010 show the first version.
  (The web picks the latest 1010 of any author and then drops it if the author differs, so a
  later foreign 1010 hides the author's own edit there; Android ignores foreign edits first.
  Suggested for all clients.)
- An edit can be deleted by its author (kind 5): the previous edit, or the original, shows again.
- Only a plain message can be edited: mine, already sent (not in the outbox), with text, and not
  an event / pod / proposal card, an e-mail, an inbox card or an answer sent as the channel.

### 19.2 Deleting my message

Kind 5 `[["h",g],["e",id]]` as before. The client MUST ask first, in the app (no system
dialog), showing the message: author name and the first 240 characters of the text with
`nostr:npub…` runs replaced by `@…` (or "A photo or file" / "N photos or files" when it has no
text), and "It disappears for everyone, with its reactions. This can't be undone."

### 19.3 Guests: labels, agents, lines that disappear

- The join event (kind 9000 with `invited-by`, section 13) may carry `["agent","1"]` (an agent
  invited by a member: "joined as an agent") and `["unsaved","1"]` (an account without an e-mail
  yet: "guest · not saved").
- The belfry labels a guest with kind 1985 events in the same group:
  `["h",g],["L","belfry/guest"],["l","saved","belfry/guest"],["p",guest]` once they proved an
  e-mail address (clears "not saved"), and `["l","member","belfry/guest"]` once an admin made
  them a member (`POST /admins`): from then on they are **not called a guest** anywhere (chips,
  profile, members list); their join line stays in the feed.
- A guest who was removed (9001 for them, at or after the join) **without ever writing** in the
  group (no kind 9 or 1111 by them) leaves no join line.
- "Am I a guest": some join of mine, in any group, without the `member` label. Guests cannot
  create guest links; a guest's profile has no "Message" button; a guest cannot be made admin while every join of
  theirs is unsaved ("This guest has no e-mail yet…"); an agent never ("An agent cannot be an
  admin."). The server answers the same with `guest_not_saved` / `agent` / `not_member`.

### 19.4 Guest links without a code

(`src/core/auth.ts` inviteInfo / joinAsNew, `src/core/sync.ts` joinWithAccount, `src/ui/Login.tsx`
JoinScreen, `src/ui/Invite.tsx`; server `guests.py`.) This replaces the hand-off code of earlier
versions: there is no `/api/guest-sessions` any more.

- **The link**: `https://chat.<domain>/join/<token>` (the web chat also reads `…/#/join/<token>`).
  `<token>` matches `[A-Za-z0-9_-]{20,}`. A native app registers for these links (Android App
  Links, iOS universal links) and MUST take only the domain and the token from the address;
  nothing else of the address is ever shown.
- **Making one** (any member, not a guest): `POST <api.channel_invites>` (NIP-98) with
  `{"channel": id, "people": 1 | 50, "link_days": 1 | 7 | 30}` (defaults 1 and 1). Answer
  `{url, agent_url?, days, people, link_days, expires_at}`; `days` is how long a guest stays
  (30). Errors as in section 13. The invite sheet offers "How many: one person / up to 50" and
  "Link works for: 1 day / 1 week / 1 month", shows the link as text, QR code and share sheet.
- **Reading one** (no sign-in): `GET <api.channel_invites>/<token>` →
  `{community, channel, channel_name, about, inviter, state, days}`; `state` is `open`, `used`,
  `expired` or `revoked` (fixed messages: "This invite was used already / has expired / was
  withdrawn. Ask for a new one."). 404 → "This invite link is not known here. Ask for a new one."
- **Joining as someone new** (not signed in): the device makes a **session key** (a fresh
  secp256k1 secret), and sends `POST <api.channel_invites>/<token>/join` with body
  `{"name": "<their name>"}` and a NIP-98 header **signed by that session key** (not by a
  member key: there is none yet). Answer `{bunker_url, channel, pubkey?}`: the belfry made the
  account in its signer and bound its first NIP-46 session to the session key, which is from
  then on the client key of section 3. The guest is in `channel` only, `saved: false`.
  - **One session key per invite**, kept in secure storage until the join succeeds: the server
    is idempotent per signing key, so a second tap, a retry after a timeout or an app restart
    gets the **same** account, never a second one. Forget the key after success.
  - `409` (the key is another account's in the signer): forget the key; the next try makes a new
    one. Other errors by `error` code: `name_needed`, `closed`, `unsupported`, `relay`, `failed`.
- **Joining with an account** (signed in, member or guest): the same `POST …/join` with body
  `{}` and a NIP-98 header signed **as the member** (through the bunker). Answer
  `{channel, already, guest?}`: the account gets the channel (a member: a 9000 in the group; a
  guest: one more guest pass on the same person); `already: true` when they were in (the link
  is not used up). No second account is ever made. A link opened while signed out is kept
  (pending invite) through sign-in and used right after.
- A guest saves their account with `POST <api>/guest/save` `{email}` then
  `POST <api>/guest/save/verify` `{email, code}` (both NIP-98 as the guest); the groups key then
  labels them `saved` (19.3).

### 19.5 Profiles: tags and places (kind 30078, `d` = `belfry:profile`)

- One replaceable event per member on the **community relay** (members only):
  `[["d","belfry:profile"]]`, content JSON
  `{"tags":[…],"share":"city"|"country"|"none","place":{"id","name","region","country","lat","lon"}}`.
  The newest per author counts. Other keys may be there (the server and website write
  `headline`, a string, and `links`, `[{url, label}]`): saving starts from my latest event's
  parsed content and overwrites only `tags`, `share`, `place` (`place` removed when not shared);
  every other key is kept as it is (lead, 2026-11-21; iOS told).
- Tags: trimmed, lowercased, leading `#` removed, whitespace runs → `-`, only letters, digits,
  `_`, `-` kept, at most 32 characters each, deduplicated, at most 30.
- `share`: anything but `country` / `none` reads as `city`. `none` → no place. `country` → only
  `{country}`. A place needs `country` matching `^[A-Z]{2}$`; `id` ≤ 40, `name`/`region` ≤ 80
  characters, `lat` (|x| ≤ 90) and `lon` (|x| ≤ 180) rounded to 2 decimals. A place is a city's
  point from the belfry's list (`GET <api>/places?q=&limit=8`, no auth; answer
  `{places:[…], attribution}`) or one a member added (`POST <api>/places` NIP-98
  `{name,country,near:<id of the nearest listed city>}` → `{place}`; error `bad_country`).
  Never the device's GPS.
- Suggestions when adding tags: every member's tags by use (ties alphabetical).
- Name, about (Markdown), picture stay in kind 0 on the community relay: saving keeps the other
  fields of my latest kind 0 and sets `name` = `display_name` (≤ 100) and `about` (≤ 2000);
  a new picture is uploaded (resized to 512 px, JPEG) and set as `picture`.
- "Admin of the belfry" switch on a profile (belfry admins only): `POST <api>/admins` NIP-98
  `{pubkey, admin}`; errors `not_member`, `guest_not_saved`, `agent`, `last_admin`,
  `not_admin`, each with a fixed message. Afterwards reload `belfry.json` (its `admins`).

### 19.6 Special posts (precise rules)

A kind 9 message is, in this order of precedence:

1. **Inbox card**: author = the groups key, has `mail-from` and `["client","belfry-mail"]`.
   Tags: `mail-from`, `mail-name`, `subject`, `message-id`, `belfry-auth` (`pass` = verified),
   optional `["mail-original", https url, key, nonce]` (the whole mail, AES-256-GCM on Blossom).
2. **Sent as the channel**: author = the groups key with `["client","belfry-mail-out"]`; tags
   `e` (the card it answers), `mail-to`, `subject`, `sent-by` (the member who wrote it).
3. **Event card**: first `a` tag starts with `31922:` or `31923:`.
4. **Pod card**: `["pod", id]` with id starting `pod-`. 5. **Proposal card**: `["proposal", id]`
   with id starting `prop-`.
6. **Member's e-mail**: `["client","belfry-mail"]` (not from the groups key): "via e-mail",
   `subject`, optional `mail-original`.

For 1 and 6 the text shown drops a leading `**<subject>**` line. Cards 3 to 5 always show
their author with the line "Created an event / a pod / a proposal". A message with
`["client","belfry-drop"]` from a key without a profile is named "Drop box".

**Inbox card state** (per card id = the `e` tag of the events below, in log order, deleted ones
skipped): kind 1985 with `["L","belfry/inbox"]` and `["l",x,"belfry/inbox"]`: `open` / `closed`
set the status, `assigned` sets the assignee to its `p` tag (none = nobody); each "sent as the
channel" post counts as an answer and turns `open` into `waiting` (shown "Answered").
Actions: `[["h",g],["L","belfry/inbox"],["l","open"|"closed","belfry/inbox"],["e",card]]`;
assigning adds `["l","assigned","belfry/inbox"],["e",card],["p",assignee]`.

### 19.7 Feed layout rules (shared by clients)

- With a topic open the feed has only that topic's messages (no joins, no resurfaced threads);
  the topic `announcement` shows admins' announcements only.
- A message starts a block (avatar, name, time) on a new day, after a non-message item, after
  another author, after more than 300 s, right after a message whose thread is unfolded, and
  always when it is an announcement, an e-mail or a card.
- "Topics a message carries but does not spell" (sent inside an open topic) are shown as chips
  under it, except the open topic and `announcement`.

### 19.8 Pods, events, proposals, drop links, task list (events as the web writes them)

- **Pod**: id `pod-` + slug(name)[:24] + `-` + 4 hex. 9007 `[["h",id]]`; 9002
  `[["h",id],["name",…],["about",…],["open"]]` or `…,["closed"],["prompt",question]`
  (default question "Why do you want to join, and what would you bring?"); then in the parent
  kind 9 `⬡ New pod: <name>[ · <about>]` with `[["h",parent],["pod",id]]`. Admit an applicant:
  9000 `[["h",id],["p",pk,"member"]]`; decline / remove: 9001 `[["h",id],["p",pk]]`.
- **Event**: `x` = 8 hex; chat `ws-<x>` (9007 + 9002, about = first line of the description or
  "Chat for this event"); on the **community relay** kind 31923 (timed) or 31922 (all-day):
  `[["d","session-<x>"],["title",…],["h","ws-<x>",<groups relay>],["start",…],["start_tzid",tz],
  ["end",…],["end_tzid",tz],["location",…],["r",https link]]` (all-day: ISO dates, no tzid),
  content = description; then in the channel kind 9 `📅 <title> · <when>[ · <location>]` with
  `[["h",channel],["a","<kind>:<me>:session-<x>",<community relay>]]`.
  Reading: latest per coordinate; deleted by kind 5 `a`; `channel` = the `h` of the first
  non-deleted kind 9 linking it outside `ws-` groups (default `general`); group = its `h` tag or
  `ws-` + d without `session-`. RSVP: kind 31925 on the community relay
  `[["d",sha256hex("<me>:<author>:<d>")[:30]],["a",coord],["e",event id],["status",
  "accepted"|"tentative"|"declined"],["p",author]]`, latest per person. Delete: kind 5
  `[["a",coord],["e",id]]` on the community relay. Upcoming = end (or start) ≥ today 00:00 local.
- **Proposal**: `x` = 6 hex; chat `prop-` + slug(title)[:24] + `-<x>`; text = kind 30023 on the
  community relay `[["d","proposal-<x>"],["title",…],["summary",…],["t","proposal"],
  ["h",chat,<groups relay>],["version","1"],["status",s],["published_at",now]]`; card in the
  parent: kind 9 `📝 Proposal: <title>[ · <summary>]` with `[["h",parent],["proposal",chat],
  ["a",coord,<community relay>]]`. New version: same `d`, `version` + 1, and in its chat kind 9
  `📝 Version N[: note]` with `[["h",chat],["a",coord,relay],["version","N"]]`. Status: the
  latest kind 1985 in its chat `[["h",chat],["L","belfry/proposal-status"],["l",s,
  "belfry/proposal-status"],["a",coord]]` by the author or an admin of the chat or of its
  parent (`draft feedback voting passed rejected closed`; before any label, the text's `status`
  tag). Vote: kind 1068 in its chat `[["h",chat],["a",coord],["version",N],["polltype",
  "singlechoice"],["option","yes","Yes"],["option","no","No"],["option","abstain","Abstain"]]`,
  content `<title> (version N): do you approve?`, opened when the status becomes `voting` (and
  again for a new version under vote); answers kind 1018 `[["h",chat],["e",poll id],
  ["response",option]]`, latest per person; the latest poll counts and voting is open only
  while its version is the text's version.
- **Drop box link**: kind 30078 in the group `[["d","drop:<token>"],["h",g],["expiration",ts],
  ["login"]?,["alt",…]]`, token = 16 random bytes base64url; live while not deleted (kind 5 by
  its author with `e` and `a` = `30078:<author>:drop:<token>`) and `expiration` > now. The page
  is `https://<domain>/drop/<token>`. Choices: 1 day / 1 week / 1 month; anyone / signed in.
- **Pinned topics**: `[["h",g],["L","#t"],["l",topic,"#t"]…]` (kind 1985), the whole list each
  time; any member may pin.
- **Member labels** (per channel): kind 1985 `[["h",g],["L","osv/member-label"],
  ["l",label,"osv/member-label"]…,["p",member]]`, latest per member. (The namespace keeps the
  web's historical name.)
- **Task list** (tasklist.sh): list id = `sha256hex("osv-village:"+group)[:16]`; kinds 2100
  (task, content = title ≤ 300), 2101 (`["e",task],["action","claim|unclaim|done|undone|delete"]`),
  2103 (comment), each with `["t",list id],["h",group]`.
- **Following a channel by e-mail** is not an event: `GET/POST <api>/me/follows` (NIP-98).
- The web chat has **no unread count per channel** (only for direct messages and e-mail).

### 19.9 Engine rules the Android app adds or pins down

- **Subscriptions** follow today's web chat: `KINDS_GROUPS` includes `1010`, and the community
  relay gets one more filter, `{kinds:[30078], "#d":["belfry:profile"], since: latest − 3600,
  limit: 2000}` (19.5). After a disconnect the `since` values are computed again from the log.
- **Mail threads do not depend on arrival order.** Wraps are back-dated at random and read newest
  first, so an answer can be decrypted before the mail it answers. After each batch every
  incoming mail is placed again, oldest first, with the rule of section 10 (the web places a
  mail once, when it is read).
- **Demo mode** (`localOnly`): no relay and no HTTP at all. A flush signs with the local key and
  adds the event to the log; a 9007 / 9002 also yields the 39000 / 39002 a relay would write;
  attachments stay on the device and are addressed as `https://blob.local/<key>` (never
  fetched); e-mails report "Demo mode sends no e-mail."
- **Sign-out**: the app ends its own session with `POST <api>/me/sessions/revoke`
  `{bunker_pubkey: <the bunker URL's key>}` (NIP-98, best effort, 3 s): `/connect/token` gives
  no refresh token to revoke.
- **Signed GETs** to the same address are spaced by more than a second: the belfry refuses a
  NIP-98 event id it has seen, and two identical GETs in one second share an id.


### 19.10 Pinned messages (kind 1985, `L` = `belfry/pin`)

(Web: `model.ts` `pinned`, `actions.ts` `pinMessage`, village-app 30e775b.)

- Pin or unpin: kind 1985 in the group, tags
  `[["h",g],["L","belfry/pin"],["l","pinned"|"unpinned","belfry/pin"],["e",<message id>]]`, empty
  content.
- A label counts only when its author is one of the channel's admins (section 7) or a community
  admin (section 12). Per message the label with the latest `created_at` wins (ties: the one
  processed later). Labels with another `l` value are ignored.
- The pinned messages of a channel are its kind 9 messages (not deleted) whose winning label is
  `pinned`, most recently pinned first. Only channel messages (kind 9) can be pinned, not thread
  replies; a queued message cannot be pinned.
- "Got it, hide" is local to the device (a list of at most 200 message ids): it only stops the
  pin from being the summary line; the pull-down still lists it.

### 19.11 To-dos made from messages

The task list of 19.8 is called **To-dos** in the interface. "Turn into a to-do" on a message
queues a kind 2100 with the list's tags plus `["q", <message id>]`; its title is the message's
text without `nostr:npub…` mentions, whitespace runs collapsed, 300 characters at most (nothing
is offered when that is empty, when the message is still queued, or when a to-do with that `q`
exists already). The message then shows a mark: "To do", "To do · <assignee>" or "Done"; tapping
it queues a 2101 `done` (or `undone` when it was done).

### 19.12 A pod's mark

A regular polygon with one side per member: `max(3, members)` sides, point up; 13 members and
more draw a circle. (`icons.tsx` `PodShape`; in a 24-unit box: radius 9.5 around (12, 12), a
triangle around (12, 13.5); the circle has radius 9.)

### 19.13 The one line under a channel's name

(`ui/ChannelLine.tsx`.) Facts of a channel: its pods and its **open** proposals (sub-channels
whose parent it is; open = status draft, feedback or voting — the web's list says `draft`,
`review`, `voting`, and `review` is not a status, so a proposal open for feedback is missing
from the web's line until `belfry-chat` 956e3d2, which fixed it), its upcoming events (ending today or later), its pinned
messages, its to-dos not done, the people active this month (section 11).

The line is the first of these that applies:

1. The feed is filtered on a topic: "Showing **#topic** only" (or "announcements"), pill "Show all".
2. The channel is a proposal's chat: while voting on the current version "**Voting** · N yes ·
   N no" with my vote or a "Vote" pill; else "**<Status>** · version N · by <author>".
3. A pod I may administer with applications: "**N people ask to join** · N members", "Review".
4. An open proposal I have not voted on (voting, poll of the current version): its title, "Vote".
5. An upcoming event I have not answered (no state, 19.18; not cancelled) that starts within 7
   days: "**<day> <time>** · <title>", "RSVP".
6. A pinned message I did not hide: its first line without Markdown marks, mentions as "@…".
7. The next event: as 5, with my state ("Going", "Maybe", "Can't go", "Applied", "Hosting"…) or "RSVP".
8. An open proposal: "**<title>** · <status>".
9. A pod: "N members · open to join" / "by application" (shown muted).
10. "N people active this month" / "1 person active this month" / "Nobody active this month
    yet" (shown muted).

At the right, counts above zero: events (minus one and written "+N" when the line shows an
event), open proposals (likewise), pods, to-dos. With a topic filter no counts.

Pulled down, in this order: (pod or proposal) "Pod in # <parent>"; a proposal's own state; the
people asking to join; **Pinned** (each with author, day, "Show in the channel", "Got it,
hide"); **Coming up** (3 events, then "All N events"); **To decide** (open proposals, "Vote" /
"Voted"); **To do** (4 to-dos with a box that ticks them off and who is on it, then "All N
to-dos"); **Pods** (shape, name, members); **Topics**; the people line leading to members,
files and settings; the first line of the description.

### 19.14 Channel references (`nostr:naddr1…`)

(Web `belfry-chat` 4d5682d: `model.ts` channelRef / channelOfNaddr / plainRefs / NADDR,
`Topics.tsx` ChannelRef, the composer's # suggestions. Vectors: `vectors/channel-refs.json`.)

- A channel picked after "#" in the composer is written in the text as `nostr:` + the NIP-19
  `naddr` of the group's metadata: kind **39000**, author = the key that signed the group's
  latest kind 39000 (the relay's), identifier = the group id, one relay hint = the groups relay.
  TLVs 0 identifier (UTF-8), 1 relay, 2 author (32 bytes), 3 kind (u32 big-endian); nostr-tools
  writes them in the order 3, 2, 1, 0 (clients should too, so both produce the same string).
  A channel whose 39000 was never seen has no reference (not offered by the picker).
- Found in text by `nostr:(naddr1[02-9ac-hj-np-z]{20,400})`. It is a channel reference when it
  decodes to kind 39000; the group is its identifier. It is no topic: a picked "#Name" is
  replaced by the reference before hashtags (`t` tags) are read; a "#word" typed by hand stays
  a topic.
- Picker: opens on `(^|[^\p{L}\p{N}_&/])#([\p{L}\p{N}_-]{0,30})$` before the caret (not while the
  @ picker is open); offers channels that are not events' chats, whose id starts with the query
  or whose name has a word (split on spaces, `_`, `-`) that does; most recently active first; 6.
  A pick writes "#<name> " and remembers name → reference; sending replaces each picked
  "#<name>" (longest first) by its reference. Editing shows each reference again as "#<name>".
- Shown in a message: "#<name>" that opens the channel. The web shows the id for a channel it
  does not know and the raw text for an naddr that is not a group's; Android shows "#channel"
  (muted, not tappable) and "Nostr address" instead: a raw naddr is never shown.
- One-line previews (thread lines, delete confirmation, pinned line, to-do titles, search,
  drawer, Messages): `plainRefs` = mentions as "@…" (or the caller's text), references as
  "#<name>", "#<id>" when the channel is unknown, other naddrs as written.

### 19.15 Inviting someone who is here already

(Web `core/invite.ts`, `ui/Invite.tsx`, `ui/Chat.tsx`, commits 1834584 and 453684b; server
`guests.py` `/api/channel-guests`.)

- Who someone is: a **member's own agent** when belfry.json `agents` maps their key to a member
  (`{agent key: member key}`, absent when there are none); a **guest** when they have a guest
  join (19.3) that is not "member" and are not a member's agent; an **agent** when either a
  member's agent or a guest join carries `["agent","1"]`.
- Can read channel G: its members and admins; nobody else in a closed group; in an open one
  everyone but guests (of other channels).
- The invite search lists everyone with a name (members, guests, agents), me left out, a word of
  the name starting with the query, 5 at most, each marked "<owner>'s agent", "Agent, a guest",
  "Guest" (or nothing for a member) and "Already in" / "Can already open it" / "Not in this
  channel".
- A **guest** is added: `POST <api>/channel-guests` `{"channel","pubkey"}` (NIP-98) →
  `{"added","already","member"}`; when the answer says `member`, carry on as for a member. Errors:
  `invalid` 422, `unsupported` 409, `guest` / `agent` 403 (the caller is one), `no_channel` 404,
  `not_allowed` 403 (`may_invite`: only people who have the channel), `unknown` 404.
- A **member** gets one NIP-17 DM: "<my name> invited you to <# name | pod/event/proposal name>:
  https://chat.<domain>/#/c/<id>" (my name as others know it, else "A member"). In a closed group
  I administer they are admitted first (9000 `["p",key,"member"]`); in a closed group I do not:
  "<my name> thinks you should join <name>. It takes an application: <link>".
- The composer marks "not in this channel" in the @ picker and, for each picked person who cannot
  read the channel, says so above the field with Invite ("Add as a guest" for a guest).
- **The register decides when it can** (belfry-sh 5cbab04): `POST <api>/whois` `{"pubkeys":
  [hex…]}` (NIP-98, at most 500 per call) → `{"people": {hex: "member" | "agent" | "guest"}}`;
  keys holding no active pass are left out; errors `not_here` 403 (the caller holds no pass),
  `invalid` 400. Ask it for every key brought in by a link (9000 with `invited-by`) or listed in
  belfry.json `agents`: once per session in batches, again for the people of a profile or members
  list when it opens. Its answer overrules the events: "member" or "agent" = not a guest (a guest
  join counts as "member since"), "guest" = a guest even if a label says member; a key it leaves
  out, an old belfry (404) or no connection: the events decide as above.
- **belfry.json is revalidated, never trusted from a cache**: request it with `Cache-Control:
  no-cache` and `If-None-Match: <the ETag of the copy held>`; 304 = the copy is current. Since
  5cbab04 the belfry sends `Cache-Control: no-cache` and an ETag itself (it used to allow a
  300 s cache). Clients re-read it at start, after changing admins or agents, and when a profile
  or members list opens (at most every 30 s).

### 19.16 Members' own agents

(Web `access.ts` agentOwner, `invite.ts` myAgents / setMyAgent, `Profile.tsx`, `Invite.tsx`;
server `agents.py`.)

- `POST <api>/agents` (NIP-98): `{}` → `{"agents":[{"pubkey","name","since"}],"limit":n}`;
  `{"pubkey","mine":true}` makes a guest agent mine (only the member who invited it, or an admin
  for themselves, within the limit); `{"pubkey","mine":false}` removes my agent (its member or an
  admin). Errors: `not_member` 403 / 409; making it mine, 409 with the reason (belfry-sh
  a6c9a69): `unknown` (nobody has that key), `taken` (someone's agent already),
  `not_guest_agent` (did not join as a guest agent), `not_inviter` (invited by someone else),
  `limit`; `refused` on older belfries; `not_agent` 404, `not_yours` 403, `invalid` 400,
  `unsupported` 409. The answer is the new list; belfry.json `agents` follows.
- Profile: a member's agent shows the chip "agent" and "agent of <owner | you>"; no admin
  switch. "Make it my agent" when it is a guest agent, I am a member (not a guest, not an agent)
  and I invited it or am an admin. "Remove this agent…" (its member or an admin) asks in the app.
- Join line of a member's agent (its 9000 has `agent` and a `member` label and `invited-by`):
  "<name> joined as <owner>'s agent" (no "invited by").
- "My own agent" in the invite sheet (when `limit` > 0; off when the limit is reached):
  `POST <api>/channel-invites` with `"agent": true` (people 1) → the link to hand over is
  `agent_url` (the instructions, `…/invite/<token>.md`); it works once. Error `agent`: agents
  can't invite.

### 19.17 Outbox: refused uploads

A file the storage refuses with a 4xx other than 401, 408 or 429 (error text
`upload failed (<status>…)`) is **permanent**: the message is failed ("Not sent", Retry /
Discard) and does not hold back later items to its relay. 401, 408, 429, 5xx and network errors
stay retryable. (Web `sync.ts`, 1834584; `vectors/outbox.json` classify cases.)

### 19.18 Belfry events (web belfry-chat ef9e1cc; server events.py; PROTOCOL.md)

New events are **Belfry events**; the older `ws-` ones above are still read and answered.

- **Ids.** `d` = `<year in UTC>-<6 of a-z0-9>` (matches `^\d{4}-[a-z0-9]{6}$`), never recomputed.
  Its chat is the NIP-29 group `ev-<d>`; the creator is its admin, co-hosts are admins added
  with 9000 `[["h",g],["p",pk,"admin"]]`. URL: `https://<domain>/events/<link>`, link = the
  custom name (`slug` tag, `^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$`, not shaped like a `d`, not
  `new|slug|feed|past|mine`) or `d`.
- **Make.** 9007 `[["h",g]]`; 9002 `[["h",g],["name",title],["about",first line[:200] or "The
  event’s chat"],["picture",cover]?,["open"|"closed"]]`; on the community relay 31923 / 31922
  `[["d",d],["title",…],["h",g,<groups relay>],["visibility","members"|"link"|"public"],
  ["start",…],["start_tzid",tz]?,["end",…]?,["end_tzid",tz]?,["location",…]?,["r",https]?,
  ["image",cover]?,["slug",…]?]`, content = Markdown description. No post in any channel: the
  URL is sent like any message. Then `PUT <api>/events/<d>/slug {"slug"}` (409 `taken`).
  Android adds, when "by application" is picked, one ticket type (below) `closed` with the
  question and the group `closed`.
- **Rule B.** Versions are grouped by `d` (any author). Hosts = the group's creator (first 9007)
  ∪ its admins (39001, 9007, 9000 with role `admin`). Versions not signed by a host are ignored;
  the newest host version counts; the coordinate stays `<kind of the creator's>:<creator>:<d>`.
  A host's edit = a new version (keeps `status cancelled` while cancelled) + a 9002 when the
  name or picture changed.
- **Status.** NIP-32 kind 1985 in the group `[["h",g],["L","belfry/event-status"],["l",
  "cancelled"|"scheduled","belfry/event-status"],["a",coord]]`, content = a line for the guests
  (500), plus a new version with / without `["status","cancelled"]`. Reading: the latest label by
  a host wins when it is as new as the version, or when the version says scheduled.
- **Ticket types.** NIP-99 kind 30402 on the community relay `[["d","<d>:<id>"],["a",coord,relay],
  ["h",g],["title",…],["t","ticket"],["position",n],["summary",…]?,["quantity",n]?,
  ["closed"]+["prompt",q]?,["members"]?]`, no price in v1; latest per `d` by a host; deleted by a
  host's kind 5 `a` ending in `:<d:id>`. None: the implicit open ticket `<d>:free`. A closed ticket
  closes the group (9002 `closed`), the last one gone opens it.
- **People.** In the group, by time: 9000 with `ticket` puts a holder, a later 9001 takes them out
  (declined when out after the last decision); 9021 (`ticket`, `waitlist`?, content = answer) is an
  application until a decision or a 9022 after it. Going = holders ∪ accepted RSVPs, minus those
  whose RSVP says otherwise. A 9021 with `ticket` or `waitlist` is not a join of the group.
- **Where I stand** (first match): declined; holder (Maybe / Can't go by my RSVP, else going);
  applied / waitlist; my RSVP; host; none. API events add `me` from the answer.
- **RSVP.** 31925 as above plus `["ticket",d]` when one is held; a guest's (or one for an API
  event) goes on the groups relay with `["h",g]` and no `e`. "Still going?": my RSVP's `e` (else the
  version before it) differs from the current one in start, end or location.
- **Take / apply / decide.** Member + implicit ticket: RSVP. Else `POST <api>/events/<d>/join
  {"ticket"}` (codes `full`, `needs_application`, `members_only`, `cancelled`, `ended`,
  `no_ticket`, `too_many`, `relay`). Apply: a member sends the 9021; a guest signs it and `POST
  <api>/events/<d>/apply {"ticket","request":<signed 9021>}`. Decide: a member host 9000
  `[["h",g],["p",pk,"member"],["ticket",t],["paid","free"],["a",coord],["e",application]?]` /
  9001; a guest host `POST <api>/events/<d>/decide {"pubkey","action":"approve"|"decline",
  "ticket"?}` (403 `not_host`).
- **Read through the API.** `GET <api>/events/<link>` (NIP-98): 403 `members_only`, 404
  `not_found`; the answer has `d, coord, kind, group, link, url, title, description, all_day,
  start, end (ISO), tz, location, online, links (only to those in it), cover (the page's
  /cover), visibility, status, status_reason, hosts [{pubkey,name}], tickets [{d,id,title,
  summary,quantity,left,closed,prompt,members,position,implicit}], going, community, me`.
  Cached a minute. `GET <api>/events/slug?name=&event=` → `{free, suggestion, problem?}`.
- **Cards.** A message's cards = its `a` tags naming 31922/31923 (up to three) and the URLs of
  this belfry's events in its text, deduplicated by `d`; sending a text with such URLs adds
  `["a",coord,<community relay>]` for the ones known. An event's channels = every channel a
  non-deleted kind 9 with its `a` tag or URL is in (not its own chat). The older "📅 …" post
  with only the `a` tag stays the card alone.
- **Co-host link.** `POST <channel invites> {"channel":g,"role":"host","people":1,
  "link_days":1}`. Used by an account: it becomes an admin of `g`. Used by someone new: they join
  as a guest and the answer has `email_needed: true`; once their e-mail is saved and proven, the
  client posts `…/channel-invites/<token>/join` again with the account.
- **Lists.** Past = ends before today 00:00 local; Mine = not past and my state is not none /
  declined / can't go (includes hosting); Your events (drawer) = Belfry events I host or hold /
  ask a place at, ending at most 30 days ago.

### 19.19 Push notifications (collective-belfry `docs/push.md`, 2026-11-11)

The contract is `docs/push.md` in collective-belfry (server, gateway and both apps build against
it; the server is built, its *(built)* notes are folded in here); this section only says what a
client does. The same section is in the iPhone app's SPEC (19.19). Vectors: `vectors/push.json`
(made with the web's nostr-tools by `tools/vectors/push.mjs`; the server's payloads decrypt with
them).

- **Device key.** The device makes a random 32-byte key `K` per belfry and keeps it where its
  notification code can read it (iOS: the keychain group shared with the Notification Service
  Extension; Android: the Keystore-encrypted `Secrets`, read by the FCM service). `K` is used
  directly as the NIP-44 v2 conversation key (no ECDH).
- **Register** on every start once the person allowed notifications (never ask at launch: ask
  where it explains itself, e.g. a "Get notified" row the first time a channel opens, or Me →
  Notifications; Android: Me → Notifications or a push level picked in a channel's bell; the
  Android 13+ `POST_NOTIFICATIONS` permission): `POST <api>/push/devices` (NIP-98)
  `{"add":{"platform":"apns"|"fcm","token":<hex APNs token | FCM token>,"env":"production"|"sandbox",
  "key":<base64 K>,"app":"belfry-ios"|"belfry-android","name":<device model>}}` → `{"id"}`. The
  same token again replaces the old row (Android also registers on a new FCM token). The belfry
  drops a device whose pass closed, on a gateway 410, or after 60 days without a call.
  **Sign-out**: `{"remove":<token>}` before the session is revoked; forget `K`.
- **Payload.** APNs: `aps.alert` is a placeholder, `mutable-content: 1`, `aps.thread-id` =
  collapse, custom key `b` = base64 NIP-44 v2 ciphertext. FCM: data-only, `data.b`, high priority
  when urgent (dm, mention, reply, announcement; not pin, message). Plaintext:
  `{"v":1,"domain","type":"dm"|"mention"|"reply"|"announcement"|"pin"|"message","title","body",
  "channel"?,"event"?,"from"?,"url"}`; a client shows `title` and `body` (≤ 180), groups by
  `dm` / the channel, and ignores a payload whose `v` is not 1, whose `domain` is not the belfry
  the key belongs to, or that does not open (the placeholder stays). As built:
  - dm: `title` = the belfry's name, `body` = "New message", no `from` / `channel` / `event`
    (the belfry can't read gift wraps); `url` = `https://chat.<domain>/#/dm`.
  - pin: `title` = "📌 #channel", `body` = the pinned message's author and text; `event` and
    `from` are the pinned message's. announcement: `title` = "📣 #channel".
  - A thread reply's `url` is its thread, `#/c/<id>/thread/<root id>` (`event` = the reply's
    own id). `title` = the channel's label (`#name`, or a pod's / event's own name). A message
    without text says "📷 Photo" (or "…").
- **Channels / grouping.** Android notification channels: dm → Direct messages; mention, reply →
  Mentions and replies; announcement → Announcements; pin → Pinned; message (and an unknown type)
  → All messages. One notification per conversation (`dm`, else the group id).
- **Own copies.** NIP-17 senders also wrap a copy to themselves, which the belfry can't tell
  apart: a "dm" arriving within 30 s of this phone sending a DM or e-mail is not shown, nor one
  arriving while Messages or a conversation is on screen in the foreground.
- **Tap.** Only when `url`'s host is `chat.<domain>` of the signed-in belfry (and `domain` is
  that belfry): `#/c/<id>/m/<event>` opens the channel at the message, `#/c/<id>/thread/<root>`
  that thread, `#/c/<id>` the channel, `#/dm` Messages; anything else opens the app's home. Ids
  are checked (`[A-Za-z0-9_.-]{1,64}`, 64 hex). `url` is never shown.
- **Settings.** `POST <api>/notifications` `{}` reads, `{"set":{…}}` merges: `dms`, `mentions`,
  `announcements`, `pins` (booleans, default true; `mentions` covers replies too, `dms` covers
  e-mail threads) and `channels` = {group id: `all` | `default` | `mentions` | `off`} (absent =
  `default`). all = every message and thread reply plus what default notifies; default =
  mentions of me, replies to me, announcements, pinned messages (each subject to its switch);
  mentions = mentions and replies only; off = nothing. Me → Notifications shows the four switches
  and each of my channels' level; a channel's bell shows its push level next to the e-mail follow.
- A build without push (Android: no `google-services.json`) says so; the settings can still be
  changed (they apply to the person's other devices).

### 19.20 Signing in without a browser (collective-belfry `sessions.py`, 2026-11-12)

The default sign-in of the phone apps. Section 2 (the browser, OAuth code + PKCE) stays as the
second way ("Sign in with the browser instead") and is what the app offers by itself on an older
belfry. The contract is the module docstring of `services/onboarding/belfry_onboarding/sessions.py`.

- **Screen 1.** One field, the member's address `name@domain` (e-mail keyboard, no
  capitalisation, ≥ 16 pt). Accept it only as: trimmed, lower-cased, exactly one `@`, name
  `[a-z0-9][a-z0-9._-]{0,63}`, domain a hostname (section 1's rule). Fetch
  `https://<domain>/.well-known/belfry.json`; no document → "There is no belfry at <domain>."
  (the domain is the one typed and validated; nothing from an answer is shown).
- **Does this belfry have it?** belfry.json says so: `sign_in.sessions.api` is the full address
  of `…/session` (https only; e.g. `https://belfry.belfry.sh/api/v1/session`). Present → call
  that address (and `<that>/verify`). Absent → an older belfry: nothing is asked of it, the
  main button becomes the browser sign-in of section 2. A 404 / 405 without an `error` key
  from a belfry that does advertise it means the same (below).
- **Session key.** The app makes the NIP-46 client key *before* asking (a fresh 32-byte key)
  and keeps it with the address in secure storage until the sign-in ends: the same key signs
  the resend, the verify, and is the client key of the session afterwards (the belfry binds the
  connection to it when it creates it). Keep the pending request across a process death: the
  person leaves the app to read the e-mail. A new address, or `key_taken`, makes a new key.
- **Ask for a code.** `POST <sign_in.sessions.api>` (= `<api.base>/session`), NIP-98 signed **by the session key**, body
  `{"nip05":"name@domain","app":"sh.belfry.app://connect","client":"belfry-android"}` (iOS:
  `belfry-ios`; `client` names the session, `app` is the approved native app address).
  - 200 `{"state":"code_sent","to":"x•••@example.org","nip05":"name@domain"}` → screen 2. Show
    `to` only when it matches `^[^\s@•]•••@<hostname>$` (≤ 260 characters); otherwise say "your
    e-mail address".
  - `{"error": key}` → a fixed message per key: 404 `unknown` (no such member here, or the
    belfry answers for another domain), 409 `no_email`, 422 `invalid` (also `app_address`), 429
    `too_many` ("try again in half an hour"), 401 `unauthorized` (a wrong clock is the usual
    cause).
  - 404 / 405 **without an `error` key** (FastAPI's `{"detail":"Not Found"}`, a proxy's page):
    an older belfry → say so and turn the main button into the browser sign-in of section 2.
- **NIP-98 `created_at`.** The belfry accepts each signed event once. Use
  `max(last + 1, now)` for these calls so a resend or a retry in the same second is a different
  event.
- **Screen 2.** Six digit boxes over one numeric field (number pad; typing advances, backspace
  goes back; whatever is typed or pasted is reduced to its first six ASCII digits, so "123 456"
  fills them); the sixth digit submits. "Send a new code" repeats the first request with the same
  key and is locked for 30 s after each send. Back (the system's and a "Use another address"
  row) returns to screen 1 with the address still in the field. The request lives 15 minutes on
  the belfry (a code 10): after that the app forgets it.
- **Verify.** `POST <api.base>/session/verify` `{"code":"123456"}`, signed by the same key.
  - 200 `{"state":"open","bunker_url":"bunker://…","pubkey":"<hex>","npub":"…","nip05":"…"}`:
    accept only with `state` = `open`, a parsable bunker URL and a 64-hex `pubkey`. Connect as
    in section 3 with the session key, then ask the signer `get_public_key` (do not trust the
    answer's `pubkey` for that): it **must equal** `pubkey`, else disconnect, forget the request
    and show the `mismatch` message. Store the session exactly like section 2's. Keep the bunker
    URL with the pending request until the signer has answered: the code is spent, so "Try
    again" after a timeout reconnects without a second verify.
  - 422 `wrong_code` with `tries_left` (int): empty the boxes, "That code is not right. N tries
    left." (0 → "Ask for a new one."). 410 `expired` → screen 1 with a fixed note. 409
    `key_taken` → forget the key, screen 1 (the next try makes a new key). 409 `own_key` (the
    member really holds their own key, since collective-belfry 60c82bf: the app cannot sign
    them in yet), 409 `mismatch`, 403 `app_not_approved` → screen 1 with their messages. 429,
    no connection → stay on screen 2 with the digits and a "Try again" button.
  - 503 `signer` (60c82bf): the belfry's signer is not answering. The code is **spent**: stay on
    screen 2, empty the boxes, say "The belfry’s signer isn’t answering. Try again in a
    moment.", no "Try again" with the same digits, and unlock "Send a new code" at once (no
    30 s wait). The request and its key are kept, so the new code is asked with the same key.
    (Not the same as this phone failing to reach the signer *after* a 200: there the session
    is open and "Try again" reconnects without a second verify.)
- The server's `message` field is never shown. Guest links (19.4) are unchanged.
- Android: `core/net/NativeSignIn.kt` (the two calls, the checks), `Onboarding.requestCode /
  resendCode / verifyCode / pendingCode` (vault key `native-signin`), `ui/signin/SignInScreen.kt`
  (`SignInContent`, `CodeContent`, `CodeBoxes`); tests `NativeSignInTest`.

### 19.21 Web changes of 2026-11-11 / 12 as the Android app reads them (chat-source c6579a0)

Short, for the iPhone app to port; the web's code is the reference for each.

- **A to-do being worked on now.** Kind 2101 with `action` = `working` is a heartbeat (agents
  send one every 2 minutes while busy), `idle` ends it. Per person, the latest heartbeat counts,
  on the task it names, and only while that person is the task's assignee: `beat` = its time. A
  to-do `isWorking` when not done and `now - beat < 300`. The stretch began at the first
  heartbeat of the run (a `working` after `idle` / `done`, or more than 300 s after the task's
  last heartbeat, starts a new one): the ring fills clockwise with its minutes (6° a minute, a
  sliver at least), "1h", "2h" inside past an hour; the text says "X is working on it · 14 min"
  ("1 h 05" past an hour). No to-do mark on the message any more.
- **Drafts.** Unsent text per composer, on the device only: key `c:<group id>` (a channel),
  `t:<root id>` (a thread); `{text (≤ 20 000), picked: [[name, pubkey]], chans: [["#Name",
  "nostr:naddr…"]], at}`; older than 30 days = none; an empty box removes it. Not while editing a
  message.
- **A channel's shown e-mail address** = `slugify(name)` (lower case, NFKD without marks, runs of
  anything but `a-z0-9` → `-`, trimmed, 40) when exactly one channel has that slug or that id
  without its `-xxxx` tail (`-[0-9a-z]{3,8}$`); else the full id. Answers go out as the full id.
- **Visibility and the web page**: one NIP-78 event per channel on the groups relay, `d` =
  `belfry:web:<channel>`, `h`, `t` = `belfry-web`, content `{"on", "slug", "visibility":
  "public"|"members", "posts"?}`; the latest by a channel admin or by the key that signed the
  channel's first 39000 counts. A slug must be ≥ 2 characters, not one of the belfry's own paths
  (the web's `WEB_RESERVED`), not another channel's page.
- **Branding**: belfry.json `branding` `{logo, cover, primary, secondary}` (https addresses,
  `#rrggbb`; anything else = not set); `POST <api>/branding` (NIP-98, admins) with any of the
  four ("" clears) answers the four as saved; errors `not_admin`, `invalid`, `no_key`. Primary =
  the accent (text on it white or near-black by luminance > 0.4), secondary = count badges, the
  logo before the community's name, the cover (96 pt high) at the top of the channel list.
- **Staying connected**: when the app comes to the foreground, ask each relay something tiny
  (`{"kinds":[39000],"limit":1}`); no EOSE in 6 s = the socket is dead: drop it and reconnect.
  A live subscription the relay CLOSED (not a refusal, not `auth-required`) is opened again
  after 2 s. A publish without an answer drops the socket. A stalled outbox retries after 1.5,
  3, 6, then every 12 s. A signer request without an answer is asked once more on a fresh
  connection (10 s each). A queued item that was tried says "Sending again…" while the groups
  relay is connected, "Waiting for the connection…" when it is not.
- **The line and the pull-down**: the line's fallback is "N members"; its counts are events,
  proposals, pods, photos, then to-dos (done/total). The pull-down starts with the first
  non-empty line of the description (Markdown marks removed, 200 characters).

### 19.22 Engine rule: a snapshot built on the one before (Android)

`World(events, outbox, ctx, prev)`: when the log is `prev`'s plus only *everyday* events (kind
9 without `pod` / `proposal` / `a` tags or an event address, 7, 1111, a `seen:` 30078, 2100–2103,
all in an ordinary channel; 1059 and 4 anywhere), the outbox's unsent items are the same and the
context is equal, the per-channel views of the channels nothing arrived in, and profiles,
extras, calendar and proposals, are `prev`'s own objects. Anything else: everything is worked out
again. `World.feedKey(channel)` is equal across such snapshots for an untouched channel; the
channel screen draws its rows from the snapshot it has until the key changes. The result must be
identical with and without `prev` (`WorldCarryTest`: 400 random steps compared view by view).

### 19.23 The second pass of 2026-11-12 (chat-source c6579a0, collective-belfry 60c82bf)

For the iPhone app to port; the web's code is the reference for each.

- **Form drafts** (web `useFormDraft`, 5ccc71f). A new event, proposal, todo, channel and meeting
  keep their fields on the device until sent: store key `form:<key>`, value
  `{"at": <unix s>, "v": {field: text}}`, thirty days. Keys: `event:<visibility>`,
  `proposal:<parent>`, `todo:<channel>`, `channel`, `meeting:<channel>`. Not for an edit, not
  for a proposal made from a request. The fields as the form opened are not written; only what
  changes after. Sending forgets them.
- **An edit and the channel's draft.** Editing borrows the message box. When the edit is sent
  or cancelled, empty the box *while the edit is still open*, then end the edit: the draft's
  keeper is paused during an edit, so it never takes the emptied box for an emptied draft, and
  the channel's own draft comes back into the box.
- **"Todo"**, not "To-do", in everything a person reads ("New todo", "Turn into a todo", "Add a
  todo…", "made a todo", the Todos tab). The to-do mark on a message is gone (the ⏳ / ☑️
  reactions say it); the web's own code has no clock reaction besides ⏰ in the emoji picker.
- **Photo viewer.** Pinch zooms (1× to 5×), one finger moves a zoomed photo, a double tap zooms
  to 2.5× on the spot tapped and back, a pull down of more than 120 pt closes (the black fades
  with the pull). Zoomed: no page turn; a single tap shows the photo whole before it closes.
- **The pull-down's second level** (web ChannelHeader level 2, ChannelLine `full`). Three
  levels: closed, open, all the way. The handle steps closed → open → all the way → closed; a
  drag down goes a level further, up a level back; "More" and "All todos" go all the way; back
  goes one level up. All the way = the same summary, as tall as the feed: the latest 20 todos
  (newest first; open ones, then done ones; a done one can be reopened) with "Add a todo…",
  12 photos as a mosaic, up to 24 faces with names, then About in its compact form (the whole
  description when it has more than one line, Invite people · Settings, a pod's Leave / Join,
  the e-mail line, the web page, the id). Order of the summary: description, parent, pinned,
  coming up, to decide, to do, pods, photos, members and its links (All members, N files,
  Todos, Log, More), topics.
- **Channel info** (web ChannelInfo.tsx). Tabs About, Members, Todos, Files, Log. A gear in the
  top bar for the channel's admins opens the settings. About has no boxes: description;
  "**active/members** active members · Invite" (faces of the six most recently active; a tap
  opens Members); a pod: "Pod in <parent> · closed: apply, admins admit | open: any member
  joins", its question, Leave pod / Join pod; "✉️ Members can e-mail **<slug>@<domain>**: their
  mail shows as their message." (inbox on: "Anyone can e-mail …: mails land here as cards, and
  the channel's admins answer as the channel."); "Public | Members only · web page:
  <domain>/<slug>"; "Channel id <id>".
- **Log.** Every event with the channel's `h`, newest first, at most 1000, a section per day,
  (MSG-24) what was deleted, by its author's kind 5 or a 9005, keeps its line without its words, detail or "Go there"; so
  do a deleted to-do's steps and comments and the edits of a deleted message (`World.wordless`);
  the days as chips that jump. A line: an icon, **who** what, a short detail, the time; a tap
  unfolds the whole detail, the full date and "Go there". Who = the member's name, or the
  community's name for the key that signed the channel's 39000 (the relay). Words by kind
  (Android: `core/model/ChannelLog.kt`, tested line by line):
  9 → "posted a message" 💬 (with `pod`: "created a pod" ⬡; `proposal`: "made a proposal" 📄;
  imeta `m audio/…`: "posted a recording" 🎙; `image/…`: "posted a photo" / "posted N photos"
  🖼; other imeta: "posted a file" 📎; `mail-from`: "an e-mail came in" ✉️); 1111 "replied in a
  thread" ↩️; 1010 "edited a message" ✏️; 7 "reacted" (its emoji when ≤ 4 UTF-16 units and not
  "+", else 👍); 5 "deleted their message" 🗑 (`k` = 7: "took back a reaction"); 9005 "deleted a message by Ana" 🗑
  (docs/moderation.md "The Activity log"; `World.deletionLine`); 2100 "made a
  todo" ☑️; 2101 by `action`: claim "took a todo", unclaim "let go of a todo", done "marked a
  todo done" ✅, undone "reopened a todo", delete "deleted a todo" (working / idle: no line);
  2103 "commented on a todo"; 9000 "added someone" 👋 (a `p` with role admin: "made someone an
  admin"); 9001 "removed someone" 🚪; 9021 "asked to join" 🙋; 9022 "left" 🚪; 9002 "changed the
  channel" ⚙️; 9007 "created the channel" ✨; 1985 by its `l`: pinned / unpinned 📌 "pinned |
  unpinned a message", attended ✅ "checked someone in", absent "marked someone not there",
  saved "saved their account", member "became a member", cancelled "cancelled the event",
  scheduled "reopened the event", assigned "assigned a mail", done "closed a mail", open
  "reopened a mail", `L` = `#t` "changed the pinned topics", else "labelled something <l>" 🏷;
  30078 "changed a setting" ⚙️ (`d` = `seen:…`: no line); 31922 / 31923 "set the event" 📅 (`t`
  = meeting: "set the meeting" 👥); 31925 "answered going | can't go | maybe"; anything else
  "kind <n>" •. "Go there": the message in the channel (9, 1010, 7 and labels with an `e`), the
  thread (1111: its `E`), the Todos tab (2100–2103), the Members tab (9000, 9001).
- **Developer mode** (Me, for people who administer something; a flag on the device): in the
  Log a channel's admins get "Inspect the Nostr event": the event as indented JSON, and Copy.
- **Meetings** (web core/meetings.ts, ui/Meeting.tsx; 78d7424, 2215f2a, 6029788). ＋ → Meeting
  (not for guests). A meeting is a Belfry event (19.18) whose NIP-52 event also carries
  `["t","meeting"]`, `["channel",<the channel it was made from>]` and one
  `["p",<pubkey>,"","invited"]` per person invited; visibility `members`; no slug. Its chat
  `ev-<d>` is made `closed` (no ticket) and each member invited is put in it:
  `9000 [["h","ev-<d>"],["p",<pubkey>,"member"]]` by the maker. **Every later version of the
  event must keep those three kinds of tags** (an edit from the event form included).
  - Form: topic (≤ 200), people, when (the next full hour), how long (30, 45, 60, 90, 120 min;
    "45 min", "1 h", "1 h 30"), where (default: the place of my last meeting, else of my last
    event; chips: the last five meeting places; "Add a video link" = a Jitsi link from the
    topic). People: a grid of faces, the 12 first of: most recently active in the channel,
    then in its parent, then their members, never me; a tap picks or unpicks. "+" asks "Name or
    e-mail", lists up to six members whose name matches ("Already here:"), then asks for the
    other of the two (optional). An address alone takes the part before its @ as the name.
  - People who are not on the belfry: after the meeting's events are queued,
    `POST <api>/meeting-guests {"channel":"ev-<d>","name","email"?}` (NIP-98, a member who is an
    admin of that chat) → `{"pubkey","held"?,"member"?}`; the belfry puts them in the chat
    (a 9000 with `invited-by`, `name`, and `unsaved` when there is no e-mail). Tried up to six
    times, 1 s to 5 s apart, while the belfry answers `no_channel`, `not_host`, `signer` or
    there is no connection (the chat may not be on the relay yet). Then one new version of the
    event with their `p … invited` tags. Errors (fixed messages): 422 `invalid`, 403 `not_host`
    / `guest`, 404 `no_channel`, 409 `unsupported`, 503 `signer`.
  - On the event's page, under when and where: "People · N · M there": the maker, the invited
    and whoever answered; under each name "There", else their RSVP, else "Host", else
    "Invited", plus "· account held by you" for a name-only account I made (a guest join in
    that chat with `unsaved`, `invited-by` = me). A host sees per person a button "Confirm"
    ("Check in" from an hour before the start; "✓ There" once marked): kind 1985 in the chat,
    `[["h",<chat>],["L","belfry/attendance"],["l","attended"|"absent","belfry/attendance"],
    ["p",<pubkey>],["a",<coord>]]`; the latest label per person by a host counts. Hosts also
    add someone by name (the call above, then 9000 + a new version) and "Hand over" an account
    they hold: `POST <api>/meeting-guests/transfer {"pubkey","email"}` → `{"transferred":true}`
    (409 `not_yours` / `has_email` / `taken`).
  - Elsewhere: the page's subtitle "Meeting · members only"; rows say "Meeting" and "N people"
    (maker + invited + who answered) instead of "N going"; "Your events" includes meetings I am
    invited to; made from a channel's ＋, its URL goes into that channel's message box.
- **Audio in messages** (59c4b10). An attachment whose imeta `m` starts with `audio/` is a
  player in the feed: play / pause, position / length, one at a time, nothing fetched before
  play. The web records Opus in WebM (Chrome, Firefox) or AAC in MP4 (Safari): play both.
  Recording on Android: 19.25.

### 19.24 Several accounts on one device (Android, 2026-11-12)

Not in the web chat (a browser profile holds one account). For the iPhone app to port.

- **An account** is one identity in one belfry: id `<pubkey hex>@<domain>`. Two identities in
  one belfry are two accounts; so is the same person in two belfries. The demo is an account.
- **Everything is kept per account**, named after the account's *slot* (`""`, `a2`, `a3`…; a
  numbered slot is never given twice): the saved session (session key, bunker URL, community
  document, guest state) under `session` / `session@<slot>`, the push device key K under
  `push-key` / `push-key@<slot>`, and a store of its own (event log, outbox with its files,
  drafts, settings, last channel): `belfry.db` / `belfry-<slot>.db`. The list itself
  (`accounts`: current id, next slot number, and per account id, slot, domain, pubkey, and what
  the switcher shows: name, address, community name, picture, guest) holds no secret.
- **Migration.** A device with the one saved session of earlier versions gets a list of one
  account in the empty slot, whose names are the old ones. Nothing is moved or signed again:
  the person stays signed in, queued outbox items stay queued. An entry whose saved session
  cannot be read is dropped when it is opened.
- **Signing in** to an identity that is on the device keeps its slot and store (a new session
  key replaces the old); a new one gets an emptied store. It becomes the open account.
- **One account is live**: switching stops the open session (relays, subscriptions, signer
  connection) and starts the other from its store. A non-open account's outbox waits until it
  is opened. (A client may do better; say so.)
- **The switcher** is behind "you" at the drawer's bottom-left: the accounts (face, name,
  `name@domain` or "Guest · community" or the community's name; a check on the open one; a dot
  when a notification came for it since it was last open), "Add an account", "Me". Add an
  account = the sign-in screen over the app with a back arrow (address + code, browser, scan
  an invitation, demo); the open account is untouched until the new one is in.
- **Push.** Each account registers the device with its own belfry: the same APNs/FCM token, its
  own K. A payload is tried with each account's K; the one that opens it says whose it is (the
  tap rule of 19.19 then uses that account's domain). The notification carries the account id;
  a tap opens that account first, then the target. With several accounts the notification
  names the account (its address, else its community). Because a belfry keeps one owner per
  token, one account per belfry registers: the open one, else the first; the open account
  registers first, the others once per launch through a short-lived signer connection.
  Signing out removes that account's row; the token itself is deleted with the last account.
- **Links.** A guest link (`chat.<domain>/join/<token>`), opened or scanned: no account in that
  belfry → the join screen, adding an account ("Already have an account? Sign in" leads to Add
  an account and the link is offered after); one account there → it is opened if needed and
  offered "Join with your account?"; several → "Join with which account?", then the same. An
  event link opens in an account of its belfry (the open one first); none: a fixed message.
- **Sign out** signs out of the open account only (revoke, wipe its store, forget its session
  and K) and opens the next account in the list (the one after it, else the one before); the
  sign-in screen only when none is left.

**Scan an invitation** (same date). On the sign-in screen, a row opens a camera scanner. The
camera permission is asked there. Only a QR code whose text the guest-link parser takes
(`https://chat.<domain>/join/<token>`, `/#/join/` too; at most 512 characters) counts; it then
goes exactly where an opened link goes. Anything else: the fixed text "This isn’t a Belfry
invitation." for three seconds, scanning goes on. No text of a code is ever shown. Android:
CameraX + ZXing, no Play services.

### 19.25 Audio recording (Android, 2026-11-12; web 59c4b10 `core/recorder.ts`, `ui/Recorder.tsx`)

What is posted is the web's: a kind 9 message in the channel (or the event's chat) with content
`🎙 Recording · <clock>` (+ ` · N parts`), the files as attachments through the outbox (imeta
`url`, `m`, `size`, `x`, `alt <file name>`; the URLs appended to the content). Clock: `m:ss`,
`h:mm:ss`. File names: `recording-YYYY-MM-DD-HHMM[-partN].<ext>` in the device's time zone.

- **Format.** Record AAC-LC, one channel, 32 kHz, 48 kbit/s as ADTS (`.aac`): frames with their
  own headers, written as they come, so a file cut anywhere is whole up to its last full frame.
  Never record straight to MP4 (its index is written at the end; a cut file does not play).
  To post, make an `.m4a` (`audio/mp4`) from the frames without re-encoding, per part, in one
  go: `ftyp` (M4A / mp42 / isom), `moov` first (mvhd, one trak: tkhd, mdhd with timescale =
  sample rate, hdlr `soun`, smhd, dref, stsd/mp4a/esds with the 2-byte AudioSpecificConfig,
  stts one entry of 1024, stsc 32 frames a chunk, stsz, stco), then `mdat`. `tools/adts2m4a.py`
  is that writer; `core/src/test/resources/audio/` holds a sample and its expected output. If
  making it fails, post the `.aac` (`audio/aac`). iOS may record AAC in a CAF or ADTS file the
  same way, or use fragmented MP4, as long as a kill loses seconds only.
- **Parts.** 30 minutes each (56 250 frames; about 11 MB; Blossom takes 25 MB), each a file
  that plays alone. Up to three parts: one message. More: one message a part, content
  `🎙 Recording · <clock of the whole> · part K of N`.
- **Rules** (`core/audio/Recorder.kt`, `RecorderTest`): one recording at a time. Pause / resume
  by the person. An interruption (a call, an alarm: transient loss of audio focus) pauses and it
  resumes by itself when that ends, unless the person paused meanwhile. Another app taking the
  audio for good pauses until the person resumes. Not started under 50 MB free; stopped and
  kept under 15 MB. A microphone error stops and keeps. Each has a fixed text (`RecNotice`).
- **Keeping it going.** Android: a foreground service of type `microphone` started while the
  app is in front, with Pause / Resume and Stop in its notification, and a partial wake lock.
  The microphone permission is asked at Start. iOS: the `audio` background mode.
- **At the end** (not in an event's own chat, `ev-…`, where it is posted at once): "Which event
  or meeting was it?": Belfry events not cancelled that start within 12 h and ended less than
  36 h ago, the one going on first, then the nearest, six at most; or the channel it was
  started in. (The web also offers "New meeting…"; Android does not yet.)
- **Left on the device.** Each recording has a small state file (id, account, channel, start,
  recorded ms, state). One not posted is offered in the chat, above the message box: "An
  unfinished recording · <clock> · <day>", "Post it" / "Discard" (Discard asks). One whose
  state still says recording was cut short: its length is measured from its frames. A
  recording is deleted from the device only once the outbox holds its files.


### 19.26 Guest mode: opening an invitation reads the channel at once (2026-11-12)

(collective-belfry `docs/guests.md` "Opening it: guest mode", `guests.py`; web village-app
b2e968b `core/guestmode.ts`, `core/guestjoin.ts`, `ui/GuestJoin.tsx`.) Replaces the name screen
of 19.4 for people who have no account on that belfry. Joining with an account (19.4, 19.24's
"which account?") is unchanged.

- **Opening the link, no account here.** No screen asks anything. The device makes its session
  key (one per invitation, kept until the join succeeds: a retry signs with the same key and the
  belfry answers with the same guest) and sends `POST <api.channel_invites>/<token>/join` with
  body `{}` (NIP-98 by that key). 200 →
  `{"channel","new":true,"guest":true,"reading":true,"bunker_url","pubkey"}`. The session's
  pubkey is the answer's `pubkey` (do not ask the signer for it first). `reading` absent or
  `true` → guest mode; `false` (a belfry that still names guests) → a plain unsaved guest.
  Errors by code, fixed texts: 410 `closed` "This invite can’t be used any more. Ask for a new
  one.", 410 `for_agent` "This link is for an AI agent, not a person.", 409 `unsupported` "This
  belfry does not take guests.", 422 `name_needed` (an older belfry) "This belfry is being
  updated. Try again in a few minutes.", 409 `session_taken`: forget the key, make a new one and
  send once more (then give up). The invite's info (`GET …/<token>`) is read alongside for the
  loading line and, when the join fails, to say why (`state` used / expired / revoked → its
  fixed text, 19.4).
- **One loading screen** from the moment the link is read until the channel can be drawn in
  full: a spinner and "Opening # <channel_name>…" ("Opening…" until the info is in). It stays
  while the session is made and until the groups relay has sent its stored events (EOSE) or
  refused the key, at most 10 s after the session exists. Nothing else is drawn in between: no
  empty channel ("… is new · Invite people"), no home. A failure replaces it with the fixed
  "This invite can’t be used" screen (Try again when not closed, "I have an account: sign in",
  Close).
- **Guest mode** (the device's guest record says `reading`; kept with the saved session): the
  channel shows; where the composer would be, a bar "**Guest mode** · You’re reading
  # <channel> as a guest." with **Join**. The thread screen and inline threads show the same bar
  (no reply box). An empty channel says "No messages here yet." (no Invite button).
  **Nothing is sent**: every write (messages, replies, reactions, edits, RSVPs, votes, to-dos,
  profile, invites, follows, the first channel of an empty belfry, any belfry API call that
  changes something) is refused on the device where events are queued and API writes are made,
  and opens the Join sheet instead. No `seen` mark (19.21 / 11) is sent. Allowed: reading,
  `GET`s, push registration, `/guest/save`, `/guest/save/verify`, revoking the own session,
  using another link. Long-press / "add a reaction" on a message opens the Join sheet. The
  relay does not enforce this: it would store what such a key signs.
- **The Join sheet** ("Join # <channel>"): "Your name and e-mail address, and you can write
  here. We’ll send a 6-digit code to your e-mail to confirm it." Fields name (required, ≤100,
  spaces folded) and e-mail (required, `\S+@\S+\.\S+`), Continue, then "Already have an account
  on <domain>? Use its e-mail address." Continue → `POST <api>/guest/save {"email","name"}` →
  202. The code step: title **"Check your e-mail"**, "We sent a 6-digit code by e-mail to
  <the address as typed>. It can take a minute.", six boxes (the sign-in's), the sixth digit
  sends `POST <api>/guest/save/verify {"email","code","name"}` → 200
  `{"saved":true,"joined":bool}`; the guest record becomes saved and not reading, the bar goes
  and the composer is there (the channel then gets the guest's second 9000 with `name`: the join
  line). Under the boxes "Checking the code…" / the error / "Not there? Look in your spam
  folder."; "Send a new code" (locked 30 s after each send; "A new code is on its way to your
  e-mail.") and "Use another address" (back to the fields).
- **Errors** (never the server's text): `invalid` "That doesn’t look like an e-mail address.",
  `name_needed` "Your name is needed to join.", `too_many` "Too many codes for now. Try again in
  half an hour.", `wrong_code` with `tries_left` (int, collective-belfry d2b4c52) "That code is
  not right. N tries left." / "… 1 try left." / (0) "That code is not right. Send a new one.",
  without it "That code is not right. Check the e-mail and try again." (boxes emptied), `expired` "That code has expired. Send a new one.", `not_guest` "This guest access
  has ended. Ask for a new invite.", no connection "No connection. Try again.", else "That did
  not work. Try again.". 409 `taken` (body `{"error":"taken","moved":bool,"nip05"?}`; `nip05` =
  that account's name@domain when the belfry can read it, d2b4c52): a step titled
  "You have an account here": "<address> already has an account on <domain>." + (moved) "Sign
  in with it: # <channel> is waiting there." / (not moved) "Sign in with it instead." and
  **Sign in instead** (+ "Use another address" when not moved). Sign in instead: the guest
  account is dropped from the device (its session revoked unless `moved`, where the belfry closed
  it already), the native sign-in (19.20) starts, and once signed in the channel opens. The
  native sign-in takes `name@domain`: its address field gets the answer's `nip05` when that is a
  `name@domain` of this belfry (lower-cased), else the typed e-mail when it is one; otherwise the
  field is empty with the fixed hint
  "Sign in with your address here (name@<domain>), or with the browser using the e-mail you
  typed." (The web's browser sign-in takes the e-mail itself.)
- **The save-your-account bar** of a guest who has a name but no e-mail (19.3: after their first
  message / reply / reaction, or a co-host link) opens the same sheet without the name field:
  title "Save your account", "Add your e-mail address to come back from any device. We’ll send a
  6-digit code to it.", body `{"email"}` / `{"email","code"}`. Done: "Saved. Sign in with
  <address> on any device." The bar is never shown in guest mode.
- **Other people's reading guests** (how everyone else's client reads the events). A key is
  **reading** in a channel when its latest kind 9000 there (in time order) carries
  `["reading","1"]`; a later 9000 without it, a kind 1985 `L belfry/guest` with `l saved` or
  `l member` for that `p`, or a 9001 ends it. For reading keys (except me): no join line ("…
  joined as a guest", 19.3), not in the channel's members (also when the relay's 39002 lists
  them), member counts, "active this month", the channel line's faces or mention / invite
  pickers. The Members tab adds one line "1 guest is reading" / "N guests are reading: they
  opened an invite link and have not joined yet." The join line comes from the later 9000
  without `reading` (which carries the name). A guest put in with a name and `unsaved` (a
  meeting's held guests, older links) never carries `reading` and is **not** hidden.
- Vectors: `vectors/guestmode.json` (events → reading keys, members, join lines per channel).

### 19.27 Read state across devices (kind 30078, `d` = `belfry:read`, 2026-11-15)

(web village-app branch `readstate`: `core/readcore.ts` = the pure rules below, `core/readstate.ts`
= the I/O.) What a person has read — per channel, per thread and per direct-message / e-mail
conversation, and how far the @Mentions list was seen — is the same on all their devices. There
is no NIP for read state (2026-11): like other clients (Jumble, Discordia…) Belfry uses NIP-78
app data, encrypted to oneself. Nobody else learns what you read. Not to be confused with the
public presence mark `seen:<channel>` (19.21 / 11, "N active members"), which is unchanged.

- **The event.** One replaceable event per person: kind **30078**, tags `[["d","belfry:read"]]`
  (+ the client tag), `created_at` = now (at least one more than the newest `belfry:read` event this
  device has seen), content = **NIP-44 v2** of the JSON below with the conversation key of the
  person's own secret and own pubkey (through the signer: `nip44_encrypt(own pubkey, json)`;
  Keycast allows it, the DM self-copies do the same). Published on the **community relay** (the
  members-only relay, NIP-42) by members and agents. Read with
  `{"kinds":[30078],"authors":[me],"#d":["belfry:read"]}` — always the exact `d` (other clients'
  bugs came from filtering by kind and author only). Ignore an event not by me, with another `d`,
  or that does not decrypt / parse to an object.
- **The JSON** (`v` 1): `{"v":1,"s":<unix s>,"m":<unix s>,"c":{"<group id>":<unix s>},
  "t":{"<thread root event id>":<unix s>},"d":{"<conversation key>":<unix s>}}`. Every number =
  read **up to and including** that second. `c` keys = the channel's group id (`h`), any kind of
  group (channel, pod, event chat, proposal); `t` keys = the id of the message a NIP-22 thread
  hangs off (`E`); `d` keys = the conversation key exactly as SPEC's direct messages and
  `vectors/mail-threads.json` name it (`n:<sorted pubkeys>`, `m:<address>|<subject key>`); `s` =
  the start (below); `m` = the @Mentions list seen up to. Keys over 200 characters are not stored.
  Unknown top-level fields are kept as they are (a newer client's), never dropped. Canonical text
  (so equal states give equal content): unknown fields first (keys sorted), then
  `v, s, m, c, t, d`, map keys sorted, no spaces (`serialize` in the vectors).
- **Reading it.** `floor(sec)` = now − 90 days, and for `c`, `t` and `m` also at least `s`
  (`s` does **not** apply to `d`: direct messages had per-conversation marks before this).
  `readUpTo(sec, key)` = max(the key's mark, floor). Garbage in a field (negative, not a number,
  a string, null, an array where a map belongs) is dropped; fractions are floored.
- **What is unread** (every client counts the same things):
  - channel `c[h]`: its top-level messages (kind 9 with that `h`, not deleted, the feed's own
    rules) by someone else with `created_at` > readUpTo. Thread replies do not count here.
  - thread `t[root]`: its replies (kind 1111, `E` = root, not deleted) by someone else after
    readUpTo, shown only when I am in it: I wrote the message or a reply, or `t[root]` holds a
    mark above its floor (I opened it before).
  - conversation `d[conv]`: its messages and e-mails (kind 14 / 15 / 4 / 1301 items) by someone
    else with their time (`at`) > readUpTo. **Reactions in direct messages (kind 7 / 5 rumors)
    never count and never move a mark.**
  - a mention is new when its `created_at` > max(readUpTo(`m`), readUpTo of its channel for a
    kind 9 / of its thread for a 1111).
- **Marking.** Only forward (`mark` never lowers a number). A channel on screen, app in the
  foreground, scrolled to the newest message: `c[h]` = the `created_at` of its newest kind 9 (mine
  included); again when a new one arrives while it stays so. A thread on screen: `t[root]` = its
  newest reply's `created_at` (the root's when there is none). A conversation on screen: `d[conv]`
  = its newest item's `at`. Opening the @Mentions list: `m` = the newest mention's `created_at`.
- **Merge.** Every number (`s`, `m`, each mark) is the highest of the two; unknown fields: the
  relay copy's, then the local one's. Commutative; an older event arriving late changes nothing.
  Every `belfry:read` event received (any order, any device) is merged into the local state, which
  the device keeps across restarts.
- **Publishing.** Never before this device has asked the relay this session (the request above
  answered with EOSE, whatever it held): a new device must not overwrite what others marked. After
  that, publish `prune(merge(local, newest remote))` when `covers(newest remote, local)` is false
  ("newest remote" = the received event with the highest `created_at`; nothing yet = the empty
  state). Debounced: 3 s after the last change, at most one every 10 s; flushed when the app goes
  to the background / the page is hidden. Through the outbox (it survives offline); a newer
  read-state item replaces one still waiting there.
- **Pruning** (before every publish): drop marks at or under their floor; then, while the
  entries weigh more than 40 000 (each = UTF-8 bytes of its key + 16), drop the oldest `c` / `t`
  marks first (ties: `c` before `t`, then key by code points), raising `s` to the newest one
  dropped (so nothing dropped turns unread), and only then the oldest `d` marks. `s` and `m` stay.
- **The start `s`, migrating.** First run with no stored state: `s` = now; this device's old
  marks are seeded in (the web's per-conversation DM marks → `d`, its "@Mentions seen at" → `m`;
  Android's DM marks → `d`), then merged with whatever the relay holds, then published if the relay
  lacked any of it. Channels had no marks before, so they start read (no flood of old unread).
- **Guests** (and guest mode) cannot use the community relay: their read state stays on the
  device (same rules, never published). The groups relay was not used: an event there needs an
  `h` (one channel's), is readable by that channel's members and would be lost with that channel.
- **Notifications.** When a mark arrives (from this or another device), badges and counts follow
  at once; the apps also remove their delivered notifications of that channel / conversation /
  thread whose event time is ≤ the new readUpTo. The belfry's push watcher does not read this
  event (it cannot decrypt it): a push for something already read elsewhere can still arrive.
- Vectors: `vectors/readstate.json` (merge of two devices both ways, out of order, unknown fields,
  parse, serialize, readUpTo, mark, prune by age and by weight, covers → publish or not).


### 19.28 The iPhone app's look and the web's latest (iOS, 2026-11-15)

Not protocol; how the iPhone app follows the web chat's phone layout, for anyone comparing.

- **Drawer.** ☰ (count: unread DMs + new @mentions + requests) or a swipe from the left edge
  (at the root of the screen's stack) slides the page right and shows the channel list under it:
  the belfry's name (its admins: opens Belfry settings), its logo and cover (`branding`), search
  over all channels, Requests (when something waits or I decide things), Upcoming events,
  @Mentions, Direct messages, Public channels and Members only in the admins' order
  (`belfry:channel-order`), groups nested under the channel they were made in, Your events, and
  me at the bottom (Me). The page dims; a tap on it or a drag to the left closes.
- **Pull-down.** The channel's one line pulls down from the top (short level, full level; the
  handle follows a finger and snaps; up past the short level or a tap outside closes). The
  description comes first, then the visibility line.
- **Composer.** iMessage's shape: a ＋ circle the height of the field on its centre line, the
  field a capsule growing to six lines with Send inside it. ＋ is the system menu with icons.
- **Message menu.** Holding a message opens the system's context menu: four quick reactions and
  More in a row, then the web's message menu; Delete opens the confirmation showing the message.
- **Look.** Neutral (ink on white, near-white on black) unless `branding.primary` is set: then
  that colour tints buttons and links, with white or near-black text on it (luminance > 0.4).
- **Group page, Requests, Roles, Membership, Branding** follow collective-belfry
  `docs/membership.md`, `docs/roles.md`; vouches in groups are kind 1985 `belfry/vouch`
  (core-tested).


### 19.29 The event screen, tickets, check-in and roles in a group (2026-11-15)

The belfry's contract of 2026-11-15 (collective-belfry `services/onboarding`, events.py; built
on the server in parallel), Xavier's request: one screen per event with its chat, photos and
people; tickets with a QR; checking people in at the door; roles per channel, group and event.

- **Roles in a group.** `admin` = NIP-29 admin (39001; in an event the creator is "Host", other
  admins "Co-host"). `steward` (events only: checks people in, nothing else) = kind 1985
  `["L","belfry/group-role"]`, `["l","steward"|"none","belfry/group-role"]`, `["p",<key>]`,
  `["h",<group>]`, `["by",<who asked>]` **signed by the groups key** (`_groups@domain`); the
  latest per `p` wins, labels by any other key are ignored, an admin is never a steward.
  `member` = everyone else ("Attendee" in an event). Changing one: `POST <api>/group-roles
  {"channel","pubkey","role":"admin"|"steward"|"member"}` by an admin of that group or a belfry
  admin → `{"role"}`; errors `not_allowed` (403), `not_in_group`, `last_admin`,
  `guest_not_saved`, `agent`, `events_only`, `always_admin` (409: the creator and the belfry's
  admins stay admins), `invalid` (422), `relay` (503). `"role":"removed"` takes them out of the
  group (an older belfry: 404 → the client's own 9001). Clients read roles from the relay.
- **A group's admins** (the server's change 3; web branch `checkin` model.ts): the relay's latest
  39001 (zooid lists only its own keys, the belfry's admins and the group's creator, never a
  co-host) ∪ the creator (first 9007) ∪ admins by role: per person the latest 9000 / 9001 for
  them in the group; a 9000 whose `p` tag has `admin` third → admin, a later 9000 tagged
  `["role","member"]` or a 9001 → not (a ticket's 9000, without `role`, changes nothing).
  "Co-host" / "Admin" in lists = such an admin who is not one of the keys that administer every
  group (the belfry's admins, the relay's key = the 39000's author, the groups key). May check
  people in: host, co-host, steward, any admin of the group, a belfry admin.
- **Free events**: on an event without ticket types a member's own going RSVP holds `<d>:free`
  (a code, in the check-in list).
- **Tickets.** Everyone holding a ticket (9000 with `ticket` in `ev-<d>`) has a code: 16
  lowercase base32 characters, the same every time. `GET /events/<link>` has in its viewer
  block (`viewer`, else `me` of events v1; both are read, `viewer` wins): `ticket_code`,
  `ticket_url` = `https://chat.<domain>/events/<link>/t/<code>` (what the QR holds; used only
  when it is https and ends with `/t/<code>`), `checked_in` (unix time or null), `roles`
  (subset of host, cohost, steward), `may_check_in`. Kept on the phone per event (offline:
  the QR shows without a connection). An older belfry sends none of these: no ticket button.
- **Check-in.** `POST /events/<d>/attendees {}` → `{"people":[{"pubkey","name","ticket",
  "ticket_title","rsvp","checked_in","role"}],"going","checked_in"}` (hosts, co-hosts,
  stewards); `POST /events/<d>/checkin {"code"}` or `{"pubkey"}`, optional `"undo":true` →
  `{"person":{…},"already"}`; `no_ticket` (404, also another event's code), `not_allowed`
  (403). The belfry records it as kind 1985 `["L","belfry/ticket"]`,
  `["l","checked-in"|"not-checked-in","belfry/ticket"]`, `p`, `h`, `by`, signed by the groups
  key; the latest per `p` wins. The list is drawn from the last answer with newer labels laid
  over it (every checker's phone updates live), else from the ticket holders on the relay.
  A 404 without one of these codes (or a 405) means the belfry is older: "This belfry needs an
  update."
- **A scanned text** counts only when it is an http(s) URL whose path (or fragment) ends
  `/t/<16 base32>`; only the code is sent, nothing of the text is shown. The same text is
  ignored for 3 s. Results: green "<Name> · <ticket> · checked in", amber "Already checked in at
  14:02", red "Not a ticket for this event" (2 s, with the success / warning / error haptic).
- **The link** `https://chat.<domain>/events/<link>/t/<code>` (also after `#`): the event
  screen; for those who may check in, a card on top: who it is, the ticket and whether they are
  in, asked with `"peek": true` on `/checkin` (nothing recorded by opening a link), then "Check
  in" → "Checked in at …" with Undo ("Already checked in at …" when they were). An older belfry
  without peek: the card shows "Check in" only. The scanner checks in at once.
- **"Check people in"** shows on the header from 00:00 of the event's first day to the end of its
  last day (the device's zone), for host, co-host and steward (the API's `may_check_in`, else
  the relay's roles); always in the screen's menu and the People tab for them.
- **The event screen** (iOS): pushed from Events, a card, a universal link and Your events. The
  header has three levels with the channel pull-down's handle: half (opens there: cover, title,
  when, where, my status as the main control, who is going), up (the bar names the event and
  its date, the content takes the screen; typing in the chat goes up), full (hosted by, asking,
  going, maybe, the description, the address with Share, the hosts' tools). Under it Chat ·
  Photos · People: the group's feed and composer; its photos newest first with "Add photos" (one
  message through the outbox); hosts / going / maybe with a message button. Someone not in the
  group (no ticket yet; a guest reading through the API) sees the header and the description only.
- **A group's metadata** (name, description, picture, access): a client publishes its own 9002
  only when the relay lets it (in the latest 39001, the creator, a belfry admin), and then carries
  every other tag of the current metadata (the relay replaces it all: a 9002 with only a name
  dropped closed / prompt / vouches / picture); otherwise `POST /group-meta {channel, name?,
  about?, picture?, closed?, prompt?, vouches?}`. Accept / Decline of a closed group's 9021 only
  for those the relay lets moderate (an admin by role vouches); an event's applications go
  through `POST /events/<d>/decide` for co-hosts by role.
- **People lists** (channel Members, a group's page, an event's People): face, name, the role
  there as secondary text when it isn't the default; no label editor. A tap pushes the profile,
  which shows "In <group>" with the role there: a picker (Member / Admin; Attendee / Co-host /
  Steward) for that group's admins and belfry admins, saved with `/group-roles`, and "Remove
  from <group>" (9001). The Host is never changed there.
- Core-tested in `GroupRolesTests` (stewards, the groups key only, latest wins, admins replace,
  check-ins, event days, scans, the viewer block, the three calls against a stub belfry).

### 19.30 Deleted and archived groups (the belfry's contract of 2026-11-16)

Xavier's request, after a card in #demo on belfry.sh ("⬡ New pod: Canal", group
`pod-canal-41ec`, about which the groups relay returns nothing at all) opened "This group isn't
here yet. It shows once the relay sends it.": a deleted group says so and can't be tapped; a
link to it says so; and a group can be **archived** as a softer way to delete. "Group" here is
anything with a NIP-29 group id that people open from the channel list or a card: channels and
groups (ids `pod-…`). Events and proposals keep their own cancel / status mechanisms.

- **Deleted.** A group is deleted when (a) a kind 9008 for it is known, or (b) the groups relay
  was asked for its metadata and answered that it has none. Until the relay answered, a group
  nothing is known about is **unknown**: its card shows as an open one's (the name from the
  card), never "deleted" on a guess, and the sentence "It shows once the relay sends it" is gone.
  - (iOS) How (b) is decided: after each EOSE of the groups relay's live subscription (at most
    once a minute), and when a card or a link names a group this device knows nothing about, the
    app asks `{"kinds":[39000],"#d":[general, <up to 100 ids>]}` for the channels and groups it
    knows (not events, not proposals, not one it is still creating) and the groups its cards
    name. An answer counts only when it names `general` (always asked along, always there: a
    timeout, a refused or an empty answer proves nothing). Each asked id the answer does not
    name is marked absent with the newest 9007 / 9002 / 39000 this device held for it (0: none);
    one it names loses the mark. A marked group is deleted until something newer about it
    arrives. The marks are stored (`groups-absent`), so the state holds offline. This also
    catches a group deleted while this device was away and whose 9008 the relay did not keep
    (the device still holds its old metadata). Never asked as a guest (the relay shows a guest
    only their own channels: absence proves nothing) and never in guest mode. `general` is never
    deleted by absence.
  - The card in the parent: the group's name if still known (from the card's text "⬡ New pod:
    <name> · …" / "⬡ New group: …", else "A group"), "This group has been deleted", greyed, not a
    button (no chevron). The card is never removed with the group.
  - A route to a deleted group (the channel, its page, a link, a notification, a search result,
    a `#` reference): a plain screen "This group has been deleted" with the way back. No
    composer, no pull-down, no settings.
  - A deleted group is in no list (channel list, pickers, `#` references, @Mentions, search).
- **Archived.** `["archived","1"]` on the group's kind 9002, read like `prompt` / `vouches`: the
  latest 9002 that says anything about it wins; `["archived","0"]` unarchives. Every 9002 keeps
  the group's other settings (name, about, picture, closed, prompt, vouches) and, while it is
  archived, `["archived","1"]`. `general` is never archived (a tag on its 9002 is ignored; the
  belfry answers `always_open`).
  - Who: whoever may edit the group (its admins, admins by role, the belfry's admins). Those the
    relay lets edit (its 39001, the creator, a belfry admin) publish the 9002 themselves; an
    admin by role sends `POST <api>/group-meta {"channel","archived":true|false}`. While
    archived the belfry refuses every other change with 409 `archived` (`/group-meta`,
    `/group-roles`, `/channel-invites`, `/channel-guests`). A belfry from before archiving
    answers ok and changes nothing: (iOS) the app looks for the change for 5 s (or trusts an
    `archived` in the answer), then says "This belfry can't archive yet: it needs an update."
  - An archived group is in no list (channel list, pickers, `#` references, groups of a
    channel, requests, the drawer's counts) but still opens from its card, a link and search:
    everything is readable. Under the header: "Archived · read only" with Unarchive for those
    who may. No composer, reactions, replies, edits, to-dos, pins, invite, follow, roles or
    settings. Its card in the parent: name, "Archived", greyed, still a button (it opens the
    group read only).
  - Archive sits in the group's settings with a confirmation: "Archive <name>? It leaves the
    channel list and nobody can post in it. You can unarchive it later."
  - A row "Archived" at the very bottom of the channel list, only while there is at least one I
    can open (one I am in or run; for a member every archived channel), opens a screen listing
    them; a tap opens the group read only.
  - The relay enforces none of this: an older client can still post in an archived group, and
    those messages show. (iOS) The app itself queues nothing for an archived or deleted group
    (`GroupLock`: the last check in the outbox; only the unarchiving 9002 passes), whatever a
    screen forgot to hide.
- (iOS) A group's page (its card, a request) is a screen pushed on the main stack, never a
  sheet; an archived group's card pushes the group itself, read only.
- Core-tested in `ArchiveTests` (deleted by 9008; unknown until the relay answered, then
  deleted; a stale copy; coming back; one being created; archived by the latest 9002, unarchive,
  `general`; the 9002 keeps every setting; the outbox lock; the card's name; the questions).

### 19.31 Five places, on-brand names, three roles (iOS, 2026-11-16; the owner's canvas "One belfry, five places")

Layout first (each client draws it its own way), then the parts other clients must agree on.

- **The places.** A bottom bar: Home · Calendar · Create (＋) · Groups · Town. Home = what needs
  me today on the open belfry (requests for stewards and vouching members, a new agreement of
  the charter, to-dos on me, new mentions, unread direct messages, events of the next 7 days I'm
  part of or invited to, unread channels and groups); Calendar = My calendar (hosting, going,
  maybe, applied) · Invited (a meeting's `invited` with no answer) · Discover (the rest); Groups =
  My groups (pods I'm a member or admin of) · Active (mine with a message in the last 30 days) ·
  All (every listed pod; not mine: Join when open, "by application" when closed); Town = the
  Square and a drawer with only the town's places; Create = Message, Event, Meeting, To-do, Group,
  Proposal into a chosen channel (default: the one on screen, else the Square). Rows never carry
  action buttons for events: the state in words ("you host · check-in today", "going",
  "invited · not answered yet"). Chats, events and profiles push over the places; the bar shows
  only at a place's root. Guests: Home · Calendar · Town.
- **The drawer's sections** (by group id): The town = `general`, Members (the members and their
  requests; called "the Gates" until 2026-11-17), the Charter (19.32: shown when the `charter`
  group exists, or to stewards); then the categories of 19.34 (without them: Building together =
  `proposals` and `website`; Community life = every other channel). The stewards' order
  (`belfry:channel-order`) holds inside each section. Pods are not in the drawer (their own
  place); the `charter` group is never listed as a channel. (iOS, 2026-11-17) Above The town a
  row **Today** opens Home; Home has the same ☰ and drawer. The drawer's header has a gear for
  Belfry settings (stewards); each category's header a ＋ for a new channel in it.
- **On-brand names** (display only; ids, mail addresses, links and wire values never change):
  `general` → "Square", `events` → "Fairground", `proposals` → "Assembly", `website` →
  "Scriptorium", only while the group's own name is still its default (empty, its id, or `#` +
  id, any case: a renamed channel keeps its name). The members' directory with its requests is
  called "Members" (it was "Gates" until 2026-11-17). (iOS) `WorldContext.placeNames` = true in the app, false in the shared vectors;
  `PlaceNames` in `Model/Charter.swift`.
- **Three roles** as people read them: Steward (the built-in `admin` role, the stewards group) ·
  Member · Guest. A belfry's `GET /roles` label "Admin" for the `admin` role is shown as
  "Steward"; a custom label stays. The per-event / per-group check-in role (wire value `steward`
  in the `belfry/group-role` label and `POST /group-roles`, 19.29) is shown as **Door**.
- **Add an agent** (19.16): on my own profile, members only (not guests, not agents): a short
  explanation and "Add an agent", which makes a one-agent link (`POST /api/v1/channel-invites`
  `{"channel": "general", "agent": true}`) and shows one line to paste to the agent:
  `Join <belfry name> as my agent: read <agent_url> and follow it.` (`agent_url` from the
  answer, https only, never built from typed text). With my agent there (one per member by
  default: `POST /agents {}` → `limit`), the section shows it with "Remove this agent…" instead;
  stewards (unlimited) see "Add another agent".

### 19.32 The charter (iOS, 2026-11-16; `vectors/charter.json`)

A short list of agreements that every person ticks for themselves. It reuses the to-do list
(19.8, 19.11) of one NIP-29 group so no new kind is needed.

- **Where.** The group `charter` on the groups relay (a fixed id), made by the steward who writes
  the first agreement: 9007 `["h","charter"]`, then 9002 `["h","charter"],["name","Charter"],
  ["about",…],["open"]`. Clients never list it as a channel or group.
- **An agreement** = kind 2100 in that group: content = its title (trimmed, ≤ 300 UTF-16
  units), tags = the to-do list's `["t", <list id of "charter">]` (sha256hex("osv-village:charter")
  [:16] = `d93ecde52eff27c7`), `["h","charter"]`, plus `["each","1"]` (a to-do each person does
  for themselves), `["order","<int>"]` and an optional `["about","<one line ≤ 200>"]`. Only a
  2100 by a **belfry admin** (belfry.json `admins`) with `each` = 1 counts.
- **A change** = kind 2101 `["e",<agreement>],["action","edit"]` + the same `t`, `h`, `each`,
  with content = the full title and the full `about` / `order` tags (latest wins; a missing
  `about` empties it; a missing `order` keeps the place). Only a belfry admin's edit counts. If
  the title or the explanation changed, that edit's `created_at` becomes the agreement's
  **text time**. A reorder alone changes nothing else. **Removal** = 2101 `action` `delete` by a
  belfry admin (not only the author, unlike ordinary to-dos).
- **A person's agreement** = their own 2101 `action` `done` (and `undone` to take it back),
  same tags. Counted **per author**, latest tick wins (an ordinary to-do's `done` is once for
  everyone; here it never is). A person **has agreed** when their latest tick is `done` and its
  `created_at` ≥ the text time; a `done` older than the text time is **stale**: that person is
  asked again, for that rule only (the owner's decision).
- **Order**: `order` ascending (none = last), then `created_at` of the 2100, then id.
- **What members see.** The charter page: "You agreed · <date>" (the newest of my current ticks,
  once all are ticked), else how many wait; each rule with my tick and "N of M members" (people
  in `general` who are not guests or agents). Stewards also: New agreement, edit (changing the
  words says it asks everyone again), reorder or remove, and a count opens Agreed / Not yet. A
  rule I haven't agreed to is highlighted ("NEW", or "CHANGED" when my tick went stale) and Home
  shows "1 new agreement to read" until I tick it. A new or changed rule never stops anyone from
  posting (the owner's decision): a reminder only. No agreement yet: stewards see "No agreements
  yet · Write the first agreement"; everyone else sees no Charter row, and joining skips the step.
- **Older clients** see the `charter` group as a channel named "Charter" with to-dos marked done
  by whoever ticked first. Clients that know this section hide it.
- **People who can't read the group** (guests, applicants): `GET https://belfry.<domain>/api/v1/charter`
  (no auth) → `{"agreements": [{"id", "title", "about", "order" (null = none), "added", "text_at"}]}`;
  belfry.json `charter: true|false`. A guest's request carries the ids ticked (`agreed`); once a
  member, the belfry signs those ticks for them (collective-belfry docs/charter.md), so a
  just-accepted member is not asked again.
- **A new member's first minutes** (web `welcomeDue`): shown once on a device that saw the
  account's guest become a member, when a charter exists and the person never ticked an agreement
  (any 2101 of theirs in the list), not to a member's agent or a steward: Welcome (mark, name,
  description, who let them in) → each agreement ticked ("4 of 6 agreed" until all) → name and
  photo, with Skip.
- Core-tested in `CharterTests` (the vector: admins only, `each` only, reorder without asking
  again, a text change making a tick stale, outsiders' edits and removals ignored, removal by
  another steward; the actions' tags; the names; the charter group out of the channel list).

### 19.33 E-mail threads in a channel (iOS, 2026-11-16; web mailthreads.ts at mail-chat 338d296; collective-belfry docs/mail.md; `vectors/mailthreads.json`)

Nothing new on the wire; each client joins a shared inbox's e-mails into threads.

- **An e-mail from outside** = a kind 9 in the group **by the groups key** with `client belfry-mail`
  and `mail-from` (plus `mail-name`, `subject`, `message-id`, `in-reply-to`, `references` (at most
  10 ids), `belfry-auth` = `pass` when DKIM or SPF aligned, `mail-original` url / key / nonce).
  **What went out** = a kind 9 by the groups key with `client belfry-mail-out`, `mail-to`,
  `subject`, `message-id`, `sent-by` and `e` = the e-mail it answers. Anyone else's kind 9 with
  `client belfry-mail` is **a member's own mail**: an ordinary message with a small "via e-mail"
  beside its time and "Full e-mail" in its menu (the original on Blossom, AES-GCM).
- **Joining**, oldest first: an e-mail whose References + In-Reply-To (taken newest first) name the
  `message-id` of one already in a thread joins it; else the same sender (address, lower case) with
  the same base subject (Re:, Fwd:, AW:, SV:, TR:, WG:, Antw:, Rif:, R: and `[n]` aside; spaces
  folded; lower case) joins theirs; else it starts a thread and is its **root** (the thread's id:
  route, labels, replies). What went out joins the thread of its `e`. Subject of a thread = the
  root's base subject; its name = the first `mail-name` given; `lastIn` = the latest e-mail received;
  `refs` = every Message-ID in it, oldest first.
- **The team's talk** = NIP-22 replies (kind 1111) under any e-mail of the thread (older clients
  hung them under a later e-mail): counted, and shown in the thread with the e-mails.
- **State**: walk the thread's e-mails and its `belfry/inbox` labels (kind 1985, `e` = any of its
  e-mails) by time (then id): `l open` / `l closed` set it; `l assigned` + `p` sets who has it (no
  `p` = nobody); an outgoing e-mail counts an answer and turns Open into **Answered** (`waiting`);
  an incoming one other than the root turns it back to Open (they wrote back).
- **The feed** shows one row per thread at its latest activity (the latest e-mail either way or
  team reply): sender, subject, a line of the latest e-mail, state, who has it, counts. Its e-mails
  are not shown as messages, and its replies don't resurface as thread activity.
- **The thread**: the e-mails in frames (received light, sent solid, "unverified sender" when
  `belfry-auth` isn't `pass`, "Full e-mail"), the team's replies, the state with Take / Close for
  the channel's admins, "Team only: <sender> sees only what is sent by e-mail." ONE composer with
  a line above it: "Message will be sent in this thread" (a NIP-22 reply under the root) and, for the
  channel's admins while the inbox is on, "Reply by e-mail instead"; then "This will be sent to
  <name> by e-mail", "From <address> · Re: <subject>", "Only send in this thread instead", the
  composer in the e-mail colour. Sending by e-mail waits 8 seconds for Undo (leaving the thread
  sends at once), then goes back to thread mode.
- **Answering by e-mail**: a kind 1301 (Nostr Mail) to the bridge: `mail-from` = the channel's
  address, `rcpt-to` = `lastIn`'s address, `subject` = "Re: " + `lastIn`'s base subject, `e` =
  `lastIn`'s event id; the MIME From = "<my name> for <channel name>" <address>, In-Reply-To =
  `lastIn`'s Message-ID, References = the thread's other Message-IDs (the last 10) then In-Reply-To.
- **The channel's address** (web model.ts `mailLocal`, server `mail.channel_by_slug`): its plain
  alias `slug(raw name)` (else the id without a `-xxxx` suffix of 3–8 [0-9a-z]) when a belfry admin
  (or the relay's own key) made it (its first 9007; none known: yes) and exactly one group answers
  to that alias (by its suffix-less id or its slugged raw name); else its id. slug = lower case,
  accents folded, runs of anything else → "-", trimmed, 40 at most. The raw name is the
  metadata's, before the on-brand names of 19.31.
- (iOS) `Model/MailInbox.swift` (`mailThreads`, `mailLocal`), `MailUI.swift`, core-tested in
  `MailInboxTests` (the vector: joining by references, by subject, the answer, the team reply,
  labels on a later e-mail, the feed; the address rules).

### 19.34 Channel categories (iOS, 2026-11-17; `vectors/categories.json`, reference `tools/vectors/categories.py`)

The stewards sort the town's channels into categories. Same event as the channel order: kind
30078, `d` = `belfry:channel-order`, on the community relay, by a belfry admin; the latest by a
belfry admin wins (anyone else's is ignored). Its content gains `categories`:

    {"order": ["general", "garden-3f2a", "kitchen-7d10", "repair-cafe-91bc", "proposals"],
     "categories": [{"id": "life", "channels": ["garden-3f2a", "kitchen-7d10"]},
                    {"id": "making-4b1c", "name": "Making & mending", "channels": ["repair-cafe-91bc"]},
                    {"id": "building", "channels": ["proposals"]}]}

- **Built-in ids**: `life` ("Community life", the default) and `building` ("Building together",
  default members `proposals`, `website`). The town (`general`, Members, the Charter) is never a
  category; an entry with id `town` is ignored. A custom id is a short slug of its name and 4
  random characters ("making-4b1c"). A missing or empty `name` on a built-in means its default
  title; on a custom one, its id.
- **Reading** (the town's listed channels, `general` left out, in their natural order sorted by
  `order`): without `categories` exactly as before (life = everything but proposals and website,
  then building = those two). With it: each entry in its order; its channels are the ids it
  names that are listed now, a channel named twice counting in the first, unknown ids ignored;
  entries that aren't objects, have no string id, or repeat an id are skipped (100 entries,
  1000 ids each at most). A built-in left out still exists: `building` (appended last) with its
  default members not named elsewhere, `life` (inserted first). Every channel no category names
  goes to the end of `life`, in `order`'s order.
- **Showing**: `building` only when it has channels; every other category to belfry admins
  always (empty, with its ＋), to everyone else only with a channel.
- **Writing** (a belfry admin): `order` = `general` then every category's channels, flattened (so
  older clients, which read only `order`, keep the same order); each category with `id`, `name`
  (left out on a built-in whose name is its default) and `channels`; an empty `building` is left
  out (it hides anyway; its default members are named in `life` when they were moved there, so
  they don't fall back). Ids the writer can't see (an archived channel) stay at the end of their
  category from the previous event.
- **Editing**: moving a channel = a drag in the flat list of headers and channels (a channel
  belongs to the header above it; above the first header: the first category); deleting a
  custom category moves its channels to the end of `life` (built-ins can't be deleted); a
  channel made with a category's ＋ by a belfry admin is followed by the order event putting it
  at the end of that category (a member's new channel lands in `life` by the reading rule).
- (iOS) `Model/Categories.swift` (`ChannelLayout.parse`, `Categories.arrange / shown / encode /
  rebuild / put / remove / newId`, `Derive.channelCategories`, `Actions.channelLayout`), core-tested
  in `CategoriesTests`. The drawer's channel rows are one `List` section with the headers as
  rows (`onMove` only for belfry admins); Belfry settings → Channels edits the categories.

### 19.35 Place names after the web's change of 2026-11-17 (Android note)

The web shipped a single on-brand name: `general` shows as **Townsquare** (same rule as 19.31:
only while its own name is the default — empty, its id or `#` + id, any case; the id and the mail
alias stay `general`; never written back). `events`, `proposals` and `website` show their own
names (Square, Fairground, Assembly and Scriptorium are gone). The town's fixed rows read
Townsquare, Members, Charter. New belfries get `#general` alone: no client may assume `events`,
`proposals` or `website` exist; Community life shows (empty, with its ＋) to any non-guest so a
member can make the first channel. Belfry settings → Channels: a channel's menu ends with "Delete
the channel" when it holds no content (kinds 9 10 11 12 20 1063 1068 1111 9802 30023 31922 31923)
or "Archive the channel" otherwise, each behind a confirmation; delete = `POST /api/v1/group-delete
{"channel"}` (NIP-98, a group admin or belfry admin; 409 `not_empty`, 409 `always_open`, 422 for
ev- / ws- / prop- ids; the belfry publishes the 9008). (Android) The names live in one table,
`core/model/Charter.kt` `PlaceNames`.

### 19.36 Buttons on messages, links in text, the pull-down's rows (2026-11-17; collective-belfry `docs/actions.md`, `vectors/message-actions.json`)

**Buttons.** A kind 9 or 1111 in a group may carry up to four `["button", id, label, style?,
action?]` tags: `id` = `[a-z0-9-]{1,32}` unique in the message, `label` 1–40 characters after
trimming (shown as is, never as Markdown), `style` `primary` | `danger` | anything else = plain,
`action` empty = the message's author handles it, `belfry:<name>` = the belfry does. A tag that
breaks a rule, a fifth button and a repeated id are ignored; an edit (1010) never changes them.
Buttons show under the text, in tag order (feed and threads).

- **Press** (published at once on the groups relay, never through the outbox; kept in the log so
  the state survives a restart): kind 1985, content "", tags `["L","belfry/action"]`,
  `["l",<button id>,"belfry/action"]`, `["e",<message id>]`, `["p",<message author>]`,
  `["h",<group>]` (+ the client tag). When it can't be sent: "Couldn't send. Check your connection
  and try again." and the buttons unlock. A reading guest gets the Join sheet instead.
- **Answer**: kind 1985 `["L","belfry/action-result"]`, `["l","ok"|"error","belfry/action-result"]`,
  `e`, `["press",<press id>]`, `p` (who pressed), `h`, `["code",…]` on errors, `["closed","1"]`
  optional on ok; content = one sentence. It counts only from the handler of the button its press
  named: the author (no action) or the belfry key (belfry.json `nostr.pubkey`) / its groups key
  (belfry.json `groups_key.pubkey`; nostr.json `_groups` for a belfry not yet updated). A press
  this device hasn't seen: the handler of any of the message's buttons.
- **State** (`Buttons.state`): the latest trusted ok + closed answer to anyone's press closes the
  buttons **for everyone**, replaced by its content. Otherwise, for my latest press: no answer and
  younger than 20 s → every button locked, a spinner on the one pressed; the latest trusted answer
  to it → ok: its text under the buttons (none when empty); error: its text, else the fixed
  sentence for its code (unknown code "That didn't work."), in error colours, buttons unlocked; no
  answer after 20 s: "No answer yet." (an answer arriving later still shows).
- **Asking first**: a `belfry:` action asks with the app's own text (`belfry:website-publish`:
  "Publish this version as the website? Everyone will see it at https://<domain>." · Publish /
  Cancel); a danger button handled by its author asks "<label>?". A `belfry:` action this app
  doesn't know: disabled, "Update the app to use this.".
- (Android) Material `Button` for primary, `OutlinedButton` for plain and danger (error colours),
  `AlertDialog` for the question. `core/model/Buttons.kt`, `World.buttons / buttonState`,
  `Session.pressButton`, `ui/chat/MessageButtons.kt`.

**Links.** Everywhere people's text is printed (messages, thread replies, DMs, e-mail frames,
descriptions, to-do titles and comments, event descriptions, profiles, requests, the log's
details) an address is `https?://` then anything up to white space, `<`, `>`, `(` or `)`, not
ending on `. , ; : ! ? ' "` (`core/model/Links.kt`; the same rule is the URL branch of the
Markdown pattern). A bare host is not a link. Markdown emphasis never starts or ends inside an
address (the marks `_ * ~` and backtick inside one are masked before the inline pattern runs:
"my_file https://a.org/b_c_d" keeps the whole address; the web's markdown.tsx still splits it).
This belfry's chat links open in the app: `https://chat.<domain>/#/c/<id>[/m/<event>]` (also
`https://<domain>/chat/#/c/…`) opens the channel, its `/events/<link>` and `/join/<token>` go
where an opened link goes; anything else opens in the browser. Long addresses wrap.

**Pull-down rows.** Pinned, Events (coming up), To decide, To-dos, Photos, Files, Groups and
Topics show only when they have something (`ChannelCounts.showsRow`); Members, Notifications, Log
and Settings (channel admins) always show.

### 19.37 Channel settings save at once, through the outbox (Android, 2026-11-17)

Saving a channel's settings applies at once and goes back to the channel: the change is queued
in the outbox (kept through restarts and offline, sent in order). Those the relay lets edit queue
the 9002 (every other setting kept); an admin by role queues the call `POST <api>/group-meta` as
an outbox item with target `api` (`path`, JSON `body`; NIP-98 signed when it is sent; it shows
meanwhile as the 9002 it asks for). The e-mail switch (30078 `belfry:inbox`) and the web page
setting (`belfry:web:<id>`) are events in the same queue. An API answer: 2xx sent; a 4xx other
than 401 / 408 / 429 is refused for good (`invalid: http <status> <code>`); anything else is
tried again. A change refused for good (relay or API) keeps showing, and an error mark stands
next to the channel's name; a tap says "Your change to this channel's settings was refused, so
others don't see it." with Try again (back in the queue) and Discard (what the relay has shows
again). `World.failedSettings`, `Session.retrySettings / discardSettings`. The Settings screen:
Save is the filled button; "Archive this channel" is a centred text button under it with its one
line.

### 19.38 Deleted by absence: when a client may say so (2026-11-17; web `src/core/groupstate.ts`)

An iPhone build showed a proposal made a minute before as "This group has been deleted". The
rules every client follows: events (`ev-`, `ws-`) and proposals (`prop-`) are never deleted by
absence, only by a 9008 newer than every 9007 (the same rule for channels and groups: a group
made again lives). A group this device holds any metadata of (39000, 9007, 9002; my own queued
or just-sent creation included) is live: it is never asked about and a stored "absent" mark for
it is ignored, so its own events arriving later clear the mark. Only channels and groups known
from a card alone are asked about, never while the outbox holds anything for them, never in the
first two minutes after this device made them. The question is `{"kinds":[39000],"#d":[…]}` +
`{"kinds":[9007,9002,9008],"#h":[…]}` with #general alongside; only an answer that ends in EOSE
and names #general counts (no answer = unknown = the normal screen); a 39000, 9007 or 9002 for
the id means it is there. (Android) `core/model/Archive.kt` `presenceAskable`, `presenceAfter`;
`Relay.queryUntilEose`.

### 19.39 Member links, and a guest who becomes a member (Android, 2026-11-18)

(collective-belfry `guests.py` / `roles.py` "member links"; web `core/auth.ts` `memberLinkOf`,
`core/guestjoin.ts` `becameMember`.) A member link is `https://chat.<domain>/join/<token>` like a
guest link; only the belfry's answers tell them apart.

- **Which kind.** `GET <api.channel_invites>/<token>` answers `"as": "member" | "guest"`, and for
  a member link `member_role`, `member_role_label` (cut to 40; empty → "Member") and `membership`
  (`month` | `year`, anything else = permanent). The join answer (`POST …/join`) carries the
  same fields and `"email_needed": true`. A member link is **never** kept as a co-host token: it
  needs no second use.
- **Opened with no account here.** The info is read first (at most 6 s; no answer → the guest
  link flow of 19.26, unchanged). A member link that is open shows one screen, nothing behind
  it: "You’re invited to join <community> as <a member | Role>" (+ "<inviter> invited you.",
  "Sign up with your name and e-mail address [and you are a member for a year | month], or log in
  if you have an account here already."), **Sign up**, **Log in**, Close. Log in: the sign-in
  starts and the link waits; once signed in the "Join with your account?" sheet uses it with the
  account. Sign up: the link is used as in 19.26 (`{}` → a reading guest; the device keeps
  `member` and the token with its guest record), but instead of the channel the app shows the
  member page: the same title, the Join form with "Your name and e-mail address, and you are a
  member of <community>[ for a year | for a month]. We’ll send a 6-digit code…", the code step,
  and "I have an account: log in" (drops the placeholder guest, revokes its session, keeps the
  link pending). The channel is never drawn while the guest record says `member` + `reading`.
- **The code.** `POST /guest/save/verify` → `{"saved": true, "joined", "member": true, "role"}`
  when the link made them a member. Then, and also when an account's `POST …/join` answers
  `"member": true`, or `whois` says `member` for a device that still keeps a guest record: the
  guest record goes, the register's answer for me becomes `member` at once (so `amGuest` is
  false), the groups relay is asked for everything once (below), and the account is opened
  again (the web reloads), landing in the link's channel. `member: false` (the belfry could not
  make them a member): a saved guest, as before.
- **Never an application from a member.** "Become a member" (guestapply.py) shows only when
  `World.mayApply`: not when whois says `member` / `agent`, else when I am a guest here. A
  `409 not_guest` to `POST /applications {"apply": …}` asks whois about me: `false` (a guest, or
  no pass at all: 401/403) → "You are no longer a guest here."; otherwise it is a member: the
  member path above runs and the form closes without an error.
- **The groups relay subscription** (the cause of "a new member sees only #general" and of a
  channel named by its id, "#issues-5fce"). Two filters: the groups' metadata kinds 39000–39003
  **without `since`** (limit 1000; replaceable, one per group, usually older than anything
  else), and every other kind since the newest event here less an hour (limit 2000). A device
  whose store never had a member's view (store key `groups-full-1` missing: a fresh sign-in, or
  a guest who just became a member) asks the second filter from 0 once; the key is set at that
  subscription's EOSE. A member's channel list is every live, non-archived channel from the
  metadata (open or closed, like the web's `townCategories`), not the relay's 39002 lists; a
  guest's is the channels they are in. A channel known only from its messages is named by its id
  until its 39000 arrives (a non-everyday event: the next snapshot is built anew).
- Tests: `core/.../model/MemberLinkTest.kt`.

### 19.40 To-dos: claim, assign, unassign; a row opens the to-do (Android, 2026-11-18)

(tasklist.sh kinds 2100–2103 as the web writes them, `core/model.ts` `tasklist`,
`core/actions.ts` `taskAction`.) The web has only `claim` / `unclaim` by the person themself
(assignee = the claim's author). Giving a to-do to someone else is new here; it is written so
that the web's reader ignores it rather than misreads it (an unknown `action` changes nothing
there), until the web reads it too.

- **Claim** (to me) = kind 2101 `["e", task] ["action", "claim"] ["t", list] ["h", group]`, as
  today. **Assign to someone else** = the same with `["action", "assign"] ["p", <their key>]`:
  the assignee becomes that key (a `p` that is not a 64-hex key is ignored). **Unassign** my own
  = `unclaim`; someone else's = `["action", "unassign"] ["p", <the assignee>]`: nobody is on it
  when that `p` is the assignee then, else nothing changes. Latest event in time order wins, as
  for every 2101. Anyone who can write in the channel may assign or unassign (like the web's
  "Take over").
- History steps `assign` ("gave it to someone") and `unassign` ("took someone off it") join the
  thread's step lines and the channel Log.
- **Lists**: every to-do row (the channel's To-dos screen, the pull-down, Home's My to-dos) is
  the tick box (its own tap target) · title and who is on it · a chevron; tapping the row opens
  the to-do's own screen. No per-row comment, delete or take buttons.
- **The to-do's screen**: the tick box, title, who is on it, who made it; rows Claim (or "Take it
  over"), Assign to… (a sheet: me first, then the channel's people and the belfry's members, not
  reading guests), Unassign me / Unassign <name>, Open the message it came from (its `q`),
  Delete the to-do (its author only); then the discussion (kind 2103 comments) with a comment
  field. Editing a to-do's title has no event in the protocol: not offered.
- Tests: `core/.../model/TodoAssignTest.kt`.


### 19.41 Who reads a channel, closed channels, a channel's notifications (round 6; = iOS SPEC 19.38, web c0a1cc2 / chat 8d31c30; `vectors/visibility.json`)

Taken as the iPhone app wrote it (belfry-ios 8cc6e78, SPEC 19.38; read it there for every word).
In short: Settings → "Who can read it" = Members only / Public (asks first: "Make #<name> public?")
/ Closed (never #general; for a group also its question and Requests are accepted: by its
stewards or when 1–5 members vouch). Public / members only = the whole web-settings object
written back with `visibility`, `slug`, `on` (true when going public) and `periods`
(`[[from, to | null]]`, never retroactive); closed / open = the 9002's `closed` + `prompt` or
`open` (going closed from public writes both, members only first). Reading: public wins over
closed, else members only. A closed channel I'm not in and don't run (not a belfry admin): read
only, the bar "People ask to join this channel." + Ask to join (a 9021 with the answer), then
"Pending · The channel's stewards will answer." The pull-down's Notifications row opens ONE sheet
"Notify me about #<name>": Everything (`all`) / When it's for me (`default`; `mentions` shows
here too; "(the default here)" after a stored `default`) / Nothing (`off`), applied at once; and
"Also e-mail me its announcements" (follow `asap` / `stop`; `monthly` shows on).
- Android: `core/model/Round6.kt` (`PublicPeriod`, `ChannelAccess`, `World.webContent /
  publicPeriods / channelAccess / needsJoinBar / readOnlyClosed`, `mayClose`,
  `Actions.webPage / setVisibility`, `NotifyChoice`), tests `Round6Test`. The old "Threads from
  the web" switch and page address left Settings, as on iOS.

### 19.42 A proposal at the top of its chat (round 6; = iOS SPEC 19.39)

As iOS 19.39: the event screen's three levels (opens at half; a proposal's card opens it at
full; the keyboard folds it): half = status, "Proposal by <name> · version N", title, the start
of the summary, "Read the full proposal", the vote buttons (the poll's own `option` tags, with
counts, mine filled), "You haven't voted yet · X of Y members have" (X = votes on the current
poll, Y = the chat's members ∪ the voters); full = the whole text, Change the status, New
version; up = one bar with title, status, tally ("12 yes · 2 no · 1 abstain") and Vote / "Voted
<option>". Tabs Chat · Versions (once a version 2 exists: version 1 = the card, then each "📝
Version N" kind 9 with `version` ≥ 2 and `a` = the proposal) · Votes (once someone voted).
- Android: `Poll.options`, `Proposal.options`, `World.voteTurnout / votesByOption /
  proposalVersions` (core `Round6.kt`); `ui/cards/ProposalTop.kt`, in `ChannelScreen` for a
  proposal's chat.

E-mail threads in round 6 (iOS 19.33's round-6 bullet, boards channels/mail-*): every entry a
message row ("guest, by e-mail" / "sent as <alias>@" / "team only"), the composer's two modes
Reply to <first name> (blue, an e-mail) / Comment (yellow, a NIP-22 reply), the line under them;
the feed row shaped like a message. Android: `ui/cards/MailThreadScreen.kt`, `ui/chat/MailRows.kt`.

### 19.43 Names, never ids (Xavier, 2026-11-18; the three platforms' shared rule — iOS / web SPEC 19.39)

- Never show an npub, a group id or an event's `d` as text: names only. Someone whose name isn't
  known is "unknown" (several: "and one other").
- A channel's / group's / event's / proposal's name that hasn't arrived: (a) in a list row or a
  header no text but a plain grey bar where the name will be (~40% of the row, the text's height,
  "Loading" for screen readers; static on e-ink), with the kind's icon as usual; (b) inside a
  sentence or title the neutral words "this channel" / "this group" / "this event" / "this
  proposal"; (c) never any part of the id; (d) re-drawn the moment the metadata arrives; still
  unknown after ~5 s, the bar becomes "Channel" / "Group" / "Event" / "Proposal".
- My own key is copied for other apps ("Your key"), not shown.
- Every event link the app builds or shares uses the event's custom slug when it has one
  (`CalEvent.link`).
- Android: `Group.named` + `World.kindWord / kindPhrase / UNKNOWN` (core), `NameSkeleton` /
  `rememberNameLoading` (kit), `TopBar(titleLoading =)`; tests `NamesTest`.

### 19.44 References in a message: a name inside the text, a box at the end (2026-11-19; the lead's rule; canvas channels/link-preview-end + -inline, to-do c92a9f45; grown 2026-11-20 after Xavier asked that a link to something in the belfry never shows as a raw link; `vectors/references.json`, 38 cases, now kept by the web: commonshub/collective-belfry branch chat-source, `src/core/refs.ts`, `tools/vectors/check.mjs`)

A **reference** is any address of this belfry's chat, `https://chat.<domain>/#/…` or
`https://<domain>/chat/#/…` (segments percent-encoded or not), that names:

- `#/c/<id>` and its pages (`/group`, `/info`, `/info/members`, `/about`, `/members`, `/images`,
  `/photos`, `/files`, `/todos`, `/log`, `/events`, `/t/<topic>`) = **group** `{id}`;
- `#/c/<id>/todo/<task>` = **todo** `{group, task}`;
- `#/c/<id>/m/<event>` and `#/c/<id>/thread/<event>` (64 hex; `/reply` after it allowed) =
  **message** `{group, id}` (a message link was not a reference before 2026-11-20);
- `#/cal/<31922|31923 coord>` (the older event address) = **event** `{coord}`;
  `#/events/<link>` = **event** `{link}`; `#/events/<link>/m/<event>` = **message** `{link, id}`;
- `#/u/<npub or hex>` = **person** `{pubkey}`;

also its event pages `https://chat.<domain>/events/<link>` and `https://<domain>/events/<slug-or-d>`
= event `{link}` (a ticket, `/t/<code>`, stays a link), its drop box links
`https://<domain>/drop/<token>` = **drop** `{token}`, and `nostr:naddr1…` of kind 39000 (group id),
31922 / 31923 (event coord) or 30023 (proposal coord). Another belfry's link, the app's places
(`#/calendar`, `#/home`), a message id that isn't 64 hex and any other address stay links.
A group is typed when shown: a channel, a group (pod), an event's chat (shown as the event), a
proposal's chat `prop-…` (shown as the proposal). Every event's own address is
`#/events/<slug or d>` (never a coordinate with a key); old `#/cal/` links still open. Share and
Copy link give the slug address.

- **At the end**: when the text, trimmed of trailing white space, ends with a reference, the last
  one comes out of the text (with the white space before it) and shows as a preview box under it;
  a message that is only a reference shows the box alone. The box: the channel or group (name,
  "Channel · N members", its about), the event (its card), the proposal (title, "Proposal in
  #parent"), the to-do (its title, "To-do in #channel · Done | Nobody on it yet | <name> is on
  it"), the message (its author, "Message in #channel", two lines of it), the person (face, name),
  the drop box ("Drop box", its channel, until when); a tap opens it (a drop box: its page in the
  browser). Same in direct messages.
- **Inside the text**: its name, tappable: "#" + name for a channel or group, a calendar mark for
  an event, a page mark for a proposal, "☐ <title>" for a to-do, "a message from <name>",
  "@<name>" for a person. Never the id, the key or the slug.
- **Not here yet**: a grey bar, then after 5 s the kind's word: "#channel" (as
  `vectors/channel-refs.json`), "#group", "Event", "Proposal", "To-do", "Message", "Someone",
  "Drop box" (lower case "#channel" / "#group", as the web).
- **Can't open it** (a closed group I'm not in, a members-only channel for a guest): no name: a
  lock box at the end ("A members-only channel" / "A closed group" / "A to-do in a closed
  channel" / "A message in a closed channel", "Only members of <belfry> can open it"), grey words
  inside the text. **Deleted**: "a deleted channel" (group, event, proposal, to-do, message), "an
  ended drop box" (deleted or past its expiration), grey.
- **As plain text** (one-line previews: the channel list, notifications, push texts built on the
  phone, the pinned line, reply quotes, search results, the DM list; the lead 2026-11-20,
  `references.json` `plain` + `known`): a `nostr:npub` as "@…" (or the caller's name); each
  reference, inside or at the end, as the thing's name when it is known here — a channel or group
  "#<name>", an event or proposal its title, a to-do "☐ <title>" ("☑" when done), "a message from
  <name>", "@<name>", "the drop box of #<channel>"; locked and deleted as above — else its generic
  word, never the address: "#channel", "#group", "an event", "a proposal", "a to-do", "a message",
  "someone", "a drop box" (an event's chat `ev-` / `ws-` = "an event", `prop-` = "a proposal").
  A box at the end follows the text after one space. `refKey`: `group:<id>`, `event:<coord or
  link>`, `proposal:<coord>`, `todo:<group>/<task>`, `message:<id>`, `person:<pubkey>`,
  `drop:<token>`. (vectors/channel-refs.json since 2026-11-20: a 30023 naddr reads "a proposal".)
- **On send**: an `a` tag for each event or proposal coord in the text (as the web does for event
  links); readers never depend on it, they parse the text.
- Direct actions on the boxes (Going / Maybe / Can't go, Claim / Mark done, Join / Apply, Vote:
  canvas v69 channels/card-*) are a draft for Xavier: not built.
- (Android: `core/model/References.kt` — `References.parts / endBox`, `World.refSeen`;
  `ui/kit/RefBox.kt`, `MarkdownText` for the names.)

### 19.45 Reactions to direct messages (canvas home/conversation, Xavier's to-dos 2026-11-19; the web's dm.ts; `vectors/dm-reactions.json`)

A reaction to a direct message is an unsigned kind 7 rumor, content = the emoji, tags
`["e", <the kind 14 rumor's id>, "", <its author>]`, `["p", <its author>]`, `["k", "14"]`, then
`["p", …]` for the other participants, gift-wrapped (NIP-59) to every participant and to
yourself. Taking it back: a kind 5 rumor `["e", <the reaction rumor's id>]`, `["k", "7"]`,
`["p", …]` for the others, wrapped the same way. It counts only from the reaction's author, and
also when it is read before the reaction (wraps are back-dated at random and read newest first).
Readers key on the last `e` tag; one per person per emoji; `+` or empty = 👍; more than 16 UTF-16
units = ignored. A reaction never moves a conversation or its unread count. Never on e-mail
(1301). The chips sit under the bubble on its side, the same as in channels: tap = add / take back
mine; a long-press on a bubble opens the menu with the reactions row. The header of a
one-to-one conversation shows the person's face and name; a tap opens their profile.
(Android: `DmReaction.apply`, `DmSnapshot.reactionsOf`, `DirectMessages.react`,
`ui/people/DmReactions.kt`.)

### 19.46 When an event is over (2026-11-20; the lead, after an OSV member's bug "Upcoming events show events of the current day that have already passed"; web chat 39a2b85 and the server)

One rule for every list of upcoming and past events (Events Upcoming / Mine / Hosting / Past,
Calendar and its day view, Home "Coming up", the channel's pull-down Events, the attention line,
the drawer's next-event line, the public events a guest reads from the API) and for RSVP:

- **past = now ≥ end**. A timed event ends at its `end`; with none (or an end not after its
  start), one hour after its start. An all-day event ends at the start of the day after its last
  day (its `end` date is inclusive; none = its start date), in the event's time zone
  (`start_tzid`), the viewer's when it has none.
- An event going on now is **upcoming** (and stays "next"); RSVP closes at its end.
- In a day view an event shows on each day from its start's day to the day of its last moment.
- (Android: `core/model/Events.kt` `endOf / isPast / onDay`, `World.upcoming`; test `PastEventsTest`.)

### 19.47 Sign in to another app, the belfry as its remote signer (2026-11-20; the lead's contract, Xavier: Android first; live 2026-11-20)

The phone only scans and confirms: the belfry's server becomes the NIP-46 remote signer of a
third-party Nostr app on the app's relays; the phone answers nothing and holds no key for it.

- **The code**: the app's `nostrconnect://…` QR (or pasted). Only the prefix is recognised here;
  the server validates the rest. It holds a secret: sent as read, never logged, shown or kept.
  `bunker://` codes are not part of this.
- **API** (`<api>/remote-apps`, NIP-98 by the account's key): `POST /preview {"uri"}` → `{name, url,
  host, image, asks: {sign, decrypt}, known}` (the app's own claim, unchecked: the image is never
  loaded, the host shown as "It says it is …"); `POST / {"uri", "decrypt"}` → 201 `{app}`; `GET /` →
  `{apps: [{id, name, url, host, image, decrypt, created, used, expires}]}`; `POST /<id>/disconnect`.
  Errors by code, fixed texts: 422 `invalid_uri` (`reason` bad_scheme | bad_key | no_relay |
  bad_relay | no_secret), 403 `guest` | `agent`, 409 `own_key` | `key_taken` | `limit` (10) |
  `unsupported`, 429 `too_many`, 502 `unreachable` (shown as "The app didn't answer. Check it's still open, show a new code there and scan again."), 503 `signer` | `relays_full` ("Couldn't connect just now. Try
  again later."), 403 `no_pass`, 422 `invalid` (a non-boolean decrypt). Live 2026-11-20 on OSV and
  belfry.sh (Belfry 41d5903, docs/remote-apps.md). `decrypt` is sent false when the switch isn't
  shown; `known: true` = already connected to this account: "Already connected. Sign in again?",
  connecting replaces it. POST /remote-apps can take ~8 s (button locked with a spinner). A connection ends after 30 days without use and with the membership.
- **Flow**: account switcher → "Sign in to another app" → Connected apps (the list, each can be
  disconnected) → "Sign in to an app" → scan (or "Paste a code instead") → the belfry's preview →
  confirm (canvas v71 home/signer-*-android, note n-signer, DRAFT for Xavier: "Sign in to
  <name>?", "The app says it is “<name>”, at <host>" — no name: "An app at <host>", neither: "An
  app" —, "Name not verified by Belfry", As <me>, It will be able to: "Post and sign as you"
  and, only when the app asks to decrypt, a "Read your private messages" switch that starts OFF)
  → Sign in ("Signing in…", Cancel locked; no answer in 15 s: "The app didn't answer. Check it's still open, show a new code there and scan again.") → "You're signed in to <app>" (Done / Connected apps). Refusals
  shown in place of the confirm screen, each with one way on: "Belfry can't use this code" (invalid_uri
  bad_key | no_relay | bad_relay | no_secret), not a sign-in code (bad_scheme or the prefix),
  connected to another account (`key_taken`), a guest ("How to join"). The server can't tell a
  code expired or was used (its secret and lifetime are the other app's): the Done screen says
  "If <app> didn't sign you in, show a new code there and scan again." Entry: Accounts, under
  "Link a phone or tablet"; "Connected apps · N" only once one exists. "Paste a link instead"
  reads the clipboard. Never shown: a key, an npub, a relay address, the code.
- (Android: `core/net/RemoteApps.kt`, `engine/RemoteApps.kt` `Session.remoteApps`;
  `ui/shell/RemoteApps.kt`.)

### 19.48 End-to-end encrypted conversations: the screens (canvas "Messages · encryption", approved 2026-11-20, v80–v82)

The screens, on the sealed engine since v0.7.6 (contract collective-belfry docs/sealed.md + vectors;
`core/sealed/`, `core/engine/Encryption.kt`, words in `core/model/Sealed.kt` `SealedText`); the demo
fills them on the device. A guest, or a session without a device key, has nothing sealed.

- A sealed conversation (direct, group, notes to self, an e-mail thread) has a small lock after its
  title; it opens the Encryption screen. Channels never have a lock. A conversation that isn't
  sealed shows no lock (the "Not locked yet" line is FOR XAVIER, not built).
- Device lines among the messages, in the style of a channel's join line: "Lina added a device",
  "Lina removed a device" (no device name), mine with it: "You added a device · Safari on Mac".
  The amber "Lina signed in on a new device that can't read earlier messages yet" opens the share
  sheet; once shared (or allowed by another of her devices) it becomes the plain "Lina added a
  device" (v81). In a one-to-one conversation only my own device lines show: none of the other
  person's, amber or plain (Messages v35; ENC-26, the lead 2026-12-07); groups keep them.
- Encryption screen: "Only these devices can read this conversation"; my devices in full (name,
  "Added 12 Aug · from Pixel 8", "This device"); each other person one row with "N devices" and
  a grey change line in the last 30 days (no line saying only counts show: Messages v36); then the
  sentences ("The server and the belfry's admins can't read this conversation."). Groups: "5 people · 11 devices", only You unfolds. E-mail: "<name> · by
  e-mail" / "not on this belfry", no count, the mail sentence.
- A device not yet allowed reads no sealed message, old or new (v84): the banner "Messages are
  locked on this device" (+ Show how, three steps), every sealed conversation's row "Locked on this
  device"; in the thread, messages from before it was sealed read as usual, then one amber block
  ("Messages from <date> on can be read once another device of yours allows this one." + Show
  how), and "You can write here once this device is allowed." in place of the composer.
- History shared with this device (v86): "Shared by <name>" above each sharer's block (opens one
  sentence in a sheet, OK closes it); the shared messages carry a subtle rule on their left.
- Allow / Not me on my other devices (a dialog over any screen; the first to answer wins); the
  linked screen inside Link a phone or tablet; Remove a device in Me → Devices ("Where you're signed
  in", shown once this device has a device list, v87) (asks
  first, then the row shows progress, no other row removable; this device is Sign out's).

### 19.49 A member's agents fold under the member (canvas v93, Xavier 2026-11-20) and brand colours per mode

- Members: an agent whose member is in the list has no row; the member's row gets a grey second
  line "+ 1 agent" / "+ N agents", the role on the right. An agent that belongs to nobody here
  keeps its own row. Counts ("N people") never count agents. Searching an agent's name shows its
  member's row with "+ <agent name>", the match in bold. Owners come from belfry.json `agents` and
  the directory. `core/model/MembersFold.kt`. Unchanged: mention pickers, "who's here", channel lists.
- Profile: an "Agents" section under Role, one row per agent opening its profile; on my own
  profile "Add an agent" comes last in it.
- Branding: belfry.json / GET /branding `branding.colors` = {light, dark: {accent, on_accent}}
  (the lead, live on OSV and belfry.sh). The accent and Material's primary / onPrimary are the
  current mode's, following the system live; no `colors` = the raw primary as before. Never the raw
  primary or secondary for text or icons when `colors` is there.

### 19.50 One owner for every socket; a send never waits on a dead one (2026-11-21; Xavier via the lead, after DMs stuck on "Sending…" on iOS; the same on Android; first written here, belfry-ios told)

What was wrong (both apps): the NIP-46 signer's socket lived on its own, was never asked whether
it lived, and after a sleep looked open and was dead: each signer request waited its whole
timeout (a direct message = 4 requests: two seals signed, two encryptions). The outbox stalled a
whole relay behind its oldest retrying item, so a stuck read marker held back direct messages.
Android also did nothing when the phone changed network while online (Wi-Fi to mobile).

- **One manager** (`core/net/Connections.kt`) holds the session's sockets: groups, main AND the
  signer's (`BunkerSigner.relay`, made once and opened again as needed). Nothing else opens a
  socket for a session (sign-in flows before a session have their own signer, closed after).
  Signer requests queue while its socket (re)connects.
- **Foreground and every network change** (also a new network while online): every open socket is
  asked at once (a tiny REQ; any frame counts as an answer); no answer within **5 s** = dead:
  dropped and opened again now (backoff forgotten); then the signer is said hello to ahead of the
  next send. In the foreground, a socket quiet for **25 s** is asked the same way. Before a send
  (a publish, a signer request), a socket quiet for more than **10 s** is asked first.
- A publish with no `OK` in time, or a signer request with no answer, **drops its socket** (the
  next try goes on a fresh one; the signer's request is asked once more on it).
- Reconnects and transient retries: **1 s, 2 s, 4 s, 8 s, 16 s, then every 30 s**.
- **Lanes** (`Outbox.lane`): a direct message's wraps by recipient, a group's events and API calls
  by `h`, anything else by kind (+ `d`); per relay. A transient error holds back its own lane for
  the pass. A signer that did not answer holds back every item still to sign (pre-signed wraps
  go). A relay that did not answer (`timeout:`, `connection closed`) holds back that relay's other
  items, except: never a direct message for a non-DM item's sake, and not once the item failed
  transiently **3** times (then only its lane). Order within a lane is kept. `vectors/outbox.json`
  passes unchanged.
- **The line under a message not out yet** (the same words on the three apps, the lead
  2026-11-21; belfry-ios writes them in its SPEC): "Sending…"; after **5 s** "Still sending… ·
  connecting" / "· encrypting" / "· uploading 2.2 of 4.8 MB" / "· waiting for the server" (a
  signer's or a relay's answer pending: never say signer or relay to people); after **30 s** "Not
  sent yet · Retry" (Retry: every socket asked now, the backoff forgotten, a fresh 30 s, a pass at
  once). Offline: "Waiting for the connection…" (the three apps; the web "Saved · waiting for the connection"). Refused: "Not sent: <reason> · Retry" as before.
  `SendState.shown` maps the trace's exact steps to these words; `rememberSendLine` (app).
- **Send trace** (`SendTrace`): per attempt `HH:mm:ss <kind> · <step> 0.3s · … → OK|retry (<class>)|refused 1.2s`,
  plus a line for a signer request of 1 s or more and for a socket dropped after a publish timeout;
  the last 20, never any content, name or key. About Belfry → Diagnostics shows them under each
  socket's state and quiet time, with Copy.
- Later (server, not yet): the signer will listen on the community relay too; then the signer's
  relay is taken from the bunker URL and the manager can share that socket.

### 19.51 Typing indicators (2026-11-21; Xavier via the lead; contract collective-belfry docs/typing.md @7750419; canvas v110 messages/typing-*)

- Kind 20100, empty content, ephemeral (never stored, never through the outbox, never retried).
  Channels, groups, event chats, proposals: signed by the person, on the groups relay, `["h", group]`,
  and `["e", root]` inside a thread. DMs: the 20100 is an unsigned rumor tagged `p` for every other
  participant, sealed (13) and put in a kind 21059 gift wrap to each of them on the community relay,
  wrap and seal with the real `created_at`; no copy to oneself; never for e-mail or notes to self.
  Optional `["status","stop"]`.
- Reading: the groups relay is asked `{"kinds":[20100],"#h":[groups on screen],"since":now-5}` while
  a channel or thread of them shows; the community relay `{"kinds":[21059],"#p":[me],"since":now-5}`.
  A conversation shows events without `e`; a thread only those whose `e` is its root. A DM's place is
  the rumor's author + `p` tags, as for kind 14.
- Sending: on a keystroke that leaves the field non-blank, at most every 4 s per place; never for a
  restored draft or an edit; a stop when the field is emptied without sending and a typing event
  went out in the last 6 s; none after sending. Not in archived groups, not from reading guests,
  not when this device's "Show others when I'm typing" is off. The signer gets 3 s; a relay that
  answers `rate-limited` gets none for 30 s.
- Showing: from an event until 6 s after the latest, a stop, or a message of theirs in that place made
  at or after it. Ignore events more than 10 s off, my own (any device), reading guests, people not
  in a closed group. "Lina is typing…" / "Lina and Tom are typing…" / "Several people are typing…"
  ("Somebody" with no profile), names semibold, three dots (still when animations are off), 13 sp in
  the secondary colour, one line, drawn over the feed's bottom so the feed never moves; a polite
  live region. A one-to-one DM's row in the list says "typing…" in place of its preview.
- Setting: Me → Privacy → "Show others when I'm typing", per device, on by default.
- Encrypted conversations (format 3; 2026-12-08, Xavier via the lead; contract open-belfry/server docs/typing.md §7 @a7f508c;
  vectors `vectors/typing-encrypted.json` from the web chat f70f79d, sha256 44deb3b1…929b, copied byte for byte): the 20100
  rumor (people: `p` for every other person; group: `h`, `e` in a thread; `["status","stop"]`) framed exactly as an 8572,
  outer kind **28572** dated now. People: one copy per OTHER person (none to oneself), each by a one-time key, tags `p`, `d` =
  alias(K, person), community relay. Private group: one event signed by the account, tags `h`, `d` = K, content the seal,
  groups relay. Only under a key this device already holds for that conversation and would use for a message now, picked
  from what it knows (no read on this connection: the lead's ruling); no such key = no typing event; never a key made, an
  envelope published or a list waited for. Readers ask `{"kinds":[28572],"#p":[me],"since":now-5}` (with the 21059 one)
  and `{"kinds":[28572],"#h":[private groups on screen],"since":now-5}`; open only with a held key (no envelope fetched),
  accept as a message is (a wait is a drop), the rumor a 20100 not by me, |created_at − now| ≤ 10; anything else dropped
  without a trace. Same 4 s / 6 s / stop rules and setting; never in Notes to myself; never pushed or counted.

### 19.52 Sealed conversations: files, typing, only device, Start fresh (2026-11-21; Xavier via the lead; canvas v84, v117)

- A file (kind 15) in a sealed conversation is sealed by the device like a kind 14; its plan is
  decided before the upload, waiting retries in the outbox, never the old way. Not in Share history
  (§8 shares 14 / 7 / 5).
- No typing events in a sealed conversation: none sent, none shown.
- Only device (canvas v117 messages/encryption-only-device): Sign out on my only device for sealed
  conversations asks first, as a dialog: Link a device / Sign out anyway / Cancel. Android has no
  Forget, and This device is never removed (Sign out), so sign-out is the one place.
- Start fresh (canvas v84 messages/encryption-start-fresh + -confirm; sealed.md §5.4): only on a
  device out of my existing chain, my chain read complete on this connection. A new letterbox, a
  root n = 1 (this device), the anchor replaced; the old chain's letterboxes stay mine. A device of
  the old chain, allowed in again, hands its old key chain to the device that let it in, once.
- An old device after a fresh start elsewhere (canvas v122 messages/encryption-fresh-elsewhere +
  -done, approved by the lead): a dialog over any screen, back at every start until a button is
  tapped (no Cancel, no tap-outside): "Sealed conversations were started fresh on “<device>”",
  "Today at 9:41 PM", "This device can't read new sealed messages until it's allowed again.",
  **"If this wasn't you, sign out every other device."** Sign out every other device (red; every
  session but this one, /me/sessions/revoke; a failure: "Couldn't sign out every device. Try again.")
  → "Every other device is signed out", "<names> can't open your account any more.", the e-mail
  line, "To read sealed conversations here again, start fresh on this device." Show how / Done.
  It was me closes it (the locked state and the ask, as before). The device name is the session
  row's (the new root's device), else "a new device" (no quotes; canvas v124); Android keeps no e-mail: "your e-mail".
- **Known limit:** a second fresh start forgets the first chain (only the previous pinned chain is
  remembered), so devices of the first chain can no longer hand their keys back.

### 19.53 One shape: navigation (2026-11-22; Xavier via the lead; contract collective-belfry docs/one-shape.md §1; canvas nav2/*)

- **Bottom bar (phones):** Today · Calendar · Messages · Groups · Town; no ＋. Messages counts the
  conversations with new messages, Groups the new messages in my groups, Town nothing. Guests:
  Today · Calendar · Town. Every place's root has ☰ (the menu); pushed screens only ‹.
- **The menu (☰):** crest, name, search; Today · Messages · Mentions (red count) · Calendar; GROUPS
  (my groups, ＋ = new group, anyone); CHANNELS (＋ = Add a channel) = `OneShape.townList`: `general`
  always first, then the channels pinned for everyone, mine, then recent (I posted, reacted or was
  mentioned in the last 30 days; queued events count), newest activity first. No categories and no
  "All channels" row. Members, Charter, Archived stay as quiet rows under the channels (Android:
  nothing else reaches the Charter). ☰'s badge = new messages in the listed channels + in my groups +
  conversations with new messages. A wide window's column: the same, plus a Groups row.
- **Pinned for everyone:** `"pinned": [ids]` in the admins' newest kind 30078
  `d=belfry:channel-order` (read with `OneShape.parsePins(content, known, "pinned")`); an admin
  writes it with `OneShape.withEveryonePins` (every other key kept). Changing the categories now keeps
  every key it does not write too. The community relay subscription asks for that `d`.
- **Pinned for me:** kind 30078 `d=belfry:pins` by me on the community relay, NIP-44 v2 to myself,
  `{"v":1,"c":[ids]}`; newest wins (`core/engine/PinSync.kt`, store keys `pins`, `pins-remote-at`;
  published through the outbox 1.5 s after a change, only after the community relay's EOSE, a newer
  one replacing a queued one). Guests, guest mode and the demo keep it on the device.
  `Session.pins`, `togglePin`, `setEveryonePin`.
- **Add a channel** (pushed): one field; the channels filtered on the device, typed part bold and
  underlined; one in my menu opens in Town, one not in it opens pushed as a preview; "Create #name"
  last (any member; hidden when the name exists exactly).
- **Preview:** a town channel not in my list shows a light bar above the composer; once writing,
  reacting, a mention or a pin brings it in, the bar goes and "#x is in your menu" shows ~3 s.
- **Channel settings** (the pull-down's Settings, now for every member): Pin for me, Pin for
  everyone (belfry admins), Notify me of everything (push level `all` / `default`); `general`'s pin
  rows are on and locked. Admins then see the channel's form as before.
- **The composer's ＋:** Photos, File (a channel attachment, 25 MB at most), Audio recording,
  Announcement (admins); then "Create in #channel": Event, Meeting, To-do, Proposal. Group and Drop
  box link left it (GROUPS ＋; the Files screen).

### 19.54 One shape: the to-do (2026-11-22; canvas one-shape/todo-conversation, -mid, -pulled, -done; collective-belfry docs/one-shape.md 3; the same rules as belfry-ios `TodoShape.swift`)

- **Due date**: `["due", "<unix seconds>"]` on the kind 2100 (`OneShape.due`). The author sets,
  changes or clears it with a kind 1010 naming the to-do: content = the title, tags = every tag
  of the 2100 except `due` (t, h, q…), then `["e", <2100 id>]`, `["k", "2100"]` and the new
  `["due", …]` (none = cleared) (`Actions.setTaskDue`). Readers take the author's newest 1010
  (created_at, then the higher id; deleted ones and anyone else's ignored): its due wins, one
  without a due clears it (`Task.due`). Set with Material's date and time pickers, never typed.
  The Log says "set a to-do's due date" / "cleared a to-do's due date".
- **Header**: two lines: the round tick + the title (struck when done); the icon row: "✓ Done
  <day>" (when done), 👤 the assignee's name (text colour) or "Unassigned" (grey), 💬 comments,
  📁 files, 🖼 photos (links in comments; each left out at 0). No due date and no "from…" in it.
- **Done, quietly**: no Done button; the tick fills green with a white check mark (the mark, not
  the colour, tells an e-ink screen), using the existing 2101 done / undone. Tapping again reopens.
- **The conversation** (`World.todoLines`): comments (2103) and quiet lines, oldest first, by day:
  "made this to-do (from <name>'s message)", "took it", "let go of it", "gave it to <name>",
  "took <name> off it", "marked it done", "reopened it", "set the due date to Sat 28 Nov, 9 AM"
  (each author edit that changed it; "cleared the due date"). Heartbeats make no line.
- **Levels**: tiny (the header), mid (the due line, two lines of the description + More), full
  (also "From <name>'s message ›" and the rows Claim / Assign to… / Unassign / due date / Delete).
  Opens mid while it is open and on me or on nobody (`todoNeedsMe`), tiny otherwise. Tap the
  title or drag the header to change level. The description is the text of the message it was
  made from when that says more than the title (`todoDescription`). Lists show "· Due …" after who.

### 19.55 One shape: headers and activity previews (2026-11-22; Xavier via the lead; collective-belfry docs/one-shape.md 2–3; canvas one-shape/anatomy, inbox-*, action-previews*)

Nothing new on the wire. Behaviour:
- **One header** (`ui/kit/OneHeader` + `IconRow`): two lines at most, the title and one icon row.
  A channel / group: (✉ N open · 👤 N on you, blue, on a channel that takes e-mails, while open
  e-mails exist) · 👥 members · 📌 pinned · ✓ open to-dos · 📁 files · 📅 upcoming events, each left
  out at 0 and spoken in full ("3 open to-dos"). A DM: ✓ · 📁 · 🖼 (no people count, no face). A
  message thread: title = the beginning of its first message, 👥 who took part · 💬 replies.
  Items leave by `OneShape.fitRow`; a kind the shared order doesn't name (📅) leaves after those,
  last first, so the row never draws past its end. No avatars, no message count.
- Top left ☰ (top level) or ‹ (pushed); top right only a channel's **bell**: off = the channel's
  push level `default`, on = `all` (`POST /notifications`, read from the settings; locks while it
  saves, goes back on a refusal; the glyph changes, not only its colour). Search moved into the
  pull-down's rows. The old subtitle and attention lines are gone.
- **Pull-down** (tap the title or drag down): about + "who can write / who can read" line (the
  address), the pinned message, then the rows; a channel that takes e-mails gets an "E-mails" row
  first → `ChannelPlaceKey.EMAILS`: Open / Mine (on me, not closed) / Answered / Closed, each row
  subject, sender · time, who has it (no Claim button since CH-92, below: the row swipes or long-presses to assign).
- **Activity previews** (`core/model/Previews.kt`): in a channel's whole feed (not a topic), one
  line per to-do step (`vectors/activity.json`, one rule for the three apps: made, took, gave … to
  a person or, with `["each","1"]` and no `p`, to everybody, marked … done; never unassign, working
  or undone; no merging), per RSVP (going or maybe; never can't go) to an event announced there (or a meeting made
  there), per voter's latest vote on its proposals, and per event / meeting / proposal card (the
  card message becomes its line, keyed by the message id). Collapsed by default; the newest line
  about an item that needs me (a to-do on me, an upcoming event I haven't answered and don't
  host, a vote I haven't cast) starts open. Open / closed is kept per line on the device only
  (store key `preview-open`). Inside an item's own conversation the lines stay plain.

### 19.56 One shape: the event screen (2026-11-22; canvas one-shape/event-default, -default-online, -tiny, -full; lead's ruling 5)
Nothing new on the wire: everything is read from the event (31923), its RSVPs (31925) and its chat.
- **Three states.** Mid (how it opens while the event needs me: open and not answered, "still
  going?", or a host with people asking; `World.eventNeedsMe`): the cover across the full width at
  16:9 (scaled to the width, never cropped sideways) with ‹ and ••• floating on it (no cover: the
  usual header), then the title, 📅 when, the place (a link to the maps app, `geo:`), "Hosted by …",
  faces + "n going · m maybe ›" (opens People), two lines of the description + More, and Going /
  Maybe / Can't go always visible (mine filled, ticked and bold). Tiny (once answered; also after
  scrolling the chat): two header lines, the title then the icon row: my answer ("✓ Going", green
  and bold), 📅 day · time (lead), 👥 going, ✓ open to-dos, 📁 files, 🖼 photos. Full (pull or More):
  the place with Directions, hosts, the whole description, who comes, to-dos / files / photos as
  links, the answer, then tickets, address, host tools. A meeting or an older calendar event still
  opens full. The chat (no more Chat · Photos · People tabs) is below mid and tiny.
- **Online.** Each `r` link: 📹 "Online · <service>" (`Actions.meetingLabel`: Jitsi, Google Meet,
  Zoom, Teams, else the host name) linking to the call, and Join on the same line, enabled from 10
  minutes before the start until the end (start + 2 h without an end; `EventShape.joinOpen`); off,
  it shows a clock.
- **Answers in the event's chat.** Each person's latest RSVP is a feed item at its time
  (`FeedItem.Answer`): "You’re going" / "You might go" / "You can’t go", others "Lina Moreau is
  going" / "might go" / "can’t go" (`EventShape.answerLine`). A changed answer moves the line.

### 19.57 One shape: the e-mail thread (2026-11-22; contract collective-belfry docs/one-shape.md 4; canvas one-shape/email-*)

- **Who it was for.** Inbox and sent cards are read for `["to", address, name]` and
  `["cc", address, name]` (`MailInbox.people`: at most 20, first of each address, lower case).
  A card with a Cc shows "Cc Dev Patel, park@example.org" on its second line.
- **Reply all is the only reply** (a round icon on each received e-mail). Recipients =
  `OneShape.replyAll(mail-from of the latest received e-mail, its tags, domain)`. The kind 1301 has
  one `rcpt-to` per recipient (sender first, no duplicates, max 20), `["e", <the e-mail answered>]`,
  and `["draft", <id>]` when it sends an internal draft. MIME: `To: <sender>`, `Cc: <a>, <b>`,
  In-Reply-To / References as in 19.33.
- **Answered is automatic.** After the 1301's delivery report (7679) says `delivered`, the sending
  device queues the `belfry/inbox` label `answered` on the thread's first card, once per e-mail
  (`Session.answerOnDelivery`; kept in memory: a device that dies before the report arrives does
  not label it). Readers: `answered` → Answered; a received e-mail newer than the newest
  answered / closed label reopens (`MailInbox.state`, `OneShape.threadState`). Anyone may also
  "Mark answered" by hand.
- **Internal drafts**: kind 1111 on the thread's first card with `["mail-draft", "1"]`, by a
  channel admin (`Actions.mailDraft`); a non-admin's is a plain team comment. Its author edits
  (1010) or deletes (5) it. Hidden once a sent card names it (`["draft", id]`) or deleted
  (`InboxThread.drafts`, `OneShape.visibleDrafts`). Drafts never count as comments.
- **Undo**: Send waits 8 s in memory (`ReplyQueue`, "Sending to Lou and 2 more… Undo · 8")
  before the 1301 is wrapped; it is not an outbox item (gift-wrapped mail never was), and leaving
  the thread sends at once.
- App: three states (`MailLevel` TINY / MID / FULL; MID while open, TINY once answered or
  closed); the composer is the team's ("Comment for the team"), no Reply / Comment switch.

### 19.58 One shape: hold menu and DM replies as threads (2026-11-22; Xavier via the lead; docs/one-shape.md 3; canvas one-shape/dm-actions, dm-thread)

- **One hold menu** for every message: the reactions row, then Reply · Make a to-do, then Copy
  text · Copy link · Pin, then (as before) Edit message, Message <name>, Turn into a proposal,
  Make this the website, and Delete on its own. Reply starts or opens the message's thread (kind
  1111 in a group); there is no "Start a thread" / "Open the thread" any more. Make a to-do is the
  former "Turn into a to-do"; Pin / Unpin is the existing `belfry/pin` label.
- **Direct messages** (not e-mail): reactions, Reply, Copy text. No Make a to-do or Pin (sealed rules
  first), and no Copy link: a direct message has no link scheme yet.
- **A DM reply** is a kind 14 rumor with `["e", <root rumor id>, "", "root"]` (`OneShape.dmReplyTag`),
  sent through the usual DM path (wrapped, or sealed in a sealed conversation, like any 14). Reading:
  `Dm.root` = `OneShape.dmRoot(tags)`; `DmReplies.split` puts a reply under its root when the root is
  in the conversation (a reply to a reply joins the top thread), else in line. The root row shows
  "💬 n replies" (opens the thread); the thread screen's header has two lines (the beginning of the
  root message; 👥 people · 💬 replies), the message on top, its replies, "Reply in the thread".
  A reply counts as unread for its conversation like any message; the read mark is the conversation's.
  Only a message that is out (not held, not failed), not itself a reply, in a conversation this
  device can write to, offers Reply.

### 19.59 Sealed: a new device of mine is added without a prompt (2026-11-22; Xavier via the lead; sealed.md §5.2 step 2 / 2a at belfry-sh 2595535; canvas v183 messages/encryption-device-added)

- **Allowed at once** (`SealedEngine.mayAllowWithoutPrompt`) when every condition holds, else Allow / Not me as
  before: the session list read for this request (never the 30 s cache), the session live and `chat`; the
  request not before the session's `created_at` − 120 s (`SessionRow.createdAt` from `/api/me/sessions`;
  unknown → ask) and not more than 30 days old; this device in the pinned head, the head on the anchored
  end, this device trusted, holding the head letterbox's secret; fewer than 3 devices added by rosters
  dated in the last 24 h (`recentlyAdded`, the root not counted, roster times only). A link code still
  allows at once and doesn't count. Never a device the chain had and dropped (asks: a removal whose revoke failed isn't undone). Allow itself is unchanged: roster n+1 first, keys only once it landed.
- **The notice** (`addedNotices`): every device my head gained by a roster dated after this device first
  looked (note `added-notices-since`), not allowed from this device's own prompt or link (note
  `prompted:<device>`), still in the head, not answered (note `added-ok:<device>`). Shown as a card on top
  of Messages, in Devices and in Encryption: "‹name› was added just now · It can read your conversations",
  "Not you? Remove it" (asks, then §5.6: the session revoked first, the roster without it, a new letterbox)
  and "It was me". The adding device shows it too.

### 19.60 The Messages list: faces, not envelopes (2026-11-22; docs/one-shape.md "The Messages list: faces, not envelopes"; canvas home/messages v186)

- Every row of Messages is a face, the name in bold, then one line: the subject for an e-mail
  thread, else the last message. An envelope is never the face; a small envelope on the face's
  corner marks an e-mail row. Members' DMs keep their profile picture or initial; group DMs as before.
- An outside correspondent's face: `GET <api base>/avatar/<hash>` (default
  `https://belfry.<domain>/api/v1/avatar/<hash>`), hash = lowercase hex sha256 of the trimmed,
  lowercased address (`MailFace.hash`). 200 with an `image/*` body = the picture; 404 or any failure =
  a disc with initials (`MailFace.initials`: first letters of the name's first and last words, a part in
  brackets left out, "Ana Pereira" → "AP"; no name → the address's first letter, "P") on the colour
  `MailFace.colorIndex` (the first 6 hex digits of the hash modulo the palette, the members' rule).
- No auth. Cached by hash in the app's cache dir (`mail-faces/`, names `Slots.key(hash, slot)`), rules
  `MailFace.keep`: 200 = the picture for 30 days; 404 = no picture for 7 days, or for its
  `Cache-Control: max-age` when shorter (600 = "try later"); 429 (the /api limit, 60 a minute per IP,
  shared with the app's other calls) and any other failure = "later", never "no picture": not cached,
  asked again after Retry-After or 2 minutes, initials (or an older picture) meanwhile. At most 3 faces
  are asked at a time, only for rows on screen. Redirects are not followed, no other host (never
  Gravatar) is asked. The demo, tests (`LocalNetworkImages`) and
  previews ask nothing: initials.

### 19.61 Groups: open, closed, private; New group; "add one" top right (2026-11-22; collective-belfry docs/one-shape.md "Groups: open, closed, private"; canvas home/groups, groups/new, groups/new-pick, groups/settings-closed, n-groups-new)

- Who can join, three choices (form and Settings): Open "Any member can join" = `open` + `public`;
  Closed "Members apply to join" = `closed` + `public` (+ `prompt` / `vouches` from Settings only);
  Private "Only invited people" = `closed` + `private`. On the 9007 and the 9002 (NIP-29; no belfry
  tag, never `hidden`). Every later 9002 of a group repeats `public` or `private` (the relay replaces
  the whole metadata). `POST /group-meta` (an admin by role) takes `"private": true|false` next to
  `closed`. A new Closed group starts with no question and "by its stewards"; a Private one never
  carries `prompt` / `vouches`.
- New group (the ＋ top right of Groups, of GROUPS in the drawer, of a channel's Groups screen):
  step 1 name / "What is it working on?" / who can join, Next; step 2 a grid of the belfry's members
  (`World.memberKeys`: no guests, agents or removed people; me left out), search, "Add N people" /
  Skip. Either makes the group: 9007, 9002, one 9000 per person by the creator
  (`["h", g]`, `["p", pk, "member"]`), then the announcement (a 9 with `pod`) in the parent: the
  Townsquare from Groups, the channel when made from a channel. A Private group posts no announcement
  anywhere (it reads as living under `general`).
- Private, filtered by the app (never left to the relay): a Private group I'm not in (member, admin
  or a guest let in) is left out of `World`'s group index (`GroupIndex.hiddenPrivate`), so of every
  list, card, count and search; a 9021 to a Private group is never an application, a request count
  or a log line; no Join / Apply for it. Rules: `core/model/GroupJoin.kt` (`GroupJoin`, `hides`,
  `tags`, `takesRequests`, `pickableMembers`, `Actions.addMembers`), `World.readGroups`,
  `Actions.groupMeta(isPrivate =)`, `needsJoinBar`; tests `GroupJoinTest`.
- Xavier's rule for list screens: "add one" is an icon top right, never a first row. The belfry's
  Members already had it; a channel's Members (Invite someone → `Routes.invite`) and a channel's
  Groups (New group) now have the ＋ top right instead of a first-row button, same condition as
  before (not a guest, the channel not locked).

### 19.62 A channel's Settings and pull-down; Posts as kinds; the channel's address from the belfry (2026-11-22; Xavier's order; collective-belfry docs/one-shape.md "A channel's Settings" at ef67c93, docs/mail.md "A channel's address" at Belfry fd21c0e; canvas channels/pull-down, channels/settings, channels/settings-townsquare, n-channel-settings)

- Pull-down: no e-mail address line (nor in the pulled-all-the-way about). The address lives in
  Settings → E-mail only.
- Settings, top to bottom: Name and Description · Who can read it (a group: Who can join) · Posts ·
  E-mail (the address, E-mails from anyone, Forward e-mails) · Pin · Save. No Notifications (the
  pull-down's own row). Someone who may not edit the channel sees only Pin.
- Posts: four switches, all on by default, the last one on can't be switched off: Messages
  `message`, Threads `thread`, Events `event`, Proposals `proposal`. In `belfry:web:<channel>` next
  to `posts`: `"accepts": [...]` (absent = all). Writing `accepts` also writes `posts`: the single
  kind when thread / event / proposal is alone, else `"anything"` (Android keeps an old
  `"request"` while all four are on). Reading prefers `accepts` (unknown kinds dropped, empty =
  absent), else `posts` (`thread` / `event` / `proposal` = that alone, anything else = all). Written
  into the newest copy with every other key kept. `core/model/ChannelPosts.kt`,
  `World.WebPage.accepts`, `Actions.webSettings(accepts =)`; tests `ChannelPostsTest`.
  Composer (Android, small): Messages off and Threads on → the composer stays, its placeholder says
  "Start a thread"; Messages and Threads off → the composer is replaced by "New event" / "New
  proposal" buttons for the kinds that are on.
- The channel's address: `POST <api>/mail-alias` (NIP-98). `{channel}` → `{channel, alias, address,
  custom, may_set}` for any member, asked once a session per channel when it opens and kept in the
  store (`Session.mailAlias`, `WorldContext.mailAddresses`); `World.mailAddress` / `mailLocal` /
  `shownMailAddress` use it (shown, the reply's From, answers as the channel), else the app's own
  working out (`autoMailLocal`; 404 / 405 / 409 `unsupported` = an older belfry). `{channel, check}` →
  `{state: available|taken|invalid|reserved, alias}`: the live check while a belfry admin types (400
  ms debounce, the state in words). `{channel, alias: x|null}` sets / clears it (belfry admins,
  `may_set`); errors 403 `not_allowed`, 409 `taken|reserved|archived`, 422 `invalid`, 503 `signer` →
  fixed words (`MailAlias.ERRORS`), never the server's text. The part before the @ is editable only
  with `may_set`, read-only for the channel's other admins; Save saves it first (a refusal keeps
  the form open with its words); "Use the automatic address" clears a custom one. The demo answers
  locally. `core/net/MailAlias.kt`, `core/engine/MailAliases.kt`, `ui/info/ChannelAddress.kt`; tests
  `MailAliasTest`.
- Pin: "Pin for me", and for the belfry's admins "Pin for everyone". The main channel: one plain
  line, "Townsquare is always first in everyone's menu." (not a disabled control).
- (Ruled at docs/one-shape.md d85f408.) A group's Settings keep both "Who can join" (Open / Closed /
  Private) and, after it, "Who can read its page" (Members only / Public, the web settings'
  visibility as before 0.8: same wire, same words, Public asks first). A Private group has no
  Public row; a group made Private while its page is public is saved as members only (its web
  settings written with `on`/`visibility` members, as going members only always did).

### 19.63 Meetings, second pass (2026-11-22; Xavier's word, from his tablet; changes 19.23 on Android)

- **Made from a channel:** its URL is sent in that channel as a message (kind 9, the URL alone) as
  soon as the meeting's events are queued; nothing is left in the message box. **Made from the
  Calendar's ＋** (which now asks: Event or Meeting): nothing is posted, the meeting opens; people
  are suggested from the Townsquare and its `channel` tag says `general`.
- **The form** shows the video link itself once added (with ✕ to take it off), not "Video link added".
- **The page opens mid** (19.54's three states; a meeting no longer opens whole): title, when,
  where, "Hosted by", then one row of faces, each with its status in the corner, and the counts in
  words ("1 checked in · 2 confirmed · 1 invited"); a tap opens full. Below, its chat. No "Show my
  ticket" and no "Check people in" (QR) on a meeting.
- **Status** (`MeetingStatus`): Checked in (a host's latest `attended` label) · Confirmed (RSVP
  accepted; also the person who made it, unless they answered otherwise) · Maybe · Can't come ·
  Invited. Marks: a filled tick, a tick, "?", ✕, a clock (never colour alone).
- **Hosts.** Only the person who made it is "Host"; "Co-host" is someone made one (an admin by
  role); the belfry's admins (admins of every chat through its 39001) and the door are neither.
  A row says "Host · Confirmed", "Invited", …
- **Per person:** the ✕ is only for the meeting's maker and a belfry admin (a co-host's 9001 would
  count for nothing); "Check in" is for every host. Before check-in opens (at the start,
  `Meetings.checkInOpen`), a ✕ that asks, then takes the person off: `9001 [["h",<chat>],["p",<pubkey>]]`
  and a new version of the event without their `p … invited` (`Meetings.uninvite`; never the
  maker). Someone whose latest 9000 / 9001 in the chat is a 9001 is no longer among the meeting's
  people, whatever they answered; only a 9000 / 9001 signed by the meeting's maker or a belfry
  admin counts (anyone else's is ignored, whatever the relay let through), the latest per person
  decides, and a later 9000 brings them back (`Meetings.removed`, **vectors/meetings.json**
  `removal`). From then on: "Check in" → "✓ Checked in" (the 1985 of 19.23).
  There is no "Confirm" button any more.
- **The handle** of an event's page (all events): ⌃ on its left goes up a level (full → mid →
  tiny), ⌄ on its right goes down; the drag and the tap on the bar stay.
- **The event form:** changing the start (day or time) moves the end by as much: the event keeps
  its length (`EventShape.endFor`; all-day: its number of days).

### 19.64 Sealed: the waiting view names who can unlock; It was me once for all (8563) (2026-11-22; Xavier via the lead; contract collective-belfry docs/sealed.md §5.2 step 2b at belfry-sh 3c20015; canvas Messages v5 note n-e2e-locked-named, boards messages/encryption-new-device, -waiting-list, -devices-waiting, -locked-thread, -waiting, -locked-added, -start-fresh)

**The waiting view.** A device that is not in my head (or is in it without the key) says, wherever it showed the
lock before (the Messages banner, the block in a conversation, the Encryption screen, the composer's place):

- which device holds the key, by its **session name** (`application · device` of its row in `/api/me/sessions`,
  chat sessions only; never a key or an id): "Open **Chat · Safari on Mac**. This device is added by itself as soon as
  that one is open."; several: "Open A or B. … as soon as one is open."; none known: "Open Belfry on another device of
  yours. …". The names of my head's devices are kept on the device as last read (store key `sealed-head-names`), so the
  view works offline; a waiting device cannot open the §3.5 name records (they are under the letterbox).
- the state: "Asked 9:40 PM · waiting for one of your devices" (the time of the last 8562 the relay took, kept across
  restarts; the device's own 12 h / 24 h setting; the day too when it wasn't today), "Not asked yet · this device asks
  as soon as it is online" before that (and it then asks at once). Once it is in the head with the key still on its
  way: "Added 9:42 PM" / "Your messages open here in a moment.", which goes by itself.
- "Nothing to approve on this device." No Allow step anywhere on the waiting device. The link is "No other device?"
  (was "Show how"): the same pushed screen, now titled so, naming the device, saying that the people I write to can
  share history, and ending with "I don't have another device · Start fresh on this device" (the only way in to §5.4).
- the composer's place in a locked conversation: "You can write here once this device is added."; in the head without
  the key: the state line and "Open ‹device›. Nothing to approve here."

As data: `SealState.unlockers` (names), `askedAt`, `addedAt`. Every word is in `core/model/Sealed.kt` (`SealedText`,
`Unlockers`): the exact wording still waits for Xavier.

**It was me, once (kind 8563).** Tapping "It was me" on a "‹device› was added" notice clears it on this device at once
(the local note, as before) and sends, sealed like any rumor (§4: seal signed by this device, wrap `p` = my account,
`lb` = my head letterbox), straight to the community relay:

```
kind 8563, pubkey = the confirming device, created_at = now, content ""
["p", <account>], ["device", <added device>], ["e", <id of the roster that added it>]
```

It is owed until the relay took it (sent again at each upkeep), and only a device that was in the roster before the
one named by `e` sends it. A device that opens one clears its notice for `device` when ALL hold, and otherwise
ignores it without a word:

1. the rumor is exactly that shape: kind 8563, `pubkey` = the key that signed the seal, content empty, exactly one
   `p` (my account), one `device`, one `e`;
2. `e` is a roster of my valid chain that **added** `device` (in it, not in the roster before; never the root);
3. the seal's signer is in the roster **before** that one (the added device can't confirm itself, nor can two
   devices added together confirm each other);
4. the seal's signer is in the head now.

A notice is cleared only for the roster that last added the device (a device removed and added again is a new
notice). When my chain, or the roster named, isn't known yet the wrap is kept and judged again when the chain moves
(30 days at most), like any sealed rumor whose chain isn't loaded. Accepted ones are remembered for good (the notes
`confirmed:<device>:<roster>` beside the keys), so a device added later, which reads its letterbox from 0, never
shows a notice already answered. An 8563 never reaches the conversations (not a message, never marks a conversation
sealed), and is never shared or taken in a shared history (8564). Vectors: `vectors/sealed.json` → `confirm`
(the chain, 15 cases, one real wrap; made by `tools/sealed_confirm_vectors.py`).

### 19.65 The event page, second pass (2026-11-22; Xavier's word, from his tablet; changes 19.54 on Android)

- **Every event opens mid** (answered or not; an older calendar event still opens whole). Mid and
  full share one top: the cover with ‹ ••• on it (no cover: the usual header) and the title;
  pulling down (or "More") only shows more under it. Tiny keeps its two header lines.
- **Whole days over several days** say their days ("Thu 12 Nov → Sat 14 Nov"), never "All day"
  (`World.lastDay`: an all-day event's end date is its last day). One whole day still says "All day".
- **Address** (full): the URL on one line that scrolls sideways when it is longer than the screen,
  then one row: Copy · Share · QR.
- **Tickets.** With a ticket: "Show my ticket" under Going / Maybe / Can't go (as before). With
  none, on an event that has ticket types: the tickets themselves, each with its button (RSVP /
  Apply / Ask / Buy / Waitlist), in mid too; no single "Pick a ticket" button.
- **An event's chat with nothing said yet** shows a short menu instead of "… is new · Invite
  people": Copy URL, QR code, Open the public page (not members only), and for hosts Invite a
  co-host (the link of 19.29) and Invite people.
- **Invite people** (hosts; not a meeting, which has its own people): members only, a search and
  ticks, no roles (nobody becomes a member or a steward from an event). It publishes a new version
  of the event with one `["p",<pubkey>,"","invited"]` per person (the tag a meeting uses, 19.23;
  the event then shows under their Calendar · Invited until they answer: **a reader shows Invited
  for any event carrying my `p … invited`, not only one with `t meeting`**) and posts one marked
  line in the event's chat: kind 9 by the host, tags `["h",<chat>]`, one `["p",<pubkey>]` per
  person and `["invited","event"]`; its content is the readable fallback, `invited nostr:<npub> …`.
  A client that knows the tag draws a system line "‹host› invited ‹names›" (names, never ids) when
  its author is a host (the maker, a co-host by role, a belfry admin); anyone else's is an ordinary
  message, as it is for an old client. Nobody is put in the chat. Telling the invitee (push, mail)
  is the belfry's, from the event's `p … invited` tags. `EventInvites` (core).

### 19.66 Notes to myself (2026-11-23; Xavier; contract collective-belfry docs/one-shape.md "Notes to myself" at belfry-sh ec048e3; canvas Messages v6 note n-notes, boards messages/notes-list, one-shape/notes-empty, notes-thread, notes-unsealed)

The first row of Messages, always, also when empty: **Notes to myself**, with a pin, then the last note or "Only you
can read these". It can't be unpinned, archived or hidden, never counts as unread (not in the row, not in any
total). Every word is in `core/model/Notes.kt`; the list is `DmSnapshot.messagesRows`.

It is the ordinary direct conversation whose only participant is me (conversation id `n:<my account>`), no new kind:

```
kind 14 (a file: kind 15), pubkey = my account, exactly one ["p", <my account>]
```

Replies (`["e", root, "", "root"]`), reactions (7) and take-backs (5) as in any direct conversation, each with that
one `p`. A rumor of mine with no `p` at all (what older apps wrote) is read as a note too. Nobody else can write
into it: the conversation of a rumor is its author and its `p` tags. No typing events, sent or shown.

**Sealed** (docs/sealed.md) as soon as I have a chain: one wrap, to my own head letterbox, the seal signed
by this device, no signer call. It does NOT wait for `ready` (the only reader is me); every other conversation
still does. `SealedEngine.plan` for this conversation:

- I have a chain, this device is in its head with the key → seal;
- I have a chain, this device is not in its head → the note is held with the usual waiting words until the device
  is added (never the old way);
- no chain, known from a complete answer after authentication (the last 10 minutes) → the device makes the chain
  now, the first-device path (`makeChain` = the session's `sealedStart`), and the note is held, shown as
  "Sending…", until the chain is anchored; then it is sealed (at once when the chain is made within the send);
- no chain known and no complete answer → held the same way; no chain is made, nothing is sent;
- the relay refused my first roster → held; never the old way.

On a device that can seal a note is never sent the old way. An account that cannot seal (no device key: an agent,
a member holding their own key, a guest; the demo) sends one NIP-17 wrap to its own account through the signer.

The screen: the header "Notes to myself" with the lock, then one fixed line, "Encrypted for your own devices.
Nobody else can read your notes, not the belfry's admins either." (the lock and the line open Encryption). Not
sealed: no lock, and "Private to your account. Not end-to-end encrypted on this account." The lock follows the
chain, not the first note (`EncryptionService.refresh` marks the conversation sealed when I have a chain). Old
unsealed notes stay; one arriving the old way after sealing is marked like any old message. Message box "Note to
myself". Not built: to-dos and pins inside Notes, "Save to Notes".

Vectors: `vectors/sealed.json` → `notes` (what is a note: 9 rumors; the single wrap on a chain that is not ready;
6 plans; made by `tools/sealed_notes_vectors.py`, read by `NotesTest`). Known limit: a note written on another of
my devices still raises the belfry's generic "dm" push here until the app has read it.

### 19.67 Silent wraps (2026-11-23; the lead; contract collective-belfry docs/sealed.md §4 "Silent wraps" at belfry-sh 27e149a)

A wrap (kind 1059) that addresses only its own sender carries one more tag, `["silent", "1"]`, after `p` (and
`lb`): the belfry sends no push for it, so my own copies and notes no longer say "New message" on my other
devices. On the outer wrap only; seals, rumors, keys and encryption are untouched. Where Android adds it:

- `GiftWrap.wrap(rumor, to, signer, silent = to == signer.pubkey)`: the old-style copy to myself of a message or a
  file (`DirectMessages.oldWay`, `prepareFile`) and an old-style note to myself;
- `Sealing.seal(…, silent)` from `SealedEngine.seal` and `resealIfNeeded` (`silent` = the recipient is my own
  account: the sealed self-copy of a message, file, reaction, take-back or mail, and a sealed note), from
  `sendOwedConfirms` (the 8563, always) and from `shareHistoryHere` (only if the history went to my own account);
- `Sealing.keysFor`: the key hand-over to one of my own devices (always).

Never on a wrap to another account (the recipient's wrap, a mail for the belfry's key, shared history), and not on
typing wraps (kind 21059, never to oneself). Readers ignore it and every wrap tag they do not know
(`Sealing.open`, `GiftWrap.unwrap` read only `lb` and the content); only the exact two-element tag counts
(`GiftWrap.isSilent`; another value, a missing value or a third element is read as absent, the wrap stays valid;
given twice is still silent). Vectors: `vectors/sealed.json` → `silent` (10 kinds of wrap, 12 tag lists, 4 real
wraps; `tools/sealed_silent_vectors.py`, read by `NotesTest`). This replaces 19.66's known limit once the belfry
honours the tag; wraps made by older apps still push.

### 19.68 Sealed: a device that signed in adds itself, the READING side (2026-11-23; Xavier via the lead; contract collective-belfry docs/sealed.md §5.7 at belfry-sh 1440e79; canvas Messages v8 note n-e2e-self-added, board messages/encryption-waiting-device)

Android reads such chains; it does not yet add itself (the writing side waits behind belfry.json
`"sealed": {"self_join": true}`; until then a new Android device asks as in §5.2). Vectors:
`vectors/sealed.json` → `join` (`tools/sealed_join_vectors.py`; chains, follow, requests, older_keys, handover,
confirm, endorsement), read whole by `SealedVectorsTest.join`.

- **A join** is a roster signed by a device that is not in its prev. Valid only when: n = prev's + 1; its devices are
  prev's in their order plus the signer last; its `lb` is a letterbox the chain never had; its signer is in no
  earlier roster of the path; its `created_at` is not before its prev's; and it lies on the anchored path
  (`Chain.of`: accepted in the path to the anchor's head, in a pinned path only up to the roster this client saw
  anchored, never in the provisional tail). A stored pin with a join past its anchored head is cut back to before
  that join (`Follow`, event `moved`).
- **Until endorsed, a device that added itself changes nothing**: a normal roster it signs is invalid on the path
  and in the tail while no roster after its join carries `["endorse", <it>]` signed by a device of the roster before
  that join (`Chain.unendorsed`, `Chain.endorsers`). Only the tag endorses. `endorse` tags are a roster's last tags,
  after `ready` (`Roster.template(endorse =)`).
- **"It was me"** on a joiner's notice sends the 8563 as before AND publishes roster n+1 = same devices, same lb,
  one `endorse` tag per joiner confirmed, with its anchor (`SealedEngine.addedWasMe`; owed until it is on the
  anchored path, tried again at each upkeep). Only a device that was in the roster before the join can.
- **Trust after a switch**: a joiner is not trusted by its join; it is when a device trusted here endorses it
  (`Follow.trustStep`), or when the person allows it on this device.
- **In the head, a letterbox behind** (`SealedEngine.behind`, `waitingFor`; unified 2026-11-23, sealed.md §5.7 "From
  Android's first build of reading"): ANY device in my head that lacks the head letterbox's secret, after a join,
  a removal's rotation or a lost hand-over alike. It stays `IN_HEAD`: the composer, Remove, the added notice, 8563,
  session checks, answering requests and writing all work (it seals to the head letterbox by its public key); it
  asks (8562) for the secret; only reading the newer messages waits. `Mine.WAITING` and the replaced composer are
  for a device OUTSIDE the head only (`SealState.waitingKeys` is no longer set by the engine). `waitingFor` = the
  device that brought the head's letterbox (the joiner, or the device that changed the lock) when still in the head,
  else my other devices; `SealState.waitingFor` holds the session name(s): "N messages are waiting for ‹session
  name›" on top of Messages, "Waiting for ‹session name›" above the composer of sealed conversations while any wrap
  waits (a locked wrap does not say which conversation it is for, so the line cannot be per message).
- **Allow on the card** for a joiner is the same decision as "It was me": besides the keys and the trust, the 8563
  and the endorsement roster (`SealedEngine.allow`, owed like the others). Vectors `join.endorsement_by_allow`.
- **First sight**: notices and the 3-a-day count date a join from when THIS device first saw it
  (`joinSeen` in the engine's state), never from the roster's own date. A device that follows a join for the first
  time reads its wraps again from 0, also those an older build settled as "not for me" (`SealedEngine.onJoin` →
  `Session.rereadWraps(joined)` → `DirectMessages.forgetSeen`). `SealedEngine.checkJoiners` (after my chain moved,
  at each poll and upkeep) reads `/api/me/sessions` fresh and removes at once a joiner that is not a live chat
  session; `SealState.removedJoinerAt` says so until OK.
- **Hand-overs**: a joiner's 8561 is taken (the giver is a device of the chain); one that arrives before its roster
  is kept (at most 50, in the engine's state: the session hands a device's wrap over only once, when it first reaches
  the store, so a kept one must survive a restart) and tried again when my chain moves. Nobody hands a device its key chain because that device
  sent an 8561 (the hand-back is §5.4's only).
- **A joiner's 8562**: dated at or after its own join roster counts (`>=`; any other device's must be strictly
  newer). While the joiner is not endorsed and nobody answered for it here, the earlier letterboxes go without a
  prompt only under §5.2 step 2's conditions (`Follow.olderKeysWithoutPrompt`: the session list read for this
  request, the request not older than the session, pinned / anchored / trusted, fewer than 3 OTHER devices let in
  within 24 h); otherwise the Allow card, and Allow gives them. A giver gives what it holds: a device a letterbox
  behind answers a joiner too. A rotation (Remove, a session gone) gives such a joiner the new secret only.
- **8563**: a confirmation signed by a device whose own added notice is still open on this device does not count
  yet (kept, judged again; `Sealing.acceptConfirm(unanswered =)`).
- Not built: the writing side (a device adding itself, its "Earlier messages arrive…" line, boards
  messages/encryption-self-added-*); "Remove also offers the devices added since" (an unendorsed joiner cannot add
  any, so there is nothing to offer yet). Wording of every new string (`SealedText.waitingFor`,
  `waitingForMessages`, `WAITING_FOR_TEXT`, `removedJoinerTitle`, `REMOVED_JOINER_TEXT`) waits for Xavier.

### 19.69 Joining the belfry: a line in the main channel (2026-11-22; Xavier via the lead; docs/one-shape.md "Joining the belfry"; canvas one-shape/townsquare-join)

- **Wire** (the belfry's `joined.py`, read only here): once per person whose membership opens, the
  groups key publishes in `general` a kind 9000 with `["h","general"]`, `["p",<pubkey>,"member"]`,
  `["joined","belfry"]`, `["name",<name>]`, and `["agent","1"]` for an agent.
- **Reading** (`World.belfryJoins`, only for `general`): 9000s signed by `WorldContext.groupsKey` that
  carry `["joined","belfry"]`; once per person, the first. Left out: a 9000 with `invited-by` (a
  guest's: it keeps its own guest line, `guestJoins`, never two lines), a reading guest
  (`["reading","1"]`, or reading only), someone in `removedSilent`, and someone taken out of general
  by a later 9001 who never wrote a 9 or 1111. A 9000 without the tag draws nothing (people who
  joined before this date have no line). No groups key known: no lines.
- **Drawing** (`FeedItem.BelfryJoined`, `BelfryJoinRow`): an activity line at its time, not a
  message (no menu, no replies, no reactions): the face (an agent without a picture: a robot on a
  dark disc), "‹name› joined ‹belfry name›" with the name semi-bold, the time. An agent: "‹name›,
  ‹owner›'s agent, joined ‹belfry name›" ("your agent" when it is mine, "an agent" with no known
  owner; owner from belfry.json `agents`). The name is the profile's, else the `name` tag; the belfry
  name is `communityName`, else "the belfry". The whole line opens the person's profile.

### 19.70 The invite sheet from Members (2026-11-23; canvas inviting/sheet-from-members, approved; the web's `InviteSheet preset="member"`, web and iOS 0.8.1)

- **Where**: the ＋ top right of the belfry's Members (shown to stewards, and to members when `GET
  /membership` says `invite: "members"` and `may_invite_members`) opens a bottom sheet over the list,
  "Invite to ‹belfry name›". It pushes no screen. A channel's or group's Members ＋ still opens that
  channel's invite screen (inviting/sheet-from-channel: people who are here first).
- **Wire**: nothing new. On opening, one `POST /channel-invites` with `channel: "general"`, `as:
  "member"`, `role` = the default role, `membership: "permanent"`, `people: 1`, `link_days: 1`. Every
  pick makes one new call and a new link (a newer answer wins). An agent's or a Steward's link is sent
  with `people: 1` whatever "Link" says. My own agent: `agent: true`, and the link shown is `agent_url`.
- **The sheet**: the QR code and the address (faded with a spinner and "Making the link…" while it is
  made; the belfry's error in words with Retry when it could not be), two rows, Copy link and Share…
  (locked until there is a link), one line on what happens ("They join ‹belfry› as ‹role› with their
  name and e-mail address."). Row "Joins as" (‹role› · permanent / one year / one month, "A member of
  ‹belfry›") opens: My own agent (when I may have one), the length of membership, the roles (a steward:
  all of them; a member: the default role only). Row "Link" opens: One person / Up to 50 people, 1 day /
  1 week / 1 month. A pick goes back to the first page; back on a page of choices goes back to it too.
- **Not here**: no search by name (everyone in Members is in already) and no guest links (a guest of
  which channel is open on the canvas). Android has no "Done" button: back, a swipe down or a tap
  outside closes a Material sheet.
- **Offline**: the roles and the Membership setting come from their stored copies; the link itself
  needs the belfry, and the sheet says "No connection to the belfry. Check your connection and try
  again." with Retry.

### 19.71 A members-only event, signed out (2026-11-23; Xavier's request to the web, via the lead; web chat 3884008; canvas events/members-only-join, events/members-only-login)

- **Which links.** The app opens `https://chat.<domain>/events/<link>` (`EventLink`; the hosts and the
  `/events/` path are in the manifest). An event's public address `https://<domain>/events/<slug>` is
  a web page and never opens the app.
- **Signed out** (no account on this device): the app asks the link's belfry as the web chat does
  signed out: discovery of `<domain>`, then `GET <api>/events/<link>` with no `Authorization`
  (`BelfryApi.eventDoor`). 403 = for members (the status alone, as the web; nothing of the answer is
  read or shown). While it asks: "Opening the event…". 403 → the screen below. Anything else (an open
  event, 404, no answer within 8 s): the first screen as before, the link still kept for after a
  sign-in. The web's page for an open event signed out (tickets, sign-up) is not built here.
- **The screen**: the belfry's name on top (from discovery), a lock, "This event is for members",
  "Members see the details, answer and join the conversation.", the button "I have an account: sign
  in" and under it "Apply to join ‹belfry's name›". No back arrow (nothing is under it); the system's
  back forgets the link and shows the first screen (Android's choice: a person could not reach
  another belfry otherwise).
- **Sign in** opens that belfry's e-mail log-in at once (the usual one: "Log in", "We send a 6-digit
  code to your e-mail. No password.", "Send me a code"; `login/start`, `login/verify`), with no
  Welcome first and no extra line. **Apply** opens its application at once (the same flow as Welcome →
  Apply to join). A back arrow on either pops to the members-only screen. An older belfry gets the
  native sign-in (19.20) / the older form, as from the Welcome.
- **After**: the link stays in memory (`AppState.eventLink`); the session a sign-in makes in that
  belfry opens the event's page (as an event link always did). An application approved while the
  app is open does the same; after the app was closed the event is not remembered (not stored).
- **A guest** of that belfry (guest mode, or a guest account) who opens such a link gets the event's
  page with the same words and the two ways in, a back arrow that pops, in place of the bare "This
  event is for members." (signed read, `error` = `members_only`). They open the same log-in /
  application over the app (`Adding.WayIn`; back returns to the event's page); the session made
  opens the event; the guest account stays on the device as another account. A member never sees
  the two ways in. The demo answers `members_only` to a guest for `Demo.MEMBERS_EVENT` only.
- Signed in elsewhere with no account in the link's belfry: still the sheet "Another community's
  event" (not asked whether it is for members).

### 19.72 Printed cards: the address, what a card is, a signed-in claim (2026-11-23; Xavier via the lead; contract collective-belfry docs/cards.md §1, §2.1, §2.2, §2.4; canvas "Belfry · Group cards": cards/claim-signed-in, claim-channel, claim-done, states-*; the web's `core/cards.ts` / `ui/Card.tsx` at chat f10e6b2)

A pre-printed A6 card with a QR code. The first person to scan it starts a group (upright card) or
a topic (card on its side: a channel whose id is a hashtag) and looks after it; everyone who scans
it afterwards joins through the card's guest link (19.74).

- **The address**: `https://chat.<domain>/g/<id>` (`CardLink`; the web's `#/g/<id>` too). `<id>`: 6
  characters of `ABCDEFGHJKMNPQRSTUVWXYZ23456789`; lower case is accepted and read as upper case, one
  trailing slash is dropped. Anything else after `/g/` is still a card's address, with no id: the
  screen says "This card isn't known here" and the belfry is not asked (the web's `unknown`). Only
  the domain and the id are read; nothing of the address is ever shown, and the id is shown nowhere.
- **Where it is read**: the App Link (`/g/` in the manifest, beside `/join/`, `/login/`, `/events/`;
  App Links are verified per host, so the hosts' `assetlinks.json` needs nothing new), the
  invitation scanner (`InviteScan.card`, after an invitation and a "Link your phone" code), the
  "Your invitation" field (a pasted address), and a link tapped in a chat (`Links.InApp.Card`).
- **Which account**: signed out → the card's screen in place of the first screen, as a visitor
  (19.73). Signed in to that belfry → over the app, as that account. Signed in elsewhere: an account
  of that belfry on this phone is switched to (the first one, as for an event's address); none →
  over the app as a visitor. The card is kept (`pending-card` in the vault: domain and id) until it
  is dealt with or closed, so a closed app shows it again.
- **What a card is**: `GET <api>/cards/<id>`, no authentication. `{"kind": "group" | "topic",
  "state": …}` (`Cards.infoOf`; a field that is not what it should be makes the answer "unknown"):

  | Answer | Screen |
  |---|---|
  | `unclaimed` | "Start this group" / "Start this topic" (below) |
  | `claimed` + `group`, `title`, `invite` | "Opening the card…", then the card's guest link at once (19.74) |
  | `retired` + `title` | "‹title, or This group› is closed to new people" · "The card was retired. People already in the group carry on there." |
  | `archived` + `title` | "‹title› has ended" · "The group was archived." |
  | 404, a malformed answer | "This card isn't known here" · "Check that you scanned a card of ‹domain›." |
  | no connection | "No connection" · "Belfry needs the internet to open the card. What you typed stays here." · Try again |
  | 429 | "Too many tries for now" · "Try again in a few minutes. What you typed stays here." · Try again |
  | 409 `unsupported` | "This belfry doesn't take printed cards" |

  Every dead end has "Visit ‹belfry's name›" (its public page, in the browser) and Close; the
  system's back closes the card. (The web shows "No connection" for a 429 too; here it has its own
  words.)
- **The form** (signed in: "Signed in as ‹name›" with the face; no name, no e-mail): Title ("Topic"
  on a topic card; required, 80; placeholder "What you wrote on the card"), for a topic the Hashtag
  (below), Description (optional, 500). The button "Start the group" / "Start the topic" is a
  BusyButton: one tap, one request, locked until the belfry answered. It can be tapped when the
  title is not blank, and for a topic only when the hashtag was checked free (`Cards.ready`).
- **No summary by e-mail on the start form** (Xavier, 2026-11-24 on Cards v80: "remove, it's ok to keep it
  in the settings"). The claim and claim-verify send no `"summary"`; the server starts the topic's starter on
  weekly; it is changed in the topic's notification settings. The follow form keeps it (19.77).
- **A topic's hashtag** (canvas cards/claim-channel, approved: topic first, then the hashtag, then
  the description). Suggested from the topic as it is typed until the person changes the hashtag by
  hand: `Cards.hashtagSlug` = trimmed, leading `#` dropped, lower case, every run of characters
  outside `a–z 0–9 -` → `-`, dashes at both ends dropped, 30 at most. Checked live 350 ms after the
  last change: `GET <api>/cards/hashtag/<slug>` → `free` / `taken` / anything else = invalid; a slug
  under 2 characters is invalid without asking. **5xx, 429 and no connection are "couldn't check",
  never free**: "Couldn't check just now" with Try again, and the card can't be started. A
  suggestion that is taken: `<slug>-2` … `<slug>-9` are asked in turn (`Cards.nextFree`; the slug cut
  so that the whole stays 30) and the first free one replaces it; none free, or an answer that is
  neither: "Taken: try another one". The lines: "Checking…", "✓ Available · suggested from the
  topic, you can change it", "✓ Available" (changed by hand), "Taken: try another one", "Letters,
  digits and dashes, 2 to 30".
- **The claim**: `POST <api>/cards/<id>/claim`, NIP-98 by the account's signer, body `{"title",
  "about"}` + `"hashtag"` on a topic card (`Cards.claimBody`: the title without control or direction
  characters, 80; the about trimmed, 500; the hashtag's slug). `200 {"group"}`. It is one call that
  needs its answer, so it is not queued in the outbox; a guest in guest mode sends nothing and reads
  the words of `guest_not_saved`. After it the groups relay is asked again (the new group and its
  history), the group opens, and its welcome shows (below).
- **Refusals**, by `error` code, in the app's words (the web's `cardErrorText`; the server's
  `message` is never read): `no_pass` "Only members of this belfry can start a group while signed
  in. Sign out to start it as a guest with your e-mail." · `agent` "An AI agent can't start it. Use
  a person's account." · `guest_not_saved` "Save your account with your e-mail first, then scan the
  card again." · `unverified` "Confirm your e-mail address first, then scan the card again." ·
  `hashtag_taken` "This hashtag is taken. Try another one." (and the hashtag's line says Taken) ·
  `invalid` + `field`: `hashtag` "Use letters, digits and dashes, 2 to 30 characters.", `email`
  "That doesn't look like an e-mail address.", `name` "Please give your name.", else "Please give
  the group's name, up to 80 characters." · 429 "Too many tries for now. Try again in a few
  minutes." · 503 `relay` / `signer` "The belfry is busy. Try again in a minute." · no connection
  "No connection. Try again." · anything else (401 too) "That did not work. Try again." The form
  stays as typed after each of these. `409 retired` → the retired screen. `409 claimed` + `group`,
  `invite` → **"Someone just started this group"** · "Your text wasn't used; you can join theirs." ·
  the group's name, description and "Steward: ‹name›" when the card's guest link can be read (`GET
  /channel-invites/<invite>`: `channel_name`, `about`, `inviter`) · Join ("Open the topic" for a
  topic) = the card's guest link (19.74).
- **What was typed** is kept on the device for that card (`card-form` in the vault, with the card's
  domain and id; written 400 ms after the last change) and comes back when the card is opened again.
  It is dropped once the card is started, and, as the web does, on `409 claimed`, on `retired`, and
  when the card turns out retired, archived, claimed or unknown.
- **After a claim** (canvas cards/claim-done; the web opens the channel header's mid state, which
  this app does not have): the group opens as usual, with a welcome under its top bar until it is
  closed with its ✕ or the app is restarted: "**Welcome to ‹name›!** You started it. Say hi and share
  something to get it going: a photo, a tip, a question." (a topic: "Welcome to # ‹hashtag›! You
  started it. Share something to get it going: a link, a photo, a question."). After joining from a
  card: "… Say hi and share something: a photo, a tip, a question." / "… No introductions needed:
  share what you know."
- **The demo** (the web's cards, id for id; `DemoCards`): `K7Q2MX` a free group card, `T9PC4H` a free
  topic card, `CXAWMS` claimed (`TPCHAT`: a claimed topic card), `RETRDX` retired, `ARCH9V` archived,
  anything else unknown; `general`, `events`, `market`, `requests` and every channel's id are taken
  hashtags. A claim makes the group as "New group" does, a topic as the server does (a channel
  whose id and name are the hashtag, its description `<topic> · <description>`), and the first
  line "‹name› started this group from a printed card" tagged `["card","1"]`. An address on
  `chat.belfry.example` is the demo's, with or without a session.
- **Not built here** (hooks only): the steward's card section in a group (`GET /groups/<group>/card`,
  `POST /cards/<id>/retire`), the Townsquare's "⬡ New group" / "# New topic" cards, the `["by",
  pubkey]` authorship rule, and the groups key's `["card","1"]` line as a system line
  (`Cards.isCardLine`, `Cards.cardLine` are its rule and words; the feed still shows the event's text).

### 19.73 Printed cards: a visitor's claim, and the session it hands out (2026-11-23; docs/cards.md §2.3; canvas cards/claim-visitor, confirm-code; the web's `claimStart` / `claimVerify`)

Someone with no account in the card's belfry on this phone starts the group with a name, an e-mail
address and a 6-digit code.

- **The form**: as in 19.72, plus "Your name" (100) and "E-mail", and under them "We'll send a 6-digit
  code to confirm it. Already have an account on ‹belfry's name›? Use its e-mail address." Start can
  be tapped when the name is not blank and the address looks like one (`^\S+@\S+\.\S+$`).
- **The key**: both requests are NIP-98 signed by this phone's **applicant key** for that belfry:
  the key the e-mail log-in and the application use (`Onboarding.applicantSecret(domain)`: made the
  first time it is needed, 32 random bytes, kept in the Keystore-encrypted vault as
  `applicant:<domain>`). Nothing is made before the first code is asked. It becomes the session's
  NIP-46 client key.
- `POST <api>/cards/<id>/claim-start` `{"email"}` → `202` → the code screen: "Check your e-mail" ·
  "We sent a 6-digit code to ‹address›. It can take a minute." · six boxes (the sixth digit sends,
  once; the boxes are locked meanwhile, "Starting ‹title›…") · "Not there? Look in your spam folder."
  · "Send a new code (in N s)" (30 s; then "A new code is on its way to your e-mail.") · "Use another
  address" (the form again, as typed; so does the back arrow). `404`, `409 claimed`, `409 retired`,
  `422 invalid` (`email`), `429` as in 19.72.
- `POST <api>/cards/<id>/claim-verify` `{"email", "code", "name", "client": "belfry-android",
  "title", "about", "hashtag"?}` (`Cards.verifyBody`; `hashtag` on a topic card only, 19.72) → `200 {"signed_in": true, "bunker_url",
  "pubkey", "npub", "nip05"?, "group"}`. The answer is a session only when `signed_in` is true,
  `bunker_url` is `bunker://<64 hex>…` (2000 at most) and parses, `pubkey` is a key and `group` an id;
  anything else: "That did not work. Try again." and nothing is kept.
- **Opening the session**: `bunker_url`, `pubkey`, the group, the card and the time are kept in the
  vault (`card-claim`) before the signer is asked, as the native sign-in keeps its answer (19.20):
  the code is spent. Then exactly the path of the e-mail log-in (`Onboarding.open`): connect to the
  signer with the applicant key, ask its public key, which must be the `pubkey` the belfry named
  (else "mismatch": nothing is saved, the kept answer goes), save the session (bunker URL + client
  key, in the vault) as a new account with a clean store, and no guest record (as a log-in onto a
  guest's account: what they are is read from the relay). Then `card-claim`, the applicant key, the
  pending card and the kept form go, the group opens and says welcome (19.72).
- **The signer does not answer** (or the app is killed there): nothing more is asked of the belfry.
  The screen says "‹title› is started" · "Your code was right. ‹the signer's fixed words›" · Try
  again; on the next start of the app a kept answer is tried once and its account opens. It is kept
  one hour; after that the e-mail log-in opens the account.
- **Refusals of the code**: `400 wrong_code` + `tries_left` "That code is not right. N tries left."
  ("1 try left.", "Send a new one." at 0; without the number "Check the e-mail and try again.") ·
  `410 expired` "That code has expired. Send a new one." · `409 hashtag_taken` → the form, as in
  19.72 (the code is not spent) · `409 claimed`: the "Someone just started this group" screen, before
  or after the code (nobody is signed in, no account was made) · `409 retired` → the retired screen ·
  `409 own_key` "This address has an account that signs in with its own key. Sign in with it, then
  scan the card again." · `409 agent` · `409 key_taken` "That did not work. Send a new code and try
  again.": **the applicant key is deleted**, so the next code is asked with a new one (also on a
  `key_taken` from claim-start) · `422 invalid` + `field` · `503 signer` / `relay` "The belfry is
  busy. Send a new code in a minute and try again." (the code is spent; the form's words are "Try
  again in a minute."). `wrong_code`, `expired`, `key_taken` and 503 empty the boxes; no other
  failure touches the key or signs anyone in.
- **Nothing is logged**: no key, code, address or answer is written anywhere but the vault.
- **The demo** (`chat.belfry.example`): nothing is mailed; the code is `123456` (any other: "2 tries
  left"); the right one opens the demo as that person and makes the group there.
- **Not built**: "or tap Confirm in the e-mail" and the board cards/confirm-done (the web shipped
  the code only; the server has no such link). **Built since: 19.89.**

**Resumed while another account is open (the lead's rule, 2026-11-24).** A kept answer that is opened at the app's start never switches accounts by itself: when an account is open, the claimed account is added to the list (`resumeCardClaim(keepCurrent)`: the open one stays the current one) and a sheet says "You're also signed in as ‹address or name›" with **Switch** (opens the claimed account on its new group, with the welcome) and **Stay here**. With no account open it opens as before.

### 19.74 Printed cards: a claimed card is a guest link, and the guest keeps its kind (2026-11-23; docs/cards.md §3; canvas cards/join-*, follow-channel*; web chat fa579cd)

- A claimed card's `invite` (19.72) is used as `InviteLink(<the card's domain>, invite)` through the
  guest-link path that exists: signed out → guest mode at once (19.26; `GET /channel-invites/<token>`,
  `POST /channel-invites/<token>/join`); signed in → "Join with your account?" (no second account);
  already in the group → the group opens, nothing is asked of the belfry. The card is forgotten at
  that moment; the welcome (19.72) shows on the group's first open.
- `GET /channel-invites/<token>` and the answer of `POST /channel-invites/<token>/join` carry
  `"card": "group" | "topic"` for a card's link (absent on every other invite; any other value is
  read as absent: `cardOf`). It is kept: `InviteInfo.card`, `JoinedNew.card`, `JoinedAccount.card`,
  and on the guest record `GuestInfo.card`, saved with the session (`"card"` in the saved guest).
  Nothing reads it yet: it is for the rule that lets a guest in guest mode post in a topic they
  reached by a card (the web's `guestTopic`), built elsewhere.
- Not built here: the boards' "Follow this topic" bar and form, "Sending as a guest · Log in" under
  the composer, followers wording.

### 19.75 Printed cards: who created it (2026-11-23; collective-belfry docs/cards.md §2.2 "Who created it", §4; web chat 802be45 `authorOf`)

A printed card's group or topic is made by the belfry for the person who claimed the card: the
relay only takes those events from the groups key. Each says whose it is in `["by", <pubkey>]`: the
`9007`, the `9002`, the "⬡ New group" post in `general` and the first line in the group (kind 9,
`["p", <key>]`, `["card", "1"]`), as on the `9000`s the belfry writes for someone.

- **The one rule** (`core/model/CardAuthors.kt`, `World.realAuthor(event)`): an event's real author
  is its first `by` that is a key (64 lower-case hex) **only when the event's author is exactly the
  groups key** (belfry.json `groups_key`, else `_groups@<domain>`). A `by` on anybody else's event
  says nothing: that event is its signer's. No groups key known: nothing is trusted. Several `by`:
  the first well-formed one (the web's `find`).
- **Older groups** (claimed before the server wrote `by`): the first `p` that is a key on the
  group's oldest kind 9 tagged `["card", "1"]` signed by the groups key names the claimer, for the
  events of the claim only: the group's `9007` and `9002`, the kind 9 with `["pod", <group>]`, and
  the card line itself. (Stricter than the web, which gives the claimer every event the groups key
  signs in that group, an e-mail card too.)
- **Where it counts.** `Group.creator` (so the group's "Steward" and an event's host), the name,
  face and profile over a message (`Message.author`; `Message.pubkey` stays the signer: only it
  can edit or delete), the "⬡ New group" card in the main channel, the first line in the group, the
  activity log (`World.logWho(group, event)`; a group's `9007` reads "created the group").
  Blocks of messages group by `author`.
- **Android's own**: `Group.relayAdmins` (who may moderate on the relay itself) keeps the key that
  signed the `9007`, never the claimer: the claimer is an admin by role (the claim's `9000` with
  `["p", <key>, "admin"]`) and goes through the belfry (`/group-meta`, `/group-roles`). A kind 9 the
  groups key wrote for someone (`by`) and the card line put nobody in the group's member list (the
  web counts the groups key as a member there until the relay's 39002 arrives).
- **The first line** is drawn as an activity line in the app's words, never the event's text and
  never the card's id: "‹Name› started this group from a printed card" (`… this topic …` for a
  channel; "You started …"; "This group was started from a printed card" when no key is named). It
  has no menu and opens the person's profile.
- **A guest as steward** (docs/cards.md §4): a guest who started a group from a card is put in
  with the admin role and is its steward, of that group only. Nothing in the app hides a group's
  steward controls from a guest: Settings, Archive, roles and requests go by `World.canAdmin(group)`
  (checked by `CardAuthorsTest.aGuestWhoStartedItIsItsSteward`; no change was needed). What stays
  off for every guest: inviting (the belfry answers `403 guest`: the card is their link).
- A kind 9 carrying a `card` or `by` tag is never an "everyday" event (19.22): the snapshot is
  rebuilt, because it names a group's creator.

### 19.76 Printed cards: the town square's cards and the steward's section (2026-11-23; docs/cards.md §2.2, §2.5, §2.6; web chat f10e6b2, 2ba62ff, bcfde49; canvas "Belfry · Group cards": cards/townsquare-new-topic (approved), cards/steward (draft))

**In the main channel.**

- A group: the belfry posts what the chat posts, kind 9 `⬡ New group: <title>[ · <about>]` with
  `[["h","general"],["pod",<id>],["by",<key>]]`. It is the group's card as for any group (19.61), under
  "Created a group", by the `by` person (19.75).
- A topic (a channel whose id is its hashtag; its `name` is the hashtag and its `about` is
  `<topic> · <description>`): kind 9 `# New topic: #<id> · <topic>[ · <description>]`, a line break,
  the chat's link, with `[["h","general"],["t","new-topic"],["channel",<id>],["by",<key>]]`.
  `Special.TopicCard(<id>)` for any kind 9 with `["t","new-topic"]` and a `channel` tag (the card only
  links a channel; who it is by follows 19.75). Drawn as: the header by the `by` person, the grey
  line "started a topic from a printed card", then a card: "NEW TOPIC" with a hash mark · `#<hashtag>` ·
  the topic · its description (links tappable) · "Started by ‹name› · N following" · the button
  **Open**. The topic and description are the channel's `about` split at the first " · "; while the
  channel is not known on this device, the post's own first line without its head. N = the
  channel's member count; left out while the channel is unknown. A deleted channel: "This topic has
  been deleted", no Open. The card and Open both show the channel (`nav.openChannel`). No
  `#new-topic` chip under it. The post's own text is never drawn.

**The card, for its stewards** (a group's or channel's Settings, under Name and Description, where
the web has it): shown to whoever `World.canAdmin(group)` (its stewards, a guest who started it
included, and the belfry's admins).

- `GET <api>/groups/<group>/card`, NIP-98 → `{id, kind, started_by: {name, pubkey}, joined_by_scan}`.
  Asked when Settings open; nothing is stored. `404` (no card in use: none, retired, reset), `403`,
  `405`, `409 unsupported`, no answer: **no section at all**. An `id` that is not six of
  `ABCDEFGHJKMNPQRSTUVWXYZ23456789` (lower case read as upper): no section.
- The section "The card": a row "Card ‹id›" with "Started by ‹name› · N people joined by scanning
  it" ("1 person"; the name is the profile's when the key is known here, else the answer's `name`;
  "you" for me); "Show the card's QR · To print it again" (a sheet with the QR of
  `https://<the chat's host>/g/<id>` and the system's share / copy; no Print button: Android's
  share sheet prints); "Retire this card" in red with "Its QR then says the group is closed to new
  people"; under it "Only the group's stewards and the belfry's admins see this." (`topic` in place
  of `group` for a topic card).
- **Retire** asks first, in a sheet: "Retire this card?", "Its QR will say the group is closed to
  new people. People already in it carry on here.", **Keep it** / **Retire** (red, locks and shows
  progress). `POST <api>/cards/<id>/retire` with body `{}`, NIP-98. Not queued in the outbox: it
  answers at once and the sheet shows a refusal in the app's words per code (`not_allowed`,
  `not_found`, `unauthorized`, `unsupported`, `too_many`, no connection; anything else "The card could
  not be retired. Try again."), never the server's `message`. In guest mode (reading only) it opens
  the Join sheet as every write. Done: the section reads "Card ‹id› is retired: its QR says the
  group is closed to new people. People already in it carry on here. The belfry's admins can reset
  it."; the next time Settings open there is no section (404).
- Not built: the board's date in "Started by Lou on 12 Nov" (the answer has none; the web leaves it
  out too) and "Tap to edit" in place (Name and Description are the form's fields, saved with Save).

**The demo** (`Demo.POD_CARD` "Sourdough starters" started by Sam, I'm in it; `Demo.TOPIC_CARD`
`bike-repair` started by Lena): every event signed by the demo's groups key with the tags above;
the relay's 39001 lists the groups key. `Session.groupCards` answers `K7Q2MX` / `T9PC4H` to whoever
may administer the group, and nothing once retired (in memory). Tests: `CardAuthorsTest`,
`GroupCardTest` (core), `TownCardsTest` (app; screenshots `cards-townsquare`, `cards-group-first-line`,
`cards-topic-first-line`, `cards-steward`, `cards-steward-topic`, `cards-steward-retire`, `cards-log`).

### 19.77 A reading guest posts in a topic reached by a card (2026-11-23; collective-belfry docs/cards.md §3; web chat 8e2b3b2, fa579cd; canvas cards/follow-channel, contribute-compose, contribute-save)

- **The card field.** `GET /channel-invites/<token>` and the answer of `POST /channel-invites/<token>/join`
  carry `"card": "group" | "topic"` for a printed card's guest link (absent on every other invite).
  Read as exactly one of those two words, else nothing (`GuestTopic.card`); kept on the guest record
  (`GuestInfo.card`, saved with the session as `"card"`), so the app opens offline as the same guest.
- **Who.** A guest in guest mode (19.26: no name, no e-mail yet) whose join answer said `"card":
  "topic"`, in the channel of that link and nowhere else (`GuestTopic.here`, `Session.guestTopic`).
- **What goes** (`GuestTopic.mayPost`, checked in `Session.send`; the relay does not enforce it): one
  kind 9 to the groups relay whose tags are `[["h", <topic>]]` and nothing else (the client tag is
  added as on every event; its pictures become `imeta` when it is sent), with image attachments
  only. No `t`, `p`, `e`, `a`: the text is never turned into tags. Queued through the outbox like any
  message (`Session.postGuestMessage`). Everything else a reading guest tries (a reaction, a reply,
  another channel, a file that is not a picture, any API write) is refused as before and opens the
  Join sheet.
- **The screen.** In that topic the composer stands where the Guest mode bar would be
  (`GuestTopicComposer`): placeholder "Share a link, a message, a photo", a photo button (the
  system's picker, images only), no ＋ sheet, no @ or # picker; under it "Sending as a guest · **Log
  in**" (Log in = this belfry's e-mail log-in over the app, as from a members-only event, 19.71; the
  guest session stays until an account's replaces it).
- **After the first post** (a kind 9 of mine in that topic, sent or still in the outbox): one card
  over the composer, "Shared. Don’t lose your account" / "Add your e-mail to keep what you shared,
  get replies and follow this topic." with **Save** (the Join sheet of 19.26: name and e-mail, then
  the 6-digit code) and **Not now** (kept per topic on the device: store key
  `ui:topic-save-no:<topic>`). Once joined they are an ordinary guest with the usual composer.
- **Summary by e-mail** (canvas Cards v45, cards/follow-channel-form; the server, 2026-11-23): when
  such a guest follows the topic through that Join sheet (name and e-mail), the form has one more
  row under the e-mail, "Summary by e-mail": two segments, **Weekly** (the default) | **Monthly**,
  the chosen one with a check mark and a heavier frame; under it "What was said, once a week
  (month). Change it any time." The choice goes in the body of `POST <api>/guest/save/verify` as
  `"summary": "weekly" | "monthly"`. Only then: `Session.guestVerify` drops it for any other guest
  (a group card, an ordinary link, saving an account that has a name), whatever a screen passed.
- **Names.** A reading guest never has a name: anyone's message by a key that is reading somewhere
  and has no profile name is shown as "Guest" (not "Somebody").
- A group card's guest (`"card": "group"`), an ordinary guest link, and the same guest in any other
  channel keep the Guest mode bar and no composer.
- Demo: `Session.demoGuestMode(channel, card = "topic")`. Tests `CardsGuestTest`,
  `CardsGuestEngineTest`, `GuestTopicTest`. Not here: the web's fallback to what its card screen
  recorded for a belfry that does not send `card` yet (the card screens are another branch's).

### 19.78 Followers, not members, in a channel (2026-11-23; Xavier via the lead; Channels canvas v5, note n-followers; web chat 75810d1)

In a channel (a topic: not a group, not an event's chat, not a proposal's; `Followers.followsIt`)
its people are **followers**. Groups, events and proposals keep **members**; the belfry's own
members stay members everywhere ("Members only", the Members place, "a member of ‹belfry›",
"2/12 active members" in About, as on the web). The words, all from `core/model/Followers.kt`:

| Where | A channel | A group |
|---|---|---|
| The summary line and a reference box | "12 followers", "1 follower" | "8 members" |
| The pull-down's row | "Followers" | "People" (Android's word, unchanged) |
| That row's screen, its title; the info tab | "Followers" | "Members" |
| Over a closed one's requests | "Asking to follow · N", then "Followers · N" | "Asking to join · N", "Members · N" |
| Nobody in it | "No followers yet" | "No members yet" |
| The bar when I am not in a closed one | "People ask to follow this channel." + **Ask to follow** | "People ask to join this group." + **Ask to join** |
| The ask sheet's title | "Ask to follow #name" | "Ask to join Name" |
| Who can read it → Closed | "People ask to follow. A steward of this channel approves." | (a group's own three choices) |
| The invite list, someone here already | "Already following" (a guest: "Already in") | "Already a member" / "Already in" |

The wire is unchanged (9021 / 9000 / 39002). Not on Android, so nothing to rename: a Follow button
on a channel's preview card (an open channel is written in at once; the preview bar of Navigation
v2 says so), and the line "Only followers of #x see this" over a comment in an e-mail thread
(`Followers.onlySee` holds the words for when it is built).

An e-mail follow of a channel's announcements (`POST <api>/me/follows`) may be `weekly` since
2026-11-23: the Follow screen lists As soon as possible · **Weekly** ("Once a week, when there was
something new") · Monthly · Not following, as the web's; `weekly` is read from `GET /me/follows`
too, and the Notifications sheet's switch says "· once a week".

Also from that day's web feedback (802be45, 1826857), words only:
- The **activity log** is "Activity log" everywhere: the pull-down's row (it was a row already on
  Android, named "Log"), its screen's title, the info tab.
- Members / Followers has no "Nobody here shares their city yet" line.
- A public channel whose posts are requests says only "🌐 Public: anyone on the web sees this
  channel." under its composer (no "Members can turn a request into a proposal.").

### 19.79 Refusals that can pass, and the return to the foreground (2026-11-23; web chat 92e5012, 3fc34bd, af8e002)

- **The community relay's whitelist.** rnostr (main) answers an authenticated key that is not on
  its whitelist with `restricted: pubkey not in whitelist` (it said `auth-required` before). A guest
  and a removed member get it for good; a member just let in is listed within seconds. For the
  COMMUNITY relay and exactly this reason (`^restricted\b.*whitelist`, case-insensitive;
  `Outbox.notListed`):
  - a CLOSED of the live subscription is opened again after 2 s, doubling up to 2 minutes
    (`Reopen.how` = `BACKED_OFF`, `Reopen.backedOffMs`; the count starts again at that relay's next
    EOSE). Before: never opened again.
  - a send refused that way is tried again with the outbox's back-off for 10 minutes from its first
    such refusal (`OutboxItem.notListedAt`, stored as `not_listed_at`; `Outbox.notListedYet`), then
    it is refused for good with the relay's reason. Before: refused for good at once.
  Every other `restricted:` / `blocked:` of the community relay, and this same reason from the
  GROUPS relay, stay as they were (a send fails for good; the groups relay's refusal is the line or
  the "Almost in" screen below).
- **"Almost in" only on a definite answer.** A refusal from the groups relay counts as being about
  membership only when its words say so and not a limit, a connection or a timeout
  (`Access.aboutMembership`: `^(restricted|blocked)\b|\bpass\b|member|invite|not allowed|not
  permitted`, and none of `rate|limit|too many|slow down|connection|timeout|timed out|later|busy|
  overload|error|network`; the web's `aboutMembership`). Only such a refusal sets the "the relay
  refused you" line and asks the register (`POST /whois`); the full screen still needs the register's
  "no role" (the lead's rule of 2026-11-19, unchanged). A refusal that is not about membership (a rate limit above
  all: `restricted: connection rate limit exceeded`) changes nothing about access, and a
  subscription closed with it is opened again with the same 2 s → 2 min back-off on either relay.
  An ordinary close keeps 2 s, 4, 8… up to a minute. Not ported: the web's "a browser that was ever
  let in never gets Almost in from the relay's word alone" (Android asks the register every time and
  shows the screen only on its "no role").
- **A rate-limited signer request.** A NIP-46 request whose EVENT the signer's relay refuses for
  rate (`rate.?limit|too many|slow down`) is asked again on the same socket after 0.5 s, 1 s, 2 s,
  4 s (`BunkerSigner.rateWaitMs`); refused a fifth time it ends as "the signer did not answer" (the
  outbox tries again later). Before: it waited its whole timeout, dropped the socket and asked once
  more. At most 4 requests are on the wire at once (`MAX_IN_FLIGHT`), so a start's burst of decrypts
  does not earn the limit.
- **Back in the foreground** (`Session.wake`): after the socket check, each relay whose socket
  lives gets a fresh subscription from the last event received (the catch-up marks: the groups relay's
  mark, the community relay's newest event less an hour, gift wraps less three days), so what came while the app slept arrives even when the
  socket survived and the relay dropped or never delivered the live one. A dead socket was dropped
  by the check and subscribes again when it reconnects, as before. Once per 2 s. Diagnostics says
  "caught up on return: … ago".
- Tests: `CardsGuestEngineTest` (the rules, and local fake relays), `RelayTest.bunkerSignerAsksAgainWhenTheRelayLimitsTheRate`.
  Never met a real relay.

### 19.81 Encrypted conversations, format 3: the pure rules and the shared vectors (2026-11-24; collective-belfry docs/encrypted.md with §16–§26; the web's `src/core/enc/core.ts` on branch enc-v3, d7acb17)

Part 1 of format 3 on Android: the rules only, in `core/src/main/kotlin/sh/belfry/core/enc/`, a port
of the web's `core.ts` (change both together). Nothing is wired into `Session`, `DirectMessages` or the
app yet; format 1 (sealed, SPEC 19.64–19.68) is untouched.

- `Enc.kt`: kinds 8570–8575, the limits (20 devices + readers outside them, 100 per people
  conversation, 1000 per group, 60 000-byte envelope events, 40 000-byte packs and rumors, 30-day keys,
  15 minutes in the future, 10-minute grace, 5-minute skew), `Enc.signWith` (sealedcore `signWith`),
  `Enc.valid`, `Enc.withId`, `Fixed` (the seams the vectors fix: dates, one-time key, nonces, aux),
  `EncJson` (JSON written as JavaScript's `JSON.stringify` writes it, keys in the web's order, and strict
  readers: a field of the wrong type = not an event).
- `Lists.kt` (`EncLists`): `parseList`, `chainOf` (gaps, fork, `invalidAbove` from signed belfry lists
  only), `changes`, `listedBefore` (each device's first list ever), `signsAt` / `listedAt` (tri-state:
  null = wait; the OUTER event's date, 10-minute grace after a drop, the per-run 5-minute grace at the
  start of a listing, readers never sign as the account). `Devices` is the three answers of §20:
  `Listed(chain)`, `Service` (exactly the belfry key or the groups key), `Unknown` (wait) — never one
  value for the last two.
- `ConvKeys.kt` (`EncKeys`): `alias`, `listsHash`, `peopleId` / `peopleOf`, `peopleLists`, `deviceSet`,
  `newKey`, `keyRumor` / `acceptKeyRumor`, `peopleEnvelopes` / `openPeopleEnvelope`, `groupEnvelopes`
  (unsigned: the signer signs) / `entryKeys` / `openGroupEnvelope` / `acceptGroupKey`, `pickKey`
  (people: my own account's keys only; group: another member's key only when its entry set is the
  device set; never a service key).
- `Messages.kt` (`EncMessages`): `peopleMessage` (one copy per person, mine silent), `groupMessage`
  (mentions outside, §17.14), `named`, `openPeopleMessage` / `openGroupMessage`, `acceptPeopleMessage` /
  `acceptGroupMessage` (`Verdict` OK / WAIT / NO).
- `Packs.kt` (`EncPacks`): `packs` / `openPack` (only from a device on my current list listed before me,
  never with gaps, never from a reader), `ask`, `answer`, `readAsk`, `readAnswer`.
- `Rules.kt` (`EncRules`): `declare` (once per K), `clearAfterKey`, `peopleLimit`, `groupLimit`,
  `clearInGroup` (§16.9). Encrypted files in a group reuse `DmFiles` (§23).
- Vectors: `vectors/encrypted.json`, copied byte for byte from the web chat's enc-v3 (d7acb17, written by
  its `tools/vectors/gen-encrypted.mjs`; sha256 16efbbc8…2fe, pinned by the test). `EncryptedVectorsTest`
  runs every section and case as the web's `tools/vectors/check.mjs` does, fails when the file gains or
  loses a section, and also makes again, byte for byte, everything the generator made with fixed inputs
  (lists, the key rumor, people and group envelopes, messages, packs and the 400-key split, asks,
  answers, the group file). Errors never carry a secret or a rumor's text.

### 19.82 Encrypted conversations, format 3: the format of a belfry, device lists, the key store (2026-11-24; collective-belfry docs/encrypted.md §2, §3, §12, §13, §16.4–16.7, §17.1, §17.3, §17.4, §17.7, §17.13, §18.1, §18.5, §20, §23, §24, §25, §26; the web's `src/core/enc/runtime.ts`, `access.ts`, `model.ts` `groupWriteMode`, `dm.ts` `deliver` on branch enc-v3)

Part 2 of format 3 on Android. Nothing sends format 3 yet (part 3 encrypts, part 7 does private groups);
format 1 (SPEC 19.64–19.68) and the demo are unchanged.

- **The format of a belfry** (`core/enc/Format.kt` `EncFormatState`, `core/engine/Enc3Store.kt`
  `EncFormatCache`). belfry.json's `encrypted` is read by `Community.parse` into `Community.encrypted`
  (`none` = no object, `1`, `3`, `other` = an object with another or no format) and kept with the
  community copy (a 304 needs it; a copy from an older build without it is read again whole). Only a
  SUCCESSFUL read (`Session.readBelfryJson`: a 200, or a 304 on a copy that says it) feeds the cache:
  vault name `enc-format:<domain>`, device-wide (no slot: it outlives sign-outs and account switches).
  An explicit 1 or 3 decides; 3 is for good (§17.13); no object decides 1 only for a belfry that never
  showed one. The format a write uses (`writeFormat`): 3; 1 at once when no `encrypted` object was ever
  seen from that belfry (the web's P3, 515400d: an older server); a 1 read at most 5 minutes before;
  else unknown — read again (3 s) when the table needs it, still unknown = held.
- **What to write** (`core/enc/Writes.kt` `EncWrites`, `EncWrite` = `V1` | `V3(plan)` | `Clear` |
  `Hold(reason, who)`; `Session.encWriteDm(conv)` / `encWriteGroup(id, kind, tags)` for part 3 / 7).
  People (`n:` / `m:`): demo → V1; ever seen encrypted here → V3 whatever the format; unknown format →
  Hold(FORMAT); `m:` on 3 → Hold(MAIL), on 1 → V1; `n:` on 3 → V3, or with a guest (or from a guest's
  session) Clear when never encrypted, Hold(GUEST) when it was; format 1 → V1. Groups: demo → V1; a §16.9
  kind → Clear (format 3 or ever) else V1; a key seen → V3; format 3: private metadata → V3, known →
  Clear, unknown group → Hold(GROUP_UNKNOWN); unknown format: private or unknown group → Hold(FORMAT),
  else V1; format 1 → V1; a guest's session → Hold(GUEST) wherever the group is (or waits to be)
  encrypted. V3 becomes final only after `Enc3.peopleReady` / `groupReady`: lists read whole on this
  connection, this device listed, no list = Hold(NO_LIST) (never the account key), fork or invalidAbove =
  Hold(FORK), the only other person without a device = Hold(NO_DEVICE), over 100 = Clear when never
  encrypted else Hold(TOO_MANY); a group skips members with no list after a second read (§23) and guest
  members (§25), refuses over 1000. Words: `EncText.held`.
- **Device lists** (`core/engine/Enc3.kt`, `Enc3`; only for a member's session with a device key: never
  the demo, never a guest's session, §25). 8570s from the belfry key of belfry.json are kept in the store
  like any event (never pruned). Live subscription on the community relay:
  `{kinds:[8570], authors:[belfry], "#p":[me, my conversations' people, anyone wanted], limit:300}`
  (no `since`); `want(accounts)` adds a person a key or seal waits on and reads now (30 s apart);
  `readLists` pages to the end and counts only when complete on this connection; `wholeChain` reads an
  account's whole chain on demand (gaps). `devices(account)` is `Devices.Listed / Service / Unknown`;
  `warnings` (fork, invalidAbove, gaps) and `changes` are for part 5.
- **This device on my list** (§3, §17.4): `Enc3.here()` = YES / NOT_YET (first 60 s) / NOT_LISTED /
  FULL (twenty devices listed without this one and twenty or more chat sessions in `/me/sessions`;
  readers are outside the twenty and never this device). Only on a belfry this device knows as format 3,
  Messages shows the line "This device isn't set up for encrypted messages yet · Try again"
  (`Enc3SetupLine`, `Session.enc3TryAgain` reads my list again) or "You have 20 devices signed in ·
  Remove one to read encrypted messages here". Senders hold (`NOT_LISTED`, `FULL`).
- **The key store** (`EncKeyStore`, `ConvKey`): K → k, conversation (`n:<others>` / `n:<me>` / `g:<id>`),
  maker device, date, mine, service, group, lists or entry set, people; the conversations ever seen
  encrypted (with their first key's date) and small notes. One record per account slot in the vault
  (`enc-keys` / `enc-keys@<slot>`: the app's `Secrets`, AES-256-GCM under an Android Keystore key, name
  bound as associated data), naming its account and checked on load; wiped at sign-out
  (`Session.signOut`, `Onboarding.signOut`), later writes refused. Declare once (§17.12): `putKey` keeps
  the first K. Version-1 letterbox secrets stay in `SealedKeyStore`.
- **The device's reads marker** (§12): once per device, when it is on my list: kind 30078
  `["d","belfry:device:reads"]`, `["v","3"]`, content "", to the community relay through the outbox as an
  `OutboxItem.byDevice` item: signed at sending by the device key (dated then), never by the signer;
  the signer being down does not hold it back. Sent once (a note in the key store).

### 19.83 Encrypted conversations, format 3: people conversations, reading and writing (2026-11-24; collective-belfry docs/encrypted.md §1, §4–§6, §9, §10, §12, §13, §16–§21, §25–§28; the web's `src/core/enc/runtime.ts` and `dm.ts` on branch enc-v3)

Part 3 of format 3 on Android: private messages, group messages between people and Notes to myself (one person) are
read in both formats always and written in format 3 when SPEC 19.82's decision says V3. Private groups are part 7;
the screens of parts 4–6 (Who can read this, Ask for earlier messages, the device cards) are not here.

- **Reading.** The community relay's live subscription has `{kinds:[8571, 8572], "#p":[me], since: last seen − 1 h,
  limit 300}` (ordinary catch-up, §17.11), and once per authenticated connection the same filter is read whole, paged
  (`Session.enc3CatchUp`). Envelopes for my account (8571, no `h`) are kept in `Enc3` (at most 2000) and judged by
  `takeEnvelopes`: my device's entry opened (a bad one, or one with no entry for this device, is set aside and never
  blocks, §17.12), the envelope's `d` must be the alias of its K for me, the key rumor judged by
  `EncKeys.acceptKeyRumor` with the three-way `Devices` (wait = the people's lists asked, judged again when they come;
  never marked done), accepted keys declared once (§17.12) with: conversation `n:<others>` from its `p` tags, maker,
  date, mine (maker on the list the rumor names for my account, §17.8), service (made by the belfry key or the groups
  key), lists, people. A people 8572 (`DirectMessages.offer` takes those with `["p", me]` and no `h`) is opened by
  `Enc3.open`: its key by `d`; not held → the envelopes here, then `{kinds:[8571], "#p":[me], "#d":[alias]}` read (once a
  minute per alias whatever came live, at most 50 tried); `EncMessages.openPeopleMessage`, then `acceptPeopleMessage`
  (outer date, grace, readers never as the owner, the rumor's people = the key's). OK: the rumor goes to the existing
  pipeline exactly as an opened sealed rumor (14, 15 with its file, 1301; 7 / 5 as reactions; any other kind ignored),
  the item marked `Dm.enc`; a NIP-17 copy never replaces it. WAIT: kept (store `dm-enc3-kept`, at most 500, across
  restarts), judged again at every pass and when keys arrive (`Enc3.onKeys` → `DirectMessages.keysArrived`), never
  marked seen; a signer on no list of the author is dropped only after a complete read of the author's whole chain on
  this connection. NO: dropped (seen). What a waiting one shows (§9): its key here → a placeholder in its conversation
  ("Opening this message…", `Dm.opening`, no menu); no key yet → counted (`DmSnapshot.openingCount`, a line in
  Messages); a complete `#d` read found envelopes and none has an entry for this device → "Can't be read on this
  device" (`unreadableCount`, a line in Messages; part 5 adds Ask). Without a format-3 runtime (a guest's session) an
  8572 is left alone, not seen.
- **Version 1 and NIP-17 keep being read** (§12). An unencrypted private message is NEVER dropped, whoever wrote it (§25
  "Reading", 2026-12-26: guests have device lists too; builds up to 0.29.6 dropped those of an account with a list). Those come
  back once (`Session.plainAgainOnce`, `DirectMessages.plainAgain`: the copies to me since this phone knows format 3, a few at a
  time): unread as usual, no notification, taken-back ones stay away, said on top of Messages ("3 private messages that this app
  had hidden by mistake are back: Lina Moreau, Tom.") and counted in Diagnostics. While this phone can't tell whether a
  conversation has a key such a message says "Not encrypted" too (`DmSnapshot.notEncrypted`): its keys not read whole = all; an
  envelope or 8572 for my account it can't open, from before it was first on my list = those from that date on
  (`Enc3.cannotTellFrom`). A wrap whose opening fails with anything but a lost connection is tried 15 times in all before it
  is let go. §17.2: an unencrypted message (NIP-17
  or NIP-04, not e-mail) dated after its conversation's first key known here shows "Not encrypted" (`Dm.clear`, the
  mark and a sheet) and an unencrypted reaction or take-back there never acts; both are judged again whenever keys
  arrive (`Dm.plain` / `DmReaction.plain`). "Ever encrypted" = a key of the conversation held, or a message opened under
  one (`Enc3.noteEncrypted`, kept in the key store). An envelope without my entry can't name its conversation (the
  alias hides it), so it doesn't count there.
- **Writing.** `DirectMessages.deliver` asks the session first (`DmHost.encWrite` = `Session.encWriteDm`, SPEC 19.82):
  V1 → the ways of before, unchanged; Clear → NIP-17; Hold → the message stays on the device with its text
  (`heldWhy = enc3:<REASON>[:<who>]`, `DmSnapshot.enc3Hold`, the words of `EncText.held`, Try again =
  `Session.retryHeldDms`, Cancel as before; a reaction is refused at once with the words); V3 → `Enc3.encryptPeople`:
  size checked first (40 000), the key = `EncKeys.pickKey` (mine, made for exactly the plan's lists, < 30 days, not
  future-dated, never a service key) or a new one (`newKey`, `keyRumor` with each person's list id,
  `peopleEnvelopes` for every device and reader of every person, split at 60 000 bytes), kept in the vault with its
  unconfirmed envelope ids and what makes them again (`ConvKey.unconfirmed`, `MadeKey`) BEFORE anything is queued;
  then `EncMessages.peopleMessage`: one 8572 per person who has a device (mine with `["silent","1"]`), each under its
  own one-time key, the seal signed by the DEVICE key locally. Nothing of it goes through the signer. Held messages
  are decided again at each pass and every 5 s / 30 s while held (`hasHeld`).
- **Order and resending (§5, §18.1).** Envelopes are queued on their own (no `dm`, lane `k:8571:<alias>`), the copies
  with `OutboxItem.encKey` = K. `Session.sendOne` lets a copy go only once K's envelopes are confirmed out
  (`Enc3.envelopesFirst`: confirmed by `Session.sent` → `envelopeSent`); one that isn't queued any more (refused for
  good, lost) is made again from `MadeKey` with fresh dates (same K) and queued first, at most 5 times a run, then the
  copy fails ("could not be stored"). A refused envelope leaves the outbox. A copy refused for good (its date, after a
  long wait) makes the message's copies again once by itself (`dm-enc3-out` keeps the rumor until every copy is out);
  after that it says Not sent and Retry makes them again.
- **"‹name› won't get this"** (§17.5): in a conversation with others, a person whose list has no device gets no copy;
  my message carries `Dm.notTo` and the line under it (`EncText.wontGet`). Alone with such a person: Hold(NO_DEVICE).
- **No version 1 on format 3** (§12): with the device's cached format 3, `SessionSealedPorts` publishes and signs
  nothing (`v1Writes`): no roster, anchor, request (8562), hand-over (8561), confirmation (8563), name record or
  letterbox wrap; `sealedStart`, the upkeep and the 2-minute poll do nothing of version 1. Reading version 1 goes on.
  On format 1 everything is as before.
- **E-mail (§10; the lead, 2026-11-24).** Out: on format 3 an e-mail (to an address, or as a shared inbox) is an 8572
  of the people conversation {me, belfry key}: the rumor gets `["p", <belfry key>]` (added whenever this device knows
  the belfry as format 3), the belfry key is one more person (SERVICE: its own key is its device and its envelope's
  entry), my copy silent; no gift wrap to the bridge. `EncWrites` sends `m:` on format 3 (V3; a guest's session holds:
  GUEST); `Session.encWriteDm` plans it with the belfry key (none known → NO_LIST). The mail server opens it as an app
  does (docs/encrypted.md §27). Reports stay kind 7679 to the account key, read as before. In: an 8572 by the belfry key
  in {belfry key, me}, opened like any (its key `service`, never sent with); its 1301 is placed like the bridge's (the
  belfry key counts as the bridge for it), "By e-mail" as today.
- **No typing indicators in the clear** in a conversation seen encrypted or, on format 3, in any people conversation
  (no 21059 sent or shown); since 2026-12-08 their typing is a 28572 (19.51, typing.md §7). No link previews exist in conversations (a guard comment where the composer is).
- **Push** needs nothing: the belfry announces a person's 8572 as a `dm` payload like a 1059, `["silent","1"]`
  respected (server side), and the app shows any `dm` payload the same way.
- **Demo** keeps format 1 (`localOnly`: the decision is V1, nothing is subscribed or opened).
- Tests: `Enc3PeopleTest` (fake relay, two devices, the belfry as mail server): every reading verdict, junk envelopes,
  no entry, a list arriving late, a new device of the author, a stranger dropped, a reader as owner refused, plain
  NIP-17 from a listed account dropped on 3 only, clear after the key never acting; key reuse, new key on a list change
  and after 30 days, envelopes first and made again, the silent copy, device-signed seals and no signer, the holds
  with their words and Try again, never clear once encrypted, format 1 unchanged, mail out to the belfry key and mail
  in, the version-1 ports silent on format 3. The sealed v1 tests are unchanged.

**Never encrypted, from a complete read (§17.2 / §25; the lead, 2026-11-26).** Before a people conversation goes unencrypted (a guest in it, or over 100 devices), `Enc3.neverEncrypted` reads every envelope and message for me (paged, after AUTH): if the read doesn't complete, if any alias stays unresolved (it may be this conversation: a new device can't open envelopes made before it), or if a key of the conversation is found, the message is held (GUEST / TOO_MANY), never sent unencrypted. This device's memory alone never decides it.
- **A guest's word must be fresh** (docs/encrypted.md §25, 2026-12-26): unencrypted because somebody (or my own session) is taken
  for a guest only when the belfry's `/whois` said "guest" within the last minute (`Session.rolesNow`, both clocks); one it leaves
  out is no guest; no answer = held (`HoldReason.FORMAT`), whatever the join events or an older answer say. Decided again where a
  copy leaves the outbox (`Session.plainGate`, also what was queued before): nothing has left = made encrypted under the same id,
  from my own waiting copy (`DirectMessages.encryptInstead`); some copy has left = it finishes the old way, "Not encrypted" for
  good, never made again. E-mail and outside messages are not asked about. A message that comes both ways is one, marked for
  good whichever copy came first. A receipt is never held: no answer, not sent. A belfry without `/whois` gives no answer either:
  there a conversation with a guest waits, which is meant (every belfry with format 3 has it).

### 19.84 Encrypted conversations, format 3: the screens of people conversations (2026-11-24; Encrypted canvas encrypted/list, conversation, who-can-read, who-agent, laptop-who, state-fetching, state-held, not-before, email, email-who, not-large, edge-no-device, edge-no-device-group, edge-grew-100, edge-21st; collective-belfry docs/encrypted.md §1, §9, §11b, §17.5, §25; the web's `src/ui/WhoCanRead.tsx`, `Messages.tsx` on branch enc-v3)

Part 4 of format 3 on Android: what people see of SPEC 19.83. Words: `core/engine/Enc3View.kt` `WhoText` (the web's, where
the boards and the web differ the web's) and `EncText`.

- **What the screens read**: `Session.enc3View` (`Enc3View`): `format3`, `encrypted(conv)` (a key of it held or a message
  opened under one), `firstKeyAt(conv)`, `count(account)` (devices + readers of the current list; null while unknown),
  `mine()` (my current list, when each key first appeared on my lists, this device's key; null = not set up),
  `sessions()` (`/me/sessions`: the names of my devices, by client key). Null in the demo and for a guest; tests and
  screenshots set `Session.demoEnc3View` (`DemoEnc3View`) and `demoEnc3State` (the demo itself stays format 1).
- **The lock** next to the name at the top of a conversation, never in the Messages list (and on format 3 Notes to myself
  has no lock in the list either): a people conversation `encrypted` here (the web's rule: none for a conversation never
  encrypted, so a conversation over 100 devices from the start has no lock and says nothing, encrypted/not-large); an
  e-mail thread whenever the device knows the belfry as format 3 (its mail is encrypted on the belfry, §10). The lock has
  the words "Encrypted: see who can read this" (e-ink: never colour alone). On a format-3 belfry the version-1 lock and
  Encryption screen never show in a conversation, nor version 1's device lines ("Maya added a device") and "Not sealed"
  marks; the Notes line's lock opens Who can read this; format 1 is unchanged.
- **Who can read this**: a ModalBottomSheet; beside the conversation (a 360 dp panel with Close) when the window is at least
  1000 dp wide (encrypted/laptop-who). The lead line ("Only Maya’s devices and yours…", "Only the devices of the people
  here…", "Only your devices…"); Others: each other person (a face, the name, "2 devices", "…" while the list is unknown),
  never which devices, never expandable (no line saying so: Encrypted v50); my name "(you)" with my
  count, my devices by the name `/me/sessions` gives them ("A device" when it names none), "This device" marked in words,
  "Added 12 Aug"; my agent (a reader on my list) as "Your agent · access given …". No list here: "This device isn’t set up
  for encrypted messages yet." Then How it works (§1: what it protects and what the belfry still sees; "Only the devices above can read this
  conversation."). In an e-mail thread:
  "On the belfry, only your devices can read this conversation.", the correspondent "By e-mail · not on this belfry", and
  the E-mail paragraph. The trash icon on my devices (the web's v19) is not here: removing a device is part 5's.
- **Message states**: Opening this message… with a spinner, offline "Opens when you’re back online" (`Status.online`);
  held (19.83's words, Try again · Cancel, Try again = `Session.retryHeldDms`); Not encrypted (19.83); "‹name› won’t get
  this"; the not-before line "Messages after this are encrypted. Earlier ones are not." once, before the first message at
  or after the conversation's first key, when an unencrypted (`plain`, not e-mail) message came before it.
- **The 21st device** (encrypted/edge-21st) in Messages: "You have 20 devices signed in" / "Remove one to read encrypted
  messages here." / "Your devices ›" (Me › Devices, SPEC 19.86).
- Tests: `Enc3ScreensTest` (the lock only where encrypted, v1's lock never on format 3 and kept on format 1, no lock in the
  list, my device names and only counts for others, my agent, the e-mail explanation, Try again calls the retry, the
  not-before line once); pictures `Enc3ScreensShotsTest`.

### 19.85 Encrypted conversations, format 3: a new device, the card on my other devices, the warnings, the first screen, the removed device (2026-11-24; collective-belfry docs/encrypted.md §7, §11, §12, §16.3, §16.6, §16.12, §17.6, §17.7, §18.3, §20, §26, §28; the web's `src/core/enc/runtime.ts`, `src/ui/EarlierLine.tsx`, `App.tsx`, `Sealed.tsx` on branch enc-v3; Encrypted canvas encrypted/new-*, transition, card*, laptop-card, removed-device, signout-only, lost-all*, edge-added-removed, edge-two-lists, first-screen)

Part 5 of format 3 on Android. Pure rules and every word: `core/enc/Device.kt` (`EncDevice`, `EncDeviceText`,
`Enc3DeviceState`); the runtime: `core/engine/Enc3Devices.kt` (`Session.enc3Devices`, beside `Enc3`; null wherever `Enc3`
is: the demo, a guest's session, no device key). Its notes live in the account's key store (`Enc3.note`), wiped with it.
Nothing of this shows on a belfry this device doesn't know as format 3 (`Enc3DeviceState.on`); there the version-1 Allow,
waiting and Start fresh screens (`SealAskHost`, `FreshElsewhereHost`, the locked block, the waiting lines, the v1 device
cards) keep showing, and on format 3 they never do.

- **Signed by the device key** (never the signer): the ask (8574), the answers (8575), the seal inside each key pack, and the
  NIP-98 of `GET /api/v1/sessions/removed`. A pack's outer 8573 is signed by a one-time key. All go through the outbox as
  signed events to the community relay (`Session.enqueueSigned`). The community relay's live subscription adds
  `{kinds:[8573, 8574, 8575], "#p":[me], limit 300}`; each authenticated connection reads them whole (`enc3CatchUp`).
- **A new device** (§7.2–§7.3, §16.12): the line "Earlier messages are on your other devices · Ask for them" at the bottom
  of Messages and above the history of a conversation seen encrypted here (`Session.encConvHere`), when messages for me
  can't be opened here (`DmSnapshot.unreadableCount` + version-1 `lockedCount`) and this device is on my list. In Messages
  it names my older devices (`EncDevice.older`: on my current list, listed before this one) by their own names from
  `/me/sessions` ("Safari on iPhone and Safari on Mac can share them with this one"; any unnamed → "Your other devices").
  Only version-1 messages missing (encrypted/transition): "Messages from before ‹the day this device first read format 3›
  were encrypted the old way. ‹names› can share them." Ask = `EncPacks.ask` (`["p", account]`, content ""), once
  (`EncDevice.mayAsk`); after that "Asked your other devices · Earlier messages arrive here when ‹names, or› is next open
  · Your devices"; asked again by itself (the 30 s look) after 24 h or when another device of mine appears on my list,
  while messages are still missing. When a pack opened, a quiet line above the history: "Earlier messages shared by
  ‹name›". None of my devices listed before this one (lost every device, §8 / encrypted/lost-all): "Earlier messages can’t
  be recovered · None of the devices that could read them is signed in any more. New messages work as usual." — in
  Messages with OK (said once, kept), in a conversation without.
- **Key packs taken** (§7.5, §16.3, §17.6, §18.3): an 8573 with `["d", this device]`, `["p", me]`, opened by
  `EncPacks.openPack` only when my chain has no gaps (my whole chain read first; with gaps the pack waits, never judged) and
  only from a device on my current list listed before this one (never a reader, never a younger or unlisted device).
  People keys (`ConvKey.rumor` kept), group keys (`group`, maker = the sharing device) are kept with `mine = false`: they
  read, never send (§17.8, §19). A K held already is never replaced (`putKey` declares once). Version-1 letterbox secrets
  (`["v1", lb]` rumors) go to `SealedEngine.takeV1Secrets` (checked against lb, never replacing). Then the messages
  waiting are read again.
- **The card on my other devices** (§7.4, §6.4, §17.6, §17.7, §17.9; `EncDevice.cards`): for each list of mine after the
  first one this device saw (`firstN`), every device added that is still on my current list and was listed after this
  device, not answered: "‹its own name› was added · Today 9:40 · Share your earlier messages with it? If this wasn’t you,
  remove it." with Share earlier messages (the button) and Remove this device; no Not now. Answered once for every device
  and conversation: an 8575 counts (`EncDevice.answers`) only when signed by a device on my current list listed before the
  device it is about, no list missing, never a reader; an `e` answer is about the device whose ask it names. A card shown
  here that another device answered leaves one line ("Safari on Mac shared earlier messages with Chrome on Android").
  Readers' cards (an agent given access, §17.9) are computed (`DeviceCard.reader`) and drawn by part 6.
- **Share** (§7.5; `Enc3Devices.share`): only from a device listed before the new one; online (the envelopes for my
  account are read whole first: what this device can open, `Enc3.readMyEnvelopes`); every key held (`Enc3.allKeys`): people
  keys as their rumor (as received, or as made here; else rebuilt from k and the people), group keys as `["K"]["h"]` rumors,
  every version-1 letterbox secret as a `["v1", lb]` rumor; `EncPacks.packs` (≤ 40 000 bytes each, seal by this device) to
  the new device, queued in order with progress ("Sharing earlier messages… n of m"); then the answer "shared"
  (`["device", d]`, or `["e", ask]` when its ask was seen). "Earlier messages shared with ‹name›".
- **Remove** (§7.6, §16.6): asks first ("Remove ‹name›? · It’s signed out at once and can’t read new messages. If you didn’t
  add it, someone used a code sent to your e-mail: change your e-mail password."), then `POST /me/sessions/revoke` with
  `bunker_pubkey` (its `/me/sessions` row) or else `client_pubkey`, and `by` = this device's pubkey
  (`BelfryApi.revokeDevice`; a 404 = "This belfry can’t do that yet."); then the answer "removed"; "‹name› was removed."
  A reader (part 6, the first screen): `POST /agents {pubkey, reads: false}` (`BelfryApi.agentReads`).
  The same Remove (asks first, same words) is the trash icon on each other device of mine and my agent in Who can read
  this (SPEC 19.84's sheet / panel; `WhoContent(onRemove)` → `Session.enc3RemoveFirst`); never on This device.
- **Warnings** (§17.7): a device added and removed again while this device was away ("‹name› was added and removed while
  you were away · Yesterday 23:20 to 23:48 · If you didn’t add it, someone used a code sent to your e-mail: change your
  e-mail password." OK only, kept); two different lists of my devices or a newer signed list that isn't valid (fork /
  invalidAbove: "Your belfry gave out two different lists of your devices", kept for good once seen); an envelope for my
  account with an entry for a key never on my lists ("A device that was never on your list got your messages"; the keys
  kept in the key store across restarts). Both with Your devices (Me › Devices since part 6, SPEC 19.86).
- **The first screen** (§18.3; encrypted/first-screen): once per device, on the first list of mine it is on, the other
  devices and readers already on it, each with "Added ‹day›" (its first list) or "Your agent · access given ‹day›" and
  Remove (asks first), then Continue. A full-screen dialog over the app (`Enc3FirstScreenHost` in `AppRoot`).
- **The removed device** (§16.6, §26): `GET <api>/sessions/removed` signed by the device key (`BelfryApi.sessionsRemoved`;
  `{removed, at, by_name}` read strictly) when the session starts, back in the foreground (`Session.wake`), every 5 minutes,
  and when a relay refuses my session (AUTH refused, or a CLOSED `auth-required:` / `restricted:`); at most every 30 s.
  The answer also has `why` (`you` = my own signed request, `app_off`, `belfry` = anything else, also when it isn't said) and
  `list`, the account's newest 8570 as the belfry signed it, when it doesn't name the device: a device that was closed when
  it was removed can read nothing on the relay any more. No answer (offline, 503): nothing changes. `removed: true`
  (`RemovedHere`):
  - **Clears** ONLY when `why` is `you` AND the lists held here and the answer's, judged as ONE chain (`EncDevice.dropped`),
    show the device was dropped: one names it, the newest doesn't; a fork or a newer list that isn't valid proves nothing.
    Lists count only under the belfry key this device held when it saw itself listed (note `listed-key`, once per device
    key, from every valid list held that names it, whoever signed it: by two keys = never; `Enc3.removalChain`); another key in belfry.json since: closed, nothing cleared.
    (No `list`: mine are read on the relay, if it answers.) Then `Session.enc3Removed` → `AppState.watchRemoved`: the account
    is signed out without revoking (`Onboarding.signOut(revoke = false)`: its session, store with drafts and outbox,
    version-1 and format-3 keys deleted) and one screen shows (`RemovedDeviceScreen`): "This device was removed · ‹by_name, or
    Another of your devices› removed it today at 9:52. Your messages were deleted from this device. They’re still on your
    other devices. · Sign in again".
  - **Closes** in every other case (`Onboarding.close`; `AccountRecord.closed` = the why): the session stops, everything it
    keeps stays, its push key, opened files and notifications go. It opens nothing and connects nowhere; a link to that
    belfry adds an account. `Phase.Closed` → `ClosedAccountScreen` (encrypted/signed-out): "You were signed out on this phone.
    Your messages are kept here. They open again when you sign in with the same account. · Log in · Clear everything here"
    (asks once: the only device, or "stay on your other devices" when the newest list names another device that isn't a
    website; `Onboarding.othersHold`), with "‹Community› no longer accepts this app." for `app_off`, and "3 messages
    haven't been sent yet." (`Onboarding.waiting`), and the phone's other accounts. No person's name on it nor in the accounts
    lists for it (`AccountRecord.shownName`): whoever finds a lost phone reads it. Its old device key signs that one question
    and nothing else, and goes when it clears or before a new session is stored. Closed by `you` without a proof: asked again every 30 s for 5 minutes, then at each start.
  - **Signing in again** with the same account opens it with a new session and a NEW device key (`Onboarding.newDevice`, before
    the account counts as open): nothing the old key sealed or signed goes. What waited (`Outbox.afterSignIn`; the same on the
    three apps): written under a day before, it goes. Older: messages (private, e-mails, files, in groups, thread replies)
    stay as "Not sent: it was written more than a day before you signed in again. Try again sends it."; reactions (7),
    deletions (5), edits (1010) and what is made (2100, 2103, 1068, 9007 with ALL that group's own waiting settings, people and roles, in order: `Outbox.setsUpGroup`, also in the sending loop's
    rule for old calls, `Outbox.tooOldIn`) go;
    everything else (2101, 31925, votes, settings, membership) is dropped with a record in the log. Private messages are
    sealed anew from their kept text (`DirectMessages.K_RESEAL`); one the others have, whose copy for my own devices waited,
    is not unsent. On top of Messages: "1 message you wrote before is being sent now." and "1 message wasn't sent. Send it
    again if you still want to." Cut short anywhere, nothing is lost.
  - **Every account of the phone** is asked about at each start and each return to the front, with its own device key
    (`Onboarding.checkEnded`): those that aren't open, closed ones, and an open guest's (`endedWithoutLists`).
  A list that drops this device, coming in live, is asked about at once.
- **Signing out of the only device** (encrypted/signout-only): on format 3, this device alone on my list and holding keys
  (`EncDevice.onlyDevice`): "This is your only device · If you sign out, your earlier encrypted messages can’t be read
  anywhere, ever. New messages still reach you when you sign in again." Add another device first (Link a phone or
  tablet) · Sign out anyway · Cancel, before it happens (`Enc3OnlyDeviceDialog` in Me).
- **Words**: the web's where it shipped words different from a board (Remove's text, "‹name› was removed."); the boards'
  for what the web didn't ship (the transition sentence, the first screen as a screen with Remove on each row, the time
  range of added-and-removed). The fork / strange texts point at "your devices" (Me › Devices, SPEC 19.86).
- **Demo**: stays format 1 (no runtime); tests set a state by hand (`Session.demoEnc3Device`, `demoEncConvs`,
  `demoShares` / `demoRemovals`).
- Tests: `Enc3DevicesTest` (core: asks once / 24 h / a new sibling and asked again by the look; answers only from older
  listed non-reader devices, an `e` answer about its asker, answered once for all with the line on a third device;
  added-and-removed; packs built with people, group and version-1 keys and opened, never replacing a held key, refused
  from a younger or unlisted device and kept while my chain has gaps; Remove revokes with `by` then answers; the wipe
  needing both conditions and never offline; the removed answer read strictly; the first screen once; the warnings kept
  across restarts; the only device), `Enc3DeviceTest` (Robolectric: Share once per tap, Remove asks first, Ask once,
  nothing on format 1), `Enc3DeviceShotsTest` (pictures, by hand).

**The first screen is removed (Xavier, 2026-11-24, Encrypted canvas v33).** No "These devices can read your messages" screen after sign-in (in 0.9.1 it could not be left on a phone; 0.9.2 made it leavable; 0.9.3 removes it). Instead, Notes to myself's header on a format-3 belfry says "Encrypted for your N devices" (N = the devices on my current list, my agent not counted; "your device" for one), and a tap on the header opens Who can read this ("Only your devices can read your notes."). The fixed first line of Notes stays for version 1 only. The core still works out `Enc3DeviceState.firstScreen`; nothing shows it.

### 19.86 Encrypted conversations, format 3: Me › Devices, One device, my agent's access, the reader card (2026-11-24; collective-belfry docs/encrypted.md §11, §16.5, §17.4, §17.9, §18.3, §28; the web's `src/ui/WhoCanRead.tsx` `EncDevicesScreen` / `AgentAccess` / `RemoveSheet`, `src/ui/EarlierLine.tsx`, `Profile.tsx`, `Sealed.tsx` on branch enc-v3, f76fec5; Encrypted canvas encrypted/devices, device, devices-agent, agent-access, agent-access-confirm, agent-access-on, edge-agent-card, card-remove)

Part 6 of format 3 on Android. Words: `core/enc/Device.kt` `EncDeviceText` (the web's where it shipped words different from
a board; the boards' where it shipped none). Runtime: `Enc3Devices.removeListed / agentReads / readerOk`; the screens read
`Enc3DeviceState.devices / readers / added / here / sharedWith` (my current list, set on every list check). Nothing here on a
belfry this device doesn't know as format 3 (`Enc3DeviceState.on`): there Me keeps the version-1 Devices and Signed-in devices.

- **The truth is my list.** Which devices exist, and whether my agent reads, come from my current list (`["device", k]`,
  `["device", agent, "reader"]`), never from what this device did; `/me/sessions` only names the devices (`device`, else
  `application_name`; "A device") and says when each was last active.
- **Me › Devices** (`Routes.DEVICES` → `DevicesScreen` → `Enc3DevicesScreen` on format 3): "These devices can read your
  encrypted messages."; every device of my list, This device first then the newest, each "Added ‹day› · last active ‹day›"
  (Today / Yesterday / 12 Aug), "This device" and "New" (added in the last 24 h, not this one) as words in a frame; my agent
  when it reads: its member name, "Your agent · access given ‹day›". A trash icon on every row but This device's. Device:
  asks first (encrypted/card-remove exactly: "Remove ‹name›?" · "It’s signed out at once and can’t read new messages." ·
  on its own line "If you didn’t add it, someone used a code sent to your e-mail. Change your e-mail password." · Remove /
  Cancel), then `POST /me/sessions/revoke` with its `bunker_pubkey` (else `client_pubkey`) and `by` = this device's key; a
  card shown for it is answered "removed"; "‹name› was removed.". My agent: "Remove ‹name›’s access?" · "‹name› won’t read
  your private messages and private groups any more. What it read before stays with it.", then `POST /agents {pubkey,
  reads: false}`; "‹name› can’t read your private messages any more.". Feet: "A device you remove is signed out and can’t
  read anything new." / "Removing your agent here turns its access off." (boards). No list here: "This device isn’t set up
  for encrypted messages yet." A device row opens One device; the agent's row opens its profile.
- **One device** (`Routes.device(key)`, encrypted/device): its name as title; Added (day and time), Last active, Earlier
  messages Shared / Not shared (its card answered "shared", here or by another device of mine); Remove this device (the same
  sheet; then back) with "It’s signed out at once. Messages already on it stay there until it’s next online."; This device:
  no Remove, "This device. Sign out is in Me." (the web says Settings: Android's sign-out is in Me).
- **The same sheet everywhere** (`Enc3RemoveSheet`): part 5's card, the first screen (a reader row gets the agent's words),
  Who can read this (its trash now calls `Session.enc3RemoveListed`), Me › Devices, One device. This device can't be removed
  from any of them (`removeListed` / `removeFirst` refuse its key).
- **Links**: part 4's "Your devices ›" on the 21st-device line, part 5's fork / strange warnings and the asked line's "Your
  devices" open Me › Devices (`Routes.DEVICES`; on format 1 that is the version-1 screen as before).
- **My agent's access** (§11; encrypted/agent-access, -confirm, -on): on my own agent's profile only (I am its owner) and only
  on format 3, a section "Private messages" with the switch "Give access to my private messages and private groups", off by
  default. Under it: "Off: it doesn’t read them." / "‹name› is now one of your devices: it reads them like one." / "Waiting
  for the belfry…" (after a call, until my list agrees; the switch is still meanwhile). On asks first ("Give ‹name› access?" ·
  "It will read your private messages and private groups from now on, like one of your devices. You can turn this off at
  any time." · Give access / Cancel), then `POST /agents {pubkey, reads: true}` (`BelfryApi.agentReads`, NIP-98 by my signer;
  404 = "This belfry can’t do that yet."). Off asks first (the agent's Remove words), then `reads: false`. The state shown is
  the list's `reader` entry, never what was sent.
- **The reader card** (§17.9; encrypted/edge-agent-card): when a `reader` entry for an account appears on a list of mine after
  the first one this device saw (`EncDevice.cards`, `readersAdded`), on all my devices: "‹agent› can now read your private
  messages" · when · OK · Remove (trash icon). No Share (an agent gets no earlier messages). Answered once for every device like
  the other cards: OK = an 8575 "shared" about the reader ("‹agent› reads your private messages from now on."; the web's OK;
  the board shows Remove only), Remove = asks first, then `reads: false` and an 8575 "removed".
- **Leftovers of parts 4–5**: on a format-3 belfry (`Enc3View.format3` or `Enc3DeviceState.on`) the Notes to myself row in
  Messages has no lock and no version-1 locked look; version 1's "Shared by ‹name›" history lines never show in a
  conversation (format 1 keeps both).
- **Not built**: the web's 30078 `belfry:device:reads` marker (part 2 owns the marker), private groups (part 7).
- Tests: `Enc3DevicesTest` (core: the trash revokes with `by` and answers the card, never this device; access follows the list,
  the reader card's OK answers "shared", its Remove turns access off), `Enc3MeTest` (Robolectric: This device has no trash, the
  trash asks first then revokes, the agent's trash turns access off, One device, access asks before on and calls reads true /
  false, the state follows the list, the reader card's Remove and OK, the two leftovers), `Enc3MeShotsTest` (pictures, by hand).

### 19.87 Link previews built by the sender (2026-11-24; collective-belfry docs/link-previews-v2.md at belfry-sh 6bae927; Channels canvas v11 channels/og-*; replaces the reader-side 19.80 that was reverted)

- **Who fetches**: only the SENDER's device, once, while composing; readers never fetch anything for a preview but its
  picture from the belfry's Blossom; nobody asks the belfry's `/link-preview` endpoint (that stays for web senders only).
- **Which link**: `LinkPreviews.outsideLink` (unchanged from 19.80): the first `https://` link of the text that is not the
  belfry's (its domain and every name under it, chat links, `References`), not the file server, not an attached file, not an
  address ending like a picture / recording / PDF. One per message.
- **The fetch** (`core/preview/SafeFetch.kt`, `FetchRules`): every hop `https`, port 443, no user name or password, a name
  (no IP literal, no bare number, at least one dot, not `localhost` / `.localhost` / `.local` / `.internal` / `.arpa` /
  `.lan` / `.onion`); the name resolved (`Resolver`) and refused unless EVERY address is public unicast (refused: 0/8, 10/8,
  100.64/10, 127/8, 169.254/16, 172.16/12, 192.0.0/24, 192.0.2/24, 192.88.99/24, 192.168/16, 198.18/15, 198.51.100/24,
  203.0.113/24, 224/4 and up; `::`, `::1`, IPv4-compatible `::/96`, `100::/64`, Teredo `2001::/32`, `2001:db8::/32`,
  `fc00::/7`, `fe80::/10`, `fec0::/10`, `ff00::/8`; `::ffff:0:0/96`, NAT64 `64:ff9b::/96` and 6to4 `2002::/16` judged by
  the IPv4 address inside); then asked of exactly those addresses (`OkPreviewNet`: a per-call DNS that answers only that host
  with only them, so a second lookup can't differ; no redirect followed by OkHttp, no proxy, no cookies, no cache, a generic
  `User-Agent: Mozilla/5.0 (compatible; BelfryLinkPreview/1.0)`, no Referer); 301 / 302 / 303 / 307 / 308 followed by hand,
  at most 3, each hop checked the same way; 5 s for the whole of one fetch; a 200 only. The page: `text/html` only, the first
  512 kB read (the rest never). The picture: at most 5 MB (an announced or read size over it refused), PNG / JPEG / WebP /
  GIF by the first bytes only (`PreviewImages.kind`).
- **The page** (`PageMeta`): comments, `script`, `style`, `noscript`, `template` dropped; `og:title` → `twitter:title` →
  `<title>`; `og:description` → `twitter:description` → `meta name=description`; site `og:site_name` → `application-name`;
  picture `og:image` → `og:image:url` → `og:image:secure_url` → `twitter:image` → `twitter:image:src` (the first present),
  resolved against the FINAL address, https only. A `meta` key is its `property` or its `name`; the first of a key wins.
  Values: tags stripped, entities decoded (`Entities`), whitespace collapsed, cut to 200 / 300 / 100 Unicode code points,
  trailing spaces trimmed. Charset: the header's, else a `charset=` in the first 1024 bytes, else UTF-8. No title and no
  description → no preview.
- **The picture on the device**: `PictureEncoder` (core interface; the app's `AndroidPictureEncoder`: sample-size decode,
  over 40 Mpx refused, longest side ≤ 1200 px, on white, JPEG quality 85 → 55 then smaller, ≤ 300 kB); core checks the result
  again (JPEG or WebP by its bytes, ≤ 1200 px, ≤ 300 kB). Uploaded to the belfry's Blossom like a channel photo (plain), or
  AES-256-GCM encrypted first exactly like a direct message's file (`DmFiles.seal`, fresh key and nonce, ciphertext as
  `application/octet-stream`). The URL Blossom answers must be on Blossom's origin, else no picture. Any failure of the
  picture → the preview without it.
- **Where it is encrypted** (`LinkPreviewService.modeFor(filesEncrypted)`): the way that conversation's FILES are. Direct
  messages (sealed version 1, format 3, plain NIP-17): always (`modeForDm`). Channels and groups: in the clear
  (`modeForGroup`), Private groups included until format 3 part 7 encrypts group messages: its hook is
  `modeForGroup(world, group, groupFilesEncrypted = …)` and the preview tags then go inside the encrypted rumor.
- **On the wire** (kind 9, 1111, 14; inside the rumor in a sealed or encrypted conversation): `["preview", url as written,
  title, description, site]` (empty strings for what is missing) and, with a picture, `["imeta", "url …", "m image/jpeg",
  "dim WxH", "x <sha256 of what Blossom stores>", ("ox …", "encryption-algorithm aes-gcm", "decryption-key …",
  "decryption-nonce …",) "purpose preview"]`; `m` is the plain type. ✕ in the composer → `["preview","none"]` and nothing is
  fetched for that link any more. At most one `preview` tag and one preview `imeta` per message (`LinkPreviewService.onSend`).
  A preview `imeta` is never a photo of the message (`World` media, the Activity log, an edit's text). An edit (1010) keeps the
  message's preview tags as they are (`Actions.editMessage`), never fetched again; a reader takes the latest version that
  carries a `preview` tag, else the original's. E-mail carries none. A reading guest's composer builds none.
- **The composer** (`ComposerLinkPreview`, `ComposerState.preview / previewDropped / previewTags`): 700 ms after the text's
  link stops changing, "Getting a preview of the link…" with ✕, then the preview (48 dp picture, title, site) with ✕; nothing
  usable or failed → nothing (the link stays a link). Sent while it is still being built → no tag. Offline → not built.
- **Reading** (`LinkPreviews.read`, `LinkPreviewBox`, `DmLinkPreview` under the bubble): only from the tags; null for
  `["preview","none"]`, no `preview` tag, a non-https link, a link the text doesn't hold (Android's choice: no box for a hidden
  link), no title and no description. The picture only when its URL's origin is exactly Blossom's (https, port 443), its type
  an image type, `x` 64 hex, and with any key field all four valid; downloaded without following redirects, at most 1 MB,
  `x` checked (and decrypted, `ox` checked), the type checked by its bytes, kept in the store (`ogpic:<x>`); the sender's own
  copy is kept at build time. A picture that fails: the box without it.
- **Demo**: `DemoPreviews` plays the outside web (fixed pages, a generated PNG, one public address) and Blossom (local blobs).
- Vectors `vectors/link-previews.json` (written here, `tools/link_previews_vectors.py`; sections links, html, charsets,
  urls, addresses, pictures, tags, read; sha256 pinned in `LinkPreviewsVectorsTest`). Tests `LinkPreviewsVectorsTest`,
  `SafeFetchTest` (fake resolver and HTTP: hops, addresses, redirects, time, type, size, the builder's picture rules),
  `PreviewSendTest` (tags on send: channel, thread, edit, none, DM inside the rumor with an encrypted picture, offline),
  `NotesTest.aLinkPreviewIsInsideTheSealedRumor` (sealed v1 and the old way), `Enc3PeopleTest.aLinkPreviewTravelsInsideTheEncryptedMessage`
  (format 3); Robolectric `PreviewsV2Test`; pictures `PreviewsV2ShotsTest`.
### 19.88 Encrypted conversations, format 3: private groups (2026-11-24; collective-belfry docs/encrypted.md §4–§6, §8, §10, §16.1, §16.8–§16.10, §17.2, §17.8, §17.10, §17.12, §17.14, §18.4, §18.7, §18.8, §20, §22–§26, §28; the web's `src/core/enc/runtime.ts` part 10, `sync.ts`, `model.ts` `groupWriteMode` / `privateNow`, `ui/WhoCanRead.tsx` `GroupWho`, `ui/Chat.tsx` `MemberLine` on branch enc-v3, 039678d … d7acb17; Encrypted canvas encrypted/group, group-who, group-who-cant-check, group-joined, group-joined-others, group-removed, group-removed-self, group-removed-info, group-email, group-too-big)

- **Private here** = the group's metadata says private (a group: closed + private) OR a key of it was ever seen on this
  device (`Enc3Groups.privateHere`). Writes follow part 2's table (`EncWrites.group`): a group ever encrypted here is written
  encrypted whatever the cached format; format 3 + private metadata → encrypted; format unknown after an `encrypted` object was
  seen → held; a group whose metadata isn't here on format 3 → held; §16.9's clear list stays clear. `Session.privateNow(h)` =
  V3, or held with private metadata (the web's `privateNow`): no events, meetings, proposals or tickets, no typing, a guest's
  session can't post, no "Turn into a proposal".
- **Reading** (`core/engine/Enc3Groups.kt`, `Session.enc3Groups`; null where `enc3` is: the demo, a guest's session, no device
  key). The live groups subscription adds `{kinds: [8571, 8572], "#h": [my private groups], since: newest of them − 1 h}`
  (re-sent when the set changes); a private group new here is read from its start once (`enc-groups-seen`). Group envelopes
  (8571 with `h`, `d` = K, `maker`, `lists`; several events per `d`) are kept per group and K. For an 8572 (`h`, `d` = K): a key
  held for another conversation never opens it (declared once, §17.12: `Wrong`, settled); else my entry opened with the maker
  device's key (`EncKeys.openGroupEnvelope`), accepted when the maker was on its account's list at the envelope's date
  (`acceptGroupKey`; wait → that account's lists asked, kept), kept as `ConvKey(conv = g:<id>, group, mine = my account and a
  device of my lists, service = the groups key or the belfry key, claimed = its `set`)`. **Its `lists` (what `pickKey` adopts
  by) is the claimed set only while the entry keys of every envelope event of that `d` hash to it** (`EncKeys.deviceSet(
  entryKeys)`), judged again whenever more envelope events arrive; otherwise "" and "Can't check who can read this". No key
  here: its envelopes asked by `#h` + `#d` (once a minute); a complete read that found envelopes, none with an entry for this
  device → "can't be read on this device" (`waiting(h).second`). The message: `openGroupMessage`, `acceptGroupMessage` (outer
  author = rumor author, both `h` the group's, the seal's signer a device of the author at the outer date); wait → kept (never
  settled), dropped only once the author's whole chain, read complete on this connection, lists the signer nowhere.
- **What is dropped from inside an 8572** (`Enc3Groups.privileged`, the web's P1.1 and d7acb17's ruling): §16.9's clear-list
  kinds (9000, 9001, 9002, 9005, 9007, 9008, 9021, 9022, 39000–39003, vouch labels, `belfry:inbox:` / `seen:` 30078s, 1985s by
  the groups key), format 3's own kinds, and every 1985 in a `belfry/` label space except `belfry/pin`, `belfry/inbox`,
  `belfry/event-status`, `belfry/proposal-status` (the model's own admin / author checks apply, the author being the account
  whose device sealed it), a press (`belfry/action`) and a service key's `belfry/action-result`. Everything else (9, 1111, 7,
  1010, 5, 2100–2103, 1068, 1018, …) goes into the log as the group's own event: the rumor with its id and no signature
  (`ports.opened` → `addToLog`). `World` applies newest per author and `d`, edits and deletions on them as on any event.
- **§17.2**: a SIGNED event of a private group (by its metadata) dated at or after the group's first key, outside the clear
  list, never counts: `Session.buildWorld` leaves it out (`Enc3Groups.refuses` / `firstKeys`, format 3 only).
- **Writing** happens at sending, in `Session.sendOne`, for every unsigned groups-relay item with an `h`: `encWriteGroup` FIRST
  (before any upload or signature). V3 = `Enc3Groups.ready(h)`: the group's 39002 read on this groups-relay connection (≤ 3 s;
  never a stale or empty cache), me in it, then part 2's `Enc3.groupReady` (members' lists read whole, a member with no list
  after a second read skipped for this message, a guest member no entry, forks hold, over 1000 devices refused). Files are
  then sealed like a kind 15's (`DmFiles.seal`: AES-256-GCM, the ciphertext uploaded as `application/octet-stream`; imeta `url`,
  `m` the original type, `size`, `x` of the ciphertext, `ox`, `encryption-algorithm aes-gcm`, `decryption-key`,
  `decryption-nonce`, `dim`, `alt`). `Enc3Groups.seal`: the newest key made for exactly the plan's device set
  (`EncKeys.pickKey`: never a service key, < 30 days, not future-dated; another member's key only while its entries add up,
  judged again right before use) or a new one, kept with its entries BEFORE anything goes; its envelopes
  (`EncKeys.groupEnvelopes`, split at 60 000 bytes, `set` in each entry) are signed by my ACCOUNT through the signer and
  published (groups relay) before the message, made again (same K, fresh dates) until each was taken (`envelopesOut`); then
  the 8572 (`EncMessages.groupMessage`: outer by my account through the signer, `h`, `d` = K, `["p", x]` per `nostr:npub` in
  the text, §17.14; the seal by this DEVICE). The rumor goes into my log at once (`Enc3Groups.sent`).
- **Holds, never clear**: the item stays queued with `error = "held: enc3:<REASON>[:who]"` (tried again with the outbox's
  back-off; its group's lane waits); over 1000 devices fails it: `"invalid: enc3:TOO_MANY"`. Under the message
  (`MessageRow`, `heldOf` / `heldWords`): "Not sent: couldn’t check who can read this group" (group unknown, lists, fork),
  "This device isn’t set up for encrypted messages yet", "You have 20 devices signed in · Remove one to send encrypted messages
  here", "Guests can’t take part in private groups yet.", each with Try again; too many: "Not sent: this group has too many
  devices to encrypt · Tell a steward · Delete" (group-too-big, a draft).
- **Buttons** (§24): `Session.pressButton` in a private group: the press (1985 `L belfry/action`, `l`, `e`, `p`, `h`) sealed
  into the group like any of its events (envelopes first), and for a `belfry:` button a second rumor (`Buttons.pressCopy`:
  `L`, `l`, `h`, `["e", press, "", "press"]`, `["p", groups key]` only, the button, `["k", kind]`, content = the message rumor
  as opened, its id kept, no `decryption-key` / `decryption-nonce` in any imeta) sent as a people conversation to the groups key
  (`Enc3.peopleReady` + `encryptPeople(self = false)`, envelopes then the copy on the community relay). Either can't go →
  `not_sent` (the button unlocks). The answer arrives as an 8572 by the groups key: shown, its key `service`, never sent with.
- **E-mail into a private group** (§24): the groups key's inbox card arrives as an 8572 and shows as today's card, its label
  "E-mail received · ‹time› · By e-mail"; Who can read this adds "E-mail to this group reaches the belfry’s mail server
  unencrypted and is encrypted as soon as it arrives. Once here, the belfry can’t read it."
- **Screens** (`ui/people/Enc3Groups.kt`, read through `Enc3View.groupPrivate / groupCantCheck / groupChanges /
  groupWaiting`): the lock next to the name in the header (`GroupLock`, "Encrypted: see who can read this group") → Who can read
  this (`GroupWhoSheet`): "Only the devices of these N people can read ‹group›. Someone who joins later can’t read what was said
  before." (or "Can’t check who can read this" · "This device couldn’t confirm which devices can read ‹group›. It keeps
  trying." and no Others), my devices by name (trash as part 4), Others with a count only, "Not signed in on any device" ·
  "Gets new messages once signed in", How it works. Lines in the feed (`FeedItem.EncLine`, `core/model/GroupLines.kt`, words
  `GroupEncText`): from the relay's 9000 / 9001 "‹name› joined · They see messages from now on." / "You joined ‹group› · You
  see messages from when you joined." / "‹by› removed ‹name› · New messages no longer reach their devices." with the (i)
  ("‹name› was removed" · "When ‹by› removed ‹first›, a new key was made for ‹group›. Messages sent from now on are encrypted
  with it, and ‹first›’s devices never get it, so they can’t read them." · "What ‹first› could read before stays on ‹first›’s
  devices." · OK) / "‹by› removed you from ‹group› · You can’t read or send new messages here. What you could read before stays
  on your devices." (a private group I was removed from stays, read only); and from one key's entry keys to the next
  (`Enc3Groups.keyChanges`, entry keys mapped to people through their lists) "‹name› can read from here" / "‹name› can no
  longer read", left out where a 9000 / 9001 for that person falls between the two keys. Waiting messages: "Opening N
  encrypted messages…" / "N messages can’t be read on this device · Ask for them" (part 5's ask). A guest member's session:
  "Guests can’t take part in private groups yet." where the composer would be. The composer's ＋ and the create sheet show
  Event, Meeting, Proposal disabled with "Not available in private groups yet."; `createEvent` / `createProposal` /
  `createMeeting` refuse them (`ActionException("private")`).
- **Files** (§23, §26): `Media.sealed` (`SealedMedia`) from an imeta with `encryption-algorithm aes-gcm` and its key, nonce, x,
  ox (an encrypted imeta without them is never shown as a plain file); `Session.sealedMedia` downloads, checks x, GCM, ox and
  keeps the plain bytes by ox; a picture shows in the message, a video / recording / PDF opens in the phone's viewer, anything
  else is handed on as `application/octet-stream`.
- **The keys stay on the phone** (2026-12-23): a session gets its vault when it is made (`Session(vault, slot)`); until 0.29.2 it
  got it just after, when the first world had already made `Enc3` without one, so keys lived in memory and were worked out again
  from the envelopes at each start. A key only this phone has is written before anything goes under it; received ones soon after,
  many at once. The storage refuses, or what is kept can't be read: held (`HoldReason.STORE`, "Not sent: this phone couldn’t save
  its encryption keys"), never written over, said in Diagnostics; an unreadable past sends nothing in clear either.
  Unreadable for good (the Keystore says its key is gone, else three tries over 30 s): a new record is started, written and
  read back beside the old one before that is replaced, and filled from the envelopes; a group then goes in clear only once a whole
  signed-in read of its 8571 / 8572 found no key it accepts and no message sealed by a listed device (`Enc3.mayBeClear`), kept with the keys. Stricter than a new phone, which goes by the
  metadata: this one knows it may have forgotten something (the lead). A private group goes on, encrypted. A key from the record comes back with the
  `lists` it was last judged with, so it may be written under before its envelopes are offered again, as in a session that never
  stopped; they are judged again when they arrive. Tests:
  `KeysKeptTest`, `AccountsTest.eachAccountKeepsItsConversationKeys`.
- **The key of the phone's secure storage** (`KeyGuard`; the lead and belfry-encryption, 2026-12-25): replacing it signs the person
  out, so never for a hiccup. At once when Android says it is invalidated; there but not given: only on an unlocked phone, after
  three tries (2 s apart) in each of two starts of the app, or again a day later in the same one, at least 24 hours after the first
  failure (time the phone ran, never its date), and after one last read. Until
  then nothing is written, no account leaves the list, and the first screen says so and tries again; after it, why they were
  signed out. The count is in plain preferences. Tests: `KeyGuardTest` (a fake Keystore), `AppStateTest`.
- **Asked again before it goes** (belfry-ios and the lead, 2026-12-23): files going up and the signer can take minutes, so what a
  write does (clear or encrypted, and for which devices) is decided once more before each file and right before the event leaves
  (`Session.groupMoved`, `Relay.publish`'s gate), always from the log as it is (`groupsNow`), never the world drawn last. Changed:
  nothing goes, the post stays queued and the next try encrypts it anew with its files; a press says not sent; typing is dropped.
  Known limit (the lead): a file that had gone up in clear before the change stays on the file server, its address never sent (it
  may be in another post of that person). Test: `GroupMovedTest`.
- **Link previews** (SPEC 19.87; the lead: the preview picture always follows the message): `Session.previewModeForGroup(h)`
  = `LinkPreviewService.modeForGroup(world, h, groupFilesEncrypted = privateNow(h))`: in a private group in format 3 the
  composer's preview picture is AES-256-GCM sealed like the group's files (imeta `ox`, `encryption-algorithm`,
  `decryption-key`, `decryption-nonce`, `purpose preview`) and the `preview` / preview `imeta` tags travel inside the
  encrypted rumor; the press copy (§24) strips that key too. (The web, 73150aa, shows no previews in a private group; this
  follows the coordinator's rule for Android.)
- **Push**: the belfry announces a group 8572 without content (docs/push.md); the app shows the payload's own title and body.
  A tap names the outer 8572: `Session.messageIdFor` maps it to the rumor once opened here.
- **Decided here**: the 39002 read before a write takes the newest one the relay answers, then the world's members; the key
  lines need the envelopes of both keys on this device (keys from packs have none: no line); an archived private group is
  not subscribed (`World.groups`); a group's FILES tab and the photo viewer's grid don't show sealed files (only the message).
- Tests: `Enc3GroupsTest` (core, fake relays: write then read, mentions as p, the seal the device's, the envelope the
  account's; reuse, new keys on members / lists / 30 days; adoption only while entries add up, judged again; never a service
  key, its answer shown; maker not listed, lists coming → wait then open; declared once across groups; clear-list kinds and
  belfry labels dropped, pin / inbox / statuses / press through; §17.2's refusal; edits, deletions, newest per author and d on
  rumors; no entry → can't be read; a signer not the author's device dropped after a whole read; envelopes made again until
  out; every hold; over 1000; guest and list-less members; the table never clear; the press copy without file keys; sealed
  files; key lines and words), app `Enc3GroupsTest` (Robolectric) and `Enc3GroupsShotsTest` (pictures, by hand).

### 19.89 Printed cards: the create flow, improved; the e-mail's Confirm button (2026-11-24; Xavier's approval of the Cards canvas section "Onboarding from a card, improved", v90: cards/onb-group-form, onb-topic-form, onb-code, onb-mail, onb-group-done, onb-topic-done, onb-town-group, onb-town-topic, claim-signed-in, onb-topic-signed-in, onb-confirmed-elsewhere; contract collective-belfry docs/cards.md §2.2–§2.3 at Belfry 3ef7ff5, live on the four belfries; the web's chat e965481, 25ff046, 6170a4f, 9ed56d1. Changes 19.72 and 19.73 on Android)

- **The form** (onb-group-form / onb-topic-form; signed in: claim-signed-in / onb-topic-signed-in): ‹the
  belfry's mark and name› · the chip "Card ‹id›" ("Card ‹id› · topic") — the card's id is shown here now, as the
  boards and the web do (19.72 said nowhere) · "Start a group" / "Start a topic" · "Nobody has scanned this card
  yet. The group starts with you." A group: "Group name" (80; under it "What you wrote on the card"),
  "Description". A topic: **"Hashtag" only** (the channel's name: no topic in words, no summary), its line "✓
  Available · this is the channel’s name" / "Checking…" / "Taken: try another one" / "Letters, digits and
  dashes, 2 to 30" / "Couldn’t check just now" + Try again; nothing is suggested or offered (`nextFree` is gone),
  then "Description". A visitor: "Your name", "Your e-mail". Button "Create the group" / "Create the topic"
  (BusyButton). Under it, a visitor: "You’ll look after this group. We’ll send a 6-digit code to confirm your
  e-mail."; signed in: the account box (face, name, the account's address) with **Log out** (a Material dialog asks
  first; the account signs out, the card stays and shows as a visitor's), then for a group Xavier's footnote "You’ll
  be the group’s first steward. / People who scan the same QR code again will be invited to join this group…", for
  a topic "You’ll look after this topic." Ready: a group's name; a topic's hashtag checked free; a visitor's name
  and address too (`Cards.ready`).
- **The hashtag field** (Xavier via the lead, 2026-11-24): `HashtagInput.typed` on every edit, typed or pasted:
  lower case; a run of white space → one "-"; accents folded (NFKD, ASCII only); only `a–z 0–9 -`, so punctuation
  and emoji are not inserted; no leading "-", never "--"; 30 at most. `HashtagInput.done` (a trailing "-" dropped)
  when the field is left and when the form is sent; the live check runs on the done value. The same filter is on
  "Add a channel"'s `# Name` field (`AddChannelScreen`), the other place a channel's slug is typed. ("New channel"
  asks a display name, not a slug: unchanged.)
- **The bodies**: a topic sends **no title** (the belfry names it by its hashtag; its about is the description
  alone, `Cards.topicAbout`); a group `{title, about}`. `claim-start` sends the whole form: `{"email", "name",
  "client": "belfry-android", "title"? | "hashtag"?, "about"}` (`Cards.startBody`; the belfry keeps it 15
  minutes), `claim-verify` as before (with the form), `claim-confirm {"token"}`, `claim-poll {}`.
- **The code screen** (onb-code): "Check your e-mail" · "To create ‹name or #hashtag›, enter the 6-digit code we
  sent to ‹address›." · six boxes · "or tap Confirm in the e-mail. This screen moves on by itself once you have."
  (the board's "click … page", for a phone) · "Creating ‹…›…" while the code is checked · "Send a new code (in N
  s)" · "Use another address" · "Not there? Look in your spam folder." at the bottom. When the code was asked is
  kept with the form (`CardForm.sentAt`): a card opened again within 15 minutes opens on this screen.
- **The waiting screen asks `POST /cards/<id>/claim-poll {}`** (NIP-98 by the applicant key) every 3 s
  (`Cards.POLL_MS`), one ask at a time, only while the code screen is shown and the app is in front
  (`rememberStarted`), and not while a typed code is being checked. 202 → ask again; 200 → the session (below);
  410 → "The code and the Confirm button have expired. Send a new code."; 404 → "This request isn’t known any
  more. Send a new code."; 429, 5xx, no connection → asked again, nothing said. It stops on leaving the screen
  ("Use another address", back, the app in the background: it starts again on return), on 410 / 404, once this
  phone is in, and after 15 minutes from the last code (`Cards.CLAIM_SECONDS`; at most `POLL_MAX` = 300 asks),
  which says the 410's words. "Send a new code" starts the 15 minutes again.
- **The Confirm link** `https://chat.<domain>/g/<id>?confirm=<token>` (App Link; `CardLink.confirm`: only
  `confirm`, only `^[A-Za-z0-9_-]{8,200}$`, only with a card id; kept in memory only — never in `pending-card`,
  never logged, `toString` hides it; a QR code, a pasted address and a link in a chat drop it). It switches to no
  account. "Confirming…", then `POST /cards/<id>/claim-confirm {"token"}`, signed by this phone's applicant key
  for that belfry when it has one, else by a key made for that one request and never kept. `same_device` +
  signed-in body → this phone is in and the group opens; `same_device` false → **"Confirmed"** · "It’s created. Go
  back to the page where you scanned the card: it opens there by itself." (the web's words) · Close. Refusals:
  "This link didn’t work" · 410 "It has expired, or it was used already. Scan the card again to start over." · 404
  "This card isn’t known here. …" · 409 claimed "Someone else was first with this card. Scan it again to join
  theirs." · 409 retired "This card was retired." · 503 "The belfry is busy. Try again in a minute: the link still
  works." + Try again (also no connection, 429) · others in 19.72's words + "Scan the card again to start over."
- **One way to open the session** (the lead's rule): the code, a poll's 200 and a same-device confirm each keep
  the answer in the vault (`card-claim`) before the signer is asked, then `Onboarding.finishCardClaim` →
  `open(..., expect = pubkey)`, exactly as 19.73. A kept answer of that card is opened instead of asking again
  (poll and verify). A signer that does not answer: kept, Try again, and the next start of the app (19.73's
  "never switches by itself" rule holds for that resume). Asked while the person is on the code screen or opened
  their Confirm link, the session opens and the group shows (as the code does).
- **A same-device confirm, then the poll's 410** (the lead, 2026-11-24): this phone holds that claim's session
  (opened this run, `claimedHere`), is opening it (`confirming`), or has its answer kept: the poll returns
  `CardPoll.Taken` — the waiting stops silently, never "expired".
- **The done screens** (onb-group-done / onb-topic-done; the web opens the header half pulled down, which this
  app does not have): under the top bar, once, a panel with the description (two lines), "Steward: you · 1
  person" ("· 1 following" for a topic) with my face, "Card ‹id›: anyone who scans it joins here" ("…can read,
  post and follow"; the id the app opened, `CardWelcomed.cardId`), and the welcome "Welcome to ‹name›! You
  created it and you look after it. Say hi and share something to get it going." / "#‹tag› is open! You created
  it and you look after it. Share the first tip, link or question." ✕ closes it. The "+" (Add someone) is not built
  (group-invite is a draft). The top bar's subtitle keeps the app's rule (the web keeps "N active" too). The
  group's first line: "‹You› created the group from a printed card" ("from card ‹id›" when the line carries
  `["card", <id>]`; today's belfry writes `"1"`).
- **The town square** (onb-town-group / onb-town-topic): over the post "created the group **‹name›**" /
  "created the topic **#‹tag›**" (`Message.fromCard`: the groups key wrote it for someone); a group's
  `CardGroupCard`: NEW GROUP · name · description · "Steward: ‹who› · N people" · Join (Open when I'm in or it is
  closed; deleted, archived, private: the usual group card); a topic's card: NEW TOPIC · #tag · its about whole ·
  "Steward: ‹who› · N following" · Open.
- **The demo**: nothing is mailed: the poll waits for ever, a Confirm link has expired; a topic's about is its
  description.

### 19.90 Today's header: the belfry, who I am there, the accounts menu (Android, 2026-11-26; Xavier's approval of the Home canvas home/today-belfry, -dark, -tap, switch-1-drawer, switch-2-accounts, switch-3-today, v13+; changes 19.24 and 19.31's Home)

- **The header.** Only Today puts the belfry in its header; every other place keeps its own title. Level with ☰ and
  centred: the belfry's mark (its logo, https only, else a default crest), its name with a small ⌄, and under it my
  address here (`name@domain`; without one, the belfry's domain), always, on one line each, cut with … The date is the
  content's first line, "Wednesday, November 25" (`EEEE, MMMM d`, English), with room around it (about 56 dp above,
  40 below; Coming up about 40 under the tiles).
- **A tap on the header** drops the accounts menu (Android: a card in a focusable popup under the header over a dimmed screen, nearly the
  screen's width): one row per account on this device, the open one first, each with that belfry's mark, its name and
  "‹my address there› · ‹my role›" (Steward · Member · Guest, 19.31; Android shows the built-in words, not a belfry's
  custom role labels); the open one is checked; a dot on an account with news; then **Add an account** (the sign-in
  over the app, 19.24) and **Accounts ›** (the full list behind ⇅ in the drawer). Tapping a row locks every row, shows
  a spinner on it and switches.
- **A switch always lands on that belfry's Today**, wherever it was asked from (this menu, the drawer's ⇅ list, About
  Belfry), with its mark, name and my address there at once (switch-3-today). Not the screen that was open. A switch
  made to open something (a tapped notification, an event's or a guest link's address) then opens that thing.
- **What the menu knows** comes from this device only: per account the switcher's record (19.24) keeps, as its
  session last saw them, also my `role` and the belfry's `logo` (https only; both optional in the list's JSON, an older
  list reads "" and shows the crest, and "Guest" for a guest). The dot is the push code's "something came for it since
  it was last open" (19.24). **Nothing is asked of a belfry whose account is not open** to fill the menu: no polling.
- Words: `core/model/TodayHeader.kt`.

### 19.91 One-shot relay reads only after AUTH (2026-11-26; the web's chat b5c78fa, 9640d99, c8703b4)

A REQ sent before NIP-42 AUTH is CLOSED `auth-required` (or answered with only the relay's public part) on the
belfries' relays. **That is no answer, never "nothing there"** (the web's cause candidate for Xavier's stale
CHAOSScon event on OSV, 25 Nov).
- `Relay.ask`: a CLOSED ends the wait but never counts as finished: `queryUntilEose` → null, `query` → nothing.
- `Relay.queryAuthed(filters, timeoutMs, tries = 3, retryMs = 2.5 s)` (the web's `queryAuthed`): connects, waits for
  AUTH (up to 5 s, `AUTH_WAIT_MS`; a relay that never sends a challenge in that time is read as it is, and that
  socket is never waited on again), sends the REQ, and takes only an EOSE on the same socket, sent after AUTH (a
  challenge that came after the REQ makes the answer no answer). Null = nothing known; the caller asks again later.
  Used by the presence check (deleted by absence: an answer before AUTH lacks every members-only group, so it must
  never count), the new-group history by `#h`, the e-mail delivery reports (7679), the event versions (19.92).
- `Relay.queryKnown` (sealed, format 3): when a challenge came and the sign-in is under way, the REQ waits for it;
  an answer to a REQ before AUTH stays incomplete, as before.
- Diagnostics (About Belfry): each socket's sign-in: "signed in … ago", "not signed in", "sign-in refused
  (restricted) … ago" — the NIP-01 prefix only, never the relay's words (`SignInNote`).
- Tests: `RelayTest.oneShotReadsOnlyAfterAuth` (a challenge 800 ms after the socket opens, like rnostr; a CLOSED
  after AUTH; a refused sign-in), `oneShotReadOnARelayThatNeverAsks`.

### 19.92 Every version of an event, by `#d`, from any author (2026-11-26; the web's chat fa38d50, 9640d99, 8343fd6)

Rule B (the newest version by a current host wins, `World.readCalendar`) needs every version. The live catch-up
asks only for what is newer than this device's last sync (`since`), so a co-host's version made elsewhere and dated
before that never came.
- `Session.askVersions(ds)` / `EventsService.askVersions`: `{"kinds":[31922,31923],"#d":[…≤100],"limit":1000}` on
  the main relay, **no `authors`, no `since`**, through `queryAuthed`; once each per session (ids matching
  `EventLinks.D` only); no whole answer → asked again (5 tries, 4 s × n apart). Asked by the event screen, the
  Calendar place (everything listed) and an event's card in a channel. Opening an event by its link that this device
  doesn't hold still goes through the belfry's API (`EventsService.fetch`); once held, its versions are asked.
- An event group with versions by others whose admin list (39001) never came: `{"kinds":[39001],"#d":[ev-…]}` on
  the groups relay, once (then those versions are judged).
- The groups relay's live subscription asks its metadata kind by kind, each its own cap (39000, 39001, 39002: 3000;
  39003: 1000; `GroupFilters.META_LIMITS`): one cap of 1000 for the four left some event groups' admins out on OSV.
- Tests: `EventVersionsTest` (a co-host's version older than the sync point arrives and wins; the REQ has no
  `authors` / `since`; asked once), `MemberLinkTest.groupsMetadataIsAlwaysAskedForWhole`.

### 19.93 The event's three links, the Event website, the QR sheet (2026-11-26; Event form canvas, approved 24 Nov: evform/evform-new, -fetching, -fetched, evview-mid, -full, -join-now, -not-going, -qr (changed 25 Nov); the web's chat 649c8cf, 1d5d814)

- **Wire**: the event's own outside site is a tag on the NIP-52 version, `["website", "<https url>"]`, written right
  after the `r` tag (the web's `versionTags`: `location`, `r`, `website`, `image`, `slug`), https only, trimmed. Read
  as `CalEvent.website` (the first such tag, https only; `ApiEvent.website` from the API's `website`). A version made
  again from an event (`Meetings.formOf`) keeps it. `r` stays the call link alone ("Join online").
- **Event website in the form** (`CreateEventScreen`, first field): "https://… (optional)", the hint "The event’s own
  site, if it has one (e.g. a conference site). Paste it and we fill in the rest.". An address worth asking
  (`EventDetails.askable`) is sent 600 ms after the last edit to `GET <api>/event-details?url=` (signed NIP-98;
  docs/event-details.md), "Fetching event details…" meanwhile (Create waits), then "✓ Filled in from <host>. Check it
  and change anything.": the title, description and place only where still empty, the times unless the person
  picked them, the cover from the answer's `image` only when it is on the belfry's own API origin (its bytes
  uploaded as the cover). Never the Join online link. The answer is read like the web's `fetchEventDetails`
  (`EventDetails.read`: lengths cut, a time zone only when it looks like one). The demo knows
  `https://riverside-openday.example` (the web's DETAILS_DEMO).
- **Join online** (form): "Paste a meeting link", "The video call link. Only people going see it, from 1 hour before
  the start.", Create a Jitsi link. `EventShape.JOIN_EARLY` = 1 hour (the lead's ruling, 24 Nov; was 10 minutes).
- **The event screen** (mid and full, under the answer; `EventLinkRows`): three rows in this order, each with words —
  **Join online** (`EventShape.joinWord`: someone not going "For people going: answer Going to get the link" and no
  link; going: "The link appears here 1 hour before", "Starts in N min", "Started N min ago", "The event has ended";
  from 1 hour before until the end a Join button; "going" = a place, a plain RSVP Going, as the web's `holds`; its creator and co-hosts count like those going),
  **Event website** (the address without https:// / www., ↗ opens it outside the app; nothing is read from the
  page), **Our page** (the belfry's page: a copy icon that says "Copied" for a moment, a QR icon). The place line
  reads "… · and online"; no place: "Online". The full view's Address section (Copy · Share · QR) is gone.
- **The QR sheet** (`QrSheet`: Our page, a card's QR): the code on white, the address on one line without https://,
  scrolling sideways, never wrapped, a small copy icon beside it, "Show it to someone: their camera opens the page."
- Not built (see PARITY.md): Where as In person / Online / Both, "Changed" marks and "Save changes?" with "Tell the N
  people going" (`["notify","1"]`, `["changed",…]`), the page address only for Public with "See that event ›", the
  People screen from the hosts line, the laptop form's Save top right.
- Tests: core `EventsTest.theEventWebsiteTag`, `eventDetailsAsTheWebReadsThem`, `EventShapeTest`; pictures
  `WebParityShotsTest` (by hand).

### 19.94 Group metadata only from the groups relay's own key (2026-11-26; the lead's ruling: who reads a private group decides who gets its key, format 3 / 19.88)

A member list (39002) must not rest on the relay never storing a member-published 39002. **The groups relay's
metadata (39000, 39001, 39002, 39003) counts only when signed by the groups relay's own key**: the `self` field of
its NIP-11 document (zooid signs every metadata event with it; NIP-11 `pubkey` is the operator, never used here).
- **The read** (`core/net/RelayInfo.kt`): `GET https://<host>/<path>` of the groups relay's `wss://` URL, `Accept:
  application/nostr+json`, at most 64 KB read; only `self` is taken (a JSON string, 64 hex, kept lower case). No
  `self`, not hex, or only `pubkey` = the key is unknown. A `ws://` relay is never read (unknown). Nothing else of the
  document is kept or shown.
- **The cache** (`RelayKeyCache`): per relay URL in the account's store (`relay-self:<url>` → `{self, at}`), so it
  survives restarts; read again at most once a day; a failure (offline, non-200, not JSON) keeps what was known and is
  tried again after 30 s, doubling to 1 h (memory only); a 200 document without a valid `self` forgets the key.
  `Session` reads it in the background after `start()` (looking every minute whether it is due, and when a group write
  finds it unknown); never on a screen's thread. A new answer rebuilds the world. Tests seam: `Session.relayInfoRead`.
- **The world** (`WorldContext.groupsRelayKey`): KNOWN → every 39000–39003 by another author is left out of
  `World.all` entirely (names, about, access, private, admins, members, `metaAuthors`); `World.groupMetaTrusted`
  true; `World.relayMembers(h)` = the newest relay-signed 39002. UNKNOWN → read as before (display), but
  `groupMetaTrusted` false. 9007 / 9002 / 9000 / 9001 are read as before.
- **Encryption** (`core/enc/GroupTrust.kt`, `Session.encWriteGroup` / `privateNow`): the table (`EncWrites.group`)
  gets `privateMeta` and `known` only from trusted metadata; untrusted = unknown: on format 3 `Hold(GROUP_UNKNOWN)`
  (a group shown public too: a forged "public" never makes a write plain); a group ever encrypted here stays V3.
  Format 1 is unchanged. `privateNow`'s screen gates (no events, typing…) still follow the metadata as shown.
  `Enc3Groups.ready(h)`: relay key unknown → `Hold(GROUP_UNKNOWN)`; the 39002 read on the connection counts only
  when signed by that key (and valid); none → held; the world's newer relay-signed 39002 (`relayMembers`) is taken
  over the read when it came later (a removal counts at once). Never the world's member list otherwise.
- **Demo**: `Demo.relay` signs every 39000–39003 and is the demo session's relay key (the demo's own synthesized
  39000 / 39002 are by it too): nothing changes in the demo.
- Tests: core `RelayKeyTest` (member-signed 39000–39003 ignored, relay-signed newer counts, unknown reads as before;
  NIP-11 parse: both fields → `self`, only `pubkey` → unknown, bad JSON, invalid `self`; the URL; the cache: kept
  across restarts, daily, back-off, forgotten), `Enc3GroupsTest` (a member-signed newest 39002 never decides; only
  member-signed → held; relay key unknown or another → held even when ever encrypted; `GroupTrust` table),
  `RelayKeySessionTest` (read in the background, kept, a restart knows it). Never run against a real relay.

### E-mails assigned like to-dos (Android, CH-92, 2026-11-30; canvas One shape v6 one-shape/mail-assign-list, -thread, -thread-taken, -picker, -swipe-me, -swipe-else; supersedes inbox-emails's Claim)
Nothing new on the wire: who has a thread is the latest kind 1985 `["L","belfry/inbox"] ["l","assigned","belfry/inbox"]`
with `e` = the thread's root and `p` = who has it (no `p` = nobody), as SPEC 19.6 / 19.33; latest wins (time, then id).
- **No Claim button anywhere.** The thread shows "Who has it" under its header (face, name or "Nobody has it yet ·
  Take it, or ask someone", "Has it since <time> · assigned by <name>"), and the header's row always has who has it
  ("Nobody yet" or the first name). Actions as for a to-do: nobody → Assign to me / Assign to…; someone else → Take it
  over / Reassign…; me → Reassign…; Unassign in the header's ⋯ (Android's overflow).
- The people list: Me first, then the channel's people and agents (`World.mailAssignees` = the to-dos' list), searchable;
  each says "Has N e-mails here" (threads not closed) or "Agent"; whoever has it now is shown "Has it now", not offered;
  a tap locks the list with "Assigning…" on that row, then the sheet closes.
- A list row, in Android's idiom: drag it toward the end, a little → "Me" (let go: assigned to me), further →
  "Someone else…" (let go: the people list). A long press gives the same two choices as a menu, and both are
  accessibility actions (nothing depends on the gesture). The thread's activity line: "<who> assigned it to <name>",
  "took it", "unassigned it". Who may assign: the inbox's team (admins of the channel, who may answer it), not while locked.
  Words: `core/model/MailAssign.kt` `MailAssignText`.

### 19.95 A message folds at its author's `---` (MSG-111; Xavier 2026-12-20 through the lead; server ab5bda26; iOS SPEC 19.83, 5e09da1)

A line holding only `---` (spaces around allowed; the first one; never inside a code block) is where a message folds:
what is before it shows, then the pictures as usual, then "Show more"; always, also the first time and for a short
message. Open: the line is a thin rule, then the rest, "Show less". A long message is shortened too (MSG-92; Xavier
2026-12-30, "max 6-10 lines"; the web's `lib/fold.ts`): more than 10 lines (a line is about 40 characters on a phone, an empty
one counts) show up to the last empty line among the first 10, not inside a code block; none there, or only one line before
it: 8 lines, the last fading. One "Show more" opens all of it. A folded message's
one-line snippet (a thread's header, activity lines) is the text before the line, then "…". In
channels, threads, a reply shown in the feed, conversations, and a message link's box (its excerpt is the text before the
line). Not in e-mail bodies. `core/model/AuthorFold.kt` (iOS's cases, `AuthorFoldTest`); `ui/kit/AuthorFoldText.kt`.

### 19.96 A to-do moves to another place (CH-109; server channels.md; the web's chat 9f24085; vectors/todo-move.json)

No new kind. A place is `h:<group id>` (named only when it is neither private nor closed), `private` (in `moved-from` only) or
`""`. New place: a 2100 with the latest version (title, `due`, `description`, `imeta` as they are) and `["moved-from", <place>,
<first id>]` (moved twice keeps the FIRST id), then 2101 `assign` (when that person reads the new place; everybody's as
`["each","1"]`, into a channel or group only, open for each) and `done`, each with `["moved","1"]`: they count, without a line.
Old place: a 2101 `["action","moved"]`, `["moved-to", <place>, <new id>]`, both `""` when the place isn't named. The earliest valid
one wins (date, then id); every 2101 / 2103 / 1010 of that to-do dated AFTER it is ignored there (the same second counts). An
invalid tag makes an ordinary to-do. Order: new 2100, state, old place; into a channel or group the state and the old place wait
until the 2100 is out. Leaving an encrypted place for one with other readers asks first. `core/model/TodoMove.kt`,
`core/engine/TodoMoves.kt`; tests `TodoMoveVectorsTest`, `TodoMovesTest`, app `TodoMoveTest`.

### 19.97 What a device added since writes waits for its list (the lead, 2026-12-25; server docs/encrypted.md §28; iOS SPEC 19.99; vectors/new-device.json)

Until 0.29.3 a message by a device this phone's lists didn't have yet could be dropped for good: a read of the author's lists from earlier on the same connection counted as proof, though the device may have been added since. Now (`Enc3.byLists`, `readSince`, `waitFor`):

- **What waits:** every refusal a newer list could turn around: the device is on none of the author's lists held here, or not at that date (taken off, not yet on). The same for the maker of a key envelope (a people conversation and a private group) and for a key pack to this phone. What no list can change is refused at once: a copy that doesn't open, other people or another group than the key's, another account's rumor.
- **What refuses:** one whole read of that author's lists, signed in, to its end, that BEGAN after the event was first held here. The order is counted (`turn`), never read off a clock, and no date of the sender's decides. While the lists held have a gap nothing is refused. A key envelope naming accounts without any list here is set aside after such a read and taken if a list comes.
- **Asking** (`ListAsks`): at once, by the phone itself, also for a member I only share a group with. One read answers for all that waits; per author the reads come 10 s, 30 s, 2 min, then 10 min apart until their list changes; 30 s after no answer; at most 200 accounts a read, and after 5 reads in a row one a second. Somebody is followed on the live subscription only while something waits for them (at most 300).
- **The second look**, once after the update (`dm-second-look`): the encrypted messages of the last 30 days marked seen are judged again, since the ones refused were not told apart. One that is here already changes nothing; one written on this phone and discarded stays away; one that comes back (`Dm.late`) is never unread nor announced, and stays away with an outside person I blocked, or when it is dated up to the moment I deleted their conversation. While one waits it shows nothing. Private groups need none: their messages are judged again at every start.

`vectors/new-device.json` is made here by `tools/vectors/gen-new-device.mjs` (the web's `core.ts`, fixed keys and dates) and shared with iOS and the web, byte for byte. Tests `NewDeviceTest`.

### 19.98 What a new key on my list is (ENC-112; Xavier 2026-12-25 through the lead; server encryption.md, docs/encrypted.md §7.4)

`GET /me/sessions` gives, beside `sessions`, `website`: my own sign-ins on the community's website (`client_pubkey`, `website` = its domain, `device`, dates in seconds). Their keys can stand on my device list. `SessionInfo.website` marks them, `MyDeviceText.name` says "Chrome on Mac, on example.org".

- A website sign-in gets no card, is never offered or given earlier messages (`Enc3Devices.share` refuses), isn't among "your other devices" that can share, and doesn't stop "This is your only device". Me › Devices and Who can read this list it with Remove (`/me/sessions/revoke` with `client_pubkey`); so does Signed-in devices.
- A key in both lists counts as a website sign-in; Remove ends both.
- A key neither list names is asked for again at once, then at most once a minute: until it is known its card says "A device this app can’t name was added", with Remove and no Share; the same name in every list of my devices (before: "A signed-out device · No longer signed in").
- `["device", key, "site"]` on a published list is only skipped, as before: what it receives waits for the wire text (belfry-encryption, 2026-12-25).

Tests `Enc3DevicesTest`, `MyDeviceTextTest`, `Enc3DeviceTest`, NetTest.

### 19.99 A sign-in to a relay that gets no answer (the lead, 2026-12-25)

A relay that never answers our NIP-42 AUTH still answers the check for dead sockets ("sign in first" is an answer), so nothing dropped its socket: the phone stayed signed out until the connection fell by itself. Seen in the code after a test timed out; not known to have happened on a phone.

The waits are the same in every app (the lead, from iOS):

- **No answer** 10 s after the signed AUTH was SENT, or 10 s after an "auth-required" without any challenge: the socket is dropped. A new one after 1, 2, 4, 8, 16, 30 s, then every 30 s while the app is on screen; in the background the pause goes on doubling up to 5 min. Only a sign-in that worked starts the pauses over, never a connection that merely opens.
- **The relay says no:** the socket stays, for what is public; a new connection after 30 s, 2 min, then every 5 min (a new member the relay doesn't know yet, a clock that was off). The session's two relays only, never the signer's. Before: one redial, and only after an earlier sign-in.
- **The app comes to the front, the network changes, Retry** (`startOver`): the pauses start over and it connects at once, a refused socket is replaced. Something waiting to be sent connects at once too, without starting them over. The 15 s watchdog keeps the pause.
- The signature is the belfry's signer's: its wait has its own end (45 s) and never counts as the relay's.
- Diagnostics tells the two apart: "the relay did not answer our sign-in", "the signer did not sign our sign-in".
- After two in a row the person reads the usual "Connecting…" (`Status.signInFailing`), never that they aren't let in: a timeout is no word about membership.
- Of a refusal Diagnostics shows only what stands before the first ":", at most 40 characters: the rest can hold a name. "No access" is shown only when the belfry itself says so, as before.

ENC-112: Remove answered 404 reads my list again: the key is gone = done, no error; still there = "This session wasn’t found. Try again in a few minutes."

Tests `RelayTest`, `Enc3DevicesTest`, `StatusTest`.

### 19.100 Small rules of 25 December (the lead)

- **Town square** (MOD-1; vectors/placenames.json, iOS e380294): `general` reads "Town square", two words, while its own name is a default: empty, its id, or the older "Townsquare", with or without "#". Both names are written back as `general`. Changes 19.31 and 19.40's "Townsquare".
- **ENC-111:** a device added and removed again while this one was away has no card (before: a notice until OK, §17.7).
- **Refusals this app has no words for** (`ServerWords`): the belfry's `message` of a 4xx answer, plain text, one line, at most 300 characters; never of a 5xx; the app's own words for a known `error` first.
- **An invite's sign-in key** is kept under the belfry's domain AND the token until the join worked: another belfry naming the same token never gets the same key.

### 19.101 Who can read it when the belfry runs an agent (MSG-104, MSG-110; server docs/belfry-agents.md §13; iOS SPEC 19.97)

The belfry holds the device key of the agents it runs, so what is encrypted for one of them it can open, answered or not. Until 0.29.4 this app showed the double lock there: a promise that didn't hold.

- belfry.json `agents_run` (64-hex keys only) and `agents_run_models` (`model_name`, `provider`; one with a line break or over 60 characters is left out) are kept with the community's record (`AgentsRun`). A record from an older build, or the defaults, says null: not known. belfry.json is then read whole once, whatever its ETag.
- `World.reads(people)`: **TheyAlone** (the double lock); **Belfry(agents)** (one of the others is in `agents_run`: the single lock and the "Through your belfry" path, stored encrypted here or not, in a conversation and in a private group); **Unknown** (an agent, anybody's, is among them and `agents_run` was never read here: no lock and no promise, "Not known yet if your belfry can read this conversation. This device finds out once it reaches the belfry."). Between people nothing changes, nor for a member's own agent.
- The path names the readers: the people's devices, the belfry ("Runs Lou and passes your messages to it."), each agent by its name with "Claude Haiku through OpenRouter" under it; model and provider are never readers of their own. The empty conversation and Who can read this say the same.

Tests `AgentsRunTest`, `AgentLockTest`; pictures `Enc3ScreensShotsTest` (agent*).

### 19.102 Closed is not private (PRIV-55; the lead, 2026-12-25; server requirements/privacy.md; iOS SPEC 19.98)

The groups relay hides a place from the belfry's members only when it is `private`; `closed` limits who joins and who writes. So one sentence, wherever the app says who reads (`World.whoReads`): "The people in this group can read it." for a private group, "Every member of <community> can read it." for everything else.

- New group: that line under the choice (`GroupJoin.reads`). About and Settings → Closed say it. No lock for "Members only": the people icon.
- A new to-do in a channel or group: "Every member of <community> can see it." / "Everyone in the group sees it." An e-mail in a channel: "Every member's devices", "Comments never leave the belfry; every member can read them."; only a private group's team is alone with it.
- A link into a closed group or channel opens for every member of the belfry, read only ("Ask to join" where the field would be). Still shut: a private group, anything closed for a guest, an event's chat, a proposal's, an application's. A member reads "You’re not in it" there, without a lock.

Tests `WhoReadsTest`.

### 19.103 Nothing is missed by a break (MSG-115; the lead, 2026-12-25; server requirements/messages.md)

Until 0.29.4 the catch-up of some streams started at the newest event the phone held, minus an hour. A live event that came first, or a read that broke off after its newest page, moved that start past older events, and nothing asked for them again.

- **What counts as an answer:** only the relay's own end of stored events, on a signed-in connection. Time that ran out, a CLOSED, a connection that fell: not known. (Timeouts and CLOSED were right before; a fallen connection now says so by itself.)
- **`CatchUp`**, one per stream, kept in the store (`catch-up:<stream>`): encrypted messages with people, private groups, channels and groups, and on the community relay events, profiles, wraps and the old messages. `top` = read whole up to there; `gaps` = what broke off below it. A read goes from the newest page down, until an EMPTY page (a relay cuts an answer at its own limit; the community relay's is 300 a question); the next page starts at the same second again. A broken read goes on where it stopped, after what is newer, also at the next start. No `top` yet: once from the beginning.
- **Order and pace:** private messages first, one read at a time, 0.4 s between pages; after a break again in 60 s, never sooner because of what it has just stored, or at once after a new sign-in.
- **The belfry's own relays always want a sign-in** (`Relay.wantsSignIn`), however often the connection breaks before they ask: unsigned, an answer shows what is public, moves no mark, and nothing counts as gone or empty.
- **The live subscription** starts at those marks. Answered whole it moves them itself; with 100 events or more on one question its answer may have been cut: the stream is then read page by page.
- **A question asked again on the same connection** (after the sign-in) gets a new id on the wire (`main~2`), and the first is closed: a late end of the first is never taken for the second's.
- **Written first:** a page's events are in the store before its mark or its place in the history moves; both are in the same database file, wiped together. A page the phone can't write (its storage is full) moves nothing and is asked for again; live events that couldn't be written keep every mark where it is until all streams were read again.
- **Unread:** a message found in a hole counts only when it is newer than my own read mark there. None makes a notification.
- A new private group and a new channel are read page by page from their start too. A guest who becomes a member reads every stream once more; a closed or private group I come into (again) is read from its beginning: what was read before says nothing about what I wasn't shown (`groupsJoined`).
- The groups relay cuts every answer at 1000 events and still says it is the end. "Is this group gone?" and an event's versions are asked page by page too: a quiet group left out of a cut answer isn't gone.

Tests `CatchUpTest`, `CatchUpSessionTest` (a relay that answers after 7 s, one that cuts, one that breaks off, something live first).

### 19.104 An edit keeps what the form doesn't know (belfry and osv, 24 Dec 2026; the web's core/keeptags.ts at 0bf72cd)

- A host's new version of an event (31922 / 31923) and of a ticket (30402) is the newest version's tags with only what the host
  changed: the tags the form writes for what it showed are compared with those it writes for what it says now. A field that reads
  the same keeps its tags as they are, order and extra elements included; a changed one is replaced where it stood. `a`, `r` and
  `location` (a ticket: `a`, `t`) can stand several times: only the one the form shows is touched. `price`, `price_at`, `vat`
  count as one. Code: `KeepTags`.
- Never carried into the next version, by an edit, a cancel, a reopen or an invitation: `client`, `notify`, `changed` (else every
  later save mails the people going again). This app doesn't offer "Tell the people going".
- The words stay byte for byte when the host left them alone.
- An event's time zone stays: the form shows and changes its times in the event's own zone. One without a zone gets none; one
  without an end gets one only when the host picks it.
- A discount code's end is shown and set in the event's time zone (EV-110), the phone's only when the event has none; the form says
  "Date and time, the event’s time zone" when the two clocks differ. Ticket prices with an end (`price_at`) are not shown or
  edited here, only kept.

### 19.105 No key is ever shown as text (UI-120, UI-30; the lead, 26 Dec 2026)

- `vectors/no-keys.json` (made here, `tools/no-keys-vectors.py`; web and iPhone run the same file): npub, nprofile, naddr, nevent,
  note, nsec (`1` and 20 bech32 characters or more) and 64 hex characters.
- In an address every one of them is "…", before the address is shortened (UI-98). A bare key in a message: somebody this belfry
  knows = "@Name", which opens their profile (plain words inside a link), any other "…"; a bare 64-hex word stays (a checksum).
  In code everything stays, except nsec. A one-line text (a list, a title, a quoted message, a preview card) reads the same, plain.
- Only what is drawn. What is sent, saved, copied, put in a field or opened keeps the whole text. Code: `NoKeys`, `World.shownLine`,
  app `shownLine`; `Markdown.plain` is for showing only. `World.todoTitle` and `withNames` (a to-do made from a message) never use it.

### 19.106 Group keys in key packs, and what an account leaves behind (the lead and belfry-encryption, 26 Dec 2026)

- `vectors/group-key-packs.json` (made here, `tools/group-key-packs-vectors.py`; web and iPhone run the same file). A pack holds only
  keys of groups the account is in now. A received group key known only from a pack is set aside: it opens nothing, is shown and
  given nowhere, and no error is said. One complete read (EOSE on the signed-in connection) of the group's 39000 and 39002, both by
  the relay's own key, judges it once: named = held; a list without me, or a 39000 and no list (the relay keeps it from who isn't
  in) = dropped for good; nothing at all = still aside. A key that came in the group's own envelope always stays, also when a pack
  brought it first. Keys kept by earlier versions that came only in a pack are judged once too.
- Sharing: one group without a complete answer = nothing is sent, "try again"; otherwise the groups that name me, the rest left out.
  Code: `enc/InGroup`, `Enc3.setAside / judgeAside`, `Enc3Groups.inGroups / takeAside`, `Enc3Devices.judgeAside / share`.
- An account that leaves the phone takes with it: its database, session, conversation keys, notification key and shown
  notifications, the files it opened or played (`PrivateFiles`: decrypted, a folder per account and per file; opened ones an hour
  at most), and its recordings not posted yet, which the sign-out question counts (`LeavingText`). The first slot is given again:
  a new account's slot is emptied under every name (`Slots.NAMES`), and a closed database never writes to its file again.

### 19.107 What is replaced whole is written on the newest copy (UI-74; the lead and belfry-ios, 28 Dec 2026; iOS SPEC 19.121)

Kind 0, 30078 `belfry:profile`, `belfry:pins`, `belfry:settings`, `belfry:channel-order`, a channel's `belfry:web:<id>` and `belfry:inbox:<id>`:
each write replaces the whole event. `core/outbox/Rebase.kt` = the web's `rebase.ts` (29 Dec 2026, the lead: Android too), `vectors/save.json`;
of `vectors/rebase.json` (iOS until it follows) only the dates and tags.

- A change is queued with what it was changed FROM (`OutboxItem.base`: what this phone held, `{}` when nothing).
- Right before it is signed (`Session.newestThere`) the newest copy is asked for at its relay, signed in, to the end of the answer. "None" is
  an answer. No answer: nothing is written, it waits. A relay that refuses the account: as a refused write (19.79). Whose copies count: mine;
  the belfry's admins for the channel order; the channel's admins and the relay's key for its settings. What the relay gives
  counts, not what came live; in a private group, where it can't tell the events apart, the held copy.
- Only the fields that differ from FROM go on that copy, each whole (a list and a place too). **A field I changed was changed there too: nothing
  of mine is saved and the person is asked** (`Session.CHANGED_MEANWHILE`, a refused item): Keep mine (`Session.saveAnyway`: only my fields
  go over it), or Discard. Never asked: `belfry:settings` and `belfry:pins`, which only I write: my last word stands, `outside_people` person by
  person by the later `at`, pins by what I pinned and took away. Values the app only filled in (`OutboxItem.fills`; `share` "city") give way.
  Queued by an earlier build: what stands in it counts. Tags of the copy there whose name mine doesn't set are kept.
- Dated at least a second after the copy it replaces; more than 300 s ahead of now it waits. Each try is written and signed anew (never
  `signedOnce`).
- Read once more after the relay's answer, OK, "duplicate:" or "replaced:" (`Session.sendWhole`): the groups relay says OK also when it kept a
  newer one. It gives mine, or nothing newer after an OK: out. A newer one: clashes = asked; what I want is there = out; else it goes again.
  A try of which nothing is known is just made again: what I want is there, or it goes, or it clashes.
- What isn't merged (the read state, a receipt): "replaced:" = a newer one is there, so it is out, as "duplicate:".
- While it waits, the screens show it on the newest copy held here (`Session.onNewest`). Pins and settings keep the last copy seen and put
  what was changed since on every newer one that arrives.
- Changed again while one of mine stands refused (it still shows): the two are one change, from what was there before (`Rebase.joined`). A field changed
  elsewhere in between and then edited here asks once too often; set back to exactly the old value it counts as no change.
- Forms fill in, as they arrive, the fields nobody touched.
