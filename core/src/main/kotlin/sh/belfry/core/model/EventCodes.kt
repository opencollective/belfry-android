package sh.belfry.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Discount codes, the buyer's side (EV-73; open-belfry/server docs/sales.md §18.5, §18.8; Events canvas
// events/code-checkout, -checking, -applied, -combine, -refusals, approved 16 Dec). Buy on a ticket opens
// "Your order" (how many, a code, the total); Pay opens the community's checkout page with the code.

/** `POST /codes/check`'s answer: what the code does to this ticket. Amounts in the ticket's own units. */
data class CodeCheck(
    /** The code as the buyer typed it, trimmed (capitals don't matter to the belfry). */
    val code: String,
    /** "percent" or "amount". */
    val kind: String,
    val value: BigDecimal,
    val currency: String?,
    val price: BigDecimal,
    val priceAfter: BigDecimal,
    /** How many of the order's tickets it covers. */
    val tickets: Int,
    val expiresAt: Long?,
    val ticketsLeft: Int?,
)

/** What `/codes/check` said: the code works, or the words of its refusal. */
sealed class CodeAnswer {
    data class Ok(val check: CodeCheck) : CodeAnswer()
    data class Refused(val error: String, val words: String) : CodeAnswer()
}

/** One line of the order and its total, before and after the code. */
data class OrderTotal(
    val count: Int,
    /** "€40 each, incl. 21% VAT". */
    val each: String,
    /** The tickets at full price ("€80.00"). */
    val full: String,
    /** What the code takes off ("−€8.00"), or null. */
    val off: String?,
    /** What is paid ("€72.00"; the full price without a code). */
    val total: String,
)

object EventCodes {
    /** How many tickets one order may have here (the checkout link's `count`, the buyer's own included). */
    const val MAX_COUNT = 20

    const val TITLE = "Your order"
    const val CODE = "Discount code"
    const val APPLY = "Apply"
    const val CHECKING = "Checking…"
    const val TOTAL = "Total"
    const val FOOT = "You pay on the community's checkout page: its total counts. The code goes with the order."
    const val REMOVE = "Remove the code"

    const val UNKNOWN = "No such code for this event. Check the spelling."
    const val PAUSED = "This code is paused."
    const val ENDED = "This code has ended."
    const val USED_UP = "This code has been used up."
    const val USED = "This code has been used."
    const val COMBINE = "This order already has a reduction."
    const val TOO_MANY = "Too many tries for now. Try again later."
    const val NO_CONNECTION = "No connection to the belfry."
    const val FAILED = "The code could not be checked just now."

