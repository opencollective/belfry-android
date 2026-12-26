package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import sh.belfry.core.nostr.obj
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

// Discount codes, the hosts' side (EV-73; open-belfry/server docs/sales.md §18.1–§18.3, §18.10; Events canvas
// events/codes-menu, -empty, -list, -new, -new-saving, -detail, -paused, -delete, approved 16 Dec). A port of the iPhone's
// BelfryCore/Net/EventCodes.swift (belfry-ios 9c2aa07): the same checks, words and arithmetic. Amounts on the wire are
// euros (the price's own units, `value` 12.5); here they are cents.

/** One code as its hosts see it (§18.3). */
data class EventCode(
    val code: String,
    /** "percent" or "amount". */
    val kind: String,
    /** A percent (1–100) or cents. */
    val value: Long,
    val currency: String? = null,
    /** null = every ticket of the event (and of its child events); else full ticket d tags. */
    val tickets: List<String>? = null,
    val maxTickets: Long? = null,
    /** Cents. */
    val maxValue: Long? = null,
    val expiresAt: Long? = null,
    /** `active`, `paused` or `deleted`. */
    val state: String = "active",
    val note: String = "",
    val madeBy: String = "",
    val madeAt: Long = 0,
    val usedTickets: Long = 0,
    /** Cents taken off so far. */
    val usedValue: Long = 0,
    val orders: Long = 0,
    /** Tickets held by orders waiting for payment. */
    val held: Long = 0,
    /** null, `paused`, `expired`, `used_up` or `deleted`. */
    val closed: String? = null,
) {
    val percent: Boolean get() = kind == "percent"
    /** Paused codes stay with the active ones (events/codes-list); used up, expired and deleted ones are "Ended". */
    val ended: Boolean get() = closed != null && closed != "paused"
    val paused: Boolean get() = closed == "paused" || (closed == null && state == "paused")

    /** "Active", "Paused", "Used up", "Expired", "Deleted". */
    val stateWord: String get() = when (closed) {
        "paused" -> "Paused"
        "expired" -> "Expired"
        "used_up" -> "Used up"
        "deleted" -> "Deleted"
        else -> if (state == "paused") "Paused" else "Active"
    }

    /** "10% off", "€15 off", "€12.50 off". */
    val offWords: String get() = if (percent) "$value% off" else HostCodes.money(value, currency ?: "EUR", short = true) + " off"

    /** How much of the nearest count limit is used (0…1), null without one: the row's bar. */
    val limitFraction: Float? get() {
        var best: Float? = null
        maxTickets?.takeIf { it > 0 }?.let { best = maxOf(best ?: 0f, minOf(1f, usedTickets.toFloat() / it)) }
        maxValue?.takeIf { it > 0 }?.let { best = maxOf(best ?: 0f, minOf(1f, usedValue.toFloat() / it)) }
        return best
    }
}

/** One order that used a code: the buyer's name (never an address, key or amount), its tickets, held or paid, when. */
/** One order that used a code. [off]: what the code took off it, in cents, as the code's used.value (server 58b53fe); null = not said. */
data class EventCodeUse(val name: String, val tickets: Long, val held: Boolean, val at: Long, val off: Long? = null)

/** `GET /events/<link>/codes/<CODE>`: the code and who used it. */
data class EventCodeDetail(val code: EventCode, val uses: List<EventCodeUse>)

