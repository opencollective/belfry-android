package sh.belfry.app.ui.kit

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import sh.belfry.app.ui.nav.Nav
import sh.belfry.core.model.channelOfHashtag
import sh.belfry.core.model.NoKeys
import sh.belfry.core.model.knownName
import sh.belfry.core.model.shownLine
import sh.belfry.core.model.RefKind
import sh.belfry.core.model.RefSeen
import sh.belfry.core.model.RefTarget
import sh.belfry.core.model.References
import sh.belfry.core.model.canOpenRef
import sh.belfry.core.model.refSeen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalWorldOrNull
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.app.ui.theme.BelfryColors
import sh.belfry.core.crypto.Bech32
import sh.belfry.core.markdown.Block
import sh.belfry.core.markdown.Inline
import sh.belfry.core.markdown.Markdown
import sh.belfry.core.model.ChannelRefs
import sh.belfry.core.model.Topics
import sh.belfry.core.model.channelOfRef
import sh.belfry.core.model.World

/**
 * Pictures from the network (avatars, photos in messages). Screenshot tests set it to false so
 * renders never depend on the network: a neutral box shows instead.
 */
val LocalNetworkImages = staticCompositionLocalOf { true }

internal fun lockedWords(k: RefKind): String = k.locked

internal fun deletedWords(k: RefKind): String = k.deleted

/** Opens what a reference points to; a drop box opens its page in the browser through [openLink]. */
internal fun openRef(nav: Nav, seen: RefSeen, openLink: (String) -> Unit) {
    when (seen) {
        is RefSeen.GroupSeen -> nav.openChannel(seen.group.id)
        is RefSeen.EventSeen -> nav.go(Routes.event(seen.event.coord))
        is RefSeen.ProposalSeen -> nav.go(Routes.proposal(seen.proposal.groupId))
        is RefSeen.TodoSeen -> nav.go(Routes.todo(seen.group.id, seen.task.id))
        is RefSeen.ExpenseSeen -> nav.go(Routes.expense(seen.group.id, seen.x.id))
        is RefSeen.MessageSeen -> nav.openChannel(seen.group.id, seen.message.ev.id)
        is RefSeen.PersonSeen -> nav.go(Routes.profile(seen.pubkey))
        is RefSeen.PrivateSeen -> nav.go(Routes.privateLink(seen.target))
        is RefSeen.DropSeen -> openLink(seen.url)
        else -> {}
    }
}

/** Whether a tap on reference SEEN opens something. */
internal fun opens(seen: RefSeen): Boolean = when (seen) {
    is RefSeen.Loading, is RefSeen.Locked, is RefSeen.Deleted -> false
    else -> true
}

private class MdContext(
    val c: BelfryColors,
    val world: World?,
    val onMention: (String) -> Unit,
    val onTopic: ((String) -> Unit)?,
    val onLink: (String) -> Unit,
    val onChannel: (String) -> Unit,
    /** References (SPEC 19.44): open what one points to. */
    val onRef: (RefSeen) -> Unit = {},
    /** 5 s passed without a reference's name: the kind's word instead of the grey bar. */
    val waited: Boolean = false,
)

