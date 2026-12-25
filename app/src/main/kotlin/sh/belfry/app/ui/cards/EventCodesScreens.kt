package sh.belfry.app.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.BusyRow
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.CopyIconButton
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.Segmented
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.rememberFormDraft
import sh.belfry.app.ui.kit.Keep
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.ActionException
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.CodeDraft
import sh.belfry.core.model.EventCode
import sh.belfry.core.model.EventCodeUse
import sh.belfry.core.model.EventRole
import sh.belfry.core.model.FormDrafts
import sh.belfry.core.model.HostCodes
import sh.belfry.core.model.World
import sh.belfry.core.model.eventByKey
import sh.belfry.core.model.eventPeopleList
import sh.belfry.core.model.eventRole
import sh.belfry.core.model.tickets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

// Discount codes, the hosts' side (EV-73; docs/sales.md §18.3; Events canvas events/codes-menu, -empty, -list, -new,
// -new-saving, -detail, -paused, -delete, approved 16 Dec). Event ⋯ › Discount codes (hosts only) → the list; ＋ → New code
// (a screen); a row → the code (numbers, who used it, Pause / Resume, Delete). Words and checks: core `HostCodes`.

/** Only the event's own hosts (its creator and co-hosts by role) make and see codes: never a belfry steward as such (§18.1). */
fun World.makesCodes(e: CalEvent): Boolean = !e.remote && !e.meeting && eventRole(e, me).let { it == EventRole.HOST || it == EventRole.COHOST }

private val ACTIVE = androidx.compose.ui.graphics.Color(0xFF16A34A)
private val PAUSED = androidx.compose.ui.graphics.Color(0xFFD97706)

private fun World.ticketTitles(e: CalEvent): Map<String, String> = tickets(e).associate { it.d to it.title }

/** The event's codes: Active (paused ones too) then Ended. */
@Composable
fun EventCodesScreen(coord: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val e = world.eventByKey(coord)
    if (e == null || !world.makesCodes(e)) {
        CardScreen(HostCodes.TITLE) { EmptyState(if (e == null) sh.belfry.core.engine.RemoteEvent.MISSING else HostCodes.HOST_ERRORS.getValue("not_host"), icon = BelfryIcons.Calendar) }
        return
    }
    val all by session.events.codes.collectAsState()
    val online = LocalStatus.current.online
    var error by remember(e.d) { mutableStateOf<String?>(null) }
    var loaded by remember(e.d) { mutableStateOf(false) }
    LaunchedEffect(e.d, online) { error = session.events.loadCodes(e); loaded = true }
    val list = all[e.d] ?: remember(e.d) { session.events.keptCodes(e) }
    val titles = world.ticketTitles(e)
    val hosts = world.eventPeopleList(e).first.filter { world.eventRole(e, it) != EventRole.STEWARD }.map { world.displayName(it) }
    // one button for a new code (canvas 2026-12-17, UI-78): the last row of Active, or the empty state's own; no ＋ on top
    CardScreen(HostCodes.TITLE, subtitle = e.title) {
        PageColumn(Modifier.testTag("codes-screen")) {
            Muted(HostCodes.hostsLine(hosts))
            when {
                list == null && !loaded -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner(size = 24.dp) }
                list == null -> EmptyState(error ?: HostCodes.FAILED, icon = Icons.Outlined.LocalOffer)
                list.isEmpty() -> EmptyState(HostCodes.NONE_TITLE, text = HostCodes.NONE_TEXT, icon = Icons.Outlined.LocalOffer, modifier = Modifier.testTag("codes-empty"), action = {
                    BusyButton(HostCodes.NEW, onClick = { nav.go(Routes.newCode(e.coord)) }, icon = BelfryIcons.Plus, modifier = Modifier.testTag("codes-empty-new"))
                })
                else -> {
                    val (ended, active) = list.partition { it.ended }
                    SectionTitle("Active · ${active.size}")
                    ActionGroup {
                        active.forEach { CodeRow(e, it, titles) { nav.go(Routes.code(e.coord, it.code)) } }
                        ActionRow(HostCodes.NEW, { nav.go(Routes.newCode(e.coord)) }, icon = BelfryIcons.Plus, modifier = Modifier.testTag("codes-new"))
                    }
                    if (ended.isNotEmpty()) {
                        SectionTitle("Ended · ${ended.size}")
                        ActionGroup { ended.forEach { CodeRow(e, it, titles) { nav.go(Routes.code(e.coord, it.code)) } } }
                    }
                }
            }
        }
    }
}

