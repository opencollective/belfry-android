package sh.belfry.app.ui.cards

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.EmptyState
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.GiftText
import sh.belfry.core.model.ApiEvent
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.eventByKey
import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.tickets
import sh.belfry.core.model.CodeAnswer
import sh.belfry.core.model.CodeCheck
import sh.belfry.core.model.EventCodes
import sh.belfry.core.model.Ticket

/** What the code field says it does: the board's green (events/code-applied). */
private val Applied = Color(0xFF16A34A)

/**
 * "Your order" (EV-73; Events canvas events/code-checkout, -checking, -applied, -combine, -refusals): Buy on a ticket pushes it
 * (`Routes.order`; a screen with a back arrow, as drawn: canvas 2026-12-17, and EV-74 adds a Questions step after it). How many
 * (1–20, never more than are left), a Discount code field when the event has an active code (`codes`), the total before and
 * after, and Pay = the community's checkout page with `count` and the code. KEY: the event's coordinate, or its link when the
 * belfry is all this device knows of it; TICKET: the ticket's d.
 */
@Composable
fun OrderScreen(key: String, ticket: String) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val remote by session.events.remote.collectAsState()
    val local = world.eventByKey(key)
    val api = if (local == null) remote[key]?.api else null
    val e = local ?: api?.toCalEvent(world.ctx.zone, world.me)
    val shop = api ?: e?.let { remote[it.link]?.api }
    val t = e?.let { buyable(world.tickets(it, api), api, shop).firstOrNull { x -> x.d == ticket } }
    if (e == null || t == null || t.checkoutUrl == null || t.cost.price == null) {
        CardScreen(EventCodes.TITLE) { EmptyState(sh.belfry.core.engine.RemoteEvent.MISSING, icon = BelfryIcons.Calendar) }
        return
    }
    OrderPage(e, t, world.eventPeople(e).placesLeft(t), shop?.codes == true)
}

/** The page itself (tests and pictures draw it with a ticket of their own). */
@Composable
internal fun OrderPage(e: CalEvent, t: Ticket, left: Int?, codes: Boolean) {
    CardScreen(EventCodes.TITLE) {
        PageColumn(Modifier.testTag("order-screen")) { OrderContent(e, t, left, codes) }
    }
}

/**
 * The tickets with what the belfry says about buying them: a member's event read from the relay takes each ticket's
 * `checkout_url` from the belfry's own read (SHOP); an event read from the belfry has it already.
 */
internal fun buyable(tks: List<Ticket>, api: ApiEvent?, shop: ApiEvent?): List<Ticket> =
    if (api != null || shop == null) tks
    else tks.map { t -> shop.tickets.firstOrNull { it.d == t.d }?.checkoutUrl?.let { u -> t.copy(checkoutUrl = u) } ?: t }

