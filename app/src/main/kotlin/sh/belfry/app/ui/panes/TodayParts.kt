package sh.belfry.app.ui.panes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.face
import sh.belfry.app.ui.chat.firstName
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.Avatar
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.Keep
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.rememberFormDraft
import sh.belfry.app.ui.kit.shownLine
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.places.TodoPlacePicker
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Actions
import sh.belfry.core.model.FormDrafts
import sh.belfry.core.model.Latest
import sh.belfry.core.model.LatestAct
import sh.belfry.core.model.LatestRow
import sh.belfry.core.model.PersonalTodos
import sh.belfry.core.model.Profiles
import sh.belfry.core.model.TodoLimit
import sh.belfry.core.model.isLocked
import sh.belfry.core.model.townChannels

/**
 * The newest rows of the communities shown, across them. Worked out off the main thread (it looks at the whole log); while a newer
 * one is being worked out the last stays.
 */
@Composable
internal fun rememberLatest(from: List<OpenAccount>): List<Pair<OpenAccount, LatestRow>> {
    val rows = remember { mutableStateMapOf<String, List<LatestRow>>() }
    for (a in from) key(a.id) {
        LaunchedEffect(a.world) { rows[a.id] = withContext(Dispatchers.Default) { Latest.rows(Latest.of(a.world)) } }
    }
    return from.flatMap { a -> rows[a.id].orEmpty().map { a to it } }.sortedByDescending { it.second.first.at }.take(Latest.ROWS)
}

/** Who did what, over where and when. What was written isn't said: the row is the way there. */
@Composable
internal fun LatestActRow(r: LatestRow) {
    val c = Belfry.colors
    val w = LocalWorld.current
    val nav = LocalNav.current
    val now = LocalSession.current.now()
    val a = r.first
    val to = a.to?.takeIf { it != Actions.EVERYBODY }?.let { if (it == w.me) "you" else w.firstName(it) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) {
            when (val o = r.opens) {
                is LatestAct.Opens.Message -> nav.openChannel(o.group, o.id)
                is LatestAct.Opens.Thread -> nav.go(Routes.thread(o.group, o.root))
                is LatestAct.Opens.Todo -> nav.go(Routes.todo(o.group, o.id))
                is LatestAct.Opens.Event -> nav.go(Routes.event(o.coord))
                is LatestAct.Opens.Place -> nav.openChannel(o.group)
            }
        }.padding(horizontal = 16.dp, vertical = 9.dp).testTag("latest-row"),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(w.face(a.who), size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val words = Latest.words(r, to).let { if (a.who == w.me) it.replaceFirst("is going", "are going") else it }
            val name = shownLine(w.firstName(a.who))
            Text(
                (if (a.who == w.me) "You" else name) + " " + words,
                fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // where, and of several communities in which, on one line
            val of = LocalRowCommunity.current?.community
            Text(shownLine(listOfNotNull(Latest.place(r, Profiles.where(w, a.group)), of).joinToString(" · ")), fontSize = 14.sp, lineHeight = 18.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = if (of != null) Modifier.testTag("row-community") else Modifier)
        }
        Spacer(Modifier.width(8.dp))
        Text(if (w.dayOf(a.at) == w.dayOf(now)) ChatFormat.time(w, a.at) else ChatFormat.day(w, a.at, now), fontSize = 13.sp, color = c.muted)
    }
}
