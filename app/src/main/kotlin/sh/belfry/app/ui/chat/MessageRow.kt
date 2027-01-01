package sh.belfry.app.ui.chat

import sh.belfry.app.ui.kit.MarkdownWithBox
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import sh.belfry.core.model.channelOfHashtag
import sh.belfry.core.model.knownName
import sh.belfry.core.model.WhoReacted
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import sh.belfry.app.ui.cards.EventCards
import sh.belfry.app.ui.cards.SpecialCard
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.AvatarStack
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.isSafeLink
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Media
import sh.belfry.core.model.Message
import sh.belfry.core.model.Reaction
import sh.belfry.core.model.Special
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Task
import sh.belfry.core.model.ThreadInfo
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.core.outbox.Attachment
import sh.belfry.core.outbox.OutboxStatus
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/**
 * One message of a feed or a thread: avatar, name and time when it starts a block ([first]),
 * the text (Markdown, mentions, #topics) or its card, photos and files, "edited", reactions,
 * the thread chip, and how its sending goes. A long press opens the message menu; in a feed a tap opens the message.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageRow(
    groupId: String,
    m: Message,
    first: Boolean,
    chat: ChatState,
    modifier: Modifier = Modifier,
    announcement: Boolean = false,
    highlight: Boolean = false,
    thread: ThreadInfo? = null,
    onToggleThread: (() -> Unit)? = null,
    /** In a channel's feed (MSG-113): a tap anywhere on the message opens it, and its buttons wait there. Null: it is opened. */
    onOpenThread: (() -> Unit)? = null,
    /** Pinned as the channel's notice: shows the pin mark. */
    pinned: Boolean = false,
    /** The to-do made from this message: shows the mark that ticks it off. */
    todo: Task? = null,
    /** A small tag after the name (an e-mail thread's "team only"), with its icon. */
    tag: Pair<androidx.compose.ui.graphics.vector.ImageVector?, String>? = null,
    /** In a feed of several places (Town): where it was said, on a line of its own; the time then stands at the right, a reaction is one tap away. */
    where: String? = null,
) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val pending = world.pending(m.id)
    // MSG-80: one mark after the time of my message (clock, one tick, red !); it alone opens the send details
    val markFacts = rememberChannelMark(groupId, m, pending)
    val author = world.authorName(groupId, m)
    val avatar: Dp = 36.dp
    val bg = when {
        // the flash of a message a link opened: yellow (canvas channels/message-link)
        highlight -> if (c.isDark) Color(0xFF4A3B10) else Color(0xFFFFF1C9)
        announcement -> c.surface
        else -> Color.Transparent
    }
    Row(
        modifier
            .fillMaxWidth()
            .background(bg)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClickLabel = "Message actions",
                onLongClick = { if (session.reading) session.askToJoin() else chat.menu(m) },
                // one still being sent has no lasting id to open yet
                onClickLabel = if (onOpenThread != null && pending == null) "Open the message" else null,
                onClick = { if (pending == null) onOpenThread?.invoke() },
            )
            .padding(start = 16.dp, end = 16.dp, top = if (first) 8.dp else 1.dp, bottom = 1.dp)
            .testTag("msg-" + m.id),
    ) {
        Box(Modifier.width(avatar)) {
            if (first) {
                val face = if (m.hasProfile()) world.face(m.author).copy(name = author) else Face(m.pubkey, author)
                Avatar(face, size = avatar, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = m.hasProfile()) { nav.go(Routes.profile(m.author)) })
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (first) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        author, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = where != null).clickable(enabled = m.hasProfile(), role = Role.Button) { nav.go(Routes.profile(m.author)) },
                    )
                    if (tag != null) {
                        Spacer(Modifier.width(6.dp))
                        NameTag(tag.first, tag.second)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(ChatFormat.time(world, m.at), fontSize = 12.sp, color = c.faint, maxLines = 1)
                    if (markFacts != null) { Spacer(Modifier.width(2.dp)); ChannelSendMark(groupId, m, pending, markFacts, c.faint) }
                    if (m.edited != null) {
                        Spacer(Modifier.width(6.dp))
                        Text("edited", fontSize = 12.sp, color = c.faint, maxLines = 1)
                    }
                }
                if (where != null) Text(sh.belfry.app.ui.kit.shownLine(where), fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 3.dp).testTag("msg-where"))
            }
            if (announcement) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)) {
                    Icon(BelfryIcons.Megaphone, contentDescription = null, tint = c.orange, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Announcement", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.orange)
                }
            }
            if (pinned) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)) {
                    Icon(BelfryIcons.Pin, contentDescription = null, tint = c.orange, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pinned", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.orange)
                }
            }
            m.cardLine?.let { line ->
                // what a printed card made (onb-town-group, onb-town-topic): "created the group **Sourdough starters**"
                val made = when (val sp = m.special) {
                    is Special.TopicCard -> if (m.fromCard) "#" + (world.group(sp.channelId)?.rawName?.takeIf { it.isNotEmpty() && !it.contains(' ') } ?: sp.channelId) else null
                    is Special.PodCard -> if (m.fromCard) world.group(sp.podId)?.name else null
                    else -> null
                }
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    append(line)
                    if (made != null) { append(" "); withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(made) } }
                }, fontSize = 14.sp, color = c.muted, modifier = Modifier.testTag("card-created-line"))
            }
            if (m.special == Special.None) {
                // a #hashtag opens its channel; this very one, or none of that name: the messages here with it
                val onTag = { t: String -> world.channelOfHashtag(t)?.takeIf { it.id != groupId || chat.groupId != groupId }?.let { nav.openChannel(it.id) } ?: run { chat.topic = t } }
                // MSG-111: folded at its author's `---` line
                if (m.text.isNotEmpty()) sh.belfry.app.ui.kit.AuthorFoldText(m.id, m.text, part = { MarkdownWithBox(it, world.ctx.domain, onTopic = onTag, eventCards = m.eventRefs.isNotEmpty()) }) {
                    MarkdownWithBox(m.text, world.ctx.domain, onTopic = onTag, eventCards = m.eventRefs.isNotEmpty())
                }
            } else {
                SpecialCard(groupId, m)
            }
            MessageLinkPreview(m) // its sender's preview of its first outside link (SPEC 19.87)
            EventCards(m)
            MessageButtons(groupId, m, feed = onOpenThread != null)
            if (!first && m.edited != null) Text("edited", fontSize = 12.sp, color = c.faint)
            val extra = remember(world, m, chat.topic) { world.extraTopics(m, chat.topic) }
            if (extra.isNotEmpty()) {
                Text(extra.joinToString("  ") { "#$it" }, fontSize = 13.sp, color = c.orange, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // UI-103: the viewer says who posted it and leads to it: from the feed its thread, in the thread it is here already
            androidx.compose.runtime.CompositionLocalProvider(LocalPosted provides Posted(m.pubkey, m.at, if (onOpenThread != null) sh.belfry.app.ui.nav.Routes.thread(groupId, m.id) else null)) { MessageMedia(m, chat) }
            if (pending != null) PendingAttachments(pending.attachments, session, chat)
            // MSG-111: Show more after the pictures
            if (m.special == Special.None) sh.belfry.app.ui.kit.AuthorFoldButton(m.id, m.text)
            val reactions = remember(world, groupId, m.id) { world.reactionsOf(groupId, m.id) }
            // no to-do mark here any more (web 2026-11-12): the ⏳ / ☑️ reactions say it
            if (reactions.isNotEmpty() || (where != null && pending == null)) Reactions(groupId, m, reactions, chat, always = where != null)
            if (thread != null && thread.count > 0 && onToggleThread != null) {
                ThreadLine(groupId, m.id, thread, onToggleThread)
            }
            val held = pending?.let { sh.belfry.app.ui.people.heldOf(it) }
            if (pending != null && held != null) {
                // format 3, a private group (SPEC 19.88): held with words, never sent in clear; Try again (or, too many devices: Delete)
                val busy = rememberBusy()
                val gone = held.reason == sh.belfry.core.enc.HoldReason.TOO_MANY
                // the words on their own lines, the actions under them (a long reason never squeezes them)
                Column(Modifier.padding(top = 2.dp).testTag("enc3-group-held")) {
                    Text(sh.belfry.app.ui.people.heldWords(held, world), fontSize = 13.sp, color = c.text)
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (gone) Text(
                            sh.belfry.core.model.GroupEncText.TELL_STEWARD, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                            modifier = Modifier.clickable(role = Role.Button) { nav.go(Routes.channelInfo(groupId)) }.testTag("enc3-group-steward"),
                        )
                        if (gone) Text(" · ", fontSize = 13.sp, color = c.muted)
                        Text(
                            if (busy.busy) "…" else if (gone) "Delete" else sh.belfry.core.enc.EncText.TRY_AGAIN, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                            modifier = Modifier.clickable(enabled = !busy.busy, role = Role.Button) { busy.run { if (gone) session.discard(pending.localId) else session.retry(pending.localId) } }.testTag("enc3-group-try"),
                        )
                    }
                }
            }
            // a message of mine that doesn't start a block has no time: its mark stands at the end of its last line
            if (!first && markFacts != null) ChannelSendMark(groupId, m, pending, markFacts, c.faint, Modifier.align(Alignment.End))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun Reactions(groupId: String, m: Message, reactions: List<Reaction>, chat: ChatState, always: Boolean = false) {
    val session = LocalSession.current
    ReactionChips(
        reactions, chipTag = "reaction-chip",
        onToggle = { r -> session.toggleReaction(groupId, m.id, m.pubkey, r.emoji, m.ev.kind) },
        onAdd = { if (session.reading) session.askToJoin() else chat.menu(m, emojiOnly = true) },
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp), always = always,
    )
}