@Composable
internal fun OrderContent(e: CalEvent, t: Ticket, left: Int?, codes: Boolean) {
    val world = LocalWorld.current
    val session = LocalSession.current
    val uri = LocalUriHandler.current
    val c = Belfry.colors
    val price = t.cost.price ?: return
    val url = t.checkoutUrl ?: return
    val max = EventCodes.maxCount(left)
    val holds = rememberViewer(e)?.ticketCode != null || world.me in world.eventPeople(e).holders
    var count by remember(t.d) { mutableIntStateOf(1) }
    var code by remember(t.d) { mutableStateOf("") }
    var check by remember(t.d) { mutableStateOf<CodeCheck?>(null) }
    var refusal by remember(t.d) { mutableStateOf<String?>(null) }
    val checking = rememberBusy()
    val pay = rememberBusy()

    suspend fun ask(typed: String, n: Int) {
        when (val a = session.events.checkCode(t, typed, n)) {
            is CodeAnswer.Ok -> { check = a.check; refusal = null }
            is CodeAnswer.Refused -> { check = null; refusal = a.words }
        }
    }
    // a code on: another count is asked again (how many it covers can change)
    fun setCount(n: Int) {
        count = n
        val on = check ?: return
        checking.run { ask(on.code, n) }
    }

    Column {
        Text(sh.belfry.app.ui.kit.shownLine(e.title), fontSize = 15.sp, color = c.muted)
        // the ticket, with how many
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sh.belfry.app.ui.kit.shownLine(t.title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Muted(listOfNotNull(CardFormat.whenText(world, e).ifEmpty { null }, left?.let { "$it left" }).joinToString(" · "))
            }
            Stepper(count, max, enabled = !checking.busy, onChange = ::setCount)
        }
        GiftText.order(count, holds)?.let { Text(it, fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(bottom = 6.dp).testTag("order-for-others")) }

        if (codes) {
            SectionTitle(EventCodes.CODE)
            val on = check
            if (on == null) {
                Row(verticalAlignment = Alignment.Top) {
                    BelfryTextField(
                        code, { code = it; refusal = null }, modifier = Modifier.weight(1f).testTag("order-code"),
                        placeholder = EventCodes.CODE, error = refusal, enabled = !checking.busy,
                    )
                    Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
                        BusyButton(
                            if (checking.busy) EventCodes.CHECKING else EventCodes.APPLY,
                            onClick = { ask(code, count) }, busy = checking, enabled = code.isNotBlank(),
                            modifier = Modifier.testTag("order-apply"),
                        )
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().testTag("order-applied"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(BelfryIcons.Check, contentDescription = null, tint = Applied, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(on.code.uppercase(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                        Text(EventCodes.does(on, price.currency, count), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Applied)
                    }
                    IconButton(onClick = { check = null; code = ""; refusal = null }, enabled = !checking.busy, modifier = Modifier.testTag("order-code-remove")) {
                        Icon(Icons.Filled.Close, contentDescription = EventCodes.REMOVE, tint = c.muted)
                    }
                }
            }
        }

        SectionTitle(EventCodes.TOTAL)
        val tot = EventCodes.total(price, count, check)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${t.title} × $count", fontSize = 15.sp, color = c.text)
                Muted(tot.each)
            }
            Text(tot.full, fontSize = 15.sp, color = c.text)
        }
        val on = check
        val off = tot.off
        if (off != null && on != null) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("order-discount")) {
            Text(EventCodes.label(on, price.currency), fontSize = 15.sp, color = c.text, modifier = Modifier.weight(1f))
            Text(off, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Applied)
        }
        Hairline()
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(EventCodes.TOTAL, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.weight(1f))
            if (off != null) Text(tot.full, fontSize = 15.sp, color = c.muted, textDecoration = TextDecoration.LineThrough, modifier = Modifier.padding(end = 8.dp))
            Text(tot.total, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text, modifier = Modifier.testTag("order-total"))
        }
        Muted(EventCodes.FOOT)
        Gap(12)
        BusyButton(
            EventCodes.pay(tot.total),
            onClick = { try { uri.openUri(EventCodes.checkoutUrl(url, check?.code, count)) } catch (x: Exception) { } },
            busy = pay, enabled = !checking.busy, icon = Icons.AutoMirrored.Outlined.OpenInNew,
            modifier = Modifier.fillMaxWidth().testTag("order-pay"),
        )
    }
}

/** − N +: big enough to hit, the ends greyed (never colour alone: the sign stays). */
@Composable
private fun Stepper(n: Int, max: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val c = Belfry.colors
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.border(1.dp, c.line, shape), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        StepKey("−", "Fewer tickets", enabled && n > 1, "order-less") { onChange(n - 1) }
        Text("$n", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.widthIn(min = 28.dp).testTag("order-count"))
        StepKey("+", "More tickets", enabled && n < max, "order-more") { onChange(n + 1) }
    }
}

@Composable
private fun StepKey(sign: String, label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val c = Belfry.colors
    Box(
        Modifier.size(44.dp).alpha(if (on) 1f else 0.35f).semantics { contentDescription = label }
            .clickable(enabled = on, role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(sign, fontSize = 20.sp, color = c.text) }
}
