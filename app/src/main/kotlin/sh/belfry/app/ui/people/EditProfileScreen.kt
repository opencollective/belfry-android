package sh.belfry.app.ui.people

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.Photos
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.Place
import sh.belfry.core.model.Share
import java.io.ByteArrayOutputStream

/** A profile picture from the system photo picker: at most 512 px, JPEG, read off the main thread. */
internal object AvatarPhoto {
    const val MAX_SIDE = 512

    suspend fun load(context: Context, uri: Uri, maxSide: Int = MAX_SIDE): ByteArray? =
        Photos.loadJpeg(context, uri, maxSide)

    /**
     * The picture at URL for another community, never the same file twice: one file in two communities would tell anybody who compares
     * them that this is one person (UI-125, PRIV-56). So its size, its quality and a few of its dots differ, too little to be seen.
     */
    suspend fun anew(context: Context, url: String): ByteArray? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val got = context.imageLoader.execute(coil.request.ImageRequest.Builder(context).data(url).size(MAX_SIDE).allowHardware(false).build()).drawable
        val b = (got as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@withContext null
        val any = java.security.SecureRandom()
        val k = minOf(1f - any.nextInt(20) / 1000f, (MAX_SIDE - any.nextInt(12)).toFloat() / maxOf(b.width, b.height))
        val out = android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true).copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        repeat(400) { val x = any.nextInt(out.width); val y = any.nextInt(out.height); out.setPixel(x, y, out.getPixel(x, y) xor (2 shl (8 * any.nextInt(3)))) }
        ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82 + any.nextInt(6), it) }.toByteArray()
    }
}

/**
 * Edit your profile: picture, name, username (your address here), about, tags (suggested from
 * every member's tags) and where you are (a listed city, one you add, the country only, or
 * nothing). Never the device's location.
 */
