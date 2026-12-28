package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.Tag
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Saving an event or a ticket again loses nothing the form doesn't know (belfry and osv, 24 Dec 2026). */
class KeepTagsTest {
    private val alice = "a".repeat(64)
    private val d = "abc123"
    private val g = "ev-$d"
    private val t0 = 1_793_000_000L
    private var n = 0

    private fun ev(at: Long, kind: Int, content: String, tags: List<Tag>): Event = Event((++n).toString(16).padStart(64, '0'), alice, at, kind, tags, content)
    private fun world(events: List<Event>) = World(events, emptyList(), WorldContext(me = alice, domain = "example.org", communityName = "Example", zone = ZoneId.of("Asia/Tokyo")))

    /** As the web and the belfry leave it: things this app has no field for, some with elements it doesn't write. */
    private val rich: List<Tag> = listOf(
        listOf("d", d), listOf("title", "Garden day"), listOf("h", g, "wss://g"), listOf("visibility", "public"),
        listOf("start", "${t0 + 86400}"), listOf("start_tzid", "Europe/Brussels"), listOf("end", "${t0 + 90000}"), listOf("end_tzid", "Europe/Brussels"),
        listOf("location", "The garden", "gate B"), listOf("location", "https://maps.example/x"),
        listOf("r", "https://call.example/a"), listOf("r", "https://doc.example/b"),
        listOf("a", "31923:$alice:parent", "", "parent"), listOf("image", "https://f.example/1.jpg", "alt"), listOf("future", "x", "y"),
        listOf("p", "b".repeat(64), "", "invited"), listOf("client", "belfry-chat"), listOf("notify", "1"), listOf("changed", "start"),
    )
    private fun chat() = ev(t0, 9007, "", listOf(listOf("h", g)))
    private fun event(tags: List<Tag> = rich, words: String = "We plant beans.\n") = world(listOf(chat(), ev(t0 + 1, 31923, words, tags))).calendar.single()
    private val said = setOf("client", "notify", "changed")
    private fun form(e: CalEvent) = Meetings.formOf(e, "Asia/Tokyo")
    /** A group's 9002 says again what this app doesn't know, whole and in every edit; the relay's newest copy counts. */
    @Test
    fun aGroupsSettingsKeepWhatIsNotKnown() {
        val unknown = listOf(listOf("expenses", "everyone", "EUR"), listOf("join", "apply", "Which Sunday?"), listOf("history", "share"), listOf("x"), listOf("x", "2", "", "3"))
        fun group(id: String, vararg more: List<String>) = World(listOf(
            ev(10, 39002, "", listOf(listOf("d", id), listOf("p", "me"))),
            ev(10, 39000, "", listOf(listOf("d", id), listOf("name", "Old"), listOf("expenses", "off", "USD"))),
            ev(20, 39000, "", listOf(listOf("d", id), listOf("-"), listOf("name", "Soup"), listOf("about", "a"), listOf("t", "food")) + more.toList() + unknown),
            ev(30, 9002, "", listOf(listOf("h", id), listOf("name", "Soup"), listOf("about", "a"), listOf("t", "food")) + more.toList()), // (another phone's, from before)
        ), emptyList(), WorldContext(me = "me")).group(id)!!
        for (g in listOf(group("pod-soup", listOf("closed"), listOf("private")), group("pod-soup", listOf("open"), listOf("public")), group("roof", listOf("open")))) {
            assertEquals(unknown, g.kept)
            for (d in listOf(Actions.groupMeta(g, name = "Soups"), Actions.archive(g, true), Actions.groupMeta(g, closed = true, prompt = "Why?"), Actions.groupMeta(g, tagsNew = emptyList()))) {
                assertEquals(unknown, d.tags.filter { it[0] in setOf("expenses", "join", "history", "x") }, d.tags.toString())
                assertEquals(1, d.tags.count { it[0] == "name" })
                assertTrue(d.tags.none { it[0] == "-" || it[0] == "d" })
            }
        }
    }

