package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.parseJsonOrNull

/**
 * The hosts' questions for an event and someone's answers, READING (open-belfry/server docs/event-applications.md §11, EV-86, EV-90):
 * NIP-101 forms, a kind 30168 per event and a kind 1069 inside the participant's encrypted thread. A port of the web's
 * `src/core/forms.ts` (change both together), checked by `vectors/event-forms.json` (the web's vectors/forms.json, byte for byte).
 *
 * Never log an answer's text.
 */
data class QuestionForm(val id: String, val author: String, val d: String, val at: Long, val fields: List<Field>) {
    enum class Render(val wire: String, val text: Boolean) {
        SHORT("shortText", true), PARAGRAPH("paragraph", true), RADIO("radioButton", false), CHECKBOXES("checkboxes", false),
    }
    data class Option(val id: String, val label: String)
    /** TICKETS: whom it is for (their ticket's d); null = everyone. Read, not applied yet (EV-91). */
    data class Field(val id: String, val render: Render, val label: String, val options: List<Option>, val required: Boolean, val tickets: List<String>? = null)

    val coord: String get() = "$KIND:$author:$d"

    /** Someone's newest answers: they replace every earlier one whole. VALUES: field id → text, or option ids joined by ";". */
    data class Answers(val id: String, val at: Long, val ticket: String?, val values: Map<String, String>)

    companion object {
        const val KIND = 30168
        const val ANSWERS = 1069
        /** The ticket's own question is answered under this id. */
        const val PROMPT = "prompt"
        private val FIELD_ID = Regex("^[a-z0-9]{4,8}$")
        private const val MAX_FIELDS = 50
        private const val MAX_LABEL = 500
        private const val MAX_OPTIONS = 50
        private const val MAX_ANSWER = 5000

        /** Newest first; the same second: the lowest id. */
        private val NEWEST = compareByDescending<Event> { it.createdAt }.thenBy { it.id }
        private fun tag(e: Event, k: String): String? = e.tags.firstOrNull { it.isNotEmpty() && it[0] == k }?.getOrNull(1)
        private fun str(el: JsonElement?): String? = (el as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** One `["field", id, type, label, options, settings]`, or null when it breaks a rule. */
        fun field(t: List<String>): Field? {
            if (t.size < 6 || t[0] != "field") return null
            val (id, type, label) = Triple(t[1], t[2], t[3])
            if (!(FIELD_ID.matches(id) || id == PROMPT) || (type != "text" && type != "option") || label.isBlank() || label.length > MAX_LABEL) return null
            val s = parseJsonOrNull(t[5]) as? JsonObject ?: return null
            val text = type == "text"
            val render = when (val r = s["renderElement"]) {
                null, JsonNull -> if (text) Render.SHORT else Render.RADIO
                else -> Render.entries.firstOrNull { it.wire == str(r) && it.text == text } ?: return null
            }
            var options = emptyList<Option>()
            if (!text) {
                val o = parseJsonOrNull(t[4]) as? JsonArray ?: return null
                if (o.isEmpty() || o.size > MAX_OPTIONS) return null
                options = o.map { x ->
                    val a = x as? JsonArray ?: return null
                    val oid = str(a.getOrNull(0)); val ol = str(a.getOrNull(1))
                    if (oid.isNullOrEmpty() || ';' in oid || ol.isNullOrBlank()) return null
                    Option(oid, ol)
                }
                if (options.distinctBy { it.id }.size != options.size) return null
            }
            val tickets = (s["tickets"] as? JsonArray)?.mapNotNull { str(it)?.takeIf(String::isNotEmpty) }?.distinct()?.takeIf { it.isNotEmpty() }
            val required = (s["required"] as? JsonPrimitive)?.let { !it.isString && it.booleanOrNull == true } == true
            return Field(id, render, label.trim(), options, required, tickets)
        }

        /** The event's form: the newest 30168 with d = EVENT_ID by one of its current HOSTS. A broken field is left out; a repeated id keeps its first. */
        fun current(events: Collection<Event>, eventId: String, hosts: Collection<String>): QuestionForm? {
            val e = events.filter { it.kind == KIND && it.pubkey in hosts && tag(it, "d") == eventId }.minWithOrNull(NEWEST) ?: return null
            return QuestionForm(e.id, e.pubkey, eventId, e.createdAt, e.tags.mapNotNull(::field).distinctBy { it.id }.take(MAX_FIELDS))
        }

        /** `GET /events/<link>`'s `questions`: the belfry's own reading of the form, each field checked again; null = none, or no form. */
        fun parsed(raw: JsonElement?): QuestionForm? {
            val o = raw as? JsonObject ?: return null
            val a = o["fields"] as? JsonArray ?: return null
            val fields = a.mapNotNull { x ->
                val f = x as? JsonObject ?: return@mapNotNull null
                val id = str(f["id"])?.takeIf { FIELD_ID.matches(it) || it == PROMPT } ?: return@mapNotNull null
                val render = Render.entries.firstOrNull { it.wire == str(f["render"]) } ?: return@mapNotNull null
                val label = str(f["label"])?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_LABEL } ?: return@mapNotNull null
                val options = (f["options"] as? JsonArray).orEmpty().map { y ->
                    val p = y as? JsonObject; Option(str(p?.get("id")) ?: return@mapNotNull null, str(p?.get("label")) ?: return@mapNotNull null)
                }
                if (!render.text && options.isEmpty()) return@mapNotNull null
                Field(id, render, label, options, (f["required"] as? JsonPrimitive)?.let { !it.isString && it.booleanOrNull == true } == true,
                    (f["tickets"] as? JsonArray)?.mapNotNull(::str)?.takeIf { it.isNotEmpty() })
            }.distinctBy { it.id }.take(MAX_FIELDS)
            return QuestionForm(str(o["id"]) ?: "", str(o["author"]) ?: "", str(o["d"]) ?: "", 0, fields)
        }

        private fun namesForm(v: String?, eventId: String): Boolean =
            v != null && v.startsWith("$KIND:") && v.endsWith(":$eventId") && v.length == KIND.toString().length + 66 + eventId.length

        /** AUTHOR's answers to the event's form: their newest 1069 naming it (whichever host republished it since). */
        fun answers(rumors: Collection<Event>, author: String, eventId: String): Answers? {
            val r = rumors.filter { e -> e.kind == ANSWERS && e.pubkey == author && e.tags.any { it.isNotEmpty() && it[0] == "a" && namesForm(it.getOrNull(1), eventId) } }
                .minWithOrNull(NEWEST) ?: return null
            val values = LinkedHashMap<String, String>()
            for (t in r.tags) if (t.size >= 3 && t[0] == "response") values.putIfAbsent(t[1], t[2])
            return Answers(r.id, r.createdAt, tag(r, "ticket"), values)
        }

        /** V as an answer to F, or null when it says nothing F can take (blank, an unknown option, nothing ticked). */
        fun value(f: Field, v: String?): String? {
            if (v == null) return null
            return when (f.render) {
                Render.CHECKBOXES -> v.split(';').toSet().let { picked -> f.options.map { it.id }.filter { it in picked } }.takeIf { it.isNotEmpty() }?.joinToString(";")
                Render.RADIO -> v.takeIf { x -> f.options.any { it.id == x } }
                else -> v.trim().takeIf { it.isNotEmpty() }?.take(MAX_ANSWER)
            }
        }
    }

    /** "Hasn't answered N questions": the required fields with no valid answer in A. */
    fun unanswered(a: Answers?): List<String> = fields.filter { it.required && value(it, a?.values?.get(it.id)) == null }.map { it.id }
}
