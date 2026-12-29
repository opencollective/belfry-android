package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.chat.ChatFormat
import sh.belfry.app.ui.chat.Composer
import sh.belfry.app.ui.chat.FilesPlusSheet
import sh.belfry.app.ui.chat.ImageViewer
import sh.belfry.app.ui.chat.MenuRow
import sh.belfry.app.ui.chat.Posted
import sh.belfry.app.ui.chat.ViewerImage
import sh.belfry.app.ui.chat.ViewerPicture
import sh.belfry.app.ui.chat.rememberComposerState
import sh.belfry.app.ui.expenses.ExpenseSettingRows
import sh.belfry.app.ui.expenses.convWrites
import sh.belfry.app.ui.expenses.expensePlace
import sh.belfry.app.ui.kit.BackButton
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.MoreIcons
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.rememberNow
import sh.belfry.app.ui.nav.LocalDms
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.dm.Dm
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.engine.setExpenses
import sh.belfry.core.model.ConvTodoText
import sh.belfry.core.model.ConvTodos
import sh.belfry.core.model.ExpensePlace
import sh.belfry.core.model.ExpenseWords
import sh.belfry.core.model.TextLimit
import sh.belfry.core.model.World
import sh.belfry.core.model.expenseWho

/* The menu under a private conversation's bar and the screens behind it (docs/panes.md "A conversation with somebody"). */

object ConvPlaceKey { const val TODOS = "todos"; const val PHOTOS = "photos"; const val FILES = "files"; const val SETTINGS = "settings" }

internal fun DmSnapshot.pictures(conv: String): List<Dm> = thread(conv).filter { it.file?.isPicture == true }.sortedByDescending { it.at }
/** Voice messages aren't files. */
internal fun DmSnapshot.documents(conv: String): List<Dm> = thread(conv).filter { d -> d.file?.let { !it.isPicture && !it.isAudio } == true }.sortedByDescending { it.at }

/** Expenses can be turned on or off here: a conversation with other people this device writes in, where the belfry has them or they are on. */
@Composable
private fun offersExpenses(conv: String): Boolean {
    val p = expensePlace(conv)
    return convWrites(conv) && !LocalWorld.current.amGuest && p?.maySet(LocalSession.current.community.expenses) == true
}

/** [who]: the first row, who can read it (null: not said here); [onWho] opens it. */
@Composable
internal fun ConvMenu(conv: String, who: String?, single: Boolean, onWho: () -> Unit) {
    val world = LocalWorld.current
    val dms = LocalDms.current
    val nav = LocalNav.current
    val people = ConvTodos.people(conv, world.me)
    fun count(n: Int) = if (n > 0) "$n" else null
    val place: (String) -> Unit = { nav.go(Routes.convPlace(conv, it)) }
    Column(Modifier.fillMaxWidth().background(Belfry.colors.bg).verticalScroll(rememberScrollState()).testTag("conv-menu")) {
        if (who != null) MenuRow(if (single) BelfryIcons.BelfryLock else if (who == WHO) BelfryIcons.Users else BelfryIcons.DoubleLock, who, tag = "cm-who", onClick = onWho)
        if (people != null) {
            MenuRow(MoreIcons.Todo, "To-dos", count(dms.convTodos[conv].orEmpty().count { !it.done }), "cm-todos") { place(ConvPlaceKey.TODOS) }
            expensePlace(conv)?.takeIf { it.any }?.let { p -> MenuRow(MoreIcons.receipt(p.unit), "Expenses", count(p.counted.size), "cm-expenses") { nav.go(Routes.expenses(conv)) } }
        }
        val photos = dms.pictures(conv).size
        if (photos > 0) MenuRow(BelfryIcons.Image, "Photos", "$photos", "cm-photos") { place(ConvPlaceKey.PHOTOS) }
        val files = dms.documents(conv).size
        if (files > 0) MenuRow(MoreIcons.File, "Files", "$files", "cm-files") { place(ConvPlaceKey.FILES) }
        val one = people?.filter { it != world.me }?.singleOrNull()
        if (one != null) MenuRow(BelfryIcons.User, world.expenseWho(one) + "’s profile", tag = "cm-profile") { nav.go(Routes.profile(one)) }
        if (people != null && offersExpenses(conv)) MenuRow(BelfryIcons.Settings, "Settings", tag = "cm-settings") { place(ConvPlaceKey.SETTINGS) }
    }
}

/** The menu's first row of a conversation: [reads] says if the belfry reads it too; [people] with me. */
internal const val WHO = "Who can read this"
internal fun World.convReadBy(people: List<String>, reads: sh.belfry.core.model.Reads): String {
    val others = people.filter { it != me }
    return when (reads) {
        sh.belfry.core.model.Reads.Unknown -> WHO
        is sh.belfry.core.model.Reads.Belfry -> "Your belfry can read this"
        else -> if (others.isEmpty()) "Only you can read this" else if (others.size == 1) "Only ${expenseWho(others[0])} and you can read this" else "Only the ${others.size + 1} people here can read this"
    }
}

@Composable
internal fun convTitle(conv: String): String {
    val world = LocalWorld.current
    return ConvTodos.people(conv, world.me)?.filter { it != world.me }?.joinToString(", ") { world.displayName(it) } ?: sh.belfry.core.model.Notes.TITLE
}