    /** The two edits of an event that write its group's settings too: its name, and a ticket that takes applications. */
    @Test
    fun anEventsGroupKeepsThemToo() {
        val setting = listOf("expenses", "everyone", "EUR")
        val w = world(listOf(chat(), ev(t0, 39000, "", listOf(listOf("d", g), listOf("name", "Garden day"), listOf("about", ""), listOf("open"), setting)), ev(t0 + 1, 31923, "We plant beans.", rich)))
        val e = w.calendar.single()
        val renamed = EventActions.edit(e, form(e).copy(title = "Garden evening"), w.group(g), "wss://g").single { it.kind == 9002 }
        assertTrue(setting in renamed.tags && listOf("name", "Garden evening") in renamed.tags)
        val closing = EventActions.saveTicket(e, TicketForm(null, "Speaker", closed = true, prompt = "Why?"), w.tickets(e), w.group(g), "wss://m").single { it.kind == 9002 }
        assertTrue(setting in closing.tags && listOf("closed") in closing.tags)
    }

    /** A closed event renamed or given another cover stays closed at the relay; what the relay's newest copy says is what counts. */
    @Test
    fun anEventsNameAndCoverSayWhoMayComeIn() {
        fun draft(vararg says: List<String>, change: (EventForm) -> EventForm): List<Tag> {
            val w = world(listOf(chat(), ev(t0, 9002, "", listOf(listOf("h", g), listOf("name", "Garden day"), listOf("closed"))), ev(t0, 39002, "", listOf(listOf("d", g), listOf("p", alice))),
                ev(t0 + 5, 39000, "", listOf(listOf("d", g), listOf("name", "Garden day"), listOf("about", "")) + says), ev(t0 + 1, 31923, "We plant beans.", rich)))
            val e = w.calendar.single()
            return EventActions.edit(e, change(form(e)), w.group(g), "wss://g").single { it.kind == 9002 }.tags
        }
        for (change in listOf<(EventForm) -> EventForm>({ it.copy(title = "Garden evening") }, { it.copy(cover = "https://f.example/2.jpg") })) {
            fun access(vararg says: List<String>) = draft(*says, change = change).filter { it[0] in setOf("open", "closed", "public", "private", "prompt") }
            assertEquals(listOf(listOf("closed")), access(listOf("closed")))
            assertEquals(listOf(listOf("closed"), listOf("prompt", "Why?")), access(listOf("closed"), listOf("prompt", "Why?")))
            assertEquals(listOf(listOf("closed"), listOf("private")), access(listOf("closed"), listOf("private")))
            assertEquals(listOf(listOf("open")), access(listOf("open")))
            assertEquals(listOf(listOf("open")), access(), "the relay's copy says neither: it is open there, whatever was said before")
        }
    }

    private fun save(e: CalEvent, f: (EventForm) -> EventForm) = EventActions.edit(e, f(form(e)), null, "wss://g").first { it.kind == 31923 || it.kind == 31922 }

    @Test
    fun savedUntouchedNothingChanges() {
        val v = save(event()) { it.copy(description = it.description.trim()) }
        assertEquals(rich.filter { it[0] !in said }, v.tags)
        assertEquals("We plant beans.\n", v.content, "the words byte for byte")
    }

    @Test
    fun onlyWhatChangedChangesAndInItsPlace() {
        val v = save(event()) { it.copy(title = "Garden day 2", location = "The shed", online = "https://call.example/new") }
        val want = rich.filter { it[0] !in said }.map {
            when (it) {
                rich[1] -> listOf("title", "Garden day 2")
                rich[8] -> listOf("location", "The shed")
                rich[10] -> listOf("r", "https://call.example/new")
                else -> it
            }
        }
        assertEquals(want, v.tags)
        // emptied: only the one the form shows goes
        val w = save(event()) { it.copy(online = "", location = "") }
        assertEquals(listOf(rich[11]), w.tags.filter { it[0] == "r" })
        assertEquals(listOf(rich[9]), w.tags.filter { it[0] == "location" })
    }

