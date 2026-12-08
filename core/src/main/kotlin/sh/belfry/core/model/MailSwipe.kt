package sh.belfry.core.model

/**
 * An e-mail thread's row swipes like the iPhone's (Xavier 2026-12-08: "swipe left and right on android like on iphone
 * to assign or close or delete an email thread"; iOS App/Sources/MailSwipe.swift, open-belfry/ios ee06571, which
 * follows collective.email and the lead's ruling of 2026-12-01).
 *
 * - Toward the end (right): Me (not when it is already mine), further: Someone else… (the people list). Not on a
 *   closed thread, only for someone who may write here.
 * - Toward the start (left): Close (Reopen on a closed one), further: Delete, for the channel's stewards and the
 *   belfry's admins only, with no question first (Xavier, 2026-12-08). Delete = the queued `/message-delete` of
 *   CH-96 (`Session.deleteMailThread`): the row leaves at once and comes back if the belfry refuses.
 *
 * Every rule and word here; the app draws them (`ui/kit/SwipeRow`). Pure, for tests.
 */
object MailSwipe {
    enum class Action(val id: String, val word: String) {
        ME("me", "Me"),
        ELSE("else", "Someone else…"),
        CLOSE("close", "Close"),
        REOPEN("reopen", "Reopen"),
        DELETE("delete", "Delete"),
    }

    /** The first stage starts this far (dp), the second this far: the iPhone's distances. */
    const val FIRST_DP = 80f
    const val SECOND_DP = 190f

    /** What a swipe toward the end offers, in stage order. */
    fun leading(status: CardStatus, assignee: String?, me: String, mayWrite: Boolean): List<Action> {
        if (!mayWrite || status == CardStatus.CLOSED) return emptyList()
        return listOfNotNull(Action.ME.takeIf { assignee != me }, Action.ELSE)
    }

    /** What a swipe toward the start offers, in stage order. */
    fun trailing(status: CardStatus, mayWrite: Boolean, steward: Boolean): List<Action> {
        if (!mayWrite) return emptyList()
        return listOfNotNull(if (status == CardStatus.CLOSED) Action.REOPEN else Action.CLOSE, Action.DELETE.takeIf { steward })
    }

    /**
     * The action a pull of DX (px; > 0 toward the end) chooses when the finger lifts: the second stage past [second]
     * when there is one, else the first past [first], else none.
     */
    fun <T> chosen(dx: Float, first: Float, second: Float, leading: List<T>, trailing: List<T>): T? {
        val list = if (dx >= 0f) leading else trailing
        val m = kotlin.math.abs(dx)
        val one = list.firstOrNull() ?: return null
        if (m < first) return null
        return if (m >= second && list.size > 1) list[1] else one
    }

    /** The stage a pull is at (0, 1, 2): a change is felt (haptics). */
    fun <T> stage(dx: Float, first: Float, second: Float, leading: List<T>, trailing: List<T>): Int {
        val a = chosen(dx, first, second, leading, trailing) ?: return 0
        val list = if (dx >= 0f) leading else trailing
        return list.indexOf(a) + 1
    }

    /** The queued call's key of a thread's delete (CH-96). */
    const val DELETE_PREFIX = "message-delete:"
    fun deleteKey(threadId: String) = DELETE_PREFIX + threadId
}

/** A delete of this e-mail thread waits in the outbox (not refused): the lists leave it out meanwhile. */
fun World.deletingMail(threadId: String): Boolean = threadId in mailDeletes

/** What the channel lists of its e-mail threads (CH-96 `shown`), without those being deleted. */
fun World.mailShown(groupId: String): List<InboxThread> {
    val all = mailThreads(groupId).shown
    val gone = mailDeletes
    return if (gone.isEmpty()) all else all.filter { it.id !in gone }
}
