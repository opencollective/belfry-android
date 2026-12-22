package sh.belfry.app.ui.info

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.ImageViewer
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.ViewerImage
import sh.belfry.app.ui.kit.*
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.signin.openInBrowser
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Actions
import sh.belfry.core.model.DropLink
import sh.belfry.core.model.Media
import sh.belfry.core.model.isLocked

/** CH-122: what a channel's Files page shows. */
enum class FilesChip(val label: String) { ALL("All"), IMAGES("Images"), FILES("Files") }

/**
 * The Files page of a channel (CH-122, server channels.md at 70a3176c): chips All · Images · Files; the pictures a grid of
 * equal squares cropped to fill, edge to edge with a hairline gap, newest first; one opens large and a swipe goes through
 * them. "New drop box link" and the live links are in the ⋯ top right, never a row of the list.
 */
@Composable
fun FilesScreen(id: String) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("files")) {
        TopBar("Files", subtitle = channelLabel(world.group(id), id), navigation = { BackButton { nav.back() } }, actions = { FilesMenu(id) })
        Hairline()
        FilesTab(id, Modifier.weight(1f).fillMaxWidth().navigationBarsPadding())
    }
}

/** The ⋯ of the Files page: a new drop box link, and the live ones. */
@Composable
fun FilesMenu(groupId: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    var open by remember { mutableStateOf(false) }
    var links by remember { mutableStateOf(false) }
    val live = remember(world, groupId) { world.dropLinks(groupId, session.now()) }
    if (world.isLocked(groupId) || world.amGuest) return
    Box {
        IconAction(BelfryIcons.More, "More", { open = true }, modifier = Modifier.testTag("files-more"))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("New drop box link") }, leadingIcon = { Icon(BelfryIcons.Upload, contentDescription = null) },
                onClick = { open = false; nav.go(Routes.drop(groupId)) }, modifier = Modifier.testTag("files-drop-new"),
            )
            if (live.isNotEmpty()) DropdownMenuItem(
                text = { Text("Drop box links (${live.size})") }, leadingIcon = { Icon(BelfryIcons.Link, contentDescription = null) },
                onClick = { open = false; links = true }, modifier = Modifier.testTag("files-drop-links"),
            )
        }
    }
    if (links) BelfrySheet({ links = false }, title = "Drop box links") { DropLinks(groupId) }
}

/**
 * The pictures and files posted in the channel, newest first, under the chips All · Images · Files. SCROLL false: inside a
 * page that scrolls already (the channel's info tab).
 */
