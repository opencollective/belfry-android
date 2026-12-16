package sh.belfry.core.engine

import sh.belfry.core.net.AgentPromptApi
import sh.belfry.core.net.AgentPromptState
import sh.belfry.core.net.AgentPromptText

/**
 * My agent's prompt (docs/belfry-agents.md §12): `Session.agentPrompt`. Asked on each profile view, kept in memory for the
 * session only (never in the store). Save waits for the belfry's answer, as the web's (the screen says "Saving…"); never the
 * outbox. The demo runs every agent of mine and answers on the device.
 */
class AgentPromptService internal constructor(private val s: Session) {
    private val kept = HashMap<String, AgentPromptState>()
    private val demoPrompts = HashMap<String, String>()

    /** The last answer for PK, if one came this session. */
    fun known(pk: String): AgentPromptState? = kept[pk]

    /** Null = no Prompt part (run elsewhere, or not mine). Throws when the belfry can't be reached. */
    suspend fun read(pk: String): AgentPromptState? {
        val st = if (s.localOnly) AgentPromptState(demoPrompts[pk].orEmpty(), AgentPromptText.MAX)
        else s.apiCall(write = false) { AgentPromptApi(it, s.signer).get(pk) }
        if (st == null) kept.remove(pk) else kept[pk] = st
        return st
    }

    suspend fun save(pk: String, prompt: String): AgentPromptState {
        s.checkWrite()
        val st = if (s.localOnly) {
            val t = prompt.trim()
            if (t.length > AgentPromptText.MAX) throw sh.belfry.core.net.ApiException("invalid", 422, AgentPromptText.WORDS.getValue("invalid"))
            demoPrompts[pk] = t
            AgentPromptState(t, AgentPromptText.MAX)
        } else s.apiCall(write = true) { AgentPromptApi(it, s.signer).set(pk, prompt) }
        kept[pk] = st
        return st
    }
}