/** What a host types in New code (events/codes-new), checked before it is sent. */
data class CodeDraft(
    val code: String = "",
    val kind: String = "percent",
    /** As typed: "15" (percent) or "12.50" (euros). */
    val value: String = "",
    /** null = all tickets. */
    val tickets: List<String>? = null,
    val maxTickets: String = "",
    val maxValue: String = "",
    val expiresAt: Long? = null,
) {
    val normCode: String get() = HostCodes.norm(code)
    val codeProblem: String? get() = if (code.isEmpty() || HostCodes.valid(normCode)) null else HostCodes.HOST_ERRORS["invalid_code"]

    /** The percent, or cents; null when it can't be sent. */
    val parsedValue: Long? get() =
        if (kind == "percent") value.trim().toLongOrNull()?.takeIf { it in 1..100 }
        else HostCodes.cents(value)?.takeIf { it > 0 }

    /** Ok(null) = no limit; null = can't be sent. */
    val parsedMaxTickets: Result<Long?>? get() {
        val t = maxTickets.trim()
        if (t.isEmpty()) return Result.success(null)
        return t.toLongOrNull()?.takeIf { it in 1..10_000 }?.let { Result.success(it) }
    }

    val parsedMaxValue: Result<Long?>? get() {
        val t = maxValue.trim()
        if (t.isEmpty()) return Result.success(null)
        return HostCodes.cents(t)?.takeIf { it > 0 }?.let { Result.success(it) }
    }

    /** Create is off until there is a code and a value (and the rest can be sent). */
    fun ready(now: Long): Boolean =
        HostCodes.valid(normCode) && parsedValue != null && parsedMaxTickets != null && parsedMaxValue != null &&
            tickets?.isNotEmpty() != false && (expiresAt?.let { it > now && it <= now + 5 * 366 * 86400L } ?: true)

    /** `POST /events/<link>/codes`'s body (amounts in euros, as prices are typed). Null while not ready. */
    fun body(clientId: String, now: Long): JsonObject? {
        if (!ready(now)) return null
        val v = parsedValue ?: return null
        val mt = parsedMaxTickets?.getOrNull()
        val mv = parsedMaxValue?.getOrNull()
        return buildJsonObject {
            put("code", JsonPrimitive(normCode))
            put("kind", JsonPrimitive(kind))
            put("value", if (kind == "percent") JsonPrimitive(v) else JsonPrimitive(HostCodes.euros(v)))
            tickets?.let { l -> put("tickets", JsonArray(l.map { JsonPrimitive(it) })) }
            mt?.let { put("max_tickets", JsonPrimitive(it)) }
            mv?.let { put("max_value", JsonPrimitive(HostCodes.euros(it))) }
            expiresAt?.let { put("expires_at", JsonPrimitive(it)) }
            put("client_id", JsonPrimitive(clientId))
        }
    }
}

/** The hosts' words, checks and arithmetic. */
object HostCodes {
    const val TITLE = "Discount codes"
    const val ONE_TITLE = "Discount code"
    const val NEW = "New code"
    const val CREATE = "Create"
    const val CREATING = "Creating…"
    const val NONE_TITLE = "No codes yet"
    const val NONE_TEXT = "Give a code to neighbours, volunteers or a partner group: a percentage or an amount off their tickets."
    const val CODE = "Code"
    const val MAKE_ONE = "Make one"
    const val CODE_HINT = "Buyers type it at checkout; capitals or not, it works."
    const val OFF = "Off each ticket"
    const val PERCENTAGE = "Percentage"
    const val AMOUNT = "Amount"
    const val FOR = "For"
    const val ALL = "All tickets"
    const val CHOSEN = "Chosen tickets"
    const val LIMITS = "Limits · optional"
    const val L_TICKETS = "Tickets"
    const val L_TICKETS_SUB = "The code stops after this many"
    const val L_VALUE = "Total off"
    const val L_VALUE_SUB = "The most it gives away, all orders together"
    const val L_ENDS = "Ends"
    const val L_ENDS_SUB = "Date and time, your time zone"
    const val L_ENDS_SUB_THERE = "Date and time, the event’s time zone"

    /** A code ends by the event's clock, wherever its host is (EV-110): the event's zone, the phone's only when it has none. */
    fun endZone(e: CalEvent, phone: ZoneId): ZoneId = e.tz?.let { z -> try { ZoneId.of(z) } catch (x: Exception) { null } } ?: phone

    /** Whose clock the end is on, said when it isn't this phone's. */
    fun endsSub(there: ZoneId, phone: ZoneId, at: Long): String {
        val t = java.time.Instant.ofEpochSecond(at)
        return if (there.rules.getOffset(t) == phone.rules.getOffset(t)) L_ENDS_SUB else L_ENDS_SUB_THERE
    }
    const val NO_LIMIT = "No limit"
    const val LIMITS_FOOT = "The first limit reached ends the code. One person may use it as often as they like within them."
    const val PAUSE = "Pause"
    const val RESUME = "Resume"
    const val DELETE = "Delete"
    const val COPY = "Copy"
    const val NOBODY = "Nobody has used it yet."
    const val USES_FAILED = "Who used it can't be shown just now."
    const val HELD_FOOT = "A use waiting for payment is held, and given back if the order is cancelled or never paid."
    const val PAUSED_FOOT = "Buyers are told: This code is paused. Resume brings it back with its counts."
    const val WAITING = "waiting for payment"
    const val HELD = "held"
    const val FAILED = "That did not work. Try again."

