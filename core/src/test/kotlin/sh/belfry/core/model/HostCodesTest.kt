package sh.belfry.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.obj
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Discount codes, the hosts' side (EV-73; docs/sales.md §18.2, §18.3, §18.10): the port of the iPhone's EventCodes.swift. */
class HostCodesTest {
    private fun json(s: String): JsonObject = parseJsonOrNull(s).obj()!!
    private val utc = ZoneOffset.UTC

    /** A code ends by the event's clock: a host in Tokyo sees and sets the end of a Brussels event in Brussels time. */
    @Test
    fun anEndIsInTheEventsTimeZone() {
        val tokyo = java.time.ZoneId.of("Asia/Tokyo"); val brussels = java.time.ZoneId.of("Europe/Brussels")
        val x = sh.belfry.core.nostr.Event("1".repeat(64), "a".repeat(64), 1, 31923, listOf(listOf("d", "x")), "")
        fun e(tz: String?) = CalEvent(coord = "31923:a:x", d = "x", ev = x, title = "T", description = "", location = null, allDay = false, start = 1, end = null, groupId = "ev-x",
            links = emptyList(), channels = emptyList(), rsvps = emptyMap(), rsvpEvents = emptyMap(), tz = tz, isNew = true, creator = "a", hosts = emptySet())
        assertEquals(brussels, HostCodes.endZone(e("Europe/Brussels"), tokyo))
        assertEquals(tokyo, HostCodes.endZone(e(null), tokyo))
        assertEquals(tokyo, HostCodes.endZone(e("Not/AZone"), tokyo))
        val midnight = java.time.LocalDate.of(2026, 12, 31).atTime(23, 59).atZone(brussels).toEpochSecond()
        assertTrue("31 Dec, 23:59" in HostCodes.limits(EventCode("NY", "percent", 10, expiresAt = midnight), HostCodes.endZone(e("Europe/Brussels"), tokyo)))
        assertEquals(HostCodes.L_ENDS_SUB_THERE, HostCodes.endsSub(brussels, tokyo, midnight))
        assertEquals(HostCodes.L_ENDS_SUB, HostCodes.endsSub(java.time.ZoneId.of("Europe/Paris"), brussels, midnight), "the same clock: nothing to say")
    }

    @Test
    fun readsTheDocsExample() {
        val c = HostCodes.parse(json("""{"code": "K7QM-2HXP-9RTA", "kind": "amount", "value": 50.0, "currency": "EUR",
            "tickets": ["2026-j5l6m3:b6d3db"], "max_tickets": null, "max_value": 500.0, "expires_at": null,
            "state": "active", "note": "", "made_at": 1765900000,
            "used": {"tickets": 3, "value": 150.0, "orders": 1, "held": 3},
            "left": {"tickets": null, "value": 350.0}, "closed": null}"""))
        assertNotNull(c)
        assertEquals(5000L, c.value, "euros become cents")
        assertEquals(50000L, c.maxValue)
        assertEquals(15000L, c.usedValue)
        assertEquals(listOf("2026-j5l6m3:b6d3db"), c.tickets)
        assertEquals("Active", c.stateWord)
        assertEquals("€50 off", c.offWords)
        assertEquals(0.3f, c.limitFraction)
        assertFalse(c.ended)
        // read back through the same parser (the kept copy)
        assertEquals(c, HostCodes.parse(HostCodes.json(c)))
    }

    @Test
    fun refusesWhatIsNoCode() {
        assertNull(HostCodes.parse(json("""{"code": "SUMMER25", "kind": "percent", "value": 120}""")), "over 100%")
        assertNull(HostCodes.parse(json("""{"code": "SUMMER25", "kind": "free", "value": 10}""")), "unknown kind")
        assertNull(HostCodes.parse(json("""{"code": "summer 25", "kind": "percent", "value": 10}""")), "not a code")
        assertNull(HostCodes.parse(json("""{"code": "SUMMER25", "kind": "amount", "value": true}""")), "a boolean is no amount")
        val l = HostCodes.list(json("""{"codes": [{"code": "A1234", "kind": "percent", "value": 10}, {"code": "A1234", "kind": "percent", "value": 20}, {"x": 1}]}"""))
        assertEquals(1, l.size, "one per code, the first")
        assertEquals(10L, l[0].value)
    }