/**
 * The chat's Markdown subset (SPEC 9), never as HTML. `rich = true` (chat messages) also shows
 * `nostr:npub…` as @Name (highlighted when it is me; a tap opens the profile unless [onMention]
 * is given) and #topics (a tap opens the channel of that name; where [onTopic] is given, it decides). `rich = false` is for
 * descriptions, private conversations and a profile's "about": of these a #hashtag is a link only when it names a channel. Only http(s) and mailto links open. A channel reference
 * (`nostr:naddr1…` of a group) shows as "#name" and opens the channel; one this belfry does not
 * know reads "#channel", any other naddr "Nostr address": the raw naddr never shows.
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    rich: Boolean = true,
    color: Color = Belfry.colors.text,
    fontSize: TextUnit = 15.sp,
    maxLines: Int = Int.MAX_VALUE,
    onMention: ((pubkey: String) -> Unit)? = null,
    onTopic: ((topic: String) -> Unit)? = null,
) {
    val c = Belfry.colors
    val world = LocalWorldOrNull.current
    val nav = LocalNav.current
    val openLink = rememberOpenLink()
    val blocks = remember(text, rich) { Markdown.parse(text, if (rich) Markdown.rich else Markdown.asIs) }
    // a reference's name that hasn't come: a grey bar, the kind's word after 5 s (SPEC 19.43 / 19.44)
    var waited by remember { mutableStateOf(false) }
    if (rich && (text.contains("naddr1") || text.contains("/#/") || text.contains("/events/") || text.contains("/drop/"))) {
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(5_000); waited = true }
    }
    val ctx = MdContext(
        c, world,
        onMention = onMention ?: { pk -> nav.go(Routes.profile(pk)) },
        onTopic = onTopic,
        onLink = openLink,
        onChannel = { id -> nav.openChannel(id) },
        onRef = { seen -> openRef(nav, seen, openLink) },
        waited = waited,
    )
    val line = (fontSize.value * 1.4f).sp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (b in blocks) {
            when (b) {
                is Block.Paragraph -> Text(lines(b.lines, ctx), color = color, fontSize = fontSize, lineHeight = line, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                is Block.Heading -> Text(
                    buildAnnotatedString { add(b.content, ctx) }, color = c.text, fontWeight = FontWeight.SemiBold,
                    fontSize = (fontSize.value * if (b.level == 1) 1.15f else 1.05f).sp, lineHeight = line, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                )
                is Block.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    b.items.forEachIndexed { i, item ->
                        Row {
                            Text(if (b.ordered) "${i + 1}." else "•", color = c.muted, fontSize = fontSize, lineHeight = line, modifier = Modifier.width(22.dp))
                            Text(buildAnnotatedString { add(item, ctx) }, color = color, fontSize = fontSize, lineHeight = line, modifier = Modifier.weight(1f))
                        }
                    }
                }
                is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(c.line))
                    Text(lines(b.lines, ctx), color = c.muted, fontSize = fontSize, lineHeight = line, modifier = Modifier.padding(start = 10.dp).weight(1f))
                }
                is Block.CodeBlock -> Text(
                    NoKeys.code(b.text), color = c.text, fontFamily = FontFamily.Monospace, fontSize = (fontSize.value * 0.9f).sp, lineHeight = line,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c.surface2).padding(10.dp),
                )
            }
        }
    }
}

/**
 * A reference inside the text (SPEC 19.44, canvas channels/link-preview-inline): its name,
 * tappable ("#" + name for a channel or group, 📅 an event, 📝 a proposal, ☐ a to-do, "a message
 * from <name>", "@<name>", 📥 a drop box), never its id; a grey
 * bar while the name hasn't come, then the kind's word; grey words, not tappable, when I can't
 * open it or it is deleted.
 */
private fun AnnotatedString.Builder.appendRef(seen: RefSeen, ctx: MdContext) {
    val c = ctx.c
    val style = SpanStyle(fontWeight = FontWeight.Medium, background = c.surface2)
    fun link(label: String) = withLink(LinkAnnotation.Clickable("ref", TextLinkStyles(style)) { ctx.onRef(seen) }) { append(label) }
    when (seen) {
        is RefSeen.GroupSeen -> link(seen.group.icon + ctx.shown(seen.group.name))
        is RefSeen.EventSeen -> link("📅 " + ctx.shown(seen.event.title))
        is RefSeen.ProposalSeen -> link("📝 " + ctx.shown(seen.proposal.title))
        is RefSeen.ExpenseSeen -> link(ctx.shown(sh.belfry.core.model.Expenses.shortName(seen.x.now)))
        is RefSeen.TodoSeen -> link((if (seen.task.done) "☑ " else "☐ ") + ctx.shown(seen.task.title))
        is RefSeen.MessageSeen -> link("a message from " + (ctx.world?.displayName(seen.message.ev.pubkey) ?: "someone"))
        is RefSeen.PrivateSeen -> link(References.PRIVATE_LINK)
        is RefSeen.PersonSeen -> link("@" + (ctx.world?.displayName(seen.pubkey) ?: "someone"))
        is RefSeen.DropSeen -> link("📥 drop box" + (seen.group?.takeIf { it.named }?.let { " of #${it.name}" } ?: ""))
        is RefSeen.Locked -> withStyle(SpanStyle(color = c.muted)) { append(lockedWords(seen.kind)) }
        is RefSeen.Deleted -> withStyle(SpanStyle(color = c.muted)) { append(deletedWords(seen.kind)) }
        is RefSeen.Loading -> if (ctx.waited) {
            withStyle(SpanStyle(color = c.muted)) { append(seen.kind.word) }
        } else {
            withStyle(SpanStyle(background = c.surface2, color = c.surface2)) { append("\u2007".repeat(9)) }
        }
    }
}

private fun MdContext.shown(title: String): String = world?.shownLine(title) ?: NoKeys.line(title) { null }

/** Only these open; anything else stays text (SPEC 15). */
fun isSafeLink(href: String): Boolean {
    val h = href.lowercase()
    return h.startsWith("https://") || h.startsWith("http://") || h.startsWith("mailto:")
}

private fun lines(lines: List<List<Inline>>, ctx: MdContext): AnnotatedString = buildAnnotatedString {
    lines.forEachIndexed { i, l ->
        if (i > 0) append('\n')
        add(l, ctx)
    }
}

/** #NAME as a link to the channel it names, or [plain]. */
private fun AnnotatedString.Builder.addTag(name: String, ctx: MdContext, plain: () -> Unit) {
    val g = ctx.world?.channelOfHashtag(name)
    if (g == null) plain()
    else withLink(LinkAnnotation.Clickable("topic", TextLinkStyles(SpanStyle(fontWeight = FontWeight.Medium, color = ctx.c.orange))) { ctx.onChannel(g.id) }) { append("#$name") }
}

