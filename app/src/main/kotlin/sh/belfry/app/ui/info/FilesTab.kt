package sh.belfry.app.ui.info

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import sh.belfry.core.model.needsJoinBar
import sh.belfry.core.model.readOnlyClosed

/** CH-127: what a channel's Files page shows, one or the other. */
enum class FilesChip(val label: String) { IMAGES("Images"), FILES("Files") }

/**
 * The Files page of a channel (CH-122, CH-127): Images or Files; the pictures a grid of equal squares cropped to fill, edge to
 * edge with a hairline gap, newest first; one opens in the one viewer. On top, pictures are added, or a drop box link is made
 * (Xavier, 31 Dec 2026: "only makes sense in the Photos view"); the app keeps no list of earlier ones.
 */
@Composable
fun FilesScreen(id: String) {
    val world = LocalWorld.current
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).testTag("files")) {
        TopBar("Files", subtitle = channelLabel(world.group(id), id), navigation = { BackButton { nav.back() } })
        Hairline()
        FilesTab(id, Modifier.weight(1f).fillMaxWidth().navigationBarsPadding())
    }
}

/** "Add photos", and under it as text "or share a link to add photos" (not in a private group: what comes in by it isn't encrypted). */
@Composable
private fun AddPhotos(groupId: String, modifier: Modifier) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val nav = LocalNav.current
    val session = LocalSession.current
    val context = LocalContext.current
    val g = world.group(groupId) ?: return
    // who may write here; a guest who can't make the link still adds pictures
    if (g.archived || world.isLocked(groupId) || world.needsJoinBar(g) || world.readOnlyClosed(g) || session.guest.collectAsState().value?.reading == true) return
    val busy = sh.belfry.app.ui.kit.rememberBusy()
    var error by remember { mutableStateOf<String?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) busy.run({ error = "The photos could not be added. Try again." }) {
            error = null
            // six in a message, as everywhere
            for (few in uris.chunked(6)) {
                val l = few.mapIndexedNotNull { i, u -> sh.belfry.app.ui.chat.Photos.load(context, u, i)?.attachment }
                if (l.size < few.size) error = "A photo could not be read."
                if (l.isNotEmpty()) session.postMessage(groupId, "", l)
            }
        }
    }
    Column(modifier) {
        sh.belfry.app.ui.kit.BusyButton(
            if (busy.busy) "Adding…" else "Add photos", kind = sh.belfry.app.ui.kit.ButtonKind.Ghost, icon = BelfryIcons.Image, busy = busy, modifier = Modifier.testTag("files-add-photos"),
            onClick = { pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
        if (!world.amGuest && !session.privateNow(groupId)) Text(
            "or share a link to add photos", fontSize = 15.sp, color = c.text, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { nav.go(Routes.drop(groupId)) }.padding(vertical = 12.dp).testTag("files-drop-new"),
        )
        error?.let { Text(it, fontSize = 14.sp, color = c.danger) }
    }
}

/**
 * The pictures or the files posted in the channel, newest first, under the chips Images · Files. SCROLL false: inside a
 * page that scrolls already (the channel's info tab).
 */
@Composable
fun FilesTab(groupId: String, modifier: Modifier = Modifier, start: FilesChip = FilesChip.IMAGES, scroll: Boolean = true) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val context = LocalContext.current
    val session = LocalSession.current
    val (photos, others) = remember(world, groupId) { world.postedFiles(groupId).partition { it.media.isImage } }
    val files = others.map { it.media }
    var chip by rememberSaveable(groupId) { mutableStateOf(start) }
    var viewer by remember { mutableStateOf<ViewerImage?>(null) }
    val showPhotos = chip == FilesChip.IMAGES
    val showFiles = chip == FilesChip.FILES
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
        if (showPhotos && scroll) AddPhotos(groupId, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (if (showPhotos) photos.isEmpty() else files.isEmpty()) {
            EmptyState(
                if (showPhotos) "No pictures yet" else "No files yet",
                text = "What is posted in this channel shows up here.", icon = BelfryIcons.Image,
            )
        }
        if (showPhotos && photos.isNotEmpty()) {
            // equal squares edge to edge, a hairline between them; the viewer swipes through all of them
            val all = remember(photos) { photos.map { sh.belfry.app.ui.chat.viewerPicture(it.media, session, sh.belfry.app.ui.chat.Posted(it.who, it.at, Routes.thread(groupId, it.message))) } }
            Column(Modifier.fillMaxWidth().testTag("files-grid"), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                photos.chunked(3).forEachIndexed { r, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        row.forEachIndexed { i, m ->
                            Thumb(m.media, Modifier.weight(1f)) { viewer = ViewerImage(all, r * 3 + i) }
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
private fun Thumb(m: Media, modifier: Modifier, onOpen: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val network = LocalNetworkImages.current
    val local = rememberLocal(session, m.url)
    Box(
        modifier
            .aspectRatio(1f)
            .background(c.surface2)
            .clickable(onClickLabel = "Open the picture", onClick = onOpen)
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
