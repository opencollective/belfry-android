package sh.belfry.app.ui.kit

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.theme.Belfry

/** One person the picker offers. [enabled] false = shown but not offered (who has it now). */
data class PickPerson(val key: String, val name: String, val face: Face, val sub: String? = null, val enabled: Boolean = true)

/**
 * The people list (canvas one-shape/mail-assign-picker; shared by e-mails and to-dos): a Material
 * bottom sheet with a title, the item's name under it, a search field, then the people in the
 * order given (the caller puts Me first). Tapping one locks the whole list and says [busyWord] on
 * that row until [onPick] has finished, then the sheet closes; back and the scrim dismiss it only
 * while nothing runs. [search] narrows the list (a pure function the caller owns).
 */
@Composable
fun PeoplePickerSheet(
    title: String,
    subtitle: String?,
    searchHint: String,
    people: List<PickPerson>,
    search: (List<PickPerson>, String) -> List<PickPerson>,
    onPick: suspend (String) -> Unit,
    onDismiss: () -> Unit,
    busyWord: String,
    modifier: Modifier = Modifier,
    tag: String = "people-picker",
    failedWord: String? = null,
) {
    val busy = rememberBusy()
    var query by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    BelfrySheet(onDismiss = { if (!busy.busy) onDismiss() }, title = title, modifier = modifier.testTag(tag)) {
        PeoplePickerBody(subtitle, searchHint, people, search, query, { query = it }, picking, busy.busy, busyWord, tag) { key ->
            failed = false
            picking = key
            busy.run(onError = { picking = null; failed = true }) { onPick(key); onDismiss() }
        }
        if (failed && failedWord != null) Text(failedWord, color = Belfry.colors.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(12.dp))
    }
}

/** The sheet's content without the sheet (tests, a tablet column). */
@Composable
fun PeoplePickerBody(
    subtitle: String?,
    searchHint: String,
    people: List<PickPerson>,
    search: (List<PickPerson>, String) -> List<PickPerson>,
    query: String,
    onQuery: (String) -> Unit,
    picking: String?,
    locked: Boolean,
    busyWord: String,
    tag: String,
    onTap: (String) -> Unit,
) {
    val c = Belfry.colors
    if (!subtitle.isNullOrEmpty()) Text(subtitle, fontSize = 14.sp, color = c.muted, maxLines = 2, modifier = Modifier.padding(bottom = 10.dp))
    BelfryTextField(
        query, onQuery, placeholder = searchHint, enabled = !locked,
        leading = { Icon(BelfryIcons.Search, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp)) },
        modifier = Modifier.testTag("$tag-search"),
        autoFocus = true,
    )
    Spacer(Modifier.height(12.dp))
    val shown = search(people, query)
    if (shown.isEmpty()) {
        Text("Nobody by that name", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 12.dp).testTag("$tag-none"))
        return
    }
    ActionGroup {
        for (p in shown) {
            val here = picking == p.key && locked
            ActionRow(
                p.name,
                onClick = if (p.enabled && !locked) ({ onTap(p.key) }) else null,
                sub = if (here) busyWord else p.sub,
                enabled = p.enabled && !locked || here,
                leading = { if (here) Spinner(size = 24.dp) else Avatar(p.face, size = 28.dp) },
                modifier = Modifier.testTag("$tag-" + p.key.take(8)),
            )
        }
    }
}