/**
 * Under a message with replies, one line (web proposal A): the repliers' faces, how many, when,
 * and the start of the last reply. A tap opens the thread.
 */
@Composable
private fun ThreadLine(groupId: String, rootId: String, thread: ThreadInfo, onToggle: () -> Unit) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = sh.belfry.app.ui.nav.LocalSession.current
    val last = world.threadReplies(groupId, rootId).lastOrNull()
    // read state (SPEC 19.27): replies I have not read, in a thread I am in
    val read by session.readState.collectAsState()
    val fresh = sh.belfry.core.read.Unread.thread(world, read, groupId, rootId, session.now())
    val said = last?.let { replyPreview(it.text) { pk -> world.knownName(pk) }.ifEmpty { if (it.media.isNotEmpty()) "a photo" else "" } }.orEmpty()
    Row(
        Modifier.padding(top = 4.dp, bottom = 2.dp).fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onToggle).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarStack(thread.who.take(3).map { world.face(it) }, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            "${thread.count} ${if (thread.count == 1) "reply" else "replies"}" + if (fresh > 0) " · $fresh new" else "",
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF2563EB), maxLines = 1,
        )
        Spacer(Modifier.width(6.dp))
        Text(ChatFormat.time(world, thread.last), fontSize = 12.sp, color = c.faint, maxLines = 1)
        if (last != null && said.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(world.displayName(last.pubkey)) }
                    append(": ")
                    append(said)
                },
                fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
        }
        Spacer(Modifier.width(2.dp))
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.faint, modifier = Modifier.size(14.dp))
    }
}

