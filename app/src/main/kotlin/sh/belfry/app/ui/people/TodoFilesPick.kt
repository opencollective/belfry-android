package sh.belfry.app.ui.people

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.NewAttachment
import sh.belfry.core.model.ConvTodoFiles

/** Files picked for a conversation's new to-do or comment (CH-111), before it is sent; [error] says why one was refused. */
class PickedFiles {
    val files: SnapshotStateList<NewAttachment> = mutableStateListOf()
    val error = mutableStateOf<String?>(null)
    val reading = mutableStateOf(false)
    fun clear() { files.clear(); error.value = null }
}

/** The ＋ that picks files (the system's document picker: pictures, documents, videos), at most [ConvTodoFiles.MAX]. */
@Composable
fun AddFilesButton(picked: PickedFiles, enabled: Boolean = true, tag: String = "todo-files-add") {
    val pick = rememberFilesPicker(picked)
    IconButton(onClick = pick, enabled = enabled && !picked.reading.value, modifier = Modifier.testTag(tag)) {
        if (picked.reading.value) sh.belfry.app.ui.kit.Spinner(size = 16.dp)
        else Icon(BelfryIcons.Plus, "Add pictures or files", tint = Belfry.colors.text)
    }
}

/**
 * Add to an open to-do (CH-111, boards todo-column/phone-todo, -todo-no-files): "Add a picture or a file" when it has
 * none, else "Add" at the end of its pictures ([MediaWithAdd]). What is added goes as a comment ("added 3 pictures and a file").
 */
@Composable
fun AddToTodoRow(hasFiles: Boolean, enabled: Boolean = true, tag: String, onAdd: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, c.line, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onAdd).heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(BelfryIcons.Plus, null, tint = c.text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (hasFiles) "Add" else "Add a picture or a file", fontSize = 14.sp, color = c.text)
    }
}

/** A to-do's files with "Add" at the end of its pictures (before the other files), as boards phone-todo and todo-file-menu. */
@Composable
fun MediaWithAdd(media: List<sh.belfry.core.model.Media>, chat: sh.belfry.app.ui.chat.ChatState, tag: String, onAdd: () -> Unit) {
    val (pictures, others) = media.partition { it.isImage }
    if (pictures.isNotEmpty()) sh.belfry.app.ui.chat.MediaList(pictures, chat)
    AddToTodoRow(true, tag = tag, onAdd = onAdd)
    if (others.isNotEmpty()) sh.belfry.app.ui.chat.MediaList(others, chat)
}

/** The system's document picker into [picked]; call the result to open it. */
@Composable
fun rememberFilesPicker(picked: PickedFiles): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        picked.reading.value = true
        scope.launch {
            try {
                for (u in uris) {
                    if (picked.files.size >= ConvTodoFiles.MAX) { picked.error.value = "At most ${ConvTodoFiles.MAX} files at a time."; break }
                    val f = try { sh.belfry.app.ui.kit.readPickedFile(context, u, sh.belfry.core.dm.DmFiles.MAX) } catch (e: Exception) { null }
                    if (f == null) picked.error.value = sh.belfry.core.dm.DmFiles.tooLarge(false)
                    else picked.files.add(NewAttachment(f.name, f.mime, f.bytes))
                }
            } finally { picked.reading.value = false }
        }
    }
    return { if (!picked.reading.value) pick.launch(arrayOf("*/*")) }
}

/** The picked files, one line each with × to take it out. */
@Composable
fun PickedFilesList(picked: PickedFiles, enabled: Boolean = true) {
    val c = Belfry.colors
    if (picked.files.isEmpty() && picked.error.value == null) return
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("todo-files-picked")) {
        for ((i, f) in picked.files.withIndex()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(sh.belfry.core.model.TodoFiles.tile(sh.belfry.core.model.Media("", f.mime, f.name)), fontSize = 11.sp, color = c.muted)
            Text(f.name, fontSize = 14.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = { picked.files.removeAt(i) }, enabled = enabled) { Icon(BelfryIcons.Close, "Take out " + f.name, tint = c.muted, modifier = Modifier.size(16.dp)) }
        }
        picked.error.value?.let { Text(it, fontSize = 13.sp, color = c.danger) }
    }
}
