package sh.belfry.core.read

import kotlinx.serialization.json.JsonObject
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import sh.belfry.core.nostr.s
import java.io.File
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** vectors/read-on-show.json (made here, shared with the web and the iPhone): what counts as read in Town's mixed feed. */
class ReadOnShowVectorsTest {
    private val me = "a".repeat(64)
    private val ben = "b".repeat(64)
    private val doc = parseJsonOrNull(listOf(File("vectors/read-on-show.json"), File("../vectors/read-on-show.json")).first { it.exists() }.readText()).obj()!!
    private fun id(name: String) = sha256Hex(name)

    @Test
    fun everyCase() {
        val viewport = doc["viewport"].int()!!
        val now = doc["now"].long()!!
        val cases = doc["cases"].arr()!!.map { it.obj()!! }
        assertTrue(cases.size >= 23)
        for (c in cases) {
            val name = c.s("name")!!
            val said = c["messages"].arr()!!.map { it.obj()!! }
            val channelOf = said.associate { id(it.s("id")!!) to it.s("channel")!! }
            val w = World(
                said.map { m -> Event(id(m.s("id")!!), ben, m["at"].long()!!, 9, listOf(listOf("h", m.s("channel")!!)) + if (m["named"].toString() == "true") listOf(listOf("p", me)) else emptyList(), "x") },
                emptyList(), WorldContext(me = me, domain = "example.org", communityName = "Example", zone = ZoneOffset.UTC),
            )
            var r = ReadState(m = c["mentions"].long() ?: 0, c = marks(c["marks"].obj()))
            val start = r.c
            val remote = c["remote"].arr()!!.map { it.obj()!! }.toMutableList()
            val show = OnShow()
            for (l in c["looks"].arr()!!.map { it.obj()!! }) {
                val t = l["t"].long()!!
                remote.removeAll { x -> (x["t"].long()!! <= t).also { if (it) r = r.mark('c', x.s("channel")!!, x["at"].long()!!) } }
                val drawn = l["drawn"].arr()!!.map { it.obj()!! }.map { d -> OnShow.Drawn(id(d.s("id")!!), d["height"].int()!!, d["visible"].int()!!) }
                val fresh = show.look(t, l["front"].toString() == "true", viewport, drawn)
                for (g in fresh.mapNotNull { channelOf[it] }.distinct()) OnShow.mark(w, r, g, show.seen, now)?.let { r = r.mark('c', g, it) }
            }
            assertEquals(marks(c["want"].obj()), r.c.filter { (k, v) -> start[k] != v }, name)
        }
    }

    /** A conversation, a thread, the list of mentions. The file's "panes" are not run: no screen of this app lies partly over another. */
    @Test
    fun everyConversation() {
        val cases = doc["conversations"].arr()!!.map { it.obj()!! }
        assertTrue(cases.size >= 7)
        for (c in cases) {
            val pane = PaneShow()
            for (l in c["looks"].arr()!!.map { it.obj()!! }) {
                fun yes(k: String) = l[k].toString() == "true"
                assertEquals(yes("reads"), pane.look(l["t"].long()!!, yes("half") && yes("front"), yes("opened")), c.s("name") + " at " + l["t"])
            }
        }
    }

    private fun marks(o: JsonObject?): Map<String, Long> = o.orEmpty().mapValues { it.value.long()!! }
}