    @Test
    fun itsTimeZoneOrHavingNoneStays() {
        val moved = save(event()) { it.copy(start = it.start + 3600) }
        assertEquals("${t0 + 90000}", moved.tags.first { it[0] == "start" }[1])
        assertEquals("Europe/Brussels", moved.tags.first { it[0] == "start_tzid" }[1], "not the phone's")
        val bare = rich.filter { it[0] !in setOf("start_tzid", "end_tzid", "end") }
        val v = save(event(bare)) { it.copy(start = it.start + 3600, title = "Later") }
        assertTrue(v.tags.none { it[0] == "start_tzid" || it[0] == "end" || it[0] == "end_tzid" }, "no zone and no end added: ${v.tags}")
        // timed to all day: the zone of a time goes with the time
        val day = save(event()) { it.copy(allDay = true, startDate = "2026-11-01", endDate = null) }
        assertEquals(31922, day.kind)
        assertEquals(listOf("start", "2026-11-01"), day.tags.first { it[0] == "start" })
        assertTrue(day.tags.none { it[0] == "start_tzid" || it[0] == "end" })
        assertTrue(rich[12] in day.tags && rich[14] in day.tags)
    }

    @Test
    fun cancelReopenAndInvitingMailNobodyAgain() {
        val e = event()
        val off = EventActions.setStatus(e, EventStatus.CANCELLED, "Rain").first { it.kind == 31923 }
        assertEquals(rich.filter { it[0] !in said } + listOf(listOf("status", "cancelled")), off.tags)
        val dead = world(listOf(chat(), ev(t0 + 2, 31923, e.description, off.tags))).calendar.single()
        assertEquals(1, save(dead) { it.copy(title = "Still off") }.tags.count { it == listOf("status", "cancelled") }, "an edit doesn't reopen it, nor say it twice")
        assertEquals(rich.filter { it[0] !in said }, EventActions.setStatus(dead, EventStatus.SCHEDULED).first { it.kind == 31923 }.tags)
        val carol = "c".repeat(64)
        val more = EventInvites.version(e, listOf(carol), null, "wss://g", "Asia/Tokyo").first { it.kind == 31923 }
        assertEquals(rich.filter { it[0] !in said } + listOf(listOf("p", carol, "", "invited")), more.tags)
    }

    @Test
    fun aTicketKeepsItsPricesAndWhatItNeeds() {
        val tags: List<Tag> = listOf(
            listOf("d", "$d:std"), listOf("a", "31923:$alice:$d", "wss://m"), listOf("h", g), listOf("title", "Standard"), listOf("t", "ticket"), listOf("t", "early"),
            listOf("position", "1"), listOf("price", "20", "EUR"), listOf("price_at", "25", "EUR", "", "1800000000"), listOf("vat", "21"),
            listOf("requires", "31923:$alice:parent", "wss://m", "std"), listOf("quantity", "40"), listOf("notify", "1"),
        )
        val w = world(listOf(chat(), ev(t0 + 1, 31923, "", rich), ev(t0 + 2, 30402, "", tags)))
        val e = w.calendar.single()
        val t = w.tickets(e).single { it.id == "std" }
        fun saved(f: (TicketForm) -> TicketForm) = EventActions.saveTicket(e, f(EventActions.formOf(t)), w.tickets(e), null, "wss://m").first { it.kind == 30402 }.tags
        assertEquals(tags.filter { it[0] != "notify" }, saved { it })
        assertEquals(tags.filter { it[0] != "notify" }.map { if (it[0] == "quantity") listOf("quantity", "50") else it }, saved { it.copy(quantity = "50") })
        // a new one has nothing to keep
        assertFalse(EventActions.saveTicket(e, TicketForm(title = "Other", position = 2), w.tickets(e), null, "wss://m", newId = "x").first().tags.any { it[0] == "price" })
    }
}