private val REPLY_LEAD_MENTION = Regex("^(\\s*(nostr:npub1[02-9ac-hj-np-z]+|@\\S+)[,:]?\\s+)+")
private val REPLY_NOSTR = Regex("nostr:\\S+")
private val REPLY_WS = Regex("\\s+")

/** A reply's text for a one-line preview: without the "@someone" it starts with, on one line. */
internal fun replyPreview(text: String, person: (String) -> String? = { null }): String =
    text.replace(REPLY_LEAD_MENTION, "")
        .replace(REPLY_NOSTR, "@…").let { sh.belfry.core.markdown.Markdown.plain(it, person = person) }.replace(REPLY_WS, " ").trim().take(120)

/** A file (tap: opens its address), a recording, or a picture that couldn't be loaded (its file row, canvas v179). */
@Composable
private fun MediaView(media: Media, session: Session, chat: ChatState, failedPicture: Boolean = false) {
    val c = Belfry.colors
    if (media.sealed != null) { SealedMediaView(media, session, chat, failedPicture); return }
    // a recording plays here (web 2026-11-12); one still on this device only (not sent yet) is a file row
    if (media.mime.startsWith("audio/") && media.url.startsWith("https://") && !media.url.startsWith(Session.LOCAL_BLOB)) {
        AudioRow(media)
        return
    }
    val uri = LocalUriHandler.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.padding(top = 4.dp).widthIn(max = 320.dp).fillMaxWidth().clip(shape).border(1.dp, c.line, shape)
            .clickable(role = Role.Button) { if (isSafeLink(media.url)) try { uri.openUri(media.url) } catch (e: Exception) { } }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(sh.belfry.app.ui.kit.MoreIcons.File, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(media.name ?: if (failedPicture) "Picture" else "File", fontSize = 14.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (failedPicture) {
            Spacer(Modifier.width(8.dp))
            Text(sh.belfry.app.ui.kit.PICTURE_FAILED, fontSize = 12.sp, color = c.muted, maxLines = 1)
        }
    }
}

/** A picture of [MediaList]'s row: a private group's sealed one, one still on this device, or one from the network. */
private fun Media.inRow(): Boolean =
    if (sealed != null) mime.startsWith("image/") else isImage && !mime.startsWith("audio/")

/**
 * A message's pictures and files after its text: every picture in ONE row, each in its own shape (MSG-108,
 * [sh.belfry.app.ui.kit.PictureRowView]), then the other files as rows; a picture that can't be loaded leaves the row
 * for its file row. Also under an e-mail in its thread, a to-do comment, a request's message.
 */
@Composable
fun MessageMedia(m: Message, chat: ChatState, edge: androidx.compose.ui.unit.Dp = 16.dp) = MediaList(m.media, chat, edge)

/** [MessageMedia] for media that isn't a message's (a to-do comment's picture links). [edge]: the room between this column and the screen's edge (or the card's), where the row runs on. */
@Composable
fun MediaList(media0: List<Media>, chat: ChatState, edge: androidx.compose.ui.unit.Dp = 16.dp) {
    if (media0.isEmpty()) return
    // CH-111: encrypted, but what opens it is missing or malformed: named, never fetched
    val (unopenable, media) = media0.partition { it.unopenable }
    for (x in unopenable) Text(
        (x.name ?: sh.belfry.core.model.ConvTodoFiles.kindWord(x)) + " · This file can't be opened", fontSize = 14.sp, color = Belfry.colors.muted,
        modifier = Modifier.padding(vertical = 4.dp).testTag("media-unopenable"),
    )
    if (media.isEmpty()) return
    val session = LocalSession.current
    val failed = remember(media) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    val loaded = remember(media) { androidx.compose.runtime.mutableStateMapOf<String, Float>() }
    val pics = media.filter { it.inRow() && failed[it.url] != true }
    // the viewer goes through all of them, in this order
    val posted = LocalPosted.current
    val all = remember(pics.map { it.url }, posted) { pics.map { viewerPicture(it, session, posted) } }
    sh.belfry.app.ui.kit.PictureRowView(pics.map { sh.belfry.core.model.PictureRow.ratio(it.w, it.h) ?: loaded[it.url] }, Modifier.padding(top = 4.dp), edge = edge) { i, box ->
        val p = pics[i]
        RowPicture(p, session, box, onOpen = { chat.viewer = ViewerImage(all, i) }, onRatio = { loaded[p.url] = it }, onFailed = { failed[p.url] = true })
    }
    for (x in media) if (x !in pics) MediaView(x, session, chat, failedPicture = failed[x.url] == true)
}

/**
 * A small square of a picture (a to-do's row, CH-111: the first picture on the to-do itself, as the web's 36 px): a private
 * group's sealed one decrypted on the device, one still on this device, or from the network. Decorative: the row says the rest.
 */
@Composable
fun MediaThumb(media: Media, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    var failed by remember(media.url) { mutableStateOf(false) }
    val image: ImageBitmap? = if (media.sealed != null) rememberSealedImage(media, session) { failed = true }
        else rememberLocalImage(media.url) { if (media.url.startsWith(Session.LOCAL_BLOB)) session.localBlob(media.url) else null }
    val c = Belfry.colors
    Box(modifier.size(size).clip(RoundedCornerShape(8.dp)).background(c.surface2), contentAlignment = Alignment.Center) {
        when {
            image != null -> Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            media.sealed == null && !failed && LocalNetworkImages.current && media.url.startsWith("https://") ->
                AsyncImage(model = media.url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), onError = { failed = true })
            else -> Icon(BelfryIcons.Image, null, tint = c.muted, modifier = Modifier.size(size / 2))
        }
    }
}