    /** The hosts' refusals (§18.3). `invalid` names its field: [fieldMessage]. */
    val HOST_ERRORS = mapOf(
        "invalid_code" to "A code is 5 to 32 letters, digits or dashes.",
        "code_taken" to "This code is taken, try another.",
        "unknown_ticket" to "One of these tickets isn't this event's any more.",
        "event_over" to "This event is over or cancelled: it takes no new codes.",
        "too_many" to "Too many codes made for now. Try again in an hour.",
        "not_host" to "Only the event's hosts see its codes.",
        "unknown_event" to "There is no such event here.",
        "unsupported" to "This belfry can't sell tickets with codes.",
        "unknown_code" to "This code isn't here any more.",
        "deleted" to "This code was deleted.",
        "network" to "No connection to the belfry. Check your connection and try again.",
    )

    fun fieldMessage(field: String): String = when (field) {
        "value" -> "Check the amount off."
        "max_tickets" -> "Tickets: 1 to 10 000."
        "max_value" -> "Check the total off."
        "expires_at" -> "The end must be in the future, within five years."
        "tickets" -> "Choose the tickets again."
        "note" -> "The note is too long."
        else -> "Check the form."
    }

    /** `norm_code`: spaces removed, capitals (case never matters). */
    fun norm(s: String): String = s.filterNot { it.isWhitespace() }.uppercase(Locale.ROOT).take(40)

    private val CHOSEN_RX = Regex("^[A-Z0-9][A-Z0-9-]{4,31}$")
    private val SHOWN_RX = Regex("^[A-Z0-9][A-Z0-9-]{2,39}$")
    /** A code a host may choose (after [norm]): 5 to 32 letters, digits or dashes. */
    fun valid(code: String): Boolean = CHOSEN_RX.matches(code)
    internal fun shown(code: String): Boolean = SHOWN_RX.matches(code)

    /** The belfry's own alphabet (`sales.CODE_ALPHABET`: no 0/O, 1/I). */
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    /** "Make one": XXXX-XXXX-XXXX, as the belfry makes them. */
    fun make(random: Random = Random.Default): String {
        val raw = (0 until 12).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        return raw.substring(0, 4) + "-" + raw.substring(4, 8) + "-" + raw.substring(8, 12)
    }

    // ---- the arithmetic, in cents ----------------------------------------------------------------------------------------

    private val MONEY_RX = Regex("^\\d{1,7}(\\.\\d{1,2})?$")

