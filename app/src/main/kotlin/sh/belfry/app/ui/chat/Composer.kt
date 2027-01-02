package sh.belfry.app.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.yield
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.core.model.ComposerDraft
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import sh.belfry.app.ui.kit.MoreIcons
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BusyIconButton
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.engine.NewAttachment
import sh.belfry.core.engine.Session
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.core.model.ChannelRefs
import sh.belfry.core.model.Mentions
import sh.belfry.core.model.channelCandidates
import sh.belfry.core.model.inChannel
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.publicAddress

/** Documents in one message, beside its six photos. */
private const val FILES_MAX = 10

/** What the person is writing: the text with its caret, picked mentions, attached photos. */
@Stable
class ComposerState {
    /** Backing state for Compose Foundation's text field (enables clipboard/keyboard image paste via contentReceiver). */
    val fieldState = TextFieldState()
    internal var programmaticText: String? = null
    var value: TextFieldValue
        get() = TextFieldValue(fieldState.text.toString(), fieldState.selection)
        set(v) {
            programmaticText = v.text
            fieldState.edit {
                if (asCharSequence().toString() != v.text) replace(0, length, v.text)
                selection = TextRange(v.selection.start.coerceIn(0, length), v.selection.end.coerceIn(0, length))
            }
        }
    /** (name, pubkey) of the people picked with @; sent as `nostr:npub…`. */
    val picked = mutableStateListOf<Pair<String, String>>()
    /** ("#Name", `nostr:naddr…`) of the channels picked with #; sent as the reference. */
    val pickedChannels = mutableStateListOf<Pair<String, String>>()
    val photos = mutableStateListOf<PickedPhoto>()
    var announce by mutableStateOf(false)
    var loadingPhotos by mutableStateOf(0)
    var error by mutableStateOf<String?>(null)
    /** The link preview being built or built for the text's first outside link (SPEC 19.87; [ComposerLinkPreview]). */
    var preview by mutableStateOf<ComposerPreview?>(null)
    /** The link whose preview was closed with ✕: sent with `["preview","none"]` while the text still holds it. */
    var previewDropped by mutableStateOf("")
    /** What else is attached: documents, videos, sound. Sent with the photos. */
    val files = mutableStateListOf<NewAttachment>()
    /** Asks the field for focus (set by the composer on screen). */
    var focus: (() -> Unit)? = null

    fun clear() {
        value = TextFieldValue("")
        picked.clear()
        pickedChannels.clear()
        photos.clear()
        files.clear()
        announce = false
        error = null
        preview = null
        previewDropped = ""
    }

    fun set(text: String, picks: List<Pair<String, String>> = emptyList(), channels: List<Pair<String, String>> = emptyList()) {
        value = TextFieldValue(text, TextRange(text.length))
        picked.clear()
        picked.addAll(picks)
        pickedChannels.clear()
        pickedChannels.addAll(channels)
        error = null
        preview = null
        previewDropped = ""
    }

    /**
     * The tags a message sent now carries for its preview (SPEC 19.87): `["preview","none"]` when ✕ was
     * tapped for the link the text still holds; the built preview's tags when it is for that link; else
     * none (still building, nothing usable, no link). Read it in `onSend` (the box is cleared after).
     * [files]: the community's file server (never previewed).
     */
    fun previewTags(domain: String, files: String = ""): List<List<String>> {
        val link = sh.belfry.core.preview.LinkPreviews.outsideLink(value.text, emptyList(), domain, files) ?: return emptyList()
        if (link == previewDropped) return listOf(sh.belfry.core.preview.LinkPreviews.NO_PREVIEW)
        val p = (preview as? ComposerPreview.Ready)?.preview ?: return emptyList()
        return if (p.url == link) p.tags() else emptyList()
    }

    /** The text as sent: picked "#Name"s as their channel references (mentions are the session's job). */
    fun outgoing(text: String): String = ChannelRefs.substitute(text, pickedChannels.filter { text.contains(it.first) })
}

@Composable
fun rememberComposerState(key: Any? = null): ComposerState = remember(key) { ComposerState() }

