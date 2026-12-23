package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s

/**
 * An event's applications for its hosts (open-belfry/server docs/event-applications.md §8, §9; the web's applications.ts and
 * Applications.tsx): the belfry's records, which never hold an answer, and how the answers in each encrypted thread are shown.
 * HOLDER: a ticket holder with a thread and no application: nothing to decide.
 */
data class AppRecord(
    val id: String?, val holder: Boolean, val state: State?, val ticket: String?, val waitlist: Boolean, val answersSent: Boolean,
    val pubkey: String?, val person: String?, val thread: String, val hosts: String, val decidedBy: String? = null, val viaAirtable: Boolean = false,
) {
    enum class State { PENDING, APPROVED, PAID, IN, DECLINED, WITHDRAWN }

    fun json(): JsonObject = buildJsonObject {
        fun p(k: String, v: String?) { if (v != null) put(k, JsonPrimitive(v)) }
        p("id", id); p("kind", if (holder) "holder" else "application"); p("state", state?.name?.lowercase()); p("ticket", ticket)
        put("waitlist", JsonPrimitive(waitlist)); if (answersSent) put("answers_sent_at", JsonPrimitive(1))
        p("pubkey", pubkey); p("thread", thread); p("hosts", hosts)
        if (person != null) put("person", buildJsonObject { put("name", JsonPrimitive(person)) })
        if (decidedBy != null) put("decided_by", buildJsonObject { put("name", JsonPrimitive(decidedBy)) })
        if (viaAirtable) p("decided_via", "airtable")
    }

    companion object {
        private val HEX64 = Regex("^[0-9a-f]{64}$")
        /** An id or a date may be a number or a text. */
        private fun any(el: JsonElement?): String? = (el as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
        private fun name(el: JsonElement?, max: Int): String? = el.obj()?.s("name")?.trim()?.take(max)?.takeIf { it.isNotEmpty() }

        /** A record as the belfry sent it, checked; anything odd = null. */
        fun of(raw: JsonElement?, holder: Boolean): AppRecord? {
            val r = raw.obj() ?: return null
            val thread = r.s("thread")?.takeIf(AppGroups::isThread) ?: return null
            val hosts = r.s("hosts")?.takeIf(AppGroups::isHosts) ?: return null
            val state = r.s("state")?.let { v -> State.entries.firstOrNull { it.name.lowercase() == v } }
            val isHolder = holder || r.s("kind") == "holder"
            if (!isHolder && state == null) return null
            return AppRecord(
                any(r["id"]), isHolder, state, r.s("ticket"), (r["waitlist"] as? JsonPrimitive)?.contentOrNull == "true",
                any(r["answers_sent_at"]) != null, r.s("pubkey")?.takeIf(HEX64::matches), name(r["person"], 100), thread, hosts,
                name(r["decided_by"], 60), r.s("decided_via") == "airtable",
            )
        }
    }
}

data class ApplicationList(val applications: List<AppRecord>, val holders: List<AppRecord>) {
    val all: List<AppRecord> get() = applications + holders
    /** Who asks and waits for the hosts: what "Asking N" and "N people ask to come" count (the lead, 2026-12-23). */
    val asking: List<AppRecord> get() = applications.filter { it.state == AppRecord.State.PENDING }
    /** Already answered (approved, declined) or withdrawn. */
    val earlier: List<AppRecord> get() = applications.filter { it.state != AppRecord.State.PENDING }

    fun json(): JsonObject = buildJsonObject { put("applications", JsonArray(applications.map { it.json() })); put("holders", JsonArray(holders.map { it.json() })) }

    companion object {
        fun of(body: JsonObject): ApplicationList {
            fun l(k: String, holder: Boolean) = (body[k] as? JsonArray).orEmpty().mapNotNull { AppRecord.of(it, holder) }.distinctBy { it.thread }
            return ApplicationList(l("applications", false), l("holders", true))
        }
    }
}

/** What a host sees of someone's answers. */
object Applications {
    const val LOAD_FAILED = "The applications could not be loaded."
    const val VIEW = "View application"
    const val EARLIER = "Earlier"
    /** Ticket holders who never applied: they don't ask. */
    const val HOLDERS_MISSING = "Have a ticket, answers missing"
    const val HOLDERS = "Have a ticket"
    const val NOT_RECEIVED = "Answers not received yet."
    const val NO_QUESTIONS = "No questions asked."
    /** The lead's words (2026-12-23), only when there are sealed messages here this phone can't open. */
    const val OPENING = "Opening the answers…"
    const val CANT_READ = "This phone can’t read the answers yet."
    const val CANT_READ_HELP = "Open the event on another device you use, or ask a co-host to open it."
    const val APPROVE = "Approve"
    const val APPROVE_ANYWAY = "Approve anyway"
    const val DECLINE = "Decline"
    const val MARK_PAID = "Mark paid"

    private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    /** What is asked for ticket T: its own question first, then the hosts' ([form]; null when the event has none). */
    fun asked(form: QuestionForm?, e: CalEvent, t: Ticket?): QuestionForm {
        val own = t?.prompt?.trim()?.takeIf { it.isNotEmpty() }?.let { QuestionForm.Field(QuestionForm.PROMPT, QuestionForm.Render.PARAGRAPH, it.take(500), emptyList(), t.closed) }
        val fields = listOfNotNull(own) + form?.fields.orEmpty().filter { it.id != QuestionForm.PROMPT }
        return form?.copy(fields = fields) ?: QuestionForm("", e.creator, e.d, 0, fields)
    }

    /** "Approved by Ada via Airtable": who decided, when the belfry says. */
    fun decided(r: AppRecord): String? {
        val by = r.decidedBy ?: return null
        val verb = when (r.state) { AppRecord.State.DECLINED -> "Declined"; AppRecord.State.APPROVED, AppRecord.State.PAID, AppRecord.State.IN -> "Approved"; else -> return null }
        return "$verb by $by" + if (r.viaAirtable) " via Airtable" else ""
    }

    fun state(r: AppRecord): String {
        val d = decided(r)
        return when (r.state) {
            null -> "Holds a ticket"
            AppRecord.State.PENDING -> "Asking"
            AppRecord.State.APPROVED -> (d ?: "Approved") + ", not paid yet"
            AppRecord.State.PAID, AppRecord.State.IN -> if (r.holder) "Holds a ticket" else listOfNotNull("In", d).joinToString(" · ")
            AppRecord.State.DECLINED -> d ?: "Declined"
            AppRecord.State.WITHDRAWN -> "Withdrew"
        }
    }

    /** How far someone's answers are. UNKNOWN: they were sent, or something here is sealed, but this phone hasn't read them: it never says "hasn't answered". */
    enum class Got { NOT_ASKED, NONE, UNKNOWN, SOME, ALL }

    /** SEALED: messages of the thread are here that this phone hasn't opened (yet). */
    fun got(r: AppRecord, form: QuestionForm?, a: QuestionForm.Answers?, sealed: Boolean): Got = when {
        form != null && form.fields.isEmpty() -> Got.NOT_ASKED
        a == null -> if (r.answersSent || sealed) Got.UNKNOWN else Got.NONE
        form != null && form.unanswered(a).isNotEmpty() -> Got.SOME
        else -> Got.ALL
    }

    /** A row's second line. MISSING: how many required questions have no answer. */
    fun line(r: AppRecord, got: Got, missing: Int): String {
        val state = state(r).takeIf { r.state != AppRecord.State.PENDING || got == Got.NOT_ASKED }
        val answers = when (got) { Got.NOT_ASKED -> null; Got.NONE -> "No answers yet"; Got.UNKNOWN, Got.ALL -> "Answers sent"; Got.SOME -> "Answers sent · $missing unanswered" }
        return listOfNotNull(state, "Waitlist".takeIf { r.waitlist }, answers).joinToString(" · ")
    }

    fun missingLine(n: Int): String = "Hasn’t answered " + plural(n, "question", "questions")
    fun warnTitle(first: String, n: Int): String = "$first hasn’t answered " + plural(n, "required question", "required questions")
    fun warnText(first: String): String = "You can approve anyway, or ask $first first."
    fun declineTitle(first: String): String = "Decline $first?"
    fun declineText(first: String): String = "$first gets one e-mail, without a reason."
    fun title(first: String, holder: Boolean): String = "$first’s " + if (holder) "answers" else "application"

    /** An answer in words: options by their labels, an unknown one left out; "" = none. */
    fun words(f: QuestionForm.Field, v: String?): String = when {
        v.isNullOrBlank() -> ""
        f.render.text -> v.trim()
        else -> v.split(';').mapNotNull { id -> f.options.firstOrNull { it.id == id }?.label }.joinToString(", ")
    }

    /**
     * WHO's answers in their thread as shown (the web's shownAnswers): the current ones when they say something, else their newest
     * that does. An answer to a question the form doesn't have (any more) is shown too, under the words it brought. What counts as
     * unanswered never uses this.
     */
    fun shown(events: Collection<Event>, who: String, d: String, form: QuestionForm): Pair<QuestionForm, Map<String, String>> {
        val theirs = events.filter { it.kind == QuestionForm.ANSWERS && it.pubkey == who }.sortedWith(compareByDescending<Event> { it.createdAt }.thenBy { it.id })
        fun values(e: Event) = LinkedHashMap<String, String>().also { m -> for (t in e.tags) if (t.size >= 3 && t[0] == "response") m.putIfAbsent(t[1], t[2]) }
        val now = QuestionForm.answers(theirs, who, d)
        val src = theirs.firstOrNull { it.id == now?.id && values(it).values.any(String::isNotBlank) } ?: theirs.firstOrNull { e -> values(e).values.any(String::isNotBlank) }
            ?: return form to now?.values.orEmpty()
        val vals = values(src)
        val known = form.fields.map { it.id }.toSet()
        val extra = vals.filter { (k, v) -> k !in known && v.isNotBlank() }.keys.map { k ->
            val label = src.tags.firstOrNull { it.size >= 4 && it[0] == "response" && it[1] == k }?.let { parseJsonOrNull(it[3]).obj()?.s("label") }?.trim()?.take(500)
            QuestionForm.Field(k, QuestionForm.Render.PARAGRAPH, label?.takeIf { it.isNotEmpty() } ?: if (k == QuestionForm.PROMPT) "Answer" else k, emptyList(), false)
        }
        return form.copy(fields = form.fields + extra) to vals
    }
}

/** I see E's applications: its own hosts only, never a belfry admin as such (`e.hosts` names those too). A guest co-host's event comes from the belfry. */
fun World.hostsApplications(e: CalEvent): Boolean = decidesFor(e) || (e.remote && me in e.hosts)

/** WHO's current answers to event D in THREAD, as this device opened them. */
fun World.answersIn(thread: String, who: String, d: String): QuestionForm.Answers? = QuestionForm.answers(groupEventsSorted(thread), who, d)

/** WHO's answers in THREAD to show ([Applications.shown]). */
fun World.shownAnswers(thread: String, who: String, d: String, form: QuestionForm): Pair<QuestionForm, Map<String, String>> = Applications.shown(groupEventsSorted(thread), who, d, form)
