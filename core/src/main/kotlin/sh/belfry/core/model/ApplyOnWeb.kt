package sh.belfry.core.model

/**
 * Where people apply to an event (docs/event-applications.md; the lead and Xavier, 2026-12-23: applying from the phones isn't
 * wanted, the web is enough). On a belfry whose belfry.json says `"event_applications": "thread"` an application is a private,
 * encrypted thread with the hosts: this app can't make one, so it opens the event's page. It never sends the old way there (a
 * 9021 whose answer the event's whole group can read, or `request`), nor while it doesn't know which belfry this is.
 */
object ApplyOnWeb {
    /** belfry.json `event_applications` as [sh.belfry.core.net.Community.eventApplications] keeps it. */
    const val THREAD = "thread"
    /** The document was read and doesn't say it: join requests, as before. */
    const val NONE = "none"

    /**
     * T is taken on the web. APPS: [THREAD], [NONE], or null (belfry.json not read by this build yet); APPLIES: an application, a
     * place on the waitlist or a priced ticket asked for; QUESTIONS: the event asks its participants something (null: not read).
     * The plain RSVP of an event without tickets carries no answer: it goes to the web only when questions are KNOWN.
     */
    fun needed(apps: String?, t: Ticket, applies: Boolean, questions: Boolean?): Boolean = when {
        apps == NONE -> false
        applies || t.closed || t.prompt.isNotBlank() -> true
        t.implicit -> questions == true
        else -> questions != false
    }

    const val WORDS = "Applying is on the event's page on the web."
}