@Composable
private fun StateChip(c: EventCode) {
    val col = Belfry.colors
    val tint = when { c.ended -> col.muted; c.paused -> PAUSED; else -> ACTIVE }
    Text(c.stateWord, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint,
        modifier = Modifier.clip(CircleShape).background(col.surface2).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** One code: the code and its state, what it takes off and for which tickets, the limit it is nearest with a bar. */
@Composable
private fun CodeRow(e: CalEvent, c: EventCode, titles: Map<String, String>, onClick: () -> Unit) {
    val col = Belfry.colors
    val zone = HostCodes.endZone(e, LocalWorld.current.ctx.zone)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).testTag("code-${c.code}").padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = col.text, maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false))
                StateChip(c)
            }
            Text(HostCodes.offLine(c, titles), fontSize = 14.sp, color = col.muted)
            Text(HostCodes.limits(c, zone), fontSize = 13.sp, color = col.muted)
            val f = c.limitFraction
            if (f != null && !c.ended) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                color = if (f >= 0.8f) PAUSED else col.text, trackColor = col.line)
        }
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = col.faint, modifier = Modifier.padding(start = 8.dp).size(16.dp))
    }
}

// ---- a code (events/codes-detail, -paused, -delete) ------------------------------------------------------------------------

@Composable
fun EventCodeScreen(coord: String, code: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val e = world.eventByKey(coord)
    if (e == null || !world.makesCodes(e)) {
        CardScreen(HostCodes.ONE_TITLE) { EmptyState(if (e == null) sh.belfry.core.engine.RemoteEvent.MISSING else HostCodes.HOST_ERRORS.getValue("not_host"), icon = BelfryIcons.Calendar) }
        return
    }
    val all by session.events.codes.collectAsState()
    val details by session.events.codeDetails.collectAsState()
    val online = LocalStatus.current.online
    var error by remember(code) { mutableStateOf<String?>(null) }
    var loaded by remember(code) { mutableStateOf(false) }
    var asking by remember(code) { mutableStateOf(false) }
    LaunchedEffect(e.d, code, online) { error = session.events.loadCode(e, code); loaded = true }
    val detail = details[e.d + "/" + code]
    val c = detail?.code ?: (all[e.d] ?: session.events.keptCodes(e))?.firstOrNull { it.code == code }
    CardScreen(HostCodes.ONE_TITLE, subtitle = e.title) {
        PageColumn(Modifier.testTag("code-screen")) {
            when {
                c == null && !loaded -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner(size = 24.dp) }
                c == null -> EmptyState(error ?: HostCodes.FAILED, icon = Icons.Outlined.LocalOffer)
                else -> {
                    CodeHead(e, c)
                    CodeNumbers(e, c, session.now())
                    CodeUses(c, detail?.uses, loaded)
                    error?.let { Text(it, color = Belfry.colors.danger, fontSize = 14.sp, modifier = Modifier.testTag("code-error")) }
                    if (c.state != "deleted") {
                        ActionGroup {
                            if (c.paused) BusyRow(HostCodes.RESUME, onClick = {
                                error = try { session.events.pauseCode(e, c, false); null } catch (x: ActionException) { x.message }
                            }, icon = Icons.Outlined.PlayArrow, modifier = Modifier.testTag("code-resume"))
                            else if (!c.ended) BusyRow(HostCodes.PAUSE, onClick = {
                                error = try { session.events.pauseCode(e, c, true); null } catch (x: ActionException) { x.message }
                            }, icon = Icons.Outlined.Pause, modifier = Modifier.testTag("code-pause"))
                            ActionRow(HostCodes.DELETE, onClick = { asking = true }, icon = BelfryIcons.Trash, danger = true, modifier = Modifier.testTag("code-delete"))
                        }
                        if (c.paused) Muted(HostCodes.PAUSED_FOOT)
                    }
                }
            }
        }
    }
    if (asking && c != null) ConfirmSheet(
        title = HostCodes.deleteTitle(c.code), confirmLabel = HostCodes.DELETE, message = HostCodes.deleteLine(c.orders),
        onConfirm = {
            try { session.events.deleteCode(e, c); asking = false; nav.back() } catch (x: ActionException) { error = x.message; asking = false }
        },
        onDismiss = { asking = false }, confirmTag = "code-delete-confirm",
    )
}

