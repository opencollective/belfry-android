package sh.belfry.app

import androidx.compose.ui.test.assert
import sh.belfry.core.model.showsMyTicket
import sh.belfry.core.model.eventRole
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.CoHostSheet
import sh.belfry.app.ui.cards.CreateEventScreen
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.onAllNodesWithText
import sh.belfry.core.model.meetingSuggestions
import sh.belfry.core.model.attendance
import sh.belfry.core.model.Named
import sh.belfry.core.model.Meetings
import sh.belfry.core.model.eventByLink
import sh.belfry.core.model.meetingPeople
import sh.belfry.core.model.MeetingForm
import sh.belfry.app.ui.cards.EventHandoff
import sh.belfry.app.ui.cards.CreateMeetingScreen
import sh.belfry.app.ui.cards.EventCardView
import sh.belfry.app.ui.cards.EventRefCard
import sh.belfry.core.model.EventRef
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.cards.EventsScreen
import sh.belfry.app.ui.cards.GuestListSheet
import sh.belfry.app.ui.cards.TakeSheet
import sh.belfry.app.ui.cards.TicketsSheet
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.tickets

/** Belfry events in demo mode: screenshots, and the one-tap rules (join, apply, admit fire once). */
class EventsTest : DemoShots() {
    private val swap: CalEvent get() = world.calendar.first { it.d == Demo.SWAP_D }
    private val repair: CalEvent get() = world.calendar.first { it.d == Demo.REPAIR_D }

    private fun tap(tag: String) {
        try {
            if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithTag(tag).performClick()
        } catch (e: AssertionError) {
            // gone between the check and the tap
        }
    }

