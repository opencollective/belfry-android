package sh.belfry.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.AnswerOnWebBar
import sh.belfry.app.ui.cards.ApplicationRows
import sh.belfry.app.ui.cards.ChannelBars
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.DemoEnc3View
import sh.belfry.core.model.AppGroup
import sh.belfry.core.model.AppRecord
import sh.belfry.core.model.ApplicationList
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.QuestionForm
import sh.belfry.core.model.eventPeople
import sh.belfry.core.model.hostsApplications
import sh.belfry.core.nostr.Event

/** An application as its event's host sees it: the row, the answers, Approve and Decline, and what this phone can't open. */
abstract class ApplicationsFixture : DemoShots() {
    protected val thread = "pod-apply-abcd2345"
    protected val who = Demo.lena.pubkey
    protected val e: CalEvent by lazy { world.calendar.first { !it.meeting && it.isNew && world.hostsApplications(it) } }
    protected val form by lazy {
        QuestionForm("f", session.me, e.d, 1, listOf(
            QuestionForm.Field("name1", QuestionForm.Render.SHORT, "What will you bring?", emptyList(), true),
            QuestionForm.Field("days", QuestionForm.Render.CHECKBOXES, "Which days can you come?", listOf(QuestionForm.Option("sat", "Saturday"), QuestionForm.Option("sun", "Sunday")), true),
            QuestionForm.Field("story", QuestionForm.Render.PARAGRAPH, "Anything we should know?", emptyList(), false),
        ))
    }

    protected fun applied(sent: Boolean = true) {
        val h = "pod-hosts-abcd2345"
        val rec = AppRecord("7", false, AppRecord.State.PENDING, null, false, sent, who, "Lena", thread, h)
        session.events.demoApplications(e, ApplicationList(listOf(rec, rec.copy(id = "8", thread = "pod-apply-bbbb2345", pubkey = Demo.tomas.pubkey, person = "Tomás", state = AppRecord.State.DECLINED, decidedBy = "Maya")),
            listOf(AppRecord(null, true, AppRecord.State.IN, null, false, false, Demo.ines.pubkey, "Inès", "pod-apply-cccc2345", h))), form)
        session.demoAppGroups(mapOf(thread to AppGroup(AppGroup.Kind.THREAD, e.d, e.link, e.title, applicant = who, person = "Lena")))
        settle()
    }

    protected fun answers(vararg v: Pair<String, String>) {
        session.demoAddEvents(listOf(Event("7".repeat(64), who, session.now() - 60, 1069,
            listOf(listOf("h", thread), listOf("a", form.coord)) + v.map { listOf("response", it.first, it.second, "{}") }, "")))
        settle()
    }
    /** The thread's group as the relay has it, and something said in it: for the whole screen. */
    protected fun group() {
        fun relay(kind: Int, vararg t: List<String>) = Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(kind, "", listOf(listOf("d", thread)) + t, session.now() - 7200))
        session.demoAddEvents(listOf(
            relay(39000, listOf("name", "Application"), listOf("private"), listOf("closed")), relay(39002, listOf("p", who), listOf("p", session.me)),
        ))
        settle()
    }
    protected fun said() {
        session.demoAddEvents(listOf(Event("8".repeat(64), who, session.now() - 50, 9, listOf(listOf("h", thread)), "Hello! I can also bring a workbench, if somebody has a van.", "")))
        settle()
    }
    protected fun shown(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    protected fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}

class ApplicationsTest : ApplicationsFixture() {
    @Test fun aRowOpensThePersonsThread() {
        applied(); answers("name1" to "Seeds")
        compose.setContent { BelfryTheme { InDemo { androidx.compose.foundation.layout.Column { ApplicationRows(e) {} } } } }
        compose.waitUntil(10_000) { shown("application-$thread") }
        assertTrue(shows("Answers sent · 1 unanswered"))
        assertTrue("a ticket holder without an application is there", shown("application-pod-apply-cccc2345") && shows("Have a ticket, answers missing"))
        assertTrue("decided ones under Earlier", shows("Earlier") && shows("Declined by Maya"))
        compose.onNodeWithTag("application-$thread").performClick()
        assertEquals(Routes.chat(thread), nav.went.last())
    }

