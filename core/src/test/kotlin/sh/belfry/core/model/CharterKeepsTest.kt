package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every agreement ever added and not deleted is listed, in its order (Xavier, 2026-11-18): an
 * agreement others (or I) ticked never disappears like a finished to-do; it counts its ticks.
 */
class CharterKeepsTest {
    private val admin = "a".repeat(64)
    private val ben = "b".repeat(64)
    private val cleo = "c".repeat(64)
    private var n = 0
    private fun ev(pk: String, kind: Int, at: Long, tags: List<List<String>>, c: String = ""): Event { n++; return Event(n.toString(16).padStart(64, '0'), pk, at, kind, tags, c) }

    @Test fun tickedAgreementsStayListed() {
        val first = ev(admin, 2100, 100, Charter.tags() + listOf(listOf("order", "0"), listOf("about", "Kind words.")), "We look after each other")
        val second = ev(admin, 2100, 101, Charter.tags() + listOf(listOf("order", "1")), "Leave it better than you found it")
        fun tick(who: String, rule: Event, at: Long, action: String = "done") = ev(who, 2101, at, listOf(listOf("e", rule.id), listOf("action", action)) + Charter.tags())
        val evs = listOf(first, second, tick(ben, second, 200), tick(cleo, second, 201), tick(admin, first, 202), tick(admin, first, 203, "undone"))
        val list = Charter.parse(evs, setOf(admin))
        assertEquals(listOf("We look after each other", "Leave it better than you found it"), list.map { it.title })
        assertEquals(setOf(ben, cleo), list[1].agreed.keys)
        assertEquals(emptySet(), list[0].agreed.keys)
        // only a steward's delete removes one
        val gone = Charter.parse(evs + ev(ben, 2101, 300, listOf(listOf("e", second.id), listOf("action", "delete")) + Charter.tags()), setOf(admin))
        assertEquals(2, gone.size)
        val deleted = Charter.parse(evs + ev(admin, 2101, 301, listOf(listOf("e", second.id), listOf("action", "delete")) + Charter.tags()), setOf(admin))
        assertEquals(listOf("We look after each other"), deleted.map { it.title })
    }

    /** ONB-102 (docs/charter.md at server edfbc79): a tick is a 👍 reaction; a kind 5 takes it back; per person the newest of 2101 and reaction decides. */
    @Test fun reactionsTickAndTheNewestDecides() {
        val rule = ev(admin, 2100, 100, Charter.tags() + listOf(listOf("order", "0")), "We look after each other")
        fun react(who: String, at: Long, content: String = "👍", k: String? = "2100", target: String = rule.id) =
            ev(who, 7, at, listOf(listOf("e", target), listOf("p", admin)) + (if (k != null) listOf(listOf("k", k)) else emptyList()) + listOf(listOf("h", "charter")), content)
        fun delete(who: String, at: Long, reaction: Event) = ev(who, 5, at, listOf(listOf("e", reaction.id), listOf("k", "7"), listOf("h", "charter")))
        fun legacy(who: String, at: Long, action: String) = ev(who, 2101, at, listOf(listOf("e", rule.id), listOf("action", action)) + Charter.tags())

        val benR = react(ben, 200)
        val cleoPlus = react(cleo, 201, "+", k = null) // NIP-25's "+" agrees too; `k` may be missing
        val list = Charter.parse(listOf(rule, benR, cleoPlus, react(admin, 202, "❤️")), setOf(admin))
        assertEquals("👍 and + tick; another emoji doesn't", setOf(ben, cleo), list[0].agreed.keys)
        assertEquals(200L, list[0].agreed[ben])

        // taken back by its author: not agreed; a deletion by someone else changes nothing
        assertEquals(setOf(cleo), Charter.parse(listOf(rule, benR, cleoPlus, delete(ben, 300, benR)), setOf(admin))[0].agreed.keys)
        assertEquals(setOf(ben, cleo), Charter.parse(listOf(rule, benR, cleoPlus, delete(cleo, 300, benR)), setOf(admin))[0].agreed.keys)

        // older 2101 `done`, then the reaction deleted: the deletion is newer, not agreed
        val old = legacy(ben, 150, "done")
        assertEquals(emptySet(), Charter.parse(listOf(rule, old, benR, delete(ben, 300, benR)), setOf(admin))[0].agreed.keys)
        // a 2101 `undone` newer than the reaction wins; a reaction newer than an `undone` wins
        assertEquals(emptySet(), Charter.parse(listOf(rule, benR, legacy(ben, 250, "undone")), setOf(admin))[0].agreed.keys)
        assertEquals(setOf(ben), Charter.parse(listOf(rule, legacy(ben, 150, "undone"), benR), setOf(admin))[0].agreed.keys)
        // a 2101 `done` alone still counts
        assertEquals(setOf(ben), Charter.parse(listOf(rule, old), setOf(admin))[0].agreed.keys)

        // a reaction with another `k`, or to something else, is not a tick
        assertEquals(emptySet(), Charter.parse(listOf(rule, react(ben, 200, k = "1")), setOf(admin))[0].agreed.keys)
        assertEquals(emptySet(), Charter.parse(listOf(rule, react(ben, 200, target = "f".repeat(64))), setOf(admin))[0].agreed.keys)

        // the text changed after the reaction: asked again (stale)
        val edit = ev(admin, 2101, 400, listOf(listOf("e", rule.id), listOf("action", "edit")) + Charter.tags(), "We look after each other, always")
        val changed = Charter.parse(listOf(rule, benR, edit), setOf(admin))[0]
        assertEquals(emptySet(), changed.agreed.keys)
        assertEquals(setOf(ben), changed.stale)
    }
}