@Composable
private fun CodeHead(e: CalEvent, c: EventCode) {
    val world = LocalWorld.current
    val col = Belfry.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // the name takes the row (a spacer with its own weight halved it: "NEIGHBOU / R10")
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = col.text, modifier = Modifier.weight(1f, fill = false))
                StateChip(c)
            }
            CopyIconButton(c.code, c.code, label = HostCodes.COPY)
        }
        val maker = c.madeBy.takeIf { it.isNotEmpty() }?.let { world.displayName(it) }
        Muted(HostCodes.madeLine(c, world.ticketTitles(e), maker, world.ctx.zone))
        if (c.note.isNotEmpty()) Text(c.note, fontSize = 14.sp, color = col.text)
    }
}

/** Tickets, given, time left: three tiles, each wraps under a large font. */
@Composable
private fun CodeNumbers(e: CalEvent, c: EventCode, now: Long) {
    val zone = HostCodes.endZone(e, LocalWorld.current.ctx.zone)
    val cur = c.currency ?: "EUR"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(Modifier.weight(1f), c.usedTickets.toString(), c.maxTickets?.let { "of $it tickets" } ?: "tickets · no limit")
        Tile(Modifier.weight(1f), HostCodes.money(c.usedValue, cur, true), c.maxValue?.let { "given of " + HostCodes.money(it, cur, true) } ?: "given · no limit")
        val x = c.expiresAt
        Tile(Modifier.weight(1f), if (x != null) HostCodes.timeLeft(x, now) else "No end", if (x != null) "until " + HostCodes.dayTime(x, zone) else "")
    }
    val f = c.limitFraction
    if (f != null && !c.ended) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth(), color = Belfry.colors.text, trackColor = Belfry.colors.line)
}

@Composable
private fun Tile(modifier: Modifier, big: String, small: String) {
    val col = Belfry.colors
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(col.surface2).padding(10.dp).semantics(mergeDescendants = true) {}) {
        Text(big, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = col.text)
        if (small.isNotEmpty()) Text(small, fontSize = 12.sp, color = col.muted)
    }
}

@Composable
private fun CodeUses(c: EventCode, uses: List<EventCodeUse>?, loaded: Boolean) {
    val col = Belfry.colors
    val zone = LocalWorld.current.ctx.zone
    SectionTitle(HostCodes.usesTitle(c.orders))
    when {
        !uses.isNullOrEmpty() -> ActionGroup {
            uses.forEach { u ->
                Row(Modifier.fillMaxWidth().testTag("code-use").padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(col.surface2), contentAlignment = Alignment.Center) {
                        Text(u.name.take(1).uppercase(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = col.muted)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(u.name, fontSize = 15.sp, color = col.text)
                        Text(HostCodes.useLine(u, zone), fontSize = 13.sp, color = col.muted)
                    }
                    if (u.held) Text(HostCodes.HELD, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PAUSED,
                        modifier = Modifier.clip(CircleShape).background(col.surface2).padding(horizontal = 8.dp, vertical = 2.dp))
                    // what the code took off this order (server 58b53fe; canvas 2026-12-17)
                    u.off?.let { Text(HostCodes.useOff(it, c), fontSize = 15.sp, color = col.text, modifier = Modifier.padding(start = 8.dp).testTag("code-use-off")) }
                }
            }
        }
        uses != null || c.orders == 0L -> Muted(HostCodes.NOBODY)
        !loaded -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { Spinner() }
        else -> Muted(HostCodes.USES_FAILED)
    }
    if (uses.orEmpty().any { it.held } || c.held > 0) Muted(HostCodes.HELD_FOOT)
}

// ---- New code (events/codes-new, -new-saving) -------------------------------------------------------------------------------