    @Test fun theAnswersOpenFromTheThread() {
        applied(); answers("name1" to "Seeds and tools", "days" to "sat;sun")
        compose.setContent { BelfryTheme { InDemo { ChannelBars(thread) } } }
        compose.waitUntil(10_000) { shown("appgroup-application") }
        compose.onNodeWithTag("appgroup-application").performClick()
        compose.waitUntil(10_000) { shown("answer-name1") }
        assertTrue(shows("Seeds and tools") && shows("Saturday, Sunday") && shows("No answer yet"))
        assertTrue("an optional question isn't missing", !shown("application-missing"))
    }

    @Test fun approvingWithAnAnswerMissingAsksFirst() {
        applied(); answers("name1" to "Seeds")
        compose.setContent { BelfryTheme { InDemo { AnswerOnWebBar(thread) } } }
        compose.waitUntil(10_000) { shown("application-approve") }
        compose.onNodeWithTag("application-approve").performClick()
        compose.waitUntil(10_000) { shows("hasn’t answered 1 required question") }
        compose.onNodeWithText("Approve anyway").performClick()
        compose.waitUntil(10_000) { settle(); session.events.applications.value.getValue(e.d).applications.first().state != AppRecord.State.PENDING }
        compose.waitUntil(10_000) { !shown("application-approve") }
        compose.onNodeWithTag("answer-on-web").assertIsDisplayed()
    }

    @Test fun decliningAsksFirst() {
        applied(); answers("name1" to "Seeds", "days" to "sat")
        compose.setContent { BelfryTheme { InDemo { AnswerOnWebBar(thread) } } }
        compose.waitUntil(10_000) { shown("application-decline") }
        compose.onNodeWithTag("application-decline").performClick()
        compose.waitUntil(10_000) { shows("gets one e-mail, without a reason") }
        assertEquals("nothing decided yet", AppRecord.State.PENDING, session.events.applications.value.getValue(e.d).applications.first().state)
    }

    @Test fun sealedMessagesAreNotNoMessages() {
        applied(); group()
        session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.chat.ChannelScreen(thread, onBack = {}) } } }
        compose.waitUntil(10_000) { shown("application-cant-read") }
        assertTrue(!shows("No messages yet"))
    }

    /** Whoever still waits, the old way too, comes before the ones already answered. */
    @Test fun whoStillWaitsComesBeforeEarlier() {
        applied()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.GuestListSheet(e) {} } } }
        compose.waitUntil(10_000) { shown("application-$thread") && shows("Earlier") }
        val old = world.eventPeople(e).applications.filter { !it.waitlist }
        assertTrue("the demo's event has join requests of before", old.isNotEmpty())
        fun top(m: androidx.compose.ui.test.SemanticsMatcher) = compose.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top
        val earlier = top(androidx.compose.ui.test.hasText("Earlier"))
        for (a in old) assertTrue(top(androidx.compose.ui.test.hasTestTag("request-" + sh.belfry.core.model.Requests.groupKey(e.groupId, a.pubkey))) < earlier)
        assertTrue("only who asks is counted", shows("Asking ${old.size + 1}"))
        assertTrue("a holder comes after who asks", top(androidx.compose.ui.test.hasTestTag("application-pod-apply-cccc2345")) > top(androidx.compose.ui.test.hasTestTag("request-" + sh.belfry.core.model.Requests.groupKey(e.groupId, old.last().pubkey))))
    }

    /** The application's own sheet says it too, and claims nothing about the answers. */
    @Test fun theSheetSaysThisPhoneCantRead() {
        applied()
        session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        compose.setContent { BelfryTheme { InDemo { ChannelBars(thread) } } }
        compose.waitUntil(10_000) { shown("appgroup-application") }
        compose.onNodeWithTag("appgroup-application").performClick()
        compose.waitUntil(10_000) { shown("application-cant-read") }
        assertTrue(shows("This phone can’t read the answers yet") && !shows("No answer yet") && !shows("not received"))
    }

    /** Sealed messages this phone can't open: it says so, and never that somebody hasn't answered. */
    @Test fun whatThisPhoneCantReadIsNeverCalledUnanswered() {
        applied()
        session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        compose.setContent { BelfryTheme { InDemo { AnswerOnWebBar(thread) } } }
        compose.waitUntil(10_000) { shown("application-approve") }
        compose.onNodeWithTag("application-approve").performClick()
        compose.waitUntil(10_000) { shows("This phone can’t read the answers yet") }
        assertTrue(!shows("hasn’t answered") && shows("ask a co-host to open it"))
    }
}

