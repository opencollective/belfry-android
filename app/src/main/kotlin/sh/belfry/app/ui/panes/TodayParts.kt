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
        }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("latest-row"),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(w.face(a.who), size = 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val words = Latest.words(r, to).let { if (a.who == w.me) it.replaceFirst("is going", "are going") else it }
            val name = shownLine(w.firstName(a.who))
            Text(
                buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(name) }; append(" $words") },
                fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(shownLine(Latest.place(r, Profiles.where(w, a.group))), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            RowCommunity()
        }
        Spacer(Modifier.width(8.dp))
        Text(if (w.dayOf(a.at) == w.dayOf(now)) ChatFormat.time(w, a.at) else ChatFormat.day(w, a.at, now), fontSize = 13.sp, color = c.muted)
    }
}

/**
 * The first of the to-dos is always the next one to write (UI-111): a tap and it is typed right there; Enter adds it and the next
 * one can follow. Where it goes stands under it before anything is sent (UI-117): Just me until something else is picked.
 */
@Composable
internal fun NewTodoRow(members: List<OpenAccount>, last: String?, onUsed: (String) -> Unit) {
    val c = Belfry.colors
    val home = members.firstOrNull() ?: return
    var writing by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var who by rememberSaveable { mutableStateOf<String?>(null) }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var tapped by remember { mutableStateOf(false) } // a draft that came back doesn't open the keyboard
    var failed by remember { mutableStateOf(false) }
    val a = members.firstOrNull { it.id == who } ?: members.firstOrNull { it.id == last } ?: home
    val places = a.world.townChannels().filter { !a.world.isLocked(it.id) }
    val g = places.firstOrNull { it.id == place }
    val busy = rememberBusy()
    val focus = remember { FocusRequester() }
    val add: suspend () -> Unit = {
        val said = title.trim()
        if (TodoLimit.fits(said)) {
            failed = false
            if (g == null) a.session.addPersonalTodo(said) else a.session.send(Actions.addTask(g.id, said, null))
            onUsed(a.id)
            title = ""
        }
    }
    InAccount(home) {
        val draft = rememberFormDraft(FormDrafts.todo("today")) { kept -> if (title.isEmpty()) kept["title"]?.takeIf { it.isNotEmpty() }?.let { title = it; writing = true } }
        draft.Keep("title" to title)
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().then(if (writing) Modifier else Modifier.clickable(role = Role.Button) { tapped = true; writing = true }.testTag("today-new-todo"))
                .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // in one column with the circles under it, level with the first line
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = null, tint = c.muted, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (title.isEmpty()) Text("A new to-do", fontSize = 16.sp, color = c.muted)
                if (writing) {
                    BasicTextField(
                        title, { title = it.replace('\n', ' '); failed = false }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "A new to-do" }.testTag("today-todo-field"),
                        textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = c.text), cursorBrush = SolidColor(c.text), maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (title.isBlank()) writing = false
                            else busy.run({ failed = true }) { add() }
                        }),
                    )
                    LaunchedEffect(tapped) { if (tapped) { focus.requestFocus(); tapped = false } }
                }
            }
        }
        if (writing) {
            Row(Modifier.fillMaxWidth().padding(start = 54.dp, end = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val where = (g?.let { Profiles.where(a.world, it.id) } ?: PersonalTodos.JUST_ME) + if (members.size > 1) " · ${a.community}" else ""
                Row(
                    Modifier.weight(1f).heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Choose where it goes") { choosing = true }.testTag("today-todo-where"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(shownLine(where), fontSize = 14.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(8.dp))
                BusyButton("Add", onClick = add, modifier = Modifier.testTag("today-todo-add"), enabled = TodoLimit.fits(title), small = true, busy = busy, onError = { failed = true })
            }
            val under = if (failed) "Not added. Try again." else TodoLimit.error(title) ?: TodoLimit.counter(title)
            if (under != null) Text(under, fontSize = 13.sp, color = if (failed || !TodoLimit.fits(title)) c.danger else c.muted, modifier = Modifier.padding(start = 54.dp, end = 16.dp, bottom = 8.dp).testTag("today-todo-under"))
        }
    }
    if (choosing) BelfrySheet(onDismiss = { choosing = false }, title = "Where it goes", modifier = Modifier.testTag("today-todo-sheet")) {
        if (members.size > 1) {
            ActionGroup {
                for (m in members) ActionRow(
                    m.community, onClick = { if (m.id != a.id) { who = m.id; place = null } }, sub = if (m.id == a.id) "Chosen" else null,
                    leading = { CommunityMark(m, 24.dp) }, modifier = Modifier.testTag("todo-in-" + m.id),
                )
            }
            Spacer(Modifier.size(12.dp))
        }
        InAccount(a) { TodoPlacePicker(g?.id, places) { who = a.id; place = it; choosing = false } }
        Spacer(Modifier.size(8.dp))
    }
}