    /** "12", "12.5", "12.50", "12,50" → cents; null for anything else (more than two decimals, negative, over a million). */
    fun cents(s: String): Long? {
        val t = s.trim().replace(',', '.')
        if (!MONEY_RX.matches(t)) return null
        val d = BigDecimal(t)
        if (d > BigDecimal(1_000_000)) return null
        return d.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    /** A JSON amount in euros (12.5, "12.50") → cents. */
    fun cents(v: JsonElement?): Long? {
        val p = v as? JsonPrimitive ?: return null
        if (p.booleanOrNull != null) return null
        if (p.isString) return cents(p.content)
        val d = p.content.toBigDecimalOrNull() ?: return null
        if (d.signum() < 0) return null
        return d.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    /** Cents as the wire's euros string: 1250 → "12.50", 5000 → "50". */
    fun euros(cents: Long): String = if (cents % 100 == 0L) (cents / 100).toString() else "%d.%02d".format(cents / 100, cents % 100)

    /** "€8.00" ("€15" with SHORT on a whole amount); another currency: "8.00 GBP". */
    fun money(cents: Long, currency: String, short: Boolean = false): String {
        val sign = if (cents < 0) "−" else ""
        val a = kotlin.math.abs(cents)
        val n = if (short && a % 100 == 0L) (a / 100).toString() else "%d.%02d".format(a / 100, a % 100)
        return if (currency == "EUR") "$sign€$n" else "$sign$n $currency"
    }

    /** What a code takes off one ticket whose stated price is AMOUNT cents (`_off`), never more than the price. */
    fun off(kind: String, value: Long, amount: Long): Long {
        val raw = if (kind == "percent") BigDecimal(amount).multiply(BigDecimal(value)).divide(BigDecimal(100), 0, RoundingMode.HALF_UP).toLong() else value
        return raw.coerceIn(0, amount)
    }

    // ---- reading the belfry's answers -------------------------------------------------------------------------------------

    private fun long(v: JsonElement?): Long? = (v as? JsonPrimitive)?.takeIf { it.booleanOrNull == null }?.content?.toDoubleOrNull()?.toLong()
    private fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private val CURRENCY = Regex("^[A-Z]{3}$")
    private val STATES = setOf("active", "paused", "deleted")
    private val CLOSED = setOf("paused", "expired", "used_up", "deleted")
    private val HEX = Regex("^[0-9a-f]{64}$")

    /** One code of an answer, or null when it is not one. */
    fun parse(o: JsonObject?): EventCode? {
        if (o == null) return null
        val raw = str(o["code"]) ?: return null
        if (!shown(raw)) return null
        val kind = str(o["kind"])?.takeIf { it == "percent" || it == "amount" } ?: return null
        val v = if (kind == "percent") long(o["value"])?.takeIf { it in 1..100 } else cents(o["value"])?.takeIf { it > 0 }
        if (v == null) return null
        val used = o["used"] as? JsonObject
        return EventCode(
            code = raw, kind = kind, value = v,
            currency = str(o["currency"])?.takeIf { CURRENCY.matches(it) },
            tickets = (o["tickets"] as? JsonArray)?.mapNotNull { str(it)?.takeIf { s -> s.length <= 200 } },
            maxTickets = long(o["max_tickets"]),
            maxValue = cents(o["max_value"]),
            expiresAt = long(o["expires_at"]),
            state = str(o["state"])?.takeIf { it in STATES } ?: "active",
            note = (str(o["note"]) ?: "").trim().take(200),
            madeBy = str(o["made_by"])?.takeIf { HEX.matches(it) } ?: "",
            madeAt = long(o["made_at"]) ?: 0,
            usedTickets = long(used?.get("tickets")) ?: 0,
            usedValue = cents(used?.get("value")) ?: 0,
            orders = long(used?.get("orders")) ?: 0,
            held = long(used?.get("held")) ?: 0,
            closed = str(o["closed"])?.takeIf { it in CLOSED },
        )
    }

    /** `{"codes": [ … ]}`, newest first as the belfry sends it; one per code. */
    fun list(body: JsonObject?): List<EventCode> {
        val seen = HashSet<String>()
        return ((body?.get("codes") as? JsonArray) ?: return emptyList()).mapNotNull { parse(it as? JsonObject) }.filter { seen.add(it.code) }
    }

    private val KEYISH = Regex("^(npub1[0-9a-z]{20,}|[0-9a-f]{32,})$")

    fun use(o: JsonObject?): EventCodeUse? {
        val n = long(o?.get("tickets")) ?: return null
        var name = (str(o?.get("name")) ?: "").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(100)
        // the belfry already says "Somebody" for these; never shown as text here either
        if (name.isEmpty() || '@' in name || KEYISH.matches(name.lowercase(Locale.ROOT))) name = "Somebody"
        return EventCodeUse(name, maxOf(0, n), str(o?.get("state")) == "held", long(o?.get("at")) ?: 0, cents(o?.get("off"))?.takeIf { it >= 0 })
    }

    fun detail(body: JsonObject?): EventCodeDetail? {
        val c = parse(body) ?: return null
        return EventCodeDetail(c, ((body?.get("uses") as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { use(it as? JsonObject) })
    }

    /** A code as the belfry writes it (kept copies are read back through [parse]). */
    fun json(c: EventCode): JsonObject = buildJsonObject {
        put("code", JsonPrimitive(c.code)); put("kind", JsonPrimitive(c.kind))
        put("value", if (c.percent) JsonPrimitive(c.value) else JsonPrimitive(euros(c.value)))
        c.currency?.let { put("currency", JsonPrimitive(it)) }
        c.tickets?.let { l -> put("tickets", JsonArray(l.map { JsonPrimitive(it) })) }
        c.maxTickets?.let { put("max_tickets", JsonPrimitive(it)) }
        c.maxValue?.let { put("max_value", JsonPrimitive(euros(it))) }
        c.expiresAt?.let { put("expires_at", JsonPrimitive(it)) }
        put("state", JsonPrimitive(c.state)); put("note", JsonPrimitive(c.note))
        if (c.madeBy.isNotEmpty()) put("made_by", JsonPrimitive(c.madeBy))
        put("made_at", JsonPrimitive(c.madeAt))
        put("used", buildJsonObject {
            put("tickets", JsonPrimitive(c.usedTickets)); put("value", JsonPrimitive(euros(c.usedValue)))
            put("orders", JsonPrimitive(c.orders)); put("held", JsonPrimitive(c.held))
        })
        c.closed?.let { put("closed", JsonPrimitive(it)) }
    }

    // ---- words -------------------------------------------------------------------------------------------------------------

    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DAY_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
    private val WEEKDAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)

    fun day(at: Long, zone: ZoneId): String = DAY.format(Instant.ofEpochSecond(at).atZone(zone))
    fun dayTime(at: Long, zone: ZoneId): String = DAY_TIME.format(Instant.ofEpochSecond(at).atZone(zone))
    /** "Sun 14 Dec" (a use's day). */
    fun weekday(at: Long, zone: ZoneId): String = WEEKDAY.format(Instant.ofEpochSecond(at).atZone(zone))
    /** "Fri 16 Jan, 18:00" (the form's end). */
    fun weekdayTime(at: Long, zone: ZoneId): String = WEEKDAY_TIME.format(Instant.ofEpochSecond(at).atZone(zone))

    /** "All tickets", "Stay, Day visit". TITLES: ticket d → its title. */
    fun which(c: EventCode, titles: Map<String, String>): String {
        val chosen = c.tickets ?: return ALL
        if (chosen.isEmpty()) return "No ticket"
        return chosen.joinToString(", ") { titles[it] ?: "another event's ticket" }
    }

    /** "10% off · All tickets". */
    fun offLine(c: EventCode, titles: Map<String, String>): String = c.offWords + " · " + which(c, titles)

    /** "7 of 30 tickets · until 10 Jan, 23:59", "€96 of €200 given", "Ended 30 Nov, 23:59", "3 tickets so far". */
    fun limits(c: EventCode, zone: ZoneId): String {
        val cur = c.currency ?: "EUR"
        val parts = mutableListOf<String>()
        c.maxTickets?.let { parts += "${c.usedTickets} of $it tickets" }
        c.maxValue?.let { parts += money(c.usedValue, cur, true) + " of " + money(it, cur, true) + " given" }
        c.expiresAt?.let { parts += (if (c.closed == "expired") "Ended " else "until ") + dayTime(it, zone) }
        if (parts.isEmpty()) parts += if (c.usedTickets == 1L) "1 ticket so far" else "${c.usedTickets} tickets so far"
        return parts.joinToString(" · ")
    }

    /** "24 days", "5 hours", "Ended". */
    fun timeLeft(at: Long, now: Long): String {
        val s = at - now
        if (s <= 0) return "Ended"
        if (s < 86400) { val h = maxOf(1, s / 3600); return if (h == 1L) "1 hour" else "$h hours" }
        val d = (s + 86399) / 86400
        return if (d == 1L) "1 day" else "$d days"
    }

    /** "10% off · All tickets · made by Ana Silva, 2 Dec". */
    fun madeLine(c: EventCode, titles: Map<String, String>, maker: String?, zone: ZoneId): String {
        val base = offLine(c, titles)
        if (c.madeAt <= 0) return base
        return base + " · made " + (if (maker != null) "by $maker, " else "") + day(c.madeAt, zone)
    }

    /** "Only the hosts see these: Sam Rivera and Ana Silva." */
    fun hostsLine(names: List<String>): String {
        val shown = if (names.size <= 2) names.joinToString(" and ") else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return "Only the hosts see these" + if (names.isEmpty()) "." else ": $shown."
    }

    /** "Who used it · 4 orders". */
    fun usesTitle(orders: Long): String = if (orders == 1L) "Who used it · 1 order" else "Who used it · $orders orders"

    /** "2 tickets · Sun 14 Dec", "1 ticket · waiting for payment". */
    fun useLine(u: EventCodeUse, zone: ZoneId): String =
        (if (u.tickets == 1L) "1 ticket" else "${u.tickets} tickets") + " · " + if (u.held) WAITING else weekday(u.at, zone)

    /** What the code took off one order, "€8.00" (in the code's currency; a percentage code's orders are in euros). */
    fun useOff(cents: Long, c: EventCode): String = money(cents, c.currency ?: "EUR")

    fun deleteTitle(code: String): String = "Delete $code?"

    fun deleteLine(orders: Long): String {
        val kept = when (orders) {
            0L -> ""
            1L -> " The order that used it keeps its price, and it stays in its receipt."
            else -> " The $orders orders that used it keep their price, and it stays in their receipts."
        }
        return "Nobody can use it any more.$kept To stop it for a while instead, pause it."
    }

    /** "Stay €40 → €34 · Day visit €15 → €12.75" (each ticket's stated price, before and after). */
    fun preview(kind: String, value: Long?, tickets: List<Pair<String, Price>>): String? {
        if (value == null) return null
        val parts = tickets.mapNotNull { (title, p) ->
            if (!Prices.isMoney(p.currency)) return@mapNotNull null
            val a = cents(p.amount) ?: return@mapNotNull null
            val after = a - off(kind, value, a)
            "$title ${money(a, p.currency, true)} → ${money(after, p.currency, true)}"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    // ---- the demo's belfry (the board's codes) ---------------------------------------------------------------------------

    /** The codes of events/codes-list for an event whose tickets are T (d → title), made a fortnight before NOW. */
    fun demoCodes(tickets: List<String>, maker: String, now: Long): MutableList<EventCode> {
        val first = tickets.firstOrNull()
        val second = tickets.getOrNull(1)
        val day = 86400L
        return mutableListOf(
            EventCode("NEIGHBOUR10", "percent", 10, null, null, 30, null, now + 24 * day - 3600, madeBy = maker, madeAt = now - 15 * day,
                usedTickets = 7, usedValue = 4300, orders = 4, held = 1),
            EventCode("EARLYMILL", "percent", 20, null, first?.let { listOf(it) }, null, 20000, null, state = "paused", madeBy = maker,
                madeAt = now - 20 * day, usedTickets = 12, usedValue = 9600, orders = 7, closed = "paused"),
            EventCode("KITCHENCREW", "amount", 1500, "EUR", listOfNotNull(first, second).ifEmpty { null }, 12, null, null, madeBy = maker,
                madeAt = now - 30 * day, usedTickets = 12, usedValue = 18000, orders = 9, closed = "used_up"),
            EventCode("AUTUMN5", "amount", 500, "EUR", null, null, null, now - 17 * day, madeBy = maker, madeAt = now - 60 * day,
                usedTickets = 3, usedValue = 1500, orders = 3, closed = "expired"),
        )
    }

    /** Who used NEIGHBOUR10 on events/codes-detail. */
    fun demoUses(now: Long): List<EventCodeUse> {
        val day = 86400L
        return listOf(
            EventCodeUse("Lina Moreau", 2, false, now - 3 * day, 1200),
            EventCodeUse("Ben Okafor", 2, false, now - 5 * day, 1200),
            EventCodeUse("Emma Lind", 2, false, now - 7 * day, 1200),
            EventCodeUse("Chloé Martin", 1, true, now - 1 * day, 700),
        )
    }

    private val DEMO_NAMES = listOf("Maya Patel", "Tomás Ruiz", "Ana Silva", "Lina Moreau", "Ben Okafor", "Emma Lind", "Chloé Martin", "Sam Rivera", "Noor Haddad")

    /** Who used code C in the demo: NEIGHBOUR10 as the board, any other as many orders as it counts, its tickets spread over them. */
    fun demoUses(c: EventCode, now: Long): List<EventCodeUse> {
        if (c.code == "NEIGHBOUR10") return demoUses(now)
        val n = c.orders.toInt().coerceIn(0, DEMO_NAMES.size)
        if (n == 0) return emptyList()
        val tickets = c.usedTickets.toInt().coerceAtLeast(n)
        var left = c.usedValue
        return (0 until n).map { i ->
            val t = tickets / n + if (i < tickets % n) 1 else 0
            val off = if (i == n - 1) left else c.usedValue * t / tickets
            left -= off
            EventCodeUse(DEMO_NAMES[i], t.toLong(), false, c.madeAt.takeIf { it > 0 }?.let { it + (i + 1) * 86400L } ?: (now - (i + 1) * 86400L), off)
        }.sortedByDescending { it.at }
    }
}