    fun ended(at: Long, zone: ZoneId): String = "This code ended on " + DAY.format(Instant.ofEpochSecond(at).atZone(zone)) + "."
    fun notFor(ticket: String): String = "This code isn't for the $ticket ticket."
    fun pay(total: String): String = "Pay $total"

    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** The refusal's words by the belfry's `error` (the board's, word for word); the ticket's own refusals in the events' words. */
    fun refusal(error: String?, ticket: String, expiresAt: Long?, zone: ZoneId, ticketWords: Map<String, String> = emptyMap()): String = when (error) {
        "unknown_code" -> UNKNOWN
        "paused" -> PAUSED
        "expired" -> expiresAt?.let { ended(it, zone) } ?: ENDED
        "used_up" -> USED_UP
        "code_used" -> USED
        "not_for_ticket", "currency" -> notFor(ticket)
        "not_combinable" -> COMBINE
        "too_many", "rate_limited" -> TOO_MANY
        "network" -> NO_CONNECTION
        else -> error?.let { ticketWords[it] } ?: FAILED
    }

    /** The answer, field by field; null when it is not one. */
    fun parse(code: String, o: JsonObject): CodeCheck? {
        fun str(x: JsonObject?, k: String) = (x?.get(k) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        fun num(x: JsonObject?, k: String) = str(x, k)?.toBigDecimalOrNull()
        val kind = str(o, "kind")?.takeIf { it == "percent" || it == "amount" } ?: return null
        val price = num(o["price"] as? JsonObject, "amount") ?: return null
        val after = num(o["price_after"] as? JsonObject, "amount") ?: return null
        if (price.signum() < 0 || after.signum() < 0 || after > price) return null
        return CodeCheck(
            code = code.trim(), kind = kind, value = num(o, "value") ?: return null,
            currency = str(o, "currency")?.takeIf { it.isNotEmpty() }?.take(12),
            price = price, priceAfter = after,
            tickets = str(o, "tickets")?.toIntOrNull()?.coerceAtLeast(0) ?: 1,
            expiresAt = str(o, "expires_at")?.toDoubleOrNull()?.toLong(),
            ticketsLeft = str(o, "tickets_left")?.toIntOrNull(),
        )
    }

    /** How many the buyer may pick: 1–20, never more than the places left. */
    fun maxCount(left: Int?): Int = (left ?: MAX_COUNT).coerceIn(1, MAX_COUNT)

    /** "€8.00", "8.00 USD": a sum with its cents. */
    fun money(amount: BigDecimal, currency: String): String {
        val a = amount.setScale(2, RoundingMode.HALF_UP).toPlainString()
        return if (currency == "EUR") "€$a" else "$a $currency"
    }

    /** "€40 each, incl. 21% VAT", "€40 each + 21% VAT", "€40 each". */
    fun each(p: Price): String = Prices.label(p) + " each" +
        if (p.vat != null && Prices.isMoney(p.currency)) (if (p.vatIncluded) ", incl. ${p.vat}% VAT" else " + ${p.vat}% VAT") else ""

    /** The green line under the field: "10% off each ticket", "€5.00 off 1 of your 2 tickets". */
    fun does(c: CodeCheck, currency: String, count: Int): String {
        val what = if (c.kind == "percent") c.value.stripTrailingZeros().toPlainString() + "%" else money(c.value, c.currency ?: currency)
        return what + " off " + if (c.tickets >= count) "each ticket" else if (c.tickets == 1) "1 of your $count tickets" else "${c.tickets} of your $count tickets"
    }

    /** The order's discount row: "NEIGHBOUR10 · 10% off". */
    fun label(c: CodeCheck, currency: String): String =
        c.code.uppercase(Locale.ROOT) + " · " + (if (c.kind == "percent") c.value.stripTrailingZeros().toPlainString() + "%" else money(c.value, c.currency ?: currency)) + " off"

    /** The order's lines: COUNT tickets at P, with the code's answer for that COUNT (or none). */
    fun total(p: Price, count: Int, c: CodeCheck?): OrderTotal {
        val unit = p.amount.toBigDecimalOrNull() ?: BigDecimal.ZERO
        val full = unit.multiply(BigDecimal(count))
        val covered = (c?.tickets ?: 0).coerceAtMost(count)
        // the belfry's price for the ticket (the same as ours, unless it changed since): its own numbers for the covered ones
        val after = if (c == null) full else c.priceAfter.multiply(BigDecimal(covered)).add(c.price.multiply(BigDecimal(count - covered)))
        val off = full.subtract(after).takeIf { it.signum() > 0 }
        return OrderTotal(
            count = count, each = each(p), full = money(full, p.currency),
            off = off?.let { "−" + money(it, p.currency) }, total = money(if (off != null) after else full, p.currency),
        )
    }

    /** The checkout page with the order: `count` always, `code` once it works. */
    fun checkoutUrl(url: String, code: String?, count: Int): String {
        val q = buildList {
            if (!code.isNullOrBlank()) add("code=" + URLEncoder.encode(code.trim(), "UTF-8"))
            add("count=" + count.coerceIn(1, MAX_COUNT))
        }.joinToString("&")
        return url + (if (url.contains('?')) "&" else "?") + q
    }

    /** The demo's belfry: the board's codes (events/code-refusals). */
    fun demo(code: String, t: Ticket, count: Int): Pair<String?, CodeCheck?> {
        val price = t.cost.price?.amount?.toBigDecimalOrNull() ?: return "not_for_ticket" to null
        return when (code.trim().uppercase(Locale.ROOT)) {
            "NEIGHBOUR10" -> null to CodeCheck(code, "percent", BigDecimal.TEN, null, price, price.multiply(BigDecimal("0.9")), count, null, null)
            "EARLYMILL" -> "paused" to null
            "AUTUMN5" -> "expired" to null
            "KITCHENCREW" -> "used_up" to null
            "DAYPASS5" -> "not_for_ticket" to null
            else -> "unknown_code" to null
        }
    }
}
