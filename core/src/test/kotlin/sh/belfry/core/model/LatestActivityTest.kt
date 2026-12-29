package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Latest activity (UI-94, UI-111): the web's rules for what counts, what folds, and what it says. */
class LatestActivityTest {
    private val me = "a".repeat(64); private val maya = "b".repeat(64); private val ben = "c".repeat(64); private val belfry = "d".repeat(64)
    private var n = 0
    private fun ev(who: String, kind: Int, at: Long, text: String, vararg tags: List<String>) = Event((++n).toString(16).padStart(64, '0'), who, at, kind, tags.toList(), text)
    private fun h(g: String) = listOf("h", g)
    private fun list(g: String) = listOf("t", World.listIdFor(g))
    private fun channel(id: String, vararg more: List<String>) = ev(belfry, 39000, 1, "", listOf("d", id), listOf("name", id), *more)
    private fun world(vararg e: Event) = World(
        listOf(channel("garden"), channel("tests"), channel("secret", listOf("private"), listOf("closed"))) + e, emptyList(),
        WorldContext(me = me, domain = "example.net", communityName = "Example", zone = ZoneOffset.UTC, belfryKey = belfry),
    )
    private fun act(who: String, at: Long, verb: LatestAct.Verb = LatestAct.Verb.REPLIED, group: String = "garden", root: String = "r") =
        LatestAct("$who$at$verb$group", at, group, who, verb, LatestAct.Opens.Thread(group, root))

    @Test
    fun whatCounts() {
        val said = ev(maya, 9, 100, "Beds need water", h("garden"))
        val reply = ev(ben, 1111, 110, "On it", h("garden"), listOf("E", said.id), listOf("K", "9"), listOf("e", said.id), listOf("k", "9"))
        val todo = ev(maya, 2100, 120, "Bring the hose", h("garden"), list("garden"))
        val done = ev(ben, 2101, 130, "", h("garden"), list("garden"), listOf("e", todo.id), listOf("action", "done"))
        val w = world(
            said, reply, todo, done,
            ev(maya, 9, 140, "a test", h("tests")), ev(belfry, 9, 150, "Welcome", h("garden")), ev(maya, 9, 160, "not for me", h("secret")), ev(maya, 9, 170, "  ", h("garden")),
        )
        val got = Latest.of(w)
        assertEquals(listOf(LatestAct.Verb.DONE, LatestAct.Verb.MADE, LatestAct.Verb.REPLIED, LatestAct.Verb.POSTED), got.map { it.verb })
        assertEquals(listOf(ben, maya, ben, maya), got.map { it.who })
        assertEquals(LatestAct.Opens.Todo("garden", todo.id), got[0].opens)
        assertEquals(LatestAct.Opens.Thread("garden", said.id), got[2].opens)
        assertEquals(LatestAct.Opens.Message("garden", said.id), got[3].opens)
        assertTrue(got.none { it.group != "garden" }, "no tests, no place I can't read")
    }

    @Test
    fun whatFolds() {
        val rows = Latest.rows(listOf(act(ben, 9000), act(ben, 8000), act(ben, 5400), act(ben, 5399), act(maya, 5000), act(maya, 4900, group = "kitchen"), act(maya, 4800, LatestAct.Verb.TOOK, "kitchen")))
        assertEquals(listOf(3, 1, 1, 1, 1), rows.map { it.items.size }, "one person, verb and place, within an hour of the newest")
        assertEquals("replied 3 times", Latest.words(rows[0], null))
        assertEquals("in #garden", Latest.place(rows[0], "#garden"))
        assertEquals("thread in #garden", Latest.place(rows[1], "#garden"))
        assertEquals(LatestAct.Opens.Thread("garden", "r"), rows[0].opens, "all about one thread: it opens")
        assertEquals(LatestAct.Opens.Place("garden"), Latest.rows(listOf(act(ben, 10), act(ben, 9, root = "other")))[0].opens)
        assertEquals(5, Latest.rows((1..9L).map { act(if (it % 2 == 0L) ben else maya, 100 - it) }).size)
    }

    @Test
    fun givenTo() {
        val gave = act(ben, 1, LatestAct.Verb.GAVE)
        assertEquals("assigned you", Latest.words(LatestRow(listOf(gave.copy(to = me))), "you"))
        assertEquals("assigned it to everybody", Latest.words(LatestRow(listOf(gave.copy(to = Actions.EVERYBODY))), null))
    }
}

/** One word for a place, wherever a sentence names it ([Group.word]). */
class PlaceWordTest {
    private fun g(id: String, name: String, type: ChannelType = ChannelType.CHANNEL) = Group(id = id, name = name, about = "", picture = null, createdAt = 0, lastActivity = 0, members = emptySet(), admins = emptySet(), type = type,
        parent = null, closed = false, prompt = null, applications = emptyList(), pending = false)
    @Test fun words() {
        assertEquals("#garden", g("garden", "garden").word)
        assertEquals("Town square", g("general", "Town square").word)
        assertEquals("#Agora", g("general", "Agora").word, "a name the community chose keeps its #")
        assertEquals("Finance", g("pod-finance", "Finance", ChannelType.POD).word)
    }
}
