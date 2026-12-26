package sh.belfry.core.model

/** The words and small rules of an event's page (boards events/evp-*; the web's EventTop.tsx at 54c6245). */
object EventPage {
    enum class Tab { UPDATES, PEOPLE, CHAT, PHOTOS }

    const val ABOUT = "About the event"
    const val CHECK_IN = "Check people in"
    const val SHOW_TICKET = "Show my ticket"
    const val GET_TICKETS = "Get tickets"
    const val STILL_GOING = "The date or the place changed. Still going?"
    const val NO_UPDATES = "No updates yet. What the hosts announce is shown here."

    fun menuLabel(open: Boolean): String = if (open) "Close the event menu" else "Open the event menu"

    /** "Attendees\n(24)": the number under its word. A meeting has People. */
    fun label(t: Tab, meeting: Boolean, going: Int): String = when (t) {
        Tab.UPDATES -> "Updates"
        Tab.PEOPLE -> (if (meeting) "People" else "Attendees") + if (going > 0) "\n($going)" else ""
        Tab.CHAT -> "Chat"
        Tab.PHOTOS -> "Photos"
    }

    fun hostedBy(names: String, going: Int, maybe: Int): String =
        listOfNotNull("Hosted by $names", if (going > 0) "$going going" else null, if (maybe > 0) "$maybe maybe" else null).joinToString(" · ")

    fun onNow(until: String?): String = "On now" + (until?.let { ", until $it" } ?: "")

    /** What the event is stands on the page until I answered; then it is in ⌄ (a maybe still reads it). */
    fun factsOpen(host: Boolean, st: MyState): Boolean = !host && st != MyState.TICKET && st != MyState.CANT && st != MyState.HOST

    fun isOn(e: CalEvent, start: Long, end: Long, now: Long): Boolean = e.status != EventStatus.CANCELLED && now in start until end

    /** What the field is called: the title up to its first " · ". */
    fun shortTitle(title: String): String = title.substringBefore(" · ").trim().ifEmpty { title }

    fun going(ended: Boolean): String = if (ended) "You went" else "You're going"

    /** The chat with nothing said in it. PART: I have a part in the event. */
    fun emptyChat(going: Int, host: Boolean, part: Boolean): String = when {
        host && going <= 1 -> "Nobody is going yet. Invite people: they'll talk here."
        part -> (if (going <= 1) "1 person is going." else "$going people are going.") + " Nobody has written yet."
        else -> "Join the event to start chatting with the hosts and the others."
    }

    fun readers(own: Boolean): String = if (own) "Only the people going read this chat" else "Members can read this chat"
    fun readersWhole(own: Boolean, closed: Boolean): String = when {
        own -> "The people going and the hosts read and write here. Nobody else sees it."
        closed -> "Every member can read it. Only the people going and the hosts write here."
        else -> "Every member can read it. The people going and the hosts write here."
    }
}
