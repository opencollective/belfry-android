package sh.belfry.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.s

/*
 * My agent's prompt (open-belfry/server docs/belfry-agents.md §12; boards home/agent-prompt-*; the web's src/ui/AgentPrompt.tsx):
 * `GET|POST <api>/agents/<pubkey>/prompt`, NIP-98 by the agent's owner. 404 `not_run_here` = an agent run elsewhere: no
 * Prompt part. A 403 on the read = our owner data disagrees with the belfry's: hide it too. Never kept on the phone.
 */

/** The prompt and its limit. */
data class AgentPromptState(val prompt: String, val max: Int)

class AgentPromptApi(private val api: BelfryApi, private val signer: Signer) {
    private fun url(pk: String) = api.community.apiBase + "/agents/" + pk + "/prompt"

    private fun read(b: JsonObject) = AgentPromptState(b.s("prompt").orEmpty(), (b["max"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: AgentPromptText.MAX)

    /** Null = nothing to show (not run here, or not mine as the belfry sees it). */
    suspend fun get(pk: String): AgentPromptState? {
        val (status, b) = api.signedFetch(signer, url(pk), "GET")
        if (status == 404 || status == 403) return null
        if (status !in 200..299 || b == null) throw ApiException(if (status == 0) "network" else "http", status, AgentPromptText.SAVE_FAILED)
        return read(b)
    }

    suspend fun set(pk: String, prompt: String): AgentPromptState {
        val (status, b) = api.signedFetch(signer, url(pk), "POST", buildJsonObject { put("prompt", JsonPrimitive(prompt.trim())) })
        if (status !in 200..299 || b == null) {
            val code = b?.s("error")?.ifEmpty { null } ?: if (status == 0) "network" else "http"
            throw ApiException(code, status, AgentPromptText.WORDS[code] ?: AgentPromptText.SAVE_FAILED)
        }
        return read(b)
    }
}

/** Every word of the prompt's parts (the web's AgentPrompt.tsx). */
object AgentPromptText {
    const val MAX = 4000
    const val ONLY_YOU = "Only you see this"
    const val NAME = "Name"
    const val PROMPT = "Prompt"
    const val WRITE = "Write a prompt"
    const val NONE = "This agent has no prompt here."
    const val OFFLINE = "No connection to the belfry: the prompt opens as soon as it is back."
    const val SAVE = "Save"
    const val SAVING = "Saving…"
    const val DISCARD_TITLE = "Discard your changes?"
    const val DISCARD = "Discard changes"
    const val KEEP = "Keep editing"
    const val SAVE_FAILED = "Couldn’t save. Your text is still here. Check the connection and try Save again."
    val WORDS = mapOf(
        "not_owner" to "Only its owner can change its prompt.",
        "invalid" to "A prompt of up to 4,000 characters.",
    )

    fun writeSub(name: String) = "Tell $name what to do and how."
    fun placeholder(name: String) = "What should $name do, and how? For example: keep the garden rota and post a reminder the evening before each shift."
    fun keeps(name: String) = "$name keeps its saved prompt."
    fun follows(name: String) = "$name follows it from its next answer. Only you see it."
    /** "321 / 4,000". */
    fun count(n: Int, max: Int) = "%,d / %,d".format(java.util.Locale.ENGLISH, n, max)
    /** Null while it fits, else "12 characters too many." */
    fun over(text: String, max: Int): String? = (text.trim().length - max).takeIf { it > 0 }?.let { "%,d %s too many.".format(java.util.Locale.ENGLISH, it, if (it == 1) "character" else "characters") }
    /** Save is on once the text changed and fits. */
    fun canSave(text: String, saved: String, max: Int) = text.trim() != saved.trim() && text.trim().length <= max
}
