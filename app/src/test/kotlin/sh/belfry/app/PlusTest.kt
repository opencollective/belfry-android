package sh.belfry.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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
import sh.belfry.core.engine.setExpenses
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

    /** The card's button opens under the plus: a second quick tap leaves what was kept there alone. */
    @Test fun aSecondQuickTapSendsNothing() {
        show(Place.HOME, both = false)
        open(); type("plus-text", "Half a thought")
        compose.onNodeWithTag("plus-outside").performClick(); compose.waitForIdle()
        assertFalse(has("plus-sheet"))
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("plus").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("plus-send").assertIsEnabled().performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("still open", has("plus-sheet"))
        assertEquals(0, session.dms.value.personalTodos.count { it.title == "Half a thought" })
        tap("plus-send")
        compose.waitUntil(10_000) { session.dms.value.personalTodos.count { it.title == "Half a thought" } == 1 }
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

    /** Somebody in two communities is there twice: each says which it is. */
    @Test fun twoOfOneNameSayTheirCommunity() {
        show(Place.MESSAGES)
        open()
        val said = compose.onAllNodesWithTag("plus-in", useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.singleOrNull() }.toSet()
        assertEquals(setOf("in $HILLTOP", "in $RIVERSIDE"), said)
    }

    @Test fun aMessage() {
        show(Place.MESSAGES, both = false)
        open()
        // one button, never off (UI-138): the microphone, then Send
        compose.onNodeWithTag("plus-send").assertIsEnabled().assert(androidx.compose.ui.test.hasContentDescription("Record a voice message"))
        type("plus-text", "Are you there tonight?")
        compose.onNodeWithTag("plus-send").assertIsEnabled().assert(androidx.compose.ui.test.hasContentDescription("Send"))
        tap("plus-send")
        assertTrue(shows("Choose who it is for."))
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

    private fun tasks(title: String) = session.world.value.tasks("general").count { it.title == title }
    /** The app was closed between making it and forgetting the draft: the same draft is there again. */
    private fun leave(d: PlusDraft) = session.store.set(sh.belfry.core.model.FormDrafts.storeKey(PlusDraft.KEY), sh.belfry.core.model.FormDrafts.toJsonString(d.fields(), session.now()))
    private fun wasMade(title: String): PlusDraft {
        val d = PlusDraft(sh.belfry.core.model.PlusKind.TODO, title, who = "any", spot = session.accountId + " general").trying(session.now())
        kotlinx.coroutines.runBlocking { session.send(sh.belfry.core.model.Actions.addTask("general", title)) }
        leave(d)
        return d
    }

    @Test fun anUnchangedDraftSentAgainMakesOne() {
        started(); wasMade("Mend the gate")
        show(Place.HOME, both = false)
        compose.waitUntil(10_000) { has("plus-waits") && tasks("Mend the gate") == 1 }
        open(); tap("plus-send")
        compose.waitUntil(10_000) { !has("plus-sheet") }
        assertTrue(shows("To-do added."))
        assertEquals(1, tasks("Mend the gate"))
    }

    /** The first try did arrive; a file is added and it is sent again with the same words: the file goes too. */
    @Test fun aFileAddedAfterwardsIsSent() {
        started()
        val conv = "n:" + sh.belfry.core.engine.Demo.lena.pubkey
        val state = sh.belfry.app.ui.panes.PlusState()
        state.draft = PlusDraft(sh.belfry.core.model.PlusKind.MESSAGE, "Here is the plan", to = session.accountId + " " + sh.belfry.core.engine.Demo.lena.pubkey).trying(session.now())
        kotlinx.coroutines.runBlocking { session.sendDm(conv, "Here is the plan") }
        fun mine() = session.dms.value.items.filter { it.conv == conv && it.mine }
        compose.waitUntil(10_000) { mine().any { it.text == "Here is the plan" } }
        val before = mine().count { it.isFile }
        state.files.add(sh.belfry.core.engine.NewAttachment("plan.pdf", "application/pdf", ByteArray(12) { 7 }))
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.panes.PlusSheet(state, sh.belfry.app.ui.panes.rememberOpenAccounts()) } } }
        compose.waitForIdle()
        tap("plus-send")
        compose.waitUntil(20_000) { mine().count { it.isFile } == before + 1 }
    }

    /** Made, but not given yet when it stopped: sent again it is given, not made a second time. */
    @Test fun aHalfMadeToDoIsFinished() {
        started()
        val lena = sh.belfry.core.engine.Demo.lena.pubkey
        val d = PlusDraft(sh.belfry.core.model.PlusKind.TODO, "Oil the hinges", who = "people", doers = listOf(session.accountId + " " + session.me, session.accountId + " " + lena)).trying(session.now()).without(setOf(session.accountId + " " + session.me))
        kotlinx.coroutines.runBlocking { session.send(sh.belfry.core.model.Actions.addTask("general", "Oil the hinges")) }
        leave(d)
        show(Place.HOME, both = false)
        compose.waitUntil(10_000) { has("plus-waits") && tasks("Oil the hinges") == 1 }
        open(); tap("plus-send")
        compose.waitUntil(10_000) { session.world.value.tasks("general").any { it.title == "Oil the hinges" && it.assignee == lena } }
        assertEquals(1, tasks("Oil the hinges"))
    }

    @Test fun aChangedDraftIsNeverSwallowed() {
        started(); wasMade("Mend the gate")
        show(Place.HOME, both = false)
        compose.waitUntil(10_000) { has("plus-waits") && tasks("Mend the gate") == 1 }
        open(); type("plus-text", "And paint it. ")
        tap("plus-send")
        compose.waitUntil(10_000) { session.world.value.tasks("general").count { it.title.contains("Mend the gate") } == 2 }
        assertTrue(session.world.value.tasks("general").any { it.title.contains("paint it") })
    }

    /** Logged out where it goes: nothing of it is there any more, not for another account either. */
    @Test fun aLogoutTakesItAway() {
        started(); other.start()
        var both by androidx.compose.runtime.mutableStateOf(true)
        val shell = ShellState().also { it.place = Place.HOME }
        compose.setContent { BelfryTheme { androidx.compose.runtime.CompositionLocalProvider(sh.belfry.app.ui.nav.LocalSessions provides if (both) listOf(session, other) else listOf(session), sh.belfry.app.ui.kit.LocalNetworkImages provides false) {
            sh.belfry.app.ui.nav.SessionScope(session, Watching(session.accountId)) { PanesScreen(shell, choices) }
        } } }
        compose.waitForIdle()
        open(); type("plus-text", "Only for Hilltop")
        tap("plus-who"); tap("plus-any")
        compose.onAllNodes(hasTestTag("plus-pick") and hasText(HILLTOP)).onFirst().performScrollTo().performClick(); compose.waitForIdle()
        fun kept(s: sh.belfry.core.engine.Session) = kotlinx.coroutines.runBlocking { s.formDraft(PlusDraft.KEY) }
        compose.waitUntil(10_000) { kept(other)?.get("text") == "Only for Hilltop" }
        assertEquals("no copy stays with the other", null, kept(session))
        both = false
        compose.waitForIdle()
        assertFalse(has("plus-sheet") || has("plus-waits"))
        open()
        assertFalse(shows("Only for Hilltop"))
        assertEquals(null, kept(session))
    }

    /** The card turns over for an event's settings; Back turns it again, and only then closes it. */
    @Test fun theCardTurnsOver() {
        show(Place.CALENDAR, both = false)
        open(); tap("plus-by-hand"); type("plus-text", "Garden day")
        tap("plus-settings")
        assertTrue(has("plus-back") && !has("plus-text"))
        type("plus-desc", "Bring gloves"); tap("plus-sees-public")
        androidx.test.espresso.Espresso.pressBack(); compose.waitForIdle()
        assertTrue(has("plus-front"))
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("plus-text"))).assert(hasText("Garden day"))
        tap("plus-send")
        compose.waitUntil(10_000) { world.calendar.any { it.title == "Garden day" } }
        assertEquals(sh.belfry.core.model.Visibility.PUBLIC, world.calendar.first { it.title == "Garden day" }.visibility)
    }

    /** What a word can be closes before the card does. */
    @Test fun backClosesTheChoicesFirst() {
        show(Place.HOME, both = false)
        open(); tap("plus-who")
        assertTrue(has("plus-line"))
        androidx.test.espresso.Espresso.pressBack(); compose.waitForIdle()
        assertTrue(!has("plus-line") && has("plus-sheet"))
        compose.onNodeWithTag("plus-outside").performClick(); compose.waitForIdle()
        assertFalse(has("plus-sheet"))
    }

    /** UI-137: the other kinds are edges behind the card; the title bar, beside its words too, or an edge spreads them. */
    @Test fun theTitleAndTheEdgesSpreadTheKinds() {
        show(Place.HOME, both = false)
        open()
        assertTrue(has("plus-edge-event") && !has("plus-kind-event") && !has("plus-close"))
        compose.onNodeWithTag("plus-title").performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 12f, height / 2f)) }; compose.waitForIdle()
        assertTrue(has("plus-kind-event") && has("plus-kind-message"))
        compose.onNodeWithTag("plus-title").performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 12f, height / 2f)) }; compose.waitForIdle()
        assertFalse(has("plus-kind-event"))
        compose.onNodeWithTag("plus-edge-message").performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, 4f)) }; compose.waitForIdle()
        compose.onNodeWithTag("plus-kind-event").performClick(); compose.waitForIdle()
        // EV-128: an address, or a new one; no day yet
        assertTrue(has("plus-url") && has("plus-or") && has("plus-by-hand") && !has("plus-day") && !shows("19:00"))
    }

    @Test fun aSwipeDownClosesItAndKeepsTheWords() {
        show(Place.HOME, both = false)
        open(); type("plus-text", "Half a thought")
        compose.onNodeWithTag("plus-title").performTouchInput { swipe(center, center.copy(y = center.y + 1_500f), 200) }
        compose.waitUntil(10_000) { compose.waitForIdle(); !has("plus-sheet") }
        assertTrue(has("plus-waits"))
        open()
        assertTrue(shows("Half a thought"))
    }

    /** UI-141: the system's picker at once; an event can be the whole day there. */
    @Test fun theHourOpensThePicker() {
        show(Place.CALENDAR, both = false)
        open(); tap("plus-by-hand"); tap("plus-time")
        compose.onNodeWithTag("pick-all-day").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("plus-time").assert(hasText("All day"))
        tap("plus-time")
        compose.onNodeWithText("OK").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("plus-time").assert(hasText("10:00"))
        kind("meeting"); tap("plus-time")
        assertTrue(shows("OK") && !has("pick-all-day"))
    }

    private fun cursorIn(tag: String) = compose.onNode(hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag)))).assertIsFocused()
    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** UI-143: the cursor is in each card's first field; on the way there is no moment without one, and the card's foot stays where it is. */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun theKeyboardStaysWhileTheCardChanges() {
        kotlinx.coroutines.runBlocking { session.setExpenses(sh.belfry.core.engine.Demo.POD_OPEN, "everyone", "eur") }
        repeat(20) { settle(); Thread.sleep(25) }
        started()
        var writing = 0
        val watch = object : androidx.compose.ui.platform.PlatformTextInputInterceptor {
            override suspend fun interceptStartInputMethod(request: androidx.compose.ui.platform.PlatformTextInputMethodRequest, nextHandler: androidx.compose.ui.platform.PlatformTextInputSession): Nothing {
                writing++
                try { nextHandler.startInputMethod(request) } finally { writing-- }
            }
        }
        val s = screen(Place.HOME, both = false)
        compose.setContent { androidx.compose.ui.platform.InterceptPlatformTextInput(watch) { BelfryTheme { s() } } }
        compose.waitForIdle()
        open()
        cursorIn("plus-text")
        assertEquals(1, writing)
        val foot = bounds("plus-front").bottom
        for ((k, field) in listOf("event" to "plus-url", "expense" to "quick-amount", "message" to "plus-text", "meeting" to "plus-text", "event" to "plus-url", "todo" to "plus-text")) {
            tap("plus-kind")
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("plus-kind-$k").performClick()
            repeat(30) {
                compose.mainClock.advanceTimeByFrame()
                assertEquals("$k, frame $it: the keyboard's field", 1, writing)
                assertEquals("$k, frame $it: the card's foot", foot, bounds("plus-front").bottom, 1f)
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            cursorIn(field)
        }
        kind("event"); tap("plus-by-hand")
        cursorIn("plus-text")
    }

    /** UI-142: the others are gone before the card turns, none beside its back, and they come back only after it has turned again. */
    @Test fun theOthersGoBeforeItTurns() {
        show(Place.CALENDAR, both = false)
        open(); tap("plus-by-hand")
        val wide = bounds("plus-front").width
        fun edges() = has("plus-edge-todo") || has("plus-kind-todo")
        fun turns(tag: String): List<Boolean> {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag(tag).performClick()
            val seen = (1..60).map {
                compose.mainClock.advanceTimeByFrame()
                edges().also { e -> if (e) { assertTrue("frame $it: front", has("plus-front")); assertEquals("frame $it: flat", wide, bounds("plus-front").width, 1f) } }
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            return seen
        }
        val there = turns("plus-settings")
        assertTrue("they go, not at once", there.first() && !there.last() && has("plus-back"))
        val back = turns("plus-flip-back")
        assertTrue("they come back last", !back.first() && back.last() && has("plus-front"))
        cursorIn("plus-text")
    }

    // ---- pictures
    @Test fun shotSettings() = screenShot("plus-settings", act = { open(); tap("plus-by-hand"); tap("plus-settings") }) { screen(Place.CALENDAR)() }
    @Test fun shotLength() = screenShot("plus-length", act = { open(); tap("plus-by-hand"); tap("plus-long") }) { screen(Place.CALENDAR)() }
    @Test fun shotWhere() = screenShot("plus-where", act = { open(); tap("plus-by-hand"); tap("plus-where") }) { screen(Place.CALENDAR)() }
    @Test fun shotEventKinds() = screenShot("plus-event-kinds", act = { open(); tap("plus-by-hand"); tap("plus-kind") }) { screen(Place.CALENDAR)() }
    @Test fun shotExpense() {
        kotlinx.coroutines.runBlocking { session.setExpenses(sh.belfry.core.engine.Demo.POD_OPEN, "everyone", "eur") }
        repeat(20) { settle(); Thread.sleep(25) }
        screenShot("plus-expense", act = { open(); kind("expense") }) { screen(Place.HOME)() }
    }
    @Test fun shotButton() = shot("plus-today") { screen(Place.HOME)() }
    @Test fun shotTodo() = screenShot("plus-todo", act = { open(); type("plus-text", "Order the seed potatoes"); tap("plus-who") }) { screen(Place.HOME)() }
    @Test fun shotMessage() = screenShot("plus-message", act = { open() }) { screen(Place.MESSAGES)() }
    @Test fun shotKinds() = screenShot("plus-kinds", act = { open(); tap("plus-kind") }) { screen(Place.HOME)() }
    @Test fun shotEventUrl() = screenShot("plus-event-url", act = { open() }) { screen(Place.CALENDAR)() }
    @Test fun shotEvent() = screenShot("plus-event", act = { open(); tap("plus-by-hand"); type("plus-text", "Garden day"); tap("plus-time") }) { screen(Place.CALENDAR)() }
    @Test fun shotMeeting() = screenShot("plus-meeting", act = { open(); kind("meeting"); type("plus-text", "Plan the spring"); tap("plus-with"); pick() }) { screen(Place.CALENDAR)() }
    @Test fun shotDays() = shot("plus-calendar", act = { val today = session.world.value.dayOf(session.now()); compose.onNodeWithTag("day-${today.plusDays(1)}").performClick(); compose.waitForIdle() }) { screen(Place.CALENDAR)() }
    @Test fun shotField() {
        val composer = sh.belfry.app.ui.chat.ComposerState().apply { files.add(sh.belfry.core.engine.NewAttachment("Planting plan.pdf", "application/pdf", ByteArray(4))); set("Here is the plan for Saturday") }
        demoShot("field-written") { sh.belfry.app.ui.chat.ChannelScreen(sh.belfry.core.engine.Demo.GARDEN, composer = composer) }
    }
    @Test fun shotAdd() = demoScreenShot("field-add", act = { compose.onNodeWithTag("bar-menu").performClick(); compose.waitForIdle(); tap("pd-add") }) { sh.belfry.app.ui.chat.ChannelScreen(sh.belfry.core.engine.Demo.GARDEN) }
    @Test fun shotMenu() = demoShot("field-menu", act = { compose.onNodeWithTag("bar-menu").performClick(); compose.waitForIdle() }) { sh.belfry.app.ui.chat.ChannelScreen(sh.belfry.core.engine.Demo.GARDEN) }
    @Test fun shotFiles() = demoShot("files-add") { sh.belfry.app.ui.info.FilesScreen(sh.belfry.core.engine.Demo.GARDEN) }
    @Test fun shotPeople() = demoShot("event-people-csv") { sh.belfry.app.ui.cards.EventPeoplePane(world.calendar.first { it.d == sh.belfry.core.engine.Demo.REPAIR_D }, {}) }
    @Test fun shotOffline() = shot("offline-word") {
        InBoth { androidx.compose.foundation.layout.Row { sh.belfry.app.ui.panes.OfflineMark(sh.belfry.app.ui.panes.rememberOpenAccounts().take(1), all = false) } }
    }
}
