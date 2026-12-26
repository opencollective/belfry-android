package sh.belfry.core.model

/** What signing out would lose on this phone. */
object LeavingText {
    /** Null: nothing. */
    fun lost(messages: Int, recordings: Int): String? {
        val m = if (messages > 0) "$messages ${if (messages == 1) "message" else "messages"}" else null
        val r = if (recordings > 0) "$recordings ${if (recordings == 1) "recording" else "recordings"}" else null
        if (m == null && r == null) return null
        val one = messages + recordings == 1
        return when {
            r == null -> "$m ${if (one) "is" else "are"} not sent yet"
            m == null -> "$r ${if (one) "is" else "are"} not posted yet"
            else -> "$m and $r are not sent yet"
        } + " and will be lost. Sign out anyway?"
    }
}