private fun AnnotatedString.Builder.addTagged(text: String, ctx: MdContext) {
    if ('#' !in text || ctx.world == null) { append(text); return }
    var last = 0
    for (m in Topics.HASHTAG.findAll(text)) {
        val at = m.range.first + m.groupValues[1].length
        append(text.substring(last, at))
        addTag(m.groupValues[2], ctx) { append("#" + m.groupValues[2]) }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

private fun AnnotatedString.Builder.add(nodes: List<Inline>, ctx: MdContext, inLink: Boolean = false) {
    val c = ctx.c
    for (n in nodes) {
        when (n) {
            // UI-120: a key in the words is somebody's name (which opens their profile) or "…"; in a link's words the link is what one taps
            is Inline.Text -> for (p in NoKeys.pieces(n.text) { ctx.world?.knownName(it) }) when (p) {
                is NoKeys.Piece.Text -> if (inLink) append(p.text) else addTagged(p.text, ctx)
                is NoKeys.Piece.Person -> if (inLink) append("@" + p.name) else {
                    val style = SpanStyle(fontWeight = FontWeight.Medium, background = if (p.pubkey == ctx.world?.me) c.orange.copy(alpha = 0.22f) else c.surface2)
                    withLink(LinkAnnotation.Clickable("mention", TextLinkStyles(style)) { ctx.onMention(p.pubkey) }) { append("@" + p.name) }
                }
            }
            is Inline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { add(n.children, ctx, inLink) }
            is Inline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { add(n.children, ctx, inLink) }
            is Inline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { add(n.children, ctx, inLink) }
            is Inline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = c.surface2)) { append(NoKeys.code(n.text)) }
            is Inline.Link -> {
                val bare = (n.children.singleOrNull() as? Inline.Text)?.text == n.href
                val ref = if (bare) References.target(n.href, ctx.world?.ctx?.domain.orEmpty()) else null
                val w = ctx.world
                if (ref != null && w != null) {
                    appendRef(w.refSeen(ref), ctx)
                } else if (isSafeLink(n.href)) {
                    // UI-98: a bare address shows short (no scheme, no www., cut at the end); its own words stay as written
                    withLink(LinkAnnotation.Clickable("link", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { ctx.onLink(n.href) }) {
                        if (bare) append(sh.belfry.core.model.Links.short(n.href)) else add(n.children, ctx, inLink = true)
                    }
                } else {
                    add(n.children, ctx)
                }
            }
            is Inline.Mention -> {
                val hex = Bech32.npubToHex(n.npub)
                val name = hex?.let { ctx.world?.realName(it) }.orEmpty().ifEmpty { if (hex != null) World.SOMEBODY else "…" }
                val mine = hex != null && hex == ctx.world?.me
                val style = SpanStyle(fontWeight = FontWeight.Medium, background = if (mine) c.orange.copy(alpha = 0.22f) else c.surface2)
                if (hex != null) {
                    withLink(LinkAnnotation.Clickable("mention", TextLinkStyles(style)) { ctx.onMention(hex) }) { append("@$name") }
                } else {
                    withStyle(style) { append("@$name") }
                }
            }
            is Inline.Topic -> {
                val style = SpanStyle(fontWeight = FontWeight.Medium, color = c.orange)
                val onTopic = ctx.onTopic
                if (onTopic != null) {
                    withLink(LinkAnnotation.Clickable("topic", TextLinkStyles(style)) { onTopic(Topics.norm(n.name)) }) { append("#${n.name}") }
                } else addTag(n.name, ctx) { withStyle(style) { append("#${n.name}") } }
            }
            is Inline.ChannelRef -> {
                val g = ctx.world?.channelOfRef(n.naddr)
                val ref = References.target("nostr:" + n.naddr, "")
                val w = ctx.world
                if (ref != null && w != null && (ref !is RefTarget.Group || g == null || !w.canOpenRef(g))) {
                    appendRef(w.refSeen(ref), ctx)
                } else if (g != null) {
                    val style = SpanStyle(fontWeight = FontWeight.Medium, background = c.surface2)
                    withLink(LinkAnnotation.Clickable("channel", TextLinkStyles(style)) { ctx.onChannel(g.id) }) { append(g.icon + ctx.shown(g.name)) }
                } else {
                    withStyle(SpanStyle(color = c.muted)) { append(if (ChannelRefs.groupOf(n.naddr) != null) "#channel" else "Nostr address") }
                }
            }
            is Inline.Nsite -> {
                val domain = ctx.world?.ctx?.domain.orEmpty()
                if (domain.isEmpty()) append(NoKeys.address(n.source)) else {
                    val href = "https://preview.$domain/p/${n.npub}" + (n.name?.let { "@$it" } ?: "")
                    withLink(LinkAnnotation.Clickable("nsite", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { ctx.onLink(href) }) { append(NoKeys.address(n.source)) }
                }
            }
        }
    }
}