    private fun field(tag: String) = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)))

    private fun mine(kind: Int, pred: (sh.belfry.core.nostr.Event) -> Boolean = { true }): Int = world.all.count { it.kind == kind && it.pubkey == session.me && pred(it) }

    // ---- screenshots -------------------------------------------------------------------------------

    @Test
    fun eventsUpcoming() = demoShot("events-upcoming") { EventsScreen(null) }

    @Test
    fun eventsHosting() = demoShot("events-hosting") { EventsScreen(null, initialTab = 2) }

    @Test
    fun eventOpenToAll() = demoShot("event-new-open") { EventScreen(swap.coord) }

    @Test
    fun eventByLink() = demoShot("event-new-by-link") { EventScreen(Demo.SWAP_SLUG) }

    @Test
    fun eventIHost() = demoShot("event-new-host") { EventScreen(repair.coord) }

    @Test
    fun eventGuestList() = demoScreenShot("event-guest-list") {
        EventScreen(repair.coord)
        GuestListSheet(repair) {}
    }

    @Test
    fun eventTakeSheet() {
        val e = repair
        val t = world.tickets(e).single()
        demoScreenShot("event-apply-sheet") {
            EventScreen(e.coord)
            TakeSheet(e, listOf(t), world.eventPeople(e), t, {}, {})
        }
    }

    @Test
    fun eventTicketsSheet() = demoScreenShot("event-tickets-sheet") {
        EventScreen(repair.coord)
        TicketsSheet(repair) {}
    }

    @Test
    fun eventCoHostSheet() = demoScreenShot("event-cohost-sheet") {
        EventScreen(repair.coord)
        CoHostSheet(repair) {}
    }

    @Test
    fun eventCardsInTheFeed() = demoShot("event-cards-feed") { ChannelScreen(Demo.GARDEN) }

    @Test
    fun eventChat() = demoShot("event-chat-bar") { ChannelScreen("ev-" + Demo.REPAIR_D) }

    @Test
    fun eventCards() = demoShot("event-cards") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EventCardView(swap, null)
            EventCardView(repair, null)
        }
    }

    @Test
    fun newEventForm() = demoShot("event-form-new") { CreateEventScreen(Routes.NO_CHANNEL) }

    @Test
    fun editEventForm() = demoShot("event-form-edit") { CreateEventScreen(Routes.NO_CHANNEL, edit = repair.coord) }

    // ---- behaviour ---------------------------------------------------------------------------------

    @Test
    fun goingOnACardFiresOnce() {
        started()
        val e = swap
        val before = mine(31925) { it.tags.any { t -> t.size >= 2 && t[0] == "a" && t[1] == e.coord } }
        compose.setContent { BelfryTheme { InDemo { EventRefCard(EventRef(coord = e.coord)) } } }
        tap("card-going")
        tap("card-going")
        tap("card-maybe")
        compose.waitUntil(10_000) { world.calendar.first { it.d == Demo.SWAP_D }.rsvps[session.me] != null }
        settle()
        assertEquals("one tap, one answer", before + 1, mine(31925) { it.tags.any { t -> t.size >= 2 && t[0] == "a" && t[1] == e.coord } })
    }

    @Test
    fun rsvpOnTheEventLineFiresOnce() {
        started()
        val e = swap
        val before = mine(31925)
        compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }
        tap("line-rsvp")
        tap("line-rsvp")
        tap("rsvp-accepted")
        compose.waitUntil(10_000) { world.calendar.first { it.d == Demo.SWAP_D }.rsvps[session.me] != null }
        settle()
        assertEquals(before + 1, mine(31925))
    }

    @Test
    fun applyingSendsOneApplication() {
        started()
        val e = repair
        val t = world.tickets(e).single()
        val before = mine(9021)
        val apps = session.events.applications
        compose.setContent { BelfryTheme { InDemo { TakeSheet(e, listOf(t), world.eventPeople(e), t, {}, {}) } } }
        field("take-answer").performTextInput("I can fix lamps.")
        tap("take-submit")
        tap("take-submit")
        tap("take-submit")
        compose.waitUntil(10_000) { apps.demo.values.any { it.pubkey == session.me && it.eventD == e.d } }
        settle()
        // EV-77 (the lead 2026-12-15): the application goes to the belfry with its answer; nothing in the event's chat
        val mineAt = apps.demo.values.filter { it.pubkey == session.me && it.eventD == e.d }
        assertEquals("one tap, one application", 1, mineAt.size)
        assertEquals("I can fix lamps.", mineAt[0].answer)
        assertEquals(t.d, mineAt[0].ticketD)
        assertEquals("no 9021 of mine", before, mine(9021))
        assertEquals(sh.belfry.core.model.AppState.PENDING, apps.mineFor(e.d)?.state)
    }

    @Test
    fun admitFiresOnceAndDeclineIsLockedWithIt() {
        started()
        val e = repair
        val sam = Demo.sam.pubkey
        fun forSam(k: Int) = world.all.count { it.kind == k && it.tags.any { t -> t.size >= 2 && t[0] == "p" && t[1] == sam } }
        fun decisions() = forSam(9000) + forSam(9001)
        val before = decisions()
        val mine9000 = mine(9000)
        compose.setContent { BelfryTheme { InDemo { GuestListSheet(repair) {} } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("approve-" + sam.take(8)).fetchSemanticsNodes().isNotEmpty() }
        tap("approve-" + sam.take(8))
        tap("approve-" + sam.take(8))
        tap("decline-" + sam.take(8))
        compose.waitUntil(10_000) { world.eventPeople(world.calendar.first { it.d == Demo.REPAIR_D }).holders.containsKey(sam) }
        settle()
        assertEquals("one tap, one decision", before + 1, decisions())
        // through the belfry (POST /decide; the demo's belfry signs it), never my own 9000
        assertEquals("no 9000 of mine", mine9000, mine(9000))
        val admitted = world.all.last { it.kind == 9000 && it.tags.any { t -> t.size >= 2 && t[0] == "p" && t[1] == sam } }
        assertTrue(admitted.tags.contains(listOf("ticket", "${Demo.REPAIR_D}:app")))
    }

    @Test
    fun aNewEventFromAChannelPutsItsUrlInTheComposer() {
        started()
        compose.setContent { BelfryTheme { InDemo { CreateEventScreen(Demo.KITCHEN) } } }
        field("event-title").performTextInput("Soup night")
        compose.onNodeWithTag("create-submit").performScrollTo()
        tap("create-submit")
        tap("create-submit")
        compose.waitUntil(10_000) { world.calendar.any { it.title == "Soup night" } }
        settle()
        assertEquals("one event", 1, world.calendar.count { it.title == "Soup night" })
        val e = world.calendar.first { it.title == "Soup night" }
        assertTrue(e.isNew && session.me in e.hosts)
        assertEquals("soup-night", e.slug)
        assertEquals(null, world.messages(Demo.KITCHEN).firstOrNull { it.text.contains("/events/") })
        assertEquals("https://${Demo.DOMAIN}/events/soup-night", sh.belfry.app.ui.cards.EventHandoff.take(Demo.KITCHEN))
    }

    // ---- meetings (web 2026-11-12) ---------------------------------------------------------------------

    /** A meeting made in the demo: two members, one person by name (her account is mine to hand over). */
    private fun aMeeting(start: Long = NOW + 2 * 3600): CalEvent {
        started()
        val people = world.people.map { it.first }.filter { it != session.me }.take(2)
        val d = runBlocking {
            session.events.createMeeting(Demo.GARDEN, MeetingForm("Plan the garden day", people, listOf(Named("Ines Duarte", null)), start, 45, "The shed", "", "UTC"))
        }
        repeat(200) {
            settle()
            val e = world.calendar.firstOrNull { it.d == d }
            if (e != null && e.invited.size == 3 && !world.isPending(e.ev.id)) return e
            Thread.sleep(25)
        }
        error("the meeting never showed")
    }

    @Test
    fun meetingForm() = demoShot("meeting-new") { CreateMeetingScreen(Demo.GARDEN) }

    @Test
    fun meetingPage() {
        val e = aMeeting()
        runBlocking { session.events.checkIn(e, e.invited.first(), true) }
        var tries = 0
        while (world.attendance(e).isEmpty() && tries++ < 200) { settle(); Thread.sleep(25) }
        // it opens mid: who comes (invited, confirmed, checked in) over its chat
        demoShot("meeting-page") { EventScreen(e.coord) }
    }

    /** Pulled down: the people with their status; before it starts a host can only take someone off. */
    @Test
    fun meetingFullBefore() {
        val e = aMeeting()
        demoShot("meeting-full-before", act = { compose.onNodeWithTag("event-more-level").performClick() }) { EventScreen(e.coord) }
    }

    /** Started: Check in per person, one checked in. */
    @Test
    fun meetingFullStarted() {
        val e = aMeeting(NOW - 300)
        runBlocking { session.events.checkIn(e, e.invited.first(), true) }
        var tries = 0
        while (world.attendance(e).isEmpty() && tries++ < 200) { settle(); Thread.sleep(25) }
        demoShot("meeting-full-started", act = { compose.onNodeWithTag("event-more-level").performClick() }) { EventScreen(e.coord) }
    }

    @Test
    fun aMeetingOpensMidWithNoTicketAndGoesUpAndDown() {
        val e = aMeeting()
        compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }
        compose.onNodeWithTag("event-screen-half").assertExists()
        compose.onNodeWithTag("meeting-faces").assertExists()
        compose.onNodeWithTag("event-ticket").assertDoesNotExist()
        tap("event-more-level")
        compose.onNodeWithTag("event-screen-full").assertExists()
        compose.onNodeWithTag("event-ticket").assertDoesNotExist()
        // back up: mid, then all the way
        tap("event-less")
        compose.onNodeWithTag("event-screen-half").assertExists()
        tap("event-less")
        compose.onNodeWithTag("event-screen-up").assertExists()
    }

    @Test
    fun aHostTakesSomeoneOffBeforeItStarts() {
        val e = aMeeting()
        val who = e.invited.first()
        compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }
        tap("event-more-level")
        // not started: no check-in, a remove icon (never for the person who made it)
        compose.onNodeWithTag("meet-check-" + who.take(8)).assertDoesNotExist()
        compose.onNodeWithTag("meet-remove-" + session.me.take(8)).assertDoesNotExist()
        compose.onNodeWithTag("meet-remove-" + who.take(8)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("meet-remove-ok").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("meet-remove-ok").performClick()
        compose.waitUntil(10_000) { settle(); world.calendar.first { it.d == e.d }.let { who !in it.invited && who !in world.meetingPeople(it) } }
        assertEquals(1, world.all.count { it.kind == 9001 && it.tag("h") == e.groupId && it.tag("p") == who })
    }

    @Test
    fun aMeetingIsMadeFromTheFormOnce() {
        started()
        val before = world.calendar.count { it.meeting }
        compose.setContent { BelfryTheme { InDemo { CreateMeetingScreen(Demo.GARDEN) } } }
        val someone = world.meetingSuggestions(Demo.GARDEN, NOW).first()
        field("meet-topic").performTextInput("Plan the garden day")
        compose.onNodeWithTag("meet-face-" + someone.take(8)).performScrollTo().performClick()
        compose.onNodeWithTag("create-submit").performScrollTo().performClick()
        tap("create-submit")
        tap("create-submit")
        compose.waitUntil(10_000) { world.calendar.count { it.meeting } == before + 1 }
        settle()
        assertEquals("one tap, one meeting", before + 1, world.calendar.count { it.meeting })
        val e = world.calendar.first { it.meeting }
        assertEquals(listOf(someone), e.invited)
        assertEquals(Demo.GARDEN, e.madeIn)
        // its chat is closed and the person invited was put in it
        assertEquals(1, world.all.count { it.kind == 9000 && it.tag("h") == e.groupId && it.tag("p") == someone })
        // its URL is sent in the channel it was made from (once), and the form is left
        compose.waitUntil(5_000) { world.all.any { it.kind == 9 && it.tag("h") == Demo.GARDEN && it.content.contains("/events/" + e.d) } }
        settle()
        assertEquals(1, world.all.count { it.kind == 9 && it.tag("h") == Demo.GARDEN && it.content.contains("/events/" + e.d) })
        assertTrue(nav.went.contains("<back>"))
        assertEquals(null, EventHandoff.pending)
    }

    @Test
    fun aHostChecksSomeoneIn() {
        val e = aMeeting(NOW - 300)
        val who = e.invited.first()
        compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }
        tap("event-more-level")
        val tag = "meet-check-" + who.take(8)
        // (a second tap once the first is sent is a new answer: it would mark them not there again)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitUntil(10_000) { world.attendance(e)[who] == true }
        settle()
        assertEquals("one tap, one mark", 1, world.all.count { x -> x.kind == 1985 && x.tags.any { it.size >= 2 && it[0] == "L" && it[1] == Meetings.ATTENDANCE_NS } })
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Checked in").fetchSemanticsNodes().isNotEmpty() }
    }

    // ---- the event page, second pass (SPEC 19.65) ---------------------------------------------------

    /** A festival of three whole days, public, made by me: nothing said in its chat yet. */
    private fun aFestival(): CalEvent {
        started()
        val d = runBlocking {
            session.events.create(sh.belfry.core.model.EventForm(
                title = "Harvest festival", description = "Three days in the orchard.", allDay = true,
                start = NOW + 2 * 86400, end = NOW + 4 * 86400, startDate = "2026-11-12", endDate = "2026-11-14",
                location = "The orchard", visibility = sh.belfry.core.model.Visibility.PUBLIC,
            ))
        }
        repeat(200) {
            settle()
            val e = world.eventByLink(d)
            if (e != null && world.group(e.groupId) != null && !world.isPending(e.ev.id)) return e
            Thread.sleep(25)
        }
        error("the festival never showed")
    }

    /** Fully pulled down, the event's top scrolls (the lead's check, 2026-11-25: the web's didn't). */
    @Test
    fun theFullEventTopScrolls() {
        val e = aFestival()
        compose.setContent { BelfryTheme { InDemo { EventScreen(e.coord) } } }
        tap("event-more-level")
        compose.onNodeWithTag("event-screen-full").assertExists()
        compose.onNodeWithTag("event-top-scroll").assert(androidx.compose.ui.test.hasScrollAction())
    }

    /** "Hide 'Show my ticket' for hosts on their own event" (Xavier, 2026-11-24): its maker never gets it; someone else's event keeps it. */
    @Test
    fun theHostHasNoTicketToShow() {
        val mine = aFestival()
        assertTrue("I made it", mine.creator == world.me)
        assertTrue("no ticket for its host", !world.showsMyTicket(mine))
        val theirs = world.calendar.first { it.creator != world.me && !it.meeting && world.eventRole(it, world.me) == sh.belfry.core.model.EventRole.ATTENDEE }
        assertTrue("a guest of someone else's event keeps it", world.showsMyTicket(theirs))
    }

    /** Mid: whole days over several days say their days (no "All day"); the empty chat is a short menu. */
    @Test
    fun festivalMidWithTheShortMenu() {
        val e = aFestival()
        demoShot("event-quick-menu") { EventScreen(e.coord) }
        compose.onNodeWithTag("event-screen-half").assertExists()
        assertTrue(compose.onAllNodesWithText("All day", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("→", substring = true).fetchSemanticsNodes().isNotEmpty())
        for (t in listOf("quick-copy", "quick-qr", "quick-page", "quick-cohost", "quick-invite")) compose.onNodeWithTag(t).assertExists()
    }

    /** Invite people: members only, searched and ticked, no roles. */
    @Test
    fun festivalInviteSheet() {
        val e = aFestival()
        val who = sh.belfry.core.model.EventInvites.candidates(world, e).first()
        demoScreenShot("event-invite", act = {
            compose.onNodeWithTag("quick-invite").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("invite-" + who.take(8)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("invite-" + who.take(8)).performClick()
        }) { EventScreen(e.coord) }
    }

    @Test
    fun invitingSaysItInTheChatAndOnTheEvent() {
        val e = aFestival()
        val who = sh.belfry.core.model.EventInvites.candidates(world, e).take(2)
        runBlocking { session.events.inviteTo(e, who) }
        var tries = 0
        while (tries++ < 200 && world.eventByLink(e.d)?.invited != who) { settle(); Thread.sleep(25) }
        val now = world.eventByLink(e.d)!!
        assertEquals(who, now.invited)
        assertEquals(1, world.all.count { it.kind == 9 && it.tag("h") == e.groupId && it.pubkey == session.me && it.content.startsWith("invited nostr:npub1") && it.tags.contains(listOf("invited", "event")) })
        // nobody was put in the chat, nobody got a role
        assertEquals(0, world.all.count { it.kind == 9000 && it.tag("h") == e.groupId && it.tag("p") in who })
        demoShot("event-invited-line") { EventScreen(e.coord) }
        compose.onNodeWithTag("invited-line").assertExists()
    }
}
