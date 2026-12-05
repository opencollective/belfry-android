package sh.belfry.core.engine

import kotlinx.coroutines.delay
import sh.belfry.core.model.Named

/**
 * The people added by name to a new meeting (UI-76: no button spins for an answer that never
 * comes). The meeting itself is already in the outbox; each name is an account asked of the belfry
 * (`POST /meeting-guests`). The belfry may not know the meeting's chat yet: asked again a few times.
 * But no connection (offline, or a first try that could not reach the belfry) ends it at once:
 * the names not added yet are said, and added from the meeting later.
 */
internal object MeetingGuests {
    /** Tries for one name while the belfry does not know the chat yet (waits 1 s, 2 s, 3 s… between). */
    const val TRIES = 5
    /** All the waiting between tries, for every name together, stays under this. */
    const val WAIT_BUDGET_MS = 10_000L

    /** The belfry may not have seen the meeting's chat yet, or its signer is busy: worth another try. */
    val RETRY_LATER = setOf("no_channel", "not_host", "signer")

    /** No connection: never tried again here. */
    fun offline(code: String): Boolean = code == "network"

    /** What adding them did: the keys of those added, the names of those not, and why (the first refusal). */
    data class Result(val keys: List<String>, val missing: List<String>, val why: ActionException?, val offline: Boolean) {
        /** The words for the person, or null when everyone was added. */
        val message: String? get() = if (missing.isEmpty()) null else words(missing, why, offline)
    }

    /**
     * Adds each of NAMED through ADD (its key, or [ActionException]). ONLINE false: nobody is asked.
     * A network failure stops at once (the rest are not asked); another refusal skips that name.
     */
    suspend fun add(
        named: List<Named>,
        online: Boolean,
        add: suspend (Named) -> String,
        wait: suspend (Long) -> Unit = { delay(it) },
    ): Result {
        val names = named.map { it.name.trim().take(100) }
        if (!online) return Result(emptyList(), names, null, true)
        val keys = ArrayList<String>()
        val missing = ArrayList<String>()
        var why: ActionException? = null
        var waited = 0L
        for ((i, n) in named.withIndex()) {
            var tries = 0
            while (true) {
                try {
                    keys.add(add(n))
                    break
                } catch (x: ActionException) {
                    if (offline(x.code)) return Result(keys, missing + names.drop(i), x, true)
                    val pause = 1000L * (tries + 1)
                    if (x.code !in RETRY_LATER || tries + 1 >= TRIES || waited + pause > WAIT_BUDGET_MS) {
                        missing.add(names[i])
                        if (why == null) why = x
                        break
                    }
                    tries++
                    waited += pause
                    wait(pause)
                }
            }
        }
        return Result(keys, missing, why, false)
    }

    /** "Ines", "Ines and Omar", "Ines, Omar and Lou". */
    fun list(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    fun words(missing: List<String>, why: ActionException?, offline: Boolean): String {
        val who = list(missing)
        return if (offline) "The meeting is made. No connection: $who could not be added yet. Add them from the meeting when you are back online."
        else "The meeting is made, but $who could not be added: ${why?.message ?: "That did not work."} Add them from the meeting."
    }
}

/** The meeting is made (its id [d]) but some people added by name are not in it yet ([missing]). Code `named`. */
class MeetingNamedException(val d: String, val missing: List<String>, val offline: Boolean, message: String) : ActionException("named", message)