@Composable
fun FilesTab(groupId: String, modifier: Modifier = Modifier, start: FilesChip = FilesChip.ALL, scroll: Boolean = true) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val context = LocalContext.current
    val media = remember(world, groupId) { world.files(groupId) }
    val photos = media.filter { it.isImage }
    val files = media.filter { !it.isImage }
    var chip by rememberSaveable(groupId) { mutableStateOf(start) }
    var viewer by remember { mutableStateOf<ViewerImage?>(null) }
    val showPhotos = chip != FilesChip.FILES
    val showFiles = chip != FilesChip.IMAGES
    val pad = if (scroll) 16.dp else 0.dp

    Column(if (scroll) modifier.verticalScroll(rememberScrollState()) else modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in FilesChip.entries) {
                FilterChip(
                    selected = chip == f, onClick = { chip = f }, label = { Text(f.label, fontSize = 15.sp) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accent, selectedLabelColor = c.onAccent, labelColor = c.text),
                    modifier = Modifier.testTag("files-chip-" + f.name.lowercase()),
                )
            }
        }
        val count = (if (showPhotos) photos.size else 0) + (if (showFiles) files.size else 0)
        if (count == 0) {
            EmptyState(
                when (chip) { FilesChip.IMAGES -> "No pictures yet"; FilesChip.FILES -> "No files yet"; else -> "No pictures or files yet" },
                text = "What is posted in this channel shows up here.", icon = BelfryIcons.Image,
            )
        }
        if (showPhotos && photos.isNotEmpty()) {
            // equal squares edge to edge, a hairline between them; the viewer swipes through all of them
            val urls = photos.map { it.url }
            Column(Modifier.fillMaxWidth().testTag("files-grid"), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                photos.chunked(3).forEachIndexed { r, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        row.forEachIndexed { i, m ->
                            Thumb(m, Modifier.weight(1f)) { one -> viewer = ViewerImage(one.url, one.bitmap, one.name, urls, r * 3 + i, one.original) }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (showFiles && files.isNotEmpty()) {
            Column(Modifier.padding(horizontal = pad, vertical = 16.dp)) {
                ActionGroup {
                    files.forEach { m ->
                        ActionRow(
                            m.name ?: "File", { if (isSafeLink(m.url)) openInBrowser(context, m.url) },
                            icon = BelfryIcons.Link, sub = m.mime, chevron = true, enabled = isSafeLink(m.url),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    viewer?.let { ImageViewer(it) { viewer = null } }
}

/** A square thumbnail: the picture when it can be loaded, else a neutral box (offline, tests). */
@Composable
private fun Thumb(m: Media, modifier: Modifier, onOpen: (ViewerImage) -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val network = LocalNetworkImages.current
    val local = rememberLocal(session, m.url)
    Box(
        modifier
            .aspectRatio(1f)
            .background(c.surface2)
            .clickable(onClickLabel = "Open the picture") { onOpen(ViewerImage(m.url, local, m.name, original = if (local != null) ({ session.localBlob(m.url) }) else null)) }
            .testTag("files-thumb"),
        contentAlignment = Alignment.Center,
    ) {
        if (local != null) {
            Image(local, contentDescription = m.name ?: "Photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (network && m.url.startsWith("https://")) {
            AsyncImage(model = m.url, contentDescription = m.name ?: "Photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(BelfryIcons.Image, contentDescription = m.name ?: "Photo", tint = c.faint, modifier = Modifier.size(28.dp))
        }
    }
}

/** A picture the demo keeps on the device (`https://blob.local/…`), decoded off the main thread. */
@Composable
private fun rememberLocal(session: Session, url: String): ImageBitmap? {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url.startsWith(Session.LOCAL_BLOB)) {
            bitmap = withContext(Dispatchers.Default) { session.localBlob(url)?.let { Photos.decodeBytes(it) } }
        }
    }
    return bitmap
}

/** The channel's live drop box links (tap one to share it; its author can end it). */
@Composable
fun DropLinks(groupId: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val links = remember(world, groupId) { world.dropLinks(groupId, session.now()) }
    var sharing by remember { mutableStateOf<String?>(null) }
    var ending by remember { mutableStateOf<DropLink?>(null) }

    val shared = links.firstOrNull { it.token == sharing }
    if (shared != null) {
        DropShare(shared, onEnd = if (shared.author == world.me) ({ ending = shared }) else null)
    } else if (links.isEmpty()) {
        Hint("No drop box link is open.")
    } else {
        Hint("A link or QR code anyone can use to upload here", Modifier.padding(bottom = 8.dp))
        ActionGroup {
            links.forEach { l ->
                ActionRow(
                    "Until " + untilLabel(l.expires, world.ctx.zone), { sharing = l.token }, icon = BelfryIcons.Link, chevron = true,
                    sub = (if (l.login) "Signed-in members only" else "Anyone with the link") + (if (world.isPending(l.ev.id)) " · sending…" else ""),
                )
            }
        }
    }
    ending?.let { l ->
        ConfirmSheet(
            "End this drop link?", "End link",
            onConfirm = { session.send(Actions.endDropLink(l)); ending = null; sharing = null },
            onDismiss = { ending = null },
            message = "It stops working at once.",
        )
    }
}

/** A drop link to hand out: QR, address, copy, share; its author can end it. */
@Composable
fun DropShare(l: DropLink, onEnd: (() -> Unit)?) {
    val world = LocalWorld.current
    LinkBox(world.dropUrl(l.token), "Drop box")
    Hint(
        "Works until ${untilLabel(l.expires, world.ctx.zone)} · " + (if (l.login) "signed-in members only" else "anyone with the link") + ".",
        Modifier.padding(top = 12.dp),
    )
    if (onEnd != null) {
        Spacer(Modifier.height(12.dp))
        ActionGroup { ActionRow("End link", onEnd, icon = BelfryIcons.Trash, danger = true, sub = "It stops working at once.") }
    }
}
