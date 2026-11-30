package sh.belfry.core.net

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive

/**
 * The phone's model as people know it ("Pixel 8"), sent as `device` when a session is made and named after the fact
 * (open-belfry/server docs/encrypted.md §29, ENC-17; the lead 2026-11-30). Never the user-set device name. The app sets
 * [name] once at start from Build.MANUFACTURER / Build.MODEL; null (tests, the JVM) sends nothing.
 */
object DeviceModel {
    @Volatile var name: String? = null

    /** The belfry keeps 1–40 printable characters, trimmed; "·" becomes a space. */
    const val MAX = 40

    /**
     * MANUFACTURER + MODEL tidied: Google's own phones by their model alone ("Pixel 8"); a model that already starts with
     * its maker as is ("OnePlus 12"); else the maker, capitalised, before it ("Samsung SM-S921B", "Fairphone FP5").
     */
    fun tidy(manufacturer: String?, model: String?): String? {
        val maker = clean(manufacturer.orEmpty())
        val m = clean(model.orEmpty())
        val joined = when {
            m.isEmpty() -> maker.replaceFirstChar { it.uppercase() }
            maker.isEmpty() || maker.equals("google", true) || maker.equals("unknown", true) -> m
            m.startsWith(maker, ignoreCase = true) -> m
            else -> maker.replaceFirstChar { it.uppercase() } + " " + m
        }
        return clean(joined).take(MAX).trim().ifEmpty { null }
    }

    private fun clean(s: String): String =
        s.replace('·', ' ').replace(Regex("\\s+"), " ").filter { !it.isISOControl() }.trim() // a tab is a space, other control characters go

    /** Adds `device` to a body that makes a session, when the model is known. */
    fun into(b: JsonObjectBuilder) { name?.let { b.put("device", JsonPrimitive(it)) } }
}
