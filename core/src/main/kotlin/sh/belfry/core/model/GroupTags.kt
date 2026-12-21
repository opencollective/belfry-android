package sh.belfry.core.model

/**
 * CH-123 (open-belfry/server docs/requirements/channels.md at 70a3176c, owner 2026-12-21): a group's hashtags, set by its stewards
 * in its Settings. Wire: `["t", "<word>"]` on its kind 9002 / 39000 (the current metadata counts); a steward by role sends them as
 * `/group-meta` `tags`. Each: lower case, no `#`, spaces as `-`, at most 30 characters; at most 10. Every 9002 written keeps them
 * (`Actions.groupMeta`). An application's group carries none (EV-94). The Groups screen's chips come from here.
 */
object GroupTags {
    const val MAX = 10
    const val LEN = 30
    const val NOTE = "Every member can see these tags."
    const val LABEL = "Tags"
    const val HINT = "garden, kitchen, ops"
    const val ALL = "All"
    const val APPLICATIONS = "Applications"

    /** One typed word as it goes on the wire, or null when nothing is left. */
    fun word(raw: String): String? {
        val w = raw.trim().trimStart('#').trim().lowercase().replace(Regex("\\s+"), "-").take(LEN).trim('-')
        return w.ifEmpty { null }
    }

    /** What a field holds ("garden, Kitchen tools #ops") → the tags: words split by commas, cleaned, no doubles, at most [MAX]. */
    fun parse(text: String): List<String> = clean(text.split(',', '\n'))

    fun clean(words: List<String>): List<String> = words.mapNotNull(::word).distinct().take(MAX)

    /** The `t` tags of a metadata event. */
    fun read(tags: List<List<String>>): List<String> = clean(tags.filter { it.size >= 2 && it[0] == "t" }.map { it[1] })

    /** What the field shows for G's tags. */
    fun field(tags: List<String>): String = tags.joinToString(", ")

    /** The Groups screen's chips: All, Applications (only when there are any), then every tag in use, most used first. */
    fun chips(groups: List<Group>): List<String> {
        val out = arrayListOf(ALL)
        if (groups.any { AppGroups.isAppGroup(it.id) }) out.add(APPLICATIONS)
        val used = groups.flatMap { it.tags }.groupingBy { it }.eachCount()
        out += used.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { "#" + it.key }
        return out
    }

    /** The groups a chip shows. */
    fun filter(groups: List<Group>, chip: String): List<Group> = when (chip) {
        ALL -> groups
        APPLICATIONS -> groups.filter { AppGroups.isAppGroup(it.id) }
        else -> chip.removePrefix("#").let { t -> groups.filter { t in it.tags } }
    }
}
