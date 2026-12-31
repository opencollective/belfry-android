package sh.belfry.app

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.EventDetails
import sh.belfry.core.model.PlusDraft
import sh.belfry.core.model.myTodos

/** The round plus (Xavier, 31 Dec 2026; the web's docs/panes.md): one input for a message, a to-do, an expense, an event or a meeting. */
class PlusTest : TwoCommunities() {
    private val choices = PlaceChoices(null)
    private fun screen(place: Place, both: Boolean = true): @androidx.compose.runtime.Composable () -> Unit {
        val shell = ShellState().also { it.place = place }
        return { if (both) InBoth { PanesScreen(shell, choices) } else InDemo { PanesScreen(shell, choices) } }
    }
    private fun show(place: Place, both: Boolean = true) { started(); other.start(); val s = screen(place, both); compose.setContent { BelfryTheme { s() } }; compose.waitForIdle() }
    private fun has(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); compose.waitForIdle() }
    private fun type(tag: String, text: String) { compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextInput(text); compose.waitForIdle() }
    private fun open() { compose.onNodeWithTag("plus").performClick(); compose.waitForIdle() }
    private fun pick(n: Int = 0) { compose.onAllNodesWithTag("plus-pick")[n].performScrollTo().performClick(); compose.waitForIdle() }
    private fun kind(k: String) { tap("plus-kind"); compose.onNodeWithTag("plus-kind-$k").performClick(); compose.waitForIdle() }

    @Test fun onlyWhereSomethingIsMade() {
        show(Place.TOWN)
        assertFalse(has("plus"))
        compose.onNodeWithTag("place-groups").performClick(); compose.waitForIdle()
        assertFalse(has("plus"))
        compose.onNodeWithTag("place-home").performClick(); compose.waitForIdle()
        assertTrue(has("plus"))
    }

    @Test fun aToDoForMe() {
        show(Place.HOME, both = false)
        open()
        compose.onNodeWithTag("plus-who").assert(hasText("me"))
        compose.onNodeWithTag("plus-send").assertIsNotEnabled()
        type("plus-text", "Buy the bulbs")
        tap("plus-send")
        compose.waitUntil(10_000) { session.dms.value.personalTodos.any { it.title == "Buy the bulbs" } }
        assertFalse(has("plus-sheet"))
        assertTrue(shows("To-do added."))
    }

    /** One of its own in each community: each made in its town square, on that person. */
    @Test fun aToDoForPeopleOfTwoCommunities() {
        show(Place.HOME)
        open()
        type("plus-text", "Sweep the floor")
        tap("plus-who"); tap("plus-somebody")
        for (id in listOf(session.accountId, other.accountId)) {
            compose.onNode(hasTestTag("chip-" + id.lowercase())).performClick(); compose.waitForIdle()
            compose.onAllNodesWithTag("new-person").onFirst().performClick(); compose.waitForIdle()
        }
        compose.onNodeWithTag("plus-people-done").performClick(); compose.waitForIdle()
        assertTrue(shows("One to-do for each of them."))
        tap("plus-send")
        for (s in listOf(session, other)) compose.waitUntil(10_000) { s.world.value.tasks("general").any { it.title == "Sweep the floor" && it.assignee != null } }
        assertEquals(1, session.world.value.tasks("general").count { it.title == "Sweep the floor" })
    }

    /** For anybody with several communities: which one is always asked. */
    @Test fun forAnybodyAsksWhere() {
        show(Place.HOME)
        open()
        type("plus-text", "Water the beds")
        tap("plus-who"); tap("plus-any")
        compose.onNodeWithTag("plus-spot").assert(hasText("which community?"))
        compose.onNodeWithTag("plus-send").assertIsNotEnabled()
        pick()
        compose.onNodeWithTag("plus-send").assertIsEnabled()
        tap("plus-send")
        compose.waitUntil(10_000) { listOf(session, other).any { s -> s.world.value.myTodos().second.any { it.task.title == "Water the beds" } } }
    }

    @Test fun aMessage() {
        show(Place.MESSAGES, both = false)
        open()
        type("plus-text", "Are you there tonight?")
        compose.onNodeWithTag("plus-send").assertIsNotEnabled()
        pick()
        tap("plus-send")
        compose.waitUntil(10_000) { session.dms.value.threads.any { t -> t.last.text == "Are you there tonight?" } }
    }

    /** With people: each invited and in its chat, which is closed. */
    @Test fun aMeetingWithSomebody() {
        show(Place.CALENDAR, both = false)
        open(); kind("meeting")
        type("plus-text", "Plan the spring")
        compose.onNodeWithTag("plus-send").assertIsNotEnabled()
        tap("plus-with"); pick()
        tap("plus-send")
        compose.waitUntil(10_000) { world.calendar.any { it.title == "Plan the spring" } }
        val e = world.calendar.first { it.title == "Plan the spring" }
        assertTrue(e.meeting && e.invited.size == 1 && world.group(e.groupId)!!.closed)
        assertTrue("a link was made for it", e.links.single().startsWith("https://meet.jit.si/"))
        assertTrue(e.invited.first() in world.group(e.groupId)!!.members)
    }

    /** An address first: read by the belfry, then a preview. With anybody its chat is open. */
    @Test fun anEventFromItsPage() {
        show(Place.CALENDAR, both = false)
        open()
        type("plus-url", EventDetails.DEMO_SITE)
        compose.onNodeWithTag("plus-next").performClick()
        compose.waitUntil(10_000) { has("plus-found") }
        assertTrue(shows("Riverside Open Day 2027") && shows("Community hall"))
        tap("plus-add")
        compose.waitUntil(10_000) { world.calendar.any { it.title == "Riverside Open Day 2027" } }
        val e = world.calendar.first { it.title == "Riverside Open Day 2027" }
        assertEquals(EventDetails.DEMO_SITE, e.website)
        assertFalse(world.group(e.groupId)!!.closed)
    }

    /** Kept by the account it goes to, and by no other; closed and opened, it is there again. */
    @Test fun whatIsTypedIsKept() {
        show(Place.HOME)
        open()
        type("plus-text", "Half a thought")
        androidx.test.espresso.Espresso.pressBack(); compose.waitForIdle()
        assertTrue(has("plus-waits"))
        fun keepers() = listOf(session, other).count { s -> kotlinx.coroutines.runBlocking { s.formDraft(PlusDraft.KEY) }?.get("text") == "Half a thought" }
        compose.waitUntil(10_000) { keepers() == 1 }
        open()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("plus-text"))).assert(hasText("Half a thought"))
        tap("plus-send")
        compose.waitUntil(10_000) { keepers() == 0 }
        assertFalse(has("plus-waits"))
    }

    // ---- pictures
    @Test fun shotButton() = shot("plus-today") { screen(Place.HOME)() }
    @Test fun shotTodo() = screenShot("plus-todo", act = { open(); type("plus-text", "Order the seed potatoes"); tap("plus-who") }) { screen(Place.HOME)() }
    @Test fun shotMessage() = screenShot("plus-message", act = { open() }) { screen(Place.MESSAGES)() }
    @Test fun shotKinds() = screenShot("plus-kinds", act = { open(); tap("plus-kind") }) { screen(Place.HOME)() }
    @Test fun shotEventUrl() = screenShot("plus-event-url", act = { open() }) { screen(Place.CALENDAR)() }
    @Test fun shotEvent() = screenShot("plus-event", act = { open(); tap("plus-by-hand"); type("plus-text", "Garden day"); tap("plus-time") }) { screen(Place.CALENDAR)() }
    @Test fun shotMeeting() = screenShot("plus-meeting", act = { open(); kind("meeting"); type("plus-text", "Plan the spring"); tap("plus-with"); pick() }) { screen(Place.CALENDAR)() }
    @Test fun shotOffline() = shot("offline-word") {
        InBoth { androidx.compose.foundation.layout.Row { sh.belfry.app.ui.panes.OfflineMark(sh.belfry.app.ui.panes.rememberOpenAccounts().take(1), all = false) } }
    }
}