/** New code: the code (typed or made), percentage or amount with the price it gives, all or chosen tickets, optional limits. */
@Composable
fun NewCodeScreen(coord: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val nav = LocalNav.current
    val e = world.eventByKey(coord)
    if (e == null || !world.makesCodes(e)) {
        CardScreen(HostCodes.NEW) { EmptyState(if (e == null) sh.belfry.core.engine.RemoteEvent.MISSING else HostCodes.HOST_ERRORS.getValue("not_host"), icon = BelfryIcons.Calendar) }
        return
    }
    val col = Belfry.colors
    val zone = HostCodes.endZone(e, world.ctx.zone)
    val tickets = world.tickets(e).filter { it.cost.price != null && sh.belfry.core.model.Prices.isMoney(it.cost.price!!.currency) }
    var draft by remember(e.d) { mutableStateOf(CodeDraft()) }
    var allTickets by remember(e.d) { mutableStateOf(true) }
    var chosen by remember(e.d) { mutableStateOf(setOf<String>()) }
    var ends by remember(e.d) { mutableStateOf(false) }
    var codeError by remember(e.d) { mutableStateOf<String?>(null) }
    var error by remember(e.d) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(0) } // 1 = date, 2 = time
    var done by remember { mutableStateOf(false) }
    // one client_id per form: the same on a retry after no answer (docs/retries.md)
    val clientId = rememberSaveable(e.d) { java.util.UUID.randomUUID().toString() }
    val keep = rememberFormDraft(FormDrafts.code(e.d)) { kept ->
        draft = draft.copy(code = kept["code"] ?: "", kind = kept["kind"]?.takeIf { it == "amount" } ?: "percent", value = kept["value"] ?: "",
            maxTickets = kept["maxTickets"] ?: "", maxValue = kept["maxValue"] ?: "", expiresAt = kept["ends"]?.toLongOrNull())
        ends = draft.expiresAt != null
        kept["chosen"]?.takeIf { it.isNotEmpty() }?.let { allTickets = false; chosen = it.split(' ').toSet() }
    }
    keep.Keep("code" to draft.code, "kind" to draft.kind, "value" to draft.value, "maxTickets" to draft.maxTickets,
        "maxValue" to draft.maxValue, "ends" to (draft.expiresAt?.toString() ?: ""), "chosen" to if (allTickets) "" else chosen.joinToString(" "))
    val sent = draft.copy(tickets = if (allTickets) null else tickets.map { it.d }.filter { it in chosen }, expiresAt = if (ends) draft.expiresAt else null)
    val now = session.now()
    val endAt = draft.expiresAt ?: (now + 30 * 86400L).let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate().atTime(18, 0).atZone(zone).toEpochSecond() }
    CardScreen(HostCodes.NEW, subtitle = e.title) {
        PageColumn(Modifier.testTag("code-new")) {
            SectionTitle(HostCodes.CODE)
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BelfryTextField(draft.code, { draft = draft.copy(code = HostCodes.norm(it).take(32)); codeError = null }, Modifier.weight(1f).testTag("code-field"),
                    placeholder = "MILLFRIENDS", error = codeError ?: draft.codeProblem, enabled = !done,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                BusyButton(HostCodes.MAKE_ONE, onClick = { draft = draft.copy(code = HostCodes.make()); codeError = null }, kind = sh.belfry.app.ui.kit.ButtonKind.Ghost,
                    enabled = !done, modifier = Modifier.testTag("code-make"))
            }
            Muted(HostCodes.CODE_HINT)

            SectionTitle(HostCodes.OFF)
            Segmented(listOf(HostCodes.PERCENTAGE, HostCodes.AMOUNT), if (draft.kind == "percent") 0 else 1,
                { draft = draft.copy(kind = if (it == 0) "percent" else "amount", value = "") }, enabled = !done)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.kind == "amount") Text("€", fontSize = 16.sp, color = col.muted)
                BelfryTextField(draft.value, { draft = draft.copy(value = it.take(10)) }, Modifier.weight(1f).testTag("code-value"),
                    placeholder = if (draft.kind == "percent") "15" else "5", enabled = !done,
                    keyboardOptions = KeyboardOptions(keyboardType = if (draft.kind == "percent") KeyboardType.Number else KeyboardType.Decimal))
                if (draft.kind == "percent") Text("%", fontSize = 16.sp, color = col.muted)
            }
            val shown = if (allTickets) tickets else tickets.filter { it.d in chosen }
            HostCodes.preview(draft.kind, draft.parsedValue, shown.mapNotNull { t -> t.cost.price?.let { t.title to it } })?.let {
                Muted(it, Modifier.testTag("code-preview"))
            }

            SectionTitle(HostCodes.FOR)
            Segmented(listOf(HostCodes.ALL, HostCodes.CHOSEN), if (allTickets) 0 else 1, { allTickets = it == 0 }, enabled = !done)
            if (!allTickets) ActionGroup {
                tickets.forEach { t ->
                    val on = t.d in chosen
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !done, role = Role.Checkbox) { chosen = if (on) chosen - t.d else chosen + t.d }
                        .padding(horizontal = 6.dp).testTag("code-ticket-${t.title}"), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null)
                        Text(t.title, Modifier.weight(1f), fontSize = 15.sp, color = col.text)
                        t.cost.price?.let { Text(sh.belfry.core.model.Prices.label(it), fontSize = 14.sp, color = col.muted, modifier = Modifier.padding(end = 8.dp)) }
                    }
                }
            }

            SectionTitle(HostCodes.LIMITS)
            BelfryTextField(draft.maxTickets, { draft = draft.copy(maxTickets = it.filter(Char::isDigit).take(5)) }, Modifier.fillMaxWidth().testTag("code-max-tickets"),
                label = HostCodes.L_TICKETS, hint = HostCodes.L_TICKETS_SUB, placeholder = HostCodes.NO_LIMIT, enabled = !done,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            BelfryTextField(draft.maxValue, { draft = draft.copy(maxValue = it.take(10)) }, Modifier.fillMaxWidth().testTag("code-max-value"),
                label = HostCodes.L_VALUE, hint = HostCodes.L_VALUE_SUB, placeholder = HostCodes.NO_LIMIT, enabled = !done,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(HostCodes.L_ENDS, fontSize = 15.sp, color = col.text)
                    Text(HostCodes.endsSub(zone, world.ctx.zone, endAt), fontSize = 13.sp, color = col.muted)
                }
                Switch(ends, { ends = it; if (it && draft.expiresAt == null) draft = draft.copy(expiresAt = endAt) }, enabled = !done, modifier = Modifier.testTag("code-ends"))
            }
            if (ends) {
                val at = Instant.ofEpochSecond(endAt).atZone(zone)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PickerField("Date", DATE.format(at), BelfryIcons.Calendar, "code-end-date", Modifier.weight(1f)) { picking = 1 }
                    PickerField("Time", TIME.format(at), BelfryIcons.Clock, "code-end-time", Modifier.weight(1f)) { picking = 2 }
                }
            }
            Muted(HostCodes.LIMITS_FOOT)
            error?.let { Text(it, color = col.danger, fontSize = 14.sp, modifier = Modifier.testTag("code-new-error")) }
            val creating = rememberBusy()
            BusyButton(
                if (creating.busy) HostCodes.CREATING else HostCodes.CREATE, // events/codes-new-saving
                busy = creating,
                onClick = {
                    error = null
                    try {
                        val c = session.events.createCode(e, sent, clientId)
                        done = true
                        keep.clear()
                        nav.back()
                        nav.go(Routes.code(e.coord, c.code))
                    } catch (x: ActionException) {
                        if (x.code == "code_taken" || x.code == "invalid_code") codeError = x.message else error = x.message
                    }
                },
                enabled = !done && sent.ready(now),
                modifier = Modifier.fillMaxWidth().testTag("code-create"),
            )
        }
    }
    if (picking == 1) PickDate(Instant.ofEpochSecond(endAt).atZone(zone).toLocalDate(), { picking = 0 }) { d: LocalDate ->
        val t = Instant.ofEpochSecond(endAt).atZone(zone).toLocalTime()
        draft = draft.copy(expiresAt = d.atTime(t).atZone(zone).toEpochSecond())
    }
    if (picking == 2) PickTime(Instant.ofEpochSecond(endAt).atZone(zone).toLocalTime(), { picking = 0 }) { t: LocalTime ->
        val d = Instant.ofEpochSecond(endAt).atZone(zone).toLocalDate()
        draft = draft.copy(expiresAt = d.atTime(t).atZone(zone).toEpochSecond())
    }
}
