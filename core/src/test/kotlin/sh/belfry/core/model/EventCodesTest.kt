package sh.belfry.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.math.BigDecimal
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Discount codes, the buyer's side (EV-73; sales.md §18.5; boards events/code-*). */
class EventCodesTest {
    private val stay = Price("40", "EUR", vat = "21", vatIncluded = true)

    @Test fun theAnswerIsReadFieldByField() {
        val o = Json.parseToJsonElement("""{"kind": "percent", "value": 25, "currency": null,
 "price": {"amount": 300.0, "vat": 21, "vat_included": false},
 "price_after": {"amount": 225.0, "vat": 21, "vat_included": false},
 "tickets": 1, "expires_at": 1767225599, "tickets_left": 38}""").jsonObject
        val c = assertNotNull(EventCodes.parse(" summer25 ", o))
        assertEquals("summer25", c.code)
        assertEquals("percent", c.kind)
        assertEquals(0, BigDecimal("225").compareTo(c.priceAfter))
        assertEquals(1, c.tickets)
        assertEquals(1767225599L, c.expiresAt)
        assertEquals(38, c.ticketsLeft)
        assertNull(EventCodes.parse("x", Json.parseToJsonElement("""{"kind": "gift", "value": 1, "price": {"amount": 1}, "price_after": {"amount": 1}}""").jsonObject), "an unknown kind")
        assertNull(EventCodes.parse("x", Json.parseToJsonElement("""{"kind": "amount", "value": 1, "price": {"amount": 10}, "price_after": {"amount": 12}}""").jsonObject), "a price that goes up")
    }

    @Test fun theOrderBeforeAndAfter() {
        val none = EventCodes.total(stay, 2, null)
        assertEquals("€40 each, incl. 21% VAT", none.each)
        assertEquals("€80.00", none.full)
        assertNull(none.off)
        assertEquals("€80.00", none.total)
        val ten = CodeCheck("neighbour10", "percent", BigDecimal.TEN, null, BigDecimal("40"), BigDecimal("36"), 2, null, null)
        val got = EventCodes.total(stay, 2, ten)
        assertEquals("−€8.00", got.off)
        assertEquals("€72.00", got.total)
        assertEquals("NEIGHBOUR10 · 10% off", EventCodes.label(ten, "EUR"))
        assertEquals("10% off each ticket", EventCodes.does(ten, "EUR", 2))
        // the code covers one of three: the others at full price
        val one = ten.copy(tickets = 1)
        assertEquals("€116.00", EventCodes.total(stay, 3, one).total)
        assertEquals("10% off 1 of your 3 tickets", EventCodes.does(one, "EUR", 3))
        val five = CodeCheck("x", "amount", BigDecimal("5"), "EUR", BigDecimal("40"), BigDecimal("35"), 1, null, null)
        assertEquals("€5.00 off each ticket", EventCodes.does(five, "EUR", 1))
    }

    @Test fun everyRefusalWordForWord() {
        val z = ZoneOffset.UTC
        assertEquals("No such code for this event. Check the spelling.", EventCodes.refusal("unknown_code", "Stay", null, z))
        assertEquals("This code is paused.", EventCodes.refusal("paused", "Stay", null, z))
        assertEquals("This code ended on 30 Nov.", EventCodes.refusal("expired", "Stay", 1795996800L, z))
        assertEquals("This code has been used up.", EventCodes.refusal("used_up", "Stay", null, z))
        assertEquals("This code isn't for the Stay ticket.", EventCodes.refusal("not_for_ticket", "Stay", null, z))
        assertEquals("This order already has a reduction.", EventCodes.refusal("not_combinable", "Stay", null, z))
        assertEquals("Members only.", EventCodes.refusal("members_only", "Stay", null, z, mapOf("members_only" to "Members only.")), "the ticket's own refusals in the events' words")
        assertEquals(EventCodes.FAILED, EventCodes.refusal("whatever", "Stay", null, z))
    }

    @Test fun theCheckoutPageGetsTheOrder() {
        assertEquals("https://b.example/t?event=x&code=NEIGHBOUR10&count=2", EventCodes.checkoutUrl("https://b.example/t?event=x", " NEIGHBOUR10 ", 2))
        assertEquals("https://b.example/t?count=1", EventCodes.checkoutUrl("https://b.example/t", null, 1))
        assertEquals("https://b.example/t?code=a%26b&count=20", EventCodes.checkoutUrl("https://b.example/t", "a&b", 40))
        assertEquals(20, EventCodes.maxCount(null))
        assertEquals(3, EventCodes.maxCount(3))
        assertEquals(1, EventCodes.maxCount(0))
    }

    @Test fun theDemoKnowsTheBoardsCodes() {
        val t = Ticket("e:stay", "stay", "Stay", cost = TicketPrice(stay, true, emptyList(), true))
        assertTrue(EventCodes.demo("neighbour10", t, 2).second != null)
        assertEquals("paused", EventCodes.demo("EARLYMILL", t, 1).first)
        assertEquals("unknown_code", EventCodes.demo("NEIGHBOR10", t, 1).first)
    }
}