    @Test
    fun usesNeverShowAnAddressOrAKey() {
        val d = HostCodes.detail(json("""{"code": "SUMMER25", "kind": "percent", "value": 25, "uses": [
            {"name": "Lina  Moreau", "tickets": 2, "state": "paid", "at": 1765901000},
            {"name": "ana@example.org", "tickets": 1, "state": "held", "at": 1765902000},
            {"name": "${"a".repeat(64)}", "tickets": 1, "state": "paid", "at": 1}]}"""))!!
        assertEquals(listOf("Lina Moreau", "Somebody", "Somebody"), d.uses.map { it.name })
        assertTrue(d.uses[1].held)
        assertEquals("1 ticket · waiting for payment", HostCodes.useLine(d.uses[1], utc))
        assertEquals("2 tickets · Mon 14 Dec", HostCodes.useLine(d.uses[0].copy(at = 1797206400), utc))
    }

    @Test
    fun aCodeIsFiveToThirtyTwo() {
        assertEquals("MILLFRIENDS", HostCodes.norm(" mill friends "))
        assertTrue(HostCodes.valid("MILLFRIENDS"))
        assertTrue(HostCodes.valid("K7QM-2HXP-9RTA"))
        assertFalse(HostCodes.valid("ABCD"), "too short to guess")
        assertFalse(HostCodes.valid("-ABCDE"), "never a dash first")
        assertFalse(HostCodes.valid("A".repeat(33)))
        val made = HostCodes.make(Random(1))
        assertTrue(Regex("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$").matches(made), made)
        assertTrue(HostCodes.valid(made))
    }