@Composable
fun ConvPlaceScreen(conv: String, key: String) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().background(Belfry.colors.bg).imePadding().testTag("conv-place-$key")) {
        TopBar(
            when (key) { ConvPlaceKey.PHOTOS -> "Photos"; ConvPlaceKey.FILES -> "Files"; ConvPlaceKey.SETTINGS -> "Settings"; else -> "To-dos" },
            subtitle = convTitle(conv), navigation = { BackButton { nav.back() } },
        )
        when (key) {
            ConvPlaceKey.PHOTOS -> Photos(conv)
            ConvPlaceKey.FILES -> Files(conv)
            ConvPlaceKey.SETTINGS -> Settings(conv)
            else -> Todos(conv, Modifier.weight(1f))
        }
    }
}

/** Its to-dos, the composer at the foot as in a channel's (todo-column/phone-person). */
@Composable
private fun Todos(conv: String, modifier: Modifier) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val now by rememberNow(60_000)
    val people = ConvTodos.people(conv, world.me) ?: return
    val all = LocalDms.current.convTodos[conv].orEmpty()
    val shown = remember(all, now / 60) { ConvTodoText.shown(all, now, world.ctx.zone) }
    val only = remember { mutableStateOf<String?>(ConvTodoText.FIRST_PICK) }
    val recent = rememberRecentGiven(everybody = false).filter { it in people }
    ConvTodosColumn(
        shown, people, world.agentsOnly(people), onOpen = { nav.go(Routes.convTodo(conv, it.id)) }, modifier = modifier, onlyState = only, title = false, all = all,
        // CH-112: Me, then the people here it was given to recently, and Other… (the conversation's people)
        swipe = { t ->
            TodoRowSwipe(
                mine = t.assignee == world.me, recent = recent.filter { it != t.assignee },
                onMe = { session.assignConvTodo(conv, t.id, world.me) }, onGive = { pk -> session.assignConvTodo(conv, t.id, pk) }, onOther = { nav.go(Routes.convTodoGive(conv, t.id)) },
            )
        },
    )
    if (!convWrites(conv)) return
    val composer = rememberComposerState("conv-todos:$conv")
    var plus by remember { mutableStateOf(false) }
    val on = only.value?.takeIf { it in people }
    suspend fun add(text: String, files: List<sh.belfry.core.engine.NewAttachment>) { session.addConvTodo(conv, text, on, files = files); composer.clear() }
    Composer(
        composer, placeholder = ConvTodoText.newFor(on, world.me, { world.shortName(it) }, null), onSend = { text, files, _, _ -> add(text, files) },
        modifier = Modifier.navigationBarsPadding().testTag("conv-todos-composer"), onPlus = { plus = true }, limit = TextLimit.TODO,
    )
    if (plus) FilesPlusSheet(composer, onClose = { plus = false }) { text, file, _ ->
        TextLimit.TODO.error(text)?.let { throw sh.belfry.core.engine.ActionException("too_long", it) }
        add(text, listOf(file))
    }
}

/** Every picture of it, newest first, equal squares; opened on this device, never by the belfry. */
@Composable
private fun Photos(conv: String) {
    val session = LocalSession.current
    val list = LocalDms.current.pictures(conv)
    var open by remember { mutableStateOf<Int?>(null) }
    if (list.isEmpty()) { EmptyState("No photos yet", text = "Pictures sent here show up here.", icon = BelfryIcons.Image); return }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        itemsIndexed(list, key = { _, d -> d.rid }) { i, d -> PictureCell(d, 360, Modifier.aspectRatio(1f), crop = true, onOpen = { open = i }) {} }
    }
    open?.let { at -> ImageViewer(ViewerImage(list.map { d -> ViewerPicture(null, null, d.file?.name, { session.dmFile(d) }, Posted(d.from, d.at)) }, at)) { open = null } }
}

/** A row each: its name and size, then who sent it and when. */
@Composable
private fun Files(conv: String) {
    val world = LocalWorld.current
    val now by rememberNow()
    val list = LocalDms.current.documents(conv)
    if (list.isEmpty()) { EmptyState("No files yet", text = "Files sent here show up here.", icon = MoreIcons.File); return }
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
        items(list, key = { it.rid }) { d ->
            Column(Modifier.padding(top = 12.dp)) {
                FileRow(d)
                Text(world.expenseWho(d.from) + " · " + ChatFormat.short(world, d.at, now), fontSize = 13.sp, color = Belfry.colors.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Only one thing so far: expenses. A switch there counts at once, for everybody in it (docs/expenses.md §5). */
@Composable
private fun Settings(conv: String) {
    val c = Belfry.colors
    val session = LocalSession.current
    val busy = rememberBusy()
    var error by remember { mutableStateOf<String?>(null) }
    val p = expensePlace(conv)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
        if (p == null || !offersExpenses(conv)) { EmptyState("Nothing to set here"); return@Column }
        ExpenseSettingRows(p, ExpenseWords.settingNow(p.setting), { s -> busy.run({ error = sh.belfry.app.ui.expenses.plain(it) }) { error = null; session.setExpenses(conv, if (s.on) "everyone" else "off", s.unit) } }, enabled = !busy.busy)
        Text(
            if (p.everyone.size == 2) "Either of you can turn it on or off, for both of you. Both of you can add expenses." else "Any of you can turn it on or off, for everyone here. All of you can add expenses.",
            fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp),
        )
        error?.let { Text(it, fontSize = 14.sp, color = c.danger, modifier = Modifier.padding(top = 8.dp)) }
    }
}
