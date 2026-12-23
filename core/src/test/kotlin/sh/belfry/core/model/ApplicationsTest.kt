package sh.belfry.core.model

import sh.belfry.core.model.AppRecord.State
import sh.belfry.core.model.Applications.Got
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** An event's applications for its hosts: the belfry's records, what a row says, and the answers shown. */
class ApplicationsTest {
    private val noor = "a".repeat(64)
    private fun json(s: String) = parseJsonOrNull(s)
    private fun rec(state: State? = State.PENDING, holder: Boolean = false, sent: Boolean = false, by: String? = null, airtable: Boolean = false, waitlist: Boolean = false) =
        AppRecord("7", holder, state, "t", waitlist, sent, noor, "Noor Haddad", "pod-apply-abcd2345", "pod-hosts-abcd2345", by, airtable)
    private val form = QuestionForm.parsed(json("""{"id":"x","author":"b","d":"ev1","coord":"c","at":5,"fields":[
        {"id":"name1","render":"shortText","label":"What will you bring?","options":[],"required":true},
        {"id":"days","render":"checkboxes","label":"Which days?","options":[{"id":"sat","label":"Saturday"},{"id":"sun","label":"Sunday"}],"required":true},
        {"id":"broken","render":"slider","label":"?","options":[],"required":true},
        {"id":"none1","render":"radioButton","label":"No options","options":[],"required":true}]}"""))!!

    @Test fun theBelfrysRecords() {
        val l = ApplicationList.of(json("""{"applications":[
            {"id":7,"kind":"application","event":"ev1","ticket":"t","waitlist":true,"state":"pending","answers_sent_at":1800000000,"person":{"name":"Noor Haddad","email":"noor@example.org"},"thread":"pod-apply-abcd2345","hosts":"pod-hosts-abcd2345","pubkey":"$noor"},
            {"id":8,"state":"dreaming","thread":"pod-apply-bbbb2345","hosts":"pod-hosts-abcd2345"},
            {"id":9,"state":"declined","thread":"general","hosts":"pod-hosts-abcd2345"}],
            "holders":[{"kind":"holder","state":null,"thread":"pod-apply-cccc2345","hosts":"pod-hosts-abcd2345","pubkey":"$noor"}],"earlier":[]}""").obj()!!)
        assertEquals(listOf("7"), l.applications.map { it.id }, "an unknown state or a thread that isn't one is left out")
        assertEquals(rec(sent = true, waitlist = true), l.applications.single())
        assertEquals(1, l.holders.size, "a holder without an application is there")
        assertEquals(l, ApplicationList.of(l.json()), "kept and read back the same")
        assertFalse(l.json().toString().contains("example.org"), "no e-mail address is kept")
    }

    @Test fun whatARowSays() {
        fun line(r: AppRecord, a: QuestionForm.Answers?, f: QuestionForm? = form, cant: Boolean = false) = Applications.line(r, Applications.got(r, f, a, sealed = cant), a?.let { f?.unanswered(it)?.size } ?: 0)
        fun ans(vararg v: Pair<String, String>) = QuestionForm.Answers("i", 1, null, mapOf(*v))
        assertEquals(listOf("name1", "days"), form.fields.map { it.id }, "broken fields left out")
        assertEquals("No answers yet", line(rec(), null))
        assertEquals("Answers sent", line(rec(sent = true), null), "sent, not read here: never \"unanswered\"")
        assertEquals("Answers sent", line(rec(), null, cant = true), "something sealed is here")
        assertEquals("Answers sent · 1 unanswered", line(rec(), ans("name1" to "Seeds", "days" to "mon")))
        assertEquals("Answers sent", line(rec(), ans("name1" to "Seeds", "days" to "sat;sun")))
        assertEquals("Asking", line(rec(), null, form.copy(fields = emptyList())))
        assertEquals("Answers sent", line(rec(sent = true), null, null), "the questions aren't known here")
        assertEquals("Waitlist · No answers yet", line(rec(waitlist = true), null))
        assertEquals("Holds a ticket · No answers yet", line(rec(state = null, holder = true), null))
        assertEquals("Declined by Ada via Airtable", Applications.state(rec(State.DECLINED, by = "Ada", airtable = true)))
        assertEquals("Approved by Ada, not paid yet", Applications.state(rec(State.APPROVED, by = "Ada")))
        assertEquals("In · Approved by Ada", Applications.state(rec(State.IN, by = "Ada")))
        assertEquals("Saturday, Sunday", Applications.words(form.fields[1], "sat;sun;mon"))
    }

    @Test fun theAnswersShown() {
        fun said(n: Int, at: Long, vararg r: List<String>, who: String = noor, d: String = "ev1") =
            Event("$n".padStart(64, '0'), who, at, 1069, listOf(listOf("h", "pod-apply-abcd2345"), listOf("a", "30168:${"b".repeat(64)}:$d")) + r.map { listOf("response") + it }, "")
        val first = said(1, 10, listOf("name1", "Seeds", "{}"))
        val other = said(2, 20, listOf("oldq1", "By train", """{"label":"How do you travel?"}"""), listOf("prompt", "To learn", "{}"))
        val (f, v) = Applications.shown(listOf(first, other, said(3, 30, listOf("name1", "Not mine"), who = "c".repeat(64))), noor, "ev1", form)
        assertEquals(mapOf("oldq1" to "By train", "prompt" to "To learn"), v, "the newest replaces the earlier one whole; only theirs")
        assertEquals(listOf("What will you bring?", "Which days?", "How do you travel?", "Answer"), f.fields.map { it.label }, "a question the form no longer has keeps its words")
        assertEquals(mapOf("name1" to "Seeds"), Applications.shown(listOf(first, said(4, 40)), noor, "ev1", form).second, "a newer one that says nothing doesn't hide what was said")
        assertEquals(emptyMap(), Applications.shown(emptyList(), noor, "ev1", form).second)
        assertNull(QuestionForm.parsed(null))
    }
}