@Composable
fun EditProfileScreen(onClose: () -> Unit, copy: Boolean = false) {
    val c = Belfry.colors
    val world = LocalWorld.current
    val session = LocalSession.current
    val context = LocalContext.current
    val me = world.me
    val domain = session.community.shownDomain
    val p0 = world.profiles[me]
    val x0 = world.extras[me]
    val nip05 = p0?.nip05 ?: ""
    val own = session.community.isOwnAddress(nip05)
    val user0 = if (own) nip05.substringBeforeLast('@').lowercase() else ""

    var name by remember { mutableStateOf(p0?.name ?: "") }
    var user by remember { mutableStateOf(user0) }
    var about by remember { mutableStateOf(world.aboutOf(me)) }
    val tags = remember { mutableStateListOf<String>().apply { addAll(x0?.tags ?: emptyList()) } }
    var share by remember { mutableStateOf(x0?.share ?: Share.CITY) }
    var place by remember { mutableStateOf<Place?>(x0?.place) }
    var error by remember { mutableStateOf<String?>(null) }
    var picError by remember { mutableStateOf<String?>(null) }
    val picBusy = rememberBusy()

    // my profile may arrive while this is open (a new phone): it fills in what nobody touched
    var filled by remember { mutableStateOf(ProfileShown(name, user0, about, tags.toList(), share, place)) }
    val now = ProfileShown(p0?.name ?: "", user0, world.aboutOf(me), x0?.tags ?: emptyList(), x0?.share ?: Share.CITY, x0?.place)
    LaunchedEffect(now) {
        if (name == filled.name) name = now.name
        if (user == filled.user) user = now.user
        if (about == filled.about) about = now.about
        if (tags.toList() == filled.tags) { tags.clear(); tags.addAll(now.tags) }
        if (share == filled.share && place == filled.place) { share = now.share; place = now.place }
        filled = now
    }

    // my home base's profile can be filled in here, where mine was never edited; it is saved by Save, never by itself (UI-125)
    val open = sh.belfry.app.ui.panes.rememberOpenAccounts()
    val from = open.firstOrNull { it.id == session.accountId }?.let { sh.belfry.app.ui.panes.copyFrom(it, open) }
    var copiedPicture by remember { mutableStateOf<ByteArray?>(null) }
    var copied by remember { mutableStateOf(false) }
    val copyNow: suspend () -> Unit = {
        picError = null
        if (from != null) {
            val w = from.world
            name = w.profiles[w.me]?.name ?: ""
            about = w.aboutOf(w.me)
            val url = w.profiles[w.me]?.picture
            if (!url.isNullOrEmpty()) copiedPicture = AvatarPhoto.anew(context, url) ?: throw ActionException("photo", "The picture couldn’t be read just now. Try again.")
            copied = true
        }
    }
    val copyBusy = rememberBusy()
    LaunchedEffect(Unit) { if (copy) copyBusy.run(onError = { picError = it.shown("The picture couldn’t be read just now. Try again.") }) { copyNow() } }

    BackHandler { onClose() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            picError = null
            picBusy.run(onError = { picError = it.shown("The picture was not saved. Try again.") }) {
                val bytes = AvatarPhoto.load(context, uri) ?: throw ActionException("photo", "This picture could not be read.")
                session.setAvatar(bytes)
            }
        }
    }

    Page("Edit profile", onBack = onClose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val shown = copiedPicture?.let { b -> remember(b) { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } }
            if (shown != null) androidx.compose.foundation.Image(shown, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape))
            else Avatar(world.face(me), size = 56.dp)
            Spacer(Modifier.width(12.dp))
            BusyButton(
                if (picBusy.busy) "Uploading…" else "Change picture",
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                kind = ButtonKind.Ghost, small = true, busy = picBusy,
            )
        }
        ErrorLine(picError)
        if (from != null && !copied) BusyButton(
            if (copyBusy.busy) "Copying…" else sh.belfry.app.ui.panes.MeText.copy(from.community), onClick = copyNow, kind = ButtonKind.Ghost, small = true, busy = copyBusy,
            onError = { picError = it.shown("The picture couldn’t be read just now. Try again.") }, modifier = Modifier.padding(top = 8.dp).testTag("edit-copy"),
        )
        if (open.size > 1) Hint("Changes in ${session.community.name} only.", Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(14.dp))
        BelfryTextField(
            name, { name = it.take(100) }, label = "Name",
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.testTag("edit-name"),
        )
        if (own) {
            Spacer(Modifier.height(14.dp))
            BelfryTextField(
                user, { v -> user = v.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }.take(30) },
                label = "Username · your address here",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                trailing = { Text("@$domain", fontSize = 15.sp, color = c.muted, maxLines = 1) },
            )
            UsernameRefused()
        }
        Spacer(Modifier.height(14.dp))
        BelfryTextField(
            about, { about = it.take(2000) }, label = "About you · Markdown works", singleLine = false, minLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Spacer(Modifier.height(14.dp))
        TagsField(tags)
        Spacer(Modifier.height(4.dp))
        PlaceField(share, { share = it }, place, { place = it })
        ErrorLine(error)
        Spacer(Modifier.height(18.dp))
        BusyButton(
            "Save",
            onClick = {
                error = null
                try {
                    // UI-73: everything is saved at once; a new username is claimed on its own from the outbox and goes
                    // into the profile when the belfry takes it (a refusal shows here next time)
                    copiedPicture?.let { session.setAvatar(it); copiedPicture = null }
                    val wanted = user.trim().lowercase()
                    if (own && wanted.isNotEmpty() && wanted != user0) session.claimUsername(wanted)
                    if (name.trim() != (p0?.name ?: "") || about.trim() != world.aboutOf(me)) {
                        session.saveProfile(name.trim(), about.trim())
                    }
                    session.saveExtras(tags.toList(), share, place)
                    onClose()
                } catch (e: ActionException) {
                    error = e.shown()
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("edit-save"),
        )
    }
}

/** What the form was filled in with. */
private data class ProfileShown(val name: String, val user: String, val about: String, val tags: List<String>, val share: Share, val place: Place?)

/** A username claim the belfry refused (UI-73), in its fixed words; nothing while it waits or once it is taken. */
@Composable
internal fun UsernameRefused() {
    val world = LocalWorld.current
    val item = world.outboxItems.firstOrNull { it.callKey == "username" && it.status == sh.belfry.core.outbox.OutboxStatus.FAILED } ?: return
    val asked = sh.belfry.core.nostr.parseJsonOrNull(item.body ?: "").let { (it as? kotlinx.serialization.json.JsonObject)?.get("username") as? kotlinx.serialization.json.JsonPrimitive }?.content ?: ""
    ErrorLine("“$asked” was not saved: " + sh.belfry.core.net.BelfryApi.usernameWords(sh.belfry.core.outbox.Outbox.refusalCode(item.error)).replaceFirstChar { it.lowercase() })
}
