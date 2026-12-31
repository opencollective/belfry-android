package sh.belfry.app

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PanesText
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.CalendarDays
import sh.belfry.core.model.myTodos
import sh.belfry.core.model.onDay

/** The five places over all my communities (Xavier, 2026-12-25): everything first, one by the title or a held tab, each place its own choice. */
class PanesTest : TwoCommunities() {
    private val choices = PlaceChoices(null)
    private fun show(place: Place = Place.MESSAGES, both: Boolean = true) {
        val shell = ShellState().also { it.place = place }
        compose.setContent { BelfryTheme { if (both) InBoth { PanesScreen(shell, choices) } else InDemo { PanesScreen(shell, choices) } } }
        compose.waitForIdle()
    }
    private fun rows() = compose.onAllNodesWithTag("row-community", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun pick(id: String) { compose.onNodeWithTag("community-$id").performClick(); compose.waitForIdle() }

    @Test
    fun everythingFirstThenTheOneChosenFromTheTitle() {
        show()
        compose.onNodeWithText(PanesText.ALL).assertExists()
        assertTrue("rows say their community", rows() > 0)
        compose.onNodeWithText(PanesText.ALL).performClick()
        compose.onNodeWithTag("community-all").assertIsSelected()
        pick(other.accountId)
        // the name stays on top, only the line under it changes (Xavier, 2026-12-26)
        compose.onNodeWithTag("place-header").assert(hasText("Messages") and hasText(HILLTOP))
        compose.onAllNodesWithTag("place-caret", useUnmergedTree = true).assertCountEquals(1)
        assertEquals("one community: no row says it", 0, rows())
        assertEquals(other.accountId, choices[Place.MESSAGES])
        // another place keeps its own
        compose.onNodeWithTag("place-calendar").performClick()
        compose.onNodeWithText(PanesText.ALL).assertExists()
    }

    @Test
    fun aHeldTabChoosesToo() {
        show(Place.HOME)
        compose.onNodeWithTag("place-messages").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("community-menu").assertExists()
        compose.onNodeWithTag("today").assertExists() // holding doesn't open the place by itself
        pick(session.accountId)
        compose.onNodeWithTag("messages-place").assertExists()
        assertEquals(session.accountId, choices[Place.MESSAGES])
        assertEquals(null, choices[Place.HOME])
    }

    @Test
    fun aRowOpensInItsOwnCommunity() {
        show()
        compose.onNodeWithTag("messages-list").performScrollToNode(hasTestTag("conv-row") and hasText(HILLTOP, substring = true))
        compose.onAllNodes(hasTestTag("conv-row") and hasText(HILLTOP, substring = true)).onFirst().performClick()
        assertEquals(other.accountId, went.last().first)
    }

    /** The round plus in Messages: who is picked says the community, it never asks for one first. */
    @Test
    fun aMessageFromThePlusIsOfEveryCommunity() {
        show()
        compose.onNodeWithTag("plus").performClick()
        compose.onNodeWithTag("plus-sheet").assertExists()
        compose.onAllNodesWithTag("which-community").assertCountEquals(0)
        compose.onNodeWithTag("plus-somebody").performScrollTo().performClick()
        compose.onNodeWithTag("plus-people-more").performClick()
        assertEquals(Routes.NEW_CONVERSATION, went.last().second)
    }

    @Test
    fun whatBelongsToOneCommunityAsksWhichFirst() {
        show(Place.HOME)
        compose.onNodeWithTag("today-search").performClick()
        compose.onNodeWithText("Search in which community?").assertExists()
        compose.onNodeWithTag("in-community-" + other.accountId).performClick()
        compose.waitForIdle()
        assertEquals(other.accountId to Routes.search(), went.last())
        assertEquals("offered first next time", other.accountId, choices.last)
    }

    /** Past events are behind one community's calendar, never the one of all. */
    @Test
    fun oneCommunitysCalendarOpensAllItsEvents() {
        choices[Place.CALENDAR] = other.accountId
        show(Place.CALENDAR)
        compose.onNodeWithTag("calendar-list").performScrollToNode(hasTestTag("calendar-all"))
        compose.onNodeWithTag("calendar-all").performClick()
        assertEquals(other.accountId to Routes.events(), went.last())
    }

    @Test
    fun oneChosenIsNotAskedAgain() {
        choices[Place.HOME] = other.accountId
        show(Place.HOME)
        compose.onNodeWithTag("today-search").performClick()
        compose.onAllNodesWithTag("which-community").assertCountEquals(0)
        assertEquals(other.accountId to Routes.search(), went.last())
    }

    @Test
    fun withOneCommunityNoneOfItShows() {
        show(both = false)
        compose.onAllNodesWithTag("place-header").assertCountEquals(0)
        assertEquals(0, rows())
        compose.onNodeWithTag("place-messages").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodesWithTag("community-menu").assertCountEquals(0)
    }

    @Test
    fun aChoiceWhoseAccountIsGoneShowsEverything() {
        choices[Place.MESSAGES] = "gone@nowhere.example"
        show()
        compose.onNodeWithText(PanesText.ALL).assertExists()
    }

    @Test
    fun everyPlaceShowsBoth() {
        show(Place.HOME)
        for (p in listOf("place-home", "place-calendar", "place-groups", "place-messages", "messages-contacts", "place-town")) {
            compose.onNodeWithTag(p).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(PanesText.ALL).assertExists()
        }
        // Town mixes both towns; every channel of both is one tap away
        compose.onNodeWithTag("town-feed").assertExists()
        compose.onNodeWithTag("town-all-channels").performScrollTo().performClick()
        assertEquals(Routes.ALL_CHANNELS, went.last().second)
    }

    private fun tabNumber(place: String): Int = compose.onNodeWithTag("place-$place").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)?.substringBefore(" new")?.toIntOrNull() ?: 0
    private fun menuNumber(id: String): Int = compose.onNodeWithTag("community-$id").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)?.substringBefore(" new")?.toIntOrNull() ?: 0

    /** One way of counting (the lead, 2026-12-26): a tab says the sum of its communities, whatever is chosen, and the list of communities the parts. */
    @Test
    fun aTabsNumberIsTheSumOfItsCommunities() {
        show(Place.HOME)
        for (p in listOf("home", "messages")) {
            compose.onNodeWithTag("place-$p").performClick()
            compose.waitForIdle()
            val tab = tabNumber(p)
            compose.onNodeWithTag("place-header").performClick()
            compose.waitForIdle()
            val parts = listOf(session, other).map { menuNumber(it.accountId) }
            assertTrue("$p: both have something new", parts.all { it > 0 })
            assertEquals(p, parts.sum(), tab)
            pick(other.accountId)
            assertEquals("$p, one chosen: the tab still counts all", tab, tabNumber(p))
        }
        // and the number is the rows': conversations with something unread
        assertEquals(session.dms.value.threads.count { it.unread > 0 } + other.dms.value.threads.count { it.unread > 0 }, tabNumber("messages"))
    }

    /** UI-119: a to-do's circle on the first line of its title, however long the row; the count at the row's right edge. */
    @Test
    fun circlesOnTheFirstLineAndCountsAtTheEdge() {
        show(Place.HOME)
        val ref = session.world.value.myTodos().first.first()
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("todo-row-" + ref.task.id))
        val row = compose.onAllNodesWithTag("todo-row-" + ref.task.id).onFirst().fetchSemanticsNode().boundsInRoot
        val tick = compose.onAllNodesWithTag("todo-tick-" + ref.task.id, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val px = compose.density.density
        assertTrue("three lines: ${row.height / px}", row.height / px > 60)
        assertTrue("the circle's box starts with the row, not in its middle", (tick.top - row.top) / px < 4)
        compose.onNodeWithTag("place-messages").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("messages-contacts").performClick()
        compose.waitForIdle()
        val line = compose.onAllNodesWithTag("requests-pending").onFirst().fetchSemanticsNode().boundsInRoot
        val count = compose.onAllNodesWithTag("requests-count", useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        assertTrue("nothing after the count", (line.right - count.right) / px <= 17)
    }

    /** UI-111: the next to-do is typed in its row; under it stands where it goes, before anything is sent. */
    @Test
    fun aToDoIsTypedInItsRow() {
        show(Place.HOME)
        val before = other.dms.value.personalTodos.size
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-new-todo"))
        compose.onNodeWithTag("today-new-todo").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-todo-where").assert(hasText("Just me", substring = true) and hasText(HILLTOP, substring = true))
        compose.onNodeWithTag("today-todo-field").performTextInput("Water the beds")
        compose.onNodeWithTag("today-todo-field").performImeAction()
        compose.waitUntil(10_000) { other.dms.value.personalTodos.size == before + 1 }
        compose.waitForIdle()
        compose.onNodeWithTag("today-todo-field").assertExists() // the next one can follow
        assertEquals("only there", 0, session.dms.value.personalTodos.count { it.title == "Water the beds" })
        // somewhere else: the other community
        compose.onNodeWithTag("today-todo-where").performClick()
        compose.onNodeWithTag("todo-in-" + session.accountId).performClick()
        compose.onNodeWithTag("todo-place-pick").performClick()
        compose.onNodeWithTag("todo-place-justme").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-todo-where").assert(hasText(RIVERSIDE, substring = true))
        compose.onNodeWithTag("today-todo-field").performTextInput("Oil the gate")
        compose.onNodeWithTag("today-todo-add").performClick()
        compose.waitUntil(10_000) { session.dms.value.personalTodos.any { it.title == "Oil the gate" } }
        assertTrue(other.dms.value.personalTodos.none { it.title == "Oil the gate" })
    }

    /** UI-130: three of my to-dos of both communities, all of them one tap further, and an open one is claimed where it stands. */
    @Test
    fun threeToDosThenAll() {
        val all = listOf(session, other).sumOf { s -> s.world.value.myTodos().first.size + s.dms.value.personalTodos.count { !it.done } }
        assertTrue("enough to show: $all", all > 3)
        show(Place.HOME)
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-more"))
        val rows = compose.onAllNodes(hasAnyAncestor(hasTestTag("today-todos")) and SemanticsMatcher("a to-do") { n -> (n.config.getOrNull(SemanticsProperties.TestTag) ?: "").let { it.startsWith("todo-row-") || it.startsWith("personal-row-") } }, useUnmergedTree = true)
        rows.assertCountEquals(3)
        compose.onNodeWithTag("today-more").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("todos-mine").performScrollToNode(hasTestTag("todos-view-open"))
        compose.onNodeWithTag("todos-view-open").performClick()
        compose.waitForIdle()
        fun on(id: String) = listOf(session, other).count { s -> s.world.value.let { w -> w.groups.any { g -> w.tasks(g.id).any { it.id == id && it.assignee == s.me } } } }
        val id = session.world.value.myTodos().second.first().task.id
        compose.onNodeWithTag("todos-open").performScrollToNode(hasTestTag("todo-claim-$id"))
        compose.onAllNodesWithTag("todo-claim-$id").onFirst().performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); on(id) == 1 }
        // ‹ leads back to Today
        compose.onNodeWithTag("todos-open").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("today-list").assertExists()
    }

    /** The search of Messages stands above the list's top: by the person, else by the words of a message, which are then the row's line. */
    @Test
    fun messagesAreSearched() {
        choices[Place.MESSAGES] = session.accountId
        show(Place.MESSAGES)
        val dms = session.dms.value
        val d = dms.items.last { it.kind == 14 && it.text.split(' ').any { w -> w.length > 6 && w.all(Char::isLetter) } && dms.threads.any { t -> t.conv == it.conv } }
        val word = d.text.split(' ').first { w -> w.length > 6 && w.all(Char::isLetter) }
        compose.onNodeWithTag("messages-list").performScrollToNode(hasTestTag("messages-search"))
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("messages-search"))).performTextInput(word)
        val want = sh.belfry.core.dm.MessagesSearch.find(dms, session.world.value, word)
        assertTrue(d.conv in want)
        compose.waitUntil(5_000) { compose.waitForIdle(); compose.onAllNodesWithTag("conv-row").fetchSemanticsNodes().size == want.keys.count { c -> dms.threads.any { it.conv == c } && c != sh.belfry.core.model.Notes.conv(session.me) } }
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("messages-search"))).performTextInput("zzqx")
        compose.waitUntil(5_000) { compose.waitForIdle(); compose.onAllNodes(hasText("Nothing found for", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** EV-121: a tapped day has its heading also with nothing on it, and leads to a new event that day; the row moved lets go of it. */
    @Test
    fun aDayIsPicked() {
        val today = session.world.value.dayOf(session.now())
        choices[Place.CALENDAR] = session.accountId
        show(Place.CALENDAR)
        val free = (1..6).map { today.plusDays(it.toLong()) }.first { d -> session.world.value.let { w -> w.calendar.none { e -> w.onDay(e, d) } } }
        compose.onNodeWithTag("day-$free").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(CalendarDays.title(free, today)).assertExists()
        compose.onNodeWithTag("calendar-no-event").assertExists()
        compose.onNodeWithTag("calendar-add-on").performClick()
        compose.onNodeWithTag("plus-by-hand").performClick()
        compose.onNodeWithTag("plus-day").assert(hasText(sh.belfry.core.model.PlusText.day(free, today).replaceFirstChar { it.uppercase() }))
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        // the list begins earlier: a day back, by a finger
        compose.onNodeWithTag("days").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("let go", 0, compose.onAllNodesWithTag("calendar-no-event").fetchSemanticsNodes().size)
        compose.onNodeWithTag("days-today").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("day-$today").assertExists()
        assertEquals("today again", 0, compose.onAllNodesWithTag("days-today").fetchSemanticsNodes().size)
    }

    /** The list scrolled: the row of days goes along and marks the day at its top; nothing leaves the list. */
    @Test
    fun theDaysGoAlongWithTheList() {
        // (a low window, so that the list has something to scroll)
        val shell = ShellState().also { it.place = Place.CALENDAR }
        compose.setContent { BelfryTheme { InBoth { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.requiredHeight(480.dp)) { PanesScreen(shell, choices) } } } }
        compose.waitForIdle()
        val today = session.world.value.dayOf(session.now())
        repeat(4) { compose.onNodeWithTag("calendar-list").performTouchInput { swipe(center, topCenter - androidx.compose.ui.geometry.Offset(0f, 200f)) }; compose.waitForIdle() }
        val marked = compose.onAllNodes(androidx.compose.ui.test.isSelected() and hasAnyAncestor(hasTestTag("days"))).fetchSemanticsNodes()
        assertEquals("one day is marked", 1, marked.size)
        compose.onNodeWithTag("days-today").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("day-$today").assertExists()
        assertEquals("today again", 0, compose.onAllNodesWithTag("days-today").fetchSemanticsNodes().size)
    }

    /** UI-94: at most five rows from both, each saying its community, each opening as its own account. */
    @Test
    fun latestActivityOfBoth() {
        show(Place.HOME)
        val want = listOf(session, other).flatMap { s -> sh.belfry.core.model.Latest.rows(sh.belfry.core.model.Latest.of(s.world.value)) }
        assertTrue(want.isNotEmpty())
        compose.waitUntil(20_000) {
            compose.waitForIdle()
            try { compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("today-latest")); true } catch (e: AssertionError) { false }
        }
        compose.onAllNodesWithTag("latest-row").assertCountEquals(minOf(5, want.size))
        compose.onNodeWithTag("today-list").performScrollToNode(hasTestTag("latest-row"))
        compose.onAllNodesWithTag("latest-row").onFirst().performClick()
        assertTrue(went.last().first in listOf(session.accountId, other.accountId))
    }

    /** From one community straight to another: what I typed for the first is never in the second's field, in Town (both have a Town square) and in Contacts. */
    @Test
    fun nothingTypedInOneIsInTheOther() {
        choices[Place.TOWN] = session.accountId
        choices[Place.CONTACTS] = session.accountId
        show(Place.TOWN)
        fun fields(text: String) = compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction() and hasText(text)).fetchSemanticsNodes().size
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("only for Riverside")
        compose.waitForIdle()
        assertEquals(1, fields("only for Riverside"))
        compose.runOnIdle { choices[Place.TOWN] = other.accountId }
        compose.waitForIdle()
        assertEquals(0, fields("only for Riverside"))
        compose.onNodeWithTag("place-messages").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("messages-contacts").performClick()
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("members-search"))).performTextInput("zzz")
        compose.waitForIdle()
        compose.runOnIdle { choices[Place.CONTACTS] = other.accountId }
        compose.waitForIdle()
        assertEquals(0, fields("zzz"))
    }

    /** Xavier, 2026-12-26: a group opens its chat at once. */
    @Test
    fun aGroupOpensItsChat() {
        show(Place.GROUPS)
        compose.onNodeWithTag("groups-list").performScrollToNode(hasTestTag("group-row-" + sh.belfry.core.engine.Demo.POD_CLOSED))
        compose.onAllNodesWithTag("group-row-" + sh.belfry.core.engine.Demo.POD_CLOSED).onFirst().performClick()
        assertEquals("<channel:${sh.belfry.core.engine.Demo.POD_CLOSED}>", went.last().second)
    }

    /** Xavier, 29 Dec 2026: "Messages then groups at the bottom."; Contacts opens from Messages and leads back there. */
    @Test
    fun messagesThenGroupsInTheBar() {
        show()
        val bar = listOf("home", "calendar", "messages", "groups", "town").map { compose.onNodeWithTag("place-$it").fetchSemanticsNode().positionInRoot.x }
        assertEquals(bar.sorted(), bar)
        compose.onAllNodesWithTag("place-contacts").assertCountEquals(0)
        compose.onAllNodesWithTag("chip-groups").assertCountEquals(0)
        compose.onNodeWithTag("messages-contacts").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("contacts").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("messages-place").assertExists()
    }

    /** Xavier, 29 Dec 2026: the channels in a row at the top; a name stands once, and shows every community's messages in it. */
    @Test
    fun townOfAllFiltersByAName() {
        show(Place.TOWN)
        val garden = "#" + session.world.value.group(sh.belfry.core.engine.Demo.GARDEN)!!.name
        compose.onAllNodesWithTag("town-chip-$garden").assertCountEquals(1)
        compose.onNodeWithTag("town-chip-$garden").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Message $garden").assertExists()
        assertTrue(compose.onAllNodesWithTag("town-said").fetchSemanticsNodes().isNotEmpty())
        compose.onAllNodes(hasTestTag("town-said") and androidx.compose.ui.test.hasAnyDescendant(hasText("Town square"))).assertCountEquals(0)
        // Town tapped again: everything
        compose.onNodeWithTag("place-town").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Message a Town square").assertExists()
    }

    /** Under a name the field writes only where that channel is: one community at once, several ask which, a guest's not at all. */
    @Test
    fun underANameItWritesWhereThatChannelIs() {
        val garden = sh.belfry.core.engine.Demo.GARDEN
        val word = "#" + session.world.value.group(garden)!!.name
        show(Place.TOWN)
        fun pick(chip: String) { compose.onNodeWithTag("town-chip-$chip").performScrollTo().performClick(); compose.waitForIdle() }
        pick(word)
        compose.onNodeWithTag("town-write").performClick()
        compose.onNodeWithTag("in-community-" + session.accountId).assertExists()
        compose.onNodeWithTag("in-community-" + other.accountId).performClick()
        compose.waitForIdle()
        assertEquals(other.accountId to "<channel:$garden>", went.last())
        // the other community calls its garden something else: only there, so at once
        val meta = other.world.value.all.last { it.kind == 39000 && it.tag("d") == garden }
        other.demoAddEvents(listOf(sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(39000, "", meta.tags.filter { it[0] != "name" } + listOf(listOf("name", "orchard")), meta.createdAt + 1))))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("town-chip-#orchard").fetchSemanticsNodes().isNotEmpty() }
        went.clear()
        pick("#orchard")
        compose.onNodeWithTag("town-write").performClick()
        compose.onAllNodesWithTag("which-community").assertCountEquals(0)
        assertEquals(listOf(other.accountId to "<channel:$garden>"), went.toList())
        // a guest there: nothing to write in
        other.demoAddEvents(listOf(sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(9000, "",
            listOf(listOf("h", garden), listOf("p", other.me), listOf("invited-by", sh.belfry.core.engine.Demo.maya.pubkey), listOf("guest", "")), meta.createdAt + 2))))
        compose.waitUntil(5_000) { other.world.value.amGuest }
        compose.waitForIdle()
        compose.onNodeWithTag("town-chip-#orchard").assertExists()
        compose.onAllNodesWithTag("town-write").assertCountEquals(0)
    }

    /** A guest reads in Town how long they are in; a member never, and with every community shown nobody does. */
    @Test
    fun aGuestSeesTheDaysLeft() {
        val until = java.time.Instant.ofEpochSecond(NOW).atZone(java.time.ZoneOffset.UTC).toLocalDate().plusDays(7)
        other.demoAddEvents(listOf(sh.belfry.core.engine.Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(9000, "",
            listOf(listOf("h", sh.belfry.core.engine.Demo.GARDEN), listOf("p", other.me), listOf("invited-by", sh.belfry.core.engine.Demo.maya.pubkey), listOf("guest", until.toString())), NOW))))
        fun line() = compose.onAllNodes(hasText("Guest · 7 days left", substring = true)).fetchSemanticsNodes().size
        show(Place.TOWN)
        assertEquals("all of them", 0, line())
        compose.onNodeWithText(PanesText.ALL).performClick(); pick(session.accountId)
        assertEquals("a member", 0, line())
        compose.onNodeWithTag("place-header").performClick(); pick(other.accountId)
        assertTrue("the guest", line() > 0)
    }
}