/** MEDIA as the viewer shows it: decrypted here, from this device, or from its address. */
internal fun viewerPicture(media: Media, session: Session, posted: Posted?): ViewerPicture = when {
    media.sealed != null -> ViewerPicture(null, sh.belfry.app.ui.kit.ImageBitmapCache.get("sealed:${media.url}"), media.name, { session.sealedMedia(media) }, posted)
    media.url.startsWith(Session.LOCAL_BLOB) -> ViewerPicture(null, null, media.name, { session.localBlob(media.url) }, posted)
    else -> ViewerPicture(media.url, null, media.name, null, posted)
}

/** One picture in its box, drawn whole (never cropped); a tap opens it full size. */
@Composable
private fun RowPicture(media: Media, session: Session, box: Modifier, onOpen: () -> Unit, onRatio: (Float) -> Unit, onFailed: () -> Unit) {
    val image: ImageBitmap? = if (media.sealed != null) rememberSealedImage(media, session, onFailed)
        else rememberLocalImage(media.url) { if (media.url.startsWith(Session.LOCAL_BLOB)) session.localBlob(media.url) else null }
    LaunchedEffect(image) { image?.let { if (it.width > 0 && it.height > 0) onRatio(it.width.toFloat() / it.height) } }
    val network = media.sealed == null && image == null && LocalNetworkImages.current && media.url.startsWith("https://")
    PhotoBox(box, media.name, onClick = onOpen) {
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else if (network) {
            AsyncImage(
                model = media.url, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                onSuccess = { s -> val sz = s.painter.intrinsicSize; if (sz.width > 0f && sz.height > 0f && sz.width.isFinite() && sz.height.isFinite()) onRatio(sz.width / sz.height) },
                onError = { onFailed() },
            )
        }
    }
}

