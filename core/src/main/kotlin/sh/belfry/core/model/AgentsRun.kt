package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

/** What an agent the belfry runs answers with, as people read it: "Claude Haiku", "OpenRouter". */
data class AgentModel(val name: String, val provider: String? = null) {
    val words: String get() = if (provider == null) name else "$name through $provider"
}

/**
 * The agents this belfry runs (belfry.json `agents_run`, `agents_run_models`; server docs/belfry-agents.md §13). The belfry
 * holds the key of such an agent's device, so it can open whatever is encrypted for the agent, answered or not.
 */
data class AgentsRun(val keys: Set<String>, val models: Map<String, AgentModel> = emptyMap()) {
    fun toJson(): JsonObject = buildJsonObject {
        put("keys", JsonArray(keys.map { JsonPrimitive(it) }))
        put("models", buildJsonObject { models.forEach { (k, m) -> put(k, buildJsonObject { put("model_name", JsonPrimitive(m.name)); if (m.provider != null) put("provider", JsonPrimitive(m.provider)) }) } })
    }

    companion object {
        private const val MAX_WORDS = 60

        /** From a belfry.json that was read: no `agents_run` in it = the belfry runs none. */
        fun of(keys: kotlinx.serialization.json.JsonElement?, models: kotlinx.serialization.json.JsonElement?): AgentsRun {
            val run = (keys as? JsonArray)?.mapNotNull { e -> (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Hex::isKey) }?.toSet() ?: emptySet()
            fun word(o: JsonObject, k: String): String? = o.s(k)?.trim()?.takeIf { t -> t.isNotEmpty() && t.length <= MAX_WORDS && t.none { it.isISOControl() } }
            val m = (models as? JsonObject)?.mapNotNull { (k, v) ->
                val o = v.obj() ?: return@mapNotNull null
                if (k in run) word(o, "model_name")?.let { k to AgentModel(it, word(o, "provider")) } else null
            }?.toMap() ?: emptyMap()
            return AgentsRun(run, m)
        }

        /** From [toJson]; null when this copy never knew. */
        fun kept(o: JsonObject?): AgentsRun? = if (o == null) null else of(o["keys"], o["models"])
    }
}

/** Who can read what is encrypted for some people (MSG-110). */
sealed interface Reads {
    /** Nobody but them: the double lock. */
    data object TheyAlone : Reads
    /** The belfry too: it runs these of them. The single lock, whether or not they answer there. */
    data class Belfry(val agents: List<String>) : Reads
    /** Can't be said yet: an agent is among them and this device never read which ones the belfry runs. No lock, no promise. */
    data object Unknown : Reads

    companion object {
        fun of(people: Collection<String>, me: String, run: AgentsRun?, isAgent: (String) -> Boolean): Reads {
            val others = people.filter { it != me }.distinct()
            val here = others.filter { run != null && it in run.keys }
            return when {
                here.isNotEmpty() -> Belfry(here)
                run == null && others.any(isAgent) -> Unknown
                else -> TheyAlone
            }
        }

        fun unknownWords(group: Boolean): String =
            "Not known yet if your belfry can read this ${if (group) "group" else "conversation"}. This device finds out once it reaches the belfry."

        /** "Lou", "Lou and Pip", "Lou, Pip and Ada". */
        fun names(l: List<String>): String = if (l.size < 2) l.firstOrNull() ?: "an agent" else l.dropLast(1).joinToString(", ") + " and " + l.last()

        fun belfryWords(names: List<String>, group: Boolean): String = "Your belfry can read this ${if (group) "group" else "conversation"}: it runs ${names(names)}."

        /** An empty conversation's line. */
        fun empty(r: Reads, many: Boolean): String? = when (r) {
            TheyAlone -> if (many) "Only the people here can read them." else "Only you two can read them."
            is Belfry -> "Your belfry can read what is written here."
            Unknown -> null
        }
    }
}

/** Who can read what PEOPLE get encrypted. */
fun World.reads(people: Collection<String>): Reads = Reads.of(people, me, ctx.agentsRun) { isAgent(it) }
