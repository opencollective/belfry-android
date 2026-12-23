package sh.belfry.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import sh.belfry.core.model.hostsApplications
import sh.belfry.core.nostr.Event

/** An application as its event's host sees it: the row, the answers, Approve and Decline, and what this phone can't open. */
abstract class ApplicationsFixture : DemoShots() {
    protected val thread = "pod-apply-abcd2345"
    protected val who = Demo.lena.pubkey
    protected val e: CalEvent by lazy { world.calendar.first { !it.meeting && world.hostsApplications(it) } }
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
    protected fun shown(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    protected fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}

class ApplicationsTest : ApplicationsFixture() {
    @Test fun aRowOpensThePersonsThread() {
        applied(); answers("name1" to "Seeds")
        compose.setContent { BelfryTheme { InDemo { androidx.compose.foundation.layout.Column { ApplicationRows(e) {} } } } }
        compose.waitUntil(10_000) { shown("application-$thread") }
        assertTrue(shows("Answers sent · 1 unanswered"))
        assertTrue("a ticket holder without an application is there", shown("application-pod-apply-cccc2345") && shows("Holds a ticket"))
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

/** Pictures (by hand). */
class ApplicationsShotsTest : ApplicationsFixture() {
    @Test fun rows() { applied(); answers("name1" to "Seeds"); demoShot("applications-rows") { androidx.compose.foundation.layout.Column { ApplicationRows(e) {} } } }
    @Test fun thread() { applied(); answers("name1" to "Seeds"); demoShot("applications-thread") { androidx.compose.foundation.layout.Column { ChannelBars(thread); AnswerOnWebBar(thread) } } }
    @Test fun answers() {
        applied(); answers("name1" to "Seeds and two spades", "days" to "sat")
        demoScreenShot("applications-answers", { compose.waitUntil(10_000) { shown("appgroup-application") }; compose.onNodeWithTag("appgroup-application").performClick(); compose.waitUntil(10_000) { shown("answer-name1") } }) { ChannelBars(thread) }
    }
    @Test fun cantReadApprove() {
        applied(); session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        demoScreenShot("applications-cant-read-approve", { compose.waitUntil(10_000) { shown("application-approve") }; compose.onNodeWithTag("application-approve").performClick(); compose.waitUntil(10_000) { shows("ask a co-host to open it") } }) { AnswerOnWebBar(thread) }
    }
    @Test fun missingApprove() {
        applied(); answers("name1" to "Seeds")
        demoScreenShot("applications-missing-approve", { compose.waitUntil(10_000) { shown("application-approve") }; compose.onNodeWithTag("application-approve").performClick(); compose.waitUntil(10_000) { shows("Approve anyway") } }) { AnswerOnWebBar(thread) }
    }
    @Test fun cantRead() {
        applied(); session.demoEnc3View = DemoEnc3View(privateGroups = setOf(thread), waiting = mapOf(thread to (0 to 2)))
        demoShot("applications-cant-read") { androidx.compose.foundation.layout.Column { ChannelBars(thread); sh.belfry.app.ui.people.GroupWaitingLine(thread); AnswerOnWebBar(thread) } }
    }
}