    @Test
    fun theDraftIsReadyOnlyWithACodeAndAValue() {
        val now = 1_800_000_000L
        var d = CodeDraft()
        assertFalse(d.ready(now))
        d = d.copy(code = "millfriends")
        assertFalse(d.ready(now), "no value")
        d = d.copy(value = "15")
        assertTrue(d.ready(now))
        assertFalse(d.copy(value = "101").ready(now))
        assertFalse(d.copy(maxTickets = "0").ready(now))
        assertFalse(d.copy(tickets = emptyList()).ready(now), "chosen tickets, none chosen")
        assertFalse(d.copy(expiresAt = now - 1).ready(now), "the end is past")
        assertFalse(d.copy(expiresAt = now + 6 * 366 * 86400L).ready(now), "more than five years ahead")
        val b = d.copy(maxTickets = "20", expiresAt = now + 86400, tickets = listOf("2026-mill:stay")).body("k3j", now)!!
        assertEquals("MILLFRIENDS", b["code"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(15L), b["value"])
        assertEquals("20", b["max_tickets"]!!.jsonPrimitive.content)
        assertEquals("k3j", b["client_id"]!!.jsonPrimitive.content)
        assertEquals(1, b["tickets"]!!.jsonArray.size)
        assertNull(b["max_value"], "no limit: not sent")
        val a = CodeDraft(code = "KITCHENCREW", kind = "amount", value = "12,50", maxValue = "200").body("x", now)!!
        assertEquals("12.50", a["value"]!!.jsonPrimitive.content, "euros, as prices are typed")
        assertEquals("200", a["max_value"]!!.jsonPrimitive.content)
        assertNull(a["tickets"], "all tickets: none named")
    }

    @Test
    fun cents() {
        assertEquals(1250L, HostCodes.cents("12.5"))
        assertEquals(1250L, HostCodes.cents("12,50"))
        assertNull(HostCodes.cents("12.505"))
        assertNull(HostCodes.cents("-1"))
        assertEquals("12.50", HostCodes.euros(1250))
        assertEquals("50", HostCodes.euros(5000))
        assertEquals("€15", HostCodes.money(1500, "EUR", short = true))
        assertEquals("€8.00", HostCodes.money(800, "EUR"))
        assertEquals("−€8.00", HostCodes.money(-800, "EUR"))
        assertEquals("8.00 GBP", HostCodes.money(800, "GBP"))
        assertEquals(400L, HostCodes.off("percent", 10, 4000))
        assertEquals(1500L, HostCodes.off("amount", 2000, 1500), "never more than the price")
    }

    @Test
    fun theBoardsWords() {
        val day = 86400L
        val now = 1_800_000_000L
        val titles = mapOf("e:stay" to "Stay", "e:day" to "Day visit")
        val n = EventCode("NEIGHBOUR10", "percent", 10, maxTickets = 30, usedTickets = 7, expiresAt = 1799625540)
        assertEquals("10% off · All tickets", HostCodes.offLine(n, titles))
        assertEquals("7 of 30 tickets · until 10 Jan, 23:59", HostCodes.limits(n, utc))
        val e = EventCode("EARLYMILL", "percent", 20, tickets = listOf("e:stay"), maxValue = 20000, usedValue = 9600)
        assertEquals("20% off · Stay", HostCodes.offLine(e, titles))
        assertEquals("€96 of €200 given", HostCodes.limits(e, utc))
        val k = EventCode("KITCHENCREW", "amount", 1500, "EUR", tickets = listOf("e:stay", "e:day"), closed = "used_up")
        assertEquals("€15 off · Stay, Day visit", HostCodes.offLine(k, titles))
        assertEquals("Used up", k.stateWord)
        assertTrue(k.ended)
        val a = EventCode("AUTUMN5", "amount", 500, "EUR", expiresAt = 1796083140, closed = "expired")
        assertEquals("Ended 30 Nov, 23:59", HostCodes.limits(a, utc))
        assertTrue(EventCode("X1234", "percent", 5, closed = "paused").paused)
        assertFalse(EventCode("X1234", "percent", 5, closed = "paused").ended, "paused stays with the active ones")
        assertEquals("24 days", HostCodes.timeLeft(now + 24 * day - 60, now))
        assertEquals("5 hours", HostCodes.timeLeft(now + 5 * 3600, now))
        assertEquals("Ended", HostCodes.timeLeft(now, now))
        assertEquals("Only the hosts see these: Sam Rivera and Ana Silva.", HostCodes.hostsLine(listOf("Sam Rivera", "Ana Silva")))
        assertEquals("Only the hosts see these: A, B and C.", HostCodes.hostsLine(listOf("A", "B", "C")))
        assertEquals("Nobody can use it any more. The 4 orders that used it keep their price, and it stays in their receipts. " +
            "To stop it for a while instead, pause it.", HostCodes.deleteLine(4))
        assertEquals("Who used it · 4 orders", HostCodes.usesTitle(4))
        assertEquals("Stay €40 → €34 · Day visit €15 → €12.75",
            HostCodes.preview("percent", 15, listOf("Stay" to Price("40", "EUR"), "Day visit" to Price("15", "EUR"))))
    }

    @Test
    fun theDemosUsesAddUpToEachCodesOrders() {
        val now = 1_800_000_000L
        for (c in HostCodes.demoCodes(listOf("e:stay", "e:day"), "a".repeat(64), now)) {
            val uses = HostCodes.demoUses(c, now)
            assertEquals(c.orders.toInt(), uses.size, c.code)
            if (c.code != "NEIGHBOUR10") assertEquals(c.usedTickets, uses.sumOf { it.tickets }, c.code)
            assertEquals(c.usedValue, uses.sumOf { it.off ?: 0 }, c.code + ": the amounts per use add up to used.value")
        }
    }

    @Test
    fun aUseSaysWhatTheCodeTookOff() {
        // server 58b53fe: `off` per use, in the code's used.value terms (euros on the wire)
        val u = HostCodes.use(kotlinx.serialization.json.Json.parseToJsonElement("""{"name": "Lina Moreau", "tickets": 2, "state": "paid", "at": 1765901000, "off": "8.00"}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(800L, u.off)
        val n = HostCodes.use(kotlinx.serialization.json.Json.parseToJsonElement("""{"name": "Ben", "tickets": 1, "at": 1, "off": 12.5}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(1250L, n.off)
        val old = HostCodes.use(kotlinx.serialization.json.Json.parseToJsonElement("""{"name": "Ben", "tickets": 1, "at": 1}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(null, old.off, "an older belfry says nothing: no amount shown")
        val pct = EventCode("NEIGHBOUR10", "percent", 10)
        assertEquals("€8.00", HostCodes.useOff(800, pct))
    }
}