/** SPEC 19.88: a private group's picture, downloaded and decrypted on the device; null until then. */
@Composable
private fun rememberSealedImage(media: Media, session: Session, onFailed: () -> Unit): ImageBitmap? {
    val cacheKey = "sealed:${media.url}"
    var image by remember(media.url) { mutableStateOf(sh.belfry.app.ui.kit.ImageBitmapCache.get(cacheKey)) }
    val network = LocalNetworkImages.current
    LaunchedEffect(media.url, network) {
        if (image != null) return@LaunchedEffect
        if (!network && !media.url.startsWith(Session.LOCAL_BLOB)) return@LaunchedEffect
        val bytes = try { session.sealedMedia(media) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        val bm = withContext(Dispatchers.Default) { bytes?.let { sh.belfry.app.ui.kit.ImageBitmapCache.getOrDecode(cacheKey, it) } }
        if (bm == null) onFailed() else image = bm
    }
    return image
}

/**
 * SPEC 19.88 (§23, §26): a private group's file, encrypted before its upload: downloaded and decrypted on the device. A
 * picture is in the row ([RowPicture]); here a video, a recording or a PDF opens in the phone's viewer; anything else is
 * handed on as a download. [failedPicture]: a picture that couldn't be opened, now its row.
 */
@Composable
private fun SealedMediaView(media: Media, session: Session, chat: ChatState, failedPicture: Boolean = false) {
    val c = Belfry.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var failed by remember(media.url) { mutableStateOf(failedPicture) }
    var busy by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val name = media.name ?: "File"
    Row(
        Modifier.padding(top = 4.dp).widthIn(max = 320.dp).fillMaxWidth().clip(shape).border(1.dp, c.line, shape)
            .clickable(enabled = !busy, role = Role.Button, onClickLabel = "Open $name") {
                busy = true; failed = false
                scope.launch {
                    val bytes = try { session.sealedMedia(media) } catch (e: Exception) { null }
                    val mime = if (sh.belfry.core.model.SealedMedia.opensHere(media.mime)) media.mime else "application/octet-stream"
                    failed = bytes == null || !sh.belfry.app.ui.people.openInViewer(context, session.accountId, bytes, name, mime)
                    busy = false
                }
            }
            .padding(10.dp).testTag("enc3-group-file"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) sh.belfry.app.ui.kit.Spinner(size = 16.dp) else Icon(BelfryIcons.Lock, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(name, fontSize = 14.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (failed) {
            Spacer(Modifier.width(8.dp))
            Text(sh.belfry.core.dm.DmFiles.UNREADABLE, fontSize = 12.sp, color = c.muted, maxLines = 1)
        }
    }
}

/** Photos still in the outbox, shown from the device's copy: one row, like the sent message's (MSG-108). */
@Composable
private fun PendingAttachments(list: List<Attachment>, session: Session, chat: ChatState) {
    if (list.isEmpty()) return
    val loaded = remember(list) { androidx.compose.runtime.mutableStateMapOf<String, Float>() }
    sh.belfry.app.ui.kit.PictureRowView(list.map { sh.belfry.core.model.PictureRow.ratio(it.width, it.height) ?: loaded[it.blobKey] }, Modifier.padding(top = 4.dp)) { i, box ->
        val a = list[i]
        val bitmap = rememberLocalImage(a.blobKey) { session.blob(a.blobKey) }
        LaunchedEffect(bitmap) { bitmap?.let { if (it.width > 0 && it.height > 0) loaded[a.blobKey] = it.width.toFloat() / it.height } }
        PhotoBox(box, a.name, onClick = { chat.viewer = ViewerImage(list.map { x -> ViewerPicture(null, null, x.name, { session.blob(x.blobKey) }) }, i) }) {
            bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
    }
}

/** A picture whose bytes are on the device, decoded off the main thread; null until then (or when there is none). */
@Composable
private fun rememberLocalImage(key: String, bytes: () -> ByteArray?): ImageBitmap? {
    val cacheKey = "local:$key"
    var image by remember(key) { mutableStateOf(sh.belfry.app.ui.kit.ImageBitmapCache.get(cacheKey)) }
    LaunchedEffect(key) {
        if (image != null) return@LaunchedEffect
        val raw = withContext(Dispatchers.IO) { bytes() } ?: return@LaunchedEffect
        image = withContext(Dispatchers.Default) { sh.belfry.app.ui.kit.ImageBitmapCache.getOrDecode(cacheKey, raw) }
    }
    return image
}

@Composable
private fun PhotoBox(box: Modifier, name: String?, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = Belfry.colors
    Box(
        box.background(c.surface2).clickable(role = Role.Image, onClickLabel = "Open the photo", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // its words are the box's ("Picture 2 of 4", PictureRowView); a tap opens it full size
        Icon(BelfryIcons.Image, contentDescription = null, tint = c.faint, modifier = Modifier.size(24.dp))
        content()
    }
}

/** The small tag after a name in an e-mail thread ("guest, by e-mail", "sent as hello@", "team only"). */
@Composable
fun NameTag(icon: androidx.compose.ui.graphics.vector.ImageVector?, text: String, color: Color = Belfry.colors.muted) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(text, fontSize = 12.sp, color = color, maxLines = 1)
    }
}