/**
 * The switch off (every release until this app can answer there too): with the same belfry, the same records and the same messages,
 * nothing of the hosts' screens is there and an application's group is as 0.29.2 has it.
 */
class ApplicationsOffTest : ApplicationsFixture() {
    override val hostApplications get() = false

    private fun nothingOfIt() {
        for (tag in listOf("appgroup-application", "application-decide", "application-approve", "application-cant-read", "application-$thread", "application-pod-apply-cccc2345")) assertTrue(tag, !shown(tag))
        for (text in listOf("View application", "This phone can’t read", "Have a ticket", "Earlier")) assertTrue(text, !shows(text))
    }

    @Test fun anApplicationsGroupIsAsBefore() {
        applied(); group(); answers("name1" to "Seeds")
        session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.chat.ChannelScreen(thread, onBack = {}) } } }
        compose.waitUntil(10_000) { shown("answer-on-web") && shown("enc3-group-waiting") }
        nothingOfIt()
        assertTrue(shows("applied to") && shows("View event") && shows("No messages yet") && shows("Answer in the web chat for now"))
    }

    @Test fun theGuestListCountsTheJoinRequestsOnly() {
        applied()
        val old = world.eventPeople(e).applications.filter { !it.waitlist }.size
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.GuestListSheet(e) {} } } }
        compose.waitUntil(10_000) { shows("Asking $old") }
        nothingOfIt()
    }

    @Test fun theEventCountsTheJoinRequestsOnly() {
        applied()
        val old = world.eventPeople(e).applications.size
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.EventScreen(e.coord) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("event-tab-people").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("event-tab-people").performClick()
        compose.waitUntil(10_000) { shows("Asking to come · $old") }
    }

    @Test fun theBelfryIsNotAskedForThem() = kotlinx.coroutines.runBlocking {
        assertEquals(null, session.events.loadApplications(e))
        assertTrue(session.events.applications.value.isEmpty())
    }
}

/** Pictures (by hand): the whole screens, as they stand on a phone. */
class ApplicationsShotsTest : ApplicationsFixture() {
    private fun cant() { session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2))) }
    private fun open(tag: String, until: String) { compose.waitUntil(10_000) { shown(tag) }; compose.onNodeWithTag(tag).performClick(); compose.waitUntil(10_000) { shown(until) } }
    @androidx.compose.runtime.Composable private fun Thread() = sh.belfry.app.ui.chat.ChannelScreen(thread, onBack = {})

    @Test fun guestList() {
        applied(); answers("name1" to "Seeds")
        demoScreenShot("applications-guest-list", {
            compose.waitUntil(10_000) { shown("event-tab-people") }
            compose.onNodeWithTag("event-tab-people").performClick()
            compose.waitUntil(10_000) { shown("application-$thread") }
        }) { sh.belfry.app.ui.cards.EventScreen(e.coord) }
    }
    @Test fun theThread() { applied(); group(); answers("name1" to "Seeds"); said(); demoShot("applications-thread", { compose.waitUntil(10_000) { shown("application-approve") } }) { Thread() } }
    @Test fun answersSheet() { applied(); group(); answers("name1" to "Seeds and two spades", "days" to "sat"); said(); demoScreenShot("applications-answers", { open("appgroup-application", "answer-name1") }) { Thread() } }
    @Test fun missingApprove() { applied(); group(); answers("name1" to "Seeds"); said(); demoScreenShot("applications-missing-approve", { compose.waitUntil(10_000) { shown("application-approve") }; compose.onNodeWithTag("application-approve").performClick(); compose.waitUntil(10_000) { shows("Approve anyway") } }) { Thread() } }
    @Test fun cantRead() { applied(); group(); cant(); demoShot("applications-cant-read", { compose.waitUntil(10_000) { shown("application-cant-read") } }) { Thread() } }
    @Test fun cantReadSheet() { applied(); group(); cant(); demoScreenShot("applications-cant-read-sheet", { open("appgroup-application", "application-sheet") }) { Thread() } }
    @Test fun cantReadApprove() { applied(); group(); cant(); demoScreenShot("applications-cant-read-approve", { compose.waitUntil(10_000) { shown("application-approve") }; compose.onNodeWithTag("application-approve").performClick(); compose.waitUntil(10_000) { shows("Approve anyway") } }) { Thread() } }
}