/**
 * The message box (UI-100, channels/composer-*: ONE box everywhere a person writes): a field that grows to a few lines (Enter adds a line), the @ picker above it,
 * picked photos as removable thumbnails, and a send button that locks while [onSend] runs, so a
 * double tap never sends twice. Under the text, at the right: a paper clip, the microphone, Send (Xavier, 31 Dec 2026); out of use
 * one line, the same three at its end. The paper clip ([photos]) opens the system's picker for photos and files, several at once;
 * without [files] for photos only. What else can be added is behind "Add…" in the menu under the bar ([AddHere]).
 *
 * With [groupId] (a channel's composer, not direct messages): "#" and a few letters suggest
 * channels (a pick writes "#Name", sent as `nostr:naddr…`); the @ picker marks people who are not
 * in the channel, and a note above the field says so with Invite ([onInvite]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Composer(
    state: ComposerState,
    placeholder: String,
    onSend: suspend (text: String, files: List<NewAttachment>, picked: List<Pair<String, String>>, announce: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    photos: Boolean = true,
    files: Boolean = true,
    groupId: String? = null,
    onInvite: (suspend (pubkey: String) -> String)? = null,
    /**
     * Where the unsent text is kept on this device ([ComposerDraft.channel], [ComposerDraft.thread]):
     * leaving and coming back brings it back, sending clears it (web 2026-11-11). Null: no draft.
     */
    draftKey: String? = null,
    /** True while the box holds something else than a new message (an edit): the draft is left alone. Read in a snapshot. */
    draftPaused: () -> Boolean = { false },
    /** A mode's colour (an e-mail thread: blue for an e-mail, yellow for a comment): the field's border and Send. */
    tint: androidx.compose.ui.graphics.Color? = null,
    onTint: androidx.compose.ui.graphics.Color? = null,
    /** Where typing here is told to others (docs/typing.md): keystrokes only, never a restored draft or an edit. Null: never. */
    typingPlace: sh.belfry.core.typing.TypingPlace? = null,
    /** Plain text and photos only: no @ picker (a guest in a topic reached through a card, SPEC 19.77). */
    plain: Boolean = false,
    /**
     * Build the preview of the text's first outside link on this device and show it above the field with ✕
     * (SPEC 19.87), its picture stored as this place needs ([sh.belfry.core.engine.LinkPreviewService.modeFor]).
     * The sender passes [ComposerState.previewTags] with the message. Null: no preview here (an edit, e-mail).
     */
    linkPreview: sh.belfry.core.preview.PreviewMode? = null,
    /** The # picker where there is no [groupId] (a private conversation: the channel as `nostr:naddr` in the text, UI-84). */
    channels: Boolean = false,
    /** A to-do or a comment on one: never cut; the count from MAX − 50, past MAX Send is off and a line says by how much. */
    limit: sh.belfry.core.model.TextLimit? = null,
    /** The channel or group what is written here goes to, when the website may show it: "Public on …" while writing (PRIV-54). */
    publicIn: String? = null,
    /** A voice message: the one button at the right is the microphone while there is nothing to send (UI-138). Null: it is Send alone. */
    onRecord: (() -> Unit)? = null,
) {
    val c = Belfry.colors
    val typingSession = LocalSession.current
    if (draftKey != null) ComposerDraftKeeper(state, draftKey, draftPaused)
    val world = LocalWorld.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val busy = rememberBusy()

    val addPhotoUris: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val allowed = (6 - state.photos.size).coerceAtLeast(0)
            val batch = uris.take(allowed)
            if (batch.isEmpty()) {
                state.error = "At most 6 photos per message."
            } else {
                state.loadingPhotos += batch.size
                batch.forEachIndexed { i, uri ->
                    val p = Photos.load(context, uri, state.photos.size + i)
                    state.loadingPhotos -= 1
                    if (p != null) state.photos.add(p) else state.error = "A photo could not be read."
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        addPhotoUris(uris)
    }
    val guestHere = typingSession.guest.collectAsState().value != null
    val anyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        fun image(u: Uri) = context.contentResolver.getType(u)?.startsWith("image/") == true
        addPhotoUris(uris.filter { image(it) })
        val others = uris.filter { !image(it) }
        if (others.isNotEmpty()) scope.launch {
            state.loadingPhotos += others.size
            for (u in others) {
                try {
                    val f = sh.belfry.app.ui.kit.readPickedFile(context, u, if (guestHere) sh.belfry.core.dm.DmFiles.MAX_GUEST else sh.belfry.core.dm.DmFiles.MAX)
                    if (f == null) state.error = sh.belfry.core.dm.DmFiles.tooLarge(guestHere)
                    else if (state.files.size >= FILES_MAX) state.error = "At most $FILES_MAX files per message."
                    else state.files.add(NewAttachment(f.name, f.mime, f.bytes))
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { state.error = "This file could not be read." }
                finally { state.loadingPhotos -= 1 }
            }
        }
    }
    val receiveContent = remember(photos, context) {
        ReceiveContentListener { transferableContent ->
            if (!photos || !transferableContent.hasMediaType(MediaType.Image)) {
                return@ReceiveContentListener transferableContent
            }
            val uris = ArrayList<Uri>()
            val remaining = transferableContent.consume { item ->
                val uri = item.uri
                if (uri != null && context.contentResolver.getType(uri)?.startsWith("image/") != false) {
                    uris.add(uri)
                    true
                } else {
                    false
                }
            }
            if (uris.isNotEmpty()) addPhotoUris(uris)
            remaining
        }
    }
    LaunchedEffect(state, typingPlace) {
        var prev = state.fieldState.text.toString()
        snapshotFlow { state.fieldState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current == prev) return@collect
                prev = current
                val prog = state.programmaticText
                if (prog != null && prog == current) {
                    state.programmaticText = null
                    return@collect
                }
                state.programmaticText = null
                state.error = null
                if (typingPlace != null) {
                    if (current.isBlank()) typingSession.typingCleared(typingPlace)
                    else typingSession.typed(typingPlace, current, restored = draftPaused())
                }
            }
    }
    SideEffect {
        state.focus = { runCatching { focusRequester.requestFocus() } }
    }

    val v = state.value
    val caret = v.selection.end.coerceIn(0, v.text.length)
    val query = if (v.selection.collapsed && !plain) Mentions.query(v.text.substring(0, caret)) else null
    val candidates = if (query != null) Mentions.candidates(query, world.people, world.me) else emptyList()
    val here = groupId?.let { world.group(it) }
    val chanQuery = if ((groupId != null || channels) && !plain && query == null && v.selection.collapsed) ChannelRefs.query(v.text.substring(0, caret)) else null
    val chans = if (chanQuery != null) world.channelCandidates(chanQuery) else emptyList()
    // people mentioned in the draft who cannot see this channel: said before sending, with Invite
    val outside = if (here != null) state.picked.filter { (name, pk) -> v.text.contains("@$name") && !world.inChannel(here, pk) } else emptyList()
    val overLimit = limit?.error(v.text)
    var focused by remember { mutableStateOf(false) }
    // PRIV-54: the sheet outlives the focus it takes from the field
    val address = publicIn?.let { world.publicAddress(world.group(it)) }
    var aboutPublic by remember { mutableStateOf(false) }
    if (aboutPublic && publicIn != null && address != null) PublicSheet(publicIn, address) { aboutPublic = false }
    val canSend = (v.text.isNotBlank() || state.photos.isNotEmpty() || state.files.isNotEmpty()) && state.loadingPhotos == 0 && overLimit == null

    // UI-138: a message's button is never off. A to-do or a comment ([limit]) keeps a Send that waits for words
    val nothing = v.text.isBlank() && state.photos.isEmpty() && state.files.isEmpty() && state.loadingPhotos == 0
    val mic = onRecord != null && nothing && !busy.busy
    // a second tap on Send falls on the microphone that took its place: not meant
    var sentAt by remember { androidx.compose.runtime.mutableLongStateOf(-10_000L) }

    Column(modifier.fillMaxWidth()) {
        if (query != null && candidates.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(c.surface)) {
                candidates.forEachIndexed { i, (pubkey, name) ->
                    if (i > 0) Hairline()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            val (text, pos) = Mentions.pick(v.text, caret, query, name)
                            state.value = TextFieldValue(text, TextRange(pos))
                            if (state.picked.none { it.second == pubkey }) state.picked.add(name to pubkey)
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(world.face(pubkey), size = 24.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(name, fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (here != null && !world.inChannel(here, pubkey)) {
                            Spacer(Modifier.width(8.dp))
                            Text("not in this channel", fontSize = 12.sp, color = c.faint, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (chanQuery != null && chans.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(c.surface).testTag("channel-picker")) {
                chans.forEachIndexed { i, pick ->
                    if (i > 0) Hairline()
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            val (text, pos) = ChannelRefs.pick(v.text, caret, chanQuery, pick.group.name)
                            state.value = TextFieldValue(text, TextRange(pos))
                            val label = "#" + pick.group.name
                            if (state.pickedChannels.none { it.first == label }) state.pickedChannels.add(label to pick.ref)
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(pick.group.icon, fontSize = 15.sp, color = c.muted, modifier = Modifier.width(24.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(pick.group.name, fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        outside.forEach { (name, pk) -> OutsideNote(name, pk, world.isGuest(pk), onInvite) }
        if (state.announce) {
            Row(Modifier.fillMaxWidth().background(c.surface).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(BelfryIcons.Megaphone, contentDescription = null, tint = c.orange, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Announcement: sent to the channel and e-mailed to its followers", fontSize = 13.sp, color = c.text, modifier = Modifier.weight(1f))
                IconAction(BelfryIcons.Close, "Not an announcement", { state.announce = false })
            }
        }
        state.error?.let { Text(it, fontSize = 13.sp, color = c.danger, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) }
        if (focused && address != null) PublicLine(address) { aboutPublic = true }
        // UI-100: one rounded box with everything in it. Its buttons stand beside the text, at the foot of it: nothing moves while one writes (UI-138)
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(shape).background(c.bg).border(if (tint != null) 2.dp else 1.dp, tint ?: if (focused) c.text else c.line, shape)
                // anywhere in the box writes
                .pointerInput(Unit) { detectTapGestures { runCatching { focusRequester.requestFocus() } } }
                .padding(8.dp).testTag("composer-box"),
        ) {
            if (state.photos.isNotEmpty() || state.loadingPhotos > 0) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.photos.forEachIndexed { i, p ->
                        Box(Modifier.size(70.dp)) {
                            Image(p.thumb, contentDescription = "Photo ${i + 1}", contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).align(Alignment.BottomStart).clip(RoundedCornerShape(12.dp)))
                            Box(
                                Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(c.accent).clickable(role = Role.Button, onClickLabel = "Remove photo ${i + 1}") { state.photos.remove(p) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(BelfryIcons.Close, contentDescription = "Remove photo ${i + 1}", tint = c.onAccent, modifier = Modifier.size(12.dp)) }
                        }
                    }
                    if (state.loadingPhotos > 0) Box(Modifier.size(70.dp), contentAlignment = Alignment.Center) { Spinner() }
                }
            }
            for (f in state.files.toList()) Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp).clip(RoundedCornerShape(12.dp)).background(c.surface).padding(start = 12.dp).testTag("composer-file"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MoreIcons.File, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                Text(sh.belfry.app.ui.kit.shownLine(f.name), fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                IconAction(BelfryIcons.Close, "Remove ${f.name}", { state.files.remove(f) })
            }
            if (linkPreview != null && !plain) ComposerLinkPreview(state, linkPreview, compact = true)
            val pickLabels = remember(state.picked.toList(), state.pickedChannels.toList()) {
                state.picked.map { "@" + it.first } + state.pickedChannels.map { it.first }
            }
            val markRanges = remember(v.text, pickLabels) {
                if (pickLabels.isEmpty()) emptyList() else PickMarks.marks(v.text, pickLabels)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComposerInput(
                        state, placeholder, Modifier.weight(1f),
                        fieldModifier = Modifier.focusRequester(focusRequester).onFocusChanged { focused = it.isFocused }.contentReceiver(receiveContent),
                        marks = markRanges, bare = true,
                    )
                    if (photos) RoundAction(if (files) MoreIcons.Clip else BelfryIcons.Image, if (files) "Attach photos or files" else "Add photos", enabled = !busy.busy) {
                        if (files) anyPicker.launch(arrayOf("*/*")) else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    val lit = limit == null || canSend || busy.busy
                    Box(Modifier.size(40.dp).clip(CircleShape).background(if (lit) (tint ?: c.accent) else c.surface2), contentAlignment = Alignment.Center) {
                        BusyIconButton(
                            if (mic) MoreIcons.Mic else BelfryIcons.ArrowUp, if (mic) "Record a voice message" else "Send",
                            onClick = act@{
                                if (mic) { if (android.os.SystemClock.uptimeMillis() - sentAt > 700) onRecord?.invoke(); return@act }
                                if (!canSend) {
                                    if (state.loadingPhotos > 0) state.error = "Still reading what you attached. Try again in a moment." else runCatching { focusRequester.requestFocus() }
                                    return@act
                                }
                                val text = state.outgoing(state.value.text.trim())
                                val all = state.photos.map { it.attachment } + state.files
                                if (text.isNotEmpty() || all.isNotEmpty()) {
                                    val typed = state.value.text
                                    onSend(text, all, state.picked.toList(), state.announce)
                                    typingPlace?.let { typingSession.typingSent(it) }
                                    // (an edit sent: the channel's own unsent text may be back in the box already, and stays)
                                    if (state.value.text.isEmpty() || state.value.text.contains(typed)) state.clear()
                                    sentAt = android.os.SystemClock.uptimeMillis()
                                }
                            },
                            modifier = Modifier.testTag("composer-send"),
                            enabled = limit == null || canSend,
                            tint = if (lit) (onTint ?: c.onAccent) else c.muted,
                            busy = busy,
                            // the text, photos and picks stay in the box (cleared only after onSend returned)
                            onError = { state.error = (it as? ActionException)?.message ?: "Not saved on this phone. Try again." },
                        )
                    }
            }
        }
        if (limit != null) {
            val count = limit.counter(v.text)
            if (overLimit != null) Text(
                overLimit, fontSize = 12.sp, color = c.danger,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp).testTag("composer-limit")
                    .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Assertive },
            ) else if (count != null) Text(
                count, fontSize = 12.sp, color = c.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp).testTag("composer-count")
                    .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
    }
}

/** A button in the box: a round grey one. */
@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(Modifier.size(40.dp).clip(CircleShape).background(c.surface2).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = c.text, modifier = Modifier.size(22.dp))
    }
}

/**
 * "<name> is not in this channel: they won't be told and can't read this." with Invite (a member:
 * a direct message with the channel's link; a guest of another channel: "Add as a guest"). The
 * button locks while [onInvite] runs; its answer (a fixed text) replaces it.
 */
@Composable
private fun OutsideNote(name: String, pubkey: String, guest: Boolean, onInvite: (suspend (String) -> String)?) {
    val c = Belfry.colors
    var said by remember(pubkey) { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().background(c.surface).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("outside-note"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$name is not in this channel" + (if (guest) " (a guest of another one)" else "") + ": they won't be told and can't read this.",
            fontSize = 13.sp, color = c.text, modifier = Modifier.weight(1f),
        )
        if (onInvite != null) {
            Spacer(Modifier.width(8.dp))
            val s = said
            if (s != null) {
                Text(s, fontSize = 13.sp, color = c.muted)
            } else {
                BusyButton(
                    if (guest) "Add as a guest" else "Invite", onClick = { said = onInvite(pubkey) },
                    kind = ButtonKind.Ghost, small = true, modifier = Modifier.testTag("outside-invite"),
                    onError = { said = (it as? ActionException)?.message ?: "Could not invite. Try from the channel's Invite." },
                )
            }
        }
    }
}

/** What the composer's Invite says once it worked (the web's labels). */
fun inviteSaid(r: Session.Invited): String = when (r) {
    Session.Invited.ASKED -> "Link sent · they apply"
    Session.Invited.GUEST -> "Added as a guest"
    else -> "Invited"
}

/** "Editing your message · Cancel", above the composer while an edit is open. */
@Composable
fun EditingBar(onCancel: () -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().background(c.surface).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(BelfryIcons.Edit, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("Editing your message", fontSize = 13.sp, color = c.text, modifier = Modifier.weight(1f))
        Text("Cancel", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.clickable(role = Role.Button, onClick = onCancel).padding(4.dp))
    }
}

/** What is written and the grey words before it: one line box, whole lines, so the field keeps its height at the first letter (UI-138). */
internal val WRITING = TextStyle(
    fontSize = 16.sp, lineHeight = 22.sp,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None),
)

/**
 * The Composer's own text input (UI-84): the one field every message-like text is typed in. The Composer draws it with
 * its picker, photos and Send; the e-mail sheets, whose form has its own Send, draw it alone with [KeepComposerDraft].
 * MARKS = the picked labels' ranges (semibold on a soft tint); LINES = the height it grows between.
 */
@Composable
fun ComposerInput(
    state: ComposerState,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
    marks: List<IntRange> = emptyList(),
    minLines: Int = 1,
    maxLines: Int = 6,
    /** Inside the Composer's box: no frame of its own. */
    bare: Boolean = false,
) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(10.dp)
    val markTint = c.text.copy(alpha = 0.14f)
    val layoutRef = remember { object { var value: TextLayoutResult? = null } }
    Box(
        modifier.heightIn(min = 40.dp).then(if (bare) Modifier else Modifier.clip(shape).border(if (tint != null) 2.dp else 1.dp, tint ?: c.line, shape).background(c.bg))
            .padding(horizontal = if (bare) 8.dp else 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            state = state.fieldState,
            modifier = Modifier.fillMaxWidth().then(fieldModifier).testTag("composer-field"),
            textStyle = WRITING.copy(color = c.text),
            cursorBrush = SolidColor(c.text),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            onTextLayout = { getResult -> layoutRef.value = getResult() },
            decorator = { inner ->
                Box(
                    Modifier.fillMaxWidth().drawBehind {
                        if (marks.isEmpty()) return@drawBehind
                        val layout = layoutRef.value ?: return@drawBehind
                        val len = layout.layoutInput.text.length
                        for (r in marks) {
                            if (r.first >= 0 && r.last + 1 <= len) {
                                drawPath(layout.getPathForRange(r.first, r.last + 1), color = markTint)
                            }
                        }
                    },
                ) {
                    if (state.fieldState.text.isEmpty()) Text(placeholder, style = WRITING, color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
    }
}

/** The Composer's draft store for a box drawn with [ComposerInput] alone (the e-mail sheets): brought back, kept as typed. */
@Composable
fun KeepComposerDraft(state: ComposerState, key: String) = ComposerDraftKeeper(state, key) { false }

/**
 * Brings the draft of [key] back into an empty box, and keeps what is typed there. The text and
 * [paused] are read in one snapshot, so the text of an edit is never taken for the draft; the box
 * as it is found (and as it is left by an edit) is not written, only what changes after.
 */
@Composable
private fun ComposerDraftKeeper(state: ComposerState, key: String, paused: () -> Boolean) {
    val session = LocalSession.current
    val isPaused = paused()
    LaunchedEffect(key, isPaused) {
        if (isPaused) return@LaunchedEffect
        val d = try { session.draft(key) } catch (e: Exception) { null } ?: return@LaunchedEffect
        if (state.value.text.isEmpty() && state.photos.isEmpty() && !paused()) state.set(d.text, d.picked, d.channels)
    }
    LaunchedEffect(key) {
        var skip = true
        snapshotFlow { if (paused()) null else Triple(state.value.text, state.picked.toList(), state.pickedChannels.toList()) }
            .distinctUntilChanged()
            .collect { v ->
                if (v == null) skip = true
                else if (skip) skip = false
                else session.saveDraft(key, v.first, v.second, v.third)
            }
    }
}

/**
 * channels/composer-mention: each picked label still whole in the text (`@Name`, `#Channel`) is
 * marked semibold on a soft tint of the text's colour (about 14%), spaces included; what follows is
 * plain. A label that no longer matches loses its mark (and is sent as plain text); typing it back
 * marks it again while the pick is remembered. The text and its offsets are unchanged.
 */
class PickMarks(private val labels: List<String>, private val color: androidx.compose.ui.graphics.Color) : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val raw = text.text
        val spans = marks(raw, labels)
        if (spans.isEmpty()) return androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
        val b = androidx.compose.ui.text.AnnotatedString.Builder(text)
        val style = androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, background = color.copy(alpha = 0.14f))
        for (r in spans) b.addStyle(style, r.first, r.last + 1)
        return androidx.compose.ui.text.input.TransformedText(b.toAnnotatedString(), androidx.compose.ui.text.input.OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is PickMarks && other.labels == labels && other.color == color
    override fun hashCode() = labels.hashCode() * 31 + color.hashCode()

    companion object {
        /** Where the labels stand whole in TEXT: not followed by a letter or digit (a longer name is someone else). Longest first. */
        fun marks(text: String, labels: List<String>): List<IntRange> {
            val out = ArrayList<IntRange>()
            for (l in labels.filter { it.length > 1 }.distinct().sortedByDescending { it.length }) {
                var i = text.indexOf(l)
                while (i >= 0) {
                    val end = i + l.length
                    val whole = end >= text.length || !text[end].isLetterOrDigit()
                    if (whole && out.none { i <= it.last && end - 1 >= it.first }) out.add(i until end)
                    i = text.indexOf(l, i + 1)
                }
            }
            return out.sortedBy { it.first }
        }
    }
}
